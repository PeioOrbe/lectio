"""`fuerza.records` contra los ejemplos del protocolo y contra lo que §1.4 de protocol.md dice que es inválido."""

from __future__ import annotations

import dataclasses
import io
import json
import struct
import zlib

import pytest
from support import CONTRACT_HEADER_JSON, REQUIRED_HEADER_FIELDS, SAMPLE_BOUNDS, example_bytes, sample_parts

from fuerza import records
from fuerza.records import (
    HeaderError,
    Lfz1Disc,
    Lfz1Header,
    Lfz1Reader,
    RecordError,
    decode_header_message,
    decode_record_message,
    encode_header,
    encode_record,
    scan,
)

SAMPLE_HEADER = Lfz1Header(
    session_id="sample-0001",
    width_px=1920,
    height_px=1080,
    rotation_degrees=270,
    mirrored=True,
    fps=30,
    bitrate_bps=8000000,
    started_at="2026-10-16T18:00:00Z",
    bar_weight_kg=20.0,
    discs=(Lfz1Disc(weight_kg=20.0, count=2, color_argb=-13939045, diameter_mm=450, thickness_mm=50),),
)
START = bytes([0, 0, 0, 1])
SAMPLE_RECORDS = [
    (1, 0, 0, START + bytes([0x67, 0x42, 0xC0, 0x1F]) + START + bytes([0x68, 0xCE, 0x3C, 0x80])),
    (2, 1, 0, START + bytes([0x65]) + bytes([0x11]) * 32),
    (2, 0, 33333, START + bytes([0x41]) + bytes([0x22]) * 16),
    (2, 0, 66667, START + bytes([0x41]) + bytes([0x33]) * 16),
]
HEADER_END = SAMPLE_BOUNDS[1]


def header_with(**changes: object) -> bytes:
    """Una cabecera como la del ejemplo con campos cambiados; `None` quita el campo."""
    fields = json.loads(CONTRACT_HEADER_JSON)
    for key, value in changes.items():
        if value is None:
            fields.pop(key)
        else:
            fields[key] = value
    data = json.dumps(fields, separators=(",", ":")).encode("utf-8")
    return b"LFZ1" + struct.pack(">I", len(data)) + data


def raw_record(
    kind: int, flags: int, pts: int, payload: bytes, crc: int | None = None, length: int | None = None
) -> bytes:
    """Un registro escrito a mano, para poder escribirlo mal."""
    crc = zlib.crc32(payload) if crc is None else crc
    length = len(payload) if length is None else length
    return struct.pack(">BBqII", kind, flags, pts, length, crc) + payload


class ShortReads(io.RawIOBase):
    """Un flujo que da como mucho 5 bytes por lectura: como un socket o una tubería, no como un fichero."""

    def __init__(self, data: bytes) -> None:
        self._data = io.BytesIO(data)

    def readable(self) -> bool:
        return True

    def read(self, size: int = -1) -> bytes:
        return self._data.read(5 if size < 0 else min(size, 5))


# --------------------------------------------------------------------------------------------- escribir


def test_the_writer_produces_sample_lfz_byte_for_byte() -> None:
    written = encode_header(SAMPLE_HEADER) + b"".join(encode_record(*record) for record in SAMPLE_RECORDS)
    assert written == example_bytes("sample.lfz")


def test_the_header_json_is_compact_and_in_contract_order() -> None:
    header = encode_header(SAMPLE_HEADER)
    assert header[8:].decode("utf-8") == CONTRACT_HEADER_JSON
    assert header[:8] == b"LFZ1" + struct.pack(">I", len(CONTRACT_HEADER_JSON))


def test_the_writer_does_not_escape_non_ascii() -> None:
    # Como `Json` de Kotlin: «ñ» va en UTF-8, no como un escape.
    header = encode_header(dataclasses.replace(SAMPLE_HEADER, session_id="sesión-ñ"))
    assert "sesión-ñ".encode() in header


@pytest.mark.parametrize(
    "kind, flags, pts, payload_size",
    [
        (0, 0, 0, 0),
        (3, 0, 0, 0),
        (2, 2, 0, 0),
        (2, 0, 2**63, 0),
        (2, 0, 0, records.MAX_PAYLOAD + 1),
    ],
    # Con el payload como parámetro, pytest pondría 8 MiB de bytes en el nombre del test.
    ids=["kind 0", "kind 3", "flags 2", "pts > i64", "payload > 8 MiB"],
)
def test_the_writer_refuses_what_the_reader_would_reject(kind: int, flags: int, pts: int, payload_size: int) -> None:
    with pytest.raises(ValueError):
        encode_record(kind, flags, pts, bytes(payload_size))


