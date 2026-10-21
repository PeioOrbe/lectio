"""La aplicación aiohttp del servicio (contrato §5.3; `protocol.md` §2 y §3).

`hello`, el directo por WebSocket, la subida de la grabación entera y, desde la capa E (G822), los clips de cada serie
y el borrado de la grabación cuando la tableta ya los tiene. Cada petición pasa primero por la red (403), después por
el token (401, menos `hello`) y después por el id de sesión (400).

Lo que las opciones de fábrica de aiohttp romperían, y por eso se cambian (contrato §5.3):
- `max_msg_size` a 9 MiB: con 4 MiB, un fotograma clave grande cerraría el directo con 1009.
- `compress=False`: el H.264 no se comprime, y desinflarlo solo gastaría CPU en los dos lados.
- Los `PUT` se leen en flujo de `request.content` a disco y nunca con `request.read()`, que con el
  `client_max_size` de fábrica (1 MiB) daría 413 y además metería en memoria trozos de 64 MiB.
- El `fsync` y el SHA-256 de `complete` van en otro hilo (`asyncio.to_thread`): llevar al disco y leer gigas no puede
  parar el bucle. El corte de los clips, también (`clips.py`): el directo de otra sesión sigue contestando sus ping
  mientras tanto.

Las escrituras al disco del directo y de la subida, en cambio, se hacen en el propio bucle: son de un registro
(≤ 8 MiB) o de lo que aiohttp tenga en su búfer (decenas de KiB), van a la caché del sistema y tardan poco
(milisegundos con el registro más grande). Así el orden de lo escrito es el de llegada sin más, y una cancelación no
puede dejar una escritura a medias en otro hilo con el cerrojo de la sesión ya suelto.

Un cerrojo por sesión lo comparten la subida, el corte de los clips y el borrado de la grabación: ninguno de los
tres ve a medias lo que hace otro.

**El análisis** (capa C1, `detector/`). Cada conexión del directo tiene su analizador, que se engancha en cinco
sitios —la cabecera aceptada, cada registro escrito, el `gap`, el `stop` y el final de la conexión— y manda a la tableta
los eventos de `protocol.md` §3.4. Es el del detector (`detector/live.py`) si este PC analiza, y con `serve --replay`,
el del modo de prueba (`replay.py`), que reproduce un guion; la interfaz es la misma (`ConnectionAnalysis`). Sin ninguno
de los dos —sin modelos o sin gráfica—, el directo es el de siempre y no manda eventos. Tras un `complete` que cuadra,
la pasada del fichero (`detector/filepass.py`) analiza `upload.lfz` en segundo plano, y `GET …/analysis` dice cómo va
(§2.5). El modo de prueba no hace pasada del fichero: nunca recibe subidas (G835), y contesta `unavailable`.

Lo que **no** hace: juntar los `live-<k>.lfz` de una sesión; y no borra nada que la tableta no pida, ni nunca un clip.
El `hello` del modo de prueba lo dice (`"replay": true`), para que la tableta no le suba ni le ordene nada; si se le
piden clips, los corta igual, de lo que recibió.
"""

from __future__ import annotations

import asyncio
import hashlib
import itertools
import json
import logging
import os
import re
from collections.abc import Awaitable, Callable
from pathlib import Path
from typing import BinaryIO, Protocol

from aiohttp import WSCloseCode, WSMsgType, hdrs, web

from . import PROTOCOL, SERVICE, __version__
from .auth import check_bearer
from .clips import ClipRequest, ClipsUnavailable, NoRecording, cut_clips, parse_requests
from .config import MAX_WS_MESSAGE, Config
from .netcheck import is_allowed
from .detector import Detector
from .detector.filepass import FilePasses
from .detector.live import LiveAnalysis, LiveSession
from .records import HeaderError, Lfz1Header, RecordError, RecordInfo, decode_header_message, decode_record_message
from .replay import Replay, Script
from .storage import UPLOAD_FILE, Storage, is_valid_session_id

logger = logging.getLogger("fuerza.server")

HELLO_PATH = "/v1/hello"
OFFSET = re.compile(r"[0-9]+")
SHA256_HEX = re.compile(r"[0-9a-fA-F]{64}")
EMPTY_SHA256 = hashlib.sha256(b"").hexdigest()

# Los cierres del directo tras un error (protocol.md §3.4). Lo que cuenta es el mensaje de error; el código solo
# informa, y la razón del cierre repite el código del error.
CLOSE_BAD_DATA = WSCloseCode.POLICY_VIOLATION  # 1008: bad_header, bad_record
CLOSE_STORAGE = WSCloseCode.INTERNAL_ERROR  # 1011
CLOSE_REPLACED = WSCloseCode.GOING_AWAY  # 1001

# El número de cada conexión del directo en log.jsonl: el proceso y un contador, sin nada al azar.
_connection_numbers = itertools.count(1)

Handler = Callable[[web.Request], Awaitable[web.StreamResponse]]
Send = Callable[[dict[str, object]], Awaitable[bool]]

