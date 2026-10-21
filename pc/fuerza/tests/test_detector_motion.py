"""El ejercicio y las reps sobre posturas inventadas (`synthetic.py`), sin vídeo ni modelo (contrato de la capa C1, §2.3
y §2.4). Lo que se comprueba es lo que puede romperse sin que nada falle: que se cuenten las reps de cada ejercicio y
ninguna de más, y que la promesa (`bound`) nunca se rompa, que es lo que deja a la tableta cerrar una serie.

**No dicen que el detector funcione con personas**: las posturas son de palitos y sus cifras, 🟦. Eso lo dirán las
primeras sesiones reales (capa C2).
"""

from __future__ import annotations

import random

import pytest
import synthetic
from support import compact

from fuerza.config import DETECTOR, thresholds_hash
from fuerza.detector.motion import MotionAnalyzer, Rep
from fuerza.detector.pose import Pose
from fuerza.replay import Script

FPS = DETECTOR.analysis_fps
TOLERANCE = 0.3  # s: el inicio y el fin son el último y el primer fotograma en reposo de la señal suavizada


def run(script: synthetic.Script, *, jitter: float = 0.0, seed: int = 7) -> tuple[list[Rep], list[int]]:
    """Las reps de un guion de posturas a 15 fps, comprobando en cada paso la promesa: lo prometido no baja nunca y
    ninguna rep que sale empieza antes de lo prometido hasta entonces."""
    rng = random.Random(seed)
    analyzer = MotionAnalyzer()
    reps: list[Rep] = []
    promised: list[int] = []
    for index in range(int(script.duration * FPS) + 1):
        pts = round(index * 1_000_000 / FPS)
        pose = script.pose_at(pts)
        if pose is not None and jitter:
            spread = jitter * synthetic.TORSO
            pose = Pose(tuple((x + rng.gauss(0, spread), y + rng.gauss(0, spread), s) for x, y, s in pose.points))
        for rep in analyzer.feed(pts, pose):
            assert not promised or rep.start >= promised[-1], (rep, promised[-1])
            reps.append(rep)
        bound = analyzer.bound()
        if bound is not None:
            assert not promised or bound >= promised[-1], (pts, bound, promised[-1])
            promised.append(bound)
    for rep in analyzer.finish():
        assert not promised or rep.start >= promised[-1], (rep, promised[-1])
        reps.append(rep)
    return reps, promised


SETS = {
    "SQUAT": synthetic.squats(),
    "BENCH_PRESS": synthetic.bench(),
    "PULL_UP": synthetic.pull_ups(),
}


@pytest.mark.parametrize("exercise", SETS)
@pytest.mark.parametrize("jitter", [0.0, 0.01], ids=["limpio", "con ruido"])
def test_each_exercise_gives_its_reps_where_they_are(exercise: str, jitter: float) -> None:
    script = SETS[exercise]
    reps, _ = run(script, jitter=jitter)
    assert [rep.exercise for rep in reps] == [exercise] * len(script.reps)
    for rep, (start, turn, end) in zip(reps, script.reps, strict=True):
        assert rep.start / 1e6 == pytest.approx(start, abs=TOLERANCE)
        assert rep.turn / 1e6 == pytest.approx(turn, abs=TOLERANCE)
        assert rep.end / 1e6 == pytest.approx(end, abs=TOLERANCE)
        assert 0.5 <= rep.exercise_confidence <= 1.0 and 0.5 <= rep.confidence <= 1.0
    # Cada una es una `rep` válida de protocol.md §3.4 —lo que aceptaría el constructor del motor—, con la técnica sin
    # medir en la C1.
    events = [rep.to_event() for rep in reps]
    assert len(Script.parse("".join(compact(event) + "\n" for event in events).encode()).events) == len(events)
    assert all(event[key] is None for event in events for key in
               ("bottomReached", "topReached", "meanConcentricVelocityCmPerS", "rangeOfMotionCm"))


def test_standing_still_and_nobody_give_no_reps() -> None:
    still = synthetic.Script().hold(30.0, synthetic.standing())
    assert run(still, jitter=0.02)[0] == []
    hanging_around = synthetic.Script().hold(10.0, synthetic.standing(hands="down")).hold(10.0, None)
    assert run(hanging_around, jitter=0.02)[0] == []


def test_a_person_who_comes_squats_and_leaves() -> None:
    script = synthetic.squats(3, absent=5.0)
    reps, promised = run(script)
    assert [rep.exercise for rep in reps] == ["SQUAT"] * 3
    # Sin nadie, la promesa sigue avanzando: es lo que deja a la tableta cerrar la serie tras la pausa (G758).
    assert promised[-1] / 1e6 >= script.duration - 1.5


def test_a_rep_does_not_start_before_the_jump_to_the_bar_nor_end_after_dropping() -> None:
    # La subida a la barra y la bajada al suelo mueven los hombros como una dominada, y no lo son.
    script = synthetic.pull_ups(3)
    reps, _ = run(script)
    hang_starts = 3.0  # synthetic.pull_ups: 3 s de pie y después colgado
    assert reps[0].start / 1e6 >= hang_starts
    assert reps[-1].end / 1e6 == pytest.approx(script.reps[-1][2], abs=TOLERANCE)


def test_a_change_of_exercise_closes_one_and_opens_the_other_in_order() -> None:
    script = synthetic.squats(3)
    script.segments += synthetic.bench(2).segments
    reps, _ = run(script, jitter=0.01)
    assert [rep.exercise for rep in reps] == ["SQUAT"] * 3 + ["BENCH_PRESS"] * 2
    assert [rep.start for rep in reps] == sorted(rep.start for rep in reps)


@pytest.mark.parametrize("seed", range(6))
def test_the_promise_holds_with_noise_and_people_coming_and_going(seed: int) -> None:
    # `run` comprueba la promesa en cada fotograma: aquí, con guiones mezclados al azar (con su semilla).
    rng = random.Random(seed)
    script = synthetic.Script()
    for _ in range(6):
        piece = rng.choice([
            synthetic.squats(rng.randint(1, 4)),
            synthetic.bench(rng.randint(1, 3)),
            synthetic.pull_ups(rng.randint(1, 3)),
            synthetic.Script().hold(rng.uniform(0.2, 3.0), None),
        ])
        script.segments += piece.segments
    run(script, jitter=rng.choice([0.0, 0.01, 0.03]), seed=seed)


def test_the_thresholds_hash_follows_every_figure() -> None:
    import dataclasses

    base = thresholds_hash()
    assert base == thresholds_hash(dataclasses.replace(DETECTOR))
    for field in dataclasses.fields(DETECTOR):
        value = getattr(DETECTOR, field.name)
        changed = dataclasses.replace(DETECTOR, **{field.name: value + 1})
        assert thresholds_hash(changed) != base, field.name
