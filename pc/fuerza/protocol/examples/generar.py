"""Genera los ejemplos sintéticos del protocolo (`pc/fuerza/protocol.md` §5; contrato de la capa B, §11).

Los leen los dos lados —los tests de `:domain` y `:data:strength-remote` en Kotlin y los de `pc/fuerza/tests` en
Python—, así que **no se editan a mano**: se rehacen con

    pc/fuerza/.venv/Scripts/python pc/fuerza/protocol/examples/generar.py

y `tests/test_examples.py` comprueba, byte a byte, que lo que hay en git es lo que sale de aquí.

Solo usa la biblioteca estándar y, a propósito, **no importa `fuerza.records`**: es una segunda escritura del formato
que comprueba a la primera. Si las dos se separan, falla un test y no una sesión de verdad.

Nada de esto es vídeo: los payloads son bytes inventados con la forma de un H.264 en Annex B (el código de inicio y
el tipo de NAL), lo justo para que se reconozcan al mirarlos. El vídeo del usuario no entra nunca en el repositorio.

Desde la capa D, también los eventos del detector (`protocol.md` §3.4; contrato de la capa D, §1) y los dos guiones
del modo de prueba (§2.1), un JSON compacto por línea. Tampoco importa `fuerza.replay`: es `test_examples.py` quien
comprueba que los dos guiones pasan su validación.

Desde la capa E, los mensajes de los clips (`protocol.md` §2.4), con las dos series de `guion-dos-series.jsonl`. No
importa `fuerza.clips`: `test_examples.py` comprueba que el servicio lee la petición y escribe la respuesta así.

Desde la capa C1, la barra y los discos en la cabecera de `sample.lfz` (§1.2) y las respuestas de `GET …/analysis`
(§2.5): las mismas dos series, como las daría el detector de la C1 —sin `load` y con la técnica a null—. No importa
`fuerza.detector`: `test_examples.py` comprueba que el servicio contesta así.

Desde la capa C2a, la lectura por el grosor de los discos (§3.4): `load-grosor.json`, con sus tres campos nuevos
(`method`, `alternatives` y `previous`), y `guion-grosor.jsonl`, tres series de sentadillas en las que la tableta lee la
primera, arrastra la segunda y pregunta la tercera (contrato de la C2a, §3.4).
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

# El JSON de formato del ejemplo, con las claves en el orden del contrato (§11). Desde la capa C1 de la fase 12 lleva
# también la barra y los discos congelados de la sesión, detrás de `startedAt` (protocol.md §1.2): los del ejemplo del
# contrato de la C1, un par de discos de 20 kg de 450 × 50 mm con su color.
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
    "barWeightKg": 20.0,
    "discs": [{"weightKg": 20.0, "count": 2, "colorArgb": -13939045, "diameterMm": 450, "thicknessMm": 50}],
}

# El mismo JSON copiado del contrato tal cual: si `json.dumps` diera otra cosa, se para aquí y no en el otro lado.
HEADER_JSON = (
    '{"format":"LFZ1","sessionId":"sample-0001","codec":"h264","widthPx":1920,"heightPx":1080,'
    '"rotationDegrees":270,"mirrored":true,"fps":30,"bitrateBps":8000000,"lens":"FRONT",'
    '"startedAt":"2026-10-16T18:00:00Z","barWeightKg":20.0,'
    '"discs":[{"weightKg":20.0,"count":2,"colorArgb":-13939045,"diameterMm":450,"thicknessMm":50}]}'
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

# La versión del servicio que enseñan hello.json, hello-unauthorized.json y hello-replay.json (`fuerza.__version__`).
SERVICE_VERSION = "0.2.0"
# En upload-status.json el PC tiene los primeros 64 MiB: el tamaño de un trozo de la subida (contrato §4.4).
UPLOAD_STATUS_RECEIVED = 64 * 1024 * 1024

# Los cuatro eventos del detector copiados del contrato de la capa D (§1) tal cual: si `json.dumps` diera otra cosa
# —otro orden de claves, un 20 en vez de un 20.0—, se para aquí y no en el otro lado.
ANALYZER_JSON = '{"type":"analyzer","id":"fuerza-0.2+pose-x","thresholdsHash":"h-umbrales-1"}'
REP_JSON = (
    '{"type":"rep","startMicros":12000000,"turnMicros":13900000,"endMicros":15100000,"exercise":"SQUAT",'
    '"exerciseConfidence":0.97,"confidence":0.95,"bottomReached":null,"topReached":true,'
    '"meanConcentricVelocityCmPerS":41.5,"rangeOfMotionCm":null}'
)
LOAD_JSON = (
    '{"type":"load","atMicros":11000000,"leftKg":[20.0,10.0],"rightKg":[20.0,10.0],"confidence":0.93,'
    '"referenceCardVisible":true}'
)
PROGRESS_JSON = '{"type":"progress","analyzedUpToMicros":16000000}'
# La lectura por el grosor copiada del contrato de la C2a (§3.4) tal cual: 60 kg con poca confianza, 50 (20 frente a
# 10 + 5: el mismo ancho) como alternativa, y un toque desde la lectura anterior. Salvo su instante: a los 55 s y no a
# los 40, para que entre las series de `guion-grosor.jsonl` quepa la pausa de cierre de fábrica (abajo).
LOAD_THICKNESS_JSON = (
    '{"type":"load","atMicros":55000000,"leftKg":[20.0],"rightKg":[20.0],"confidence":0.55,'
    '"referenceCardVisible":false,"method":"thickness_v1","alternatives":[{"leftKg":[10.0,5.0],"rightKg":[10.0,5.0],'
    '"probability":0.41},{"leftKg":[20.0,5.0],"rightKg":[20.0,5.0],"probability":0.02}],'
    '"previous":{"atMicros":22000000,"sameConfidence":0.4}}'
)
# Las dos lecturas de `guion-grosor.jsonl` que no son la de arriba, también del contrato (§3.4, líneas 1 y 7).
GROSOR_FIRST_JSON = (
    '{"type":"load","atMicros":3000000,"leftKg":[20.0,10.0],"rightKg":[20.0,10.0],"confidence":0.97,'
    '"referenceCardVisible":false,"method":"thickness_v1","alternatives":[{"leftKg":[20.0,5.0],"rightKg":[20.0,5.0],'
    '"probability":0.02}],"previous":null}'
)
GROSOR_SECOND_JSON = (
    '{"type":"load","atMicros":22000000,"leftKg":[20.0,10.0],"rightKg":[20.0,10.0],"confidence":0.7,'
    '"referenceCardVisible":false,"method":"thickness_v1","alternatives":[{"leftKg":[20.0,5.0],"rightKg":[20.0,5.0],'
    '"probability":0.25}],"previous":{"atMicros":3000000,"sameConfidence":0.99}}'
)

# Los clips (protocol.md §2.4): las dos series de guion-dos-series.jsonl, de la primera rep de cada una a su última. Los
# ids son de mentira, con la forma de los de la tableta (UUID en minúscula). El nombre es el de sample.lfz
# (2026-10-16T18:00:00Z) en un PC con la hora de Madrid, UTC+2 en octubre; el tamaño y el SHA-256, inventados: en los
# ejemplos no hay vídeo.
SET_IDS = ("5d0c7a2e-1b3f-4c6d-8e9f-0a1b2c3d4e01", "5d0c7a2e-1b3f-4c6d-8e9f-0a1b2c3d4e02")
SETS = ((4_000_000, 17_600_000), (45_000_000, 58_600_000))
CLIP_NAME = "20261016_200000-serie-01.mp4"
CLIP_BYTES = 19_604_211
CLIP_SHA256 = hashlib.sha256(CLIP_NAME.encode("ascii")).hexdigest()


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


def compact(value: object) -> str:
    return json.dumps(value, separators=(",", ":"), ensure_ascii=False)


def exactly(value: object, contract: str) -> object:
    """El valor, tras comprobar que en compacto es el texto del contrato."""
    if compact(value) != contract:
        raise AssertionError(f"no es el del contrato: {compact(value)}")
    return value


def jsonl_file(values: list[dict[str, object]]) -> bytes:
    """Un guion: un JSON compacto por línea, cada una con su LF, también la última."""
    return "".join(compact(value) + "\n" for value in values).encode("utf-8")


def rep(
    start: int,
    turn: int,
    end: int,
    exercise: str | None,
    exercise_confidence: float,
    confidence: float,
    bottom: bool | None,
    top: bool | None,
    velocity: float | None,
    range_of_motion: float | None = None,
) -> dict[str, object]:
    """Una `rep` con los campos de `RepObservation`, en su orden (`protocol.md` §3.4)."""
    return {
        "type": "rep",
        "startMicros": start,
        "turnMicros": turn,
        "endMicros": end,
        "exercise": exercise,
        "exerciseConfidence": exercise_confidence,
        "confidence": confidence,
        "bottomReached": bottom,
        "topReached": top,
        "meanConcentricVelocityCmPerS": velocity,
        "rangeOfMotionCm": range_of_motion,
    }


def load(
    at: int,
    left: list[float] | None,
    right: list[float] | None,
    confidence: float,
    card: bool,
) -> dict[str, object]:
    """Una `load` con los campos de `LoadReading`, en su orden (`protocol.md` §3.4)."""
    return {
        "type": "load",
        "atMicros": at,
        "leftKg": left,
        "rightKg": right,
        "confidence": confidence,
        "referenceCardVisible": card,
    }


def thickness_load(
    at: int,
    left: list[float] | None,
    right: list[float] | None,
    confidence: float,
    alternatives: list[tuple[list[float], list[float], float]],
    previous: tuple[int, float] | None,
) -> dict[str, object]:
    """Una `load` de la lectura por el grosor (capa C2a): las nueve claves en su orden (`protocol.md` §3.4), la tarjeta
    siempre en `false` y el `method` de la lectura por el grosor."""
    return {
        **load(at, left, right, confidence, False),
        "method": "thickness_v1",
        "alternatives": [
            {"leftKg": alt_left, "rightKg": alt_right, "probability": probability}
            for alt_left, alt_right, probability in alternatives
        ],
        "previous": None if previous is None else {"atMicros": previous[0], "sameConfidence": previous[1]},
    }


# La pausa de cierre de fábrica de la tableta (`StrengthPreferences.setClosingPauseMillis`): una rep que empieza al
# menos esto después del fin de la anterior abre otra serie. Las series de `guion-grosor.jsonl` quedan a 17,4 s unas de
# otras: con las del contrato (a 7,4 y 6,4 s), el recorrido en el emulador con los ajustes de fábrica daba una sola.
FACTORY_CLOSING_PAUSE_MICROS = 15_000_000
GROSOR_SETS = (4_000_000, 35_000_000, 66_000_000)


def thickness_three_sets() -> list[dict[str, object]]:
    """`guion-grosor.jsonl` (contrato de la C2a, §3.4): dieciocho líneas, tres series de cinco sentadillas con su
    lectura delante. Lo que hace la tableta con ellas, con la pausa de cierre de fábrica: la primera, `DETECTED` 80 kg;
    la segunda, `CARRIED` 80 kg sin preguntar (0,70 es dudosa, pero los mismos discos con 0,99 desde antes de la primera
    serie); la tercera, la pregunta con 60, 50 y 80 kg entre los botones.

    De la del contrato cambian los instantes de la segunda y la tercera serie (a los 35 y a los 66 s, no a los 25 y 45)
    y el de la tercera lectura (55 s, no 40): las series quedan más separadas que la pausa de fábrica."""
    lines = [
        exactly(
            thickness_load(3_000_000, [20.0, 10.0], [20.0, 10.0], 0.97, [([20.0, 5.0], [20.0, 5.0], 0.02)], None),
            GROSOR_FIRST_JSON,
        )
    ]
    lines += two_sets()[1:6]  # las cinco sentadillas de guion-dos-series.jsonl, iguales byte a byte
    lines.append(
        exactly(
            thickness_load(
                22_000_000, [20.0, 10.0], [20.0, 10.0], 0.7, [([20.0, 5.0], [20.0, 5.0], 0.25)], (3_000_000, 0.99)
            ),
            GROSOR_SECOND_JSON,
        )
    )
    lines += squats_from(GROSOR_SETS[1])
    lines.append(thickness_example())
    lines += squats_from(GROSOR_SETS[2])
    first_reps = [line for line in lines if line["type"] == "rep"]
    for before, after in zip(first_reps[4::5], first_reps[5::5]):
        if after["startMicros"] - before["endMicros"] < FACTORY_CLOSING_PAUSE_MICROS:  # type: ignore[operator]
            raise AssertionError("dos series de guion-grosor.jsonl, más cerca que la pausa de cierre de fábrica")
    return lines


def thickness_example() -> dict[str, object]:
    """`load-grosor.json`: la del contrato de la C2a (§3.4), comprobada contra su texto (salvo su instante, arriba)."""
    value = thickness_load(
        55_000_000, [20.0], [20.0], 0.55, [([10.0, 5.0], [10.0, 5.0], 0.41), ([20.0, 5.0], [20.0, 5.0], 0.02)],
        (22_000_000, 0.4),
    )
    return exactly(value, LOAD_THICKNESS_JSON)  # type: ignore[return-value]


def squats_from(first: int) -> list[dict[str, object]]:
    """Cinco sentadillas con el formato de las de `guion-dos-series.jsonl`: cada 2,8 s, con el giro a 1,2 s y el fin a
    2,4 s de su inicio."""
    return [
        rep(start, start + 1_200_000, start + 2_400_000, "SQUAT", 0.97, 0.95, None, True, 41.5)
        for start in (first + 2_800_000 * k for k in range(5))
    ]


def two_sets() -> list[dict[str, object]]:
    """`guion-dos-series.jsonl` (contrato de la capa D, §2.1): dos series de cinco sentadillas, con su lectura delante.

    La primera, con 80 kg (la barra de 20 y 20 + 10 por lado); la segunda, con 90 (20 + 15), y su tercera rep con
    una confianza de 0,55, por debajo de cualquier umbral: el número de reps de esa serie es dudoso. De frente no se
    mide la profundidad, así que `bottomReached` es null.
    """
    lines = [load(3_000_000, [20.0, 10.0], [20.0, 10.0], 0.93, True)]
    for k in range(5):
        start = 4_000_000 + 2_800_000 * k
        lines.append(rep(start, start + 1_200_000, start + 2_400_000, "SQUAT", 0.97, 0.95, None, True, 41.5))
    lines.append(load(40_000_000, [20.0, 15.0], [20.0, 15.0], 0.91, True))
    for k in range(5):
        start = 45_000_000 + 2_800_000 * k
        confidence = 0.55 if k == 2 else 0.95
        lines.append(rep(start, start + 1_200_000, start + 2_400_000, "SQUAT", 0.97, confidence, None, True, 38.0))
    return lines


def pull_ups() -> list[dict[str, object]]:
    """`guion-dominadas.jsonl` (§2.1): seis dominadas, la sexta sin llegar arriba. Sin lecturas: la carga de las
    dominadas es el peso corporal. Sin velocidad: no hay disco con el que poner la escala."""
    lines = []
    for k in range(6):
        start = 5_000_000 + 3_000_000 * k
        lines.append(rep(start, start + 1_500_000, start + 2_600_000, "PULL_UP", 0.96, 0.94, True, k < 5, None))
    return lines


def detected_two_sets() -> list[dict[str, object]]:
    """Los eventos de `analysis-done.json` (protocol.md §2.5): las dos series de cinco sentadillas de
    `guion-dos-series.jsonl` como las daría el detector de la capa C1, que no lee los discos (ningún `load`) ni mide la
    técnica (los cuatro atributos a null), con la tercera rep de la segunda serie dudosa (0,55). Entre medias, los
    `progress` que lo prometen —nunca más allá del inicio de una rep que está por llegar— y, el último, el final: la
    grabación acaba a los 61 s."""
    events: list[dict[str, object]] = []
    for k in range(5):
        start = 4_000_000 + 2_800_000 * k
        events.append(rep(start, start + 1_200_000, start + 2_400_000, "SQUAT", 0.97, 0.95, None, None, None))
    events.append({"type": "progress", "analyzedUpToMicros": 20_000_000})
    events.append({"type": "progress", "analyzedUpToMicros": 44_000_000})
    for k in range(5):
        start = 45_000_000 + 2_800_000 * k
        confidence = 0.55 if k == 2 else 0.95
        events.append(rep(start, start + 1_200_000, start + 2_400_000, "SQUAT", 0.97, confidence, None, None, None))
    events.append({"type": "progress", "analyzedUpToMicros": 61_000_000})
    return events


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
        # El modo de prueba con su token (protocol.md §2.2): lo mismo que hello.json y `replay`, que el de verdad no
        # lleva. Un campo nuevo: `protocol` sigue en 1.
        "hello-replay.json": json_file(
            {"service": "lectio-fuerza", "protocol": 1, "version": SERVICE_VERSION, "authorized": True, "replay": True}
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
        # Los eventos del detector (protocol.md §3.4): legibles como los demás, y en compacto, los del contrato.
        "analyzer.json": json_file(
            exactly({"type": "analyzer", "id": "fuerza-0.2+pose-x", "thresholdsHash": "h-umbrales-1"}, ANALYZER_JSON)
        ),
        "rep.json": json_file(
            exactly(rep(12_000_000, 13_900_000, 15_100_000, "SQUAT", 0.97, 0.95, None, True, 41.5), REP_JSON)
        ),
        "load.json": json_file(exactly(load(11_000_000, [20.0, 10.0], [20.0, 10.0], 0.93, True), LOAD_JSON)),
        "progress.json": json_file(exactly({"type": "progress", "analyzedUpToMicros": 16_000_000}, PROGRESS_JSON)),
        # La lectura por el grosor (capa C2a): la de la tercera serie de guion-grosor.jsonl.
        "load-grosor.json": json_file(thickness_example()),
        # Los guiones del modo de prueba (contrato de la capa D, §2.1, y de la C2a, §3.4).
        "guion-dos-series.jsonl": jsonl_file(two_sets()),
        "guion-dominadas.jsonl": jsonl_file(pull_ups()),
        "guion-grosor.jsonl": jsonl_file(thickness_three_sets()),
        # Los clips (protocol.md §2.4): la petición de las dos series, la respuesta de un PC que corta la primera y no
        # tiene de dónde cortar la segunda, su 404 sin grabación y el borrado de una con dos conexiones y la subida.
        "clips.json": json_file(
            {
                "clips": [
                    {"setId": set_id, "orderIndex": index, "startMicros": start, "endMicros": end}
                    for index, (set_id, (start, end)) in enumerate(zip(SET_IDS, SETS, strict=True))
                ]
            }
        ),
        "clips-cut.json": json_file(
            {
                "clips": [
                    {"setId": SET_IDS[0], "name": CLIP_NAME, "bytes": CLIP_BYTES, "sha256": CLIP_SHA256},
                    {"setId": SET_IDS[1], "missing": True},
                ]
            }
        ),
        "no-recording.json": json_file({"error": "no_recording"}),
        "recording-deleted.json": json_file({"deleted": 4}),
        # La pasada del fichero (protocol.md §2.5, capa C1): terminada, con el analizador de analyzer.json y sus
        # eventos; y a medias, con lo que lleva prometido.
        "analysis-done.json": json_file(
            {
                "state": "done",
                # El de analyzer.json, con el `uncalibrated/` del detector de la C1 delante (protocol.md §3.4).
                "analyzer": {"id": "uncalibrated/fuerza-0.2+pose-x", "thresholdsHash": "h-umbrales-1"},
                "events": detected_two_sets(),
            }
        ),
        "analysis-running.json": json_file({"state": "running", "analyzedUpToMicros": 20_000_000}),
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
