"""Los ejemplos de protocol/examples son, byte a byte, lo que escribe generar.py (protocol.md §5).

Los leen los tests de Kotlin: si alguien edita uno a mano, o cambia el generador sin rehacerlos, esto falla aquí
antes de que los dos lados empiecen a probar contra cosas distintas.
"""

from __future__ import annotations

import hashlib
import importlib.util
import json
import sys
from pathlib import Path
from types import ModuleType
from typing import Any

from support import (
    CONTRACT_EVENTS,
    CONTRACT_HEADER_JSON,
    EXAMPLES,
    ROOT,
    SAMPLE_BOUNDS,
    SAMPLE_ID,
    compact,
    example_bytes,
    example_json,
)

import dataclasses

from fuerza import __version__
from fuerza.clips import Clip, ClipOutcome, CutReport, parse_requests
from fuerza.config import DISC_READER, thresholds_hash
from fuerza.detector import Detector, analyzer_id
from fuerza.detector.filepass import FilePasses, read_analysis
from fuerza.detector.pose import FakePoseBackend
from fuerza.replay import Script
from fuerza.storage import CLIP_NAME, Storage

SCRIPTS = ("guion-dos-series.jsonl", "guion-dominadas.jsonl", "guion-grosor.jsonl")


def load_generator() -> ModuleType:
    spec = importlib.util.spec_from_file_location("generar", EXAMPLES / "generar.py")
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    # Sin __pycache__ dentro de protocol/examples: la carpeta solo tiene lo que leen los dos lados.
    previous, sys.dont_write_bytecode = sys.dont_write_bytecode, True
    try:
        spec.loader.exec_module(module)
    finally:
        sys.dont_write_bytecode = previous
    return module


def test_committed_examples_are_what_the_generator_writes(tmp_path: Path) -> None:
    written = load_generator().write(tmp_path)
    assert written
    for path in written:
        committed = EXAMPLES / path.name
        assert committed.exists(), f"falta {path.name}: rehaz los ejemplos con generar.py"
        assert committed.read_bytes() == path.read_bytes(), f"{path.name} no es lo que escribe generar.py"


def test_there_are_no_examples_the_generator_does_not_write() -> None:
    generated = set(load_generator().examples())
    present = {path.name for path in EXAMPLES.iterdir() if path.suffix in (".json", ".jsonl", ".lfz")}
    assert present == generated


def test_the_generator_runs_from_the_command_line(tmp_path: Path) -> None:
    assert load_generator().main(["--out", str(tmp_path)]) == 0
    assert (tmp_path / "sample.lfz").read_bytes() == example_bytes("sample.lfz")


def test_sample_header_is_the_contract_json() -> None:
    sample = example_bytes("sample.lfz")
    assert sample[:4] == b"LFZ1"
    length = int.from_bytes(sample[4:8], "big")
    assert sample[8 : 8 + length].decode("utf-8") == CONTRACT_HEADER_JSON
    assert 8 + length == SAMPLE_BOUNDS[1]
    assert len(sample) == SAMPLE_BOUNDS[-1]


def test_truncated_is_the_sample_without_its_last_seven_bytes() -> None:
    assert example_bytes("truncated.lfz") == example_bytes("sample.lfz")[:-7]


def test_the_json_examples_use_the_numbers_of_the_sample() -> None:
    sample = example_bytes("sample.lfz")
    final = example_json("ack-final.json")
    assert final["sha256"] == hashlib.sha256(sample).hexdigest()
    assert final["bytes"] == len(sample)
    assert example_json("ack.json")["bytes"] == SAMPLE_BOUNDS[4]
    assert example_json("complete.json") == {"bytes": len(sample), "sha256": hashlib.sha256(sample).hexdigest()}
    assert example_json("stop.json")["bytes"] == len(sample)


def test_hello_examples_carry_the_service_version() -> None:
    # Si sube la versión del servicio, hay que rehacer los ejemplos (SERVICE_VERSION en generar.py).
    assert example_json("hello.json")["version"] == __version__
    assert example_json("hello-unauthorized.json")["version"] == __version__
    assert example_json("hello-replay.json")["version"] == __version__


