"""Dónde está la barra (contrato de la C2a, §4.3 y §9.1): la escala por los hombros, las candidatas que nacen del
agarre y no emiten, las dos maneras de confirmar una zona —soltarla en los ganchos y sacarla hacia arriba— y lo que no
debe confirmar nada: la pausa con la barra a la espalda, volver andando a los ganchos, la pausa de la banca con los
brazos estirados. Sobre la escena sintética de `discscene.py`, sin códec."""

from __future__ import annotations

import math

import discscene
import pytest
from discscene import Bench, Moment, Rack, Script, run

from fuerza.config import DISC_READER
from fuerza.detector.discs import DiscReader
from fuerza.detector.discs.locate import find_candidate, shoulder_width
from fuerza.detector.pose import LEFT_HIP, LEFT_SHOULDER, LEFT_WRIST, RIGHT_HIP, RIGHT_SHOULDER, RIGHT_WRIST


def reader() -> DiscReader:
    return DiscReader(discscene.header(), DISC_READER)


def confirmed(disc_reader: DiscReader) -> list[object]:
    return list(disc_reader._zones)  # noqa: SLF001 — lo que el lector guarda en memoria, para mirarlo


def candidates(disc_reader: DiscReader) -> list[object]:
    return list(disc_reader._candidates)  # noqa: SLF001


# --------------------------------------------------------------------------------------------- la escala y la búsqueda


def test_the_bench_seen_from_the_feet_gives_a_candidate_with_both_stacks() -> None:
    # Tumbado y visto desde los pies, el torso sale escorzado (~20 px) y por debajo del `min_torso_px` de `motion.py`;
    # los hombros quedan de través. Con el torso, H esperada sería unas cinco veces menor que la de verdad y la
    # búsqueda (de 0,5 a 2 veces la esperada) no la alcanzaría; con los hombros, sí.
    rig = discscene.bench_rig()
    bench = Bench(rig, rig.rack_bar((20.0, 15.0), (20.0, 15.0)))
    moment = bench.gripped()
    seen = rig.seen(moment)
    points = seen.pose.points  # type: ignore[union-attr]
    torso = math.dist(((points[LEFT_SHOULDER][0] + points[RIGHT_SHOULDER][0]) / 2,
                       (points[LEFT_SHOULDER][1] + points[RIGHT_SHOULDER][1]) / 2),
                      ((points[LEFT_HIP][0] + points[RIGHT_HIP][0]) / 2, (points[LEFT_HIP][1] + points[RIGHT_HIP][1]) / 2))
    shoulders = shoulder_width(seen)
    assert torso < 24.0 < shoulders  # type: ignore[operator]
    true_height = discscene.true_height(rig, bench.bar)
    assert torso * 450.0 / 360.0 < 0.5 * true_height  # con el torso, fuera de la búsqueda
    left, right = sorted((points[LEFT_WRIST][:2], points[RIGHT_WRIST][:2]))
    grip = discscene.grip_of(rig, bench.bar, bench.grip)
    found = find_candidate(rig.image(moment, 0), type(grip)(0, left, right, shoulders), 450.0, DISC_READER)
    assert found is not None
    assert [side.kind for side in found.sides] == ["stack", "stack"]
    assert abs(found.height / true_height - 1.0) < DISC_READER.pair_height_match


@pytest.mark.parametrize("discs", [(20.0, 10.0), ()], ids=["con pilas", "vacía"])
@pytest.mark.parametrize("drop", [80.0, -80.0], ids=["por debajo", "por encima"])
def test_wrists_off_the_bar_axis_still_give_a_candidate(discs: tuple[float, ...], drop: float) -> None:
    # El punto «muñeca» de COCO es la articulación, no la barra: con la barra en la palma (antebrazos verticales en el
    # rack y en la banca) queda unos 5–9 cm por debajo de su eje. La barra está igual en el tramo de las muñecas
    # (±0,4·H, `_segment`): sus dos lados tienen que casar entre sí, no con la recta de las muñecas a ±0,15·H.
    rig = discscene.Rig()
    bar = rig.rack_bar(discs, discs)
    found = find_candidate(rig.image(Moment(bar), 0), discscene.grip_of(rig, bar, drop=drop), 450.0, DISC_READER)
    assert found is not None
    assert [side.kind for side in found.sides] == (["stack", "stack"] if discs else ["sleeve", "sleeve"])
    # La recta de la zona, la de la barra y no la de las muñecas.
    assert abs(found.line.y - rig.cam.project(bar.center)[1]) < 3.0


