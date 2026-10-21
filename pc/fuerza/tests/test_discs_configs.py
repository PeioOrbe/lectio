"""Qué carga es (contrato de la C2a, §4.6 y §9.1): las configuraciones de un lado, cuándo no se lee, y el posterior con
su confianza honesta. Medidas puestas a mano: aquí no hay imagen."""

from __future__ import annotations

import dataclasses
import json
import random

import discscene
import numpy as np
import pytest

from fuerza.config import DISC_READER
from fuerza.detector.discs.configs import EMPTY, STACK, UNKNOWN, Inventory, SideMeasure, posterior
from fuerza.records import Lfz1Disc
from fuerza.replay import Script

FACTORY = DISC_READER
# Unos σ de calibrado (la C2): lo que la cuenta del contrato llama «~2 mm» de poder separador.
CALIBRATED = dataclasses.replace(DISC_READER, uncalibrated_sigma_factor=1.0, sigma_delta_mm=1.0, sigma_tau_mm=0.5,
                                 sigma_gap_mm=0.3, sigma_scale=0.003)
TINY = dataclasses.replace(DISC_READER, uncalibrated_sigma_factor=1.0, sigma_delta_mm=0.15, sigma_tau_mm=0.1,
                           sigma_gap_mm=0.1, sigma_scale=0.001)
INVENTORY = Inventory.from_discs(discscene.inventory(), DISC_READER)


def stack(width: float | None, joints: np.ndarray | None = None, sigma: float = 0.3) -> SideMeasure:
    return SideMeasure(STACK, width, sigma, joints, 5.0, 4.8, 0.5)


def grooves(width: float, at: list[float], depth: float = 12.0, seed: int = 1) -> np.ndarray:
    """El perfil del canto entre sus bordes, una muestra cada 4,8 mm, con surcos en `at` (mm desde fuera)."""
    rng = np.random.default_rng(seed)
    m = 5.0 + 4.8 * np.arange(int((width - 10.0) / 4.8) + 1)
    values = 50.0 + rng.normal(0.0, 0.5, m.size)
    for joint in at:
        values -= depth * np.exp(-0.5 * ((m - joint) / 2.5) ** 2)
    return values


def load_of(reading: object, at: int = 1_000_000) -> dict[str, object]:
    return {
        "type": "load", "atMicros": at, "leftKg": reading.left, "rightKg": reading.right,  # type: ignore[attr-defined]
        "confidence": reading.confidence, "referenceCardVisible": False,  # type: ignore[attr-defined]
        "method": "thickness_v1",
        "alternatives": [{"leftKg": l, "rightKg": r, "probability": p}
                         for l, r, p in reading.alternatives],  # type: ignore[attr-defined]
        "previous": None,
    }


# --------------------------------------------------------------------------------------------- las configuraciones


def test_the_factory_inventory_gives_sixteen_per_side() -> None:
    factory = [Lfz1Disc(w, 2, None, 450, round(discscene.THICKNESS[w])) for w in (20.0, 15.0, 10.0, 5.0)]
    inventory = Inventory.from_discs(factory, DISC_READER)
    assert inventory.readable and len(inventory.configs) == 16
    assert ((), 0, 0.0) in [(c.discs, c.grams, c.width_mm) for c in inventory.configs]
    # De mayor a menor de dentro afuera, con su hueco entre discos, y la junta contada desde fuera.
    ten_five = next(c for c in inventory.configs if c.discs == (10.0, 5.0))
    assert ten_five.width_mm == pytest.approx(37.0 + 25.0 + 0.5)
    assert ten_five.joints_mm == pytest.approx((25.25,))
    four = [Lfz1Disc(w, 4, None, 450, round(discscene.THICKNESS[w])) for w in (20.0, 15.0, 10.0, 5.0)]
    assert len(Inventory.from_discs(four, DISC_READER).configs) == 81


@pytest.mark.parametrize(
    "discs, readable",
    [
        ([Lfz1Disc(20.0, 2, None, None, 61), Lfz1Disc(10.0, 2, None, 450, 37)], False),  # sin diámetro
        ([Lfz1Disc(20.0, 2, None, 450, 61), Lfz1Disc(10.0, 2, None, 444, 37)], False),  # 6 mm de diferencia
        ([Lfz1Disc(20.0, 2, None, 450, 61), Lfz1Disc(10.0, 2, None, 446, 37)], True),  # 4 mm: el mismo
        ([Lfz1Disc(20.0, 2, None, 450, 61), Lfz1Disc(10.0, 2, None, 450, None)], False),  # sin grosor
        # Un disco suelto (count 1) no cabe en una carga simétrica y no cuenta para nada, tampoco para el diámetro.
        ([Lfz1Disc(20.0, 2, None, 450, 61), Lfz1Disc(2.5, 1, None, None, None)], True),
        ([Lfz1Disc(20.0, 2, None, 450, 61), Lfz1Disc(2.5, 1, None, 300, 15)], True),
        ([Lfz1Disc(20.0, 1, None, 450, 61)], False),  # nada utilizable
    ],
)
def test_when_the_load_is_not_read(discs: list[Lfz1Disc], readable: bool) -> None:
    inventory = Inventory.from_discs(discs, DISC_READER)
    assert inventory.readable is readable
    reading = posterior(inventory, stack(61.0), stack(61.0), DISC_READER)
    if not readable:
        assert (reading.left, reading.right, reading.confidence, reading.alternatives) == (None, None, 0.0, [])


def test_nothing_measured_reads_nothing() -> None:
    reading = posterior(INVENTORY, SideMeasure(UNKNOWN), stack(None), DISC_READER)
    assert (reading.left, reading.right, reading.confidence, reading.alternatives) == (None, None, 0.0, [])