def test_the_hello_of_the_replay_is_the_real_one_and_replay() -> None:
    # Un campo más y nada más: con él la tableta sabe que es el PC de pega, y protocol sigue en 1 (protocol.md §2.2).
    # El de verdad no lo lleva.
    replay = example_json("hello-replay.json")
    assert replay == {**example_json("hello.json"), "replay": True}
    assert list(replay)[-1] == "replay"
    assert "replay" not in example_json("hello.json")
    assert "replay" not in example_json("hello-unauthorized.json")


# --------------------------------------------------------------------------------------------- los eventos del detector


def test_the_detector_examples_are_the_ones_of_the_contract() -> None:
    # En compacto, el texto exacto del contrato de la capa D (§1): las claves en su orden y un 20.0, no un 20.
    for name, contract in CONTRACT_EVENTS.items():
        assert compact(example_json(name)) == contract, name


def test_the_rep_and_the_load_of_the_examples_are_valid_events() -> None:
    # Lo que el modo de prueba acepta en un guion es lo que aceptaría el constructor del motor (contrato §1).
    for name in ("rep.json", "load.json"):
        script = Script.parse((compact(example_json(name)) + "\n").encode("utf-8"))
        assert [event.message for event in script.events] == [example_json(name)]


# --------------------------------------------------------------------------------------------- los guiones


def script_lines(name: str) -> list[dict[str, Any]]:
    return [json.loads(line) for line in example_bytes(name).decode("utf-8").split("\n")[:-1]]


def squat(start: int, confidence: float, velocity: float) -> dict[str, Any]:
    """Una sentadilla de `guion-dos-series.jsonl`, escrita otra vez desde el contrato (§2.1) y no desde generar.py:
    si el generador se equivoca, no se equivoca igual."""
    return {
        **example_json("rep.json"),
        "startMicros": start,
        "turnMicros": start + 1_200_000,
        "endMicros": start + 2_400_000,
        "exerciseConfidence": 0.97,
        "confidence": confidence,
        "bottomReached": None,
        "topReached": True,
        "meanConcentricVelocityCmPerS": velocity,
        "rangeOfMotionCm": None,
    }


def test_the_two_sets_script_is_the_one_of_the_contract() -> None:
    def discs(at: int, outer: float, confidence: float) -> dict[str, Any]:
        side = [20.0, outer]
        return {**example_json("load.json"), "atMicros": at, "leftKg": side, "rightKg": side,
                "confidence": confidence, "referenceCardVisible": True}

    expected = [
        discs(3_000_000, 10.0, 0.93),  # 80 kg con la barra de 20
        *(squat(4_000_000 + 2_800_000 * k, 0.95, 41.5) for k in range(5)),
        discs(40_000_000, 15.0, 0.91),  # 90 kg
        *(squat(45_000_000 + 2_800_000 * k, 0.55 if k == 2 else 0.95, 38.0) for k in range(5)),
    ]
    lines = script_lines("guion-dos-series.jsonl")
    # El contrato dice «once líneas», pero lo que enumera son doce: una lectura y cinco reps, dos veces.
    assert len(lines) == 12
    assert lines == expected
    # El mismo orden de claves que los ejemplos sueltos: el dict compara sin mirarlo.
    for line in lines:
        assert list(line) == list(example_json(f"{line['type']}.json"))


def test_the_pull_ups_script_is_the_one_of_the_contract() -> None:
    expected = [
        {
            **example_json("rep.json"),
            "startMicros": 5_000_000 + 3_000_000 * k,
            "turnMicros": 5_000_000 + 3_000_000 * k + 1_500_000,
            "endMicros": 5_000_000 + 3_000_000 * k + 2_600_000,
            "exercise": "PULL_UP",
            "exerciseConfidence": 0.96,
            "confidence": 0.94,
            "bottomReached": True,
            "topReached": k != 5,  # la sexta no llega arriba
            "meanConcentricVelocityCmPerS": None,
            "rangeOfMotionCm": None,
        }
        for k in range(6)
    ]
    lines = script_lines("guion-dominadas.jsonl")
    assert lines == expected
    assert all(list(line) == list(example_json("rep.json")) for line in lines)