# 🟦 Lo que espera `DELETE …/recording` a que la pasada del fichero de esa sesión suelte `upload.lfz`: en Windows, un
# fichero abierto no se puede borrar. Para entre fotograma y fotograma, así que basta con poco.
CANCEL_WAIT_SECONDS = 10.0


class ConnectionAnalysis(Protocol):
    """El analizador de una conexión del directo: el del detector (`LiveAnalysis`) o el del modo de prueba
    (`ReplayConnection`). Manda sus eventos con el `send` que se le dio al crearlo."""

    async def on_header(self, header: Lfz1Header) -> None: ...

    async def on_record(self, info: RecordInfo, data: bytes) -> None: ...

    def on_gap(self, message: dict[str, object]) -> None: ...

    async def on_stop(self) -> None: ...

    def on_close(self) -> None: ...


class ServiceState:
    """Lo que vive mientras el servicio está arrancado: las conexiones del directo, los cerrojos de las sesiones y, si
    este PC analiza, el detector y su pasada del fichero."""

    def __init__(self, config: Config, script: Script | None = None, detector: Detector | None = None) -> None:
        self.config = config
        self.storage = Storage(config.home)
        self.live: dict[str, LiveConnection] = {}
        self._session_locks: dict[str, asyncio.Lock] = {}
        self._background: set[asyncio.Task[None]] = set()
        # El modo de prueba, con su cursor por sesión; sin guion, nada.
        self.replay = Replay(script, config.clock, config.progress_interval) if script is not None else None
        # El detector: nunca con el modo de prueba, que no mide nada y no recibe subidas.
        self.detector = detector if script is None else None
        self.passes = FilePasses(self.storage, self.detector) if self.detector is not None else None
        self._live_sessions: dict[str, LiveSession] = {}  # la promesa de cada sesión del directo, por `Storage.key`

    def connection_analysis(
        self, session_id: str, send: Send, log: Callable[..., None], is_current: Callable[[], bool]
    ) -> ConnectionAnalysis | None:
        """El analizador de una conexión del directo; None si este PC no analiza ni es el modo de prueba."""
        key = self.storage.key(session_id)
        if self.replay is not None:
            return self.replay.connection(key, send=send, log=log, is_current=is_current)
        if self.detector is None:
            return None
        session = self._live_sessions.get(key)
        if session is None:
            session = self._live_sessions[key] = LiveSession(self.config.progress_interval)
        return LiveAnalysis(self.detector, session, send, log, is_current, self.config.clock)

    def session_lock(self, session_id: str) -> asyncio.Lock:
        """Un cerrojo por sesión, que comparten la subida, el corte de los clips y el borrado de la grabación: una
        petición de esas a la vez (`protocol.md` §2.3 y §2.4)."""
        key = self.storage.key(session_id)
        lock = self._session_locks.get(key)
        if lock is None:
            lock = self._session_locks[key] = asyncio.Lock()
        return lock

    def spawn(self, coroutine: Awaitable[None]) -> asyncio.Task[None]:
        # Una tarea sin referencia la puede recoger el recolector a medias: se guarda hasta que acaba.
        task = asyncio.ensure_future(coroutine)
        self._background.add(task)
        task.add_done_callback(self._background.discard)
        return task

    async def wait_background(self) -> None:
        if self._background:
            await asyncio.gather(*self._background, return_exceptions=True)


STATE = web.AppKey("state", ServiceState)


def create_app(config: Config, script: Script | None = None, detector: Detector | None = None) -> web.Application:
    """El servicio; con `script`, el modo de prueba que lo reproduce en cada sesión del directo (`replay.py`); con
    `detector` (y sin `script`), el que analiza el directo y cada grabación subida (`detector/`)."""
    app = web.Application(middlewares=[_network_middleware, _auth_middleware, _json_errors_middleware])
    app[STATE] = ServiceState(config, script, detector)
    app.router.add_get(HELLO_PATH, _hello)
    app.router.add_get("/v1/sessions/{id}/live", _live)
    app.router.add_get("/v1/sessions/{id}/upload", _upload_status)
    app.router.add_put("/v1/sessions/{id}/upload", _upload_put)
    app.router.add_post("/v1/sessions/{id}/upload/complete", _upload_complete)
    app.router.add_post("/v1/sessions/{id}/clips", _clips_post)
    app.router.add_get("/v1/sessions/{id}/clips/{name}", _clip_get)
    app.router.add_delete("/v1/sessions/{id}/recording", _recording_delete)
    app.router.add_get("/v1/sessions/{id}/analysis", _analysis_get)
    app.on_startup.append(_on_startup)
    app.on_shutdown.append(_on_shutdown)
    app.on_cleanup.append(_on_cleanup)
    return app


# --------------------------------------------------------------------------------------------- lo común


def _error(exception: type[web.HTTPException], code: str, **extra: object) -> web.HTTPException:
    return exception(text=json.dumps({"error": code, **extra}), content_type="application/json")


