"""El directo por WebSocket (`protocol.md` §3; contrato §3.1, §5.3 y §5.9)."""

from __future__ import annotations

import contextlib
import errno
import hashlib
import json
from collections.abc import Callable
from pathlib import Path
from typing import Any, BinaryIO

import pytest
from aiohttp import WSMsgType
from aiohttp.test_utils import TestClient
from support import (
    AUTH,
    SAMPLE_BOUNDS,
    SAMPLE_ID,
    events,
    example_bytes,
    example_json,
    expect_close,
    read_log,
    receive_json,
    receive_until_final,
    sample_parts,
    session_dir,
    wait_for_event,
)

from fuerza.records import encode_record
from fuerza.storage import Storage

LIVE = f"/v1/sessions/{SAMPLE_ID}/live"
EMPTY_SHA256 = hashlib.sha256(b"").hexdigest()


def live_file(home: Path, index: int = 1) -> Path:
    return session_dir(home) / f"live-{index}.lfz"


def stop_message() -> str:
    return json.dumps(example_json("stop.json"))


async def send_sample(ws: Any) -> None:
    for part in sample_parts():
        await ws.send_bytes(part)


# --------------------------------------------------------------------------------------------- la sesión entera


async def test_a_whole_session_ends_with_the_final_ack_and_a_copy_byte_for_byte(client: TestClient, home: Path) -> None:
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        await send_sample(ws)
        await ws.send_str(json.dumps(example_json("gap.json")))
        await ws.send_str(stop_message())
        _, final = await receive_until_final(ws)
        assert final == example_json("ack-final.json")
        await expect_close(ws, 1000)
    # La copia del PC es el fichero de la tableta: es lo que permite no subirla (G803).
    assert live_file(home).read_bytes() == example_bytes("sample.lfz")
    await wait_for_event(home, "live_closed")
    assert events(home) == [
        "live_connected",
        "live_header",
        "live_gap",
        "live_stop",
        "live_final_ack",
        "live_closed",
    ]
    log = {entry["event"]: entry for entry in read_log(home)}
    assert log["live_header"]["header"]["sessionId"] == SAMPLE_ID
    assert log["live_header"]["file"] == "live-1.lfz"
    assert log["live_gap"]["afterPtsMicros"] == 33333
    assert log["live_stop"]["tablet"] == {"recordedDurationMicros": 66667, "records": 4, "bytes": SAMPLE_BOUNDS[-1]}
    assert log["live_final_ack"]["sha256"] == final["sha256"]
    closed = log["live_closed"]
    assert (closed["reason"], closed["records"], closed["bytes"], closed["gaps"]) == ("stop", 4, SAMPLE_BOUNDS[-1], 1)


async def test_periodic_acks_count_records_bytes_and_the_last_frame(make_client: Any, home: Path) -> None:
    client = await make_client(ack_interval=0.0)
    header, *records = sample_parts()
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        await ws.send_bytes(header)
        acks = []
        for record in records:
            await ws.send_bytes(record)
            acks.append(await receive_json(ws))
        assert acks[2] == example_json("ack.json")
        assert [ack["records"] for ack in acks] == [1, 2, 3, 4]
        assert [ack["bytes"] for ack in acks] == list(SAMPLE_BOUNDS[2:])
        # El registro de configuración no es un fotograma: tras él, todavía no hay ninguno.
        assert [ack["lastPtsMicros"] for ack in acks] == [None, 0, 33333, 66667]
        assert all("final" not in ack and "sha256" not in ack for ack in acks)
        await ws.send_str(stop_message())
        assert (await receive_json(ws)) == example_json("ack-final.json")


async def test_there_is_at_most_one_periodic_ack_per_interval(make_client: Any) -> None:
    client = await make_client(ack_interval=3600.0)
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        await send_sample(ws)
        await ws.send_str(stop_message())
        # Lo primero que llega es el ack final: dentro del intervalo no hubo ninguno periódico.
        assert (await receive_json(ws)) == example_json("ack-final.json")


async def test_a_record_bigger_than_the_aiohttp_default_limit_is_accepted(make_client: Any, home: Path) -> None:
    # 5 MiB: con los 4 MiB de fábrica de aiohttp esto cerraría con 1009 (contrato §5.3).
    client = await make_client(ack_interval=0.0)
    header, config_record = sample_parts()[:2]
    big = encode_record(2, 1, 0, b"\x00\x00\x00\x01\x65" + bytes(5 * 1024 * 1024))
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        await ws.send_bytes(header)
        await ws.send_bytes(config_record)
        await receive_json(ws)
        await ws.send_bytes(big)
        ack = await receive_json(ws)
        assert ack["records"] == 2
        assert ack["bytes"] == len(header) + len(config_record) + len(big)
        await ws.send_str(stop_message())
        final = await receive_json(ws)
    written = header + config_record + big
    assert live_file(home).read_bytes() == written
    assert final["sha256"] == hashlib.sha256(written).hexdigest()


