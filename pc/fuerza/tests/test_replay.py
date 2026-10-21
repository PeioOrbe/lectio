"""El modo de prueba: el PC de pega que reproduce un guion (contrato de la capa D, §2; `protocol.md` §3.4; G814).

Casi todo, contra el servicio de verdad con un guion, como los demás tests del directo. Con un ack por registro
(`ack_interval = 0`), lo que el PC manda por un fotograma llega antes de su ack: `Tablet.frame` devuelve justo eso, y
así cada test dice qué sale con qué fotograma, ni antes ni después.
"""

from __future__ import annotations

import asyncio
import hashlib
import json
import math
import os
import random
import subprocess
import sys
import time
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import pytest
from aiohttp import ClientSession, WSMsgType
from aiohttp.client_ws import ClientWebSocketResponse
from aiohttp.test_utils import TestClient
from support import (
    AUTH,
    EXAMPLES,
    ROOT,
    SAMPLE_ID,
    compact,
    events,
    example_json,
    expect_close,
    free_port,
    get_json,
    make_config,
    read_log,
    receive_json,
    sample_parts,
    wait_for_event,
)

from fuerza import __main__ as cli
from fuerza import __version__
from fuerza.config import DEFAULT_HOST, DEFAULT_PORT, REPLAY_HOST, REPLAY_PORT
from fuerza.records import RecordInfo, encode_record
from fuerza.replay import Replay, ReplayConnection, Script, ScriptError
from fuerza.server import create_app
from fuerza.storage import ENV_HOME, ENV_REPLAY_HOME, default_home

LIVE = f"/v1/sessions/{SAMPLE_ID}/live"
TWO_SETS = EXAMPLES / "guion-dos-series.jsonl"
HEADER, CONFIG_RECORD = sample_parts()[:2]
STOP_EMPTY = {"type": "stop", "recordedDurationMicros": None, "records": 0, "bytes": 0}

# Las doce líneas de guion-dos-series.jsonl: 0, la lectura de 80 kg a 3 s; 1-5, la primera serie (acaban a 6,4, 9,2,
# 12,0, 14,8 y 17,6 s); 6, la lectura de 90 kg a 40 s; 7-11, la segunda serie.
TWO = [json.loads(line) for line in TWO_SETS.read_text(encoding="utf-8").splitlines()]
ANALYZER = {
    "type": "analyzer",
    "id": "replay/" + hashlib.sha256(TWO_SETS.read_bytes()).hexdigest()[:12],
    "thresholdsHash": "replay",
}

Message = dict[str, Any]
MakeReplay = Callable[..., Awaitable[TestClient]]


def progress(micros: int) -> Message:
    return {"type": "progress", "analyzedUpToMicros": micros}


def frame(pts: int, key: bool = False) -> bytes:
    """Un fotograma con ese `ptsMicros`. Sus bytes dan igual: el modo de prueba no mira el vídeo."""
    return encode_record(2, 1 if key else 0, pts, bytes([0, 0, 0, 1, 0x65 if key else 0x41]))


def header_for(session_id: str) -> bytes:
    data = HEADER[8:].replace(SAMPLE_ID.encode(), session_id.encode())
    return b"LFZ1" + len(data).to_bytes(4, "big") + data


def a_rep(start: int, end: int, **fields: Any) -> Message:
    """Una rep válida: la de rep.json con otro inicio y otro fin, y el giro en medio."""
    return {**example_json("rep.json"), "startMicros": start, "turnMicros": (start + end) // 2, "endMicros": end,
            **fields}


def a_load(at: int, **fields: Any) -> Message:
    return {**example_json("load.json"), "atMicros": at, **fields}


def script_of(*lines: Message | str) -> Script:
    return Script.parse(data_of(lines), name="prueba")


def data_of(lines: tuple[Message | str, ...] | list[Message | str]) -> bytes:
    return "".join((line if isinstance(line, str) else compact(line)) + "\n" for line in lines).encode("utf-8")


class Clock:
    """Un reloj monótono que solo avanza cuando el test lo dice."""

    def __init__(self) -> None:
        self.now = 100.0

    def __call__(self) -> float:
        return self.now


class Tablet:
    """Una conexión del directo, desde la tableta."""

    def __init__(self, ws: ClientWebSocketResponse, header: bytes = HEADER) -> None:
        self.ws = ws
        self._header = header

    async def start(self) -> list[Message]:
        """La cabecera y el registro de configuración; devuelve lo que llega antes del ack de este: el analyzer."""
        await self.ws.send_bytes(self._header)
        return await self.record(CONFIG_RECORD)

    async def record(self, data: bytes) -> list[Message]:
        await self.ws.send_bytes(data)
        received = []
        while True:
            message = await receive_json(self.ws)
            if message["type"] == "ack":
                assert not message.get("final"), message
                return received
            received.append(message)

    async def frame(self, pts: int, key: bool = False) -> list[Message]:
        return await self.record(frame(pts, key))

    async def gap(self, after: object) -> None:
        await self.ws.send_str(json.dumps({"type": "gap", "afterPtsMicros": after}))

    async def stop(self) -> list[Message]:
        """`stop` y lo que llega hasta el ack final, incluido."""
        await self.ws.send_str(json.dumps(example_json("stop.json")))
        received = []
        while True:
            message = await receive_json(self.ws)
            received.append(message)
            if message.get("final"):
                return received


@pytest.fixture
def replay_client(aiohttp_client: Any, home: Path) -> MakeReplay:
    """El servicio con un guion (el de dos series si no se dice otro), un ack por registro y un progress cada vez que
    sube; lo demás de la configuración, cambiado en lo que se pida."""

    async def make(script: Script | Path = TWO_SETS, **overrides: Any) -> TestClient:
        if isinstance(script, Path):
            script = Script.load(script)
        values: dict[str, Any] = {"ack_interval": 0.0, "progress_interval": 0.0, **overrides}
        return await aiohttp_client(create_app(make_config(home, **values), script))

    return make


def replay_log(home: Path, event: str) -> list[dict[str, Any]]:
    return [entry for entry in read_log(home) if entry["event"] == event]


