"""La técnica como medida (la C2, segunda entrega, 22-10-2026; doc. 04 §9.11), sobre las posturas inventadas de
`synthetic.py`: el recorrido y la velocidad de la subida de cada rep, que salen en centímetros solo con la escala del
disco de 20 kg y son los de la figura; y las marcas de arriba y de abajo, que dicen lo que el plano frontal deja ver y
`null` en lo demás. Y que la escala llega a las reps desde el lector de los discos, a través de la tubería.

**No dicen que las cifras valgan con personas**: las figuras son de palitos y las cifras, 🟦. Eso lo dirá la tercera
sesión real, con la cámara a la altura de la cadera; las dos primeras no traen el diámetro de los discos, así que de
ellas no sale ningún centímetro.
"""

from __future__ import annotations

from pathlib import Path

import pytest
import synthetic
from synthetic import TORSO

from fuerza.config import DETECTOR
from fuerza.detector.motion import MotionAnalyzer, Rep
from fuerza.detector.pipeline import Pipeline
from fuerza.detector.pose import KEYPOINTS, FakePoseBackend, Pose
from fuerza.records import KIND_CONFIG, KIND_FRAME, Lfz1Header

FPS = DETECTOR.analysis_fps
MM_PER_PX = 2.0  # una escala cualquiera, conocida: con 2 mm por píxel, 240 px son 48 cm

LEFT_ELBOW, RIGHT_ELBOW = KEYPOINTS.index("left_elbow"), KEYPOINTS.index("right_elbow")


def reps_of(script: synthetic.Script) -> list[Rep]:
    analyzer = MotionAnalyzer()
    reps: list[Rep] = []
    for index in range(int(script.duration * FPS) + 1):
        pts = round(index * 1_000_000 / FPS)
        reps += analyzer.feed(pts, script.pose_at(pts))
    return reps + analyzer.finish()


def bent(pose: Pose, out: float = 0.3) -> Pose:
    """La misma postura con los codos sacados hacia fuera `out` torsos: un brazo doblado, que de recto no tiene nada."""
    points = list(pose.points)
    for index, sign in ((LEFT_ELBOW, 1.0), (RIGHT_ELBOW, -1.0)):
        x, y, score = points[index]
        points[index] = (x + sign * out * TORSO, y, score)
    return Pose(tuple(points))


# --------------------------------------------------------------------------------------------- el recorrido y la subida


@pytest.mark.parametrize(
    ("script", "range_cm", "seconds"),
    [
        (synthetic.squats(3), 0.8 * TORSO * MM_PER_PX / 10.0, 2.4),
        (synthetic.bench(3), 0.65 * TORSO * MM_PER_PX / 10.0, 2.0),
        (synthetic.pull_ups(3), 1.0 * TORSO * MM_PER_PX / 10.0, 2.6),
    ],
    ids=["sentadilla", "banca", "dominadas"],
)
def test_the_range_and_the_velocity_are_those_of_the_figure_and_only_with_the_scale(
    script: synthetic.Script, range_cm: float, seconds: float,
) -> None:
    reps = reps_of(script)
    assert len(reps) == 3
    for rep in reps:
        without = rep.to_event()
        assert without["rangeOfMotionCm"] is None and without["meanConcentricVelocityCmPerS"] is None
        event = rep.to_event(MM_PER_PX)
        # El recorrido va del último fotograma en reposo al giro, así que se queda algo por debajo de la amplitud de la
        # figura: la banda del reposo (`start_band`, 0,05 torsos) y el suavizado, nunca por encima.
        assert range_cm * 0.9 <= event["rangeOfMotionCm"] <= range_cm * 1.02  # type: ignore[operator]
        # La subida de la figura es media rep: su velocidad media, el recorrido entre ese tiempo. La medida deja fuera
        # la cola lenta junto al reposo, así que sale algo mayor.
        nominal = range_cm / (seconds / 2.0)
        assert nominal * 0.9 <= event["meanConcentricVelocityCmPerS"] <= nominal * 1.2  # type: ignore[operator]


