"""Cuándo sale un `load` y qué dice su `previous` (contrato de la C2a, §4.4, §4.7, §4.8 y §9.1), sobre la escena
sintética de `discscene.py`, sin códec: E1, E2 y E3; «los mismos discos» con su confianza en cada caso; los huecos y las
conexiones nuevas; la promesa (`bound`); la cámara; y lo que no debe dar ningún `load`."""

from __future__ import annotations

import dataclasses
import json
import math
from pathlib import Path

import discscene
import pytest
import synthetic
from discscene import Bench, Moment, Rack, Script, run

from fuerza import __main__ as cli
from fuerza.config import DETECTOR, DISC_READER
from fuerza.detector.discs import DiscReader
from fuerza.detector.pipeline import Pipeline, Promise
from fuerza.detector.pose import FakePoseBackend
from fuerza.records import KIND_CONFIG, KIND_FRAME
from fuerza.replay import Script as ReplayScript

MICROS = 1_000_000


def reader() -> DiscReader:
    return DiscReader(discscene.header(), DISC_READER)


def rack_of(left: tuple[float, ...] = (20.0, 10.0), right: tuple[float, ...] = (20.0, 10.0)) -> tuple[
        discscene.Rig, Rack]:
    rig = discscene.Rig()
    return rig, Rack(rig, rig.rack_bar(left, right))


def same(event: dict[str, object]) -> float | None:
    previous = event["previous"]
    return None if previous is None else previous["sameConfidence"]  # type: ignore[index]


def checked(events: list[dict[str, object]], scene_bars: list[discscene.Bar]) -> list[dict[str, object]]:
    """Lo que vale para cualquier guion: cada `load`, bien formado (las doce malformaciones de `protocol.md` §3.4, las
    de la tableta, con la validación del modo de prueba); los `atMicros`, estrictamente crecientes; `previous`, de una
    lectura que salió antes; y ningún lado vacío (`[]`) si en la escena ese lado nunca estuvo vacío."""
    ReplayScript.parse("".join(json.dumps(event) + "\n" for event in events).encode("utf-8"))
    assert all(list(event) == ["type", "atMicros", "leftKg", "rightKg", "confidence", "referenceCardVisible", "method",
                               "alternatives", "previous"] for event in events)
    ats = [event["atMicros"] for event in events]
    assert ats == sorted(set(ats)), ats  # type: ignore[type-var]
    for index, event in enumerate(events):
        if event["previous"] is not None:
            assert event["previous"]["atMicros"] in ats[:index]  # type: ignore[index]
    for side, key in ((0, "leftKg"), (1, "rightKg")):
        if all((bar.left, bar.right)[side] for bar in scene_bars):
            assert all(event[key] != [] for event in events), key
    return events


# --------------------------------------------------------------------------------------------- E1, E2, E3


def test_e1_comes_one_second_into_a_still_state() -> None:
    rig, rack = rack_of()
    script = discscene.rack_session(rack, rest=1.0).hold(2.0, rack.changing(1)).hold(3.0, rack.empty())
    events = checked(run(rig, script, reader()), [rack.bar])
    # Tras el toque (de 4 a 6 s), el estado quieto nuevo empieza cuando nadie toca la pila, y su E1 llega un segundo
    # después.
    after = [event for event in events if event["atMicros"] > 6_000_000]  # type: ignore[operator]
    assert after and 6_900_000 <= after[0]["atMicros"] <= 7_200_000  # type: ignore[operator]
    assert same(after[0]) == DISC_READER.same_unsure


def test_e2_comes_at_most_every_two_seconds_and_says_the_same_state() -> None:
    rig, rack = rack_of()
    events = checked(run(rig, discscene.rack_session(rack, rest=16.0), reader()), [rack.bar])
    ats = [event["atMicros"] for event in events]
    assert all(b - a >= DISC_READER.reemit_seconds * MICROS for a, b in zip(ats, ats[1:]))  # type: ignore[operator]
    assert all(same(event) == DISC_READER.same_state for event in events[1:])