# --------------------------------------------------------------------------------------------- el hello


async def test_hello_says_it_is_the_replay_and_the_real_one_does_not(
    replay_client: MakeReplay, make_client: Any
) -> None:
    # Por el cable la tableta llega al 127.0.0.1 del PC, y se empareja con el PC de pega a propósito: su hello es lo
    # único que lo distingue del de verdad, y con él la tableta no le sube ni le ordena nada (protocol.md §2.2).
    replay = await replay_client()
    response = await replay.get("/v1/hello", headers=AUTH)
    assert response.status == 200
    assert await response.json() == {**example_json("hello-replay.json"), "version": __version__}
    # Sin el token también lo dice: hello es público, y que es de pega no es ningún secreto.
    assert (await (await replay.get("/v1/hello")).json())["replay"] is True
    # El de verdad no lo lleva, y la tableta toma false si falta: así entró sin cambiar protocol.
    real = await make_client()
    assert "replay" not in await (await real.get("/v1/hello", headers=AUTH)).json()


# --------------------------------------------------------------------------------------------- el analyzer


async def test_the_analyzer_is_the_first_message_of_every_connection(replay_client: MakeReplay) -> None:
    client = await replay_client()
    assert ANALYZER.keys() == example_json("analyzer.json").keys()
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        tablet = Tablet(ws)
        assert await tablet.start() == [ANALYZER]
        assert await tablet.frame(0, key=True) == [progress(0)]
        assert await tablet.frame(3_000_000) == [TWO[0], progress(3_000_000)]
    # La reconexión vuelve a empezar por él, aunque la sesión ya lleve eventos y progress.
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        assert await Tablet(ws).start() == [ANALYZER]


async def test_every_session_plays_the_whole_script(replay_client: MakeReplay) -> None:
    client = await replay_client()
    for session_id in (SAMPLE_ID, "otra-sesion"):
        async with client.ws_connect(f"/v1/sessions/{session_id}/live", headers=AUTH) as ws:
            tablet = Tablet(ws, header_for(session_id))
            assert await tablet.start() == [ANALYZER]
            assert await tablet.frame(0, key=True) == [progress(0)]
            assert await tablet.frame(3_000_000) == [TWO[0], progress(3_000_000)]


# --------------------------------------------------------------------------------------------- cuándo sale cada cosa


async def test_each_event_goes_out_with_the_first_frame_that_reaches_its_instant(
    replay_client: MakeReplay, home: Path
) -> None:
    client = await replay_client()
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        tablet = Tablet(ws)
        await tablet.start()
        # El progress es lo menor entre el último fotograma y el inicio de lo que queda por mandar.
        assert await tablet.frame(0, key=True) == [progress(0)]
        assert await tablet.frame(2_999_999) == [progress(2_999_999)]
        assert await tablet.frame(3_000_000) == [TWO[0], progress(3_000_000)]
        # La primera rep empieza a los 4 s y acaba a los 6,4: el progress no pasa de 4 s hasta mandarla.
        assert await tablet.frame(6_399_999) == [progress(4_000_000)]
        assert await tablet.frame(6_400_000) == [TWO[1], progress(6_400_000)]
        assert await tablet.frame(12_000_000) == [TWO[2], TWO[3], progress(12_000_000)]
        assert await tablet.frame(60_000_000) == [*TWO[4:], progress(60_000_000)]
        assert await tablet.frame(61_000_000) == [progress(61_000_000)]
    sent = [(entry["line"], entry["ptsMicros"]) for entry in replay_log(home, "replay_sent")]
    assert sent == [(1, 3_000_000), (2, 6_400_000), (3, 12_000_000), (4, 12_000_000)] + [
        (line, 60_000_000) for line in range(5, 13)
    ]


async def test_at_the_same_instant_the_load_goes_first(replay_client: MakeReplay) -> None:
    # La rep va antes en el guion; a igual instante, sale después. Lo que el PC no conoce del guion, lo manda tal
    # cual: la tableta lo ignora (protocol.md §3.4).
    rep = a_rep(1_000_000, 5_000_000)
    load = a_load(5_000_000, nota="ñandú")
    client = await replay_client(script_of(rep, load))
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        tablet = Tablet(ws)
        await tablet.start()
        assert await tablet.frame(0, key=True) == [progress(0)]
        assert await tablet.frame(5_000_000) == [load, rep, progress(5_000_000)]


async def test_a_progress_at_most_once_a_second_and_only_when_it_rises(replay_client: MakeReplay) -> None:
    clock = Clock()
    client = await replay_client(progress_interval=1.0, clock=clock)
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        tablet = Tablet(ws)
        await tablet.start()
        assert await tablet.frame(0, key=True) == [progress(0)]  # el primero, en el acto
        clock.now += 0.5
        assert await tablet.frame(1_000_000) == []  # sube, pero no ha pasado un segundo
        clock.now += 0.5
        assert await tablet.frame(2_000_000) == [progress(2_000_000)]  # un segundo justo
        clock.now += 5.0
        assert await tablet.frame(5_000_000) == [TWO[0], progress(4_000_000)]  # lo para el inicio de la primera rep
        clock.now += 5.0
        assert await tablet.frame(6_000_000) == []  # ha pasado el segundo, pero no sube
        assert await tablet.frame(6_400_000) == [TWO[1], progress(6_400_000)]
        clock.now += 0.5
        assert await tablet.frame(7_000_000) == []  # sube a 6,8 s, pero hace medio segundo del anterior
        clock.now += 0.5
        assert await tablet.frame(7_500_000) == [progress(6_800_000)]
    # El segundo es de la sesión, no de la conexión.
    clock.now += 0.5
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        tablet = Tablet(ws)
        assert await tablet.start() == [ANALYZER]
        assert await tablet.frame(9_200_000, key=True) == [TWO[2]]
        clock.now += 0.5
        assert await tablet.frame(9_300_000) == [progress(9_300_000)]
        # El final sale aunque no suba y aunque no haya pasado el segundo.
        clock.now += 0.1
        final = await tablet.stop()
        assert final[0] == progress(9_300_000)
        assert final[1]["final"] is True


# --------------------------------------------------------------------------------------------- la promesa


