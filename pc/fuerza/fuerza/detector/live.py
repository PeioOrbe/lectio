"""El análisis del directo: una conexión del WebSocket, analizada mientras llega (contrato de la capa C1, §2, «En el
directo»).

Para `server.py` es lo mismo que el modo de prueba (`replay.ReplayConnection`): un analizador por conexión al que le
llegan la cabecera, cada registro escrito, los `gap` y el `stop`, y que manda sus eventos por el WebSocket. Por dentro:

- **El fichero es lo primero.** `on_record` solo pone el registro en una cola y vuelve: la tubería (`Pipeline`) corre
  **en otro hilo**, y la escritura del fichero no la espera nunca. Si el análisis se queda atrás más de
  `LIVE_QUEUE_MAX_BYTES` 🟦, esa conexión deja de analizar —lo que ya tenía en la cola lo acaba— y su `progress` se queda
  donde llegó: la pasada del fichero lo hará entero.
- **Los eventos salen en orden** por una sola tarea del bucle de aiohttp, que los manda según el hilo los deja; solo
  por la conexión vigente de la sesión (la que otra sustituyó ya no la lee nadie).
- **La promesa es de la sesión** (`LiveSession.promise`), no de la conexión: una conexión nueva no manda nada que
  empiece antes de lo que prometió la anterior (`protocol.md` §3.4).
- **Al `stop`**, el hilo acaba lo que tiene —el decodificador y la rep que había vuelto— y manda lo que quede; después,
  el `progress` final con el último fotograma recibido en la sesión. Se le espera `STOP_DRAIN_SECONDS` 🟦, porque la
  tableta espera el ack final 10 s (G803): si no acaba a tiempo, o se había quedado atrás, el `progress` final dice
  **hasta dónde llegó** y no el final del vídeo, y la tableta deja la sesión provisional para la pasada del fichero.
- Mientras analiza, la pasada del fichero espera (`Detector.live_idle`): la gráfica es una.
"""

from __future__ import annotations

import asyncio
import contextlib
import logging
import queue
import threading
from collections.abc import Awaitable, Callable
from typing import Any

from .. import config
from ..records import RECORD_HEADER, Lfz1Header, RecordInfo
from . import Detector
from .pipeline import Event, Pipeline, Promise

logger = logging.getLogger("fuerza.detector")

Send = Callable[[dict[str, object]], Awaitable[bool]]
Log = Callable[..., None]

_STOP = object()  # en la cola del hilo: acaba lo que tengas
_HOLE = object()  # en la cola del hilo: un hueco del directo
_DONE = object()  # en la cola de salida: el hilo ha terminado


class LiveSession:
    """Lo que el directo de una sesión lleva de una conexión a la siguiente: la promesa y el último fotograma recibido.
    Vive lo que el servicio, como el cursor del modo de prueba."""

    def __init__(self, interval: float) -> None:
        self.promise = Promise(interval)
        self.last_frame_pts: int | None = None


