"""Los clips de cada serie (capa E, G765; `protocol.md` §2.4).

El PC corta un clip por serie de su propia copia de la grabación y lo deja en `<datos>/clips/<sesión>/`; la tableta
guarda su nombre y su SHA-256, y se lo pide para verlo. Aquí está el corte; las rutas, el cerrojo de la sesión y su
registro son de `server.py`, que llama a `cut_clips` en otro hilo (`asyncio.to_thread`): nada de esto toca el bucle de
aiohttp, y el directo de otra sesión sigue contestando sus ping mientras se corta.

- **De qué copia.** De `upload.lfz` si su `complete` cuadró —lo dice `upload.ok`—, que es el fichero de la tableta
  byte a byte. Si no, de los `live-<k>.lfz`: cada clip, del primero que cubra **entero** su intervalo. Un clip no se
  arma con trozos de dos conexiones ni por encima de un hueco.
- **Qué intervalo.** `[inicio − 3 s, fin + 3 s]` 🟦 (`config.CLIP_MARGIN_MICROS`), acotado a la grabación, que empieza
  en 0 (`protocol.md` §1.3) y acaba en su último fotograma: el de `upload.lfz` o, con los del directo, el
  `recordedDurationMicros` del `stop` que apuntó `log.jsonl`. Sin ese `stop` el PC no sabe dónde acaba la grabación y
  no acota el final: un clip que llegue al borde de lo que recibió no se da por entero.
- **Desde qué fotograma.** El clave de ese instante o el anterior, con la configuración vigente (SPS y PPS) delante:
  sin ellos no se decodifica nada. Hasta el último fotograma que no pasa del final.
- **Los huecos de un `live-<k>.lfz`.** Tras tirar registros, la tableta sigue con la configuración y un fotograma clave
  (`protocol.md` §3.2), así que una configuración después de algún fotograma es un hueco —o un cambio del códec, que
  desde aquí no se distingue— y un clip que la cruce no sale de ese fichero. Ante la duda, `missing`: la grabación de
  la tableta sigue siendo la buena, y la tableta la sube entera (G765). En `upload.lfz` no hay huecos: una
  configuración nueva va dentro del paquete siguiente.
- **Dónde acaba lo leído.** El final de `upload.lfz` es el de la grabación si el lector llega a él. Si se para antes
  en un registro malo (`Lfz1Reader.stop_reason`) con algún clip a medio cortar, hay dos casos que el lector no
  distingue: la cola rota del propio fichero de la tableta, que la sube tal cual (un corte de luz deja un registro a
  medias, `protocol.md` §1.4), y una copia que cambió después de su `complete` (un PC que se apagó de golpe deja ceros
  donde no llegó a escribir). Los distingue el SHA-256: se vuelve a calcular —se lee el fichero entero otra vez, y
  solo en este caso— y se compara con el de `upload.ok`. Si cuadra, la grabación acaba ahí y el clip está entero; si
  no, `missing`, como en el directo, y la tableta la vuelve a subir. Sin esto, la cola de la tableta daría `missing`
  cada vez: la tableta la volvería a subir, el `complete` volvería a cuadrar y el clip no saldría nunca.
- **Una sola pasada por fichero**: todos los clips que puedan salir de él se cortan mientras se lee, una vez y de
  principio a fin (o hasta que ya no le sirve a ninguno). Lo único que se relee es el GOP en curso cuando un clip
  empieza, que se acaba de leer.
- **MP4 con el H.264 tal cual**, sin recodificar: PyAV con `add_mux_stream`, y la configuración dentro del primer
  paquete, de donde saca el MP4 su `avcC`. **La rotación de la cabecera** va en la matriz del `tkhd`, que PyAV no
  escribe en un flujo sin códec (y el FFmpeg de hoy ya no lee el metadato `rotate`): se parchea al cerrar, antes de dar
  el fichero por bueno, con la matriz que escribe Android para esa rotación. Sin espejo.
- **Atómico**: cada clip se escribe en `<nombre>.part`, `fsync` y `os.replace`, y su nombre nuevo se lleva también al
  disco antes de contestar: la tableta guarda ese nombre y no lo vuelve a pedir.
- **Lo ya cortado, primero.** El clip de una serie se busca en `clips/<id>/` por su número (`…-serie-<NN>.mp4`), sin la
  fecha del nombre, que sale de la grabación: si ya está, se devuelve el que hay, sin cortar y sin buscar de dónde. Así
  se pueden volver a pedir los clips de una sesión cuya grabación ya se borró —una tableta que restaura una copia de
  antes de guardar sus nombres—, y `NoRecording` solo sale si queda alguno por cortar.

PyAV se importa al cortar, no al cargar el módulo: un servicio sin él arranca igual y solo los clips fallan
(`ClipsUnavailable`).
"""