async def test_a_load_inside_a_rep_does_not_let_the_progress_pass_the_rep(replay_client: MakeReplay) -> None:
    # Una load que cae dentro de una rep sale antes que ella (a los 11 s) y empieza después: el progress no puede
    # mirar solo lo primero que queda, tiene que mirar el menor inicio de todo lo que queda.
    long_rep = a_rep(10_000_000, 12_000_000)
    inside = a_load(11_000_000)
    client = await replay_client(script_of(long_rep, inside))
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        tablet = Tablet(ws)
        await tablet.start()
        assert await tablet.frame(0, key=True) == [progress(0)]
        assert await tablet.frame(10_500_000) == [progress(10_000_000)]
        assert await tablet.frame(11_000_000) == [inside]
        assert await tablet.frame(12_000_000) == [long_rep, progress(12_000_000)]


@dataclass
class Played:
    """Lo que pasó en una sesión de `play`: lo que mandó la tableta y lo que le llegó."""

    frames: list[int] = field(default_factory=list)  # los ptsMicros de todos los fotogramas, en orden
    holes: list[tuple[float, float]] = field(default_factory=list)  # lo que el PC no pudo ver, sin los extremos
    by_frame: list[list[Message]] = field(default_factory=list)  # lo que llegó por cada fotograma
    analyzers: list[list[Message]] = field(default_factory=list)  # lo que llegó tras cada cabecera
    final: list[Message] = field(default_factory=list)  # lo que llegó tras el stop


def random_script(rng: random.Random) -> list[Message]:
    """Un guion válido cualquiera: reps que empiezan y acaban en orden, y lecturas en cualquier sitio, también dentro
    de una rep o justo en su fin."""
    lines: list[Message] = []
    start = end = rng.randrange(0, 2_000_000)
    for _ in range(rng.randrange(0, 15)):
        start += rng.randrange(0, 3_000_000)
        end = max(end, start + rng.randrange(0, 2_500_000))
        lines.append(a_rep(start, end, confidence=rng.choice([0.55, 0.95])))
    loads = [a_load(rng.randrange(0, 45_000_000)) for _ in range(rng.randrange(0, 6))]
    if lines and loads and rng.random() < 0.5:
        loads[0]["atMicros"] = rng.choice(lines)["endMicros"]
    for load in loads:
        lines.insert(rng.randrange(0, len(lines) + 1), load)
    return lines


def instant(line: Message) -> int:
    return line["endMicros"] if line["type"] == "rep" else line["atMicros"]


def start_of(line: Message) -> int:
    return line["startMicros"] if line["type"] == "rep" else line["atMicros"]


async def play(client: TestClient, rng: random.Random, instants: list[int]) -> Played:
    """Una sesión como las de la tableta, al azar con semilla: fotogramas, huecos, reconexiones y sustituciones.

    Tras un `gap` o en una conexión nueva, la tableta sigue con la configuración y un fotograma clave (protocol.md
    §3.2 y §3.5), así que ningún fotograma cae dentro de un hueco abierto.
    """
    played = Played()
    horizon = max(instants, default=10_000_000) + rng.randrange(-6_000_000, 3_000_000)
    pts = rng.choice([0, 0, rng.randrange(1, 8_000_000)])  # a veces, una tableta que conecta tarde
    played.holes.append((-math.inf, pts))
    ws = await client.ws_connect(LIVE, headers=AUTH)
    tablet = Tablet(ws)
    played.analyzers.append(await tablet.start())
    played.frames.append(pts)
    played.by_frame.append(await tablet.frame(pts, key=True))
    while pts < horizon:
        roll = rng.random()
        step = rng.randrange(1, 6_000_000)
        key = rng.random() < 0.1
        if roll < 0.07:
            await tablet.gap(pts)
            assert await tablet.record(CONFIG_RECORD) == []
            key = True
        elif roll < 0.12:
            if rng.random() < 0.5:  # la nueva llega con la vieja todavía abierta: replaced
                new_ws = await client.ws_connect(LIVE, headers=AUTH)
                assert (await receive_json(ws))["code"] == "replaced"
                await expect_close(ws, 1001, "replaced")
            else:
                await ws.close()
                new_ws = await client.ws_connect(LIVE, headers=AUTH)
            await ws.close()
            ws, tablet = new_ws, Tablet(new_ws)
            played.analyzers.append(await tablet.start())
            step = rng.choice([1, step])
            key = True
        else:
            step = rng.randrange(1, 1_500_000)
        new = pts + step
        later = [t for t in instants if t > pts]
        if later and rng.random() < 0.25:
            new = min(later)  # justo en el instante de un evento: los extremos cuentan, también los de un hueco
        if roll < 0.12:
            played.holes.append((pts, new))
        pts = new
        played.frames.append(pts)
        played.by_frame.append(await tablet.frame(pts, key=key))
    played.final = await tablet.stop()
    await ws.close()
    return played


def expected_by_frame(lines: list[Message], played: Played) -> list[list[Message]]:
    """Lo que tiene que llegar por cada fotograma, sacado del contrato (§2) y no del código del modo de prueba."""
    order = sorted(range(len(lines)), key=lambda i: (instant(lines[i]), 0 if lines[i]["type"] == "load" else 1, i))
    result: list[list[Message]] = []
    previous: float = -math.inf
    last: int | None = None
    for pts in played.frames:
        out = [
            lines[i]
            for i in order
            if previous < instant(lines[i]) <= pts and not any(lo < instant(lines[i]) < hi for lo, hi in played.holes)
        ]
        bound = min([pts] + [start_of(line) for line in lines if instant(line) > pts])
        if last is None or bound > last:
            out.append(progress(bound))
            last = bound
        result.append(out)
        previous = pts
    return result


