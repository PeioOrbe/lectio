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
from fuerza.detector.pose import KEYPOINTS, Pose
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
    # Cada una es una `rep` válida de protocol.md §3.4 —lo que aceptaría el constructor del motor—. De la técnica (la C2,
    # segunda entrega; `test_detector_technique.py`): sin escala, ni recorrido ni velocidad; y las marcas que el plano
    # frontal deja ver: arriba en los tres —la figura vuelve entera—, y abajo solo en las dominadas, los brazos
    # extendidos al final.
    events = [rep.to_event() for rep in reps]
    assert len(Script.parse("".join(compact(event) + "\n" for event in events).encode()).events) == len(events)
    assert all(event["meanConcentricVelocityCmPerS"] is None and event["rangeOfMotionCm"] is None for event in events)
    marks = {"SQUAT": (None, True), "BENCH_PRESS": (None, True), "PULL_UP": (True, True)}[exercise]
    assert all((event["bottomReached"], event["topReached"]) == marks for event in events)


def test_standing_still_and_nobody_give_no_reps() -> None:
    still = synthetic.Script().hold(30.0, synthetic.standing())
    assert run(still, jitter=0.02)[0] == []
    hanging_around = synthetic.Script().hold(10.0, synthetic.standing(hands="down")).hold(10.0, None)
    assert run(hanging_around, jitter=0.02)[0] == []


def test_a_person_who_comes_squats_and_leaves() -> None:
    script = synthetic.squats(3, absent=5.0)
    reps, promised = run(script)
    assert [rep.exercise for rep in reps] == ["SQUAT"] * 3
    # Sin nadie, la promesa sigue avanzando: es lo que deja a la tableta cerrar la serie tras la pausa (G815).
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


def test_squats_then_pull_ups_then_squats_again_each_with_its_own_exercise() -> None:
    # Intercalar: una serie de sentadilla, otra de dominadas y otra de sentadilla, con su descanso entre medias (el
    # usuario, 22-10-2026). Cada rep sale con su ejercicio y en orden, y las sentadillas de después siguen siéndolo
    # aunque el suelo se asentara antes de colgarse y las dominadas no lo muevan.
    script = synthetic.squats(4)
    script.hold(20.0, synthetic.standing(hands="down"))
    script.segments += synthetic.pull_ups(3).segments
    script.hold(20.0, synthetic.standing(hands="down"))
    script.segments += synthetic.squats(5).segments
    reps, _ = run(script, jitter=0.01)
    assert [rep.exercise for rep in reps] == ["SQUAT"] * 4 + ["PULL_UP"] * 3 + ["SQUAT"] * 5
    assert [rep.start for rep in reps] == sorted(rep.start for rep in reps)


@pytest.mark.parametrize(
    ("hidden", "bottom_lift", "jitter"),
    [(synthetic.FEET, 0.3, 0.01), (frozenset(), 0.0, 0.01), (synthetic.FEET, 0.3, 0.03)],
    ids=["los pies fuera del encuadre", "los pies a ras de suelo abajo", "y con los puntos bailando"],
)
def test_pull_ups_count_by_the_hands_still_on_the_bar_when_the_feet_do_not_show_the_hang(
    hidden: frozenset[str], bottom_lift: float, jitter: float,
) -> None:
    # Las dos primeras sesiones reales (22-10-2026): en un rack bajo y con la cámara en el suelo, los pies no se ven
    # despegar —cuelgan a ras del borde de la imagen—, y «pies en el aire» no se cumplía nunca. Colgado también se está
    # con las manos quietas en la barra por encima de la cabeza (`DetectorSettings.hang_wrist_still`).
    bar_y = synthetic.FLOOR_Y - 4.5 * synthetic.TORSO
    script = synthetic.Script().hold(3.0, synthetic.standing(hands="down", hidden=hidden))
    script.hold(1.5, synthetic.standing(hands="hang", lift=bottom_lift, bar_y=bar_y, hidden=hidden))
    for _ in range(4):
        script.rep(2.6, lambda d: synthetic.standing(hands="hang", lift=bottom_lift + d, bar_y=bar_y, hidden=hidden))
    script.hold(3.0, synthetic.standing(hands="down", hidden=hidden))
    # Con el ruido alto, el vaivén de las muñecas de un fotograma a otro roza el umbral de agarrar: la histéresis
    # (`hang_wrist_release`) es lo que no las suelta a mitad de la dominada.
    reps, _ = run(script, jitter=jitter)
    assert [rep.exercise for rep in reps] == ["PULL_UP"] * 4
    for rep, (start, turn, end) in zip(reps, script.reps, strict=True):
        assert rep.turn / 1e6 == pytest.approx(turn, abs=TOLERANCE)


