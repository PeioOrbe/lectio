"""Los clips de cada serie y el borrado de la grabación (`protocol.md` §2.4; contrato de la capa E, §1; G765).

Con un H.264 de verdad: `fixtures/escena-emulador.h264` es la configuración (SPS y PPS) y tres GOP de 30 fotogramas
de la escena sintética del emulador, a 1920 × 1080, recortados de una grabación de Lectio dev del 17-10-2026. **No es
vídeo del usuario.** Los tests lo repiten en bucle a 30 fps, así que hay un fotograma clave en cada segundo exacto.
"""

from __future__ import annotations

import asyncio
import datetime as dt
import errno
import hashlib
import io
import os
import struct
import subprocess
import sys
import threading
from collections.abc import Iterable
from pathlib import Path
from typing import Any, BinaryIO
from urllib.parse import quote

import av
import pytest
from aiohttp.test_utils import TestClient
from support import AUTH, ROOT, read_log

from fuerza import clips, server
from fuerza.records import FLAG_KEY_FRAME, KIND_CONFIG, KIND_FRAME, Lfz1Header, encode_header, encode_record
from fuerza.storage import Storage

SESSION = "3f2b6c1e-8a4d-4f0e-9b7a-1c2d3e4f5a6b"
BASE = f"/v1/sessions/{SESSION}"
STARTED_AT = "2026-10-17T07:12:33.5Z"
WIDTH, HEIGHT = 1920, 1080
FIXTURE = Path(__file__).parent / "fixtures" / "escena-emulador.h264"
START_CODE = b"\x00\x00\x00\x01"


def _scene() -> tuple[bytes, list[bytes]]:
    """La configuración y los 90 fotogramas del fixture, cada uno con su código de inicio, como los da `MediaCodec`."""
    units = [START_CODE + unit for unit in FIXTURE.read_bytes().split(START_CODE)[1:]]
    config = b"".join(unit for unit in units if unit[4] & 0x1F in (7, 8))
    frames = [unit for unit in units if unit[4] & 0x1F in (1, 5)]
    assert len(frames) == 90 and [i for i, f in enumerate(frames) if f[4] & 0x1F == 5] == [0, 30, 60]
    return config, frames


CONFIG, FRAMES = _scene()


def pts(index: int) -> int:
    return round(index * 1_000_000 / 30)


def recording(indices: Iterable[int], *, rotation: int = 270) -> bytes:
    """Un LFZ1 como lo escribe la tableta, con los fotogramas `indices` del fixture en bucle a 30 fps.

    Un salto en `indices` es un hueco del directo, y lo que sigue empieza como la tableta al volver: con la
    configuración y un fotograma clave (`protocol.md` §3.2).
    """
    header = Lfz1Header(SESSION, WIDTH, HEIGHT, rotation, False, 30, 8_000_000, STARTED_AT)
    parts = [encode_header(header), encode_record(KIND_CONFIG, 0, 0, CONFIG)]
    previous: int | None = None
    for index in indices:
        key = index % 30 == 0
        if previous is not None and index != previous + 1:
            assert key, "tras un hueco, la tableta sigue en un fotograma clave"
            parts.append(encode_record(KIND_CONFIG, 0, 0, CONFIG))
        assert previous is not None or key, "la grabación empieza en un fotograma clave"
        parts.append(encode_record(KIND_FRAME, FLAG_KEY_FRAME if key else 0, pts(index), FRAMES[index % 90]))
        previous = index
    return b"".join(parts)


def local_name(order_index: int) -> str:
    """El nombre de un clip de estas sesiones, en la hora local del PC, calculado aquí sin el servicio."""
    started = dt.datetime(2026, 10, 17, 7, 12, 33, 500_000, tzinfo=dt.UTC).astimezone()
    return f"{started.strftime('%Y%m%d_%H%M%S')}-serie-{order_index + 1:02d}.mp4"


def clips_dir(home: Path) -> Path:
    return home / "clips" / SESSION


async def upload(client: TestClient, data: bytes) -> None:
    """La grabación entera, subida y con su `complete`: con eso el PC corta de `upload.lfz`."""
    response = await client.put(f"{BASE}/upload?offset=0", data=io.BytesIO(data), headers=AUTH)
    assert response.status == 200
    digest = hashlib.sha256(data).hexdigest()
    response = await client.post(f"{BASE}/upload/complete", json={"bytes": len(data), "sha256": digest}, headers=AUTH)
    assert response.status == 200


