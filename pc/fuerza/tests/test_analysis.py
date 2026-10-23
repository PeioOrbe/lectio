"""El detector en el servicio: la tubería entera sobre H.264 de verdad, el directo, la pasada del fichero y
`GET …/analysis` (contrato de la capa C1, §2; `protocol.md` §2.5 y §3.4).

El vídeo es `fixtures/escena-emulador.h264`, la escena sintética del emulador, **no vídeo del usuario**: en él no hay
nadie. La postura la pone el modelo de pega (`FakePoseBackend`) según el instante, con las sentadillas de palitos de
`synthetic.py`: así se prueba todo lo que hay detrás del modelo con fotogramas que de verdad se decodifican.
"""

from __future__ import annotations

import asyncio
import hashlib
import io
import json
import zipfile
from pathlib import Path
from typing import Any

import numpy as np
import pytest
import synthetic
from aiohttp import WSMsgType
from aiohttp.test_utils import TestClient
from support import AUTH, example_bytes, make_config, read_log, receive_json

from fuerza.clips import rotation_matrix
from fuerza.config import DETECTOR, ModelSpec
from fuerza import __version__
from fuerza.detector import Detector, DetectorUnavailable, analyzer_id, load_detector
from fuerza.detector import live as live_module
from fuerza.detector.filepass import analyze_upload
from fuerza.detector.frames import FrameDecoder
from fuerza.detector.models import ModelsError, check_models, ensure_models
from fuerza.detector.pose import FakePoseBackend, Pose
from fuerza.records import FLAG_KEY_FRAME, KIND_CONFIG, KIND_FRAME, Lfz1Header, encode_header, encode_record
from fuerza.server import create_app

SESSION = "7c1d2e3f-4a5b-4c6d-8e9f-0a1b2c3d4e5f"
BASE = f"/v1/sessions/{SESSION}"
FIXTURE = Path(__file__).parent / "fixtures" / "escena-emulador.h264"
START_CODE = b"\x00\x00\x00\x01"


def _scene() -> tuple[bytes, list[bytes]]:
    units = [START_CODE + unit for unit in FIXTURE.read_bytes().split(START_CODE)[1:]]
    config = b"".join(unit for unit in units if unit[4] & 0x1F in (7, 8))
    frames = [unit for unit in units if unit[4] & 0x1F in (1, 5)]
    return config, frames


CONFIG, FRAMES = _scene()


def pts(index: int) -> int:
    return round(index * 1_000_000 / 30)


def header(rotation: int = 270, mirrored: bool = True) -> Lfz1Header:
    return Lfz1Header(SESSION, 1920, 1080, rotation, mirrored, 30, 8_000_000, "2026-10-21T08:00:00Z")


def records(seconds: float) -> list[bytes]:
    """Los registros de una grabación de `seconds` s: el fixture en bucle a 30 fps, con un clave cada segundo."""
    parts = [encode_record(KIND_CONFIG, 0, 0, CONFIG)]
    for index in range(round(seconds * 30)):
        key = index % 30 == 0
        parts.append(encode_record(KIND_FRAME, FLAG_KEY_FRAME if key else 0, pts(index), FRAMES[index % 90]))
    return parts


def recording(seconds: float) -> bytes:
    return encode_header(header()) + b"".join(records(seconds))


def detector(poses: synthetic.Script | None = None) -> Detector:
    """El detector con el modelo de pega: la postura del guion en cada instante; sin guion, nadie."""
    backend = FakePoseBackend(poses.pose_at if poses is not None else lambda _pts: None)
    return Detector(backend=backend, id="fuerza-prueba+pega", thresholds_hash="h-prueba")


# --------------------------------------------------------------------------------------------- la tubería entera