@web.middleware
async def _network_middleware(request: web.Request, handler: Handler) -> web.StreamResponse:
    """403 a quien no venga de una red admitida, sin mirar ni el token ni la ruta (contrato §5.6).

    La respuesta cierra la conexión (`Connection: close`). aiohttp todavía descarta el cuerpo que ya viniera en
    camino, como mucho 10 s, para que el 403 llegue entero; pero nadie lo lee.
    """
    transport = request.transport
    peer = transport.get_extra_info("peername") if transport is not None else None
    address = peer[0] if isinstance(peer, (tuple, list)) and peer else None
    if not is_allowed(address, request.app[STATE].config.networks):
        logger.warning("rechazada una petición de %s: no es de una red admitida (LECTIO_FUERZA_ALLOW)", address)
        response = web.json_response({"error": "forbidden"}, status=403)
        response.force_close()
        return response
    return await handler(request)


@web.middleware
async def _auth_middleware(request: web.Request, handler: Handler) -> web.StreamResponse:
    """401 sin `Authorization: Bearer <token>` válido; `hello` es la única ruta pública (`protocol.md` §2.1)."""
    if request.path != HELLO_PATH:
        token = request.app[STATE].config.token
        if not check_bearer(request.headers.get(hdrs.AUTHORIZATION), token):
            return web.json_response(
                {"error": "unauthorized"},
                status=401,
                headers={hdrs.WWW_AUTHENTICATE: 'Bearer realm="lectio-fuerza"'},
            )
    return await handler(request)


@web.middleware
async def _json_errors_middleware(request: web.Request, handler: Handler) -> web.StreamResponse:
    """El 404 y el 405 de aiohttp, en JSON como todos los demás errores."""
    try:
        return await handler(request)
    except web.HTTPNotFound:
        return web.json_response({"error": "not_found"}, status=404)
    except web.HTTPMethodNotAllowed as exc:
        return web.json_response(
            {"error": "method_not_allowed"}, status=405, headers={hdrs.ALLOW: exc.headers.get(hdrs.ALLOW, "")}
        )


def _session_id(request: web.Request) -> str:
    session_id = request.match_info["id"]
    if not is_valid_session_id(session_id):
        raise _error(web.HTTPBadRequest, "bad_session_id")
    return session_id


def _storage_error(state: ServiceState, session_id: str, action: str, exc: OSError) -> web.Response:
    detail = exc.strerror or str(exc)
    logger.error("sesión %s, %s: no se pudo usar el disco: %s", session_id, action, exc)
    state.storage.log(session_id, "storage_error", action=action, error=detail)
    response = web.json_response({"error": "storage", "message": f"{action}: {detail}"}, status=500)
    # El cuerpo de la petición puede no haberse leído entero: la conexión no se puede reutilizar.
    response.force_close()
    return response


async def _hello(request: web.Request) -> web.Response:
    """Público: dice si es el servicio de Lectio, de qué protocolo, si el token que trae vale y, con `--replay`, que
    es el modo de prueba (§2.2).

    `"replay": true` es lo único que distingue el PC de pega del de verdad: por la red y por el token no basta, porque
    por el cable (`adb reverse`) la tableta llega a su `127.0.0.1` y se empareja con él a propósito, para probar. Con
    él la tableta graba con directo, pero no le sube ni le pide clips ni le borra nada: lo que guarda no es de las
    sesiones del usuario. El de verdad no lo lleva, y quien lo lee toma `false` si falta: así entró sin cambiar
    `protocol`.
    """
    state = request.app[STATE]
    authorized = check_bearer(request.headers.get(hdrs.AUTHORIZATION), state.config.token)
    body: dict[str, object] = {
        "service": SERVICE, "protocol": PROTOCOL, "version": __version__, "authorized": authorized
    }
    if state.replay is not None:
        body["replay"] = True
    return web.json_response(body)


async def _on_startup(app: web.Application) -> None:
    """La pasada del fichero arranca con el servicio, y retoma las subidas que se quedaron sin analizar."""
    passes = app[STATE].passes
    if passes is not None:
        passes.start()


async def _on_cleanup(app: web.Application) -> None:
    """La pasada del fichero para entre un fotograma y el siguiente: lo que tuviera a medias no se escribe."""
    passes = app[STATE].passes
    if passes is not None:
        passes.stop()
        await asyncio.to_thread(passes.join, CANCEL_WAIT_SECONDS)


async def _on_shutdown(app: web.Application) -> None:
    """Al parar el servicio, cierra el directo con 1001: cada conexión cierra su fichero y lo apunta."""
    state = app[STATE]
    connections = list(state.live.values())
    for connection in connections:
        connection.end = connection.end or "shutdown"
    await asyncio.gather(
        *(c.ws.close(code=WSCloseCode.GOING_AWAY, message=b"shutdown") for c in connections),
        return_exceptions=True,
    )
    await state.wait_background()


# --------------------------------------------------------------------------------------------- la subida


async def _upload_status(request: web.Request) -> web.Response:
    """`GET …/upload`: lo que tiene, sin cerrojo (§2.3). Mientras otro `PUT` escribe, el número solo puede crecer,
    y quien lo use para mandar desde ahí recibirá un 409 si se queda corto."""
    session_id = _session_id(request)
    state = request.app[STATE]
    try:
        received = state.storage.upload_size(session_id)
    except OSError as exc:
        return _storage_error(state, session_id, "leer el tamaño de upload.lfz", exc)
    return web.json_response({"received": received})