@pytest.mark.parametrize("seed", range(16))
async def test_whatever_the_tablet_does_the_promise_holds_and_nothing_repeats(
    replay_client: MakeReplay, seed: int
) -> None:
    rng = random.Random(seed)
    lines = random_script(rng)
    client = await replay_client(script_of(*lines))
    played = await play(client, rng, [instant(line) for line in lines])

    analyzer = Script.parse(data_of(lines)).analyzer()
    assert played.analyzers == [[analyzer]] * len(played.analyzers)
    assert played.by_frame == expected_by_frame(lines, played)
    assert played.final[0] == progress(played.frames[-1])
    assert [m["type"] for m in played.final] == ["progress", "ack"]

    # La promesa, dicha como la dice el contrato, sobre todo lo que llegó en la sesión.
    promised: int | None = None
    sent: list[Message] = []
    for message in [m for messages in played.by_frame for m in messages] + played.final[:1]:
        if message["type"] == "progress":
            assert promised is None or message["analyzedUpToMicros"] >= promised
            promised = message["analyzedUpToMicros"]
            continue
        assert promised is None or start_of(message) >= promised, (message, promised)
        sent.append(message)
    reps = [m["startMicros"] for m in sent if m["type"] == "rep"]
    assert reps == sorted(reps)  # las rep de una sesión, en orden de startMicros
    assert len(sent) <= len(lines)


async def test_only_the_current_connection_moves_the_cursor() -> None:
    # Una conexión ya sustituida puede seguir leyendo lo que venía en camino: por ella no sale nada, y lo que no
    # mandó lo manda la siguiente. Sin el servidor de por medio: con él, cuándo deja de ser la vigente es una carrera.
    replay = Replay(Script.load(TWO_SETS), clock=Clock(), interval=0.0)
    sent: dict[str, list[Message]] = {"vieja": [], "nueva": []}
    current = ["vieja"]

    def connection(name: str) -> ReplayConnection:
        async def send(message: Message) -> bool:
            sent[name].append(message)
            return True

        return replay.connection(SAMPLE_ID, send=send, log=lambda *_, **__: None, is_current=lambda: current == [name])

    def at(pts: int, key: bool = False) -> RecordInfo:
        return RecordInfo(kind=2, flags=1 if key else 0, pts_micros=pts, length=0, crc32=0)

    old = connection("vieja")
    await old.on_header()
    await old.on_record(at(0, key=True))
    current[:] = ["nueva"]
    new = connection("nueva")
    await old.on_record(at(7_000_000))  # en camino: no sale nada, ni se gasta
    old.on_gap({"type": "gap", "afterPtsMicros": 0})
    await old.on_stop()
    assert sent["vieja"] == [ANALYZER, progress(0)]
    await new.on_header()
    await new.on_record(at(3_000_000, key=True))
    assert sent["nueva"] == [ANALYZER, TWO[0], progress(3_000_000)]


# --------------------------------------------------------------------------------------------- los huecos


@pytest.mark.parametrize("replaced", [False, True], ids=["cerrada", "sustituida"])
async def test_a_reconnection_follows_the_cursor_and_skips_what_falls_in_the_hole(
    replay_client: MakeReplay, home: Path, replaced: bool
) -> None:
    client = await replay_client()
    first = await client.ws_connect(LIVE, headers=AUTH)
    tablet = Tablet(first)
    await tablet.start()
    assert await tablet.frame(0, key=True) == [progress(0)]
    assert await tablet.frame(3_000_000) == [TWO[0], progress(3_000_000)]
    assert await tablet.frame(7_000_000) == [TWO[1], progress(6_800_000)]
    if replaced:
        second = await client.ws_connect(LIVE, headers=AUTH)
        assert (await receive_json(first))["code"] == "replaced"
        await expect_close(first, 1001, "replaced")
    else:
        await first.close()
        second = await client.ws_connect(LIVE, headers=AUTH)
    await first.close()
    tablet = Tablet(second)
    assert await tablet.start() == [ANALYZER]
    # De 7 a 12 s el PC no vio nada: la rep que acaba a 9,2 s no sale nunca; la que acaba justo a 12, sí. Y nada
    # de lo que ya salió por la primera conexión se repite.
    assert await tablet.frame(12_000_000, key=True) == [TWO[3], progress(12_000_000)]
    assert await tablet.frame(15_000_000) == [TWO[4], progress(15_000_000)]
    assert (await tablet.stop())[0] == progress(15_000_000)
    await second.close()
    skipped = [(e["line"], e["holeFromMicros"], e["holeToMicros"]) for e in replay_log(home, "replay_skipped")]
    assert skipped == [(3, 7_000_000, 12_000_000)]


@pytest.mark.parametrize("after", [7_000_000, None, "7000000"], ids=["entero", "null", "texto"])
async def test_a_gap_skips_what_falls_before_the_next_key_frame(
    replay_client: MakeReplay, home: Path, after: object
) -> None:
    # Sin un entero en afterPtsMicros, el hueco empieza en el último fotograma recibido, que aquí es lo mismo.
    client = await replay_client()
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        tablet = Tablet(ws)
        await tablet.start()
        await tablet.frame(0, key=True)
        await tablet.frame(3_000_000)
        assert await tablet.frame(7_000_000) == [TWO[1], progress(6_800_000)]
        await tablet.gap(after)
        # Hasta el siguiente fotograma clave no se decide nada, tampoco con un fotograma que no lo es.
        assert await tablet.frame(9_500_000) == []
        assert await tablet.record(CONFIG_RECORD) == []
        # Las reps que acaban a 9,2 y a 12 s caen en el hueco; la siguiente empieza a 12,4 s.
        assert await tablet.frame(13_000_000, key=True) == [progress(12_400_000)]
        assert await tablet.frame(15_000_000) == [TWO[4], progress(15_000_000)]
    skipped = [(e["line"], e["holeFromMicros"], e["holeToMicros"]) for e in replay_log(home, "replay_skipped")]
    assert skipped == [(3, 7_000_000, 13_000_000), (4, 7_000_000, 13_000_000)]