def test_e3_after_a_touch_when_the_bar_is_lifted_right_away() -> None:
    # Se toca la pila (las muñecas en ella) y se saca la barra enseguida: un E3 en el último fotograma con la barra en
    # su sitio, con el toque (0,40) y sin medir (el estado quieto desde el toque no llega a medio segundo).
    rig, rack = rack_of()
    script = (discscene.rack_session(rack, rest=1.0).hold(1.0, rack.changing(1)).hold(0.2, rack.gripped())
              .then(1.5, rack.unrack).hold(2.0, rack.back()))
    events = checked(run(rig, script, reader()), [rack.bar])
    last = events[-1]
    # Tras el toque (de 4 a 5 s) y antes de acabar de sacarla (6,7 s): el último fotograma en que el seguimiento la ve
    # en su sitio, que con la subida de 6 cm dentro de su tolerancia (0,2·H) puede ser de cuando ya empezó a subirla.
    assert 5_000_000 <= last["atMicros"] <= 6_700_000  # type: ignore[operator]
    assert (last["leftKg"], last["rightKg"], last["confidence"]) == (None, None, 0.0)
    assert same(last) == DISC_READER.same_unsure


def test_e3_of_the_first_set_of_a_zone_lifted_before_its_e1() -> None:
    # Confirmada al soltarla con su estado quieto todavía por debajo del segundo, y sacada otra vez antes de llegar a
    # él: su lectura sale igual, al levantarla, con lo medido.
    rig, rack = rack_of()
    script = (Script().hold(1.0, rack.empty()).hold(0.6, rack.gripped()).hold(0.6, rack.released())
              .hold(0.2, rack.gripped()).then(1.5, rack.unrack).hold(2.0, rack.back()))
    disc_reader = reader()
    events = checked(run(rig, script, disc_reader), [rack.bar])
    assert len(events) == 1 and events[0]["leftKg"] == [20.0, 10.0]
    assert events[0]["atMicros"] < 3_900_000  # type: ignore[operator] — antes de acabar de sacarla
    assert len(disc_reader._zones) == 1  # noqa: SLF001


# --------------------------------------------------------------------------------------------- «los mismos discos»


def test_two_sets_without_touching_the_discs_are_the_same_discs() -> None:
    # Dos series de 40 s sin tocar los discos, con el usuario fuera del encuadre en el descanso: la cobertura no cuenta
    # la serie, y un fotograma sin nadie con la pila en su sitio cuenta como visto.
    rig, rack = rack_of()
    script = discscene.rack_session(rack, rest=3.0)
    for _ in range(2):
        script.hold(1.0, rack.gripped()).then(1.5, rack.unrack).hold(40.0, rack.back()).then(1.5, rack.rerack)
        script.hold(1.0, rack.gripped()).hold(0.5, rack.released()).hold(4.0, rack.empty())
    events = checked(run(rig, script, reader()), [rack.bar])
    firsts = [event for event in events if same(event) is not None and same(event) != DISC_READER.same_state]
    assert [same(event) for event in firsts] == [DISC_READER.same_across] * 2


@pytest.mark.parametrize("wrists, change", [(0.9, False), (0.9, True), (0.1, True)],
                         ids=["las muñecas, sin cambio", "las muñecas, de 20 a 10 + 5", "la caja, de 20 a 10 + 5"])
def test_a_touch_never_certifies(wrists: float, change: bool) -> None:
    # Cambiar un 20 por un 10 + 5 apenas mueve el ancho (~1,5 mm): lo que lo dice es el toque. También de lado, con
    # las muñecas sin confianza y la caja de la persona sobre la pila más de un segundo.
    rig, rack = rack_of((20.0, 10.0), (20.0,))
    changed = rig.rack_bar((20.0, 10.0), (10.0, 5.0)) if change else rack.bar
    script = (discscene.rack_session(rack, rest=1.0).hold(2.5, rack.changing(1, wrists=wrists))
              .hold(2.5, Moment(changed, None)))
    events = checked(run(rig, script, reader()), [rack.bar, changed])
    after = next(event for event in events if event["atMicros"] > 6_500_000)  # type: ignore[operator]
    assert same(after) == DISC_READER.same_unsure