def _offset(request: web.Request) -> int:
    raw = request.query.get("offset")
    # Solo dígitos ASCII: `int()` aceptaría «+5», « 5» o dígitos de otros alfabetos.
    if raw is None or OFFSET.fullmatch(raw) is None:
        raise _error(web.HTTPBadRequest, "bad_offset")
    return int(raw)


async def _upload_put(request: web.Request) -> web.StreamResponse:
    """`PUT …/upload?offset=N`: añade el cuerpo al final si `N` es lo que hay; si no, 409 sin escribir (§2.3)."""
    session_id = _session_id(request)
    offset = _offset(request)
    state = request.app[STATE]
    async with state.session_lock(session_id):
        try:
            received = state.storage.upload_size(session_id)
        except OSError as exc:
            return _storage_error(state, session_id, "leer el tamaño de upload.lfz", exc)
        if offset != received:
            state.storage.log(session_id, "upload_conflict", offset=offset, received=received)
            return web.json_response({"received": received}, status=409)
        # upload.lfz va a cambiar: deja de ser la grabación entera que dijo el último `complete` (§2.3), los clips ya
        # no salen de ahí hasta otro `complete` que cuadre (§2.4), y su análisis ya no es de nada (§2.5).
        try:
            state.storage.clear_upload_ok(session_id)
            _forget_analysis(state, session_id)
        except OSError as exc:
            return _storage_error(state, session_id, "quitar upload.ok", exc)
        return await _append_body(request, state, session_id, offset)


async def _append_body(
    request: web.Request, state: ServiceState, session_id: str, offset: int
) -> web.StreamResponse:
    """Escribe el cuerpo según llega. Si se corta a medias, lo que llegó se queda y cuenta (§2.3).

    Cómo se corta depende de aiohttp: con `run_app` (`handler_cancellation=False`), leer lanza
    `ConnectionResetError`; en sus servidores de prueba, la tarea se cancela. Las dos cosas se apuntan.
    """
    storage = state.storage
    written = 0
    ended = "cancelled"  # lo que queda apuntado si la tarea se cancela a medias
    failure: OSError | None = None
    try:
        try:
            with open(storage.ensure_session_dir(session_id) / UPLOAD_FILE, "ab") as file:
                while True:
                    try:
                        async with asyncio.timeout(state.config.body_idle_timeout):
                            chunk = await request.content.readany()
                    except TimeoutError:
                        ended = "timeout"
                        break
                    except Exception as exc:  # la tableta se fue, o el cuerpo no es HTTP válido: lo leído vale
                        ended = f"cut: {exc!r}"
                        break
                    if not chunk:
                        ended = "complete"
                        break
                    file.write(chunk)
                    written += len(chunk)
        except OSError as exc:
            ended = "storage"
            failure = exc
    finally:
        received = _upload_size_or_none(storage, session_id)
        storage.log(session_id, "upload_put", offset=offset, bytes=written, received=received, ended=ended)
    if failure is not None:
        return _storage_error(state, session_id, "escribir upload.lfz", failure)
    if ended == "complete":
        return web.json_response({"received": received})
    if ended == "timeout":
        # El resto del cuerpo no va a llegar: se dice cuánto hay y se cierra ya, sin esperarlo.
        return await _respond_and_close(
            request, web.json_response({"error": "body_timeout", "received": received}, status=408)
        )
    # La tableta se fue: nadie leerá esto, y no importa, el siguiente `GET` dirá lo mismo.
    response = web.json_response({"error": "incomplete_body", "received": received}, status=400)
    response.force_close()
    return response


def _upload_size_or_none(storage: Storage, session_id: str) -> int | None:
    try:
        return storage.upload_size(session_id)
    except OSError:
        return None


async def _respond_and_close(request: web.Request, response: web.StreamResponse) -> web.StreamResponse:
    """Manda la respuesta entera y cierra la conexión sin leer lo que falte del cuerpo.

    Con solo `force_close()`, aiohttp seguiría esperando hasta 10 s el resto del cuerpo antes de cerrar.
    """
    try:
        await response.prepare(request)
        await response.write_eof()
    except ConnectionError:
        pass  # la tableta se fue a la vez: no hay a quién contestar
    request.protocol.force_close()
    return response


async def _complete_body(request: web.Request) -> tuple[int, str]:
    try:
        body = await request.json()
    except (ValueError, web.HTTPRequestEntityTooLarge):
        raise _error(web.HTTPBadRequest, "bad_request") from None
    if not isinstance(body, dict):
        raise _error(web.HTTPBadRequest, "bad_request")
    size = body.get("bytes")
    digest = body.get("sha256")
    if type(size) is not int or size < 0 or not isinstance(digest, str) or SHA256_HEX.fullmatch(digest) is None:
        raise _error(web.HTTPBadRequest, "bad_request")
    return size, digest.lower()