@pytest.mark.parametrize("hole", ["connection", "gap"], ids=["conexión nueva", "gap"])
async def test_after_a_hole_the_first_load_compares_with_nothing(hole: str) -> None:
    # El detector de verdad, tras un hueco o en una conexión nueva, no compara su primera lectura con nada
    # (`previous: null`, protocol.md §3.4): el modo de prueba tampoco. Si no, la tableta arrastraría donde el PC de
    # verdad haría preguntar. Las siguientes, sin hueco por medio, salen como las trae el guion.
    replay = Replay(Script.load(EXAMPLES / "guion-grosor.jsonl"), clock=Clock(), interval=0.0)
    sent: list[Message] = []

    async def send(message: Message) -> bool:
        sent.append(message)
        return True

    def at(pts: int, key: bool = False) -> RecordInfo:
        return RecordInfo(kind=2, flags=1 if key else 0, pts_micros=pts, length=0, crc32=0)

    def connection() -> ReplayConnection:
        return replay.connection(SAMPLE_ID, send=send, log=lambda *_, **__: None, is_current=lambda: True)

    first = connection()
    await first.on_header()
    for pts, key in ((0, True), (3_000_000, False), (18_000_000, False)):
        await first.on_record(at(pts, key))
    if hole == "gap":
        first.on_gap({"type": "gap", "afterPtsMicros": 18_000_000})
        after = first
    else:
        after = connection()
        await after.on_header()
    for pts, key in ((19_000_000, True), (22_000_000, False), (55_000_000, False)):
        await after.on_record(at(pts, key))
    loads = [message for message in sent if message["type"] == "load"]
    assert [load["atMicros"] for load in loads] == [3_000_000, 22_000_000, 55_000_000]
    assert loads[1] == {**json.loads((EXAMPLES / "guion-grosor.jsonl").read_text("utf-8").split("\n")[6]),
                        "previous": None}
    assert loads[2]["previous"] == {"atMicros": 22_000_000, "sameConfidence": 0.4}


async def test_what_comes_before_the_first_frame_of_the_session_is_never_sent(replay_client: MakeReplay) -> None:
    # Una tableta que grabó sin PC y conecta a los 10 s: el detector no vio los primeros 10 s.
    client = await replay_client()
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        tablet = Tablet(ws)
        await tablet.start()
        assert await tablet.frame(10_000_000, key=True) == [progress(9_600_000)]
        assert await tablet.frame(12_000_000) == [TWO[3], progress(12_000_000)]


# --------------------------------------------------------------------------------------------- el stop


async def test_stop_sends_the_final_progress_and_then_the_final_ack(replay_client: MakeReplay, home: Path) -> None:
    client = await replay_client()
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        tablet = Tablet(ws)
        await tablet.start()
        await tablet.frame(0, key=True)
        assert await tablet.frame(20_000_000) == [*TWO[:6], progress(20_000_000)]
        # Aunque no suba y aunque quede la segunda serie sin mandar: el vídeo no llegó a ella.
        final = await tablet.stop()
        assert [message["type"] for message in final] == ["progress", "ack"]
        assert final[0] == progress(20_000_000)
        assert final[1].keys() == example_json("ack-final.json").keys()
        await expect_close(ws, 1000)
    # Lo que el vídeo no cubrió no sale nunca, tampoco por otra conexión de la misma sesión, aunque siga justo donde
    # acabó la anterior, sin hueco que se lo lleve.
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        tablet = Tablet(ws)
        assert await tablet.start() == [ANALYZER]
        assert await tablet.frame(20_000_001, key=True) == [progress(20_000_001)]
        assert await tablet.frame(60_000_000) == [progress(60_000_000)]
    stop = (await wait_for_event(home, "replay_stop"))[0]
    assert (stop["analyzedUpToMicros"], stop["sent"], stop["skipped"], stop["unsent"]) == (20_000_000, 6, 0, 6)


async def test_stop_before_the_header_sends_neither_analyzer_nor_progress(
    replay_client: MakeReplay, home: Path
) -> None:
    client = await replay_client()
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        await ws.send_str(json.dumps(STOP_EMPTY))
        final = await receive_json(ws)
        assert (final["type"], final["records"], final["final"]) == ("ack", 0, True)
        await expect_close(ws, 1000)
    await wait_for_event(home, "live_closed")
    assert not [event for event in events(home) if event.startswith("replay_")]


async def test_without_any_frame_there_is_no_final_progress(replay_client: MakeReplay) -> None:
    # Sin ningún fotograma en la sesión no hay instante que prometer: solo el ack final.
    client = await replay_client()
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        tablet = Tablet(ws)
        assert await tablet.start() == [ANALYZER]
        assert [message["type"] for message in await tablet.stop()] == ["ack"]


# --------------------------------------------------------------------------------------------- sin --replay


async def test_without_a_script_the_live_sends_only_acks(make_client: Any, home: Path) -> None:
    # Cada registro, su ack y nada más; tras el stop, el ack final en el acto: ni analyzer, ni eventos, ni progress.
    client = await make_client(ack_interval=0.0)
    received: list[Message] = []
    async with client.ws_connect(LIVE, headers=AUTH) as ws:
        await ws.send_bytes(HEADER)
        for record in (CONFIG_RECORD, frame(0, key=True), frame(3_000_000), frame(6_400_000), frame(60_000_000)):
            await ws.send_bytes(record)
            received.append(await receive_json(ws))
        await ws.send_str(json.dumps({"type": "gap", "afterPtsMicros": 60_000_000}))
        await ws.send_str(json.dumps(example_json("stop.json")))
        received.append(await receive_json(ws))
        await expect_close(ws, 1000)
    assert [message["type"] for message in received] == ["ack"] * 6
    assert received[-1]["final"] is True
    await wait_for_event(home, "live_closed")
    assert not [event for event in events(home) if event.startswith("replay_")]


# --------------------------------------------------------------------------------------------- el guion


def without(value: Message, key: str) -> Message:
    return {k: v for k, v in value.items() if k != key}


REP = example_json("rep.json")
LOAD = example_json("load.json")
REP_TEXT = compact(REP)

