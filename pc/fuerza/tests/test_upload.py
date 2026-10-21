"""La subida de la grabación entera (`protocol.md` §2.3; contrato §4.4, §5.3 y §5.9)."""

from __future__ import annotations

import asyncio
import contextlib
import errno
import hashlib
import io
import json
import os
from collections.abc import AsyncIterator
from pathlib import Path
from typing import Any

import pytest
from aiohttp.test_utils import TestClient
from support import AUTH, SAMPLE_ID, TOKEN, example_bytes, example_json, read_log, session_dir, wait_for_event

from fuerza.server import STATE
from fuerza.storage import Storage

UPLOAD = f"/v1/sessions/{SAMPLE_ID}/upload"
COMPLETE = f"{UPLOAD}/complete"


def upload_file(home: Path) -> Path:
    return session_dir(home) / "upload.lfz"


async def put(client: TestClient, offset: int, body: Any) -> Any:
    return await client.put(f"{UPLOAD}?offset={offset}", data=body, headers=AUTH)


async def received(client: TestClient) -> int:
    response = await client.get(UPLOAD, headers=AUTH)
    assert response.status == 200
    body = await response.json()
    assert body.keys() == example_json("upload-status.json").keys()
    return body["received"]


# --------------------------------------------------------------------------------------------- PUT


async def test_nothing_uploaded_is_zero_and_asking_leaves_no_trace(client: TestClient, home: Path) -> None:
    assert await received(client) == 0
    assert not session_dir(home).exists()


async def test_puts_append_at_the_offset_the_pc_has(client: TestClient, home: Path) -> None:
    sample = example_bytes("sample.lfz")
    response = await put(client, 0, sample[:100])
    assert (response.status, await response.json()) == (200, {"received": 100})
    assert await received(client) == 100
    response = await put(client, 100, sample[100:])
    assert (response.status, await response.json()) == (200, {"received": len(sample)})
    assert upload_file(home).read_bytes() == sample
    puts = [entry for entry in read_log(home) if entry["event"] == "upload_put"]
    assert [(p["offset"], p["bytes"], p["received"], p["ended"]) for p in puts] == [
        (0, 100, 100, "complete"),
        (100, len(sample) - 100, len(sample), "complete"),
    ]


@pytest.mark.parametrize("offset", [0, 50, 99, 101, 10**12])
async def test_a_put_at_another_offset_is_409_and_writes_nothing(client: TestClient, home: Path, offset: int) -> None:
    await put(client, 0, b"a" * 100)
    response = await put(client, offset, b"b" * 10)
    assert response.status == 409
    assert await response.json() == {"received": 100}
    assert upload_file(home).read_bytes() == b"a" * 100


async def test_a_body_bigger_than_one_mib_is_streamed_to_disk(client: TestClient, home: Path) -> None:
    # Con `request.read()` y el client_max_size de fábrica, esto sería un 413 (contrato §5.3).
    body = bytes(range(256)) * (3 * 4096) + b"!"
    response = await put(client, 0, io.BytesIO(body))
    assert (response.status, await response.json()) == (200, {"received": len(body)})
    assert upload_file(home).read_bytes() == body


@pytest.mark.parametrize(
    "query", ["", "?offset=", "?offset=-1", "?offset=abc", "?offset=1.5", "?offset=+5", "?offset=%205", "?offset=٣"]
)
async def test_a_put_without_a_valid_offset_is_400(client: TestClient, home: Path, query: str) -> None:
    response = await client.put(f"{UPLOAD}{query}", data=b"x", headers=AUTH)
    assert response.status == 400
    assert await response.json() == {"error": "bad_offset"}
    assert not upload_file(home).exists()


async def test_two_puts_at_the_same_time_one_writes_and_the_other_is_409(client: TestClient, home: Path) -> None:
    release = asyncio.Event()
    first_body = b"a" * 300_000

    async def held_body() -> AsyncIterator[bytes]:
        yield first_body[:1000]  # con esto llegan las cabeceras y el PUT entra
        await release.wait()
        yield first_body[1000:]

    first = asyncio.ensure_future(put(client, 0, held_body()))
    second: asyncio.Future[Any] | None = None
    try:
        # El primero ya está dentro, con el cerrojo, esperando su cuerpo.
        lock = client.server.app[STATE].session_lock(SAMPLE_ID)
        for _ in range(300):
            if lock.locked():
                break
            await asyncio.sleep(0.01)
        assert lock.locked()
        second = asyncio.ensure_future(put(client, 0, b"b" * 1000))
        # Sin cerrojo, el segundo no esperaría: contestaría en este tiempo (un 409 por los 1000 bytes del primero, o
        # un 200 si llegara antes de que el primero escribiera).
        await asyncio.sleep(0.2)
        assert not second.done()
    finally:
        # Pase lo que pase, el primero acaba su cuerpo: si no, un fallo aquí dejaría colgado el cierre del servidor.
        release.set()
        pending = [task for task in (first, second) if task is not None]
        await asyncio.wait(pending, timeout=10)
    assert second is not None
    first_response, second_response = first.result(), second.result()
    assert (first_response.status, await first_response.json()) == (200, {"received": len(first_body)})
    assert (second_response.status, await second_response.json()) == (409, {"received": len(first_body)})
    assert upload_file(home).read_bytes() == first_body