from __future__ import annotations

import contextlib
import datetime as dt
import hashlib
import json
import os
import struct
from collections.abc import Callable, Iterator, Sequence
from dataclasses import dataclass
from fractions import Fraction
from pathlib import Path
from typing import Any, BinaryIO, NamedTuple

from .config import CLIP_MARGIN_MICROS
from .records import I64_MAX, I64_MIN, INT32_MAX, KIND_CONFIG, HeaderError, Lfz1Header, Lfz1Reader, read_header
from .storage import CLIP_NAME, LOG_FILE, Storage

# Los instantes del MP4: los micros de la grabación, tal cual.
TIME_BASE = Fraction(1, 1_000_000)
_READ_BUFFER = 1024 * 1024
# La matriz del tkhd va en coma fija: a, b, c, d, x e y en 16.16; u, v y w en 2.30 (ISO/IEC 14496-12, §8.3.2).
_ONE = 0x0001_0000
_W_ONE = 0x4000_0000
_I32_MIN = -(2**31)


class NoRecording(Exception):
    """Queda algún clip por cortar y la sesión no tiene ninguna grabación de la que cortarlo: ni `upload.lfz` que
    cuadrara ni ningún `live-<k>.lfz`."""


class ClipsUnavailable(Exception):
    """PyAV no está instalado: el servicio funciona, pero no corta clips."""


@dataclass(frozen=True)
class ClipRequest:
    """Un clip que pide la tableta: el de la serie `set_id`, del puesto `order_index`, con sus instantes del vídeo."""

    set_id: str
    order_index: int
    start_micros: int
    end_micros: int


@dataclass(frozen=True)
class Clip:
    """Un clip que ya está en el PC."""

    name: str
    bytes: int
    sha256: str


@dataclass(frozen=True)
class ClipOutcome:
    """Lo que salió de una petición: su clip, o ninguno (`missing`)."""

    request: ClipRequest
    name: str
    clip: Clip | None
    origin: str | None  # el fichero del que salió, "existed" si ya estaba, None si no salió
    interval: tuple[int, int] | None  # lo que se intentó cortar, con el margen y acotado; None si ya estaba

    def to_json(self) -> dict[str, object]:
        if self.clip is None:
            return {"setId": self.request.set_id, "missing": True}
        return {"setId": self.request.set_id, "name": self.clip.name, "bytes": self.clip.bytes,
                "sha256": self.clip.sha256}

    def to_log(self) -> dict[str, object]:
        entry: dict[str, object] = {"setId": self.request.set_id, "orderIndex": self.request.order_index,
                                    "name": self.name}
        if self.clip is None:
            entry["missing"] = True
        else:
            entry.update(origin=self.origin, bytes=self.clip.bytes, sha256=self.clip.sha256)
        if self.interval is not None:
            entry.update(fromMicros=self.interval[0], toMicros=self.interval[1])
        return entry


