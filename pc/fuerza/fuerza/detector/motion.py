"""De la postura de cada fotograma a las reps (contrato de la capa C1, §2.3 y §2.4). Python puro: ni imagen ni modelo.

**El ejercicio de cada fotograma**, por la postura (encargo de la fase 12, «El detector»), con distancias en «torsos»
(del punto medio de los hombros al de las caderas, la mediana de los últimos segundos):
- **tumbado**, con el tronco horizontal → banca;
- **de pie**, con las muñecas a la altura de los hombros → sentadilla;
- **de pie**, con las muñecas por encima de los hombros y los tobillos sin apoyo —por encima del suelo, que es el
  tobillo más bajo de quien estaba de pie en los últimos minutos: sube el cuerpo entero— → dominadas (por encima de los
  hombros y no de la cabeza: arriba, con la barbilla sobre la barra, las muñecas están a la altura de la barbilla);
- lo demás, y un fotograma sin nadie, **ninguno**.

**El ejercicio en curso** cambia cuando el 60 % 🟦 del último segundo dice otro, «ninguno» incluido: así un fotograma
mal clasificado (el fondo de una sentadilla, con el tronco más inclinado) no corta la serie, y quien se va la cierra.

**Las reps**, sobre una señal vertical de cada ejercicio, en torsos y suavizada: la altura de las caderas en la
sentadilla, la de las muñecas en la banca y la de los hombros, al revés, en las dominadas. Con eso las tres son lo
mismo:
una «profundidad» que sale del reposo, llega a un extremo y vuelve. Una rep es un ciclo con histéresis 🟦: empieza cuando
la señal se aleja de su reposo (lo más bajo de los últimos 2 s), cuenta si se aleja lo bastante, y acaba cuando vuelve
—deshace la mitad del recorrido— y se asienta en lo más bajo de la vuelta. Su inicio es el último fotograma todavía en
el reposo; su giro, el extremo; su fin, el primero ya de vuelta en lo más bajo.

**El ejercicio de una rep** es el voto de sus fotogramas, y su `exerciseConfidence`, la fracción del voto ganador por la
confianza media de los puntos; su `confidence`, el recorrido respecto al mínimo por la confianza de los puntos de la
señal y por la fracción de sus fotogramas en que se vio. Los atributos de la técnica, a null: en la C1 no se miden.

**La promesa** (`bound`): ninguna rep que salga después empezará antes. Es lo menos entre el inicio de la rep en curso
—o el último fotograma en reposo— y el más antiguo del último segundo, que puede abrir un ejercicio nuevo.
"""

from __future__ import annotations

import math
import statistics
from collections import Counter, deque
from collections.abc import Iterable
from dataclasses import dataclass

from ..config import DETECTOR, DetectorSettings
from .pose import (
    LEFT_ANKLE,
    LEFT_HIP,
    LEFT_SHOULDER,
    LEFT_WRIST,
    RIGHT_ANKLE,
    RIGHT_HIP,
    RIGHT_SHOULDER,
    RIGHT_WRIST,
    Pose,
)

BENCH_PRESS = "BENCH_PRESS"
SQUAT = "SQUAT"
PULL_UP = "PULL_UP"
EXERCISES = (BENCH_PRESS, SQUAT, PULL_UP)
# Los puntos del cuerpo, de los hombros a los tobillos: su confianza media es la de una postura.
BODY_POINTS = tuple(range(LEFT_SHOULDER, RIGHT_ANKLE + 1))
# Los puntos de la señal de cada ejercicio: su confianza es la de la rep.
SIGNAL_POINTS = {
    SQUAT: (LEFT_HIP, RIGHT_HIP),
    BENCH_PRESS: (LEFT_WRIST, RIGHT_WRIST),
    PULL_UP: (LEFT_SHOULDER, RIGHT_SHOULDER),
}
MICROS = 1_000_000


@dataclass(frozen=True)
class Rep:
    """Una rep vista: lo que va en un `rep` de `protocol.md` §3.4, con los atributos de la técnica sin medir."""

    start: int
    turn: int
    end: int
    exercise: str | None
    exercise_confidence: float
    confidence: float

    def to_event(self) -> dict[str, object]:
        return {
            "type": "rep",
            "startMicros": self.start,
            "turnMicros": self.turn,
            "endMicros": self.end,
            "exercise": self.exercise,
            "exerciseConfidence": self.exercise_confidence,
            "confidence": self.confidence,
            "bottomReached": None,
            "topReached": None,
            "meanConcentricVelocityCmPerS": None,
            "rangeOfMotionCm": None,
        }