async def raw_put(client: TestClient, offset: int, declared: int, sent: bytes) -> tuple[asyncio.StreamReader, Any]:
    """Un PUT escrito a mano que anuncia `declared` bytes y manda `sent`: lo que aiohttp como cliente no deja hacer."""
    reader, writer = await asyncio.open_connection(client.server.host, client.server.port)
    head = (
        f"PUT {UPLOAD}?offset={offset} HTTP/1.1\r\nHost: pc\r\nAuthorization: Bearer {TOKEN}\r\n"
        f"Content-Type: application/octet-stream\r\nContent-Length: {declared}\r\n\r\n"
    )
    writer.write(head.encode("ascii") + sent)
    await writer.drain()
    return reader, writer


async def test_a_body_that_stops_arriving_keeps_what_came_and_frees_the_session(
    make_client: Any, home: Path
) -> None:
    client = await make_client(body_idle_timeout=0.3)
    reader, writer = await raw_put(client, 0, declared=100, sent=b"y" * 40)
    response = await asyncio.wait_for(reader.read(), timeout=5)
    writer.close()
    with contextlib.suppress(ConnectionError):
        await writer.wait_closed()
    assert response.startswith(b"HTTP/1.1 408")
    assert json.loads(response.split(b"\r\n\r\n", 1)[1]) == {"error": "body_timeout", "received": 40}
    # Lo que llegó se queda, y la sesión no se queda bloqueada: la siguiente subida sigue desde ahí.
    assert await received(client) == 40
    response = await put(client, 40, b"z" * 60)
    assert (response.status, await response.json()) == (200, {"received": 100})
    assert upload_file(home).read_bytes() == b"y" * 40 + b"z" * 60


async def test_a_body_cut_by_a_disconnect_keeps_what_came(client: TestClient, home: Path) -> None:
    _, writer = await raw_put(client, 0, declared=100, sent=b"y" * 40)
    await asyncio.sleep(0.1)
    writer.close()
    await writer.wait_closed()
    entry = (await wait_for_event(home, "upload_put"))[0]
    # Con run_app, leer lanza y es «cut: …»; el servidor de pruebas de aiohttp cancela la tarea, y es «cancelled».
    assert entry["ended"] == "cancelled" or entry["ended"].startswith("cut")
    assert (entry["bytes"], entry["received"]) == (40, 40)
    assert await received(client) == 40