@dataclass(frozen=True)
class CutReport:
    """Lo que hizo `cut_clips`, para la respuesta y para `log.jsonl`."""

    # De los live-<k>.lfz; False, de upload.lfz; None si no hizo falta buscar de dónde cortar: ya estaban todos.
    live: bool | None
    files: tuple[str, ...]  # los que se leyeron, en orden: ninguno si no hizo falta cortar
    recording_end: int | None  # con los del directo, el final de la grabación según el `stop`; None si no se sabe
    outcomes: tuple[ClipOutcome, ...]  # uno por petición, en su orden

    def to_json(self) -> dict[str, object]:
        return {"clips": [outcome.to_json() for outcome in self.outcomes]}

    def to_log(self) -> dict[str, object]:
        return {
            "source": None if self.live is None else "live" if self.live else "upload",
            "files": list(self.files),
            "recordingEndMicros": self.recording_end,
            "clips": [outcome.to_log() for outcome in self.outcomes],
        }


# --------------------------------------------------------------------------------------------- la petición


def parse_requests(body: object) -> list[ClipRequest]:
    """El cuerpo de `POST …/clips` (`protocol.md` §2.4); `ValueError` si no lo es, que es un 400.

    Un objeto con `clips`, una lista de objetos con `setId` (un texto con algo), `orderIndex` (un entero ≥ 0 que cabe
    en un `Int`) y `startMicros` ≤ `endMicros` (enteros de 64 bits). Dos con el mismo `orderIndex` serían el mismo
    clip, y tampoco valen. Los campos que no conoce, los ignora.
    """
    if not isinstance(body, dict) or not isinstance(body.get("clips"), list):
        raise ValueError("falta la lista clips")
    requests: list[ClipRequest] = []
    seen: set[int] = set()
    for item in body["clips"]:
        if not isinstance(item, dict):
            raise ValueError("un clip no es un objeto")
        set_id = item.get("setId")
        if not isinstance(set_id, str) or not set_id:
            raise ValueError("setId no es un texto con algo")
        order = _integer(item.get("orderIndex"), 0, INT32_MAX, "orderIndex")
        start = _integer(item.get("startMicros"), I64_MIN, I64_MAX, "startMicros")
        end = _integer(item.get("endMicros"), I64_MIN, I64_MAX, "endMicros")
        if start > end:
            raise ValueError(f"startMicros = {start} va después de endMicros = {end}")
        if order in seen:
            raise ValueError(f"dos clips con el orderIndex {order}")
        seen.add(order)
        requests.append(ClipRequest(set_id, order, start, end))
    return requests


def _integer(value: object, low: int, high: int, name: str) -> int:
    # Un booleano es un int en Python, y en JSON no; 1.0 tampoco es un entero (protocol.md §1.2).
    if type(value) is not int or not low <= value <= high:
        raise ValueError(f"{name} no es un entero de {low} a {high}")
    return value


# --------------------------------------------------------------------------------------------- el nombre


def clip_name(prefix: str, order_index: int) -> str:
    """`<AAAAMMDD>_<HHMMSS>-serie-<NN>.mp4`, con `NN = orderIndex + 1` y dos cifras como poco (`protocol.md` §2.4)."""
    return f"{prefix}-serie-{_serial(order_index)}.mp4"


def _serial(order_index: int) -> str:
    """El `NN` del nombre: el número de la serie, `orderIndex + 1`, con dos cifras como poco."""
    return f"{order_index + 1:02d}"


def name_prefix(started_at: str | None, fallback: Callable[[], float], tz: dt.tzinfo | None = None) -> str:
    """`AAAAMMDD_HHMMSS` en la hora local del PC (`tz`, en los tests): la de `startedAt` o, si no se lee como fecha, la
    que dé `fallback`, en segundos desde 1970, que es la del primer fichero de la sesión."""
    moment = _instant(started_at)
    if moment is not None:
        try:
            return _stamp(moment.astimezone(tz))
        except (OverflowError, OSError, ValueError):
            pass  # una fecha que el sistema no sabe pasar a su hora local: la del fichero
    return _stamp(dt.datetime.fromtimestamp(fallback(), dt.UTC).astimezone(tz))


def _instant(text: str | None) -> dt.datetime | None:
    """`startedAt` como instante: ISO-8601, en UTC si no dice otra cosa (`protocol.md` §1.2); None si no se lee."""
    if text is None:
        return None
    try:
        moment = dt.datetime.fromisoformat(text)
    except ValueError:
        return None
    return moment if moment.tzinfo is not None else moment.replace(tzinfo=dt.UTC)