def _synced_size_and_sha256(path: Path) -> tuple[int, str]:
    """Lleva `upload.lfz` al disco de verdad y da su tamaño y su SHA-256; los de cero bytes si no existe. Corre en otro
    hilo.

    El `fsync` va antes que nada: lo que `complete` certifica —y con él `upload.ok`, del que salen los clips, y el
    `DONE` de la tableta, que deja borrar su copia— tiene que estar en el disco y no solo en la caché del sistema,
    como el ack final del directo (`_finish_file`). Sin él, un PC que se apaga de golpe tras el 200 puede volver con
    `upload.lfz` de su tamaño y con ceros al final. Se abre para escribir porque en Windows `fsync`
    (`FlushFileBuffers`) lo pide; no se escribe nada.
    """
    try:
        with open(path, "r+b") as file:
            os.fsync(file.fileno())
            size = os.fstat(file.fileno()).st_size
            return size, hashlib.file_digest(file, "sha256").hexdigest()
    except FileNotFoundError:
        return 0, EMPTY_SHA256


def _truncate(path: Path) -> None:
    try:
        with open(path, "r+b") as file:
            file.truncate(0)
    except FileNotFoundError:
        pass


async def _upload_complete(request: web.Request) -> web.Response:
    """`POST …/upload/complete`: 200 si tamaño y SHA-256 cuadran, y lo apunta en `upload.ok`; si no, quita `upload.ok`,
    trunca a 0 y 422 (§2.3, G804). Con `upload.ok`, los clips salen de `upload.lfz` (§2.4). `upload.lfz` va al disco
    antes de calcular nada, y `upload.ok` después: lo que dice la marca está en el disco antes que ella."""
    session_id = _session_id(request)
    expected_size, expected_sha = await _complete_body(request)
    state = request.app[STATE]
    storage = state.storage
    async with state.session_lock(session_id):
        path = storage.upload_path(session_id)
        try:
            size, digest = await asyncio.to_thread(_synced_size_and_sha256, path)
        except OSError as exc:
            return _storage_error(state, session_id, "leer upload.lfz", exc)
        if size == expected_size and digest == expected_sha:
            try:
                await asyncio.to_thread(storage.mark_upload_ok, session_id, size, digest)
            except OSError as exc:
                return _storage_error(state, session_id, "apuntar upload.ok", exc)
            storage.log(session_id, "upload_complete", bytes=size, sha256=digest)
            if state.passes is not None:
                state.passes.enqueue(session_id)  # la pasada del fichero, en segundo plano (§2.5)
            return web.json_response({"ok": True})
        try:
            storage.clear_upload_ok(session_id)
            _forget_analysis(state, session_id)
            _truncate(path)
        except OSError as exc:
            return _storage_error(state, session_id, "truncar upload.lfz", exc)
        storage.log(
            session_id,
            "upload_mismatch",
            expected={"bytes": expected_size, "sha256": expected_sha},
            actual={"bytes": size, "sha256": digest},
            received=0,
        )
        return web.json_response({"error": "mismatch", "received": 0}, status=422)


# --------------------------------------------------------------------------------------------- los clips (capa E)


async def _clips_body(request: web.Request) -> list[ClipRequest]:
    try:
        body = await request.json()
    except (ValueError, web.HTTPRequestEntityTooLarge):
        raise _error(web.HTTPBadRequest, "bad_request") from None
    try:
        return parse_requests(body)
    except ValueError:
        raise _error(web.HTTPBadRequest, "bad_request") from None


async def _clips_post(request: web.Request) -> web.Response:
    """`POST …/clips`: un clip por serie, cortado de la mejor copia de la grabación que tenga el PC (§2.4, G822).

    El corte va en otro hilo y con el cerrojo de la sesión: mientras dura, la subida y el borrado de esta sesión
    esperan, y lo demás sigue.
    """
    session_id = _session_id(request)
    clip_requests = await _clips_body(request)
    state = request.app[STATE]
    storage = state.storage
    async with state.session_lock(session_id):
        try:
            report = await asyncio.to_thread(cut_clips, storage, session_id, clip_requests)
        except NoRecording:
            return web.json_response({"error": "no_recording"}, status=404)
        except ClipsUnavailable as exc:
            logger.error("sesión %s: no se cortan clips: %s", session_id, exc)
            storage.log(session_id, "clips_unavailable", error=str(exc))
            return web.json_response({"error": "clips_unavailable", "message": str(exc)}, status=500)
        except OSError as exc:
            return _storage_error(state, session_id, "cortar los clips", exc)
    storage.log(session_id, "clips", **report.to_log())
    return web.json_response(report.to_json())


async def _clip_get(request: web.Request) -> web.StreamResponse:
    """`GET …/clips/{name}`: el MP4 de un clip, en flujo desde el disco (§2.4).

    Sin cerrojo: un clip aparece entero o no aparece (`os.replace`), y verlo no tiene que esperar a que se corte otro.
    """
    session_id = _session_id(request)
    path = request.app[STATE].storage.clip_path(session_id, request.match_info["name"])
    if path is None:
        raise _error(web.HTTPBadRequest, "bad_request")
    if not path.is_file():
        return web.json_response({"error": "not_found"}, status=404)
    return web.FileResponse(path, headers={hdrs.CONTENT_TYPE: "video/mp4"})


