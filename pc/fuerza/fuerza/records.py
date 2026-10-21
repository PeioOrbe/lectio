"""El formato `LFZ1`: leerlo y escribirlo (G741; `protocol.md` §1).

Es la definición de Python del formato; la de Kotlin vive en `:domain` (`Lfz1`). Las dos leen
`protocol/examples/sample.lfz` y `truncated.lfz` en sus tests, que es lo que impide que se separen.

Qué hace el servicio con esto en la capa B: comprobar la cabecera y cada registro que llega por el directo
(`decode_header_message`, `decode_record_message`) antes de escribirlos tal cual. El lector de ficheros
(`Lfz1Reader`, `scan`) es para los tests y para la pasada del fichero del detector (capa C1), que lee lo guardado.

Lo que **no** mira, a propósito (`protocol.md` §1.4): el orden y el signo de `ptsMicros`, el bit de clave en un
registro de configuración y lo que hay dentro del H.264. Eso es del detector.
"""

from __future__ import annotations

import json
import math
import struct
import zlib
from collections.abc import Iterator
from dataclasses import dataclass
from typing import BinaryIO

MAGIC = b"LFZ1"
HEADER_PREFIX = struct.Struct(">4sI")  # el «LFZ1» y la longitud del JSON: 8 bytes
RECORD_HEADER = struct.Struct(">BBqII")  # kind, flags, ptsMicros, length, crc32: 18 bytes
MAX_HEADER_JSON = 64 * 1024
MAX_PAYLOAD = 8 * 1024 * 1024
KIND_CONFIG = 1
KIND_FRAME = 2
FLAG_KEY_FRAME = 0x01
ROTATIONS = (0, 90, 180, 270)
# Los enteros del JSON de formato caben en un `Int` de Kotlin: lo que un lado acepta, el otro también.
INT32_MIN = -(2**31)
INT32_MAX = 2**31 - 1
I64_MIN = -(2**63)
I64_MAX = 2**63 - 1

_READ_CHUNK = 1024 * 1024


class HeaderError(ValueError):
    """La cabecera no es válida: no hay grabación que leer (`protocol.md` §1.4, paso 1). Es un error."""


class RecordError(ValueError):
    """Un registro no es válido. Al leer un fichero no se lanza: ahí empieza la cola ignorada."""


@dataclass(frozen=True)
class Lfz1Disc:
    """Un disco del inventario congelado de la sesión (`protocol.md` §1.2, desde la capa C1 de la fase 12).

    `color_argb` es un entero de 32 bits con signo, como un `Int` de Kotlin; los tres últimos, `None` si no se saben.
    El PC no usa el nombre del color: no viaja.
    """

    weight_kg: float
    count: int
    color_argb: int | None
    diameter_mm: int | None
    thickness_mm: int | None

    def to_json(self) -> dict[str, object]:
        # Las claves en este orden, como `Lfz1Disc` de Kotlin: la misma cabecera, los mismos bytes. El peso, siempre
        # con decimales (`20.0`), como un `Double` de Kotlin.
        return {
            "weightKg": float(self.weight_kg),
            "count": self.count,
            "colorArgb": self.color_argb,
            "diameterMm": self.diameter_mm,
            "thicknessMm": self.thickness_mm,
        }