def _stamp(moment: dt.datetime) -> str:
    # A mano y no con strftime: %Y no rellena con ceros en todos los sistemas un año de menos de cuatro cifras.
    return (f"{moment.year:04d}{moment.month:02d}{moment.day:02d}_"
            f"{moment.hour:02d}{moment.minute:02d}{moment.second:02d}")


# --------------------------------------------------------------------------------------------- el corte


def cut_clips(
    storage: Storage,
    session_id: str,
    requests: Sequence[ClipRequest],
    *,
    margin: int = CLIP_MARGIN_MICROS,
    tz: dt.tzinfo | None = None,
) -> CutReport:
    """Corta los clips de `requests` que no estén ya en el PC (`protocol.md` §2.4). Corre en otro hilo.

    Lo ya cortado va primero, y sin la grabación: el clip de cada serie se busca por su número (`_already_cut`). Solo
    si queda alguno por cortar se busca de dónde, y entonces lanza `NoRecording` si la sesión no tiene grabación de la
    que cortarlo. Lanza también `ClipsUnavailable` si hay algo que cortar y no está PyAV, y `OSError` si el disco
    falla, sin dejar ningún `.part` ni ningún clip a medias.
    """
    directory = storage.clips_dir(session_id)
    already = _already_cut(directory)
    found: dict[int, ClipOutcome] = {}  # por la posición de la petición
    for index, request in enumerate(requests):
        name = already.get(_serial(request.order_index))
        existing = _existing(directory / name) if name is not None else None
        if existing is not None:
            found[index] = ClipOutcome(request, existing.name, existing, "existed", None)
    if len(found) == len(requests):
        # Nada que cortar: ni hace falta grabación, ni se mira si la hay.
        return CutReport(live=None, files=(), recording_end=None, outcomes=tuple(found[i] for i in range(len(found))))
    live, files, certified = _sources(storage, session_id)
    prefix = name_prefix(_started_at(files), lambda: _first_file_time(storage, session_id), tz)
    recording_end = _recording_end(storage.session_dir(session_id) / LOG_FILE) if live else None
    slots: list[ClipOutcome | _Job] = []
    for index, request in enumerate(requests):
        if index in found:
            slots.append(found[index])
            continue
        start = max(0, request.start_micros - margin)
        end = request.end_micros + margin
        if recording_end is not None:
            end = min(end, recording_end)
        slots.append(_Job(request, directory / clip_name(prefix, request.order_index), start, end))
    jobs = [slot for slot in slots if isinstance(slot, _Job) and slot.start <= slot.end]
    read: list[str] = []
    if jobs:
        av = _import_av()
        for path in files:
            pending = sorted((job for job in jobs if job.clip is None), key=lambda job: job.start)
            if not pending:
                break
            read.append(path.name)
            _cut_file(av, path, live, pending, certified)
    outcomes = tuple(slot if isinstance(slot, ClipOutcome) else slot.outcome() for slot in slots)
    return CutReport(live=live, files=tuple(read), recording_end=recording_end, outcomes=outcomes)


def _import_av() -> Any:
    """PyAV se importa aquí y no al cargar el módulo: sin él, el servicio arranca igual."""
    try:
        import av
    except ImportError as exc:
        raise ClipsUnavailable(f"PyAV (av) no está instalado: {exc}") from None
    return av


def _sources(storage: Storage, session_id: str) -> tuple[bool, list[Path], str | None]:
    """Si los ficheros son del directo, cuáles y, de `upload.lfz`, el SHA-256 que cuadró en su `complete`: `upload.lfz`
    si cuadró; si no, los `live-<k>.lfz`, por orden, y sin SHA-256."""
    upload = storage.verified_upload(session_id)
    if upload is not None:
        return False, [upload.path], upload.sha256
    lives = storage.live_files(session_id)
    if not lives:
        raise NoRecording(session_id)
    return True, lives, None


