"""Cuándo sale un `load` y qué dice su `previous` (contrato de la C2a, §4.4, §4.7, §4.8 y §9.1), sobre la escena
sintética de `discscene.py`, sin códec: E1, E2 y E3; «los mismos discos» con su confianza en cada caso; los huecos y las
conexiones nuevas; la promesa (`bound`); la cámara; y lo que no debe dar ningún `load`."""

from __future__ import annotations

import dataclasses
import json
import math
from pathlib import Path

import discscene
import numpy as np
import pytest
import synthetic
from discscene import Bench, Moment, Rack, Script, run

from fuerza import __main__ as cli
from fuerza.config import DETECTOR, DISC_READER
from fuerza.detector.discs import DiscReader
from fuerza.detector.discs.reader import _profiles_agree, _Reading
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


# --------------------------------------------------------------------------------------------- la escala (C2)


def test_the_scale_of_the_bar_in_use_is_the_disc_of_20_kg_over_its_height_in_the_hooks() -> None:
    # La C2, segunda entrega: con `mm_per_px` la tubería pone en centímetros el recorrido y la velocidad de cada rep
    # (`Rep.to_event`). Es el diámetro del disco de 20 kg de la cabecera sobre la altura en píxeles de las pilas de la
    # barra en uso, tal como se encontraron en los soportes; sin ninguna zona todavía, nada.
    rig, rack = rack_of()
    disc_reader = reader()
    assert disc_reader.mm_per_px() is None
    run(rig, discscene.rack_session(rack, rest=1.0), disc_reader)
    scale = disc_reader.mm_per_px()
    assert scale is not None
    assert scale == pytest.approx(discscene.DIAMETER / rig.disc_height_px(rack.bar), rel=0.1)
    # Sin el diámetro del disco de 20 kg en la cabecera no hay escala, aunque las pilas se encuentren igual con el de
    # fábrica: un diámetro supuesto daría centímetros supuestos. Es la misma condición con la que la tableta enseña una
    # velocidad (`SessionLog`).
    discs = tuple(
        dataclasses.replace(disc, diameter_mm=None) if disc.weight_kg == 20.0 else disc for disc in discscene.inventory()
    )
    unscaled = DiscReader(discscene.header(discs=discs), DISC_READER)
    run(rig, discscene.rack_session(rack, rest=1.0), unscaled)
    assert unscaled._zones and unscaled.mm_per_px() is None  # noqa: SLF001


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


def test_a_touch_gives_its_reading_right_away_and_the_bar_lifted_after_it_needs_no_e3() -> None:
    # Se toca la pila (las muñecas en ella) y se saca la barra enseguida: la lectura del toque sale en cuanto se ve
    # (tres fotogramas), sin medir y con el toque (0,40), y es la última antes de sacarla. El estado quieto desde el
    # toque no llega a medio segundo, así que al levantarla no hay nada más que decir: `LoadForSet` toma la del toque.
    rig, rack = rack_of()
    script = (discscene.rack_session(rack, rest=1.0).hold(1.0, rack.changing(1)).hold(0.2, rack.gripped())
              .then(1.5, rack.unrack).hold(2.0, rack.back()))
    events = checked(run(rig, script, reader()), [rack.bar])
    last = events[-1]
    assert 4_000_000 <= last["atMicros"] <= 4_500_000  # type: ignore[operator] — el toque empieza a los 4 s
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


def profiled(profiles: tuple[np.ndarray | None, np.ndarray | None],
             widths: tuple[float | None, float | None]) -> _Reading:
    """Una lectura con solo lo que mira `_profiles_agree`: el perfil y el ancho de cada lado."""
    return _Reading(at=0, zone=1, state=None, kinds=("stack", "stack"), refs=(None, None), sigmas=(0.0, 0.0),
                    height=90.0, profiles=profiles, widths=widths, event={})


def test_profiles_one_sample_apart_are_compared_on_what_they_share() -> None:
    # Los dos perfiles de un lado empiezan en el mismo `m` y con el mismo paso, pero acaban donde dice la H de cada
    # lectura: una muestra de más no puede saltarse la comparación, que es lo único que separa un 20 de un 10 + 5 (el
    # mismo ancho) cuando no se vio el toque.
    rng = np.random.default_rng(5)
    before = rng.normal(60.0, 8.0, 634)
    other = rng.normal(60.0, 8.0, 633)
    again = before[:633] + rng.normal(0.0, 0.2, 633)
    widths = (61.0, 61.0)
    assert not _profiles_agree(profiled((before, before), widths), profiled((other, other), widths), DISC_READER)
    assert _profiles_agree(profiled((before, before), widths), profiled((again, again), widths), DISC_READER)
    # Y dos perfiles que no se pudieron comparar (sin el ancho de ninguna de las dos) no se dan por los mismos discos.
    unread = (None, None)
    assert not _profiles_agree(profiled((before, None), unread), profiled((again, None), unread), DISC_READER)
    # Sin perfiles que comparar (dos mangas), lo dice el resto de §4.7.
    assert _profiles_agree(profiled((None, None), unread), profiled((None, None), unread), DISC_READER)