@dataclass(frozen=True)
class Lfz1Header:
    """El JSON de formato (`protocol.md` §1.2).

    El orden de estos campos no es el de escritura (los que tienen valor de fábrica van al final, como pide Python);
    el de escritura es el de `to_json`. Los campos desconocidos se ignoran al leer y no se guardan aquí: el servicio
    escribe la cabecera recibida tal cual, así que no se pierden.

    `bar_weight_kg` y `discs` (la barra y los discos congelados de la sesión) entraron en la capa C1 de la fase 12:
    **opcionales al leer**, porque una grabación de antes no los tiene, y `None` entonces. Al escribir van siempre,
    detrás de `startedAt`, y con `None` se escriben como `null`, que es lo que hace `Json { encodeDefaults = true }`
    de Kotlin con un `Double?` y una `List?` nulos.
    """

    session_id: str
    width_px: int
    height_px: int
    rotation_degrees: int
    mirrored: bool
    fps: int
    bitrate_bps: int
    started_at: str
    codec: str = "h264"
    lens: str = "FRONT"
    format: str = "LFZ1"
    bar_weight_kg: float | None = None
    discs: tuple[Lfz1Disc, ...] | None = None

    def to_json(self) -> dict[str, object]:
        # El orden de estas claves es parte del formato (contrato §11): la misma cabecera, los mismos bytes. La barra y
        # los discos, solo si los hay, como los escribe Kotlin (`@EncodeDefault(NEVER)`): uno nulo no se escribe.
        fields: dict[str, object] = {
            "format": self.format,
            "sessionId": self.session_id,
            "codec": self.codec,
            "widthPx": self.width_px,
            "heightPx": self.height_px,
            "rotationDegrees": self.rotation_degrees,
            "mirrored": self.mirrored,
            "fps": self.fps,
            "bitrateBps": self.bitrate_bps,
            "lens": self.lens,
            "startedAt": self.started_at,
        }
        if self.bar_weight_kg is not None:
            fields["barWeightKg"] = float(self.bar_weight_kg)
        if self.discs is not None:
            fields["discs"] = [disc.to_json() for disc in self.discs]
        return fields


@dataclass(frozen=True)
class RecordInfo:
    """La cabecera de un registro ya comprobada; sin el payload, para no copiar megas sin necesidad."""

    kind: int
    flags: int
    pts_micros: int
    length: int
    crc32: int

    @property
    def size(self) -> int:
        return RECORD_HEADER.size + self.length

    @property
    def is_frame(self) -> bool:
        return self.kind == KIND_FRAME

    @property
    def is_key_frame(self) -> bool:
        return self.kind == KIND_FRAME and bool(self.flags & FLAG_KEY_FRAME)


@dataclass(frozen=True)
class Record:
    kind: int
    flags: int
    pts_micros: int
    payload: bytes

    @property
    def size(self) -> int:
        return RECORD_HEADER.size + len(self.payload)

    @property
    def is_frame(self) -> bool:
        return self.kind == KIND_FRAME

    @property
    def is_key_frame(self) -> bool:
        return self.kind == KIND_FRAME and bool(self.flags & FLAG_KEY_FRAME)


@dataclass(frozen=True)
class Lfz1Scan:
    """Lo que dice un fichero sin guardar sus payloads: el equivalente de `LfzScan` de Kotlin."""

    header: Lfz1Header
    header_size: int
    records: int
    frames: int
    last_pts_micros: int | None
    good_bytes: int
    tail_bytes_ignored: int
    stop_reason: str | None


# --------------------------------------------------------------------------------------------- escribir


def encode_header(header: Lfz1Header) -> bytes:
    """La cabecera `LFZ1` entera: compacta, en el orden de §1.2 y en UTF-8 sin escapar (`protocol.md` §1.2)."""
    text = json.dumps(header.to_json(), separators=(",", ":"), ensure_ascii=False)
    data = text.encode("utf-8")
    # Lo que se escribe tiene que poder leerse: el escritor no se salta las reglas del lector.
    parse_header_json(data)
    return HEADER_PREFIX.pack(MAGIC, len(data)) + data


def encode_record(kind: int, flags: int, pts_micros: int, payload: bytes) -> bytes:
    """Un registro entero (`protocol.md` §1.3). Rechaza lo que el lector no aceptaría."""
    if kind not in (KIND_CONFIG, KIND_FRAME):
        raise ValueError(f"kind {kind}: solo 1 (configuración) o 2 (fotograma)")
    if flags & ~FLAG_KEY_FRAME or flags < 0:
        raise ValueError(f"flags {flags}: solo el bit 0")
    if not I64_MIN <= pts_micros <= I64_MAX:
        raise ValueError(f"ptsMicros {pts_micros} no cabe en un i64")
    if len(payload) > MAX_PAYLOAD:
        raise ValueError(f"un payload de {len(payload)} bytes pasa de {MAX_PAYLOAD}")
    crc = zlib.crc32(payload) & 0xFFFFFFFF
    return RECORD_HEADER.pack(kind, flags, pts_micros, len(payload), crc) + bytes(payload)