def test_the_scripts_are_one_compact_json_per_line() -> None:
    for name in SCRIPTS:
        data = example_bytes(name)
        assert data.endswith(b"\n") and b"\r" not in data, name
        for line in data.decode("utf-8").split("\n")[:-1]:
            assert line == compact(json.loads(line)), name


def test_the_scripts_pass_the_validation_of_the_replay() -> None:
    two_sets = Script.load(EXAMPLES / "guion-dos-series.jsonl")
    # En el orden en que salen: por instante, que en este guion es el de las líneas.
    assert [event.line for event in two_sets.events] == list(range(1, 13))
    assert [event.kind for event in two_sets.events] == ["load", *["rep"] * 5, "load", *["rep"] * 5]
    pull_ups = Script.load(EXAMPLES / "guion-dominadas.jsonl")
    assert [event.instant for event in pull_ups.events] == [7_600_000 + 3_000_000 * k for k in range(6)]
    for script, name in ((two_sets, "guion-dos-series.jsonl"), (pull_ups, "guion-dominadas.jsonl")):
        assert script.analyzer_id == "replay/" + hashlib.sha256(example_bytes(name)).hexdigest()[:12]


# --------------------------------------------------------------------------------------------- los clips


def test_the_clips_examples_are_what_the_service_reads_and_answers() -> None:
    # La petición es la de las dos series de guion-dos-series.jsonl, de su primera rep a su última (protocol.md §2.4).
    requests = parse_requests(example_json("clips.json"))
    lines = script_lines("guion-dos-series.jsonl")
    reps = [line for line in lines if line["type"] == "rep"]
    assert [(r.order_index, r.start_micros, r.end_micros) for r in requests] == [
        (0, reps[0]["startMicros"], reps[4]["endMicros"]),
        (1, reps[5]["startMicros"], reps[9]["endMicros"]),
    ]
    cut, missing = example_json("clips-cut.json")["clips"]
    outcomes = (
        ClipOutcome(requests[0], cut["name"], Clip(cut["name"], cut["bytes"], cut["sha256"]), "upload.lfz", None),
        ClipOutcome(requests[1], "20261016_200000-serie-02.mp4", None, None, None),
    )
    # La respuesta es, campo a campo y en su orden, la que escribe el servicio.
    answer = CutReport(live=False, files=("upload.lfz",), recording_end=None, outcomes=outcomes).to_json()
    assert compact(answer) == compact(example_json("clips-cut.json"))
    assert CLIP_NAME.fullmatch(cut["name"])


def test_protocol_md_carries_the_sha256_of_each_script() -> None:
    # protocol.md §5.4 los escribe, como §5.1 el de sample.lfz: si un guion cambia, el documento con él.
    protocol = (ROOT / "protocol.md").read_text(encoding="utf-8")
    for name in SCRIPTS:
        digest = hashlib.sha256(example_bytes(name)).hexdigest()
        assert f"| `{name}` | `{digest}` | `replay/{digest[:12]}` |" in protocol, name


# --------------------------------------------------------------------------------------------- la pasada del fichero


def test_the_analysis_examples_are_what_the_service_answers(tmp_path: Path) -> None:
    # protocol.md §2.5: lo terminado, tal como lo deja la pasada (analysis.jsonl y analysis.ok) y lo contesta el
    # servicio, campo a campo y en su orden; y a medias, igual.
    done = example_json("analysis-done.json")
    storage = Storage(tmp_path)
    folder = storage.ensure_session_dir(SAMPLE_ID)
    lines = [{"type": "analyzer", **done["analyzer"]}, *done["events"]]
    (folder / "analysis.jsonl").write_text("".join(compact(line) + "\n" for line in lines), encoding="utf-8")
    (folder / "analysis.ok").write_text(json.dumps({"state": "done", "analyzer": done["analyzer"], "sha256": "s"}))
    assert compact(read_analysis(storage, SAMPLE_ID, "s")) == compact(done)
    passes = FilePasses(storage, Detector(backend=FakePoseBackend(lambda _: None), id="x", thresholds_hash="h"))
    upload = storage.upload_path(SAMPLE_ID)
    upload.write_bytes(b"")
    storage.mark_upload_ok(SAMPLE_ID, 0, hashlib.sha256(b"").hexdigest())
    running = example_json("analysis-running.json")
    passes._running_key, passes._progress = Storage.key(SAMPLE_ID), running["analyzedUpToMicros"]
    assert compact(passes.status(SAMPLE_ID)) == compact(running)