def test_the_writer_refuses_an_invalid_header() -> None:
    with pytest.raises(HeaderError):
        encode_header(dataclasses.replace(SAMPLE_HEADER, rotation_degrees=45))


# --------------------------------------------------------------------------------------------- leer los ejemplos


def test_the_reader_reads_sample_lfz() -> None:
    reader = Lfz1Reader(io.BytesIO(example_bytes("sample.lfz")))
    assert reader.header == SAMPLE_HEADER
    assert reader.header_bytes == example_bytes("sample.lfz")[:HEADER_END]
    read = list(reader)
    assert [(r.kind, r.flags, r.pts_micros, r.payload) for r in read] == SAMPLE_RECORDS
    assert [r.is_key_frame for r in read] == [False, True, False, False]
    assert reader.tail_bytes_ignored == 0
    assert reader.good_bytes == SAMPLE_BOUNDS[-1]
    assert reader.stop_reason is None


def test_the_reader_reads_truncated_lfz() -> None:
    reader = Lfz1Reader(io.BytesIO(example_bytes("truncated.lfz")))
    read = list(reader)
    assert [(r.kind, r.flags, r.pts_micros, r.payload) for r in read] == SAMPLE_RECORDS[:3]
    # El registro 4 ocupa 39 bytes y le faltan 7 (contrato §11).
    assert reader.tail_bytes_ignored == 39 - 7 == 32
    assert reader.good_bytes == SAMPLE_BOUNDS[4]
    assert reader.stop_reason is not None


def test_scan_counts_without_keeping_payloads() -> None:
    whole = scan(io.BytesIO(example_bytes("sample.lfz")))
    assert (whole.records, whole.frames, whole.last_pts_micros, whole.tail_bytes_ignored) == (4, 3, 66667, 0)
    assert whole.header_size == HEADER_END
    cut = scan(io.BytesIO(example_bytes("truncated.lfz")))
    assert (cut.records, cut.frames, cut.last_pts_micros, cut.tail_bytes_ignored) == (3, 2, 33333, 32)


def test_the_reader_does_not_need_full_reads() -> None:
    reader = Lfz1Reader(ShortReads(example_bytes("truncated.lfz")))  # type: ignore[arg-type]
    assert len(list(reader)) == 3
    assert reader.tail_bytes_ignored == 32


def test_a_header_alone_is_a_recording_with_nothing() -> None:
    result = scan(io.BytesIO(example_bytes("sample.lfz")[:HEADER_END]))
    assert (result.records, result.frames, result.last_pts_micros, result.tail_bytes_ignored) == (0, 0, None, 0)


# --------------------------------------------------------------------------------------------- cabeceras inválidas


@pytest.mark.parametrize(
    "data",
    [
        b"",
        b"LFZ",
        b"LFZ2" + example_bytes("sample.lfz")[4:],
        b"LFZ1" + struct.pack(">I", 0),
        b"LFZ1" + struct.pack(">I", records.MAX_HEADER_JSON + 1) + b"{}" * 40000,
        b"LFZ1" + struct.pack(">I", 100) + b"{}",
        b"LFZ1" + struct.pack(">I", 2) + b"\xff\xfe",
        b"LFZ1" + struct.pack(">I", 3) + b"{no",
        b"LFZ1" + struct.pack(">I", 2) + b"[]",
    ],
    ids=["vacío", "corto", "magia", "n=0", "n>64KiB", "JSON cortado", "no UTF-8", "no JSON", "no objeto"],
)
def test_an_invalid_header_is_an_error(data: bytes) -> None:
    with pytest.raises(HeaderError):
        Lfz1Reader(io.BytesIO(data))


@pytest.mark.parametrize("field", REQUIRED_HEADER_FIELDS)
def test_a_missing_field_makes_the_header_invalid(field: str) -> None:
    with pytest.raises(HeaderError):
        decode_header_message(header_with(**{field: None}))