# --------------------------------------------------------------------------------------------- cabecera


def parse_header_json(data: bytes) -> Lfz1Header:
    """El JSON de formato, comprobado campo a campo (`protocol.md` §1.2)."""
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError as exc:
        raise HeaderError("el JSON de formato no es UTF-8 válido") from exc
    try:
        value = json.loads(text)
    except ValueError as exc:
        raise HeaderError(f"el JSON de formato no se entiende: {exc}") from exc
    if not isinstance(value, dict):
        raise HeaderError("el JSON de formato no es un objeto")

    def field(key: str) -> object:
        if key not in value:
            raise HeaderError(f"falta el campo {key}")
        return value[key]

    def text_field(key: str) -> str:
        item = field(key)
        if not isinstance(item, str):
            raise HeaderError(f"{key} no es texto")
        return item

    def non_empty(key: str) -> str:
        item = text_field(key)
        if not item:
            raise HeaderError(f"{key} está vacío")
        return item

    def integer(key: str) -> int:
        item = field(key)
        # bool es un int en Python, y en JSON no lo es; 1920.0 tampoco es un entero (§1.2).
        if type(item) is not int:
            raise HeaderError(f"{key} no es un entero")
        if item > INT32_MAX:
            raise HeaderError(f"{key} = {item} no cabe en 32 bits")
        return item

    def positive(key: str) -> int:
        item = integer(key)
        if item <= 0:
            raise HeaderError(f"{key} = {item} tiene que ser mayor que 0")
        return item

    fmt = text_field("format")
    if fmt != "LFZ1":
        raise HeaderError(f"format = {fmt!r}, y tiene que ser 'LFZ1'")
    rotation = integer("rotationDegrees")
    if rotation not in ROTATIONS:
        raise HeaderError(f"rotationDegrees = {rotation}: solo 0, 90, 180 o 270")
    mirrored = field("mirrored")
    if type(mirrored) is not bool:
        raise HeaderError("mirrored no es un booleano")
    bar = value.get("barWeightKg")
    if bar is not None and _finite_number(bar) is None:
        raise HeaderError("barWeightKg no es un número")
    return Lfz1Header(
        format=fmt,
        session_id=non_empty("sessionId"),
        codec=non_empty("codec"),
        width_px=positive("widthPx"),
        height_px=positive("heightPx"),
        rotation_degrees=rotation,
        mirrored=mirrored,
        fps=positive("fps"),
        bitrate_bps=positive("bitrateBps"),
        lens=non_empty("lens"),
        started_at=text_field("startedAt"),
        bar_weight_kg=None if bar is None else float(bar),
        discs=_discs(value.get("discs")),
    )


def _discs(item: object) -> tuple[Lfz1Disc, ...] | None:
    """`discs` del JSON de formato: opcional, y si está, una lista de discos con sus cinco claves (`protocol.md` §1.2).

    Solo se comprueban los tipos, como hace el `Json` de Kotlin al leer `Lfz1Disc`: un rango que el lector de la
    tableta no impusiera haría que el PC rechazara en el directo (`bad_header`) una cabecera que ella da por buena.
    `null` vale lo que si no estuviera: es lo que escribe Kotlin para una lista nula.
    """
    if item is None:
        return None
    if not isinstance(item, list):
        raise HeaderError("discs no es una lista")
    discs = []
    for index, disc in enumerate(item):
        if not isinstance(disc, dict):
            raise HeaderError(f"discs[{index}] no es un objeto")
        for key in ("weightKg", "count", "colorArgb", "diameterMm", "thicknessMm"):
            if key not in disc:
                raise HeaderError(f"discs[{index}] no tiene {key}")
        weight = _finite_number(disc["weightKg"])
        if weight is None:
            raise HeaderError(f"discs[{index}].weightKg no es un número")
        count = disc["count"]
        if not _is_int32(count):
            raise HeaderError(f"discs[{index}].count no es un entero de 32 bits")
        optional = {}
        for key in ("colorArgb", "diameterMm", "thicknessMm"):
            number = disc[key]
            if number is not None and not _is_int32(number):
                raise HeaderError(f"discs[{index}].{key} no es un entero de 32 bits ni null")
            optional[key] = number
        discs.append(
            Lfz1Disc(
                weight_kg=weight,
                count=count,
                color_argb=optional["colorArgb"],
                diameter_mm=optional["diameterMm"],
                thickness_mm=optional["thicknessMm"],
            )
        )
    return tuple(discs)