def test_a_candidate_does_not_emit_anything() -> None:
    # Agarrada quieta en los ganchos y sin soltarla ni sacarla: una candidata, y ningún `load`.
    rig = discscene.Rig()
    rack = Rack(rig, rig.rack_bar((20.0, 10.0), (20.0, 10.0)))
    disc_reader = reader()
    events = run(rig, Script().hold(1.0, rack.empty()).hold(4.0, rack.gripped()), disc_reader)
    assert events == []
    assert len(candidates(disc_reader)) == 1 and confirmed(disc_reader) == []


# --------------------------------------------------------------------------------------------- confirmar


def test_it_is_confirmed_by_releasing_it_in_the_hooks() -> None:
    rig = discscene.Rig()
    rack = Rack(rig, rig.rack_bar((20.0, 10.0), (20.0, 10.0)))
    disc_reader = reader()
    events = run(rig, discscene.rack_session(rack), disc_reader)
    assert len(confirmed(disc_reader)) == 1 and candidates(disc_reader) == []
    # Agarrada desde el segundo 1 y suelta en el 2: confirmada medio segundo después, con su estado quieto de más de
    # un segundo, y su E1 en ese fotograma.
    assert [event["leftKg"] for event in events][:1] == [[20.0, 10.0]]
    assert 2_400_000 <= events[0]["atMicros"] <= 2_700_000  # type: ignore[operator]


def test_it_is_confirmed_by_lifting_it_out_of_the_hooks() -> None:
    rig = discscene.Rig()
    rack = Rack(rig, rig.rack_bar((20.0, 10.0), (20.0, 10.0)))
    disc_reader = reader()
    script = Script().hold(1.0, rack.empty()).hold(1.4, rack.gripped()).then(1.5, rack.unrack).hold(3.0, rack.back())
    events = run(rig, script, disc_reader)
    assert len(confirmed(disc_reader)) == 1
    # Su E3, en el fotograma en que se ve subir (antes de la primera rep), con lo medido en su estado quieto de antes.
    assert len(events) == 1
    assert 2_400_000 <= events[0]["atMicros"] <= 2_900_000  # type: ignore[operator]
    assert events[0]["leftKg"] == [20.0, 10.0] and events[0]["previous"] is None


def test_the_squat_pause_after_the_step_back_neither_confirms_nor_replaces_the_rack() -> None:
    rig = discscene.Rig()
    rack = Rack(rig, rig.rack_bar((20.0, 10.0), (20.0, 10.0)))
    disc_reader = reader()
    script = (discscene.rack_session(rack)
              .hold(1.0, rack.gripped()).then(1.5, rack.unrack).hold(3.0, rack.back())
              .then(2.4, rack.squat).then(2.4, rack.squat).hold(1.0, rack.back())
              .then(1.5, rack.rerack).hold(1.0, rack.gripped()).hold(0.5, rack.released()).hold(3.0, rack.empty()))
    events = run(rig, script, disc_reader)
    zones = confirmed(disc_reader)
    assert len(zones) == 1 and candidates(disc_reader) == []
    # La zona del rack, y no la de la pausa: vuelta a encontrar en los ganchos (su H y su recta, las de los ganchos) y
    # con su lectura de después, que compara con la de antes de la serie.
    hooks = rig.cam.project(rack.bar.center)[1]
    assert abs(zones[0].height / discscene.true_height(rig, rack.bar) - 1.0) < 0.03  # type: ignore[attr-defined]
    assert abs(zones[0].line.y - hooks) < 3.0  # type: ignore[attr-defined]
    assert zones[0].status == "in_place"  # type: ignore[attr-defined]
    after = next(event for event in events if event["atMicros"] > 18_000_000)  # type: ignore[operator]
    assert after["previous"]["sameConfidence"] == 0.99  # type: ignore[index]


def test_without_a_confirmed_rack_the_pause_out_of_the_hooks_does_not_confirm() -> None:
    # Nadie la soltó en los ganchos y no se vio sacarla: la pausa con la barra a la espalda deja una candidata, la
    # serie empieza bajando y no la confirma, y volver andando a los ganchos (H cambia) tampoco.
    rig = discscene.Rig()
    rack = Rack(rig, rig.rack_bar((20.0, 10.0), (20.0, 10.0)))
    disc_reader = reader()
    script = (Script().hold(1.0, rack.back()).hold(2.0, rack.back())
              .then(2.4, rack.squat).then(2.4, rack.squat).hold(1.5, rack.back()).then(2.0, rack.rerack)
              .hold(2.0, rack.empty()))
    events = run(rig, script, disc_reader)
    assert events == [] and confirmed(disc_reader) == []