async def ask(client: TestClient, *sets: tuple[int, float, float]) -> Any:
    """`POST …/clips` con una serie por cada (orderIndex, inicio, fin), en segundos; se llama `s<orderIndex>`."""
    clips_asked = [
        {"setId": f"s{order}", "orderIndex": order, "startMicros": round(start * 1e6), "endMicros": round(end * 1e6)}
        for order, start, end in sets
    ]
    return await client.post(f"{BASE}/clips", json={"clips": clips_asked}, headers=AUTH)


def packets(path: Path) -> list[Any]:
    with av.open(str(path)) as container:
        return [packet for packet in container.demux(video=0) if packet.size]


def nal_units(packet: Any) -> list[bytes]:
    """Las NAL de un paquete del MP4, que van con su longitud delante (avcC) y no con un código de inicio."""
    data, units, at = bytes(packet), [], 0
    while at < len(data):
        size = int.from_bytes(data[at : at + 4], "big")
        units.append(data[at + 4 : at + 4 + size])
        at += 4 + size
    return units


def tkhd_matrix(path: Path) -> tuple[int, ...]:
    """La matriz del `tkhd` del MP4, leída caja a caja aquí, sin nada del servicio (ISO/IEC 14496-12, §8.3.2)."""
    data = path.read_bytes()

    def find(start: int, end: int, *kinds: bytes) -> int:
        while start < end:
            size, kind = struct.unpack_from(">I4s", data, start)
            body = start + 8
            if size == 1:
                (size,) = struct.unpack_from(">Q", data, start + 8)
                body = start + 16
            if kind == kinds[0]:
                return body if len(kinds) == 1 else find(body, start + size, *kinds[1:])
            start += size
        raise AssertionError(f"el MP4 no tiene {kinds[0]!r}")

    tkhd = find(0, len(data), b"moov", b"trak", b"tkhd")
    return struct.unpack_from(">9i", data, tkhd + 4 + (32 if data[tkhd] == 1 else 20) + 16)


# --------------------------------------------------------------------------------------------- el corte