def test_a_rep_without_a_measured_range_or_with_an_instant_ascent_gives_no_centimetres() -> None:
    rep = Rep(0, 1_000_000, 2_000_000, "SQUAT", 0.9, 0.9, range_px=None, concentric_px=200.0, concentric_micros=0)
    assert rep.range_cm(MM_PER_PX) is None and rep.velocity_cm_per_s(MM_PER_PX) is None
    rep = Rep(0, 1_000_000, 2_000_000, "SQUAT", 0.9, 0.9, range_px=200.0, concentric_px=200.0, concentric_micros=1_000_000)
    assert rep.range_cm(MM_PER_PX) == 40.0 and rep.velocity_cm_per_s(MM_PER_PX) == 40.0
    assert rep.to_event(None)["rangeOfMotionCm"] is None


# --------------------------------------------------------------------------------------------- las marcas


def test_a_squat_that_stays_short_of_standing_has_no_top_mark_and_the_next_one_from_there_does() -> None:
    # Baja 0,8 torsos y vuelve solo hasta 0,3 por debajo de donde salió: no llegó arriba. La siguiente sale de ahí y
    # vuelve ahí: llegó a su nivel de salida, que es lo que se mide. La profundidad, de frente, no: null.
    seconds = 2.4

    def short(s: float) -> Pose:
        drop = 0.8 * synthetic.cycle(s / seconds) if s <= seconds / 2.0 else 0.3 + 0.5 * synthetic.cycle(s / seconds)
        return synthetic.standing(hip_drop=drop)

    script = synthetic.Script().hold(3.0, synthetic.standing())
    script.shape(seconds, short).hold(2.0, synthetic.standing(hip_drop=0.3))
    script.rep(seconds, lambda d: synthetic.standing(hip_drop=0.3 + 0.5 * d))
    script.hold(2.0, synthetic.standing(hip_drop=0.3))
    reps = reps_of(script)
    assert [rep.exercise for rep in reps] == ["SQUAT", "SQUAT"]
    assert [(rep.bottom_reached, rep.top_reached) for rep in reps] == [(None, False), (None, True)]


def test_a_bench_press_that_ends_with_the_elbows_bent_has_no_top_mark() -> None:
    seconds = 2.0

    def pressing(d: float) -> Pose:
        pose = synthetic.lying(press=1.0 - d)
        return bent(pose) if d < 0.25 and pose is not None else pose

    # La primera rep acaba con los brazos extendidos; la segunda, con los codos fuera en el último cuarto de la subida
    # y después, quieta.
    script = synthetic.Script().hold(3.0, synthetic.lying())
    script.rep(seconds, lambda d: synthetic.lying(press=1.0 - d))
    script.shape(seconds, lambda s: pressing(synthetic.cycle(s / seconds)))
    script.hold(2.0, bent(synthetic.lying()))
    reps = reps_of(script)
    assert [rep.exercise for rep in reps] == ["BENCH_PRESS", "BENCH_PRESS"]
    assert [(rep.bottom_reached, rep.top_reached) for rep in reps] == [(None, True), (None, False)]


