"""La pasada del fichero: el PC analiza entera la grabación subida (contrato de la capa C1, §2, «La pasada del
fichero»).

Tras un `complete` que cuadra (`upload.ok`), la sesión entra en la cola, y un solo hilo analiza `upload.lfz` con la
misma tubería que el directo, **de una en una** —la gráfica es una— y cediendo el paso al directo mientras haya alguno
(`Detector.live_idle`). Deja en la carpeta de la sesión:

- `analysis.jsonl`: los eventos, un JSON compacto por línea, con el `analyzer` el primero y el `progress` final el
  último (`protocol.md` §3.4). Los `progress` intermedios, como en el directo, uno por segundo como mucho, pero de
  **segundo de vídeo**: así el mismo fichero da siempre las mismas líneas.
- `analysis.ok`: que `analysis.jsonl` está entero, con el analizador, el SHA-256 de lo analizado (el de `upload.ok`) y
  cuándo. O que la pasada no pudo, y por qué: un fichero cuya cabecera no vale o del que no se decodifica nada no va a
  poder la próxima vez tampoco, y no se reintenta.

Los dos se escriben como los clips: `.part`, `fsync`, `os.replace`, y `analysis.ok` después del otro. **Lo que vale es
el SHA-256**: un análisis es de la subida cuyo SHA-256 lleva, y una subida nueva encima (otro `upload.ok`) lo deja sin
valor aunque sus ficheros sigan ahí; el `PUT` que empieza otra subida los borra y para la pasada que estuviera en curso.
Al arrancar, retoma las sesiones con `upload.ok` y sin un `analysis.ok` de ese SHA-256.

Un fallo del detector (la gráfica, un modelo) no es culpa del fichero: no se apunta en el disco, `GET …/analysis` dice
`failed` hasta que el servicio se reinicie, y al reiniciar se vuelve a intentar.

**Un análisis de otro analizador —otra versión del detector, u otras cifras— se vuelve a hacer** (22-10-2026, lo que
G863 dejó sin camino): al arrancar, las subidas cuyo `analysis.ok` no es del analizador de ahora entran en la cola
detrás de las que no tienen ninguno, y hasta que les toca `GET …/analysis` sirve el que hay, que la tableta ya aplicó;
al empezar la suya se quita su `analysis.ok`, así que mientras tanto dice `running`, y al acabar la tableta ve otro
analizador y vuelve a pasar la sesión. Es el camino por el que las grabaciones que la tableta conserva —ninguna sesión
de un detector sin calibrar es definitiva— se analizan otra vez con cada detector mejor.
"""

from __future__ import annotations

import json
import logging
import threading
import time
from collections.abc import Callable
from pathlib import Path
from typing import Any

from ..records import HeaderError, Lfz1Reader
from ..storage import ANALYSIS_FILE, ANALYSIS_OK_FILE, Storage, retry_sharing, utc_now, write_atomically
from . import Detector
from .pipeline import Event, Pipeline, Promise

logger = logging.getLogger("fuerza.detector")

_READ_BUFFER = 1024 * 1024
# Uno por segundo de vídeo, como en el directo uno por segundo de reloj (`protocol.md` §3.4).
PROGRESS_INTERVAL_SECONDS = 1.0


class AnalysisFailed(Exception):
    """El fichero no se puede analizar —la cabecera no vale, no es H.264, no se decodifica nada—: tampoco la próxima
    vez."""


class _Cancelled(Exception):
    pass


