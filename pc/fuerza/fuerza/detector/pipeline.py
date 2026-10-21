"""La tubería entera: registros `LFZ1` → fotogramas → postura → reps (contrato de la capa C1, §2). **Un solo camino**
para el directo (`live.py`) y para el fichero subido (`filepass.py`): los dos le dan los registros en orden, y lo único
que cambia es de dónde salen.

`Promise` es la promesa de `protocol.md` §3.4 de una sesión: qué `rep` se puede mandar y qué `progress`. Es de la
**sesión**, no de la conexión: el directo de una sesión con varias conexiones la comparte, y la pasada del fichero lleva
la suya.
"""

from __future__ import annotations

import threading

from ..config import DETECTOR, DetectorSettings
from ..records import KIND_FRAME, Lfz1Header
from .frames import FrameDecoder
from .motion import MotionAnalyzer
from .pose import PoseBackend

Event = dict[str, object]


class Pipeline:
    """Los registros de una grabación (o de una conexión del directo), en orden → los eventos `rep`, en orden de inicio.

    No es para varios hilos: cada conexión del directo y cada pasada del fichero tiene la suya, en su hilo.
    """

    def __init__(self, header: Lfz1Header, backend: PoseBackend, settings: DetectorSettings = DETECTOR) -> None:
        self._decoder = FrameDecoder(header, settings.analysis_fps)
        self._motion = MotionAnalyzer(settings)
        self._backend = backend
        self.last_frame_pts: int | None = None  # el mayor `ptsMicros` de fotograma recibido
        self.analyzed = 0  # fotogramas analizados (a 15 fps)
        self.with_person = 0  # de ellos, en los que había alguien

    @property
    def decoded(self) -> int:
        return self._decoder.decoded

    @property
    def decode_errors(self) -> int:
        return self._decoder.errors

    def feed(self, kind: int, pts_micros: int, payload: bytes) -> list[Event]:
        if kind == KIND_FRAME:
            self.last_frame_pts = pts_micros if self.last_frame_pts is None else max(self.last_frame_pts, pts_micros)
        return self._analyze(self._decoder.feed(kind, pts_micros, payload))

    def hole(self) -> list[Event]:
        """Un hueco del directo (`gap`): lo de antes que ya volvió sale; lo de a medias, no."""
        return [rep.to_event() for rep in self._motion.hole()]

    def finish(self) -> list[Event]:
        """El final: lo que quede en el decodificador y lo que haya vuelto."""
        events = self._analyze(self._decoder.flush())
        return events + [rep.to_event() for rep in self._motion.finish()]

    def bound(self) -> int | None:
        """La promesa de esta tubería: ninguna `rep` que salga después de ahora empezará antes. None si todavía nada."""
        return self._motion.bound()

    def _analyze(self, frames: list) -> list[Event]:
        events: list[Event] = []
        for frame in frames:
            pose = self._backend.estimate(frame)
            self.analyzed += 1
            if pose is not None:
                self.with_person += 1
            events += [rep.to_event() for rep in self._motion.feed(frame.pts_micros, pose)]
        return events


class Promise:
    """La promesa de una sesión (`protocol.md` §3.4): tras un `progress` de X no sale ninguna `rep` con inicio menor que
    X; las `rep`, en orden de inicio no decreciente; los `progress`, no decrecientes y uno por intervalo como mucho,
    salvo el final. Con un cerrojo: las conexiones de una sesión pueden solaparse un momento (la que sustituye a otra).

    `now` es un reloj en segundos: el monótono del servicio en el directo, el del vídeo en la pasada del fichero (así
    el fichero da siempre los mismos `progress`).
    """

    def __init__(self, interval: float) -> None:
        self._interval = interval
        self._lock = threading.Lock()
        self.progress: int | None = None
        self._progress_at: float | None = None
        self._last_start: int | None = None
        self.refused = 0  # las `rep` que la habrían roto: no salen

    def admit(self, rep: Event) -> bool:
        """Si esta `rep` puede salir; si puede, cuenta como salida."""
        start = rep["startMicros"]
        assert isinstance(start, int)
        with self._lock:
            if (self.progress is not None and start < self.progress) or (
                self._last_start is not None and start < self._last_start
            ):
                self.refused += 1
                return False
            self._last_start = start
            return True

    def due(self, bound: int | None, now: float) -> Event | None:
        """Un `progress` hasta `bound`, si sube y ha pasado el intervalo desde el anterior; None si no toca."""
        if bound is None:
            return None
        with self._lock:
            if self.progress is not None and bound <= self.progress:
                return None
            if self._progress_at is not None and now - self._progress_at < self._interval:
                return None
            self.progress, self._progress_at = bound, now
        return {"type": "progress", "analyzedUpToMicros": bound}

    def final(self, value: int | None, now: float) -> Event | None:
        """El `progress` final, aunque no suba y fuera del intervalo; nunca menor que el anterior. None si no hay nada
        que prometer (ningún fotograma y ningún `progress` antes)."""
        with self._lock:
            if value is None or (self.progress is not None and value < self.progress):
                value = self.progress
            if value is None:
                return None
            self.progress, self._progress_at = value, now
        return {"type": "progress", "analyzedUpToMicros": value}