def test_losing_the_person_for_two_frames_at_the_top_does_not_let_go_of_the_bar() -> None:
    # La sesión de 34 s del 22-10-2026: la gráfica perdió la postura dos fotogramas arriba de la primera dominada, las
    # manos se olvidaron, la bajada se quedó sin señal y la rep se perdió. Un fotograma sin muñecas no dice nada de
    # las manos (`MotionAnalyzer._hands_unseen`).
    bar_y = synthetic.FLOOR_Y - 4.5 * synthetic.TORSO
    hidden = synthetic.FEET
    script = synthetic.Script().hold(3.0, synthetic.standing(hands="down", hidden=hidden))
    script.hold(1.5, synthetic.standing(hands="hang", lift=0.3, bar_y=bar_y, hidden=hidden))
    for _ in range(4):
        script.rep(2.6, lambda d: (
            None if 0.99 <= d else synthetic.standing(hands="hang", lift=0.3 + d, bar_y=bar_y, hidden=hidden)
        ))
    script.hold(3.0, synthetic.standing(hands="down", hidden=hidden))
    reps, _ = run(script, jitter=0.01)
    assert [rep.exercise for rep in reps] == ["PULL_UP"] * 4
    for rep, (start, turn, end) in zip(reps, script.reps, strict=True):
        assert rep.turn / 1e6 == pytest.approx(turn, abs=TOLERANCE)


def test_a_hip_cycle_while_stepping_back_with_the_bar_is_not_a_squat() -> None:
    # Sacar la barra del rack: la cadera baja y sube mientras los pies dan los pasos atrás. Las dos primeras sesiones
    # reales (22-10-2026): 8 de las 33 «sentadillas» eran sacarla o devolverla. Una sentadilla se hace con los pies
    # plantados (`DetectorSettings.squat_feet_still`); las cinco de después siguen contando.
    seconds, distance = 4.0, 1.5 * synthetic.TORSO
    script = synthetic.Script().hold(2.0, synthetic.standing())
    script.shape(seconds, lambda s: synthetic.standing(
        hip_drop=0.5 * synthetic.cycle(s / seconds), x=synthetic.CENTER_X - distance * s / seconds,
    ))
    squats = synthetic.squats(5, before=1.5, after=2.0)
    walked = synthetic.CENTER_X - distance
    script.segments += [(length, (lambda shape: lambda s: _at(shape(s), walked))(shape)) for length, shape in squats.segments]
    reps, _ = run(script, jitter=0.01)
    assert [rep.exercise for rep in reps] == ["SQUAT"] * 5
    assert reps[0].start / 1e6 >= 2.0 + seconds - TOLERANCE


def _at(pose: Pose | None, x: float) -> Pose | None:
    """[pose] desplazada a la x [x], para que quien anduvo siga donde llegó."""
    if pose is None:
        return None
    shift = x - synthetic.CENTER_X
    return Pose(tuple((px + shift, py, score) for px, py, score in pose.points))


def _squats_at(script: synthetic.Script, count: int, lift: float) -> synthetic.Script:
    script.hold(3.0, synthetic.standing(lift=lift))
    for _ in range(count):
        script.rep(2.4, lambda d: synthetic.standing(hip_drop=0.8 * d, lift=lift))
    return script.hold(3.0, synthetic.standing(lift=lift))


def test_squats_after_stepping_back_from_the_rack_are_squats() -> None:
    # De frente, sacar la barra del rack y dar un paso atrás sube los pies en la imagen (0,3 torsos, el doble de lo
    # que separa del suelo a quien cuelga). Con el tobillo más bajo de dos minutos como suelo, las sentadillas de
    # después salían «en el aire», y con la barra a la espalda, por dominadas.
    script = synthetic.Script().hold(4.0, synthetic.standing())
    reps, _ = run(_squats_at(script, 5, lift=0.3), jitter=0.01)
    assert [rep.exercise for rep in reps] == ["SQUAT"] * 5


def test_one_frame_with_the_ankles_too_low_does_not_lift_anybody() -> None:
    # Un solo fotograma con los tobillos medio torso más abajo (un punto mal puesto en el fondo de una sentadilla).
    low = synthetic.standing()
    points = list(low.points)
    for name in ("left_ankle", "right_ankle"):
        index = KEYPOINTS.index(name)
        x, y, score = points[index]
        points[index] = (x, y + 0.5 * synthetic.TORSO, score)
    script = synthetic.Script().hold(3.0, synthetic.standing()).hold(1.0 / FPS, Pose(tuple(points)))
    reps, _ = run(_squats_at(script, 5, lift=0.0), jitter=0.01)
    assert [rep.exercise for rep in reps] == ["SQUAT"] * 5


def test_a_long_dead_hang_before_the_pull_ups_does_not_move_the_floor() -> None:
    # Colgado y quieto cinco segundos antes de la primera: las muñecas por encima de la cabeza no asientan el suelo.
    bar_y = synthetic.FLOOR_Y - 4.5 * synthetic.TORSO
    hang = synthetic.standing(hands="hang", lift=0.3, bar_y=bar_y)
    script = synthetic.Script().hold(3.0, synthetic.standing(hands="down")).hold(5.0, hang)
    for _ in range(4):
        script.rep(2.6, lambda d: synthetic.standing(hands="hang", lift=0.3 + 1.0 * d, bar_y=bar_y))
    script.hold(3.0, synthetic.standing(hands="down"))
    reps, _ = run(script, jitter=0.01)
    assert [rep.exercise for rep in reps] == ["PULL_UP"] * 4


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