async def _recording_delete(request: web.Request) -> web.Response:
    """`DELETE …/recording`: borra la grabación de la sesión —sus `live-<k>.lfz`, `upload.lfz` y `upload.ok`— y deja
    los clips y `log.jsonl` (§2.4). La tableta lo pide cuando el registro es definitivo y ya tiene todos sus clips.

    Si un fichero no se puede borrar, 500 `storage`: lo borrado, borrado está, y la próxima vez sigue con lo que quede.
    """
    session_id = _session_id(request)
    state = request.app[STATE]
    storage = state.storage
    deleted: list[str] = []
    async with state.session_lock(session_id):
        await _stop_pass(state, session_id)
        try:
            for path in storage.recording_files(session_id):
                try:
                    path.unlink()
                except FileNotFoundError:
                    continue
                deleted.append(path.name)
        except OSError as exc:
            if deleted:
                storage.log(session_id, "recording_deleted", files=deleted, complete=False)
            return _storage_error(state, session_id, "borrar la grabación", exc)
    # Sin nada que borrar no se apunta nada: preguntar por una sesión que no hay no le crea carpeta.
    if deleted:
        storage.log(session_id, "recording_deleted", files=deleted, complete=True)
    return web.json_response({"deleted": len(deleted)})


# --------------------------------------------------------------------------------------------- el análisis (capa C1)


async def _analysis_get(request: web.Request) -> web.Response:
    """`GET …/analysis`: cómo va la pasada del fichero de la sesión (§2.5).

    `unavailable` si este PC no analiza —sin modelos, sin gráfica, o el modo de prueba—, antes de mirar nada; si no,
    `404 no_recording` sin `upload.ok`, y si no, `done` (con el analizador y los eventos), `running`, `queued` o
    `failed`. Sin cerrojo: lo terminado aparece entero o no aparece, y leerlo no tiene que esperar a una subida.
    """
    session_id = _session_id(request)
    state = request.app[STATE]
    if state.passes is None:
        return web.json_response({"state": "unavailable"})
    try:
        body = await asyncio.to_thread(state.passes.status, session_id)
    except OSError as exc:
        return _storage_error(state, session_id, "leer el análisis", exc)
    if body is None:
        return web.json_response({"error": "no_recording"}, status=404)
    return web.json_response(body)


def _forget_analysis(state: ServiceState, session_id: str) -> None:
    """La subida de la sesión cambia: su análisis ya no vale, y la pasada que estuviera en curso sobre ella para."""
    if state.passes is not None:
        state.passes.cancel(session_id)
    state.storage.clear_analysis(session_id)


async def _stop_pass(state: ServiceState, session_id: str) -> None:
    """Antes de borrar la grabación: la pasada del fichero de esta sesión, fuera de la cola y parada. En Windows no se
    borra un fichero abierto, y la pasada tiene `upload.lfz` abierto mientras lo lee."""
    passes = state.passes
    if passes is None:
        return
    passes.cancel(session_id)
    loop = asyncio.get_running_loop()  # el reloj del bucle, no el de los ack: los tests paran ese
    deadline = loop.time() + CANCEL_WAIT_SECONDS
    while passes.is_running(session_id) and loop.time() < deadline:
        await asyncio.sleep(0.05)


# --------------------------------------------------------------------------------------------- el directo


async def _live(request: web.Request) -> web.StreamResponse:
    """`GET …/live`: el WebSocket de una sesión en directo (`protocol.md` §3)."""
    session_id = _session_id(request)
    state = request.app[STATE]
    ws = web.WebSocketResponse(max_msg_size=MAX_WS_MESSAGE, compress=False, heartbeat=state.config.heartbeat)
    if not ws.can_prepare(request):
        raise _error(web.HTTPBadRequest, "not_websocket")
    await ws.prepare(request)
    connection = LiveConnection(state, session_id, ws, peer=request.remote)
    key = state.storage.key(session_id)
    previous = state.live.get(key)
    state.live[key] = connection
    if previous is not None:
        previous.replace()
    try:
        await connection.run()
    finally:
        if state.live.get(key) is connection:
            del state.live[key]
    return ws