class LiveAnalysis:
    """El análisis de una conexión del directo. `server.py` lo llama en cinco sitios: la cabecera aceptada, cada
    registro escrito, el `gap`, el `stop` y el final de la conexión, con `stop` o sin él."""

    def __init__(
        self,
        detector: Detector,
        session: LiveSession,
        send: Send,
        log: Log,
        is_current: Callable[[], bool],
        clock: Callable[[], float],
    ) -> None:
        self._detector = detector
        self._session = session
        self._send = send
        self._log = log
        self._is_current = is_current
        self._clock = clock
        # Se leen al crearla y no al importar: los tests las cambian.
        self._max_queued = config.LIVE_QUEUE_MAX_BYTES
        self._drain_seconds = config.STOP_DRAIN_SECONDS
        self._pipeline: Pipeline | None = None
        self._inbox: queue.Queue[Any] = queue.Queue()
        self._queued = 0  # los bytes en la cola del hilo
        self._queued_lock = threading.Lock()
        self._outbox: asyncio.Queue[Any] | None = None
        self._loop: asyncio.AbstractEventLoop | None = None
        self._sender: asyncio.Task[None] | None = None
        self._thread: threading.Thread | None = None
        self._cancel = threading.Event()
        self._behind = False  # se quedó atrás y dejó de poner registros en la cola
        self._stopping = False
        self._closed = False  # ya no se manda nada por esta conexión
        self._complete = False  # el hilo acabó el `stop` sin quedarse atrás ni fallar
        self._failure: str | None = None
        self._bound: int | None = None  # la última promesa de la tubería, la que lee el `stop`
        self.sent = 0
        self.refused = 0

    # ------------------------------------------------------------------------- los cinco sitios

    async def on_header(self, header: Lfz1Header) -> None:
        """La cabecera se aceptó: el `analyzer`, el primer mensaje de texto de la conexión, y el hilo."""
        if not self._is_current():
            return
        try:
            self._pipeline = Pipeline(
                header, self._detector.backend, self._detector.settings, self._detector.disc_settings
            )
        except Exception as exc:  # sin decodificador no hay análisis; el directo sigue igual
            logger.exception("no se pudo preparar el análisis del directo")
            self._log("analysis_live_unavailable", error=repr(exc))
            return
        analyzer = self._detector.analyzer()
        self._log("analysis_live_started", id=analyzer["id"], thresholdsHash=analyzer["thresholdsHash"])
        await self._send(analyzer)
        self._loop = asyncio.get_running_loop()
        self._outbox = asyncio.Queue()
        self._detector.live_started()
        self._thread = threading.Thread(target=self._work, name="fuerza-directo", daemon=True)
        self._thread.start()
        self._sender = asyncio.create_task(self._send_loop())

    async def on_record(self, info: RecordInfo, data: bytes) -> None:
        """Un registro escrito: a la cola del hilo, sin esperar a nada."""
        if self._pipeline is None or self._stopping or self._closed:
            return
        if info.is_frame:
            last = self._session.last_frame_pts
            self._session.last_frame_pts = info.pts_micros if last is None else max(last, info.pts_micros)
        if self._behind:
            return
        if not self._is_current():
            self._close("replaced")
            return
        size = len(data)
        with self._queued_lock:
            if self._queued + size > self._max_queued:
                self._behind = True
            else:
                self._queued += size
        if self._behind:
            self._log("analysis_live_behind", queuedBytes=self._queued, atPtsMicros=info.pts_micros)
            return
        # Una vista del mensaje y no una copia: el payload se copia en el hilo, no en el bucle.
        self._inbox.put((info.kind, info.pts_micros, memoryview(data)[RECORD_HEADER.size :], size))

    def on_gap(self, message: dict[str, object]) -> None:
        if self._pipeline is not None and not (self._stopping or self._closed or self._behind):
            self._inbox.put(_HOLE)

    async def on_stop(self) -> None:
        """El `stop`: lo que quede y el `progress` final, antes del ack final (`protocol.md` §3.3)."""
        if self._pipeline is None or self._closed:
            return
        self._stopping = True
        self._inbox.put(_STOP)
        assert self._sender is not None
        try:
            async with asyncio.timeout(self._drain_seconds):
                await asyncio.shield(self._sender)
        except TimeoutError:
            self._log("analysis_live_late", drainSeconds=self._drain_seconds)
        complete = self._complete and not self._behind
        self._closed = True  # lo que el hilo deje a partir de aquí ya no sale
        self._cancel.set()
        value = self._session.last_frame_pts if complete else self._bound
        final = self._session.promise.final(value, self._clock())
        if final is not None and self._is_current():
            await self._send(final)
        self._log(
            "analysis_live_stop",
            complete=complete,
            behind=self._behind,
            failure=self._failure,
            analyzed=self._pipeline.analyzed,
            withPerson=self._pipeline.with_person,
            decodeErrors=self._pipeline.decode_errors,
            sent=self.sent,
            refused=self.refused,
            analyzedUpToMicros=None if final is None else final["analyzedUpToMicros"],
        )
        self._close(None)

    def on_close(self) -> None:
        """La conexión acabó, con `stop` o sin él: el hilo para en cuanto pueda y no sale nada más."""
        if self._pipeline is not None and not self._closed:
            self._close("disconnect")
        elif self._sender is not None and not self._sender.done():
            self._sender.cancel()

    # ------------------------------------------------------------------------- el hilo

    def _work(self) -> None:
        pipeline = self._pipeline
        assert pipeline is not None
        try:
            while not self._cancel.is_set():
                item = self._inbox.get()
                if self._cancel.is_set():
                    break
                if item is _STOP:
                    self._emit(pipeline.finish())
                    self._bound = pipeline.bound()
                    self._complete = True
                    break
                if item is _HOLE:
                    self._emit(pipeline.hole())
                    continue
                kind, pts, payload, size = item
                with self._queued_lock:
                    self._queued -= size
                self._emit(pipeline.feed(kind, pts, bytes(payload)))
                self._bound = pipeline.bound()
                if self._cancel.is_set():
                    break  # el `stop` ya mandó su `progress` final: la promesa de la sesión no se mueve más
                progress = self._session.promise.due(self._bound, self._clock())
                if progress is not None:
                    self._post(progress)
        except Exception as exc:
            # Un fallo del detector no toca el directo: esta conexión deja de analizar y lo dice su `progress` final.
            logger.exception("el análisis del directo falló")
            self._failure = repr(exc)
        finally:
            self._detector.live_ended()
            self._post(_DONE)

    def _emit(self, events: list[Event]) -> None:
        for event in events:
            if self._cancel.is_set():
                return  # lo de una conexión que ya acabó no sale, ni cuenta en la promesa de la sesión
            if self._session.promise.admit(event):
                self._post(event)
            else:
                self.refused += 1  # rompería la promesa de la sesión: no sale

    def _post(self, item: Any) -> None:
        """Del hilo al bucle, en orden."""
        loop, outbox = self._loop, self._outbox
        assert loop is not None and outbox is not None
        with contextlib.suppress(RuntimeError):  # el bucle ya se cerró: el servicio se está parando
            loop.call_soon_threadsafe(outbox.put_nowait, item)

    # ------------------------------------------------------------------------- el bucle

    async def _send_loop(self) -> None:
        assert self._outbox is not None
        while True:
            item = await self._outbox.get()
            if item is _DONE:
                return
            if self._closed or not self._is_current():
                continue
            if await self._send(item):
                self.sent += 1

    def _close(self, reason: str | None) -> None:
        if reason is not None and not self._closed:
            self._log("analysis_live_closed", reason=reason, analyzed=None if self._pipeline is None else
                      self._pipeline.analyzed)
        self._closed = True
        self._cancel.set()
        self._inbox.put(_STOP)  # por si el hilo espera en la cola
        if self._sender is not None and not self._sender.done():
            self._sender.cancel()
