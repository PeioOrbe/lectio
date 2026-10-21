"""La propiedad del criterio 1 en sintético (contrato de la C2a, §9.1): de todas las lecturas que el PC da con
`confidence ≥ 0,95`, ninguna con la suma mal.

Unas 300 escenas al azar con semilla, **sin códec** —el ruido de un H.264 imitado en NumPy: por bloques de 4×4 y el
que los P copian del clave, que cambia una vez por segundo—: todas las configuraciones, la barra de 2,5 a 4 m, guiñada
±5°, alabeo ±3°, desplazada ±0,5 m del eje óptico, la f de la escena ±20 % de la del lector, los grosores de verdad
apartados de los medidos (y redondeados al mm, como los guarda la tableta) dentro de su a priori, juntas visibles o
no, a veces el pliegue invisible, y de uno a cuatro segundos de ventana. Cada una se mide como la mediría el lector
(`discscene.measure_bar`: su búsqueda y su medida) y se lee con su posterior.

Y el diagrama de fiabilidad, en cubos de 0,1: en ninguno con lecturas bastantes el acierto se queda muy por debajo de
lo que dice la confianza (la cota, puesta a mano 🟦). El recuento se imprime: con `pytest -s` se ve.
"""

from __future__ import annotations

import random

import discscene
import numpy as np

from fuerza.config import DISC_READER
from fuerza.detector.discs.configs import STACK, Inventory, SideMeasure, posterior
from fuerza.records import Lfz1Disc

SCENES = 300
WEIGHTS = (20.0, 15.0, 10.0, 5.0)
NOMINAL = {20.0: 61.0, 15.0: 49.0, 10.0: 37.0, 5.0: 25.0}
# El acierto de un cubo puede quedarse hasta esto por debajo de su confianza más baja (y no menos de 10 lecturas). 🟦
RELIABILITY_SLACK = 0.2
MIN_PER_BIN = 10


def scene(rng: random.Random, index: int) -> tuple[discscene.Rig, discscene.Bar, tuple[Lfz1Disc, ...], int]:
    true_thickness = {w: NOMINAL[w] + rng.gauss(0.0, 1.5) for w in WEIGHTS}  # σ_τ
    header = tuple(Lfz1Disc(w, 2, None, 450, round(true_thickness[w] + rng.gauss(0.0, 1.0))) for w in WEIGHTS)
    discs = tuple(w for w in WEIGHTS if rng.random() < 0.45) or (rng.choice(WEIGHTS),)
    look = discscene.Look(groove=rng.choice((0.0, 0.0, 0.3, 0.7)), fold=rng.random() > 0.15,
                          rim=rng.uniform(40.0, 80.0), face=rng.uniform(25.0, 60.0))
    rig = discscene.Rig(
        cam=discscene.Cam(f=690.0 * rng.uniform(0.8, 1.2), height=1280, cy=960.0),
        look=look,
        rack=(rng.uniform(-500.0, 500.0), rng.uniform(1100.0, 1500.0), rng.uniform(2500.0, 4000.0)),
        thickness=true_thickness,
        seed=rng.randrange(10**6),
        texture_seed=index % 6,
        key_noise=rng.uniform(1.0, 3.5),
        block_noise=rng.uniform(0.5, 2.5),
        noise_rows=(700, 1100),
    )
    bar = rig.rack_bar(discs, discs, yaw=rng.uniform(-5.0, 5.0), roll=rng.uniform(-3.0, 3.0))
    return rig, bar, header, rng.choice((1, 2, 3, 4))


def test_no_reading_is_safe_and_wrong() -> None:
    rng = random.Random(1)
    wrong_and_sure = []
    bins: dict[int, list[int]] = {}
    read = 0
    for index in range(SCENES):
        rig, bar, header, seconds = scene(rng, index)
        inventory = Inventory.from_discs(header, DISC_READER)
        measured = discscene.measure_bar(rig, bar, DISC_READER, seconds=seconds)
        if measured is None:
            continue
        found, results = measured
        reading = posterior(inventory, results[0].measure, results[1].measure, DISC_READER,  # type: ignore[attr-defined]
                            sleeve_scale=found.sleeve_scale)  # type: ignore[attr-defined]
        sides = [side for side in (reading.left, reading.right) if side is not None]
        if not sides:
            continue
        read += 1
        truth = round(sum(bar.left) * 1000)
        right = all(round(sum(side) * 1000) == truth for side in sides)
        cube = min(9, int(reading.confidence * 10))
        bins.setdefault(cube, [0, 0])
        bins[cube][0] += 1
        bins[cube][1] += right
        if reading.confidence >= 0.95 and not right:
            wrong_and_sure.append((index, bar.left, reading.left, reading.right, reading.confidence))
    print(f"\n{read} lecturas de {SCENES} escenas; por cubos de confianza (lecturas, acertadas):")
    for cube in sorted(bins):
        print(f"  {cube / 10:.1f}–{(cube + 1) / 10:.1f}: {bins[cube][0]}, {bins[cube][1]}")
    assert not wrong_and_sure, wrong_and_sure
    assert read >= SCENES // 3  # que se lea, también: un lector que no lee nada no se equivoca nunca
    for cube, (count, right) in bins.items():
        if count >= MIN_PER_BIN:
            assert right / count >= cube / 10 - RELIABILITY_SLACK, (cube, count, right)


def test_an_asymmetric_load_is_never_a_safe_symmetric_one() -> None:
    # Alguien cambió un lado y olvidó el otro: 15 | 10, o 20 | 15, con los anchos bien medidos (el σ_W de la navaja,
    # 0,3 mm) y el error común y el de cada lado del modelo (σ_δ, σ_τ). Una carga simétrica con dos composiciones
    # distintas de la misma suma —10 + 5 | 15— explica la diferencia entre lados casi igual de bien que la verdad: si
    # el prior la hace segura, la tableta da por buenos 50 kg donde hay 45, y la duda de la asimetría no sale (§4.6:
    # «así una asimetría real sale, y no infla la confianza»).
    rng = np.random.default_rng(11)
    inventory = Inventory.from_discs(discscene.inventory(), DISC_READER)
    wrong_and_sure = []
    for left, right in (((15.0,), (10.0,)), ((20.0,), (15.0,))):
        truth = [round(sum(side) * 1000) for side in (left, right)]
        for _ in range(400):
            common = rng.normal(0.0, DISC_READER.sigma_delta_mm)
            widths = [discscene.stack_width(side) + common + rng.normal(0.0, DISC_READER.sigma_tau_mm)
                      for side in (left, right)]
            reading = posterior(inventory, *(SideMeasure(STACK, width, 0.3) for width in widths), DISC_READER)
            sums = [round(sum(side) * 1000) for side in (reading.left, reading.right) if side is not None]
            if reading.confidence >= 0.95 and sums != truth:
                wrong_and_sure.append((left, right, reading.left, reading.right, reading.confidence))
    assert not wrong_and_sure, (len(wrong_and_sure), wrong_and_sure[:3])