BAD_SCRIPTS: list[tuple[str, list[Message | str], int, str]] = [
    ("no es JSON", ['{"type":"rep",'], 1, "no es JSON"),
    ("NaN", [REP_TEXT.replace('"confidence":0.95', '"confidence":NaN')], 1, "NaN no es un número JSON"),
    ("infinito", [REP_TEXT.replace('"confidence":0.95', '"confidence":1e400')], 1, "una confianza"),
    ("no es un objeto", ["[1,2]"], 1, "no es un objeto JSON"),
    ("una clave repetida", ['{"type":"load","type":"rep"}'], 1, "la clave type está repetida"),
    ("una línea vacía", [LOAD, "   ", REP], 2, "está vacía"),
    ("sin type", [without(REP, "type")], 1, "falta type"),
    ("type no es texto", [{**REP, "type": 7}], 1, "type = 7 no es texto"),
    ("un type desconocido", [{**REP, "type": "gap"}], 1, "solo lleva rep y load"),
    ("un analyzer", [example_json("analyzer.json")], 1, "los pone el modo de prueba"),
    ("un progress", [LOAD, example_json("progress.json")], 2, "los pone el modo de prueba"),
    *((f"rep sin {key}", [without(REP, key)], 1, f"falta {key}") for key in list(REP)[1:]),
    *((f"load sin {key}", [without(LOAD, key)], 1, f"falta {key}") for key in list(LOAD)[1:]),
    ("un instante con decimales", [{**REP, "startMicros": 12000000.0}], 1, "no es un entero de 64 bits"),
    ("un instante booleano", [{**LOAD, "atMicros": True}], 1, "no es un entero de 64 bits"),
    ("un instante en texto", [{**REP, "endMicros": "15100000"}], 1, "no es un entero de 64 bits"),
    ("un instante de más de 64 bits", [{**REP, "endMicros": 2**63}], 1, "no es un entero de 64 bits"),
    ("un ejercicio que no hay", [{**REP, "exercise": "DEADLIFT"}], 1, "solo BENCH_PRESS, SQUAT, PULL_UP o null"),
    ("un ejercicio en minúsculas", [{**REP, "exercise": "squat"}], 1, "solo BENCH_PRESS"),
    ("una confianza de más de 1", [{**REP, "confidence": 1.5}], 1, "una confianza es un número de 0 a 1"),
    ("una confianza negativa", [{**REP, "exerciseConfidence": -0.1}], 1, "una confianza"),
    ("una confianza en texto", [{**LOAD, "confidence": "0.9"}], 1, "una confianza"),
    ("una confianza booleana", [{**REP, "confidence": True}], 1, "una confianza"),
    ("una confianza null", [{**REP, "exerciseConfidence": None}], 1, "una confianza"),
    ("bottomReached número", [{**REP, "bottomReached": 1}], 1, "no es un booleano ni null"),
    ("topReached en texto", [{**REP, "topReached": "true"}], 1, "no es un booleano ni null"),
    ("una velocidad en texto", [{**REP, "meanConcentricVelocityCmPerS": "rápida"}], 1, "no es un número ni null"),
    ("un recorrido booleano", [{**REP, "rangeOfMotionCm": False}], 1, "no es un número ni null"),
    ("el giro antes del inicio", [{**REP, "turnMicros": 11_000_000}], 1, "pasando por el giro"),
    ("el fin antes del giro", [{**REP, "endMicros": 13_000_000}], 1, "pasando por el giro"),
    ("los discos en texto", [{**LOAD, "leftKg": "20+10"}], 1, "no es una lista de pesos ni null"),
    ("un disco de 0 kg", [{**LOAD, "rightKg": [20.0, 0]}], 1, "un disco pesa algo"),
    ("un disco negativo", [{**LOAD, "leftKg": [-5.0]}], 1, "un disco pesa algo"),
    ("un disco booleano", [{**LOAD, "leftKg": [True]}], 1, "un disco pesa algo"),
    ("un disco null", [{**LOAD, "rightKg": [None]}], 1, "un disco pesa algo"),
    ("la tarjeta null", [{**LOAD, "referenceCardVisible": None}], 1, "no es un booleano"),
    ("reps fuera de orden", [a_rep(0, 5_000_000), LOAD, a_rep(1_000_000, 4_000_000)], 3, "en orden de endMicros"),
    ("una rep que empieza antes", [a_rep(2_000_000, 5_000_000), a_rep(1_000_000, 6_000_000)], 2, "dos reps a la vez"),
]


@pytest.mark.parametrize("lines, line, says", [case[1:] for case in BAD_SCRIPTS], ids=[case[0] for case in BAD_SCRIPTS])
def test_a_bad_script_is_rejected_with_its_line(lines: list[Message | str], line: int, says: str) -> None:
    with pytest.raises(ScriptError) as error:
        Script.parse(data_of(lines))
    assert error.value.line == line
    assert str(error.value).startswith(f"línea {line}: ")
    assert says in str(error.value)


def test_a_script_that_is_not_utf8_says_the_line() -> None:
    with pytest.raises(ScriptError) as error:
        Script.parse(data_of([LOAD]) + b'{"type":"rep","nota":"\xff"}\n')
    assert (error.value.line, error.value.reason) == (2, "no es UTF-8 válido")


def test_what_a_script_accepts() -> None:
    lines = [
        {**LOAD, "leftKg": [], "rightKg": None, "confidence": 1, "nota": "la tableta lo ignora"},
        {**REP, "exercise": None, "exerciseConfidence": 0, "bottomReached": False, "topReached": None,
         "meanConcentricVelocityCmPerS": None, "rangeOfMotionCm": 12},
        {**REP, "startMicros": 2**63 - 3, "turnMicros": 2**63 - 2, "endMicros": 2**63 - 1},
    ]
    # Con BOM y CRLF, como lo guarda el Bloc de notas.
    data = ("﻿" + "\r\n".join(compact(line) for line in lines) + "\r\n").encode("utf-8")
    script = Script.parse(data)
    assert [event.message for event in script.events] == lines
    assert script.analyzer_id == "replay/" + hashlib.sha256(data).hexdigest()[:12]
    assert Script.parse(b"").events == ()  # un guion vacío vale: el PC analiza y no ve nada


# --------------------------------------------------------------------------------------------- la lectura por el grosor

# La lectura de load-grosor.json (capa C2a): 60 kg leídos (20 por lado) con 50 y 70 como alternativas.
THICKNESS = example_json("load-grosor.json")