def _is_int32(item: object) -> bool:
    # bool es un int en Python, y en JSON no lo es; 450.0 tampoco es un entero (§1.2).
    return type(item) is int and INT32_MIN <= item <= INT32_MAX


def _finite_number(item: object) -> float | None:
    """El valor de un número JSON finito (entero o no); None si es otra cosa, un booleano incluido."""
    if type(item) is int:
        try:
            number = float(item)
        except OverflowError:
            return None
    elif type(item) is float:
        number = item
    else:
        return None
    return number if math.isfinite(number) else None


def _check_prefix(prefix: bytes) -> int:
    magic, length = HEADER_PREFIX.unpack(prefix)
    if magic != MAGIC:
        raise HeaderError("la cabecera no empieza por LFZ1")
    if not 1 <= length <= MAX_HEADER_JSON:
        raise HeaderError(f"la longitud del JSON de formato, {length}, no está entre 1 y {MAX_HEADER_JSON}")
    return length


def decode_header_message(message: bytes) -> Lfz1Header:
    """La cabecera tal como llega por el directo: un mensaje que es la cabecera entera y nada más (§3.2)."""
    if len(message) < HEADER_PREFIX.size:
        raise HeaderError(f"la cabecera tiene {len(message)} bytes; no llega ni a los 8 primeros")
    length = _check_prefix(message[: HEADER_PREFIX.size])
    expected = HEADER_PREFIX.size + length
    if len(message) != expected:
        raise HeaderError(f"el mensaje tiene {len(message)} bytes y la cabecera que anuncia, {expected}")
    return parse_header_json(message[HEADER_PREFIX.size :])


def read_header(stream: BinaryIO) -> tuple[Lfz1Header, bytes]:
    """Lee la cabecera del principio de un fichero; devuelve la cabecera y sus bytes exactos."""
    prefix = _read_exact(stream, HEADER_PREFIX.size)
    if len(prefix) < HEADER_PREFIX.size:
        raise HeaderError(f"el fichero tiene {len(prefix)} bytes; no llega ni a los 8 de la cabecera")
    length = _check_prefix(prefix)
    data = _read_exact(stream, length)
    if len(data) < length:
        raise HeaderError(f"el JSON de formato anuncia {length} bytes y solo hay {len(data)}")
    return parse_header_json(data), prefix + data


# --------------------------------------------------------------------------------------------- registros


def parse_record_header(head: bytes) -> RecordInfo:
    """Los 18 bytes de delante de un registro, comprobados: `kind`, `flags` y `length` (§1.4, paso 2)."""
    kind, flags, pts, length, crc = RECORD_HEADER.unpack(head)
    if kind not in (KIND_CONFIG, KIND_FRAME):
        raise RecordError(f"kind {kind} desconocido")
    if flags & ~FLAG_KEY_FRAME:
        raise RecordError(f"flags {flags:#04x}: hay bits encendidos que no son el de clave")
    if length > MAX_PAYLOAD:
        raise RecordError(f"length {length} pasa de {MAX_PAYLOAD}")
    return RecordInfo(kind=kind, flags=flags, pts_micros=pts, length=length, crc32=crc)