async def test_a_clip_is_the_h264_as_it_was_from_the_key_frame_with_the_rotation_of_the_header(
    client: TestClient, home: Path
) -> None:
    await upload(client, recording(range(600)))
    response = await ask(client, (1, 8.5, 12.2))
    assert response.status == 200
    (cut,) = (await response.json())["clips"]
    name = local_name(1)
    path = clips_dir(home) / name
    data = path.read_bytes()
    assert cut == {"setId": "s1", "name": name, "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}

    # De 5,5 a 15,2 s, desde el clave de las 5 s (el fotograma 150) hasta el de las 15,2 s (el 456), incluido.
    found = packets(path)
    expected = range(150, 457)
    assert [packet.pts for packet in found] == [pts(i) - pts(150) for i in expected]
    assert found[0].is_keyframe
    # El H.264 copiado, sin recodificar: las mismas NAL, con la configuración delante del primer fotograma.
    copied = [unit for packet in found for unit in nal_units(packet)]
    assert copied == [*(u for u in CONFIG.split(START_CODE) if u), *(FRAMES[i % 90][4:] for i in expected)]

    # La rotación de la cabecera (270° en el sentido de las agujas del reloj), en la matriz del tkhd, y con ella el
    # fotograma se ve de pie: FFmpeg la lee como 90° en el otro sentido.
    assert tkhd_matrix(path) == (0, -0x10000, 0, 0x10000, 0, 0, 0, WIDTH * 0x10000, 0x40000000)
    with av.open(str(path)) as container:
        frames = list(container.decode(video=0))
    assert len(frames) == len(expected)
    assert (frames[0].width, frames[0].height, frames[0].rotation) == (WIDTH, HEIGHT, 90)

    # Y se ve pidiéndolo por su nombre: en flujo y como MP4.
    response = await client.get(f"{BASE}/clips/{name}", headers=AUTH)
    assert response.status == 200
    assert response.content_type == "video/mp4"
    assert await response.read() == data
    assert not list(clips_dir(home).glob("*.part"))


@pytest.mark.parametrize(("rotation", "matrix"), [
    (0, (0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000)),
    (90, (0, 0x10000, 0, -0x10000, 0, 0, HEIGHT * 0x10000, 0, 0x40000000)),
    (180, (-0x10000, 0, 0, 0, -0x10000, 0, WIDTH * 0x10000, HEIGHT * 0x10000, 0x40000000)),
])
async def test_the_other_rotations_too(client: TestClient, home: Path, rotation: int, matrix: tuple[int, ...]) -> None:
    await upload(client, recording(range(120), rotation=rotation))
    assert (await ask(client, (0, 1.0, 2.0))).status == 200
    path = clips_dir(home) / local_name(0)
    assert tkhd_matrix(path) == matrix
    with av.open(str(path)) as container:
        # FFmpeg da el giro en el otro sentido, de -180 a 180: el de las agujas del reloj, cambiado de signo.
        assert next(container.decode(video=0)).rotation % 360 == -rotation % 360


async def test_the_margins_stop_at_the_recording_and_a_clip_that_is_there_is_not_cut_again(
    client: TestClient, home: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    await upload(client, recording(range(600)))  # de 0 a 19,967 s
    response = await ask(client, (0, 1.0, 2.0), (6, 18.0, 19.5), (7, 25.0, 26.0))
    assert response.status == 200
    first, last, beyond = (await response.json())["clips"]
    # Desde el principio de la grabación, y no 2 s antes: hasta las 5 s.
    assert [p.pts for p in packets(clips_dir(home) / first["name"])] == [pts(i) for i in range(0, 151)]
    # Hasta el último fotograma, y no 3 s después: desde el clave de las 15 s.
    assert [p.pts for p in packets(clips_dir(home) / last["name"])] == [pts(i) - pts(450) for i in range(450, 600)]
    # Una serie después del final no tiene de dónde salir.
    assert beyond == {"setId": "s7", "missing": True}

    # Otra vez lo mismo: lo que ya está no se vuelve a cortar —ni hace falta PyAV—, y se devuelve el que hay.
    monkeypatch.setitem(sys.modules, "av", None)
    again = await ask(client, (0, 1.0, 2.0), (6, 18.0, 19.5))
    assert again.status == 200
    assert (await again.json())["clips"] == [first, last]


async def test_the_clips_already_cut_are_given_after_the_recording_is_deleted(
    client: TestClient, home: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    # Una tableta que restaura una copia de antes de guardar los nombres los vuelve a pedir cuando la grabación ya se
    # borró en el PC: los clips están, y los da. No hace falta grabación, ni PyAV: no se corta nada.
    await upload(client, recording(range(300)))
    response = await ask(client, (0, 1.0, 2.0), (1, 5.0, 6.0))
    assert response.status == 200
    first, second = (await response.json())["clips"]
    assert (await client.delete(f"{BASE}/recording", headers=AUTH)).status == 200
    monkeypatch.setitem(sys.modules, "av", None)
    again = await ask(client, (1, 5.0, 6.0), (0, 1.0, 2.0))
    assert again.status == 200
    assert (await again.json())["clips"] == [second, first]
    logged = [entry for entry in read_log(home, SESSION) if entry["event"] == "clips"][-1]
    assert (logged["source"], logged["files"]) == (None, [])
    assert [entry["origin"] for entry in logged["clips"]] == ["existed", "existed"]
    # Con alguno por cortar sí hace falta la grabación, y sin ella es no_recording.
    response = await ask(client, (0, 1.0, 2.0), (2, 8.0, 9.0))
    assert response.status == 404
    assert await response.json() == {"error": "no_recording"}


def test_a_clip_already_cut_is_found_by_its_number_whatever_the_date_in_its_name(home: Path) -> None:
    # La fecha del nombre es la hora local del PC: si cambia entre dos cortes, el clip de la serie ya está y no se corta
    # otro con otro nombre.
    storage = Storage(home)
    data = recording(range(120))
    sessions = home / "sessions" / SESSION
    sessions.mkdir(parents=True)
    (sessions / "upload.lfz").write_bytes(data)
    storage.mark_upload_ok(SESSION, len(data), hashlib.sha256(data).hexdigest())
    request = clips.ClipRequest("s0", 0, 1_000_000, 2_000_000)
    first = clips.cut_clips(storage, SESSION, [request], tz=dt.timezone(dt.timedelta(hours=2)))
    assert (first.outcomes[0].name, first.outcomes[0].origin) == ("20261017_091233-serie-01.mp4", "upload.lfz")
    again = clips.cut_clips(storage, SESSION, [request], tz=dt.UTC)
    assert (again.outcomes[0].clip, again.outcomes[0].origin) == (first.outcomes[0].clip, "existed")
    assert [path.name for path in clips_dir(home).iterdir()] == ["20261017_091233-serie-01.mp4"]


async def test_a_clip_that_reaches_a_broken_end_of_the_upload_is_missing(client: TestClient, home: Path) -> None:
    # upload.lfz con su tamaño y ceros desde las 17 s, que es lo que deja un PC que se apaga de golpe con la cola
    # todavía en la caché. upload.ok sigue valiendo, porque el tamaño cuadra, y el lector se para en el primer registro
    # de ceros. Su SHA-256 ya no es el que cuadró: lo que se estaba cortando no sale entero —missing, y la tableta la
    # vuelve a subir—, y lo de antes sí.
    data = recording(range(600))
    await upload(client, data)
    broken = len(recording(range(510)))  # donde empieza el fotograma de las 17 s
    (home / "sessions" / SESSION / "upload.lfz").write_bytes(data[:broken] + bytes(len(data) - broken))
    response = await ask(client, (0, 1.0, 2.0), (5, 15.0, 16.0))
    assert response.status == 200
    whole, short = (await response.json())["clips"]
    assert [p.pts for p in packets(clips_dir(home) / whole["name"])] == [pts(i) for i in range(0, 151)]
    # De 12 a 19 s: el lector se para a las 17.
    assert short == {"setId": "s5", "missing": True}
    assert not list(clips_dir(home).glob("*.part"))


async def test_a_broken_end_that_is_the_tablets_own_ends_the_recording_and_the_clip_is_whole(
    client: TestClient, home: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    # La tableta sube su fichero tal cual, y el suyo puede acabar en un registro a medias: es lo que deja un corte de
    # luz, y no es un error (protocol.md §1.4). Su complete cuadra, y un clip que llega hasta ahí sale entero a la
    # primera. Si saliera missing, la tableta lo volvería a subir, el complete volvería a cuadrar y el clip no saldría
    # nunca.
    await upload(client, recording(range(600))[:-7])  # el último fotograma, cortado: la grabación acaba en el 598
    digested: list[str] = []
    file_digest = hashlib.file_digest

    def counted(file: Any, digest: Any, /, **options: Any) -> Any:
        digested.append(Path(file.name).name)
        return file_digest(file, digest, **options)

    monkeypatch.setattr(hashlib, "file_digest", counted)
    # Uno que acaba antes de la cola: upload.lfz no se lee otra vez.
    assert (await ask(client, (0, 1.0, 2.0))).status == 200
    assert "upload.lfz" not in digested
    response = await ask(client, (6, 17.0, 18.5))
    assert response.status == 200
    (cut,) = (await response.json())["clips"]
    # De las 14 s al último fotograma entero, el de las 19,933 s.
    assert [p.pts for p in packets(clips_dir(home) / cut["name"])] == [pts(i) - pts(420) for i in range(420, 599)]
    # Para saber que esa cola es la de la tableta, upload.lfz se lee entero otra vez: una vez, y solo en este caso.
    assert digested.count("upload.lfz") == 1


async def test_a_clip_and_its_name_are_on_disk_before_the_answer(
    client: TestClient, home: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    # La tableta guarda el nombre y no lo vuelve a pedir: el clip ya renombrado se lleva al disco antes de contestar,
    # para que un PC que se apaga de golpe no vuelva con él todavía como .part.
    await upload(client, recording(range(120)))
    steps: list[tuple[str, Any]] = []
    fsync, replace = os.fsync, os.replace

    def recorded_fsync(descriptor: int) -> None:
        steps.append(("fsync", os.fstat(descriptor)))
        fsync(descriptor)

    def recorded_replace(source: Any, target: Any) -> None:
        replace(source, target)
        steps.append(("replace", Path(target)))

    monkeypatch.setattr(os, "fsync", recorded_fsync)
    monkeypatch.setattr(os, "replace", recorded_replace)
    assert (await ask(client, (0, 1.0, 2.0))).status == 200
    final = clips_dir(home) / local_name(0)
    after = [stat for kind, stat in steps[steps.index(("replace", final)) + 1 :] if kind == "fsync"]
    assert any(os.path.samestat(stat, os.stat(final)) for stat in after)
    if os.name != "nt":  # fuera de Windows, el nombre vive en la carpeta
        assert any(os.path.samestat(stat, os.stat(final.parent)) for stat in after)


async def test_a_name_that_cannot_be_taken_to_disk_leaves_nothing(
    client: TestClient, home: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    # Del clip que falla no queda nada, tampoco ya renombrado: la tableta no lo guarda, y la próxima vez se vuelve a
    # cortar.
    await upload(client, recording(range(120)))

    def no_disk(path: Path) -> None:
        raise OSError(errno.EIO, "Error de entrada/salida")

    monkeypatch.setattr(clips, "_sync_name", no_disk)
    response = await ask(client, (0, 1.0, 2.0))
    assert response.status == 500
    assert (await response.json())["error"] == "storage"
    assert not list(clips_dir(home).iterdir())
    monkeypatch.undo()
    assert (await ask(client, (0, 1.0, 2.0))).status == 200
    assert [path.name for path in clips_dir(home).iterdir()] == [local_name(0)]


@pytest.mark.parametrize("stop", [True, False], ids=["con el stop apuntado", "sin stop"])
async def test_from_the_live_files_a_clip_comes_whole_from_one_or_is_missing(
    client: TestClient, home: Path, stop: bool
) -> None:
    sessions = home / "sessions" / SESSION
    sessions.mkdir(parents=True)
    # La primera conexión, de 0 a 9,967 s, con un hueco de las 5 a las 6 s; la segunda, de las 11 s al final.
    (sessions / "live-1.lfz").write_bytes(recording([*range(0, 150), *range(180, 300)]))
    (sessions / "live-2.lfz").write_bytes(recording(range(330, 600)))
    # Una subida a medias, sin su complete: no cuenta.
    (sessions / "upload.lfz").write_bytes(recording(range(600))[:1_000_000])
    if stop:
        Storage(home).log(SESSION, "live_stop", tablet={"recordedDurationMicros": pts(599), "records": 601})
    response = await ask(client, (0, 0.5, 1.5), (1, 5.5, 6.5), (2, 9.5, 10.5), (3, 15.0, 18.0))
    assert response.status == 200
    inside, hole, between, end = (await response.json())["clips"]
    assert [p.pts for p in packets(clips_dir(home) / inside["name"])] == [pts(i) for i in range(0, 136)]
    # De 2,5 a 9,5 s: la primera conexión llega hasta ahí, pero con el hueco de las 5 a las 6 s dentro.
    assert hole == {"setId": "s1", "missing": True}
    assert between == {"setId": "s2", "missing": True}  # de 6,5 a 13,5 s: empieza en una conexión y acaba en otra
    if stop:
        # De 12 s al final de la grabación, que según la tableta es el último fotograma de la segunda conexión.
        assert [p.pts for p in packets(clips_dir(home) / end["name"])] == [pts(i) - pts(360) for i in range(360, 600)]
    else:
        # Sin el stop, el PC no sabe si la grabación seguía después de lo que recibió: no lo da por entero.
        assert end == {"setId": "s3", "missing": True}
    assert not list(clips_dir(home).glob("*.part"))
    (logged,) = [entry for entry in read_log(home, SESSION) if entry["event"] == "clips"]
    assert (logged["source"], logged["files"]) == ("live", ["live-1.lfz", "live-2.lfz"])
    assert logged["recordingEndMicros"] == (pts(599) if stop else None)
    assert [entry.get("origin") for entry in logged["clips"]] == ["live-1.lfz", None, None,
                                                                 "live-2.lfz" if stop else None]


async def test_each_clip_is_written_aside_and_a_failure_leaves_nothing_of_it(
    client: TestClient, home: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    await upload(client, recording(range(300)))
    write_matrix = clips._write_tkhd_matrix
    written: list[str] = []

    def full_disk_on_the_second(file: BinaryIO, matrix: Any) -> None:
        # Se le pone la rotación antes de darle su nombre: mientras tanto es un .part, y el nombre final no está.
        part = Path(file.name)
        written.append(part.name)
        assert part.name.endswith(".mp4.part") and not part.with_suffix("").exists()
        if len(written) == 2:
            raise OSError(errno.ENOSPC, "No queda espacio en el disco")
        write_matrix(file, matrix)

    monkeypatch.setattr(clips, "_write_tkhd_matrix", full_disk_on_the_second)
    response = await ask(client, (0, 1.0, 2.0), (1, 5.0, 6.0))
    assert response.status == 500
    assert (await response.json())["error"] == "storage"
    # El primero, entero y con su nombre; del segundo, nada: ni su nombre ni su .part.
    assert sorted(path.name for path in clips_dir(home).iterdir()) == [local_name(0)]

    monkeypatch.setattr(clips, "_write_tkhd_matrix", write_matrix)
    response = await ask(client, (0, 1.0, 2.0), (1, 5.0, 6.0))
    assert response.status == 200
    assert [clip["name"] for clip in (await response.json())["clips"]] == [local_name(0), local_name(1)]


def test_names_are_in_the_local_time_of_the_pc() -> None:
    plus_two = dt.timezone(dt.timedelta(hours=2))
    assert clips.name_prefix(STARTED_AT, lambda: 0.0, plus_two) == "20261017_091233"
    # Sin zona, la del sistema: la hora local del PC, nunca la UTC de la cabecera.
    local = dt.datetime(2026, 10, 17, 7, 12, 33, tzinfo=dt.UTC).astimezone()
    assert clips.name_prefix(STARTED_AT, lambda: 0.0) == local.strftime("%Y%m%d_%H%M%S")
    # Si startedAt no se lee como fecha, la del primer fichero de la sesión.
    first_file = dt.datetime(2026, 10, 18, 6, 0, tzinfo=dt.UTC).timestamp()
    assert clips.name_prefix("ayer por la tarde", lambda: first_file, plus_two) == "20261018_080000"
    assert clips.clip_name("20261017_091233", 0) == "20261017_091233-serie-01.mp4"
    assert clips.clip_name("20261017_091233", 99) == "20261017_091233-serie-100.mp4"


# --------------------------------------------------------------------------------------------- pedirlo, y los errores


@pytest.mark.parametrize(
    "name",
    [
        "20261017_091233-serie-1.mp4",
        "2026101_091233-serie-01.mp4",
        "20261017-091233-serie-01.mp4",
        "20261017_091233-serie-01.mp4.part",
        "20261017_091233-serie-01.MP4",
        "20261017_091233-serie-٠١.mp4",
        "log.jsonl",
    ],
)
async def test_a_clip_is_asked_for_by_a_name_that_is_the_name_of_a_clip(client: TestClient, name: str) -> None:
    response = await client.get(f"{BASE}/clips/{quote(name)}", headers=AUTH)
    assert response.status == 400
    assert await response.json() == {"error": "bad_request"}


async def test_a_clip_that_is_not_there_is_404(client: TestClient, home: Path) -> None:
    response = await client.get(f"{BASE}/clips/{local_name(0)}", headers=AUTH)
    assert response.status == 404
    assert await response.json() == {"error": "not_found"}
    storage = Storage(home)
    assert storage.clip_path(SESSION, local_name(0)) == (clips_dir(home) / local_name(0)).resolve()
    assert storage.clip_path(SESSION, "../" + local_name(0)) is None


@pytest.mark.parametrize("partial", [False, True], ids=["nada", "una subida a medias"])
async def test_without_a_recording_to_cut_from_it_is_404_no_recording(client: TestClient, partial: bool) -> None:
    if partial:
        response = await client.put(f"{BASE}/upload?offset=0", data=recording(range(30)), headers=AUTH)
        assert response.status == 200
    response = await ask(client, (0, 1.0, 2.0))
    assert response.status == 404
    assert await response.json() == {"error": "no_recording"}


@pytest.mark.parametrize(
    "body",
    [
        b"no es JSON",
        b"[]",
        b'{"clips": {}}',
        b'{"clips": [1]}',
        b'{"clips": [{"setId": "", "orderIndex": 0, "startMicros": 0, "endMicros": 1}]}',
        b'{"clips": [{"setId": "a", "orderIndex": -1, "startMicros": 0, "endMicros": 1}]}',
        b'{"clips": [{"setId": "a", "orderIndex": true, "startMicros": 0, "endMicros": 1}]}',
        b'{"clips": [{"setId": "a", "orderIndex": 2147483648, "startMicros": 0, "endMicros": 1}]}',
        b'{"clips": [{"setId": "a", "orderIndex": 0, "startMicros": 1.0, "endMicros": 2}]}',
        b'{"clips": [{"setId": "a", "orderIndex": 0, "startMicros": 5, "endMicros": 4}]}',
        b'{"clips": [{"setId": "a", "orderIndex": 0, "startMicros": 0}]}',
        b'{"clips": [{"setId": "a", "orderIndex": 0, "startMicros": 0, "endMicros": 1},'
        b' {"setId": "b", "orderIndex": 0, "startMicros": 2, "endMicros": 3}]}',
    ],
    ids=[
        "no JSON", "lista", "clips no es lista", "un clip no es objeto", "setId vacío", "orderIndex negativo",
        "orderIndex booleano", "orderIndex de más", "decimal", "al revés", "sin endMicros", "orderIndex repetido",
    ],
)
async def test_a_request_that_is_not_the_one_of_the_protocol_is_400(client: TestClient, body: bytes) -> None:
    response = await client.post(f"{BASE}/clips", data=body, headers={**AUTH, "Content-Type": "application/json"})
    assert response.status == 400
    assert await response.json() == {"error": "bad_request"}


async def test_without_pyav_the_service_starts_and_only_the_clips_fail(
    client: TestClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    await upload(client, recording(range(120)))
    monkeypatch.setitem(sys.modules, "av", None)  # `import av` falla, como sin PyAV instalado
    response = await ask(client, (0, 1.0, 2.0))
    assert response.status == 500
    assert (await response.json())["error"] == "clips_unavailable"
    # PyAV se importa al cortar: sin él, el servicio se carga igual.
    probe = "import sys; sys.modules['av'] = None; import fuerza.__main__, fuerza.server; print('arranca')"
    result = subprocess.run([sys.executable, "-c", probe], cwd=ROOT, capture_output=True, text=True, timeout=60)
    assert (result.returncode, result.stdout.strip()) == (0, "arranca"), result.stderr


async def test_the_cut_goes_in_another_thread_and_holds_the_lock_of_its_session(
    client: TestClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    started, release = threading.Event(), threading.Event()

    def slow_cut(storage: Storage, session_id: str, requests: Any) -> clips.CutReport:
        started.set()
        assert release.wait(10)
        return clips.CutReport(live=False, files=(), recording_end=None, outcomes=())

    monkeypatch.setattr(server, "cut_clips", slow_cut)
    cutting = asyncio.ensure_future(client.post(f"{BASE}/clips", json={"clips": []}, headers=AUTH))
    putting: asyncio.Future[Any] | None = None
    try:
        assert await asyncio.to_thread(started.wait, 10)
        # El bucle sigue: hello contesta mientras se corta.
        assert (await client.get("/v1/hello")).status == 200
        # La subida de esa sesión, en cambio, espera a que acabe el corte: comparten el cerrojo.
        putting = asyncio.ensure_future(client.put(f"{BASE}/upload?offset=0", data=b"x", headers=AUTH))
        await asyncio.sleep(0.2)
        assert not putting.done()
    finally:
        release.set()
        await asyncio.wait([task for task in (cutting, putting) if task is not None], timeout=10)
    assert putting is not None
    assert (await cutting).status == 200
    assert (await putting).status == 200


# --------------------------------------------------------------------------------------------- el borrado


async def test_deleting_the_recording_keeps_the_clips_and_the_log(client: TestClient, home: Path) -> None:
    sessions = home / "sessions" / SESSION
    sessions.mkdir(parents=True)
    for name in ("live-1.lfz", "live-2.lfz", "upload.lfz", "upload.ok"):
        (sessions / name).write_bytes(b"x")
    Storage(home).log(SESSION, "live_connected")
    clip = clips_dir(home) / local_name(0)
    clip.parent.mkdir(parents=True)
    clip.write_bytes(b"un mp4")

    response = await client.delete(f"{BASE}/recording", headers=AUTH)
    assert (response.status, await response.json()) == (200, {"deleted": 4})
    assert sorted(path.name for path in sessions.iterdir()) == ["log.jsonl"]
    assert clip.read_bytes() == b"un mp4"
    (logged,) = [entry for entry in read_log(home, SESSION) if entry["event"] == "recording_deleted"]
    assert logged["files"] == ["upload.ok", "upload.lfz", "live-1.lfz", "live-2.lfz"]  # upload.ok, el primero

    # Otra vez, o de una sesión que no tiene nada: 0, sin crearle carpeta.
    response = await client.delete(f"{BASE}/recording", headers=AUTH)
    assert (response.status, await response.json()) == (200, {"deleted": 0})
    response = await client.delete("/v1/sessions/otra/recording", headers=AUTH)
    assert (response.status, await response.json()) == (200, {"deleted": 0})
    assert not (home / "sessions" / "otra").exists()