@dataclass(frozen=True)
class Observation:
    """Un fotograma analizado: su ejercicio, la confianza de su postura y la señal de cada ejercicio, en torsos."""

    pts: int
    label: str | None
    confidence: float  # la media de los puntos del cuerpo; 0 sin nadie
    signals: dict[str, float]  # sin la clave, ese ejercicio no tiene señal en este fotograma
    signal_scores: dict[str, float]
    # Cada tobillo, el izquierdo y el derecho, si se ve y no está pegado al borde de la imagen; y el tamaño del cuerpo
    # con el que se midió (0 sin cuerpo). Para saber, al cerrar una sentadilla, si se hizo con los pies plantados.
    feet: tuple[tuple[float, float] | None, tuple[float, float] | None] = (None, None)
    scale: float = 0.0


@dataclass(frozen=True)
class _Body:
    """Lo que se mide de una postura, en píxeles: los puntos medios y el tronco."""

    shoulder: tuple[float, float]
    hip: tuple[float, float]
    wrist: tuple[float, float] | None
    ankle: tuple[float, float] | None
    torso: float
    tilt: float  # grados del tronco respecto a la vertical: 0 de pie, 90 tumbado, 180 cabeza abajo


def _midpoint(pose: Pose, indices: Iterable[int], min_score: float) -> tuple[float, float] | None:
    seen = [point for point in (pose.visible(i, min_score) for i in indices) if point is not None]
    if not seen:
        return None
    return sum(p[0] for p in seen) / len(seen), sum(p[1] for p in seen) / len(seen)


def _body(pose: Pose, settings: DetectorSettings) -> _Body | None:
    minimum = settings.keypoint_min_score
    shoulder = _midpoint(pose, (LEFT_SHOULDER, RIGHT_SHOULDER), minimum)
    hip = _midpoint(pose, (LEFT_HIP, RIGHT_HIP), minimum)
    if shoulder is None or hip is None:
        return None
    dx, dy = shoulder[0] - hip[0], shoulder[1] - hip[1]
    torso = math.hypot(dx, dy)
    if torso < settings.min_torso_px:
        return None
    return _Body(
        shoulder=shoulder,
        hip=hip,
        wrist=_midpoint(pose, (LEFT_WRIST, RIGHT_WRIST), minimum),
        ankle=_midpoint(pose, (LEFT_ANKLE, RIGHT_ANKLE), minimum),
        torso=torso,
        # La y crece hacia abajo: de pie, los hombros están por encima de las caderas y -dy es positivo.
        tilt=math.degrees(math.atan2(abs(dx), -dy)),
    )


class _Window:
    """Los valores de los últimos `seconds` segundos de vídeo, en orden."""

    def __init__(self, seconds: float) -> None:
        self._span = round(seconds * MICROS)
        self.items: deque[tuple[int, float]] = deque()

    def add(self, pts: int, value: float) -> None:
        self.items.append((pts, value))
        self.trim(pts)

    def trim(self, now: int) -> None:
        while self.items and now - self.items[0][0] > self._span:
            self.items.popleft()


