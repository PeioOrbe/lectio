"""Posturas inventadas para el modelo de pega (`FakePoseBackend`): un cuerpo de palitos que hace sentadillas, banca o
dominadas, o que no está. **No sale de ningún vídeo**: son señales generadas, como pide el contrato de la capa C1.

Un cuerpo de pie en un fotograma de 1080 × 1920 (de pie), visto de frente, con un torso de `TORSO` píxeles; y uno
tumbado, visto de lado, en la banca. Cada `Script` es una sucesión de tramos de una duración, y da la postura de cada
instante del vídeo (`pose_at`), que es lo que pide el modelo de pega.
"""

from __future__ import annotations

import math
import random
from collections.abc import Callable
from dataclasses import dataclass, field

from fuerza.detector.pose import KEYPOINTS, Pose

TORSO = 300.0
CENTER_X = 540.0
FLOOR_Y = 1750.0
SCORE = 0.9
MICROS = 1_000_000


def standing(hip_drop: float = 0.0, hands: str = "bar", lift: float = 0.0, bar_y: float | None = None,
             jitter: float = 0.0, rng: random.Random | None = None, x: float = CENTER_X,
             hidden: frozenset[str] = frozenset()) -> Pose:
    """De pie, de frente. `hip_drop`: cuánto bajan las caderas, en torsos (la sentadilla). `hands`: «bar», la barra a
    la espalda (las muñecas un poco por encima de los hombros); «down», los brazos caídos; «hang», colgado de una barra
    a la altura `bar_y` (las dominadas). `lift`: cuánto sube el cuerpo entero sobre el suelo, en torsos. `x`: dónde
    está el cuerpo, para quien anda. `hidden`: los puntos que no se ven (fuera del encuadre), con confianza 0."""
    t = TORSO
    CENTER_X = x  # noqa: N806 — el centro de este cuerpo
    ankle_y = FLOOR_Y - lift * t
    knee_y = ankle_y - 1.0 * t + 0.3 * hip_drop * t
    hip_y = ankle_y - 2.0 * t + hip_drop * t
    shoulder_y = hip_y - t
    head_y = shoulder_y - 0.45 * t
    if hands == "bar":
        wrist = (0.8 * t, shoulder_y - 0.15 * t)
    elif hands == "down":
        wrist = (0.35 * t, hip_y)
    elif hands == "hang":
        assert bar_y is not None
        wrist = (0.7 * t, bar_y)
    else:
        raise ValueError(hands)
    half_shoulders, half_hips = 0.45 * t, 0.3 * t
    points = {
        "nose": (CENTER_X, head_y),
        "left_eye": (CENTER_X + 0.08 * t, head_y - 0.06 * t),
        "right_eye": (CENTER_X - 0.08 * t, head_y - 0.06 * t),
        "left_ear": (CENTER_X + 0.18 * t, head_y - 0.02 * t),
        "right_ear": (CENTER_X - 0.18 * t, head_y - 0.02 * t),
        "left_shoulder": (CENTER_X + half_shoulders, shoulder_y),
        "right_shoulder": (CENTER_X - half_shoulders, shoulder_y),
        "left_elbow": (CENTER_X + 0.7 * t, (shoulder_y + wrist[1]) / 2),
        "right_elbow": (CENTER_X - 0.7 * t, (shoulder_y + wrist[1]) / 2),
        "left_wrist": (CENTER_X + wrist[0], wrist[1]),
        "right_wrist": (CENTER_X - wrist[0], wrist[1]),
        "left_hip": (CENTER_X + half_hips, hip_y),
        "right_hip": (CENTER_X - half_hips, hip_y),
        "left_knee": (CENTER_X + 0.35 * t, knee_y),
        "right_knee": (CENTER_X - 0.35 * t, knee_y),
        "left_ankle": (CENTER_X + 0.3 * t, ankle_y),
        "right_ankle": (CENTER_X - 0.3 * t, ankle_y),
    }
    return _pose(points, jitter, rng, hidden)