def with_alternatives(*alternatives: tuple[list[float], list[float], float], **fields: Any) -> Message:
    return {
        **THICKNESS,
        "alternatives": [{"leftKg": left, "rightKg": right, "probability": p} for left, right, p in alternatives],
        **fields,
    }


# Las doce malformaciones de protocol.md §3.4, una por caso y en su orden: los mismos casos que `PcEventsTest` de la
# tableta. Las tres primeras son de tipo; las demás, de valor.
MALFORMED_LOADS: list[tuple[str, Message, str]] = [
    ("1 method no es texto", {**THICKNESS, "method": 1}, "method = 1 no es un texto ni null"),
    ("2 una alternativa sin probability",
     {**THICKNESS, "alternatives": [{"leftKg": [10.0, 5.0], "rightKg": [10.0, 5.0]}]}, "falta probability"),
    ("3 previous sin sameConfidence", {**THICKNESS, "previous": {"atMicros": 22_000_000}}, "falta sameConfidence"),
    ("4 method vacío", {**THICKNESS, "method": ""}, "method está vacío"),
    ("5 cuatro alternativas",
     with_alternatives(([10.0, 5.0], [10.0, 5.0], 0.1), ([20.0, 5.0], [20.0, 5.0], 0.1), ([10.0], [10.0], 0.1),
                       ([20.0, 10.0], [20.0, 10.0], 0.1)), "tres como mucho"),
    ("6 un disco de 0 kg en una alternativa", with_alternatives(([15.0, 0.0], [15.0, 0.0], 0.41)), "un disco pesa"),
    ("7 de menos a más probable",
     with_alternatives(([20.0, 5.0], [20.0, 5.0], 0.02), ([10.0, 5.0], [10.0, 5.0], 0.41)), "de más a menos"),
    ("8 una alternativa asimétrica", with_alternatives(([10.0, 5.0], [10.0], 0.41)), "no suman lo mismo"),
    ("9 dos alternativas de la misma carga",
     with_alternatives(([10.0, 5.0], [10.0, 5.0], 0.2), ([15.0], [15.0], 0.1)), "suman lo mismo por lado"),
    ("10 una alternativa con la carga leída", with_alternatives(([15.0, 5.0], [15.0, 5.0], 0.41)),
     "la suma por lado de la propia lectura"),
    ("11 más probabilidad que 1", {**THICKNESS, "confidence": 0.6}, "suman más de 1"),
    ("12 previous no es de antes",
     {**THICKNESS, "previous": {"atMicros": THICKNESS["atMicros"], "sameConfidence": 0.4}}, "no es de antes"),
]


@pytest.mark.parametrize("load, says", [case[1:] for case in MALFORMED_LOADS], ids=[case[0] for case in MALFORMED_LOADS])
def test_each_malformation_of_a_thickness_load_is_rejected(load: Message, says: str) -> None:
    with pytest.raises(ScriptError) as error:
        Script.parse(data_of([load]))
    assert error.value.line == 1
    assert says in str(error.value)


def test_the_malformations_are_twelve_and_the_example_is_not_one() -> None:
    assert [int(case[0].split()[0]) for case in MALFORMED_LOADS] == list(range(1, 13))
    assert [event.message for event in Script.parse(data_of([THICKNESS])).events] == [THICKNESS]


def test_what_a_thickness_load_accepts() -> None:
    lines: list[Message] = [
        # Los tres campos ausentes valen null o la lista vacía: la lectura por color de antes.
        LOAD,
        # Y presentes a null.
        {**LOAD, "method": None, "alternatives": None, "previous": None},
        # Una asimetría leída, con sus dos sumas como alternativas simétricas: es lo que el PC tiene que poder decir.
        {**with_alternatives(([10.0, 5.0], [10.0, 5.0], 0.2), ([15.0, 10.0], [15.0, 10.0], 0.1)),
         "leftKg": [15.0], "rightKg": [15.0, 10.0], "confidence": 0.5},
        # Un solo lado leído, sin ninguna alternativa de su suma.
        {**THICKNESS, "rightKg": None},
        # La barra vacía, sin alternativas y con el toque.
        {**THICKNESS, "leftKg": [], "rightKg": [], "confidence": 0.8, "alternatives": []},
        # Lo justo: confianza y probabilidades que suman 1 con lo que se deja por truncar.
        {**with_alternatives(([10.0, 5.0], [10.0, 5.0], 0.4)), "confidence": 0.6005},
    ]
    script = Script.parse(data_of(lines))
    assert len(script.events) == len(lines)
    for line in Script.load(EXAMPLES / "guion-grosor.jsonl").events:
        assert line.kind in ("rep", "load")


def test_the_pc_truncates_probabilities_down_to_four_decimals() -> None:
    # Redondear podría subir un 0,94996 a 0,95 y hacer «segura» una lectura que el PC no dio por tal (protocol.md §3.4).
    from fuerza.detector.discs.geometry import floor4

    assert floor4(0.94996) == 0.9499
    assert floor4(0.95) == 0.95
    assert floor4(0.99999) == 0.9999
    assert floor4(0.0) == 0.0


# --------------------------------------------------------------------------------------------- la línea de órdenes


def test_the_replay_has_its_own_data_folder(tmp_path: Path) -> None:
    local = default_home({"LOCALAPPDATA": str(tmp_path)}, windows=True, user_home=Path("/nadie"), replay=True)
    assert local == tmp_path / "LectioFuerza" / "replay"
    fallback = default_home({}, windows=True, user_home=tmp_path, replay=True)
    assert fallback == tmp_path / "AppData" / "Local" / "LectioFuerza" / "replay"
    elsewhere = default_home({}, windows=False, user_home=tmp_path, replay=True)
    assert elsewhere == tmp_path / ".local" / "share" / "lectio-fuerza-replay"
    # Su propia variable, y nunca la de los datos de verdad: puesta para ellos, el modo de prueba no la mira.
    assert default_home({ENV_REPLAY_HOME: str(tmp_path)}, windows=True, replay=True) == tmp_path
    real = {ENV_HOME: str(tmp_path / "de-verdad"), "LOCALAPPDATA": str(tmp_path)}
    assert default_home(real, windows=True, replay=True) == tmp_path / "LectioFuerza" / "replay"
    assert default_home({**real, ENV_REPLAY_HOME: str(tmp_path / "prueba")}, windows=True) == tmp_path / "de-verdad"