def analyze_upload(
    path: Path,
    detector: Detector,
    *,
    cancelled: Callable[[], bool] = lambda: False,
    on_progress: Callable[[int], None] = lambda _micros: None,
) -> tuple[list[Event], dict[str, object]]:
    """Los eventos de una grabación entera, con el `analyzer` el primero y el `progress` final el último, y lo que hay
    que apuntar de la pasada. Lanza `AnalysisFailed` si el fichero no se puede analizar."""
    with open(path, "rb", buffering=_READ_BUFFER) as stream:
        try:
            reader = Lfz1Reader(stream)
        except HeaderError as exc:
            raise AnalysisFailed(f"la cabecera no vale: {exc}") from None
        header = reader.header
        if header.codec != "h264":
            raise AnalysisFailed(f"el códec es {header.codec!r} y el detector solo lee h264")
        pipeline = Pipeline(header, detector.backend, detector.settings, detector.disc_settings)
        promise = Promise(PROGRESS_INTERVAL_SECONDS)
        events: list[Event] = [detector.analyzer()]
        frames = 0

        def take(found: list[Event]) -> None:
            events.extend(event for event in found if promise.admit(event))

        for record in reader:
            # El directo primero: mientras analiza alguno, esto espera (y mira cada poco si lo han cancelado).
            while not detector.live_idle.wait(0.5):
                if cancelled():
                    raise _Cancelled
            if cancelled():
                raise _Cancelled
            if record.is_frame:
                frames += 1
            take(pipeline.feed(record.kind, record.pts_micros, record.payload))
            progress = promise.due(pipeline.bound(), record.pts_micros / 1_000_000)
            if progress is not None:
                events.append(progress)
                on_progress(int(progress["analyzedUpToMicros"]))  # type: ignore[call-overload]
        take(pipeline.finish())
        if frames and not pipeline.decoded:
            raise AnalysisFailed(f"no se decodifica ninguno de sus {frames} fotogramas")
        final = promise.final(pipeline.last_frame_pts, 0.0)
        if final is not None:
            events.append(final)
        stats: dict[str, object] = {
            "frames": frames,
            "decoded": pipeline.decoded,
            "decodeErrors": pipeline.decode_errors,
            "analyzed": pipeline.analyzed,
            "withPerson": pipeline.with_person,
            "reps": sum(1 for event in events if event["type"] == "rep"),
            # Con la escala del disco de 20 kg, y por tanto con su recorrido en centímetros (la C2, segunda entrega).
            "scaledReps": sum(1 for event in events if event["type"] == "rep" and event["rangeOfMotionCm"] is not None),
            "loads": sum(1 for event in events if event["type"] == "load"),
            "refused": promise.refused,
            "tailBytesIgnored": reader.tail_bytes_ignored,
        }
        return events, stats