def test_a_change_of_a_few_millimetres_without_a_touch_is_not_the_same_discs() -> None:
    # Un 20 (61 mm) por un 25 (68 mm) en un lado, sin ver el toque: el tramo entre extremos se mueve unos 7 mm, más
    # que el ruido de dos lecturas de un segundo y menos que «cambió» (10 mm): ni los mismos discos (0,99) ni otros
    # seguro (0,02), sino «no se sabe» (0,40). Con una ventana corta, el σ de los extremos no puede salir de la curva
    # del arco, que es la misma en las dos lecturas y no es ruido.
    thickness = {25.0: 68.0, **discscene.THICKNESS}
    rig = discscene.Rig(thickness=thickness)
    rack = Rack(rig, rig.rack_bar((20.0, 10.0), (20.0, 10.0)))
    changed = rig.rack_bar((20.0, 10.0), (25.0, 10.0))
    script = discscene.rack_session(rack, rest=1.0).hold(0.6, rack.changing(1, wrists=0.1)).hold(3.0, Moment(changed))
    disc_reader = DiscReader(discscene.header(discs=discscene.inventory(thickness)), DISC_READER)
    events = checked(run(rig, script, disc_reader), [rack.bar, changed])
    after = next(event for event in events if event["atMicros"] > 4_600_000)  # type: ignore[operator]
    assert same(after) == DISC_READER.same_unsure


@pytest.mark.parametrize("before, after", [(((), ()), ((20.0,), (20.0,))),
                                           (((20.0, 10.0), (20.0, 10.0)), ((20.0, 10.0, 5.0), (20.0, 10.0, 5.0))),
                                           (((20.0,), (20.0,)), ((), ()))],
                         ids=["vacía → 20 | 20", "20 + 10 → 20 + 10 + 5", "20 | 20 → vacía"])
def test_discs_changed_on_the_hooks_are_looked_for_again(before: tuple[tuple[float, ...], tuple[float, ...]],
                                                        after: tuple[tuple[float, ...], tuple[float, ...]]) -> None:
    # Cargar la barra vacía en los ganchos (el calentamiento de casi siempre), añadirle un disco o descargarla: la barra
    # no se va, así que la zona no se vuelve a encontrar. Con los lados de antes, un lado que era manga sería «vacío
    # afirmado» con discos encima (60 kg dichos 20), el pliegue de una pila se buscaría alrededor del ancho de antes, y
    # una pila descargada no se encontraría nunca más (sin lectura).
    rig = discscene.Rig()
    rack = Rack(rig, rig.rack_bar(*before))
    changed = rig.rack_bar(*after)
    script = (discscene.rack_session(rack, rest=2.0).hold(2.5, rack.changing(1)).hold(2.5, rack.changing(-1))
              .hold(5.0, Moment(changed, None)))
    disc_reader = reader()
    events = checked(run(rig, script, disc_reader), [rack.bar, changed])
    kinds = ["stack", "stack"] if after[0] else ["sleeve", "sleeve"]
    assert [side.kind for side in disc_reader._zones[0].sides] == kinds  # noqa: SLF001
    later = [event for event in events if event["atMicros"] > 10_000_000]  # type: ignore[operator]
    assert later and (not after[0] or all([] not in (event["leftKg"], event["rightKg"]) for event in later))
    truth = round(sum(after[0]) * 1000)

    def sums(event: dict[str, object]) -> set[int] | None:
        sides = (event["leftKg"], event["rightKg"])
        return None if None in sides else {round(sum(side) * 1000) for side in sides}  # type: ignore[arg-type]

    assert any(sums(event) == {truth} for event in later)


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