async def test_a_message_over_9_mib_is_closed_with_1009(client: TestClient, home: Path) -> None:
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        await ws.send_bytes(sample_parts()[0])
        # El PC puede cortar antes de que el cliente acabe de mandar: según el sistema, el cliente ve el cierre o un
        # error al escribir. Lo que se comprueba es lo que apuntó el PC.
        with contextlib.suppress(ConnectionError):
            await ws.send_bytes(bytes(9 * 1024 * 1024 + 1))
            message = await ws.receive(timeout=5)
            assert message.type in (WSMsgType.CLOSE, WSMsgType.CLOSED, WSMsgType.ERROR), message
    closed = (await wait_for_event(home, "live_closed"))[0]
    assert closed["reason"] == "error"
    assert [entry["code"] for entry in read_log(home) if entry["event"] == "live_ws_error"] == [1009]


async def test_compression_is_never_negotiated(client: TestClient) -> None:
    async with client.ws_connect(LIVE, headers=AUTH, compress=15) as ws:
        assert ws.compress == 0


async def test_a_plain_get_on_live_is_400(client: TestClient) -> None:
    response = await client.get(LIVE, headers=AUTH)
    assert response.status == 400
    assert await response.json() == {"error": "not_websocket"}


# --------------------------------------------------------------------------------------------- errores


def header_for(session_id: str) -> bytes:
    data = example_bytes("sample.lfz")[8 : SAMPLE_BOUNDS[1]].replace(b"sample-0001", session_id.encode())
    return b"LFZ1" + len(data).to_bytes(4, "big") + data


@pytest.mark.parametrize(
    "first",
    [
        b"esto no es una cabecera",
        sample_parts()[0] + b"\x00",
        sample_parts()[1],
        header_for("otra-sesion"),
    ],
    ids=["basura", "un byte de más", "un registro", "de otra sesión"],
)
async def test_a_bad_header_is_bad_header_and_closes_1008(client: TestClient, home: Path, first: bytes) -> None:
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        await ws.send_bytes(first)
        error = await receive_json(ws)
        assert error.keys() == example_json("error-bad-header.json").keys()
        assert (error["type"], error["code"]) == ("error", "bad_header")
        await expect_close(ws, 1008, "bad_header")
    assert not live_file(home).exists()
    closed = (await wait_for_event(home, "live_closed"))[0]
    assert closed["reason"] == "bad_header"


async def test_a_record_with_a_bad_crc_is_bad_record_and_is_not_written(client: TestClient, home: Path) -> None:
    header, first, second, third, _ = sample_parts()
    broken = bytearray(third)
    broken[-1] ^= 0xFF
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        for part in (header, first, second, bytes(broken)):
            await ws.send_bytes(part)
        error = await receive_json(ws)
        assert error.keys() == example_json("error.json").keys()
        assert (error["type"], error["code"]) == ("error", "bad_record")
        await expect_close(ws, 1008, "bad_record")
    # Lo de antes se queda, y el fichero sigue siendo un LFZ1 válido.
    assert live_file(home).read_bytes() == header + first + second


async def test_two_records_in_one_message_are_bad_record(client: TestClient) -> None:
    header, first, second, *_ = sample_parts()
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        await ws.send_bytes(header)
        await ws.send_bytes(first + second)
        assert (await receive_json(ws))["code"] == "bad_record"
        await expect_close(ws, 1008)


async def test_unknown_types_and_text_that_is_not_json_are_ignored(client: TestClient, home: Path) -> None:
    header, *records = sample_parts()
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        await ws.send_bytes(header)
        await ws.send_bytes(records[0])
        for text in ['{"type": "rep", "atMicros": 1}', "no es JSON", "[1, 2]", '{"sin": "type"}', '{"type": 7}']:
            await ws.send_str(text)
        for record in records[1:]:
            await ws.send_bytes(record)
        await ws.send_str(stop_message())
        assert (await receive_json(ws)) == example_json("ack-final.json")
        await expect_close(ws, 1000)
    assert live_file(home).read_bytes() == example_bytes("sample.lfz")
    closed = (await wait_for_event(home, "live_closed"))[0]
    assert closed["ignored"] == 5
    assert [entry["type"] for entry in read_log(home) if entry["event"] == "live_ignored"] == [
        "rep",
        "(no es JSON)",
        "(sin type)",
    ]


