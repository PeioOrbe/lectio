"""Genera los ejemplos sintéticos del protocolo (`pc/fuerza/protocol.md` §5; contrato de la capa B, §11).

Los leen los dos lados —los tests de `:domain` y `:data:strength-remote` en Kotlin y los de `pc/fuerza/tests` en
Python—, así que **no se editan a mano**: se rehacen con

    pc/fuerza/.venv/Scripts/python pc/fuerza/protocol/examples/generar.py

y `tests/test_examples.py` comprueba, byte a byte, que lo que hay en git es lo que sale de aquí.

Solo usa la biblioteca estándar y, a propósito, **no importa `fuerza.records`**: es una segunda escritura del formato
que comprueba a la primera. Si las dos se separan, falla un test y no una sesión de verdad.

Nada de esto es vídeo: los payloads son bytes inventados con la forma de un H.264 en Annex B (el código de inicio y
el tipo de NAL), lo justo para que se reconozcan al mirarlos. El vídeo del usuario no entra nunca en el repositorio.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import struct
import sys
import zlib
from pathlib import Path

MAGIC = b"LFZ1"
# kind (u8), flags (u8), ptsMicros (i64), length (u32), crc32 (u32): 18 bytes, big-endian.
RECORD_HEADER = struct.Struct(">BBqII")

# El JSON de formato del ejemplo, con las claves en el orden del contrato (§11).
HEADER_FIELDS = {
    "format": "LFZ1",
    "sessionId": "sample-0001",
    "codec": "h264",
    "widthPx": 1920,
    "heightPx": 1080,
    "rotationDegrees": 270,
    "mirrored": True,
    "fps": 30,
    "bitrateBps": 8000000,
    "lens": "FRONT",
    "startedAt": "2026-10-16T18:00:00Z",
}

# El mismo JSON copiado del contrato tal cual: si `json.dumps` diera otra cosa, se para aquí y no en el otro lado.
HEADER_JSON = (
    '{"format":"LFZ1","sessionId":"sample-0001","codec":"h264","widthPx":1920,"heightPx":1080,'
    '"rotationDegrees":270,"mirrored":true,"fps":30,"bitrateBps":8000000,"lens":"FRONT",'
    '"startedAt":"2026-10-16T18:00:00Z"}'
)

START_CODE = bytes([0x00, 0x00, 0x00, 0x01])

# (kind, flags, ptsMicros, payload): los cuatro registros del contrato §11.
RECORDS = [
    (1, 0, 0, START_CODE + bytes([0x67, 0x42, 0xC0, 0x1F]) + START_CODE + bytes([0x68, 0xCE, 0x3C, 0x80])),
    (2, 1, 0, START_CODE + bytes([0x65]) + bytes([0x11]) * 32),
    (2, 0, 33333, START_CODE + bytes([0x41]) + bytes([0x22]) * 16),
    (2, 0, 66667, START_CODE + bytes([0x41]) + bytes([0x33]) * 16),
]

# truncated.lfz es sample.lfz sin sus 7 últimos bytes: el registro 4 queda cortado.
TRUNCATED_BY = 7

# La versión del servicio que enseñan hello.json y hello-unauthorized.json (la de `fuerza.__version__`).
SERVICE_VERSION = "0.1.0"
# En upload-status.json el PC tiene los primeros 64 MiB: el tamaño de un trozo de la subida (contrato §4.4).
UPLOAD_STATUS_RECEIVED = 64 * 1024 * 1024


def header_bytes() -> bytes:
    text = json.dumps(HEADER_FIELDS, separators=(",", ":"), ensure_ascii=False)
    if text != HEADER_JSON:
        raise AssertionError(f"el JSON de la cabecera no es el del contrato: {text}")
    data = text.encode("utf-8")
    return MAGIC + struct.pack(">I", len(data)) + data


def record_bytes(kind: int, flags: int, pts_micros: int, payload: bytes) -> bytes:
    crc = zlib.crc32(payload) & 0xFFFFFFFF
    return RECORD_HEADER.pack(kind, flags, pts_micros, len(payload), crc) + payload


def sample_bytes() -> bytes:
    return header_bytes() + b"".join(record_bytes(*record) for record in RECORDS)


def json_file(value: object) -> bytes:
    """Un JSON legible, con salto de línea final y siempre LF: los ficheros se comparan byte a byte."""
    return (json.dumps(value, ensure_ascii=False, indent=2) + "\n").encode("utf-8")


def examples() -> dict[str, bytes]:
    """Todos los ficheros de ejemplo, por nombre; los JSON salen de los mismos bytes que sample.lfz."""
    header = header_bytes()
    records = [record_bytes(*record) for record in RECORDS]
    sample = header + b"".join(records)
    sha = hashlib.sha256(sample).hexdigest()
    # El ack que manda el PC tras los tres primeros registros de sample.lfz.
    after_three = len(header) + sum(len(r) for r in records[:3])
    return {
        "sample.lfz": sample,
        "truncated.lfz": sample[:-TRUNCATED_BY],
        "hello.json": json_file(
            {"service": "lectio-fuerza", "protocol": 1, "version": SERVICE_VERSION, "authorized": True}
        ),
        "hello-unauthorized.json": json_file(
            {"service": "lectio-fuerza", "protocol": 1, "version": SERVICE_VERSION, "authorized": False}
        ),
        "ack.json": json_file({"type": "ack", "records": 3, "bytes": after_three, "lastPtsMicros": 33333}),
        "ack-final.json": json_file(
            {
                "type": "ack",
                "records": 4,
                "bytes": len(sample),
                "lastPtsMicros": 66667,
                "sha256": sha,
                "final": True,
            }
        ),
        "gap.json": json_file({"type": "gap", "afterPtsMicros": 33333}),
        "stop.json": json_file(
            {"type": "stop", "recordedDurationMicros": 66667, "records": 4, "bytes": len(sample)}
        ),
        "error.json": json_file(
            {"type": "error", "code": "bad_record", "message": "registro 3: el CRC32 no cuadra con el payload"}
        ),
        "error-bad-header.json": json_file(
            {"type": "error", "code": "bad_header", "message": "la cabecera no empieza por LFZ1"}
        ),
        "error-storage.json": json_file(
            {"type": "error", "code": "storage", "message": "no se pudo escribir live-1.lfz: no queda espacio"}
        ),
        "error-replaced.json": json_file(
            {"type": "error", "code": "replaced", "message": "otra conexión de esta sesión sustituye a esta"}
        ),
        "upload-status.json": json_file({"received": UPLOAD_STATUS_RECEIVED}),
        "complete.json": json_file({"bytes": len(sample), "sha256": sha}),
        "complete-ok.json": json_file({"ok": True}),
        "complete-mismatch.json": json_file({"error": "mismatch", "received": 0}),
        "unauthorized.json": json_file({"error": "unauthorized"}),
        "forbidden.json": json_file({"error": "forbidden"}),
    }


def write(out_dir: Path) -> list[Path]:
    out_dir.mkdir(parents=True, exist_ok=True)
    written = []
    for name, data in examples().items():
        path = out_dir / name
        path.write_bytes(data)  # en binario: en Windows, el modo texto escribiría CRLF
        written.append(path)
    return written


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Rehace los ejemplos sintéticos del protocolo de la fuerza.")
    parser.add_argument(
        "--out",
        type=Path,
        default=Path(__file__).resolve().parent,
        help="carpeta donde escribirlos (por defecto, la de este script)",
    )
    args = parser.parse_args(argv)
    for path in write(args.out):
        print(f"{path.name}: {path.stat().st_size} bytes")
    return 0


if __name__ == "__main__":
    sys.exit(main())