def test_with_two_bars_in_view_the_reading_before_a_set_is_of_its_own_bar() -> None:
    # La de sentadilla en su rack (80 kg) y la de banca (60 kg), las dos confirmadas; las series, en la banca. El `load`
    # no dice de qué barra es y la tableta toma la última lectura antes de la serie (`LoadForSet`): mientras la barra
    # en uso es la de la banca, la otra no puede emitir (sus E1 y E2 de quieta, con la ventana que se desliza o tras
    # pasarle alguien por delante), o la serie de banca se quedaría con su lectura. Y al sacar la de la banca, la
    # última lectura de la tubería tiene que ser suya.
    rig = discscene.Rig(rack=(-1300.0, 1400.0, 3500.0))
    squat = Rack(rig, rig.rack_bar((20.0, 10.0), (20.0, 10.0)))
    bench = Rack(rig, discscene.Bar(rig.world(1300.0, 1050.0, 3300.0), (20.0,), (20.0,)))

    def beside(moment: Moment, other: Rack) -> Moment:
        return dataclasses.replace(moment, props=(other.bar,))

    def shape(rack: Rack, move: object) -> object:
        return lambda fraction: beside(move(fraction), squat if rack is bench else bench)  # type: ignore[operator]

    script = Script().hold(1.0, beside(squat.empty(), bench))
    script.hold(1.0, beside(squat.gripped(), bench)).hold(1.0, beside(squat.released(), bench))
    script.hold(3.0, beside(squat.empty(), bench))
    confirming = script.duration
    script.hold(1.0, beside(bench.gripped(), squat)).hold(1.0, beside(bench.released(), squat))
    script.hold(3.0, beside(bench.empty(), squat))
    script.hold(1.0, beside(bench.gripped(), squat)).then(1.5, shape(bench, bench.unrack))  # type: ignore[arg-type]
    script.hold(8.0, beside(bench.back(), squat)).then(1.5, shape(bench, bench.rerack))  # type: ignore[arg-type]
    script.hold(1.0, beside(bench.released(), squat)).hold(10.0, beside(bench.empty(), squat))
    script.hold(2.0, beside(bench.gripped(), squat)).then(1.5, shape(bench, bench.unrack))  # type: ignore[arg-type]
    unracked = script.duration
    script.hold(2.0, beside(bench.back(), squat))
    lines: list[dict[str, object]] = []
    disc_reader = DiscReader(discscene.header(), DISC_READER, lines.append)
    run(rig, script, disc_reader)
    zones = {zone.number: zone for zone in disc_reader._zones}  # noqa: SLF001
    assert len(zones) == 2
    bench_zone = max(zones)  # la segunda que se confirma
    after = [line for line in lines if line["load"]["atMicros"] > (confirming + 1.0) * MICROS]  # type: ignore[index]
    assert after and all(line["zone"] == bench_zone for line in after), [(line["zone"], line["kind"]) for line in after]
    before_set = [line for line in lines if line["load"]["atMicros"] < unracked * MICROS]  # type: ignore[index]
    assert before_set[-1]["zone"] == bench_zone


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


def test_a_long_disc_change_does_not_hold_the_promise() -> None:
    # Tras la lectura, 20 s agachado junto a la pila derecha, quitándole los discos: el lado queda tapado por su caja
    # todo ese rato. La tableta solo cierra la serie de antes con un `progress` que deje atrás su fin más la pausa, así
    # que retener la promesa en el último fotograma con la pila a la vista retrasaría el descanso, el pitido y las
    # preguntas lo que dure el cambio. Lo que esa promesa guardaba —que `LoadForSet` no elija la lectura de antes del
    # cambio— lo da una lectura en el fotograma del toque, sin lados y con el toque (0,40).
    rig, rack = rack_of()
    bare = rig.rack_bar((20.0, 10.0), ())
    script = discscene.rack_session(rack, rest=3.0).hold(20.0, rack.changing(1, bare)).hold(4.0, rack.empty(bare))
    disc_reader = reader()
    promised = None
    lags = []
    events = []
    for pts in script.times():
        moment = script.at(pts / MICROS)
        for event in disc_reader.feed(rig.frame(moment, pts), rig.seen(moment)):
            assert promised is None or event["atMicros"] >= promised  # type: ignore[operator]
            events.append(event)
        bound = disc_reader.bound()
        if bound is not None:
            promised = bound if promised is None else max(promised, bound)
        if 7_500_000 <= pts <= 25_000_000:
            lags.append(pts - (pts if bound is None else bound))
    checked(events, [rack.bar, bare])
    touch = next(event for event in events if event["atMicros"] > 5_000_000)  # type: ignore[operator]
    assert touch["atMicros"] <= 6_500_000  # type: ignore[operator] — en cuanto se ve el toque (un segundo de caja)
    assert (touch["leftKg"], touch["rightKg"], same(touch)) == (None, None, DISC_READER.same_unsure)
    assert max(lags) <= MICROS, max(lags)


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