def test_a_disc_added_without_a_touch_is_a_change() -> None:
    # Pasar por delante menos de un segundo no es un toque; si a la vez la pila cambia de ancho (un 5 más), 0,02.
    rig, rack = rack_of()
    added = rig.rack_bar((20.0, 10.0, 5.0), (20.0, 10.0))
    script = discscene.rack_session(rack, rest=1.0).hold(0.6, rack.changing(1, wrists=0.1)).hold(3.0, Moment(added))
    events = checked(run(rig, script, reader()), [rack.bar, added])
    after = next(event for event in events if event["atMicros"] > 4_600_000)  # type: ignore[operator]
    assert same(after) == DISC_READER.same_changed


def test_passing_in_front_for_less_than_a_second_is_not_a_touch() -> None:
    rig, rack = rack_of()
    script = discscene.rack_session(rack, rest=1.0).hold(0.6, rack.changing(1, wrists=0.1)).hold(3.0, rack.empty())
    events = checked(run(rig, script, reader()), [rack.bar])
    after = next(event for event in events if event["atMicros"] > 4_600_000)  # type: ignore[operator]
    assert same(after) in (DISC_READER.same_across, DISC_READER.same_state)


def test_a_wide_bench_grip_is_not_a_touch() -> None:
    # Las muñecas a ~0,57·H de la cara interior de la pila: fuera de su caja agrandada (0,15·H hacia dentro).
    rig = discscene.bench_rig()
    bench = Bench(rig, rig.rack_bar((20.0, 15.0), (20.0, 15.0)), grip=400.0)
    script = (Script().hold(1.0, Moment(bench.bar)).hold(1.0, bench.gripped()).hold(1.0, bench.released())
              .hold(1.5, Moment(bench.bar)).hold(3.0, bench.gripped()).hold(3.0, Moment(bench.bar)))
    events = checked(run(rig, script, reader()), [bench.bar])
    assert len(events) >= 2
    assert all(same(event) == DISC_READER.same_state for event in events[1:])


# --------------------------------------------------------------------------------------------- huecos y conexiones


def test_after_a_hole_the_zones_stay_and_the_next_reading_compares_with_nothing() -> None:
    rig, rack = rack_of()
    disc_reader = reader()
    first = run(rig, discscene.rack_session(rack, rest=1.0), disc_reader, end=3.5)
    assert first and len(disc_reader._zones) == 1  # noqa: SLF001
    assert disc_reader.hole() == []
    assert len(disc_reader._zones) == 1  # noqa: SLF001 — las confirmadas se quedan, con su escala
    after = checked(run(rig, discscene.rack_session(rack, rest=4.0), disc_reader, start=4.0), [rack.bar])
    assert after and same(after[0]) is None


def test_a_new_connection_starts_without_zones() -> None:
    # Cada conexión del directo es una tubería: la segunda no sabe de la zona de la primera, no lee nada hasta volver a
    # confirmar una y su primera lectura no compara con nada.
    rig, rack = rack_of()
    script = (discscene.rack_session(rack, rest=1.0).hold(4.0, rack.empty())
              .hold(1.0, rack.gripped()).hold(1.0, rack.released()).hold(2.0, rack.empty()))
    whole = run(rig, script, reader())
    assert all(same(event) is not None for event in whole[1:])
    second = run(rig, script, reader(), start=5.0)
    # La segunda conexión empieza a los 5 s, sin zonas: hasta que alguien agarra la barra (9 s) y la suelta (10 s),
    # nada; y su primera lectura no compara con nada.
    assert second and second[0]["atMicros"] >= 9_400_000 and same(second[0]) is None  # type: ignore[operator]


# --------------------------------------------------------------------------------------------- la promesa


def test_the_bound_never_passes_the_last_frame_with_the_bar_in_place() -> None:
    # Con algo pendiente, ninguna lectura sale de antes de lo que el lector ya prometió.
    rig, rack = rack_of()
    script = (discscene.rack_session(rack, rest=1.0).hold(1.0, rack.changing(1)).hold(0.2, rack.gripped())
              .then(1.5, rack.unrack).hold(2.0, rack.back()))
    disc_reader = reader()
    promised = None
    loads = 0
    for pts in script.times():
        moment = script.at(pts / MICROS)
        for event in disc_reader.feed(rig.frame(moment, pts), rig.seen(moment)):
            loads += 1
            assert promised is None or event["atMicros"] >= promised  # type: ignore[operator]
        bound = disc_reader.bound()
        if bound is not None:
            assert bound <= pts
            promised = bound if promised is None else max(promised, bound)
    assert loads >= 2