def _started_at(files: Sequence[Path]) -> str | None:
    """El `startedAt` de la cabecera del primer fichero que la tenga buena; la tableta pone la misma en todos."""
    for path in files:
        try:
            with open(path, "rb") as file:
                header, _ = read_header(file)
        except HeaderError:
            continue
        return header.started_at
    return None


def _first_file_time(storage: Storage, session_id: str) -> float:
    """Cuándo llegó lo primero de la sesión: el fichero de su grabación más antiguo, por su fecha de creación donde el
    sistema la da (Windows) y si no por la de modificación."""
    paths = storage.live_files(session_id)
    upload = storage.upload_path(session_id)
    if upload.is_file():
        paths.append(upload)
    times = []
    for path in paths:
        info = path.stat()
        times.append(getattr(info, "st_birthtime", info.st_mtime))
    return min(times)


def _recording_end(log: Path) -> int | None:
    """Dónde acaba la grabación según la tableta: el `recordedDurationMicros` de su `stop`, que el directo apunta en
    `log.jsonl` (`live_stop`, server.py). None si no llegó ninguno o si dos no dicen lo mismo."""
    ends: set[int] = set()
    try:
        with open(log, encoding="utf-8", errors="replace") as file:
            for line in file:
                try:
                    entry = json.loads(line)
                except ValueError:
                    continue
                if not isinstance(entry, dict) or entry.get("event") != "live_stop":
                    continue
                tablet = entry.get("tablet")
                duration = tablet.get("recordedDurationMicros") if isinstance(tablet, dict) else None
                if type(duration) is int and duration >= 0:
                    ends.add(duration)
    except FileNotFoundError:
        return None
    return ends.pop() if len(ends) == 1 else None


def _already_cut(directory: Path) -> dict[str, str]:
    """Los clips que ya están en `clips/<id>/`, por el número de su serie (el `NN` del nombre); ninguno sin carpeta.

    Por el número y no por el nombre entero, porque la fecha del nombre sale de la grabación, que puede no estar ya, y
    en la hora local del PC, que puede haber cambiado. Dos del mismo número solo los dejaría un cambio de la hora del
    PC entre dos cortes de antes de esto: se da el primero por orden de nombre, siempre el mismo. Un `.part` no es un
    clip.
    """
    try:
        names = sorted(path.name for path in directory.iterdir())
    except FileNotFoundError:
        return {}
    clips: dict[str, str] = {}
    for name in names:
        match = CLIP_NAME.fullmatch(name)
        if match is not None:
            clips.setdefault(match.group(1), name)
    return clips


def _existing(path: Path) -> Clip | None:
    """El clip que ya está con ese nombre, con su tamaño y su SHA-256; None si no está."""
    try:
        with open(path, "rb") as file:
            digest = hashlib.file_digest(file, "sha256").hexdigest()
            return Clip(path.name, file.tell(), digest)
    except FileNotFoundError:
        return None


class _Entry(NamedTuple):
    """Un registro del GOP en curso, sin su payload: dónde está en el fichero, para releerlo si un clip empieza."""

    kind: int
    offset: int
    length: int
    pts: int
    key: bool