def lying(press: float = 1.0, jitter: float = 0.0, rng: random.Random | None = None) -> Pose:
    """Tumbado en la banca, de lado. `press`: la barra arriba del todo con 1, en el pecho con 0."""
    t = TORSO
    bench_y = 1300.0
    shoulder_x, hip_x = CENTER_X - 0.5 * t, CENTER_X + 0.5 * t
    wrist_y = bench_y - (0.25 + 0.65 * press) * t
    points = {
        "nose": (shoulder_x - 0.4 * t, bench_y - 0.1 * t),
        "left_eye": (shoulder_x - 0.45 * t, bench_y - 0.15 * t),
        "right_eye": (shoulder_x - 0.45 * t, bench_y - 0.15 * t),
        "left_ear": (shoulder_x - 0.3 * t, bench_y - 0.1 * t),
        "right_ear": (shoulder_x - 0.3 * t, bench_y - 0.1 * t),
        "left_shoulder": (shoulder_x, bench_y),
        "right_shoulder": (shoulder_x, bench_y),
        "left_elbow": (shoulder_x + 0.1 * t, (bench_y + wrist_y) / 2),
        "right_elbow": (shoulder_x + 0.1 * t, (bench_y + wrist_y) / 2),
        "left_wrist": (shoulder_x + 0.2 * t, wrist_y),
        "right_wrist": (shoulder_x + 0.2 * t, wrist_y),
        "left_hip": (hip_x, bench_y),
        "right_hip": (hip_x, bench_y),
        "left_knee": (hip_x + 0.9 * t, bench_y - 0.2 * t),
        "right_knee": (hip_x + 0.9 * t, bench_y - 0.2 * t),
        "left_ankle": (hip_x + 1.2 * t, bench_y + 0.9 * t),
        "right_ankle": (hip_x + 1.2 * t, bench_y + 0.9 * t),
    }
    return _pose(points, jitter, rng)


def _pose(points: dict[str, tuple[float, float]], jitter: float, rng: random.Random | None,
          hidden: frozenset[str] = frozenset()) -> Pose:
    def noisy(value: float) -> float:
        return value + (rng.gauss(0.0, jitter * TORSO) if rng is not None and jitter else 0.0)

    return Pose(tuple(
        (noisy(points[name][0]), noisy(points[name][1]), 0.0 if name in hidden else SCORE) for name in KEYPOINTS
    ))


FEET = frozenset({"left_ankle", "right_ankle"})


def cycle(phase: float) -> float:
    """De 0 a 1 y vuelta a 0, suave, con `phase` de 0 a 1: la forma de una rep."""
    return (1.0 - math.cos(2.0 * math.pi * phase)) / 2.0


Shape = Callable[[float], Pose | None]  # la postura a los `s` segundos del principio del tramo


@dataclass
class Script:
    """Tramos seguidos, cada uno con su duración y su forma; y, para comprobar, las reps que contienen."""

    segments: list[tuple[float, Shape]] = field(default_factory=list)
    reps: list[tuple[float, float, float]] = field(default_factory=list)  # (inicio, giro, fin), en segundos

    @property
    def duration(self) -> float:
        return sum(seconds for seconds, _ in self.segments)

    def hold(self, seconds: float, pose: Pose | None) -> Script:
        self.segments.append((seconds, lambda _s: pose))
        return self

    def shape(self, seconds: float, shape: Shape) -> Script:
        self.segments.append((seconds, shape))
        return self

    def rep(self, seconds: float, at: Callable[[float], Pose], pause: float = 0.6) -> Script:
        """Una rep de `seconds`, con `at(profundidad)`, y una pausa en reposo detrás."""
        start = self.duration
        self.reps.append((start, start + seconds / 2.0, start + seconds))
        self.segments.append((seconds, lambda s: at(cycle(s / seconds))))
        return self.hold(pause, at(0.0)) if pause else self

    def pose_at(self, pts_micros: int) -> Pose | None:
        seconds = pts_micros / MICROS
        for length, shape in self.segments:
            if seconds < length:
                return shape(seconds)
            seconds -= length
        return None


def squats(count: int = 5, *, depth: float = 0.8, seconds: float = 2.4, before: float = 3.0, after: float = 3.0,
           absent: float = 0.0) -> Script:
    """Nadie `absent` s; de pie con la barra `before` s; `count` sentadillas; de pie `after` s; y nadie otra vez."""
    script = Script()
    if absent:
        script.hold(absent, None)
    script.hold(before, standing())
    for _ in range(count):
        script.rep(seconds, lambda d: standing(hip_drop=depth * d))
    script.hold(after, standing())
    if absent:
        script.hold(absent, None)
    return script


def bench(count: int = 5, *, seconds: float = 2.0) -> Script:
    script = Script().hold(3.0, lying())
    for _ in range(count):
        script.rep(seconds, lambda d: lying(press=1.0 - d))
    return script.hold(3.0, lying())


def pull_ups(count: int = 5, *, seconds: float = 2.6) -> Script:
    """De pie con los brazos caídos (el suelo), colgado, `count` dominadas, y otra vez de pie."""
    # Colgado con los pies 0,3 torsos sobre el suelo, los hombros quedan 1,2 torsos por debajo de la barra; arriba, con
    # la barbilla sobre ella, 0,2: el cuerpo sube un torso.
    bar_y = FLOOR_Y - 4.5 * TORSO
    script = Script().hold(3.0, standing(hands="down"))
    script.hold(1.5, standing(hands="hang", lift=0.3, bar_y=bar_y))
    for _ in range(count):
        script.rep(seconds, lambda d: standing(hands="hang", lift=0.3 + 1.0 * d, bar_y=bar_y))
    return script.hold(3.0, standing(hands="down"))