def test_the_whole_pipeline_over_the_emulator_scene_finds_nobody(tmp_path: Path) -> None:
    # Decodifica de verdad, analiza a 15 fps y no encuentra a nadie: el analyzer, algún progress y ninguna rep.
    path = tmp_path / "upload.lfz"
    path.write_bytes(recording(6.0))
    fake = detector()
    events, stats = analyze_upload(path, fake)
    assert events[0] == {"type": "analyzer", "id": "fuerza-prueba+pega", "thresholdsHash": "h-prueba"}
    assert [event["type"] for event in events[1:]] == ["progress"] * (len(events) - 1)
    assert events[-1] == {"type": "progress", "analyzedUpToMicros": pts(179)}  # el último fotograma
    assert stats["decoded"] == 180 and stats["decodeErrors"] == 0
    assert fake.backend.calls == stats["analyzed"] == 90  # 6 s a 15 fps  # type: ignore[attr-defined]
    promised = [event["analyzedUpToMicros"] for event in events[1:]]
    assert promised == sorted(promised)


def test_the_frames_are_turned_upright_and_unmirrored_like_the_clips() -> None:
    def decoded(rotation: int, mirrored: bool) -> Any:
        decoder = FrameDecoder(header(rotation, mirrored), DETECTOR.analysis_fps)
        frames = decoder.feed(KIND_CONFIG, 0, CONFIG)
        frames += decoder.feed(KIND_FRAME, 0, FRAMES[0])
        frames += decoder.flush()
        return frames[0].image()

    plain = decoded(0, False)
    assert plain.shape == (1080, 1920, 3)
    # La rotación es la de la matriz del clip (`clips.rotation_matrix`, la de Android): el punto (p, q) del fotograma
    # codificado se ve de pie en (a·p + c·q + x, b·p + d·q + y). Aquí, para un píxel cualquiera.
    for degrees in (90, 180, 270):
        upright = decoded(degrees, False)
        a, b, _, c, d, _, x, y, _ = rotation_matrix(degrees, 1920, 1080)
        for p, q in ((700, 300), (5, 1070), (1915, 2)):
            # Un píxel ocupa [p, p+1) × [q, q+1): se lleva su centro, en coma fija 16.16 como la matriz.
            col = (a * (2 * p + 1) + c * (2 * q + 1) + 2 * x) // 0x20000
            row = (b * (2 * p + 1) + d * (2 * q + 1) + 2 * y) // 0x20000
            assert np.array_equal(upright[row, col], plain[q, p]), (degrees, p, q)
    # Y el espejo, deshecho de izquierda a derecha ya de pie.
    assert np.array_equal(decoded(270, True), decoded(270, False)[:, ::-1])


# --------------------------------------------------------------------------------------------- el servicio


async def make(aiohttp_client: Any, home: Path, fake: Detector | None, **overrides: Any) -> TestClient:
    return await aiohttp_client(create_app(make_config(home, **overrides), detector=fake))