class FrameFeed:
    """Un decodificador de pega para `Pipeline`: el fotograma de la escena de cada `ptsMicros`."""

    def __init__(self, rig: discscene.Rig, script: Script) -> None:
        self._rig, self._script = rig, script
        self.decoded = self.errors = 0

    def feed(self, kind: int, pts: int, payload: bytes) -> list[object]:
        if kind != KIND_FRAME:
            return []
        self.decoded += 1
        return [self._rig.frame(self._script.at(pts / MICROS), pts)]

    def flush(self) -> list[object]:
        return []


@pytest.mark.parametrize("live", [True, False], ids=["directo, con un hueco", "pasada del fichero"])
def test_no_progress_leaves_a_pending_reading_behind(live: bool) -> None:
    # Con el `bound` de las reps a None (justo tras un hueco) y una lectura pendiente, el de la tubería es el del lector:
    # ningún `progress` deja atrás el E3 de levantar la barra.
    rig, rack = rack_of()
    script = (discscene.rack_session(rack, rest=1.0).hold(2.0, rack.empty()).hold(1.0, rack.changing(1))
              .hold(0.2, rack.gripped()).then(1.5, rack.unrack).hold(1.0, rack.back()))
    pipeline = Pipeline(discscene.header(), FakePoseBackend(lambda pts: rig.seen(script.at(pts / MICROS))))
    pipeline._decoder = FrameFeed(rig, script)  # type: ignore[assignment]  # noqa: SLF001
    promise = Promise(0.0)
    admitted = []
    for pts in script.times():
        found = pipeline.feed(KIND_FRAME, pts, b"")
        if live and pts == 3_533_350:
            found += pipeline.hole()
        admitted += [event for event in found if promise.admit(event)]
        promise.due(pipeline.bound(), pts / MICROS)
    assert promise.refused == 0
    assert [event["type"] for event in admitted].count("load") >= 2


# --------------------------------------------------------------------------------------------- la cámara


def test_the_camera_one_pixel_is_compensated_and_three_start_another_state() -> None:
    rig, rack = rack_of()
    script = discscene.rack_session(rack, rest=2.0).hold(3.0, Moment(rack.bar, shift=(1, 0)))
    disc_reader = reader()
    events = checked(run(rig, script, disc_reader), [rack.bar])
    assert disc_reader._zones[0].states == 1  # noqa: SLF001 — el mismo estado quieto
    assert all(same(event) == DISC_READER.same_state for event in events[1:])
    script = discscene.rack_session(rack, rest=2.0).hold(3.0, Moment(rack.bar, shift=(3, 0)))
    disc_reader = reader()
    events = checked(run(rig, script, disc_reader), [rack.bar])
    after = [event for event in events if event["atMicros"] > 5_000_000]  # type: ignore[operator]
    assert after and same(after[0]) == DISC_READER.same_across
    assert disc_reader._zones[0].line.x == pytest.approx(  # noqa: SLF001 — trasladada con la cámara
        rig.cam.project(rack.bar.center)[0] + 3.0, abs=1.5)


def test_with_both_patches_covered_the_camera_is_unknown_and_moves_nothing() -> None:
    rig, rack = rack_of()
    cover = ((0.0, 0.0, float(rig.cam.width), rig.cam.height / 3.0),)
    script = discscene.rack_session(rack, rest=1.0).hold(3.0, Moment(rack.bar, others=cover, shift=(3, 0)))
    disc_reader = reader()
    run(rig, script, disc_reader)
    zone = disc_reader._zones[0]  # noqa: SLF001
    assert disc_reader._unknown_since is not None  # noqa: SLF001
    assert zone.line.x == pytest.approx(rig.cam.project(rack.bar.center)[0], abs=1.5)  # sin trasladar


# --------------------------------------------------------------------------------------------- lo que no da ningún load