def _cut_file(av: Any, path: Path, live: bool, jobs: list[_Job], certified: str | None = None) -> None:
    """Una pasada por `path`: corta de él los clips de `jobs` (ordenados por su principio) que salgan enteros. Los
    demás se quedan sin clip, para el fichero siguiente o como `missing`. `certified` es, en `upload.lfz`, el SHA-256
    que cuadró en su `complete` (`upload.ok`)."""
    waiting = list(jobs)
    running: list[_Job] = []
    try:
        with open(path, "rb", buffering=_READ_BUFFER) as stream, open(path, "rb") as fetch:
            try:
                reader = Lfz1Reader(stream)
            except HeaderError:
                return  # no es una grabación: de aquí no sale nada
            header = reader.header
            if header.codec != "h264":
                return
            gop: list[_Entry] = []  # desde el último fotograma clave, incluido; vacío si no hay uno que sirva
            gop_config: bytes | None = None  # la configuración vigente en ese clave
            config: bytes | None = None
            seen_frame = False
            for record in reader:
                if not waiting and not running:
                    break  # lo que queda del fichero no le sirve a nadie
                payload, pts, key = record.payload, record.pts_micros, record.is_key_frame
                entry = _Entry(record.kind, reader.good_bytes - len(payload), len(payload), pts, key)
                if record.kind == KIND_CONFIG:
                    if live and seen_frame:
                        # Un hueco del directo (o un cambio del códec): lo abierto no sale entero de este fichero, y
                        # lo que empiece después tiene que hacerlo en el clave que viene.
                        for job in running:
                            job.abandon()
                        running.clear()
                        gop = []
                    else:
                        for job in running:
                            job.config(payload)
                        if gop:
                            gop.append(entry)
                    config = payload
                    continue
                seen_frame = True
                if waiting and pts >= waiting[0].start:
                    for job in [job for job in waiting if pts >= job.start]:
                        waiting.remove(job)
                        if key and pts == job.start:
                            entries, start_config = [], config  # empieza en este mismo clave
                        elif gop and gop[0].pts <= job.start:
                            entries, start_config = gop, gop_config  # en el clave del GOP que llega hasta aquí
                        else:
                            continue  # sin un clave antes en este fichero, o con un hueco por medio
                        if start_config is not None:  # sin la configuración delante no se decodifica
                            job.begin(av, header, start_config, entries, fetch)
                            running.append(job)
                if key:
                    gop, gop_config = [entry], config
                elif gop:
                    gop.append(entry)
                for job in list(running):
                    if pts <= job.end:
                        job.frame(payload, pts, key)
                    if pts >= job.end:
                        running.remove(job)
                        job.finish(path.name)
            # El final de lo leído. En un live-<k>.lfz no se sabe lo que faltó: lo abierto no sale entero. En upload.lfz
            # es el de la grabación si el lector llegó al final del fichero, y un clip que llega hasta aquí está entero:
            # su final queda acotado a ella. Si el lector se paró antes en un registro malo, también, pero solo si el
            # fichero sigue siendo el que cuadró: entonces esa cola rota es la del fichero de la tableta. Mirarlo es
            # leerlo entero otra vez, así que se mira solo aquí, con algún clip abierto.
            if running:
                whole = not live and (reader.stop_reason is None or _still_certified(fetch, certified))
                while running:
                    job = running.pop()
                    if whole:
                        job.finish(path.name)
                    else:
                        job.abandon()
    finally:
        for job in running:
            job.abandon()


def _still_certified(file: BinaryIO, certified: str | None) -> bool:
    """Si `upload.lfz` sigue siendo, byte a byte, el fichero que cuadró en su `complete`: su SHA-256 es el de
    `upload.ok`. Lo lee entero otra vez —con gigas, segundos—, y por eso solo se llama en el caso que lo necesita."""
    if certified is None:
        return False
    file.seek(0)
    return hashlib.file_digest(file, "sha256").hexdigest() == certified


class _Job:
    """Un clip por cortar: su intervalo, su fichero final y, mientras se escribe, su MP4."""

    def __init__(self, request: ClipRequest, final: Path, start: int, end: int) -> None:
        self.request = request
        self.final = final
        self.start = start
        self.end = end
        self.clip: Clip | None = None
        self.origin: str | None = None
        self._writer: _Mp4Writer | None = None

    def begin(self, av: Any, header: Lfz1Header, config: bytes, entries: Sequence[_Entry], fetch: BinaryIO) -> None:
        """Abre el MP4 con lo que ya pasó del GOP en curso, que se relee del fichero."""
        self._writer = _Mp4Writer(av, self.final, header, config)
        for entry in entries:
            fetch.seek(entry.offset)
            payload = fetch.read(entry.length)
            if entry.kind == KIND_CONFIG:
                self._writer.config(payload)
            else:
                self._writer.frame(payload, entry.pts, entry.key)

    def config(self, payload: bytes) -> None:
        assert self._writer is not None
        self._writer.config(payload)

    def frame(self, payload: bytes, pts: int, key: bool) -> None:
        assert self._writer is not None
        self._writer.frame(payload, pts, key)

    def finish(self, origin: str) -> None:
        writer, self._writer = self._writer, None
        assert writer is not None
        size, digest = writer.finish()
        self.clip = Clip(self.final.name, size, digest)
        self.origin = origin

    def abandon(self) -> None:
        writer, self._writer = self._writer, None
        if writer is not None:
            writer.abort()

    def outcome(self) -> ClipOutcome:
        return ClipOutcome(self.request, self.final.name, self.clip, self.origin, (self.start, self.end))