def test_the_bar_and_the_discs_are_optional_and_null_is_their_absence() -> None:
    # Una grabación de antes de la capa C1 no los lleva (protocol.md §1.2), y un null se lee como si faltara.
    old = dataclasses.replace(SAMPLE_HEADER, bar_weight_kg=None, discs=None)
    assert decode_header_message(header_with(barWeightKg=None, discs=None)) == old
    fields = json.loads(CONTRACT_HEADER_JSON) | {"barWeightKg": None, "discs": None}
    data = json.dumps(fields, separators=(",", ":")).encode("utf-8")
    assert decode_header_message(b"LFZ1" + struct.pack(">I", len(data)) + data) == old
    # Al escribir, uno nulo no se escribe: los mismos bytes que Kotlin con `@EncodeDefault(NEVER)`.
    assert encode_header(old).endswith(b',"startedAt":"2026-10-16T18:00:00Z"}')


def test_a_disc_with_unknown_values_and_an_integer_weight_is_valid() -> None:
    disc = {"weightKg": 25, "count": 0, "colorArgb": None, "diameterMm": None, "thicknessMm": None, "colorName": "rojo"}
    header = decode_header_message(header_with(barWeightKg=15, discs=[disc]))
    assert header.bar_weight_kg == 15.0
    assert header.discs == (Lfz1Disc(25.0, 0, None, None, None),)


@pytest.mark.parametrize(
    "changes",
    [
        {"barWeightKg": "20"},
        {"barWeightKg": True},
        {"discs": {"weightKg": 20.0}},
        {"discs": [20.0]},
        {"discs": [{"weightKg": 20.0, "count": 2, "colorArgb": None, "diameterMm": None}]},
        {"discs": [{"weightKg": "20", "count": 2, "colorArgb": None, "diameterMm": None, "thicknessMm": None}]},
        {"discs": [{"weightKg": 20.0, "count": 2.0, "colorArgb": None, "diameterMm": None, "thicknessMm": None}]},
        {"discs": [{"weightKg": 20.0, "count": 2, "colorArgb": 2**31, "diameterMm": None, "thicknessMm": None}]},
        {"discs": [{"weightKg": 20.0, "count": 2, "colorArgb": None, "diameterMm": True, "thicknessMm": None}]},
    ],
    ids=["barra texto", "barra booleana", "discos objeto", "disco número", "falta thicknessMm", "peso texto",
         "count 2.0", "color > Int", "diámetro booleano"],
)
def test_a_bar_or_a_disc_with_the_wrong_type_makes_the_header_invalid(changes: dict[str, object]) -> None:
    with pytest.raises(HeaderError):
        decode_header_message(header_with(**changes))


@pytest.mark.parametrize(
    "changes",
    [
        {"format": "LFZ2"},
        {"sessionId": ""},
        {"sessionId": 7},
        {"codec": ""},
        {"lens": ""},
        {"widthPx": "1920"},
        {"widthPx": 1920.0},
        {"widthPx": True},
        {"widthPx": 0},
        {"heightPx": -1080},
        {"widthPx": 2**31},
        {"rotationDegrees": 45},
        {"rotationDegrees": -90},
        {"mirrored": 1},
        {"mirrored": "true"},
        {"fps": 0},
        {"bitrateBps": 0},
        {"startedAt": 20261016},
    ],
)
def test_a_field_with_the_wrong_value_makes_the_header_invalid(changes: dict[str, object]) -> None:
    with pytest.raises(HeaderError):
        decode_header_message(header_with(**changes))


def test_unknown_header_fields_are_ignored() -> None:
    header = decode_header_message(header_with(exposure="auto", detector={"version": 2}))
    assert header == SAMPLE_HEADER


def test_the_reader_does_not_depend_on_key_order_or_spacing() -> None:
    fields = dict(reversed(list(json.loads(CONTRACT_HEADER_JSON).items())))
    data = json.dumps(fields, indent=2).encode("utf-8")
    assert decode_header_message(b"LFZ1" + struct.pack(">I", len(data)) + data) == SAMPLE_HEADER


def test_a_header_message_must_be_the_header_and_nothing_else() -> None:
    header = example_bytes("sample.lfz")[:HEADER_END]
    assert decode_header_message(header) == SAMPLE_HEADER
    with pytest.raises(HeaderError):
        decode_header_message(header + b"\x00")
    with pytest.raises(HeaderError):
        decode_header_message(header[:-1])


# --------------------------------------------------------------------------------------------- registros inválidos


def bad_after_two(bad: bytes) -> bytes:
    """La cabecera, los dos primeros registros buenos, el malo y, detrás, el cuarto bueno (que ya no se lee)."""
    header, first, second, _, fourth = sample_parts()
    return header + first + second + bad + fourth