class MotionAnalyzer:
    """La postura de cada fotograma analizado, en orden → las reps, en orden de inicio, en cuanto se ve su fin."""

    def __init__(self, settings: DetectorSettings = DETECTOR, frame_size: tuple[int, int] | None = None) -> None:
        self._settings = settings
        self._frame_size = frame_size  # de pie; sin él no se sabe dónde está el borde y ningún tobillo se descarta
        self._scale = _Window(settings.scale_window_seconds)
        self._floor = _Window(settings.floor_memory_seconds)
        self._still = _Window(settings.floor_settle_seconds)  # los tobillos de quien está de pie sin colgarse, seguidos
        # Las muñecas de los últimos `hang_wrist_still_seconds`, en x y en y: quietas por encima de la cabeza son unas
        # manos en la barra de dominadas (`_hands_on_the_bar`).
        self._hand_x = _Window(settings.hang_wrist_still_seconds)
        self._hand_y = _Window(settings.hang_wrist_still_seconds)
        self._hands_held = False  # las manos están en la barra: se agarra en alto y se suelta al moverse
        self._settled: float | None = None  # el suelo asentado; None hasta la primera vez
        self._window: deque[Observation] = deque()  # el último segundo: de él sale el ejercicio en curso
        self._window_span = round(settings.label_window_seconds * MICROS)
        self._needed = math.ceil(settings.label_switch_share * settings.label_window_seconds * settings.analysis_fps)
        # Lo que se mira para votar el ejercicio de una rep: lo bastante para la más larga.
        self._history: deque[Observation] = deque()
        self._history_span = round(
            (settings.max_rep_seconds + settings.settle_seconds + settings.label_window_seconds + 1.0) * MICROS
        )
        self._current: str | None = None
        self._counter: _RepCounter | None = None
        self._last_end: int | None = None  # el fin de la última rep dada

    # ------------------------------------------------------------------------- la entrada

    def feed(self, pts: int, pose: Pose | None) -> list[Rep]:
        observation = self.observe(pts, pose)
        self._window.append(observation)
        while pts - self._window[0].pts > self._window_span:
            self._window.popleft()
        self._history.append(observation)
        while pts - self._history[0].pts > self._history_span:
            self._history.popleft()
        reps: list[Rep] = []
        label = self._switch()
        if label is not _KEEP:
            reps += self._close()
            self._current = label
            if label is not None:
                # El ejercicio nuevo empezó antes de que lo decidiera el voto: se le da el último segundo, menos lo que
                # ya era de una rep dada (las reps salen en orden de inicio).
                self._counter = _RepCounter(label, self._settings)
                for old in self._window:
                    if self._last_end is None or old.pts > self._last_end:
                        reps += self._reps(self._counter.feed(old))
            return reps
        if self._counter is not None:
            reps += self._reps(self._counter.feed(observation))
        return reps

    def hole(self) -> list[Rep]:
        """Un hueco en el vídeo: lo que había vuelto sale; lo que estaba a medias, no; y se empieza de nuevo."""
        reps = self._close()
        self._current = None
        self._window.clear()
        return reps

    def finish(self) -> list[Rep]:
        """El final de la grabación: como un hueco."""
        return self.hole()

    def bound(self) -> int | None:
        """Lo que se puede prometer: ninguna rep que salga después empieza antes. None si todavía nada."""
        candidates = []
        if self._counter is not None and (counter_bound := self._counter.bound()) is not None:
            candidates.append(counter_bound)
        if self._window:
            candidates.append(self._window[0].pts)
        return min(candidates) if candidates else None

    # ------------------------------------------------------------------------- un fotograma

    def observe(self, pts: int, pose: Pose | None) -> Observation:
        """El ejercicio y las señales de un fotograma. Actualiza el tamaño del cuerpo y el suelo."""
        settings = self._settings
        if pose is None:
            self._hands_unseen(pts)
            return Observation(pts, None, 0.0, {}, {})
        body = _body(pose, settings)
        if body is None:
            self._hands_unseen(pts)
            return Observation(pts, None, pose.mean_score(BODY_POINTS), {}, {})
        self._scale.add(pts, body.torso)
        scale = statistics.median(value for _, value in self._scale.items)
        standing = body.tilt <= settings.standing_max_tilt_deg
        if standing and body.ankle is not None:
            # El suelo es el tobillo más bajo de quien está de pie: uno colgado tiene los tobillos más arriba y no lo
            # mueve, porque cuenta el máximo de la y.
            self._floor.add(pts, body.ankle[1])
        else:
            self._floor.trim(pts)
        self._settle(pts, body, standing, scale)
        lying = abs(body.tilt - 90.0) <= settings.lying_max_tilt_deg
        # Colgado: los tobillos por encima del suelo. Sin suelo conocido, o sin tobillos, no se sabe y no lo está.
        if self._settled is not None:
            floor: float | None = self._settled
        else:
            floor = max(value for _, value in self._floor.items) if self._floor.items else None
        lifted = standing and floor is not None and body.ankle is not None and (
            body.ankle[1] < floor - settings.pullup_feet_lift * scale
        )
        # O con las manos quietas en la barra por encima de la cabeza: la otra forma de verlo colgado, para cuando los
        # pies no se ven o no se les ve despegar (`DetectorSettings.hang_wrist_still`).
        hands = self._hands_on_the_bar(pts, body, scale, lying)  # siempre: su ventana no puede tener huecos
        hanging = lifted or hands
        label: str | None = None
        if lying:
            if body.wrist is not None:
                label = BENCH_PRESS
        elif standing and body.wrist is not None:
            if hanging and body.wrist[1] < body.shoulder[1] - settings.pullup_wrist_above_shoulders * scale:
                label = PULL_UP
            elif not hanging and abs(body.wrist[1] - body.shoulder[1]) <= settings.squat_wrist_band * scale:
                label = SQUAT
        # La señal de cada ejercicio, solo con su postura: la de las dominadas, colgado (el salto a la barra y la bajada
        # al suelo no son una dominada); la de la sentadilla, con los pies en el suelo y sin estar tumbado, aunque el
        # tronco se incline más de lo «de pie» en el fondo; la de la banca, tumbado.
        signals: dict[str, float] = {}
        if not lying and body.tilt < 90.0 and not hanging:
            signals[SQUAT] = body.hip[1] / scale
        if hanging:
            signals[PULL_UP] = -body.shoulder[1] / scale
        if lying and body.wrist is not None:
            signals[BENCH_PRESS] = body.wrist[1] / scale
        scores = {exercise: pose.mean_score(SIGNAL_POINTS[exercise]) for exercise in signals}
        minimum = settings.keypoint_min_score
        feet = (self._inside(pose.visible(LEFT_ANKLE, minimum)), self._inside(pose.visible(RIGHT_ANKLE, minimum)))
        return Observation(pts, label, pose.mean_score(BODY_POINTS), signals, scores, feet=feet, scale=scale)

    # ------------------------------------------------------------------------- piezas

    def _hands_on_the_bar(self, pts: int, body: _Body, scale: float, lying: bool) -> bool:
        """Las manos quietas en una barra por encima de la cabeza (`DetectorSettings` dice por qué). **La altura
        agarra y la quietud mantiene, con histéresis**: se da por agarrada cuando las muñecas llevan
        `hang_wrist_still_seconds` sin moverse más de `hang_wrist_still` torsos, en x ni en y, y están al menos
        `hang_wrists_above` torsos por encima de los hombros; se mantiene aunque arriba de la dominada, con la barbilla
        sobre la barra, los hombros se les acerquen a 0,2 torsos, y aunque el vaivén de los puntos pase del umbral de
        agarrar; y se suelta cuando pasa de `hang_wrist_release`: la bajada. El vaivén se mide sin extremos. Tumbado
        se empieza de cero; sin muñecas, `_hands_unseen`."""
        settings = self._settings
        wrist = body.wrist
        if lying:
            self._forget_hands()
            return False
        if wrist is None:
            return self._hands_unseen(pts)
        self._hand_x.add(pts, wrist[0])
        self._hand_y.add(pts, wrist[1])
        xs = [value for _, value in self._hand_x.items]
        ys = [value for _, value in self._hand_y.items]
        # Soltar se mira en el último punto contra la mediana del último segundo, y en el acto: una mano que suelta la
        # barra se va lejos y se queda lejos. Con el vaivén recortado habría tardado un fotograma, y en ese fotograma
        # los hombros ya caen: la última dominada acababa en el suelo. Un punto que se va lejos un fotograma suelta y
        # vuelve a agarrar al siguiente, porque la ventana sigue quieta; uno que falta, `_hands_unseen`.
        far = max(abs(wrist[0] - statistics.median(xs)), abs(wrist[1] - statistics.median(ys))) / scale
        if far > settings.hang_wrist_release:
            self._hands_held = False
            return False
        frame = MICROS / settings.analysis_fps
        if pts - self._hand_x.items[0][0] < settings.hang_wrist_still_seconds * MICROS - frame:
            return self._hands_held
        spread = max(_trimmed_range(xs), _trimmed_range(ys)) / scale
        if spread <= settings.hang_wrist_still and wrist[1] < body.shoulder[1] - settings.hang_wrists_above * scale:
            self._hands_held = True
        return self._hands_held

    def _hands_unseen(self, pts: int) -> bool:
        """Un fotograma sin muñecas —sin postura, sin cuerpo o con las muñecas tapadas— no dice nada de las manos: el
        estado se conserva mientras la ventana tenga algo, y en cuanto vuelvan se mira si están lejos. Vacía la ventana
        —`hang_wrist_still_seconds` sin verlas—, se empieza de cero. La sesión de 34 s del 22-10-2026: la postura se
        perdió dos fotogramas arriba de la primera dominada, las manos se olvidaron, la bajada quedó sin señal y la
        rep se perdió."""
        self._hand_x.trim(pts)
        self._hand_y.trim(pts)
        if not self._hand_x.items:
            self._forget_hands()
        return self._hands_held

    def _forget_hands(self) -> None:
        self._hand_x.items.clear()
        self._hand_y.items.clear()
        self._hands_held = False

    def _inside(self, point: tuple[float, float] | None) -> tuple[float, float] | None:
        """[point] si no está a menos de `frame_edge` del borde de la imagen; si lo está, no se sabe dónde está."""
        if point is None or self._frame_size is None:
            return point
        width, height = self._frame_size
        edge = self._settings.frame_edge
        inside = edge * width <= point[0] <= (1.0 - edge) * width and edge * height <= point[1] <= (1.0 - edge) * height
        return point if inside else None

    def _feet_moved(self, frames: list[Observation], cycle: _Cycle) -> bool:
        """Si durante el ciclo los pies se movieron más de `squat_feet_still` torsos: la cadera bajó y subió andando, y
        eso no es una sentadilla (`DetectorSettings` dice por qué). Se mira **del inicio hasta que la cadera vuelve a su
        nivel de salida** tras el giro —lo que venga después es de después de la rep—, solo en los fotogramas con los
        dos tobillos vistos y dentro de la imagen, si son al menos la mitad, y **sin orden**: el pie de más abajo, el de
        más arriba, el de más a la izquierda y el de más a la derecha, cada uno sin sus extremos. Sin pies que se vean
        lo bastante no se sabe, y la rep cuenta."""
        settings = self._settings
        first = next((o.signals[SQUAT] for o in frames if SQUAT in o.signals), None)
        if first is None:
            return False
        level = first + settings.start_band
        back = next((o.pts for o in frames if o.pts > cycle.turn and o.signals.get(SQUAT, level + 1.0) <= level), None)
        end = cycle.end if back is None else min(back, cycle.end)
        inside = [o for o in frames if o.pts <= end]
        both = [o for o in inside if o.feet[0] is not None and o.feet[1] is not None and o.scale > 0.0]
        if not both or 2 * len(both) < len(inside):
            return False
        limit = settings.squat_feet_still * statistics.median(o.scale for o in both)
        pairs = [(o.feet[0], o.feet[1]) for o in both]
        extremes = (
            [max(left[1], right[1]) for left, right in pairs],
            [min(left[1], right[1]) for left, right in pairs],
            [min(left[0], right[0]) for left, right in pairs],
            [max(left[0], right[0]) for left, right in pairs],
        )
        return any(_trimmed_range(values) > limit for values in extremes)

    def _settle(self, pts: int, body: _Body, standing: bool, scale: float) -> None:
        """Asienta el suelo donde están los tobillos si alguien lleva `floor_settle_seconds` de pie, quieto de pies y
        sin colgarse (`DetectorSettings` dice por qué). Un fotograma que no cumple empieza la cuenta otra vez."""
        settings = self._settings
        hanging = body.wrist is None or body.wrist[1] < body.shoulder[1] - settings.hang_wrists_above * scale
        if not standing or body.ankle is None or hanging:
            self._still.items.clear()
            return
        self._still.add(pts, body.ankle[1])
        items = self._still.items
        frame = MICROS / settings.analysis_fps
        if pts - items[0][0] < settings.floor_settle_seconds * MICROS - frame:
            return
        middle = statistics.median(value for _, value in items)
        near = sum(1 for _, value in items if abs(value - middle) <= settings.floor_settle_band * scale)
        if near >= settings.floor_settle_share * len(items):
            self._settled = middle

    def _switch(self) -> str | None | object:
        """El ejercicio que manda ahora el último segundo, si cambia; `_KEEP` si no."""
        counts = Counter(observation.label for observation in self._window)
        label, count = counts.most_common(1)[0]
        if count >= self._needed and label != self._current:
            return label
        return _KEEP

    def _close(self) -> list[Rep]:
        counter, self._counter = self._counter, None
        return self._reps(counter.flush()) if counter is not None else []

    def _reps(self, cycles: list[_Cycle]) -> list[Rep]:
        reps = (self._rep(cycle) for cycle in cycles)
        return [rep for rep in reps if rep is not None]

    def _rep(self, cycle: _Cycle) -> Rep | None:
        """La rep de un ciclo: el voto de sus fotogramas y sus confianzas 🟦. None si el ciclo no es una rep: una
        sentadilla andando (`_feet_moved`), que se consume igual, para que ninguna rep posterior empiece antes."""
        frames = [o for o in self._history if cycle.start <= o.pts <= cycle.end]
        if cycle.exercise == SQUAT and self._feet_moved(frames, cycle):
            self._last_end = cycle.end
            return None
        counts = Counter(o.label for o in frames)
        # A igual voto, el ejercicio cuyo ciclo es, y si no, cualquiera antes que ninguno.
        exercise = max(counts, key=lambda label: (counts[label], label == cycle.exercise, label is not None))
        share = counts[exercise] / len(frames)
        exercise_confidence = share * statistics.fmean(o.confidence for o in frames)
        with_signal = [o for o in frames if cycle.exercise in o.signals]
        coverage = len(with_signal) / len(frames)
        points = statistics.fmean(o.signal_scores[cycle.exercise] for o in with_signal) if with_signal else 0.0
        minimum = self._settings.min_amplitude(cycle.exercise)
        amplitude = min(1.0, cycle.amplitude / (self._settings.confident_amplitude_ratio * minimum))
        self._last_end = cycle.end
        return Rep(
            start=cycle.start,
            turn=cycle.turn,
            end=cycle.end,
            exercise=exercise,
            exercise_confidence=round(_unit(exercise_confidence), 3),
            confidence=round(_unit(amplitude * points * coverage), 3),
        )