def test_the_emulator_scene_and_the_synthetic_poses_give_no_load() -> None:
    # La escena del emulador (sin barra ni discos) con las sentadillas de palitos de `synthetic.py`: las reps salen,
    # ningún `load`, aunque la cabecera traiga la barra y los discos.
    fixture = Path(__file__).parent / "fixtures" / "escena-emulador.h264"
    start = b"\x00\x00\x00\x01"
    units = [start + unit for unit in fixture.read_bytes().split(start)[1:]]
    config = b"".join(unit for unit in units if unit[4] & 0x1F in (7, 8))
    frames = [unit for unit in units if unit[4] & 0x1F in (1, 5)]
    poses = synthetic.squats(3, before=2.0)
    header = dataclasses.replace(discscene.header(1920, 1080), rotation_degrees=270, mirrored=True)
    pipeline = Pipeline(header, FakePoseBackend(poses.pose_at), DETECTOR, DISC_READER)
    events = pipeline.feed(KIND_CONFIG, 0, config)
    for index in range(round(poses.duration * 30)):
        events += pipeline.feed(KIND_FRAME, round(index * MICROS / 30), frames[index % 90])
    events += pipeline.finish()
    assert [event["type"] for event in events].count("rep") == 3
    assert not [event for event in events if event["type"] == "load"]


def test_without_discs_or_bar_in_the_header_there_is_no_reader() -> None:
    backend = FakePoseBackend(lambda _pts: None)
    for header in (discscene.header(bar=None), dataclasses.replace(discscene.header(), discs=None)):
        assert Pipeline(header, backend)._discs is None  # noqa: SLF001
    disabled = dataclasses.replace(DISC_READER, enabled=False)
    assert Pipeline(discscene.header(), backend, DETECTOR, disabled)._discs is None  # noqa: SLF001
    assert Pipeline(discscene.header(), backend)._discs is not None  # noqa: SLF001


# --------------------------------------------------------------------------------------------- la herramienta de la C2


def test_the_debug_line_carries_the_insides_and_the_load() -> None:
    rig, rack = rack_of()
    lines: list[dict[str, object]] = []
    disc_reader = DiscReader(discscene.header(), DISC_READER, lines.append)
    events = run(rig, discscene.rack_session(rack, rest=1.0), disc_reader)
    assert [line["load"] for line in lines] == events
    first = lines[0]
    assert first["kind"] == "E1" and len(first["sides"]) == 2  # type: ignore[arg-type]
    side = first["sides"][0]  # type: ignore[index]
    assert {"H", "W", "sigmaW", "foldSnr", "arcSnr"} <= set(side)
    assert len(first["top"]) == 5  # type: ignore[arg-type]
    assert all(math.isfinite(float(value)) for value in (side["H"], side["W"]))


def test_the_discs_tool_without_models_says_why(tmp_path: Path, monkeypatch: pytest.MonkeyPatch,
                                                 capsys: pytest.CaptureFixture[str]) -> None:
    monkeypatch.setenv("LECTIO_FUERZA_MODELS", str(tmp_path))
    assert cli.main(["discs", str(tmp_path / "nada.lfz")]) == 1
    assert "No puedo analizar" in capsys.readouterr().err


def test_a_failing_disc_reader_does_not_take_the_reps_with_it(caplog: pytest.LogCaptureFixture) -> None:
    # Si el lector de los discos falla en un fotograma, la tubería lo apunta una vez y sigue sin él: las reps salen.
    class Broken:
        def feed(self, frame: object, seen: object) -> list[dict[str, object]]:
            raise RuntimeError("roto")

        def bound(self) -> int | None:
            return None

        def hole(self) -> list[dict[str, object]]:
            return []

        def finish(self) -> list[dict[str, object]]:
            return []

    poses = synthetic.squats(2, before=2.0)
    rig = discscene.Rig(cam=discscene.Cam(width=540, height=640, f=345.0, cy=480.0))
    script = Script().hold(poses.duration, Moment(None))
    pipeline = Pipeline(discscene.header(540, 640), FakePoseBackend(poses.pose_at))
    pipeline._decoder = FrameFeed(rig, script)  # type: ignore[assignment]  # noqa: SLF001
    pipeline._discs = Broken()  # type: ignore[assignment]  # noqa: SLF001
    events = []
    for pts in script.times(step=round(MICROS / 15)):
        events += pipeline.feed(KIND_FRAME, pts, b"")
    events += pipeline.finish()
    assert [event["type"] for event in events].count("rep") == 2
    assert pipeline._discs is None  # noqa: SLF001
    assert sum("el lector de los discos falló" in record.getMessage() for record in caplog.records) == 1