class FilePasses:
    """La cola de las pasadas del fichero y su único hilo. `server.py` la arranca con el servicio y la para con él."""

    def __init__(self, storage: Storage, detector: Detector) -> None:
        self._storage = storage
        self._detector = detector
        self._lock = threading.Lock()
        self._wake = threading.Condition(self._lock)
        self._queue: list[str] = []  # los ids, en orden de llegada, sin repetir
        self._running_key: str | None = None  # la sesión de la pasada en curso, por `Storage.key`
        self._run_cancel = threading.Event()  # el de la pasada en curso: una nueva, uno nuevo
        self._progress = 0
        self._failed: dict[str, tuple[str, str]] = {}  # clave → (SHA-256 de la subida, motivo): fallos del detector
        self._stopped = False
        self._thread: threading.Thread | None = None

    # ------------------------------------------------------------------------- desde el servicio

    def start(self) -> None:
        self._thread = threading.Thread(target=self._work, name="fuerza-pasada", daemon=True)
        self._thread.start()

    def stop(self) -> None:
        with self._wake:
            self._stopped = True
            self._wake.notify_all()

    def join(self, timeout: float) -> None:
        if self._thread is not None:
            self._thread.join(timeout)

    def enqueue(self, session_id: str) -> None:
        """A la cola, si no está ya. Aunque se esté analizando: la de ahora puede ser de la subida de antes, y si no lo
        es, la siguiente vuelta ve que ya está hecha y no hace nada."""
        key = Storage.key(session_id)
        with self._wake:
            self._failed.pop(key, None)
            if all(Storage.key(queued) != key for queued in self._queue):
                self._queue.append(session_id)
            self._wake.notify_all()

    def cancel(self, session_id: str) -> None:
        """La subida de esta sesión cambia o se borra: fuera de la cola, y la pasada en curso, si es suya, para."""
        key = Storage.key(session_id)
        with self._wake:
            self._queue = [queued for queued in self._queue if Storage.key(queued) != key]
            self._failed.pop(key, None)
            if self._running_key == key:
                self._run_cancel.set()

    def is_running(self, session_id: str) -> bool:
        with self._lock:
            return self._running_key == Storage.key(session_id)

    def _is_current(self, session_id: str, sha256: str) -> bool:
        """Si la subida con ese SHA-256 ya tiene su análisis, legible y **de este analizador**: con el mismo id y las
        mismas cifras. Uno de otro analizador vale para servirlo, no para dar la sesión por analizada."""
        if read_analysis(self._storage, session_id, sha256) is None:
            return False
        mark = read_mark(self._storage, session_id) or {}
        analyzer = mark.get("analyzer")
        return isinstance(analyzer, dict) and analyzer.get("id") == self._detector.id and (
            analyzer.get("thresholdsHash") == self._detector.thresholds_hash
        )

    def status(self, session_id: str) -> dict[str, object] | None:
        """La respuesta de `GET …/analysis` (`protocol.md` §2.5); None si no hay `upload.ok` (un 404). Lee del disco:
        `server.py` la llama en otro hilo."""
        upload = self._storage.verified_upload(session_id)
        if upload is None:
            return None
        done = read_analysis(self._storage, session_id, upload.sha256)
        if done is not None:
            return done
        key = Storage.key(session_id)
        with self._wake:
            if self._running_key == key:
                return {"state": "running", "analyzedUpToMicros": self._progress}
            failed = self._failed.get(key)
            if failed is not None and failed[0] == upload.sha256:
                return {"state": "failed", "reason": failed[1]}
            # En la cola, o tendría que estarlo (un `analysis.jsonl` que no se lee, por ejemplo): se vuelve a poner.
            if all(Storage.key(queued) != key for queued in self._queue):
                self._queue.append(session_id)
                self._wake.notify_all()
        return {"state": "queued"}

    # ------------------------------------------------------------------------- el hilo

    def _work(self) -> None:
        # Al arrancar: las que se quedaron sin analizar (el servicio se paró, o se subieron sin detector) y, detrás,
        # las que analizó otro analizador.
        pending = []
        stale = []
        for session_id in self._storage.session_ids():
            upload = self._storage.verified_upload(session_id)
            if upload is None or self._is_current(session_id, upload.sha256):
                continue
            (stale if read_mark(self._storage, session_id) is not None else pending).append(session_id)
        for session_id in pending + stale:
            self.enqueue(session_id)
        while True:
            with self._wake:
                while not self._queue and not self._stopped:
                    self._wake.wait()
                if self._stopped:
                    return
                session_id = self._queue.pop(0)
                self._running_key, self._progress = Storage.key(session_id), 0
                self._run_cancel = threading.Event()
            try:
                self._run(session_id, self._run_cancel)
            except Exception:
                logger.exception("sesión %s: la pasada del fichero falló", session_id)
            finally:
                with self._wake:
                    self._running_key = None

    def _run(self, session_id: str, cancel: threading.Event) -> None:
        storage = self._storage
        upload = storage.verified_upload(session_id)
        if upload is None or self._is_current(session_id, upload.sha256):
            return
        key = Storage.key(session_id)

        def cancelled() -> bool:
            return self._stopped or cancel.is_set()

        def progress(micros: int) -> None:
            self._progress = micros

        started = time.monotonic()
        previous = read_mark(storage, session_id)
        if previous is not None:
            # De otro analizador: fuera su marca, para que mientras tanto `GET …/analysis` diga `running` y nadie lea
            # el `analysis.jsonl` nuevo con la marca vieja.
            retry_sharing(lambda: (storage.session_dir(session_id) / ANALYSIS_OK_FILE).unlink(missing_ok=True))
            storage.log(session_id, "analysis_restarted", sha256=upload.sha256, id=self._detector.id,
                        previous=previous.get("analyzer"))
        storage.log(session_id, "analysis_started", sha256=upload.sha256, id=self._detector.id)
        try:
            events, stats = analyze_upload(upload.path, self._detector, cancelled=cancelled, on_progress=progress)
        except _Cancelled:
            storage.log(session_id, "analysis_cancelled", sha256=upload.sha256)
            return
        except AnalysisFailed as exc:
            self._finish(session_id, upload.sha256, cancelled, failed=str(exc))
            return
        except Exception as exc:
            logger.exception("sesión %s: el detector falló en la pasada del fichero", session_id)
            reason = f"el detector falló: {exc!r}"
            with self._wake:
                self._failed[key] = (upload.sha256, reason)
            storage.log(session_id, "analysis_error", sha256=upload.sha256, error=reason)
            return
        self._finish(session_id, upload.sha256, cancelled, events=events,
                     stats={**stats, "seconds": round(time.monotonic() - started, 1)})

    def _finish(
        self,
        session_id: str,
        sha256: str,
        cancelled: Callable[[], bool],
        *,
        events: list[Event] | None = None,
        stats: dict[str, object] | None = None,
        failed: str | None = None,
    ) -> None:
        """Escribe el resultado, si la subida sigue siendo la que se analizó."""
        storage = self._storage
        current = storage.verified_upload(session_id)
        if cancelled() or current is None or current.sha256 != sha256:
            storage.log(session_id, "analysis_discarded", sha256=sha256)
            return
        analyzer = self._detector.analyzer()
        mark: dict[str, object] = {
            "state": "failed" if failed is not None else "done",
            "analyzer": {"id": analyzer["id"], "thresholdsHash": analyzer["thresholdsHash"]},
            "sha256": sha256,
            "at": utc_now(),
        }
        directory = storage.session_dir(session_id)
        if failed is not None:
            mark["reason"] = failed
        else:
            assert events is not None
            lines = "".join(json.dumps(event, separators=(",", ":"), ensure_ascii=False) + "\n" for event in events)
            write_atomically(directory / ANALYSIS_FILE, lines.encode("utf-8"))
        write_atomically(directory / ANALYSIS_OK_FILE, json.dumps(mark, ensure_ascii=False).encode("utf-8"))
        if failed is not None:
            storage.log(session_id, "analysis_failed", sha256=sha256, reason=failed)
        else:
            storage.log(session_id, "analysis_done", sha256=sha256, **(stats or {}))