def decode_record_message(message: bytes) -> RecordInfo:
    """Un registro tal como llega por el directo: el mensaje entero es un registro y nada más (§3.3).

    El CRC se calcula sobre una vista del mensaje: un registro de 8 MiB no se copia para comprobarlo.
    """
    if len(message) < RECORD_HEADER.size:
        raise RecordError(f"el mensaje tiene {len(message)} bytes; un registro tiene al menos 18")
    info = parse_record_header(message[: RECORD_HEADER.size])
    if len(message) != info.size:
        raise RecordError(f"el mensaje tiene {len(message)} bytes y el registro que anuncia, {info.size}")
    crc = zlib.crc32(memoryview(message)[RECORD_HEADER.size :]) & 0xFFFFFFFF
    if crc != info.crc32:
        raise RecordError(f"el CRC32 del payload es {crc:08X} y el registro dice {info.crc32:08X}")
    return info


class Lfz1Reader:
    """Lee un `LFZ1` de un flujo binario (`protocol.md` §1.4).

    La cabecera se lee al construirlo y, si no vale, lanza `HeaderError`. Los registros salen al iterar, hasta el
    final o hasta el primero incompleto o inválido; entonces se lee lo que queda solo para contarlo, y
    `tail_bytes_ignored` dice cuánto era. Antes de acabar de iterar vale `None`.
    """

    def __init__(self, stream: BinaryIO) -> None:
        self._stream = stream
        self.header, self.header_bytes = read_header(stream)
        self.good_bytes = len(self.header_bytes)
        self.tail_bytes_ignored: int | None = None
        self.stop_reason: str | None = None

    def __iter__(self) -> Iterator[Record]:
        if self.tail_bytes_ignored is not None:
            return
        while True:
            head = _read_exact(self._stream, RECORD_HEADER.size)
            if not head:
                self.tail_bytes_ignored = 0
                return
            if len(head) < RECORD_HEADER.size:
                self._stop(len(head), f"un registro cortado: {len(head)} de sus 18 primeros bytes")
                return
            try:
                info = parse_record_header(head)
            except RecordError as exc:
                self._stop(len(head), str(exc))
                return
            payload = _read_exact(self._stream, info.length)
            consumed = len(head) + len(payload)
            if len(payload) < info.length:
                self._stop(consumed, f"un registro cortado: {len(payload)} de {info.length} bytes de payload")
                return
            crc = zlib.crc32(payload) & 0xFFFFFFFF
            if crc != info.crc32:
                self._stop(consumed, f"el CRC32 del payload es {crc:08X} y el registro dice {info.crc32:08X}")
                return
            self.good_bytes += consumed
            yield Record(kind=info.kind, flags=info.flags, pts_micros=info.pts_micros, payload=payload)

    def _stop(self, consumed: int, reason: str) -> None:
        # Lo que queda se cuenta, no se interpreta: puede ser un registro a medias, ceros o basura.
        rest = 0
        while chunk := self._stream.read(_READ_CHUNK):
            rest += len(chunk)
        self.tail_bytes_ignored = consumed + rest
        self.stop_reason = reason


def scan(stream: BinaryIO) -> Lfz1Scan:
    """Recorre un `LFZ1` entero sin guardar los payloads. Lanza `HeaderError` si la cabecera no vale."""
    reader = Lfz1Reader(stream)
    records = frames = 0
    last_pts: int | None = None
    for record in reader:
        records += 1
        if record.is_frame:
            frames += 1
            last_pts = record.pts_micros
    assert reader.tail_bytes_ignored is not None
    return Lfz1Scan(
        header=reader.header,
        header_size=len(reader.header_bytes),
        records=records,
        frames=frames,
        last_pts_micros=last_pts,
        good_bytes=reader.good_bytes,
        tail_bytes_ignored=reader.tail_bytes_ignored,
        stop_reason=reader.stop_reason,
    )


def _read_exact(stream: BinaryIO, size: int) -> bytes:
    """Hasta `size` bytes; menos solo si el flujo se acaba (un `read` puede devolver menos sin haber acabado)."""
    if size == 0:
        return b""
    parts = []
    missing = size
    while missing:
        chunk = stream.read(missing)
        if not chunk:
            break
        parts.append(chunk)
        missing -= len(chunk)
    return b"".join(parts)