def test_the_events_of_the_done_example_keep_the_promise_and_are_valid() -> None:
    # Las rep, las del constructor del motor (las valida el modo de prueba); ningún load (la C1 no lee los discos); los
    # progress, sin bajar y sin dejar atrás el inicio de una rep posterior; el último, el progress final.
    events = example_json("analysis-done.json")["events"]
    reps = [event for event in events if event["type"] == "rep"]
    assert len(Script.parse("".join(compact(rep) + "\n" for rep in reps).encode()).events) == len(reps) == 10
    assert {event["type"] for event in events} == {"rep", "progress"}
    promised = 0
    for event in events:
        if event["type"] == "progress":
            assert event["analyzedUpToMicros"] >= promised
            promised = event["analyzedUpToMicros"]
        else:
            assert event["startMicros"] >= promised
            assert [event[key] for key in ("bottomReached", "topReached", "meanConcentricVelocityCmPerS",
                                           "rangeOfMotionCm")] == [None] * 4
    assert events[-1]["type"] == "progress" and events[-1]["analyzedUpToMicros"] >= reps[-1]["endMicros"]
    # El analizador, el de analyzer.json como lo manda el detector de la C1, sin calibrar (protocol.md §3.4).
    analyzer = example_json("analyzer.json")
    assert example_json("analysis-done.json")["analyzer"] == {
        "id": "uncalibrated/" + analyzer["id"], "thresholdsHash": analyzer["thresholdsHash"]
    }


# --------------------------------------------------------------------------------------------- la lectura por el grosor

# Copiados del contrato de la capa C2a (§3.4) tal cual, y no de generar.py: es contra lo que se comprueba el generador.
# Con una diferencia: la tercera lectura va a los 55 s y no a los 40, porque con las series a 7,4 y 6,4 s unas de otras
# la pausa de cierre de fábrica las juntaba en una (abajo, `test_the_thickness_script_gives_three_sets_...`).
LOAD_THICKNESS = (
    '{"type":"load","atMicros":55000000,"leftKg":[20.0],"rightKg":[20.0],"confidence":0.55,'
    '"referenceCardVisible":false,"method":"thickness_v1","alternatives":[{"leftKg":[10.0,5.0],"rightKg":[10.0,5.0],'
    '"probability":0.41},{"leftKg":[20.0,5.0],"rightKg":[20.0,5.0],"probability":0.02}],'
    '"previous":{"atMicros":22000000,"sameConfidence":0.4}}'
)
GROSOR_FIRST = (
    '{"type":"load","atMicros":3000000,"leftKg":[20.0,10.0],"rightKg":[20.0,10.0],"confidence":0.97,'
    '"referenceCardVisible":false,"method":"thickness_v1","alternatives":[{"leftKg":[20.0,5.0],"rightKg":[20.0,5.0],'
    '"probability":0.02}],"previous":null}'
)
GROSOR_SECOND = (
    '{"type":"load","atMicros":22000000,"leftKg":[20.0,10.0],"rightKg":[20.0,10.0],"confidence":0.7,'
    '"referenceCardVisible":false,"method":"thickness_v1","alternatives":[{"leftKg":[20.0,5.0],"rightKg":[20.0,5.0],'
    '"probability":0.25}],"previous":{"atMicros":3000000,"sameConfidence":0.99}}'
)