def test_the_bench_pause_with_the_arms_extended_does_not_confirm() -> None:
    # La barra sobre el pecho con los brazos estirados: una candidata; la serie empieza bajando y no la confirma.
    rig = discscene.bench_rig()
    bench = Bench(rig, rig.rack_bar((20.0, 15.0), (20.0, 15.0)))
    disc_reader = reader()
    script = Script().hold(1.0, bench.held()).hold(1.5, bench.held()).then(2.0, bench.press).then(2.0, bench.press)
    events = run(rig, script, disc_reader)
    assert events == [] and confirmed(disc_reader) == []


def test_a_fourth_confirmed_zone_evicts_the_one_unseen_for_longest() -> None:
    # Cuatro sitios a distintas alturas (unos 60 px entre uno y otro, más que el tramo de la barra de una zona): la
    # barra pasa de uno a otro, y en cada uno la agarran y la sueltan.
    rig = discscene.Rig()
    places = [0.0, -300.0, -600.0, 300.0]
    script = Script()
    racks = [Rack(rig, rig.rack_bar((20.0, 10.0), (20.0, 10.0)).moved(dy=dy)) for dy in places]
    for rack in racks:
        script.hold(1.0, rack.empty()).hold(1.0, rack.gripped()).hold(1.0, rack.released()).hold(1.5, rack.empty())
    disc_reader = reader()
    run(rig, script, disc_reader)
    rows = sorted(round(zone.line.y) for zone in confirmed(disc_reader))  # type: ignore[attr-defined]
    expected = sorted(round(rig.cam.project(rack.bar.center)[1]) for rack in racks[1:])
    assert len(rows) == DISC_READER.max_zones
    assert all(abs(a - b) <= 3 for a, b in zip(rows, expected, strict=True)), (rows, expected)


# --------------------------------------------------------------------------------------------- la barra vacía y otras


def test_the_empty_bar_gives_a_zone_with_the_scale_of_the_sleeve_and_is_asked() -> None:
    rig = discscene.Rig()
    rack = Rack(rig, rig.rack_bar((), ()))
    disc_reader = reader()
    events = run(rig, discscene.rack_session(rack), disc_reader)
    zone = confirmed(disc_reader)[0]
    assert zone.found.sleeve_scale and [side.kind for side in zone.sides] == ["sleeve", "sleeve"]  # type: ignore[attr-defined]
    assert (events[0]["leftKg"], events[0]["rightKg"]) == ([], [])
    assert events[0]["confidence"] <= DISC_READER.empty_confidence_cap  # type: ignore[operator]


def test_one_loaded_side_gives_its_stack_and_the_other_empty_and_never_a_safe_symmetric_load() -> None:
    rig = discscene.Rig()
    rack = Rack(rig, rig.rack_bar((20.0,), ()))
    disc_reader = reader()
    events = run(rig, discscene.rack_session(rack), disc_reader)
    zone = confirmed(disc_reader)[0]
    assert [side.kind for side in zone.sides] == ["stack", "sleeve"]  # type: ignore[attr-defined]
    for event in events:
        assert event["rightKg"] == []
        assert not (event["leftKg"] == event["rightKg"] and event["confidence"] >= 0.95)  # type: ignore[operator]


def test_discs_stored_off_the_line_make_no_zone() -> None:
    # Una barra cargada guardada más abajo en el rack, y la persona agarra la barra vacía de los ganchos: la zona es
    # la de la barra vacía, con sus mangas, y no la de los discos guardados.
    rig = discscene.Rig()
    rack = Rack(rig, rig.rack_bar((), ()))
    stored = rig.rack_bar((20.0, 15.0), (20.0, 15.0)).moved(dy=380.0, dx=40.0)
    script = Script()
    for moment in (rack.empty(), rack.gripped(), rack.released(), rack.empty()):
        script.hold(1.0 if moment.body is not None else 1.5, Moment(moment.bar, moment.body, props=(stored,)))
    disc_reader = reader()
    run(rig, script, disc_reader)
    zones = confirmed(disc_reader)
    assert len(zones) == 1 and zones[0].found.sleeve_scale  # type: ignore[attr-defined]


def test_a_pull_up_bar_gives_neither_sleeve_nor_zone() -> None:
    # Un tubo sin escalón y del mismo grosor de punta a punta, agarrado: ni pila ni manga, ninguna zona.
    rig = discscene.Rig(rack=None)
    tube = discscene.Bar(rig.world(0.0, 1500.0, 3300.0), tube=True)
    body = discscene.standing(rig, 0.0, 3400.0, discscene.hands_on(tube, 300.0))
    found = find_candidate(rig.image(Moment(tube, body), 0), discscene.grip_of(rig, tube, 300.0), 450.0, DISC_READER)
    assert found is None
    disc_reader = reader()
    events = run(rig, Script().hold(2.0, Moment(tube, body)).hold(1.0, Moment(tube, None)), disc_reader)
    assert events == [] and confirmed(disc_reader) == [] and candidates(disc_reader) == []