# --------------------------------------------------------------------------------------------- el posterior


@pytest.mark.parametrize("config", [c for c in INVENTORY.configs if c.n])
def test_with_small_sigmas_every_load_resolves(config: object) -> None:
    width = config.width_mm  # type: ignore[attr-defined]
    reading = posterior(INVENTORY, stack(width, sigma=0.1), stack(width, sigma=0.1), TINY)
    assert reading.confidence >= 0.95
    assert sum(reading.left) == pytest.approx(sum(config.discs))  # type: ignore[attr-defined, arg-type]
    assert sum(reading.right) == pytest.approx(sum(config.discs))  # type: ignore[attr-defined, arg-type]


def test_sixty_against_fifty_without_joints_is_not_safe_and_says_so() -> None:
    # 20 frente a 10 + 5 por lado: el mismo ancho (61 frente a 62,5 mm). Sin juntas, nunca segura, y la otra en las
    # alternativas.
    reading = posterior(INVENTORY, stack(61.0), stack(61.0), FACTORY)
    assert reading.confidence < 0.95
    assert ([10.0, 5.0], [10.0, 5.0]) in [(left, right) for left, right, _ in reading.alternatives]
    calibrated = posterior(INVENTORY, stack(61.0), stack(61.0), CALIBRATED)
    assert calibrated.confidence < 0.95  # calibrar no separa dos cargas del mismo ancho


def test_with_visible_joints_it_resolves() -> None:
    profile_left, profile_right = grooves(62.5, [25.25]), grooves(62.5, [25.25], seed=2)
    blind = posterior(INVENTORY, stack(62.5), stack(62.5), CALIBRATED)
    seen = posterior(INVENTORY, stack(62.5, profile_left), stack(62.5, profile_right), CALIBRATED)
    assert blind.confidence < 0.95
    assert (seen.left, seen.right) == ([10.0, 5.0], [10.0, 5.0]) and seen.confidence >= 0.95
    # Y un canto liso no inventa una junta: no se pasa a 10 + 5.
    flat = posterior(INVENTORY, stack(61.0, grooves(61.0, [])), stack(61.0, grooves(61.0, [], seed=2)), CALIBRATED)
    assert flat.left == [20.0]


def test_twenty_against_fifteen_resolves_calibrated_and_not_with_the_factory_sigmas() -> None:
    # Un 15 por lado (49 mm) frente a sus vecinas a 12 mm: con los σ de fábrica (sin calibrar, × 2) no es segura.
    factory = posterior(INVENTORY, stack(49.0), stack(49.0), FACTORY)
    calibrated = posterior(INVENTORY, stack(49.0), stack(49.0), CALIBRATED)
    assert factory.left == [15.0] and factory.confidence < 0.95
    assert calibrated.left == [15.0] and calibrated.confidence >= 0.95


def test_a_real_asymmetry_comes_out_as_two_lists_of_different_sums() -> None:
    reading = posterior(INVENTORY, stack(61.0), stack(98.5), TINY)
    assert (reading.left, reading.right) == ([20.0], [20.0, 10.0])
    assert sum(reading.left) != sum(reading.right)  # type: ignore[arg-type]


def test_an_empty_side_affirmed_and_a_loaded_one_never_give_a_safe_symmetric_load() -> None:
    for settings in (FACTORY, CALIBRATED):
        reading = posterior(INVENTORY, stack(61.0), SideMeasure(EMPTY), settings)
        assert reading.right == []
        assert not (reading.left == reading.right and reading.confidence >= 0.95)


def test_the_empty_bar_with_the_scale_of_the_sleeve_is_asked_once() -> None:
    capped = posterior(INVENTORY, SideMeasure(EMPTY), SideMeasure(EMPTY), FACTORY, sleeve_scale=True)
    assert (capped.left, capped.right) == ([], []) and capped.confidence == FACTORY.empty_confidence_cap
    measured = posterior(INVENTORY, SideMeasure(EMPTY), SideMeasure(EMPTY), FACTORY)
    assert measured.confidence > FACTORY.empty_confidence_cap


def test_a_side_without_width_is_null_even_if_the_posterior_gives_it_a_sum() -> None:
    reading = posterior(INVENTORY, stack(98.5), stack(None), FACTORY)
    assert reading.right is None and reading.left is not None


def test_the_alternatives_are_well_formed_for_any_measure() -> None:
    # Lo que sale del posterior pasa siempre la validación del modo de prueba, que es la del motor de la tableta (las
    # doce malformaciones de protocol.md §3.4): como mucho tres, de suma distinta, ordenadas, con la suma ≤ 1, y
    # ninguna con la suma de la lectura si esta es de un lado o simétrica.
    rng = random.Random(23)
    for _ in range(300):
        sides = []
        for _side in range(2):
            kind = rng.choice((STACK, STACK, STACK, EMPTY, UNKNOWN))
            width = rng.choice((None, rng.uniform(0.0, 190.0))) if kind == STACK else None
            sides.append(SideMeasure(kind, width, rng.uniform(0.1, 3.0)))
        settings = rng.choice((FACTORY, CALIBRATED, TINY))
        reading = posterior(INVENTORY, sides[0], sides[1], settings, sleeve_scale=rng.random() < 0.3)
        Script.parse((json.dumps(load_of(reading)) + "\n").encode("utf-8"))
        assert len(reading.alternatives) <= 3
        probabilities = [p for _, _, p in reading.alternatives]
        assert probabilities == sorted(probabilities, reverse=True)
        assert reading.confidence + sum(probabilities) <= 1.0 + 1e-9