def test_the_thickness_load_is_the_one_of_the_contract() -> None:
    assert compact(example_json("load-grosor.json")) == LOAD_THICKNESS
    # Las nueve claves, en su orden: las seis de la lectura por color y las tres nuevas detrás.
    assert list(example_json("load-grosor.json")) == [*example_json("load.json"), "method", "alternatives", "previous"]


def test_the_thickness_script_is_the_one_of_the_contract() -> None:
    raw = example_bytes("guion-grosor.jsonl").decode("utf-8").split("\n")[:-1]
    two_sets = example_bytes("guion-dos-series.jsonl").decode("utf-8").split("\n")[:-1]
    assert len(raw) == 18
    assert raw[0] == GROSOR_FIRST
    assert raw[1:6] == two_sets[1:6]  # las cinco sentadillas de la primera serie, iguales byte a byte
    assert raw[6] == GROSOR_SECOND
    assert raw[12] == LOAD_THICKNESS
    for first, lines in ((35_000_000, raw[7:12]), (66_000_000, raw[13:18])):
        expected = [squat(first + 2_800_000 * k, 0.95, 41.5) for k in range(5)]
        assert [json.loads(line) for line in lines] == expected
        assert all(list(json.loads(line)) == list(example_json("rep.json")) for line in lines)
    assert json.loads(raw[11])["endMicros"] == 48_600_000


def test_the_thickness_script_plays_in_order() -> None:
    script = Script.load(EXAMPLES / "guion-grosor.jsonl")
    assert [event.kind for event in script.events] == ["load", *["rep"] * 5] * 3
    assert [event.instant for event in script.events if event.kind == "load"] == [3_000_000, 22_000_000, 55_000_000]


# La pausa de cierre de fábrica de la tableta (`StrengthPreferences.setClosingPauseMillis`, 15 s): una rep que empieza
# al menos esto después del fin de la anterior abre otra serie (`LiveSegmenter.onRep`).
FACTORY_CLOSING_PAUSE_MICROS = 15_000_000


def test_the_thickness_script_gives_three_sets_with_the_factory_pause() -> None:
    # Lo que prometen §5.4 y el README §8 —leída, arrastrada y preguntada— son tres series, y con los ajustes de
    # fábrica: el recorrido en el emulador no cambia la pausa de cierre. Cada lectura, antes de la serie que mide y
    # después del fin de la anterior, que es la ventana de `LoadForSet`.
    events = Script.load(EXAMPLES / "guion-grosor.jsonl").events
    sets: list[list[Any]] = []
    for event in (event for event in events if event.kind == "rep"):
        message = event.message
        if not sets or message["startMicros"] - sets[-1][-1]["endMicros"] >= FACTORY_CLOSING_PAUSE_MICROS:
            sets.append([])
        sets[-1].append(message)
    assert [len(reps) for reps in sets] == [5, 5, 5]
    loads = [event.instant for event in events if event.kind == "load"]
    ends = [None, *(reps[-1]["endMicros"] for reps in sets[:-1])]
    for at, end, reps in zip(loads, ends, sets, strict=True):
        assert (end is None or end < at) and at < reps[0]["startMicros"], (at, end, reps[0]["startMicros"])


def test_every_figure_of_the_disc_reader_changes_the_thresholds_hash() -> None:
    # Las cifras del lector van en el `thresholdsHash` (contrato de la C2a, §7): cambiar una lo cambia.
    base = thresholds_hash()
    assert base == thresholds_hash(discs=dataclasses.replace(DISC_READER))
    for field in dataclasses.fields(DISC_READER):
        value = getattr(DISC_READER, field.name)
        if isinstance(value, bool):
            changed = not value
        elif isinstance(value, tuple):
            changed = (value[0] + 0.1, *value[1:])
        else:
            changed = value + 1
        assert thresholds_hash(discs=dataclasses.replace(DISC_READER, **{field.name: changed})) != base, field.name


def test_the_analyzer_says_it_reads_the_thickness() -> None:
    assert analyzer_id().startswith("uncalibrated/fuerza-")
    assert analyzer_id().endswith("+discos-grosor1")
