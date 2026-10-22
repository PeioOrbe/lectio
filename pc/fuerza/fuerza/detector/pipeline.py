"""La tubería entera: registros `LFZ1` → fotogramas → postura → reps y, desde la capa C2a, lecturas de los discos
(contrato de la capa C1, §2, y de la C2a, §4.2). **Un solo camino** para el directo (`live.py`) y para el fichero subido
(`filepass.py`): los dos le dan los registros en orden, y lo único que cambia es de dónde salen.

Desde la C2 (segunda entrega) el lector de los discos da además **la escala** con la que cada `rep` lleva en
centímetros su recorrido y su velocidad (`DiscReader.mm_per_px`, `Rep.to_event`): sin lector, o sin el disco de 20 kg
con su diámetro, van a null.

`Promise` es la promesa de `protocol.md` §3.4 de una sesión: qué `rep` y qué `load` se pueden mandar y qué `progress`.
Es de la **sesión**, no de la conexión: el directo de una sesión con varias conexiones la comparte, y la pasada del
fichero lleva la suya.

El lector de los discos (`discs/`) se importa **dentro** de `Pipeline.__init__`, y solo si va a crearlo: necesita numpy,
y el servicio instalado sin las dependencias del detector (solo aiohttp y PyAV) carga este módulo al arrancar
(`server.py` → `live.py` → aquí) y tiene que arrancar igual (contrato de la C2a, §4).
"""

from __future__ import annotations

import logging
import threading
from collections.abc import Callable
from typing import TYPE_CHECKING

from ..config import DETECTOR, DISC_READER, DetectorSettings, DiscReaderSettings
from ..records import KIND_FRAME, Lfz1Header
from .frames import FrameDecoder
from .motion import MotionAnalyzer
from .pose import PoseBackend

if TYPE_CHECKING:
    from .discs import DiscReader

Event = dict[str, object]

logger = logging.getLogger("fuerza.detector")


class Pipeline:
    """Los registros de una grabación (o de una conexión del directo), en orden → los eventos `rep` y `load`.

    No es para varios hilos: cada conexión del directo y cada pasada del fichero tiene la suya, en su hilo. Con el
    lector de los discos solo si `discs.enabled` y la cabecera trae los discos y la barra de la sesión (§1.2): sin ellos
    no hay con qué leer la carga. `debug` solo lo pasa la herramienta `python -m fuerza discs` (contrato §4.10).
    """

    def __init__(
        self,
        header: Lfz1Header,
        backend: PoseBackend,
        settings: DetectorSettings = DETECTOR,
        discs: DiscReaderSettings = DISC_READER,
        debug: Callable[[dict[str, object]], None] | None = None,
    ) -> None:
        self._decoder = FrameDecoder(header, settings.analysis_fps)
        self._motion = MotionAnalyzer(settings, frame_size=self._decoder.size)
        self._backend = backend
        self._discs: DiscReader | None = None
        if discs.enabled and header.discs is not None and header.bar_weight_kg is not None:
            from .discs import DiscReader  # numpy: solo si hay lector (el docstring del módulo dice por qué)

            self._discs = DiscReader(header, discs, debug)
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
        scale = self._scale()
        events = [rep.to_event(scale) for rep in self._motion.hole()]
        if self._discs is not None:
            events += self._discs.hole()
        return events

    def finish(self) -> list[Event]:
        """El final: lo que quede en el decodificador y lo que haya vuelto."""
        events = self._analyze(self._decoder.flush())
        scale = self._scale()
        events += [rep.to_event(scale) for rep in self._motion.finish()]
        if self._discs is not None:
            events += self._discs.finish()
        return events

    def bound(self) -> int | None:
        """La promesa de esta tubería: ninguna `rep` que salga después de ahora empezará antes, ni ninguna `load` será
        de antes. El mínimo de lo que prometen las reps y el lector de los discos; None si ninguno promete nada."""
        bounds = [self._motion.bound()]
        if self._discs is not None:
            bounds.append(self._discs.bound())
        known = [value for value in bounds if value is not None]
        return min(known) if known else None

    def _scale(self) -> float | None:
        """Los milímetros por píxel de la barra en uso, del lector de los discos; None sin él o sin escala."""
        return None if self._discs is None else self._discs.mm_per_px()

    def _analyze(self, frames: list) -> list[Event]:
        events: list[Event] = []
        for frame in frames:
            seen = self._backend.see(frame)
            self.analyzed += 1
            if seen.pose is not None:
                self.with_person += 1
            reps = self._motion.feed(frame.pts_micros, seen.pose)
            if reps:
                scale = self._scale()
                events += [rep.to_event(scale) for rep in reps]
            if self._discs is not None:
                try:
                    events += self._discs.feed(frame, seen)
                except Exception:
                    # Un fallo del lector de los discos no se lleva las reps: se apunta una vez y esta tubería sigue
                    # sin él. Como depende solo del vídeo, pasa en el mismo fotograma en el directo y en el fichero.
                    logger.exception("el lector de los discos falló en %s; esta tubería sigue sin él", frame.pts_micros)
                    self._discs = None
        return events


class Promise:
    """La promesa de una sesión (`protocol.md` §3.4): tras un `progress` de X no sale ninguna `rep` con inicio menor que
    X ni ninguna `load` con `atMicros` menor que X; las `rep`, en orden de inicio no decreciente; los `progress`, no
    decrecientes y uno por intervalo como mucho, salvo el final. Con un cerrojo: las conexiones de una sesión pueden
    solaparse un momento (la que sustituye a otra).

    `now` es un reloj en segundos: el monótono del servicio en el directo, el del vídeo en la pasada del fichero (así
    el fichero da siempre los mismos `progress`).
    """

    def __init__(self, interval: float) -> None:
        self._interval = interval
        self._lock = threading.Lock()
        self.progress: int | None = None
        self._progress_at: float | None = None
        self._last_start: int | None = None
        self.refused = 0  # los eventos que la habrían roto: no salen

    def admit(self, event: Event) -> bool:
        """Si este evento puede salir; si puede, cuenta como salido. Una `load` solo tiene que no quedar por detrás del
        último `progress` (no toca el orden de las `rep`); una `rep`, además, no empezar antes que la anterior."""
        if event["type"] == "load":
            at = event["atMicros"]
            assert isinstance(at, int)
            with self._lock:
                if self.progress is not None and at < self.progress:
                    self.refused += 1
                    return False
                return True
        start = event["startMicros"]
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