def read_mark(storage: Storage, session_id: str) -> dict[str, Any] | None:
    """El `analysis.ok` de la sesión tal cual, o None si no lo hay o no es un objeto JSON."""
    try:
        mark: Any = json.loads(retry_sharing((storage.session_dir(session_id) / ANALYSIS_OK_FILE).read_bytes))
    except (FileNotFoundError, ValueError):
        return None
    return mark if isinstance(mark, dict) else None


def read_analysis(storage: Storage, session_id: str, sha256: str) -> dict[str, object] | None:
    """El análisis terminado de la subida con ese SHA-256, como lo contesta `GET …/analysis`: `done` con el analizador
    y los eventos (sin la línea del `analyzer`, que va arriba), o `failed` con el motivo. None si no lo hay, si es de
    otra subida o si no se lee entero. Sea del analizador que sea: si es de otro, la cola lo repetirá."""
    directory = storage.session_dir(session_id)
    mark = read_mark(storage, session_id)
    if mark is None or mark.get("sha256") != sha256:
        return None
    if mark.get("state") == "failed" and isinstance(mark.get("reason"), str):
        return {"state": "failed", "reason": mark["reason"]}
    if mark.get("state") != "done":
        return None
    try:
        lines = retry_sharing(lambda: (directory / ANALYSIS_FILE).read_text(encoding="utf-8")).split("\n")
        events = [json.loads(line) for line in lines if line]
    except (FileNotFoundError, ValueError):
        return None
    if not events or not isinstance(events[0], dict) or events[0].get("type") != "analyzer":
        return None
    first = events[0]
    return {
        "state": "done",
        "analyzer": {"id": first["id"], "thresholdsHash": first["thresholdsHash"]},
        "events": events[1:],
    }