class LiveConnection:
    """Una conexión del directo: escribe la cabecera y cada registro tal cual en su `live-<k>.lfz`.

    Lleva el SHA-256 en curso de lo escrito, así que el ack final sale en cuanto llega `stop`, sin releer el fichero
    (la tableta lo espera 10 s, contrato §4.3).
    """

    # Cuántos `type` desconocidos distintos se apuntan por conexión: los demás solo se cuentan.
    MAX_IGNORED_LOGGED = 10

    def __init__(self, state: ServiceState, session_id: str, ws: web.WebSocketResponse, peer: str | None) -> None:
        self._state = state
        self._config = state.config
        self._storage = state.storage
        self.session_id = session_id
        self.ws = ws
        self.peer = peer
        # Para separar en log.jsonl las líneas de dos conexiones que se solapan (la vieja y la que la sustituye).
        self.connection_id = f"{os.getpid()}-{next(_connection_numbers)}"
        self.file_name: str | None = None
        self._file: BinaryIO | None = None
        self._sha = hashlib.sha256()
        self.records = 0
        self.bytes = 0
        self.last_pts: int | None = None
        self.gaps = 0
        self.ignored = 0
        self._ignored_types: set[str] = set()
        self._last_ack_at = 0.0
        # Por qué acabó: stop, disconnect, replaced, bad_header, bad_record, storage, error, shutdown, internal_error.
        self.end: str | None = None
        self._closer: asyncio.Task[None] | None = None
        # El analizador de esta conexión: el del detector o el del modo de prueba; None si este PC no analiza. Manda
        # solo por la conexión vigente de la sesión: la que otra sustituyó puede seguir leyendo lo que venía en camino,
        # y por ella ya no se manda nada.
        key = state.storage.key(session_id)
        self._analysis = state.connection_analysis(
            session_id, send=self._send, log=self._log, is_current=lambda: state.live.get(key) is self
        )

    # ------------------------------------------------------------------------- el bucle

    async def run(self) -> None:
        self._log("live_connected", peer=self.peer)
        try:
            async for message in self.ws:
                if message.type is WSMsgType.BINARY:
                    if not await self._on_binary(message.data):
                        break
                elif message.type is WSMsgType.TEXT:
                    if await self._on_text(message.data):
                        break
                elif message.type is WSMsgType.ERROR:
                    # aiohttp ya cerró: un mensaje de más de 9 MiB (1009) o un marco roto. El código que mandó va
                    # aquí: el de `close_code` es el del final del cierre, y si el otro lado no lo completa es 1006.
                    self.end = self.end or "error"
                    self._log("live_ws_error", error=repr(message.data), code=getattr(message.data, "code", None))
                    break
        except Exception:
            # Un defecto del servicio: que se apunte y se cierre, sin `error` (no es ninguno de los cuatro códigos
            # y no debe impedir que la tableta reconecte).
            logger.exception("sesión %s, conexión %s: fallo inesperado", self.session_id, self.connection_id)
            self.end = "internal_error"
            await self._close(WSCloseCode.INTERNAL_ERROR, "internal_error")
        finally:
            self._close_file()
            if self._analysis is not None:
                self._analysis.on_close()
            # Un ping sin respuesta o una conexión rota no siempre llegan como mensaje ERROR: a veces el bucle solo
            # ve que se cerró, y lo que pasó queda en `exception()`.
            failure = self.ws.exception()
            if self.end is None and failure is not None:
                self.end = "error"
            self._log(
                "live_closed",
                reason=self.end or "disconnect",
                error=repr(failure) if failure is not None else None,
                closeCode=self.ws.close_code,
                records=self.records,
                bytes=self.bytes,
                lastPtsMicros=self.last_pts,
                sha256=self._sha.hexdigest() if self.file_name else None,
                gaps=self.gaps,
                ignored=self.ignored,
            )

    def replace(self) -> None:
        """Ha llegado otra conexión de la misma sesión: esta se cierra con `replaced` (§3.4).

        El cierre va en una tarea aparte: si esta conexión está muerta —que suele ser por lo que la tableta
        reconecta—, `close()` espera hasta 10 s la respuesta del otro lado, y la conexión nueva no puede esperar eso.
        """
        if self._closer is not None or self.ws.closed:
            return
        self.end = "replaced"
        self._closer = self._state.spawn(
            self._fail("replaced", "otra conexión de esta sesión sustituye a esta", CLOSE_REPLACED)
        )

    # ------------------------------------------------------------------------- mensajes binarios

    async def _on_binary(self, data: bytes) -> bool:
        if self.file_name is None:
            return await self._on_header(data)
        try:
            info = decode_record_message(data)
        except RecordError as exc:
            await self._fail("bad_record", f"registro {self.records + 1}: {exc}", CLOSE_BAD_DATA)
            return False
        if not await self._append(data):
            return False
        self.records += 1
        if info.is_frame:
            self.last_pts = info.pts_micros
        if self._analysis is not None:
            await self._analysis.on_record(info, data)
        now = self._config.clock()
        if now - self._last_ack_at >= self._config.ack_interval:
            self._last_ack_at = now
            await self._send(self._ack())
        return True

    async def _on_header(self, data: bytes) -> bool:
        try:
            header = decode_header_message(data)
        except HeaderError as exc:
            await self._fail("bad_header", str(exc), CLOSE_BAD_DATA)
            return False
        if header.session_id != self.session_id:
            message = f"la cabecera es de la sesión {header.session_id!r} y la conexión, de {self.session_id!r}"
            await self._fail("bad_header", message, CLOSE_BAD_DATA)
            return False
        try:
            self.file_name, self._file = self._storage.create_live_file(self.session_id)
        except OSError as exc:
            await self._fail("storage", f"no se pudo crear el fichero: {exc.strerror or exc}", CLOSE_STORAGE)
            return False
        if not await self._append(data):
            return False
        self._last_ack_at = self._config.clock()
        self._log("live_header", header=header.to_json(), headerBytes=len(data))
        if self._analysis is not None:
            await self._analysis.on_header(header)  # el analyzer, el primer mensaje de texto de la conexión
        return True

    async def _append(self, data: bytes) -> bool:
        """Escribe al final del fichero y lo empuja al sistema: si el servicio muere, lo escrito se queda."""
        assert self._file is not None
        try:
            self._file.write(data)
            self._file.flush()
        except OSError as exc:
            await self._fail("storage", f"no se pudo escribir {self.file_name}: {exc.strerror or exc}", CLOSE_STORAGE)
            return False
        self._sha.update(data)
        self.bytes += len(data)
        return True

    # ------------------------------------------------------------------------- mensajes de texto

    async def _on_text(self, text: str) -> bool:
        """`gap` se apunta, `stop` acaba; lo demás se ignora (§3.2). Devuelve si la conexión ha terminado."""
        try:
            message = json.loads(text)
        except ValueError:
            self._ignore("(no es JSON)")
            return False
        kind = message.get("type") if isinstance(message, dict) else None
        if not isinstance(kind, str):
            self._ignore("(sin type)")
            return False
        if kind == "gap":
            self.gaps += 1
            self._log("live_gap", afterPtsMicros=message.get("afterPtsMicros"))
            if self._analysis is not None:
                self._analysis.on_gap(message)
            return False
        if kind == "stop":
            await self._stop(message)
            return True
        self._ignore(kind)
        return False

    def _ignore(self, kind: str) -> None:
        self.ignored += 1
        if kind not in self._ignored_types and len(self._ignored_types) < self.MAX_IGNORED_LOGGED:
            self._ignored_types.add(kind)
            self._log("live_ignored", type=kind)

    async def _stop(self, message: dict[str, object]) -> None:
        """Cierra el fichero, manda el ack final con su SHA-256 y cierra con 1000 (§3.3, §3.4).

        Con un analizador, lo que le quede y el progress final van delante del ack final: así la tableta sabe que no
        falta nada (o, si el análisis se quedó atrás, hasta dónde llegó).
        """
        tablet = {key: message.get(key) for key in ("recordedDurationMicros", "records", "bytes")}
        self._log("live_stop", tablet=tablet, records=self.records, bytes=self.bytes, lastPtsMicros=self.last_pts)
        try:
            await self._finish_file()
        except OSError as exc:
            await self._fail("storage", f"no se pudo cerrar {self.file_name}: {exc.strerror or exc}", CLOSE_STORAGE)
            return
        self.end = "stop"
        if self._analysis is not None:
            await self._analysis.on_stop()
        final = {**self._ack(), "sha256": self._sha.hexdigest(), "final": True}
        if await self._send(final):
            self._log(
                "live_final_ack",
                records=self.records,
                bytes=self.bytes,
                lastPtsMicros=self.last_pts,
                sha256=final["sha256"],
            )
        await self._close(WSCloseCode.OK, "")

    # ------------------------------------------------------------------------- piezas

    def _ack(self) -> dict[str, object]:
        return {"type": "ack", "records": self.records, "bytes": self.bytes, "lastPtsMicros": self.last_pts}

    async def _send(self, payload: dict[str, object]) -> bool:
        try:
            await self.ws.send_str(json.dumps(payload, separators=(",", ":"), ensure_ascii=False))
        except ConnectionError:
            return False  # el otro lado ya no está: el bucle lo verá en la siguiente lectura
        return True

    async def _fail(self, code: str, message: str, close_code: int) -> None:
        """Un error de §3.4: se apunta, se manda y se cierra."""
        self.end = code
        self._log("live_error", code=code, message=message)
        await self._send({"type": "error", "code": code, "message": message})
        await self._close(close_code, code)

    async def _close(self, code: int, reason: str) -> None:
        try:
            await self.ws.close(code=code, message=reason.encode("utf-8"))
        except Exception as exc:  # cerrar algo ya roto no es un error de nadie
            logger.debug("sesión %s: cerrar el WebSocket falló: %r", self.session_id, exc)

    async def _finish_file(self) -> None:
        """Al disco de verdad antes del ack final: con él la tableta puede no subir la grabación (G803)."""
        file, self._file = self._file, None
        if file is None:
            return
        try:
            file.flush()
            await asyncio.to_thread(os.fsync, file.fileno())
        finally:
            file.close()

    def _close_file(self) -> None:
        file, self._file = self._file, None
        if file is not None:
            try:
                file.close()
            except OSError as exc:
                logger.error("sesión %s: no se pudo cerrar %s: %s", self.session_id, self.file_name, exc)

    def _log(self, event: str, **fields: object) -> None:
        extra: dict[str, object] = {"connection": self.connection_id}
        if self.file_name is not None:
            extra["file"] = self.file_name
        self._storage.log(self.session_id, event, **extra, **fields)