def test_pull_up_marks_are_the_nose_over_the_wrists_up_and_the_arms_straight_down() -> None:
    bar_y = synthetic.FLOOR_Y - 4.5 * TORSO

    def hanging(lift: float, straight: bool = True) -> Pose:
        pose = synthetic.standing(hands="hang", lift=lift, bar_y=bar_y)
        return pose if straight else bent(pose)

    # Entera: los hombros a 0,2 torsos de la barra arriba, la nariz por encima de las muñecas; abajo, colgado del todo.
    # Corta: sube 0,7 torsos y la nariz se queda por debajo de la línea de las muñecas. Con los codos doblados abajo
    # al acabar: no llegó a los brazos extendidos.
    script = synthetic.Script().hold(3.0, synthetic.standing(hands="down")).hold(1.5, hanging(0.3))
    script.rep(2.6, lambda d: hanging(0.3 + 1.0 * d))
    script.rep(2.6, lambda d: hanging(0.3 + 0.7 * d))
    script.shape(2.6, lambda s: hanging(0.3 + 1.0 * synthetic.cycle(s / 2.6), straight=s < 2.0))
    script.hold(1.0, hanging(0.3, straight=False)).hold(3.0, synthetic.standing(hands="down"))
    reps = reps_of(script)
    assert [rep.exercise for rep in reps] == ["PULL_UP"] * 3
    assert [(rep.bottom_reached, rep.top_reached) for rep in reps] == [(True, True), (True, False), (False, True)]


# --------------------------------------------------------------------------------------------- la tubería y la escala


FIXTURE = Path(__file__).parent / "fixtures" / "escena-emulador.h264"
START_CODE = b"\x00\x00\x00\x01"


def _scene() -> tuple[bytes, list[bytes]]:
    units = [START_CODE + unit for unit in FIXTURE.read_bytes().split(START_CODE)[1:]]
    config = b"".join(unit for unit in units if unit[4] & 0x1F in (7, 8))
    frames = [unit for unit in units if unit[4] & 0x1F in (1, 5)]
    return config, frames


class _Scaled:
    """Un lector de los discos de pega que solo sabe su escala: lo que `Pipeline._scale` le pide."""

    def __init__(self, mm_per_px: float | None) -> None:
        self._mm_per_px = mm_per_px

    def mm_per_px(self) -> float | None:
        return self._mm_per_px

    def feed(self, frame: object, seen: object) -> list[dict[str, object]]:
        return []

    def hole(self) -> list[dict[str, object]]:
        return []

    def finish(self) -> list[dict[str, object]]:
        return []

    def bound(self) -> int | None:
        return None


@pytest.mark.parametrize("mm_per_px", [None, MM_PER_PX], ids=["sin escala", "con escala"])
def test_the_pipeline_puts_the_reps_in_centimetres_with_the_scale_of_the_disc_reader(mm_per_px: float | None) -> None:
    # Sobre H.264 de verdad (la escena del emulador, sin nadie) y con el modelo de pega haciendo dos sentadillas. La
    # cabecera no trae discos, así que la tubería no crea ningún lector: se le pone uno de pega con su escala, que es
    # por donde le llega la de verdad (`DiscReader.mm_per_px`).
    config, frames = _scene()
    header = Lfz1Header("tecnica-0001", 1920, 1080, 270, True, 30, 8_000_000, "2026-10-22T18:00:00Z")
    script = synthetic.squats(2, before=2.0, after=2.0)
    pipeline = Pipeline(header, FakePoseBackend(script.pose_at), DETECTOR)
    assert pipeline._discs is None  # noqa: SLF001
    pipeline._discs = _Scaled(mm_per_px)  # type: ignore[assignment]  # noqa: SLF001
    events = pipeline.feed(KIND_CONFIG, 0, config)
    for index in range(round(script.duration * 30)):
        pts = round(index * 1_000_000 / 30)
        events += pipeline.feed(KIND_FRAME, pts, frames[index % len(frames)])
    events += pipeline.finish()
    reps = [event for event in events if event["type"] == "rep"]
    assert len(reps) == 2
    for rep in reps:
        assert (rep["bottomReached"], rep["topReached"]) == (None, True)
        if mm_per_px is None:
            assert rep["rangeOfMotionCm"] is None and rep["meanConcentricVelocityCmPerS"] is None
        else:
            assert 40.0 <= rep["rangeOfMotionCm"] <= 49.0  # type: ignore[operator]
            assert 36.0 <= rep["meanConcentricVelocityCmPerS"] <= 50.0  # type: ignore[operator]