@pytest.mark.parametrize(
    "bad",
    [
        raw_record(2, 0, 33333, b"\x00\x00\x00\x01\x41", crc=0xDEADBEEF),
        raw_record(0, 0, 33333, b"\x00\x00\x00\x01\x41"),
        raw_record(3, 0, 33333, b"\x00\x00\x00\x01\x41"),
        raw_record(2, 0x02, 33333, b"\x00\x00\x00\x01\x41"),
        raw_record(2, 0x80, 33333, b"\x00\x00\x00\x01\x41"),
        raw_record(2, 0, 33333, b"", length=records.MAX_PAYLOAD + 1),
    ],
    ids=["CRC", "kind 0", "kind 3", "flags 2", "flags 0x80", "length > 8 MiB"],
)
def test_reading_stops_at_the_first_invalid_record(bad: bytes) -> None:
    data = bad_after_two(bad)
    reader = Lfz1Reader(io.BytesIO(data))
    assert len(list(reader)) == 2
    assert reader.good_bytes == SAMPLE_BOUNDS[3]
    assert reader.tail_bytes_ignored == len(data) - SAMPLE_BOUNDS[3]


@pytest.mark.parametrize(
    "tail",
    [b"\x02", bytes(17), bytes(18), bytes(4096), b"basura al final"],
    ids=["1 byte", "17 ceros", "18 ceros", "4 KiB de ceros", "texto"],
)
def test_zeros_or_garbage_after_the_last_record_are_a_tail_not_an_error(tail: bytes) -> None:
    sample = example_bytes("sample.lfz")
    result = scan(io.BytesIO(sample + tail))
    assert result.records == 4
    assert result.tail_bytes_ignored == len(tail)


def test_a_payload_over_8_mib_is_invalid_even_when_it_is_all_there() -> None:
    # Con el registro entero y su CRC bueno, solo la longitud lo hace inválido: sin esa regla se leería.
    payload = bytes(records.MAX_PAYLOAD + 1)
    record = raw_record(2, 1, 0, payload)
    with pytest.raises(RecordError):
        decode_record_message(record)
    header = example_bytes("sample.lfz")[:HEADER_END]
    result = scan(io.BytesIO(header + record))
    assert (result.records, result.tail_bytes_ignored) == (0, len(record))


def test_a_payload_of_exactly_8_mib_is_valid() -> None:
    record = raw_record(2, 1, 0, bytes(records.MAX_PAYLOAD))
    assert decode_record_message(record).length == records.MAX_PAYLOAD


def test_an_empty_payload_and_a_key_flag_on_a_configuration_record_are_valid() -> None:
    # protocol.md §1.4: el lector no juzga eso; quien escribe no lo hace.
    header = example_bytes("sample.lfz")[:HEADER_END]
    data = header + raw_record(1, 1, 0, b"") + raw_record(2, 1, 0, b"")
    result = scan(io.BytesIO(data))
    assert (result.records, result.frames, result.tail_bytes_ignored) == (2, 1, 0)


def test_the_reader_does_not_judge_pts() -> None:
    header = example_bytes("sample.lfz")[:HEADER_END]
    data = header + raw_record(2, 1, 500, b"x") + raw_record(2, 0, -7, b"y")
    assert scan(io.BytesIO(data)).records == 2


# --------------------------------------------------------------------------------------------- un registro por mensaje


def test_each_sample_record_decodes_as_a_message() -> None:
    for part, (kind, flags, pts, payload) in zip(sample_parts()[1:], SAMPLE_RECORDS, strict=True):
        info = decode_record_message(part)
        assert (info.kind, info.flags, info.pts_micros, info.length) == (kind, flags, pts, len(payload))
        assert info.size == len(part)


@pytest.mark.parametrize("cut", [lambda r: r[:-1], lambda r: r + b"\x00", lambda r: r[:17]])
def test_a_record_message_must_be_exactly_one_record(cut: object) -> None:
    record = sample_parts()[2]
    with pytest.raises(RecordError):
        decode_record_message(cut(record))  # type: ignore[operator]


def test_a_record_message_with_a_bad_crc_is_rejected() -> None:
    record = bytearray(sample_parts()[2])
    record[-1] ^= 0xFF
    with pytest.raises(RecordError):
        decode_record_message(bytes(record))