_KEEP = object()


def _unit(value: float) -> float:
    return min(1.0, max(0.0, value))


def _trimmed_range(values: Iterable[float]) -> float:
    """Lo que separa los valores sin el 10 por ciento de cada punta: un punto perdido en un fotograma no cuenta."""
    ordered = sorted(values)
    cut = len(ordered) // 10
    return ordered[-1 - cut] - ordered[cut]


# --------------------------------------------------------------------------------------------- el ciclo


@dataclass(frozen=True)
class _Cycle:
    exercise: str
    start: int
    turn: int
    end: int
    amplitude: float  # en torsos


_IDLE, _AWAY, _BACK = "idle", "away", "back"


class _RepCounter:
    """Las reps de un ejercicio sobre su señal: suaviza, y un ciclo con histéresis (el docstring del módulo)."""

    def __init__(self, exercise: str, settings: DetectorSettings) -> None:
        self._exercise = exercise
        self._settings = settings
        self._half = settings.smooth_frames // 2
        self._raw: deque[tuple[int, float]] = deque()  # lo que el suavizado todavía necesita
        self._next = 0  # en `_raw`, el primero que todavía no ha salido suavizado
        self._last_valid: int | None = None
        self._max_gap = round(settings.max_gap_seconds * MICROS)
        self._settle = round(settings.settle_seconds * MICROS)
        self._max_rep = round(settings.max_rep_seconds * MICROS)
        self._min_amplitude = settings.min_amplitude(exercise)
        self._reset()

    def _reset(self) -> None:
        self._state = _IDLE
        self._rest = _Window(self._settings.rest_window_seconds)
        self._samples: list[tuple[int, float]] = []  # del inicio de la rep en curso hasta ahora
        self._start = self._turn = self._back_at = 0
        self._start_level = self._peak = self._back_low = 0.0

    # ------------------------------------------------------------------------- la entrada

    def feed(self, observation: Observation) -> list[_Cycle]:
        value = observation.signals.get(self._exercise)
        if value is None:
            return []
        cycles: list[_Cycle] = []
        pts = observation.pts
        if self._last_valid is not None and pts - self._last_valid > self._max_gap:
            cycles += self.flush()  # la persona se perdió: lo que había vuelto sale, lo de a medias no
        self._last_valid = pts
        self._raw.append((pts, value))
        while self._next + self._half < len(self._raw):
            cycles += self._step(*self._smoothed(self._next))
            self._next += 1
        while self._next > self._half:  # lo que ya no hace falta para suavizar
            self._raw.popleft()
            self._next -= 1
        return cycles

    def flush(self) -> list[_Cycle]:
        """Sale lo que había vuelto; lo de a medias, no. Y se empieza de cero."""
        cycles: list[_Cycle] = []
        while self._next < len(self._raw):
            cycles += self._step(*self._smoothed(self._next))
            self._next += 1
        if self._state == _BACK:
            cycles.append(self._cycle())
        self._raw.clear()
        self._next = 0
        self._last_valid = None
        self._reset()
        return cycles

    def bound(self) -> int | None:
        """Ninguna rep de este ejercicio que salga después empezará antes."""
        if self._state != _IDLE:
            return self._start
        if not self._rest.items:
            return self._raw[0][0] if self._raw else None
        low = min(value for _, value in self._rest.items)
        return self._last_near(self._rest.items, low)

    # ------------------------------------------------------------------------- la máquina

    def _smoothed(self, index: int) -> tuple[int, float]:
        window = list(self._raw)[max(0, index - self._half) : index + self._half + 1]
        return self._raw[index][0], statistics.fmean(value for _, value in window)

    def _step(self, pts: int, value: float) -> list[_Cycle]:
        settings = self._settings
        if self._state == _IDLE:
            self._rest.add(pts, value)
            low = min(v for _, v in self._rest.items)
            if value >= low + settings.enter_amplitude:
                # Empieza en el último fotograma todavía en reposo: el anterior a este, como poco.
                before = [item for item in self._rest.items if item[0] < pts]
                start = self._last_near(before, low) if before else pts
                self._state = _AWAY
                self._start, self._start_level = start, low
                self._samples = [item for item in self._rest.items if item[0] >= start]
                self._turn, self._peak = pts, value
            return []
        self._samples.append((pts, value))
        amplitude = self._peak - self._start_level
        if self._state == _AWAY:
            if value > self._peak:
                self._turn, self._peak = pts, value
                amplitude = self._peak - self._start_level
            if pts - self._start > self._max_rep:
                self._abandon(pts, value)  # demasiado largo para ser una rep
            elif amplitude >= self._min_amplitude and value <= self._peak - settings.return_fraction * amplitude:
                self._state = _BACK
                self._back_low, self._back_at = value, pts
            elif amplitude < self._min_amplitude and value <= self._start_level + settings.start_band:
                self._abandon(pts, value)  # volvió sin alejarse lo bastante: era ruido
            return []
        # _BACK: de vuelta, esperando lo más bajo.
        if value < self._back_low:
            self._back_low, self._back_at = value, pts
        if value >= self._back_low + settings.enter_amplitude:
            # Empieza otra sin pararse: esta acaba, y la siguiente empieza en el último fotograma en lo más bajo.
            cycle = self._cycle()
            low = self._back_low
            after = [item for item in self._samples if cycle.end <= item[0] < pts]
            start = self._last_near(after, low)
            self._state = _AWAY
            self._start, self._start_level = start, low
            self._samples = [item for item in self._samples if item[0] >= start]
            self._turn, self._peak = pts, value
            return [cycle]
        if pts - self._back_at >= self._settle or pts - self._start > self._max_rep:
            cycle = self._cycle()
            rest = [item for item in self._samples if item[0] >= cycle.end]
            self._reset()
            for item in rest:
                self._rest.add(*item)
            return [cycle]
        return []

    def _cycle(self) -> _Cycle:
        """La rep que acaba: del inicio al primer fotograma ya de vuelta en lo más bajo."""
        band = self._back_low + self._settings.start_band
        end = next(p for p, v in self._samples if p > self._turn and v <= band)
        return _Cycle(self._exercise, self._start, self._turn, end, self._peak - self._start_level)

    def _abandon(self, pts: int, value: float) -> None:
        self._reset()
        self._rest.add(pts, value)

    def _last_near(self, items: Iterable[tuple[int, float]], low: float) -> int:
        band = low + self._settings.start_band
        return max(p for p, v in items if v <= band)
