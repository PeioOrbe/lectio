"""Las medidas de una pila (contrato de la C2a, §4.5 y §9.1), sobre fotogramas rendidos sin códec: la escena sintética
de `discscene.py`, no vídeo de nadie. La búsqueda de la pila es la del lector (`locate.find_candidate`) con un agarre
puesto donde están las manos, y la medida, la suya (`measure.measure_stack`) sobre cuatro segundos."""

from __future__ import annotations

import dataclasses
import math

import discscene
import pytest

from fuerza.config import DISC_READER
from fuerza.detector.discs.configs import STACK

LOADS = [(20.0, 10.0), (5.0,), (15.0, 5.0), (20.0, 15.0, 10.0, 5.0)]


def widths(rig: discscene.Rig, bar: discscene.Bar, settings: object = DISC_READER) -> list[object]:
    measured = discscene.measure_bar(rig, bar, settings)
    assert measured is not None, "la búsqueda no encontró la barra"
    return measured[1]


@pytest.mark.parametrize("discs", LOADS)
def test_the_width_without_noise_is_within_two_millimetres(discs: tuple[float, ...]) -> None:
    rig = discscene.Rig(key_noise=0.0, block_noise=0.0)
    bar = rig.rack_bar(discs, discs)
    for result in widths(rig, bar):
        assert result.measure.kind == STACK  # type: ignore[attr-defined]
        assert result.measure.width_mm == pytest.approx(discscene.stack_width(discs), abs=2.0)  # type: ignore[attr-defined]


@pytest.mark.parametrize("discs", LOADS)
@pytest.mark.parametrize("depth, aside", [(3500.0, 0.0), (3000.0, 0.0), (3800.0, 0.0), (3500.0, 300.0)])
def test_the_width_with_noise_is_within_four_millimetres(discs: tuple[float, ...], depth: float, aside: float) -> None:
    # Con la barra desplazada del eje óptico, la cara interior del lado cercano se estrecha y queda pegada al poste: el
    # arco lejano tiene que seguir encontrándose, y no el borde del poste.
    rig = discscene.Rig(rack=(aside, 1400.0, depth))
    bar = rig.rack_bar(discs, discs)
    for result in widths(rig, bar):
        assert result.measure.width_mm == pytest.approx(discscene.stack_width(discs), abs=4.0)  # type: ignore[attr-defined]


def model_sigma(measure: object, discs: tuple[float, ...], settings: object = DISC_READER) -> float:
    """La σ que el modelo de anchos (`configs`, la de Σ_ii, sin calibrar) le pone a una medida."""
    n = len(discs)
    variance = settings.uncalibrated_sigma_factor ** 2 * (  # type: ignore[attr-defined]
        measure.sigma_mm ** 2 + settings.sigma_delta_mm ** 2 + n * settings.sigma_tau_mm ** 2  # type: ignore[attr-defined]
        + max(0, n - 1) * settings.sigma_gap_mm ** 2  # type: ignore[attr-defined]
    ) + (settings.sigma_scale * discscene.stack_width(discs)) ** 2  # type: ignore[attr-defined]
    return math.sqrt(variance)


@pytest.mark.parametrize("discs", LOADS)
@pytest.mark.parametrize("depth, yaw, roll", [(3000.0, 3.0, 0.0), (3800.0, -3.0, 2.0), (3500.0, 5.0, -3.0)])
def test_a_turned_bar_measures_within_its_sigma_or_not_at_all(
    discs: tuple[float, ...], depth: float, yaw: float, roll: float
) -> None:
    # La guiñada y el alabeo no están en el modelo: lo que se mide, dentro de su σ; o el lado, sin ancho.
    rig = discscene.Rig(rack=(0.0, 1400.0, depth))
    measured = discscene.measure_bar(rig, rig.rack_bar(discs, discs, yaw=yaw, roll=roll), DISC_READER)
    if measured is None:
        return
    for result in measured[1]:
        measure = result.measure  # type: ignore[attr-defined]
        if measure.width_mm is not None:
            assert abs(measure.width_mm - discscene.stack_width(discs)) <= model_sigma(measure, discs)


@pytest.mark.parametrize("depth", [3000.0, 3500.0, 4000.0])
def test_the_height_is_within_one_percent(depth: float) -> None:
    rig = discscene.Rig(rack=(0.0, 1400.0, depth))
    # Un 5 (25 mm) a 4 m son 4 px: la búsqueda no lo da por pila, y la medida no llega a hacerse.
    for discs in ((10.0,), (20.0, 10.0)):
        bar = rig.rack_bar(discs, discs)
        for result in widths(rig, bar):
            assert result.height_px == pytest.approx(discscene.true_height(rig, bar), rel=0.01)  # type: ignore[attr-defined]


def test_with_the_fold_invisible_the_side_has_no_width() -> None:
    # La cara interior con el mismo brillo que el canto: no hay pliegue que ver, y la pila se ve pero no tiene ancho
    # (nunca uno inventado).
    rig = discscene.Rig(look=discscene.Look(fold=False))
    for discs in ((20.0, 10.0), (20.0, 15.0, 10.0, 5.0)):
        for result in widths(rig, rig.rack_bar(discs, discs)):
            assert result.measure.kind == STACK and result.measure.width_mm is None  # type: ignore[attr-defined]


@pytest.mark.parametrize("focal", [552.0, 828.0])
def test_with_the_focal_off_by_twenty_percent_the_error_stays_within_its_sigma(focal: float) -> None:
    # La escena con f ±20 % y el lector con la de fábrica (690): el error del ancho, dentro de la σ que el modelo de
    # anchos le pone a esa medida (`configs`, la de Σ_ii, sin calibrar).
    rig = discscene.Rig(cam=discscene.Cam(f=focal))
    settings = DISC_READER
    for discs in ((20.0, 10.0), (20.0, 15.0, 10.0, 5.0), (15.0, 5.0)):
        bar = rig.rack_bar(discs, discs)
        for result in widths(rig, bar, settings):
            measure = result.measure  # type: ignore[attr-defined]
            assert abs(measure.width_mm - discscene.stack_width(discs)) <= model_sigma(measure, discs, settings)


def test_a_different_focal_in_the_settings_is_the_same_as_a_different_scene() -> None:
    # Lo que importa es que la escena y el lector usen la misma f: con la del lector puesta a la de la escena, el
    # ancho vuelve a quedar dentro de los 2 mm.
    rig = discscene.Rig(cam=discscene.Cam(f=828.0), key_noise=0.0, block_noise=0.0)
    settings = dataclasses.replace(DISC_READER, focal_px=828.0)
    discs = (20.0, 15.0, 10.0, 5.0)
    for result in widths(rig, rig.rack_bar(discs, discs), settings):
        assert result.measure.width_mm == pytest.approx(discscene.stack_width(discs), abs=2.0)  # type: ignore[attr-defined]