async def test_storage_failing_to_create_the_file_is_storage_and_closes_1011(
    client: TestClient, home: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    def no_space(self: Storage, session_id: str) -> tuple[str, BinaryIO]:
        raise OSError(errno.ENOSPC, "No queda espacio en el disco")

    monkeypatch.setattr(Storage, "create_live_file", no_space)
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        await ws.send_bytes(sample_parts()[0])
        error = await receive_json(ws)
        assert error.keys() == example_json("error-storage.json").keys()
        assert error["code"] == "storage"
        await expect_close(ws, 1011, "storage")


class FillsUp:
    """Un fichero que se llena tras `limit` bytes: el disco lleno a mitad de sesión."""

    def __init__(self, inner: BinaryIO, limit: int) -> None:
        self._inner = inner
        self._room = limit

    def write(self, data: bytes) -> int:
        if len(data) > self._room:
            raise OSError(errno.ENOSPC, "No queda espacio en el disco")
        self._room -= len(data)
        return self._inner.write(data)

    def __getattr__(self, name: str) -> Callable[..., Any]:
        return getattr(self._inner, name)


async def test_storage_failing_mid_session_is_storage(
    client: TestClient, home: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    header, first, second, *_ = sample_parts()
    original = Storage.create_live_file

    def filling(self: Storage, session_id: str) -> tuple[str, Any]:
        name, file = original(self, session_id)
        return name, FillsUp(file, len(header) + len(first))

    monkeypatch.setattr(Storage, "create_live_file", filling)
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        for part in (header, first, second):
            await ws.send_bytes(part)
        assert (await receive_json(ws))["code"] == "storage"
        await expect_close(ws, 1011)
    assert live_file(home).read_bytes() == header + first
    closed = (await wait_for_event(home, "live_closed"))[0]
    assert (closed["reason"], closed["records"]) == ("storage", 1)


# --------------------------------------------------------------------------------------------- conexiones


async def test_a_new_connection_replaces_the_previous_one(make_client: Any, home: Path) -> None:
    client = await make_client(ack_interval=0.0)
    header, first, *_ = sample_parts()
    first_ws = await client.ws_connect(LIVE, headers=AUTH)
    await first_ws.send_bytes(header)
    await first_ws.send_bytes(first)
    assert (await receive_json(first_ws))["records"] == 1  # el PC ya lo escribió
    async with client.ws_connect(LIVE, headers=AUTH) as second_ws:
        error = await receive_json(first_ws)
        assert error.keys() == example_json("error-replaced.json").keys()
        assert error["code"] == "replaced"
        await expect_close(first_ws, 1001, "replaced")
        await send_sample(second_ws)
        await second_ws.send_str(stop_message())
        _, final = await receive_until_final(second_ws)
        assert final == example_json("ack-final.json")
    await first_ws.close()
    # Cada conexión, su fichero: el PC no los junta.
    assert live_file(home, 1).read_bytes() == header + first
    assert live_file(home, 2).read_bytes() == example_bytes("sample.lfz")
    reasons = sorted(entry["reason"] for entry in await wait_for_event(home, "live_closed", count=2))
    assert reasons == ["replaced", "stop"]


async def test_the_numbering_follows_the_files_already_there(client: TestClient, home: Path) -> None:
    session_dir(home).mkdir(parents=True)
    live_file(home, 1).write_bytes(b"de antes")
    live_file(home, 3).write_bytes(b"de antes")
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        await send_sample(ws)
        await ws.send_str(stop_message())
        await receive_until_final(ws)
    assert live_file(home, 4).read_bytes() == example_bytes("sample.lfz")
    assert live_file(home, 1).read_bytes() == b"de antes"


async def test_a_disconnect_without_stop_keeps_what_arrived(make_client: Any, home: Path) -> None:
    client = await make_client(ack_interval=0.0)
    header, first, second, *_ = sample_parts()
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        for part in (header, first, second):
            await ws.send_bytes(part)
            if part is not header:
                await receive_json(ws)
    closed = (await wait_for_event(home, "live_closed"))[0]
    assert closed["reason"] == "disconnect"
    assert closed["sha256"] == hashlib.sha256(header + first + second).hexdigest()
    assert live_file(home).read_bytes() == header + first + second


async def test_stop_before_the_header_answers_zeros_and_writes_nothing(client: TestClient, home: Path) -> None:
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        await ws.send_str(json.dumps({"type": "stop", "recordedDurationMicros": None, "records": 0, "bytes": 0}))
        final = await receive_json(ws)
        assert final == {
            "type": "ack",
            "records": 0,
            "bytes": 0,
            "lastPtsMicros": None,
            "sha256": EMPTY_SHA256,
            "final": True,
        }
        await expect_close(ws, 1000)
    assert not live_file(home).exists()


async def test_a_dead_peer_is_cut_by_the_heartbeat(make_client: Any, home: Path) -> None:
    # Sin respuesta al ping, el PC da la conexión por muerta y cierra su fichero (protocol.md §3.5).
    client = await make_client(heartbeat=0.2)
    async with client.ws_connect(LIVE, headers=AUTH, autoping=False) as ws:
        await ws.send_bytes(sample_parts()[0])
        message = await ws.receive(timeout=5)
        assert message.type is WSMsgType.PING
        message = await ws.receive(timeout=5)
        assert message.type in (WSMsgType.CLOSED, WSMsgType.ERROR, WSMsgType.CLOSE), message
    closed = (await wait_for_event(home, "live_closed"))[0]
    assert closed["reason"] == "error"
    assert closed["closeCode"] == 1006
    assert live_file(home).read_bytes() == sample_parts()[0]