class _Mp4Writer:
    """El MP4 de un clip mientras se escribe, en `<nombre>.part`: los paquetes H.264 tal cual (`add_mux_stream`).

    El fichero se abre con el primer fotograma: uno que se deja antes no deja nada.
    """

    def __init__(self, av: Any, final: Path, header: Lfz1Header, config: bytes) -> None:
        self._av = av
        self._final = final
        self._part = final.with_name(final.name + ".part")
        self._header = header
        # La configuración, dentro del primer paquete: de ahí saca el MP4 su avcC.
        self._prefix = config
        self._frame_micros = max(1, round(1_000_000 / header.fps))
        self._container: Any = None
        self._stream: Any = None
        self._first: int | None = None
        self._last: int | None = None

    def config(self, payload: bytes) -> None:
        """Una configuración nueva a mitad del clip: va dentro del paquete siguiente, delante de su fotograma."""
        self._prefix += payload

    def frame(self, payload: bytes, pts: int, key: bool) -> None:
        if self._container is None:
            self._open()
        if self._first is None:
            self._first = pts
        at = pts - self._first
        if self._last is not None and at <= self._last:
            at = self._last + 1  # el MP4 pide instantes crecientes, y protocol.md §1.4 no se lo exige a la tableta
        packet = self._av.Packet(self._prefix + payload)
        self._prefix = b""
        packet.stream = self._stream
        packet.time_base = TIME_BASE
        packet.pts = at
        packet.dts = at  # sin fotogramas B (contrato de la capa B, G743): se decodifica en el orden en que se muestra
        packet.duration = self._frame_micros
        packet.is_keyframe = key
        self._container.mux(packet)
        self._last = at

    def finish(self) -> tuple[int, str]:
        """Cierra el MP4, le pone la rotación, lo lleva al disco y le da su nombre, que también lleva al disco: su
        tamaño y su SHA-256."""
        named = False
        try:
            if self._container is None:
                raise ValueError("un clip sin ningún fotograma")
            self._container.close()
            header = self._header
            matrix = rotation_matrix(header.rotation_degrees, header.width_px, header.height_px)
            with open(self._part, "r+b") as file:
                _write_tkhd_matrix(file, matrix)
                file.flush()
                os.fsync(file.fileno())
                file.seek(0)
                digest = hashlib.file_digest(file, "sha256").hexdigest()
                size = file.tell()
            os.replace(self._part, self._final)
            named = True
            _sync_name(self._final)
        except BaseException:
            self.abort()
            if named:
                # Del que falla no queda nada (protocol.md §2.4): tampoco con su nombre, si no llegó al disco. Solo se
                # corta lo que no estaba, así que este nombre no era de ningún clip de antes.
                with contextlib.suppress(OSError):
                    self._final.unlink(missing_ok=True)
            raise
        return size, digest

    def abort(self) -> None:
        """Lo deja sin `.part` y sin nombre final."""
        if self._container is not None:
            with contextlib.suppress(Exception):
                self._container.close()
        with contextlib.suppress(OSError):
            self._part.unlink(missing_ok=True)

    def _open(self) -> None:
        self._final.parent.mkdir(parents=True, exist_ok=True)
        header = self._header
        self._container = self._av.open(str(self._part), mode="w", format="mp4")
        self._stream = self._container.add_mux_stream(
            "h264", rate=header.fps, width=header.width_px, height=header.height_px, time_base=TIME_BASE
        )


