"""Lo que comparten los tests: los ejemplos del protocolo, el token de prueba, cómo leer lo que deja el servicio y
cómo hablarle cuando corre de verdad, en un puerto libre."""

from __future__ import annotations

import asyncio
import itertools
import json
import socket
import urllib.request
from pathlib import Path
from typing import Any

from aiohttp import WSMsgType
from aiohttp.client_ws import ClientWebSocketResponse

from fuerza.config import Config
from fuerza.netcheck import allowed_networks

ROOT = Path(__file__).resolve().parents[1]  # pc/fuerza
EXAMPLES = ROOT / "protocol" / "examples"

TOKEN = "token-de-prueba-0123456789abcdef"
AUTH = {"Authorization": f"Bearer {TOKEN}"}
SAMPLE_ID = "sample-0001"

# El JSON de la cabecera de sample.lfz tal como lo escribe el contrato (§11), copiado aquí y no leído de ningún
# otro sitio: es contra lo que se comprueban el generador y el escritor. Desde la capa C1 de la fase 12, con la barra y
# los discos de la sesión al final (el ejemplo del contrato de la C1, §1).
CONTRACT_HEADER_JSON = (
    '{"format":"LFZ1","sessionId":"sample-0001","codec":"h264","widthPx":1920,"heightPx":1080,'
    '"rotationDegrees":270,"mirrored":true,"fps":30,"bitrateBps":8000000,"lens":"FRONT",'
    '"startedAt":"2026-10-16T18:00:00Z","barWeightKg":20.0,'
    '"discs":[{"weightKg":20.0,"count":2,"colorArgb":-13939045,"diameterMm":450,"thicknessMm":50}]}'
)
# Los campos que tiene que llevar toda cabecera; los otros dos (la barra y los discos) son opcionales al leer.
REQUIRED_HEADER_FIELDS = (
    "format", "sessionId", "codec", "widthPx", "heightPx", "rotationDegrees", "mirrored", "fps", "bitrateBps", "lens",
    "startedAt",
)

# Dónde empieza cada pieza de sample.lfz (protocol.md §5.1): la cabecera y los cuatro registros, y el final.
SAMPLE_BOUNDS = (0, 328, 362, 417, 456, 495)

# Los cuatro eventos del detector tal como los escribe el contrato de la capa D (§1), en compacto, copiados aquí y
# no leídos de ningún otro sitio, como la cabecera: es contra lo que se comprueban el generador y los ejemplos.
CONTRACT_EVENTS = {
    "analyzer.json": '{"type":"analyzer","id":"fuerza-0.2+pose-x","thresholdsHash":"h-umbrales-1"}',
    "rep.json": (
        '{"type":"rep","startMicros":12000000,"turnMicros":13900000,"endMicros":15100000,"exercise":"SQUAT",'
        '"exerciseConfidence":0.97,"confidence":0.95,"bottomReached":null,"topReached":true,'
        '"meanConcentricVelocityCmPerS":41.5,"rangeOfMotionCm":null}'
    ),
    "load.json": (
        '{"type":"load","atMicros":11000000,"leftKg":[20.0,10.0],"rightKg":[20.0,10.0],"confidence":0.93,'
        '"referenceCardVisible":true}'
    ),
    "progress.json": '{"type":"progress","analyzedUpToMicros":16000000}',
}


def example_bytes(name: str) -> bytes:
    return (EXAMPLES / name).read_bytes()


def example_json(name: str) -> Any:
    return json.loads((EXAMPLES / name).read_text(encoding="utf-8"))


def compact(value: Any) -> str:
    """Un JSON compacto, como lo manda el servicio y como van las líneas de un guion."""
    return json.dumps(value, separators=(",", ":"), ensure_ascii=False)


def sample_parts() -> list[bytes]:
    """[cabecera, registro 1, …, registro 4] de sample.lfz, cortados por las posiciones de protocol.md §5.1."""
    sample = example_bytes("sample.lfz")
    return [sample[start:end] for start, end in itertools.pairwise(SAMPLE_BOUNDS)]


def make_config(home: Path, **overrides: Any) -> Config:
    values: dict[str, Any] = {"home": home, "token": TOKEN, "networks": tuple(allowed_networks({}))}
    values.update(overrides)
    return Config(**values)


def session_dir(home: Path, session_id: str = SAMPLE_ID) -> Path:
    return home / "sessions" / session_id


def read_log(home: Path, session_id: str = SAMPLE_ID) -> list[dict[str, Any]]:
    path = session_dir(home, session_id) / "log.jsonl"
    if not path.exists():
        return []
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines()]


def events(home: Path, session_id: str = SAMPLE_ID) -> list[str]:
    return [entry["event"] for entry in read_log(home, session_id)]


async def wait_for_event(home: Path, event: str, session_id: str = SAMPLE_ID, count: int = 1) -> list[dict[str, Any]]:
    """Espera a que el servicio apunte `count` veces `event`.

    El cliente ve el cierre antes de que el servicio termine de apuntar la conexión: sin esperar, el test leería el
    registro a medias.
    """
    for _ in range(500):
        found = [entry for entry in read_log(home, session_id) if entry["event"] == event]
        if len(found) >= count:
            return found
        await asyncio.sleep(0.01)
    raise AssertionError(f"el servicio no apuntó {count} × {event}: {events(home, session_id)}")


async def receive_json(ws: ClientWebSocketResponse) -> dict[str, Any]:
    message = await ws.receive(timeout=5)
    assert message.type is WSMsgType.TEXT, message
    return json.loads(message.data)


async def receive_until_final(ws: ClientWebSocketResponse) -> tuple[list[dict[str, Any]], dict[str, Any]]:
    """Los ack periódicos que lleguen y, al final, el ack final."""
    periodic = []
    while True:
        message = await receive_json(ws)
        if message.get("final"):
            return periodic, message
        periodic.append(message)


async def expect_close(ws: ClientWebSocketResponse, code: int, reason: str | None = None) -> None:
    message = await ws.receive(timeout=5)
    assert message.type is WSMsgType.CLOSE, message
    assert message.data == code, message
    if reason is not None:
        assert message.extra == reason, message


# --------------------------------------------------------------------------------------------- el servicio, de verdad


def free_port() -> int:
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


def get_json(url: str, token: str | None = None) -> object:
    # Sin proxies: con un HTTP_PROXY en el entorno, urllib mandaría esto a otra máquina.
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    request = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}"} if token else {})
    with opener.open(request, timeout=2) as response:
        return json.load(response)