async def test_a_disk_that_cannot_be_written_is_500_storage(
    client: TestClient, home: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    def no_space(self: Storage, session_id: str) -> Path:
        raise OSError(errno.ENOSPC, "No queda espacio en el disco")

    monkeypatch.setattr(Storage, "ensure_session_dir", no_space)
    response = await put(client, 0, b"x" * 10)
    assert response.status == 500
    body = await response.json()
    assert body["error"] == "storage"
    assert "espacio" in body["message"]


# --------------------------------------------------------------------------------------------- complete


async def upload_sample(client: TestClient) -> bytes:
    sample = example_bytes("sample.lfz")
    response = await put(client, 0, sample)
    assert response.status == 200
    return sample


async def test_complete_with_the_right_size_and_sha_is_ok_and_repeatable(client: TestClient, home: Path) -> None:
    sample = await upload_sample(client)
    for _ in range(2):  # la respuesta de un `complete` se puede perder: repetirlo da lo mismo
        response = await client.post(COMPLETE, json=example_json("complete.json"), headers=AUTH)
        assert response.status == 200
        assert await response.json() == example_json("complete-ok.json")
    assert upload_file(home).read_bytes() == sample
    assert [e["event"] for e in read_log(home)].count("upload_complete") == 2


async def test_complete_accepts_the_sha_in_uppercase(client: TestClient) -> None:
    await upload_sample(client)
    body = example_json("complete.json")
    response = await client.post(COMPLETE, json={**body, "sha256": body["sha256"].upper()}, headers=AUTH)
    assert response.status == 200


@pytest.mark.parametrize(
    "change",
    [
        {"sha256": hashlib.sha256(b"otra cosa").hexdigest()},
        {"bytes": 381},
        {"bytes": 383},
    ],
    ids=["otro sha", "un byte menos", "un byte más"],
)
async def test_complete_that_does_not_match_truncates_to_zero(
    client: TestClient, home: Path, change: dict[str, object]
) -> None:
    await upload_sample(client)
    response = await client.post(COMPLETE, json={**example_json("complete.json"), **change}, headers=AUTH)
    assert response.status == 422
    assert await response.json() == example_json("complete-mismatch.json")
    assert upload_file(home).read_bytes() == b""
    assert await received(client) == 0
    mismatch = (await wait_for_event(home, "upload_mismatch"))[0]
    assert mismatch["actual"]["bytes"] == len(example_bytes("sample.lfz"))
    # La siguiente subida empieza de cero y acaba bien (G747).
    await upload_sample(client)
    response = await client.post(COMPLETE, json=example_json("complete.json"), headers=AUTH)
    assert response.status == 200


async def test_a_complete_that_matches_leaves_upload_ok_and_a_put_or_a_mismatch_removes_it(
    client: TestClient, home: Path
) -> None:
    # upload.ok dice que upload.lfz es la grabación entera, y entonces los clips salen de ahí (protocol.md §2.4).
    ok = session_dir(home) / "upload.ok"
    sample = await upload_sample(client)
    assert (await client.post(COMPLETE, json=example_json("complete.json"), headers=AUTH)).status == 200
    assert json.loads(ok.read_bytes()) == example_json("complete.json")
    # Un complete que no cuadra la quita, con lo subido.
    wrong = {**example_json("complete.json"), "sha256": hashlib.sha256(b"otra cosa").hexdigest()}
    assert (await client.post(COMPLETE, json=wrong, headers=AUTH)).status == 422
    assert not ok.exists()
    await upload_sample(client)
    assert (await client.post(COMPLETE, json=example_json("complete.json"), headers=AUTH)).status == 200
    # Un PUT que no escribe (409) no la toca; uno que escribe, sí: upload.lfz deja de ser lo que cuadró.
    assert (await put(client, 0, b"z")).status == 409
    assert ok.exists()
    assert (await put(client, len(sample), b"z")).status == 200
    assert not ok.exists()


async def test_complete_takes_upload_lfz_to_disk_before_upload_ok(
    client: TestClient, home: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    # Lo que upload.ok certifica tiene que estar en el disco antes que ella, y no solo en la caché del sistema: si no,
    # un PC que se apaga de golpe tras el 200 vuelve con upload.lfz de su tamaño y ceros al final, upload.ok lo da por
    # bueno y los clips salen de ahí.
    await upload_sample(client)
    steps: list[tuple[str, os.stat_result | None]] = []
    fsync, mark = os.fsync, Storage.mark_upload_ok

    def recorded_fsync(descriptor: int) -> None:
        steps.append(("fsync", os.fstat(descriptor)))
        fsync(descriptor)

    def recorded_mark(self: Storage, session_id: str, size: int, sha256: str) -> None:
        steps.append(("upload.ok", None))
        mark(self, session_id, size, sha256)

    monkeypatch.setattr(os, "fsync", recorded_fsync)
    monkeypatch.setattr(Storage, "mark_upload_ok", recorded_mark)
    response = await client.post(COMPLETE, json=example_json("complete.json"), headers=AUTH)
    assert response.status == 200
    before = steps[: steps.index(("upload.ok", None))]
    assert any(stat is not None and os.path.samestat(stat, os.stat(upload_file(home))) for _, stat in before)


async def test_complete_without_anything_uploaded_is_a_mismatch(client: TestClient) -> None:
    response = await client.post(COMPLETE, json=example_json("complete.json"), headers=AUTH)
    assert response.status == 422
    assert await response.json() == {"error": "mismatch", "received": 0}


@pytest.mark.parametrize(
    "body",
    [
        b"no es JSON",
        b"",
        b"[]",
        b'{"bytes": -1, "sha256": "' + b"0" * 64 + b'"}',
        b'{"bytes": true, "sha256": "' + b"0" * 64 + b'"}',
        b'{"bytes": 1.0, "sha256": "' + b"0" * 64 + b'"}',
        b'{"bytes": 382, "sha256": "abc"}',
        b'{"bytes": 382, "sha256": "' + b"g" * 64 + b'"}',
        b'{"sha256": "' + b"0" * 64 + b'"}',
        b'{"bytes": 382}',
    ],
    ids=[
        "no JSON", "vacío", "lista", "negativo", "booleano", "decimal",
        "sha corto", "sha no hex", "sin bytes", "sin sha",
    ],
)
async def test_complete_with_a_bad_body_is_400(client: TestClient, home: Path, body: bytes) -> None:
    await upload_sample(client)
    response = await client.post(COMPLETE, data=body, headers={**AUTH, "Content-Type": "application/json"})
    assert response.status == 400
    assert await response.json() == {"error": "bad_request"}
    # Un cuerpo que no se entiende no toca lo subido.
    assert upload_file(home).stat().st_size == len(example_bytes("sample.lfz"))