def _sync_name(path: Path) -> None:
    """Lleva al disco el nombre que `os.replace` acaba de darle a `path`, antes de que la tableta lo guarde y deje de
    pedirlo. Sin esto, un PC que se apaga de golpe puede volver con el clip todavía como `.part`.

    Un `fsync` del fichero ya con su nombre: en Windows es `FlushFileBuffers`, que vacía también el registro de NTFS,
    donde está el cambio de nombre. En los demás sistemas el nombre vive en la carpeta, que se lleva al disco aparte
    (en Windows una carpeta no se puede abrir así).
    """
    with open(path, "r+b") as file:
        os.fsync(file.fileno())
    if os.name != "nt":
        folder = os.open(path.parent, os.O_RDONLY)
        try:
            os.fsync(folder)
        finally:
            os.close(folder)


# --------------------------------------------------------------------------------------------- la rotación


def rotation_matrix(degrees: int, width: int, height: int) -> tuple[int, ...]:
    """La matriz del `tkhd` para ver de pie un fotograma que hay que girar `degrees` grados en el sentido de las
    agujas del reloj (`rotationDegrees`, `protocol.md` §1.2): la que escribe `MediaMuxer.setOrientationHint` en
    Android, con la traslación que devuelve la imagen girada a su sitio, como la escribe QuickTime. Sin espejo.

    `[a, b, u, c, d, v, x, y, w]`: un punto (p, q) del fotograma se ve en (a·p + c·q + x, b·p + d·q + y).
    """
    w, h = width * _ONE, height * _ONE
    a, b, c, d, x, y = {
        0: (_ONE, 0, 0, _ONE, 0, 0),
        90: (0, _ONE, -_ONE, 0, h, 0),
        180: (-_ONE, 0, 0, -_ONE, w, h),
        270: (0, -_ONE, _ONE, 0, 0, w),
    }[degrees]
    if not (_I32_MIN <= x <= INT32_MAX and _I32_MIN <= y <= INT32_MAX):
        x = y = 0  # un tamaño que no cabe en 16.16: sin traslación, como Android
    return (a, b, 0, c, d, 0, x, y, _W_ONE)


def _write_tkhd_matrix(file: BinaryIO, matrix: Sequence[int]) -> None:
    """Escribe `matrix` en el `tkhd` de la única pista del MP4 (ISO/IEC 14496-12, §8.3.2), en su sitio."""
    end = file.seek(0, os.SEEK_END)
    moov = _child(file, 0, end, b"moov")
    traks = [(body, stop) for kind, body, stop in _boxes(file, *moov) if kind == b"trak"]
    if len(traks) != 1:
        raise ValueError(f"el MP4 tiene {len(traks)} pistas, y un clip tiene una")
    body, stop = _child(file, *traks[0], b"tkhd")
    file.seek(body)
    version = file.read(1)[0]
    # La versión y los flags (4); las fechas, la pista, lo reservado y la duración (20, o 32 en la versión 1); lo
    # reservado, la capa, el grupo y el volumen (16). Detrás, la matriz.
    offset = body + 4 + (32 if version == 1 else 20) + 16
    if offset + 36 > stop:
        raise ValueError("el tkhd es más corto que su matriz")
    file.seek(offset)
    file.write(struct.pack(">9i", *matrix))


def _child(file: BinaryIO, start: int, end: int, kind: bytes) -> tuple[int, int]:
    for found, body, stop in _boxes(file, start, end):
        if found == kind:
            return body, stop
    raise ValueError(f"el MP4 no tiene la caja {kind.decode('ascii')}")


def _boxes(file: BinaryIO, start: int, end: int) -> Iterator[tuple[bytes, int, int]]:
    """Las cajas que hay entre `start` y `end`: su tipo, dónde empieza su contenido y dónde acaban."""
    position = start
    while position + 8 <= end:
        file.seek(position)
        size, kind = struct.unpack(">I4s", file.read(8))
        body = position + 8
        if size == 1:
            (size,) = struct.unpack(">Q", file.read(8))
            body = position + 16
        elif size == 0:
            size = end - position
        if size < body - position or position + size > end:
            raise ValueError(f"la caja {kind!r} no cabe donde está")
        yield kind, body, position + size
        position += size