def test_token_replay_is_the_token_of_the_replay_folder(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    # Las carpetas de fábrica, dentro de tmp_path: ni LOCALAPPDATA ni el perfil de verdad.
    monkeypatch.delenv(ENV_HOME, raising=False)
    monkeypatch.delenv(ENV_REPLAY_HOME, raising=False)
    monkeypatch.setenv("LOCALAPPDATA", str(tmp_path / "local"))
    monkeypatch.setenv("HOME", str(tmp_path / "perfil"))
    monkeypatch.setenv("USERPROFILE", str(tmp_path / "perfil"))
    replay_home, real_home = default_home(replay=True), default_home()
    assert tmp_path in replay_home.parents and replay_home != real_home
    assert cli.main(["token", "--replay"]) == 0
    token = capsys.readouterr().out.strip()
    assert (replay_home / "token.txt").read_text(encoding="utf-8").strip() == token
    assert not real_home.exists()


def test_serve_replay_is_localhost_on_its_own_port(monkeypatch: pytest.MonkeyPatch) -> None:
    calls: list[tuple[object, ...]] = []

    def serve(*args: object) -> int:
        calls.append(args)
        return 0

    monkeypatch.setattr(cli, "_serve", serve)
    assert cli.main(["serve", "--replay", "g.jsonl"]) == 0
    assert cli.main(["serve", "--replay", "g.jsonl", "--port", "5000"]) == 0
    # Sin --replay, lo de siempre.
    assert cli.main(["serve"]) == 0
    assert cli.main(["serve", "--host", "127.0.0.1", "--port", "7"]) == 0
    assert calls == [
        (REPLAY_HOST, REPLAY_PORT, Path("g.jsonl")),
        (REPLAY_HOST, 5000, Path("g.jsonl")),
        (DEFAULT_HOST, DEFAULT_PORT),
        ("127.0.0.1", 7),
    ]
    assert (REPLAY_HOST, REPLAY_PORT) == ("127.0.0.1", 11436)


def test_serve_replay_does_not_take_another_host(capsys: pytest.CaptureFixture[str]) -> None:
    with pytest.raises(SystemExit) as stopped:
        cli.main(["serve", "--replay", "g.jsonl", "--host", "0.0.0.0"])
    assert stopped.value.code == 2
    assert "--host" in capsys.readouterr().err


def test_a_bad_script_does_not_start_and_says_the_line(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    home = tmp_path / "datos"
    monkeypatch.setenv(ENV_REPLAY_HOME, str(home))
    bad = tmp_path / "malo.jsonl"
    bad.write_bytes(data_of([LOAD, {"type": "rep"}]))
    assert cli.main(["serve", "--replay", str(bad), "--port", "1"]) == 2
    err = capsys.readouterr().err
    assert "línea 2: falta startMicros" in err
    assert not home.exists()  # antes de nada: ni carpeta ni token
    assert cli.main(["serve", "--replay", str(tmp_path / "no-esta.jsonl"), "--port", "1"]) == 2
    assert "no se puede leer" in capsys.readouterr().err


async def first_messages(port: int, token: str) -> list[Message]:
    """Una conexión al servicio arrancado de verdad: la cabecera, el stop y lo que llega."""
    async with ClientSession() as session:
        url = f"http://127.0.0.1:{port}{LIVE}"
        async with session.ws_connect(url, headers={"Authorization": f"Bearer {token}"}) as ws:
            await ws.send_bytes(HEADER)
            await ws.send_str(json.dumps(STOP_EMPTY))
            received = []
            while not received or not received[-1].get("final"):
                message = await ws.receive(timeout=10)
                assert message.type is WSMsgType.TEXT, message
                received.append(json.loads(message.data))
            return received


def test_serve_replay_sends_the_analyzer_of_its_script(tmp_path: Path) -> None:
    # De verdad, en un puerto libre (nunca en el 11436) y con la carpeta de datos en tmp_path.
    port = free_port()
    # Con LECTIO_FUERZA_HOME en otra carpeta, como si fuera la de los datos de verdad: no se toca.
    real = tmp_path / "de-verdad"
    env = {**os.environ, ENV_REPLAY_HOME: str(tmp_path), ENV_HOME: str(real), "PYTHONIOENCODING": "utf-8"}
    env.pop("LECTIO_FUERZA_ALLOW", None)
    command = [sys.executable, "-u", "-m", "fuerza", "serve", "--replay", str(TWO_SETS), "--port", str(port)]
    process = subprocess.Popen(command, cwd=ROOT, env=env, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    try:
        deadline = time.monotonic() + 30
        while True:
            try:
                get_json(f"http://127.0.0.1:{port}/v1/hello")
                break
            except OSError:
                if process.poll() is not None:
                    stderr = process.stderr.read() if process.stderr else b""
                    raise AssertionError(f"el servicio se paró: {stderr.decode('utf-8', 'replace')}") from None
                assert time.monotonic() < deadline, "el servicio no contestó en 30 s"
                time.sleep(0.1)
        token = (tmp_path / "token.txt").read_text(encoding="utf-8").strip()
        hello = get_json(f"http://127.0.0.1:{port}/v1/hello", token)
        received = asyncio.run(first_messages(port, token))
    finally:
        process.terminate()
        out, _ = process.communicate(timeout=30)
    # El hello dice que es el modo de prueba, y con el token del modo de prueba vale (protocol.md §2.2).
    assert hello == {**example_json("hello-replay.json"), "version": __version__}
    assert received[0] == ANALYZER
    assert [message["type"] for message in received] == ["analyzer", "ack"]
    console = out.decode("utf-8", "replace")
    assert "MODO DE PRUEBA" in console
    assert "nada de lo que mande es una medida" in console
    assert f"Escucha en 127.0.0.1:{port}" in console
    assert f"http://10.0.2.2:{port}" in console
    assert f"TOKEN NUEVO: {token}" in console
    assert "python -m fuerza token --replay" in console
    assert not real.exists()