async def upload(client: TestClient, data: bytes) -> None:
    response = await client.put(f"{BASE}/upload?offset=0", data=io.BytesIO(data), headers=AUTH)
    assert response.status == 200
    body = {"bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}
    response = await client.post(f"{BASE}/upload/complete", json=body, headers=AUTH)
    assert response.status == 200


async def analysis(client: TestClient) -> tuple[int, dict[str, Any]]:
    response = await client.get(f"{BASE}/analysis", headers=AUTH)
    return response.status, await response.json()


async def finished(client: TestClient) -> dict[str, Any]:
    for _ in range(600):
        status, body = await analysis(client)
        assert status == 200, body
        if body["state"] in ("done", "failed"):
            return body
        await asyncio.sleep(0.02)
    raise AssertionError(f"la pasada del fichero no acabó: {body}")


async def live_session(client: TestClient, data: list[bytes]) -> list[dict[str, Any]]:
    """Una sesión por el directo: la cabecera, los registros y el stop; lo que manda el PC hasta el ack final."""
    received = []
    async with client.ws_connect(f"{BASE}/live", headers=AUTH) as ws:
        await ws.send_bytes(encode_header(header()))
        for part in data:
            await ws.send_bytes(part)
        await ws.send_str(json.dumps({"type": "stop", "recordedDurationMicros": None, "records": 0, "bytes": 0}))
        while True:
            message = await receive_json(ws)
            received.append(message)
            if message.get("final"):
                break
        assert (await ws.receive(timeout=5)).type in (WSMsgType.CLOSE, WSMsgType.CLOSED)
    return [message for message in received if message["type"] != "ack"]


async def test_the_live_and_the_file_give_the_same_events(aiohttp_client: Any, tmp_path: Path) -> None:
    # Criterio 2 de la fase: la misma grabación, por el directo y subida después, da el mismo registro.
    poses = synthetic.squats(5, before=2.0)
    data = records(poses.duration)
    live = await make(aiohttp_client, tmp_path / "directo", detector(poses))
    in_live = await live_session(live, data)
    upload_client = await make(aiohttp_client, tmp_path / "fichero", detector(poses))
    await upload(upload_client, encode_header(header()) + b"".join(data))
    done = await finished(upload_client)
    assert done["state"] == "done"
    in_file = [{"type": "analyzer", **done["analyzer"]}, *done["events"]]

    def reps(events: list[dict[str, Any]]) -> list[dict[str, Any]]:
        return [event for event in events if event["type"] == "rep"]

    assert in_live[0] == in_file[0] == {"type": "analyzer", "id": "fuerza-prueba+pega", "thresholdsHash": "h-prueba"}
    assert len(reps(in_file)) == 5 and all(rep["exercise"] == "SQUAT" for rep in reps(in_file))
    assert reps(in_live) == reps(in_file)
    last = pts(len(data) - 2)  # el último fotograma (el primer registro es la configuración)
    assert in_live[-1] == in_file[-1] == {"type": "progress", "analyzedUpToMicros": last}


async def test_a_live_that_falls_behind_does_not_promise_the_end(
    aiohttp_client: Any, tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    # Si el análisis se queda atrás, el fichero sigue igual, y el progress final dice hasta dónde llegó: la tableta no
    # puede dar la sesión por completa con lo del directo (contrato de la C1, §2).
    # Menos que un fotograma: se queda atrás en el primero, sin depender de lo que tarde el hilo.
    monkeypatch.setattr(live_module.config, "LIVE_QUEUE_MAX_BYTES", 1_000)
    poses = synthetic.squats(5, before=2.0)
    data = records(poses.duration)
    client = await make(aiohttp_client, tmp_path, detector(poses))
    events = await live_session(client, data)
    final = events[-1]
    assert final["type"] != "progress" or final["analyzedUpToMicros"] < pts(len(data) - 2)
    assert any(entry["event"] == "analysis_live_behind" for entry in read_log(tmp_path, SESSION))
    assert (tmp_path / "sessions" / SESSION / "live-1.lfz").read_bytes() == encode_header(header()) + b"".join(data)


async def test_the_states_of_the_file_pass(aiohttp_client: Any, tmp_path: Path) -> None:
    client = await make(aiohttp_client, tmp_path, detector(synthetic.squats(2)))
    assert await analysis(client) == (404, {"error": "no_recording"})
    data = recording(synthetic.squats(2).duration)
    await upload(client, data)
    done = await finished(client)
    assert done["state"] == "done"
    assert [event["type"] for event in done["events"]].count("rep") == 2
    folder = tmp_path / "sessions" / SESSION
    ok = json.loads((folder / "analysis.ok").read_bytes())
    assert (ok["state"], ok["sha256"]) == ("done", hashlib.sha256(data).hexdigest())
    # Otra subida encima deja el análisis sin valor desde su primer PUT.
    response = await client.put(f"{BASE}/upload?offset={len(data)}", data=b"\x00", headers=AUTH)
    assert response.status == 200
    assert not (folder / "analysis.ok").exists() and not (folder / "analysis.jsonl").exists()
    assert await analysis(client) == (404, {"error": "no_recording"})


async def test_deleting_the_recording_deletes_its_analysis(aiohttp_client: Any, tmp_path: Path) -> None:
    client = await make(aiohttp_client, tmp_path, detector())
    await upload(client, recording(2.0))
    assert (await finished(client))["state"] == "done"
    response = await client.delete(f"{BASE}/recording", headers=AUTH)
    assert await response.json() == {"deleted": 4}  # analysis.ok, analysis.jsonl, upload.ok y upload.lfz
    assert await analysis(client) == (404, {"error": "no_recording"})


async def test_a_file_that_does_not_decode_is_failed_and_stays_so(aiohttp_client: Any, tmp_path: Path) -> None:
    # sample.lfz tiene una cabecera buena y payloads inventados: no se decodifica nada.
    client = await make(aiohttp_client, tmp_path, detector())
    await upload(client, example_bytes("sample.lfz"))
    failed = await finished(client)
    assert failed["state"] == "failed" and "decodifica" in failed["reason"]
    ok = json.loads((tmp_path / "sessions" / SESSION / "analysis.ok").read_bytes())
    assert ok["state"] == "failed"


async def test_the_service_picks_up_what_was_left_unanalyzed(aiohttp_client: Any, tmp_path: Path) -> None:
    # Una subida con su upload.ok y sin análisis (el servicio se paró, o no tenía detector): al arrancar, se analiza.
    data = recording(2.0)
    folder = tmp_path / "sessions" / SESSION
    folder.mkdir(parents=True)
    (folder / "upload.lfz").write_bytes(data)
    (folder / "upload.ok").write_text(json.dumps({"bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}))
    client = await make(aiohttp_client, tmp_path, detector())
    assert (await finished(client))["state"] == "done"


async def test_without_a_detector_or_in_the_replay_it_says_unavailable(aiohttp_client: Any, tmp_path: Path) -> None:
    client = await make(aiohttp_client, tmp_path, None)
    assert await analysis(client) == (200, {"state": "unavailable"})
    # Y el directo, como siempre: ningún analyzer (el hello tampoco cambia).
    events = await live_session(client, records(1.0))
    assert events == []


# --------------------------------------------------------------------------------------------- los modelos


def spec(payload: bytes) -> tuple[ModelSpec, bytes]:
    """Un modelo de mentira: un zip con un ONNX inventado dentro, y su especificación."""
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as bundle:
        bundle.writestr("dentro/end2end.onnx", payload)
        bundle.writestr("dentro/otro.json", "{}")
    data = buffer.getvalue()
    model = ModelSpec(
        name="modelo", urls=("https://uno.invalid/m.zip", "https://dos.invalid/m.zip"),
        zip_sha256=hashlib.sha256(data).hexdigest(), zip_bytes=len(data), member="dentro/end2end.onnx",
        sha256=hashlib.sha256(payload).hexdigest(), input_size=(1, 1),
    )
    return model, data


def test_the_models_are_downloaded_checked_and_not_downloaded_twice(tmp_path: Path) -> None:
    model, data = spec(b"onnx de mentira")
    opened: list[str] = []

    def opener(url: str) -> io.BytesIO:
        opened.append(url)
        if url.startswith("https://uno"):
            raise OSError("no responde")  # la primera URL falla: se baja de la réplica
        return io.BytesIO(data)

    target = tmp_path / "modelos"
    ensure_models(target, (model,), say=lambda _: None, opener=opener)
    assert (target / "modelo.onnx").read_bytes() == b"onnx de mentira"
    assert sorted(path.name for path in target.iterdir()) == ["modelo.onnx"]  # ni el zip ni el .part
    check_models(target, (model,))
    ensure_models(target, (model,), say=lambda _: None, opener=opener)
    assert len(opened) == 2


def test_a_model_that_is_not_the_pinned_one_is_refused(tmp_path: Path) -> None:
    model, data = spec(b"onnx de mentira")
    tampered, _ = spec(b"otro onnx")
    wrong = ModelSpec(**{**model.__dict__, "sha256": tampered.sha256})
    with pytest.raises(ModelsError):
        ensure_models(tmp_path, (wrong,), say=lambda _: None, opener=lambda _url: io.BytesIO(data))
    assert not (tmp_path / "modelo.onnx").exists()
    (tmp_path / "modelo.onnx").write_bytes(b"cambiado a mano")
    with pytest.raises(ModelsError):
        check_models(tmp_path, (model,))


def test_the_uncalibrated_detector_says_so_in_its_analyzer() -> None:
    # Sin calibrar, la tableta no hace definitiva ninguna sesión que analice (protocol.md §3.4): ni en el directo ni en
    # la pasada del fichero, que usan los dos este id. Desde la C2a, con el lector de los discos al final.
    assert analyzer_id() == (
        "uncalibrated/fuerza-" + __version__ + "+rtmpose-m-body7-256x192-e48f03d0+discos-grosor1"
    )


def test_without_models_the_service_does_not_analyze_and_says_why(tmp_path: Path) -> None:
    with pytest.raises(DetectorUnavailable, match="python -m fuerza models"):
        load_detector(tmp_path)


def test_a_pose_has_its_seventeen_points() -> None:
    with pytest.raises(ValueError):
        Pose(((0.0, 0.0, 1.0),) * 16)


# --------------------------------------------------------------------------------------------- la carga (capa C2a)


def disc_scene() -> tuple[object, object, bytes]:
    """Dos series de dos sentadillas en el rack, con los discos de 20 + 10 por lado, grabadas en H.264 (`libx264`) con la
    barra y los discos en la cabecera: la escena sintética de `discscene.py`, no vídeo de nadie. A media resolución
    (540 × 640, con su f) y a 15 fps, que es lo que se analiza: aquí se compara el directo con el fichero, no se mide."""
    import discscene

    scene = discscene.Rig(cam=discscene.Cam(width=540, height=640, f=345.0, cy=480.0))
    rack = discscene.Rack(scene, scene.rack_bar((20.0, 10.0), (20.0, 10.0)))
    script = discscene.rack_session(rack, rest=2.0)
    for _ in range(2):
        (script.hold(1.0, rack.gripped()).then(1.5, rack.unrack).hold(1.5, rack.back())
         .then(2.0, rack.squat).hold(0.6, rack.back()).then(2.0, rack.squat).hold(0.6, rack.back())
         .then(1.2, rack.rerack).hold(0.4, rack.gripped()).hold(0.6, rack.released()).hold(2.5, rack.empty()))
    return scene, script, discscene.encode_lfz(scene, script, session=SESSION, fps=15)


def disc_detector(scene: object, script: object) -> Detector:
    import dataclasses

    from fuerza.config import DISC_READER

    backend = FakePoseBackend(lambda pts: scene.seen(script.at(pts / 1_000_000)))  # type: ignore[attr-defined]
    return Detector(backend=backend, id="fuerza-prueba+pega+discos", thresholds_hash="h-prueba",
                    disc_settings=dataclasses.replace(DISC_READER, focal_px=345.0))


async def live_lfz(client: TestClient, data: bytes) -> list[dict[str, Any]]:
    """Una sesión por el directo con una grabación `LFZ1` entera: su cabecera, sus registros y el stop."""
    from fuerza.records import Lfz1Reader

    reader = Lfz1Reader(io.BytesIO(data))
    received = []
    async with client.ws_connect(f"{BASE}/live", headers=AUTH) as ws:
        await ws.send_bytes(reader.header_bytes)
        for record in reader:
            await ws.send_bytes(encode_record(record.kind, record.flags, record.pts_micros, record.payload))
        await ws.send_str(json.dumps({"type": "stop", "recordedDurationMicros": None, "records": 0, "bytes": 0}))
        while True:
            message = await receive_json(ws)
            received.append(message)
            if message.get("final"):
                break
    return [message for message in received if message["type"] != "ack"]


async def test_the_live_and_the_file_give_the_same_loads(aiohttp_client: Any, tmp_path: Path) -> None:
    # Criterio 2 de la fase, con el lector de los discos: los mismos `load` por el directo de una conexión sin huecos y
    # por la pasada del fichero; ninguno rompe la promesa; y el de cada serie, antes de su primera rep.
    scene, script, data = disc_scene()
    live = await make(aiohttp_client, tmp_path / "directo", disc_detector(scene, script))
    in_live = await live_lfz(live, data)
    upload_client = await make(aiohttp_client, tmp_path / "fichero", disc_detector(scene, script))
    await upload(upload_client, data)
    done = await finished(upload_client)
    assert done["state"] == "done"
    in_file = done["events"]

    def of(events: list[dict[str, Any]], kind: str) -> list[dict[str, Any]]:
        return [event for event in events if event["type"] == kind]

    loads = of(in_file, "load")
    assert loads and of(in_live, "load") == loads
    assert of(in_live, "rep") == of(in_file, "rep")
    for events in (in_live, in_file):
        promised = 0
        for event in events:
            if event["type"] == "progress":
                assert event["analyzedUpToMicros"] >= promised
                promised = event["analyzedUpToMicros"]
            elif event["type"] == "load":
                assert event["atMicros"] >= promised
            elif event["type"] == "rep":
                assert event["startMicros"] >= promised
    # Cada serie, en su tramo del guion: 5 s de sesión en el rack y 13,9 por serie.
    reps = of(in_file, "rep")
    for start, end in ((5_000_000, 18_900_000), (18_900_000, 32_800_000)):
        inside = [rep for rep in reps if start <= rep["startMicros"] < end]
        assert inside, (start, [rep["startMicros"] for rep in reps])
        before = [load for load in loads if load["atMicros"] < inside[0]["startMicros"]]
        assert before and before[-1]["leftKg"] == [20.0, 10.0] and before[-1]["atMicros"] >= start - 3_000_000
    ok = json.loads((tmp_path / "fichero" / "sessions" / SESSION / "analysis.ok").read_bytes())
    assert ok["state"] == "done"


async def test_an_analysis_by_another_analyzer_is_done_again_at_startup(aiohttp_client: Any, tmp_path: Path) -> None:
    # G863, cerrado el 22-10-2026: un `analysis.ok` de otro analizador para el mismo SHA-256 —el de la C1, sin `load`—
    # se sirve tal cual hasta que le toca, y al arrancar se vuelve a analizar con el de ahora. Así las grabaciones que
    # la tableta conserva se analizan otra vez con cada detector mejor. Con el mismo analizador, en cambio, no se
    # repite: otro arranque no vuelve a pasarla.
    data = recording(2.0)
    folder = tmp_path / "sessions" / SESSION
    folder.mkdir(parents=True)
    (folder / "upload.lfz").write_bytes(data)
    digest = hashlib.sha256(data).hexdigest()
    (folder / "upload.ok").write_text(json.dumps({"bytes": len(data), "sha256": digest}))
    old = {"id": "uncalibrated/fuerza-0.1.0+rtmpose-m-body7-256x192-e48f03d0", "thresholdsHash": "h-c1"}
    lines = [{"type": "analyzer", **old}, {"type": "progress", "analyzedUpToMicros": 1_000_000}]
    (folder / "analysis.jsonl").write_text("".join(json.dumps(line) + "\n" for line in lines), encoding="utf-8")
    (folder / "analysis.ok").write_text(json.dumps({"state": "done", "analyzer": old, "sha256": digest}))
    client = await make(aiohttp_client, tmp_path, detector())
    body = await finished(client)
    for _ in range(600):
        if body["state"] == "done" and body["analyzer"]["id"] == "fuerza-prueba+pega":
            break
        await asyncio.sleep(0.02)
        _, body = await analysis(client)
    assert body["analyzer"] == {"id": "fuerza-prueba+pega", "thresholdsHash": "h-prueba"}
    assert [event for event in body["events"] if event["type"] == "progress"]
    restarted = [entry for entry in read_log(tmp_path, SESSION) if entry["event"] == "analysis_restarted"]
    assert [entry["previous"] for entry in restarted] == [old]
    # Otro arranque, con el mismo analizador: ya está, y no se repite.
    await make(aiohttp_client, tmp_path, detector())
    await asyncio.sleep(0.2)
    started = [entry for entry in read_log(tmp_path, SESSION) if entry["event"] == "analysis_started"]
    assert len(started) == 1
