"""Verificación del timing en dispositivo real (docs/08 §7, docs/timing-verification.md).

Cuatro órdenes:

    python scripts/timing/timing_check.py logcat timing.log
        Lee el informe del bloque de calibración (adb logcat -d -s LectioTiming > timing.log),
        recalcula el error medio y el jitter p95 sobre instantes absolutos, lista los ítems que
        no llegaron a verse, enseña el periodo de fotograma medido frente al declarado y da el
        veredicto interno.

    python scripts/timing/timing_check.py video grabacion.mp4 --capture-fps 240 --out cambios.csv
        Busca en la grabación a cámara lenta la marca de la esquina (el cuadrado que alterna
        blanco y negro) y escribe el instante de cada cambio. Necesita OpenCV y NumPy:
        py -m pip install opencv-python numpy
        Si no encuentra bien la marca, pasa --roi x,y,ancho,alto (en píxeles del vídeo) y mira
        la imagen que deja --preview.

    python scripts/timing/timing_check.py compare timing.log cambios.csv
        Empareja cada cambio de la grabación con el ítem que lo produjo y da las dos medidas
        externas (error medio y p95 en fotogramas de pantalla) y el veredicto.

    python scripts/timing/timing_check.py selftest
        Comprueba las partes que no necesitan OpenCV con datos sintéticos.

La tasa de captura manda: muchos móviles guardan la cámara lenta reproducida a 30 fps aunque
cada fotograma sea 1/240 s de tiempo real, así que los instantes salen de contar fotogramas y
dividir por --capture-fps, nunca de las marcas de tiempo del contenedor.
"""

from __future__ import annotations

import argparse
import contextlib
import csv
import io
import math
import random
import re
import statistics
import sys
import tempfile
from pathlib import Path
from dataclasses import dataclass, field

MEAN_LIMIT_FRAMES = 1.0  # docs/08 §7: error medio < 1 fotograma
P95_LIMIT_FRAMES = 1.5  # docs/08 §7: jitter p95 < 1,5 fotogramas

NUM = "(-?[0-9]+)"
HEADER_RE = re.compile(
    "calibration device=(.*) refreshHz=([0-9.]+) frameNanos=([0-9]+) wpm=([0-9]+) items=([0-9]+)"
)
SUMMARY_RE = re.compile(
    "summary eventCount=" + NUM + " meanAbsErrorNanos=" + NUM + " meanSignedErrorNanos=" + NUM
    + " p95AbsErrorNanos=" + NUM + " maxAbsErrorNanos=" + NUM
)
INTERACTIONS_RE = re.compile("interactions=([0-9]+)")
PAUSES_RE = re.compile("pauses=([0-9]+)")
# El periodo de fotograma medido durante el bloque (fase 6). Opcionales, como los dos de arriba: un
# registro anterior no los trae. measuredFrameNanos=-1 es «no se midió».
MEASURED_RE = re.compile("measuredFrameNanos=(-?[0-9]+)")
INTERVALS_RE = re.compile("intervals=([0-9]+)")
VALID_RE = re.compile("framePeriodValid=(true|false)")
ITEM_RE = re.compile("item=" + NUM + " segment=" + NUM + " word=" + NUM + " (.*)")
FIELD_RE = re.compile("([A-Za-z]+)=" + NUM)


# ---------------------------------------------------------------------------- el registro


@dataclass
class Item:
    item: int
    segment: int
    word: int
    nominal: int  # instante nominal desde el inicio del segmento, ns
    actual: int  # instante real desde el inicio del segmento, ns
    nominal_duration: int
    actual_duration: int  # -1 si la aparición la cortó un salto


@dataclass
class Run:
    device: str
    refresh_hz: float
    frame_nanos: int
    wpm: int
    item_count: int
    interactions: int = 0
    pauses: int = 0
    # La mediana de los intervalos entre fotogramas, ns. None si el registro no la trae o vale -1.
    measured_frame_nanos: int | None = None
    # Cuántos intervalos se midieron. None si el registro no lo trae.
    intervals: int | None = None
    # Si el periodo medido cuadra con el declarado (FramePeriodCheck). None si el registro no lo trae.
    frame_period_valid: bool | None = None
    summary: dict = field(default_factory=dict)
    items: list = field(default_factory=list)


def parse_logcat(lines) -> Run:
    """El último bloque de calibración del registro. Admite el formato antiguo, en el que
    `onsetOffsetNanos` ya era el instante real y `actualOnsetNanos` estaba mal calculado."""
    run = None
    for line in lines:
        m = HEADER_RE.search(line)
        if m:
            run = Run(m.group(1), float(m.group(2)), int(m.group(3)), int(m.group(4)), int(m.group(5)))
            touched = INTERACTIONS_RE.search(line)
            run.interactions = int(touched.group(1)) if touched else 0
            stopped = PAUSES_RE.search(line)
            run.pauses = int(stopped.group(1)) if stopped else 0
            measured = MEASURED_RE.search(line)
            if measured and int(measured.group(1)) >= 0:
                run.measured_frame_nanos = int(measured.group(1))
            counted = INTERVALS_RE.search(line)
            run.intervals = int(counted.group(1)) if counted else None
            valid = VALID_RE.search(line)
            run.frame_period_valid = (valid.group(1) == "true") if valid else None
            continue
        if run is None:
            continue
        m = SUMMARY_RE.search(line)
        if m:
            keys = ["eventCount", "meanAbs", "meanSigned", "p95Abs", "maxAbs"]
            run.summary = dict(zip(keys, map(int, m.groups())))
            continue
        m = ITEM_RE.search(line)
        if m:
            fields = {k: int(v) for k, v in FIELD_RE.findall(m.group(4))}
            actual = fields["actualOnsetNanos"] if "onsetErrorNanos" in fields else fields["onsetOffsetNanos"]
            run.items.append(
                Item(
                    item=int(m.group(1)),
                    segment=int(m.group(2)),
                    word=int(m.group(3)),
                    nominal=fields["nominalOnsetNanos"],
                    actual=actual,
                    nominal_duration=fields["nominalDurationNanos"],
                    actual_duration=fields["actualDurationNanos"],
                )
            )
    if run is None:
        raise SystemExit("No hay ningún bloque de calibración en el registro (etiqueta LectioTiming).")
    return run


def read_log(path):
    """Las líneas del registro. PowerShell 5.1 escribe UTF-16 con BOM al volcar con '>', y el
    Bash de Git, UTF-8: se decide por la marca del principio."""
    data = Path(path).read_bytes()
    if data.startswith(bytes([0xFF, 0xFE])) or data.startswith(bytes([0xFE, 0xFF])):
        encoding = "utf-16"
    else:
        encoding = "utf-8-sig"
    return data.decode(encoding, errors="replace").splitlines()


def p95_nearest_rank(values):
    """Percentil 95 por rango más cercano, como TimingRecorder."""
    if not values:
        return 0.0
    ordered = sorted(values)
    rank = math.ceil(0.95 * len(ordered))
    return ordered[max(rank, 1) - 1]


@dataclass
class Stats:
    count: int
    mean_abs: float
    mean_signed: float
    p95_abs: float
    max_abs: float

    def frames(self, frame: float):
        return self.mean_abs / frame, self.p95_abs / frame, self.max_abs / frame

    def passes(self, frame: float) -> bool:
        mean, p95, _ = self.frames(frame)
        return mean < MEAN_LIMIT_FRAMES and p95 < P95_LIMIT_FRAMES


def stats(errors) -> Stats:
    if not errors:
        return Stats(0, 0.0, 0.0, 0.0, 0.0)
    absolute = [abs(e) for e in errors]
    return Stats(
        count=len(errors),
        mean_abs=sum(absolute) / len(absolute),
        mean_signed=sum(errors) / len(errors),
        p95_abs=p95_nearest_rank(absolute),
        max_abs=max(absolute),
    )


def measured_items(run: Run):
    """Las apariciones que cuentan: todas menos la primera de cada segmento, que se muestra en el
    primer fotograma disponible y no tiene instante nominal que comparar."""
    seen_segments = set()
    out = []
    for it in sorted(run.items, key=lambda i: (i.segment, i.actual)):
        if it.segment not in seen_segments:
            seen_segments.add(it.segment)
            continue
        out.append(it)
    return out


def report_frame_period(run: Run):
    """El periodo de fotograma medido frente al declarado (docs/timing-verification.md, cabecera).
    No cambia el veredicto: framePeriodValid no entra en timingValid. Pero si el refresco declarado
    no es el real, frameNanos miente, y con él todos los milisegundos y fotogramas del informe.
    Un registro anterior a la fase 6 no trae los campos y no se dice nada."""
    frame = run.frame_nanos
    if run.measured_frame_nanos is not None:
        measured = run.measured_frame_nanos
        deviation = f" ({(measured - frame) / frame:+.1%})" if frame > 0 else ""
        intervals = "?" if run.intervals is None else run.intervals
        print(
            f"Periodo de fotograma medido: {measured / 1e6:.3f} ms frente a {frame / 1e6:.3f} ms declarados"
            f"{deviation}, sobre {intervals} intervalos"
        )
    elif run.frame_period_valid is not None or run.intervals is not None:
        print("Periodo de fotograma medido: no se midió (measuredFrameNanos=-1)")
    if run.frame_period_valid is False:
        if run.measured_frame_nanos is None:
            print("AVISO: sin periodo medido no se puede comprobar que el refresco declarado sea el real.")
        else:
            print("AVISO: framePeriodValid=false: el periodo medido se separa más de un 2 % del declarado o se")
            print("midieron menos de 20 intervalos. Si el refresco declarado no es el real, los milisegundos y")
            print("los fotogramas de este informe están en otra escala. No cambia el veredicto interno.")


def report_logcat(run: Run) -> bool:
    frame = run.frame_nanos
    print(f"Dispositivo: {run.device}   refresco {run.refresh_hz:.2f} Hz   fotograma {frame / 1e6:.3f} ms")
    report_frame_period(run)
    print(f"Bloque: {run.item_count} ítems a {run.wpm} WPM; {len(run.items)} apariciones registradas")
    if run.interactions or run.pauses:
        print(f"AVISO: {run.interactions} interacciones y {run.pauses} pausas del reloj (toque, panel, diálogo de")
        print("salir o de atajos, segundo plano). La grabación cuenta el tiempo parado y el registro no: esa")
        print("grabación no se puede comparar. Repite sin tocar la pantalla.")
    segments = sorted({i.segment for i in run.items})
    if len(segments) > 1:
        print(f"AVISO: {len(segments)} segmentos: se cambió la velocidad durante el bloque. Repite sin tocar nada.")
    shown = {i.item for i in run.items}
    skipped = [i for i in range(run.item_count) if i not in shown]
    if skipped:
        print(f"Ítems que no llegaron a verse (un tirón más largo que su duración): {skipped}")
    held = [i for i in run.items if i.actual_duration > i.nominal_duration + frame]
    if held:
        worst = sorted(held, key=lambda i: i.actual_duration - i.nominal_duration, reverse=True)[:5]
        text = ", ".join(f"{i.item} ({i.actual_duration / 1e6:.0f} ms de {i.nominal_duration / 1e6:.0f})" for i in worst)
        print(f"Ítems que se quedaron más de un fotograma de más: {len(held)}; los peores: {text}")
    s = stats([i.actual - i.nominal for i in measured_items(run)])
    mean, p95, worst = s.frames(frame)
    print(
        f"Interno, {s.count} apariciones: error medio {mean:.3f} fot. ({s.mean_abs / 1e6:.2f} ms), "
        f"p95 {p95:.3f} fot. ({s.p95_abs / 1e6:.2f} ms), máximo {worst:.2f} fot., "
        f"con signo {s.mean_signed / 1e6:+.2f} ms"
    )
    if run.summary:
        drift = abs(run.summary["p95Abs"] - s.p95_abs) / 1e6
        if drift > 0.01:
            print(f"AVISO: el p95 recalculado difiere del de la app en {drift:.3f} ms")
    ok = s.passes(frame)
    verdict = "PASA" if ok else "NO PASA"
    print(f"Veredicto interno ({MEAN_LIMIT_FRAMES} y {P95_LIMIT_FRAMES} fotogramas): {verdict}")
    print("El interno solo dice lo que vio el reloj de fotogramas; la verificación es la del vídeo (orden compare).")
    return ok


# ---------------------------------------------------------------------------- la marca en el vídeo


def detect_transitions(luma, capture_fps: float, low=0.35, high=0.65):
    """Instantes (s) de cada cambio de la marca en una serie de luminancias, uno por fotograma de
    cámara. Umbrales con histéresis entre el oscuro y el claro de la serie, e interpolación lineal
    del cruce del punto medio para bajar del fotograma de cámara."""
    if len(luma) < 3:
        return []
    ordered = sorted(luma)
    dark = ordered[int(0.05 * (len(ordered) - 1))]
    bright = ordered[int(0.95 * (len(ordered) - 1))]
    span = bright - dark
    if span <= 0:
        return []
    lo = dark + low * span
    hi = dark + high * span
    mid = dark + 0.5 * span
    state = luma[0] >= mid
    out = []
    for j in range(1, len(luma)):
        flips = (not state and luma[j] >= hi) or (state and luma[j] <= lo)
        if not flips:
            continue
        state = not state
        k = j
        # el cruce del punto medio, hacia atrás desde donde se confirmó
        while k > 1 and ((luma[k - 1] >= mid) == state):
            k -= 1
        a, b = luma[k - 1], luma[k]
        frac = 0.0 if b == a else min(max((mid - a) / (b - a), 0.0), 1.0)
        out.append((k - 1 + frac) / capture_fps)
    return out


def expected_transitions(run: Run):
    """Los cambios que la marca tiene que hacer, en orden: la aparición del primer ítem (fondo a
    blanco) y cada paso entre dos ítems vistos seguidos de distinta paridad. Un ítem saltado entre
    dos del mismo color no cambia la marca."""
    shown = sorted(run.items, key=lambda i: (i.segment, i.actual))
    out = []
    previous = None
    for it in shown:
        if previous is None or previous.item % 2 != it.item % 2:
            out.append(it)
        previous = it
    return out


def match(expected, video_times, period_s):
    """Empareja cada cambio esperado con uno del vídeo. El vídeo puede traer cambios de más (la
    pantalla de ajustes, el aviso del sistema, el resumen): se prueba cada uno de los primeros como
    origen y se queda el que más emparejamientos deja a menos de medio periodo. Se empareja con el
    instante que registró la app y no con el nominal: así un ítem que salió tarde se empareja y
    cuenta como error grande, en lugar de quedarse fuera y esconderlo."""
    if not expected or not video_times:
        return 0.0, []
    base = [(e.actual - expected[0].actual) / 1e9 for e in expected]
    tolerance = period_s / 2
    best = (-1, 0.0, [])
    for start in video_times[: min(len(video_times), 60)]:
        pairs = []
        j = 0
        for idx, t in enumerate(base):
            target = start + t
            while j < len(video_times) and video_times[j] < target - tolerance:
                j += 1
            if j < len(video_times) and abs(video_times[j] - target) <= tolerance:
                pairs.append((idx, video_times[j]))
                j += 1
        if len(pairs) > best[0]:
            best = (len(pairs), start, pairs)
    return best[1], best[2]


def report_compare(run: Run, video_times, period_s=None) -> bool:
    frame = run.frame_nanos
    if len({i.segment for i in run.items}) > 1 or run.interactions or run.pauses:
        raise SystemExit(
            "El reloj paró o hubo interacciones (toque, panel, diálogo, velocidad): repite la grabación sin tocar nada."
        )
    expected = expected_transitions(run)
    period = period_s if period_s else 60.0 / run.wpm
    origin, pairs = match(expected, video_times, period)
    print(f"Cambios esperados {len(expected)}, en el vídeo {len(video_times)}, emparejados {len(pairs)}")
    if len(pairs) < 0.9 * len(expected):
        print("AVISO: menos del 90 % emparejado. Revisa la región de la marca (--roi) y --capture-fps.")
    if not pairs:
        return False
    # La latencia entre el reloj y lo que enseña la pantalla es constante y no es un error: se
    # quita con la mediana de (vídeo − registro) de todos los cambios menos el primero, que es la
    # aparición del primer ítem y no tiene instante nominal (se muestra en el primer fotograma).
    # Alinear en un solo cambio sumaba su desfase a todos los demás.
    rest = pairs[1:] or pairs
    offset = statistics.median(t * 1e9 - expected[i].actual for i, t in rest)
    vs_nominal = [t * 1e9 - offset - expected[i].nominal for i, t in rest]
    vs_record = [t * 1e9 - offset - expected[i].actual for i, t in rest]
    i0, t0 = pairs[0]
    first_shift = (t0 * 1e9 - offset - expected[i0].actual) / frame
    print(f"Primer cambio (ítem {expected[i0].item}) frente al reloj: {first_shift:+.2f} fot. (diagnóstico, no cuenta)")
    presentation = stats(vs_nominal)
    record = stats(vs_record)
    mean, p95, worst = presentation.frames(frame)
    print(
        f"Externo, presentación frente a lo nominal: error medio {mean:.3f} fot., p95 {p95:.3f} fot., "
        f"máximo {worst:.2f} fot., con signo {presentation.mean_signed / 1e6:+.2f} ms"
    )
    rmean, rp95, _ = record.frames(frame)
    print(f"Registro frente a pantalla: error medio {rmean:.3f} fot., p95 {rp95:.3f} fot. (debe ser pequeño y sin deriva)")
    ok = presentation.passes(frame)
    print(f"Veredicto ({MEAN_LIMIT_FRAMES} y {P95_LIMIT_FRAMES} fotogramas): {'PASA' if ok else 'NO PASA'}")
    return ok


def read_transitions(path):
    with open(path, newline="", encoding="utf-8") as f:
        return [float(row["seconds"]) for row in csv.DictReader(f)]


def video_luminance(path, capture_fps, roi, preview):
    try:
        import cv2  # noqa: PLC0415
        import numpy as np  # noqa: PLC0415
    except ImportError:
        raise SystemExit("Hace falta OpenCV y NumPy: py -m pip install opencv-python numpy")
    cap = cv2.VideoCapture(path)
    if not cap.isOpened():
        raise SystemExit(f"No se puede abrir {path}")
    if roi is None:
        roi = find_marker(cap, np)
        cap.release()
        cap = cv2.VideoCapture(path)
    x, y, w, h = roi
    luma = []
    shot = None
    while True:
        ok, frame = cap.read()
        if not ok:
            break
        patch = frame[y : y + h, x : x + w]
        luma.append(float(cv2.cvtColor(patch, cv2.COLOR_BGR2GRAY).mean()))
        if shot is None and len(luma) == int(capture_fps * 5):
            shot = frame.copy()
    cap.release()
    if preview and shot is not None:
        cv2.rectangle(shot, (x, y), (x + w, y + h), (0, 0, 255), 3)
        cv2.imwrite(preview, shot)
        print(f"Región de la marca en {preview}: comprueba que el recuadro rojo está dentro del cuadrado.")
    print(f"{len(luma)} fotogramas; región {x},{y},{w},{h}")
    return luma


def find_marker(cap, np):
    """La región que más cambia entre claro y oscuro en todo el vídeo: la marca alterna entera cada
    150 ms, la palabra solo en parte. Se trabaja a 1/4 de resolución y por bloques de 4 píxeles."""
    import cv2  # noqa: PLC0415

    count = 0
    mean = None
    m2 = None
    scale = 4
    while True:
        ok, frame = cap.read()
        if not ok:
            break
        gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
        small = cv2.resize(gray, (gray.shape[1] // scale, gray.shape[0] // scale)).astype(np.float64)
        count += 1
        if mean is None:
            mean = np.zeros_like(small)
            m2 = np.zeros_like(small)
        delta = small - mean
        mean += delta / count
        m2 += delta * (small - mean)
    if count < 2:
        raise SystemExit("El vídeo no tiene fotogramas suficientes.")
    std = np.sqrt(m2 / (count - 1))
    block = 4
    rows, cols = std.shape[0] // block, std.shape[1] // block
    grid = std[: rows * block, : cols * block].reshape(rows, block, cols, block).mean(axis=(1, 3))
    r, c = np.unravel_index(np.argmax(grid), grid.shape)
    strong = grid >= 0.7 * grid[r, c]
    r0, r1, c0, c1 = r, r, c, c
    while r0 > 0 and strong[r0 - 1, c]:
        r0 -= 1
    while r1 < rows - 1 and strong[r1 + 1, c]:
        r1 += 1
    while c0 > 0 and strong[r, c0 - 1]:
        c0 -= 1
    while c1 < cols - 1 and strong[r, c1 + 1]:
        c1 += 1
    x0, y0 = c0 * block * scale, r0 * block * scale
    w, h = (c1 - c0 + 1) * block * scale, (r1 - r0 + 1) * block * scale
    # un margen del 20 % por dentro, lejos del borde de la marca
    return (x0 + w // 5, y0 + h // 5, max(w * 3 // 5, 2), max(h * 3 // 5, 2))


# ---------------------------------------------------------------------------- autoprueba


def synthetic_run(items=201, wpm=400, frame_nanos=16_666_667):
    """Como el emulador el 19-09-2026: un tirón deja el ítem 10 en pantalla, salta el 11, el 12
    sale 100 ms tarde y el 13, 60 ms; después la línea temporal absoluta se recupera sola."""
    period = 60_000_000_000 // wpm
    late = {12: 100_000_000, 13: 60_000_000}
    run = Run("sintético", 1e9 / frame_nanos, frame_nanos, wpm, items)
    for i in range(items):
        if i == 11:
            continue
        nominal = i * period
        actual = round((nominal + late.get(i, 0)) / frame_nanos) * frame_nanos
        run.items.append(Item(i, 0, i, nominal, actual, period, period))
    return run


def synthetic_luma(run: Run, capture_fps=240.0, latency=0.031, lead_in=4.0, seed=3, first_early=0.0):
    """Una serie de luminancias como la de una grabación: fondo oscuro, un tramo claro espurio
    antes (el aviso del sistema), la marca durante el bloque y la pantalla final. Con
    [first_early], el primer ítem aparece esos segundos antes de su instante, como cuando se
    dibujaba en el fotograma de la recomposición."""
    rng = random.Random(seed)
    shown = sorted(run.items, key=lambda i: i.actual)
    start = lead_in + latency
    end = start + shown[-1].actual / 1e9 + 0.15
    total = end + 2.0
    luma = []
    for k in range(int(total * capture_fps)):
        t = k / capture_fps
        if 1.0 <= t < 1.4:
            level = 230.0  # algo claro que no es la marca
        elif start - first_early <= t < start:
            level = 245.0  # el primer ítem, adelantado
        elif start <= t < end:
            elapsed = (t - start) * 1e9
            current = None
            for it in shown:
                if it.actual <= elapsed:
                    current = it
                else:
                    break
            level = 245.0 if current is not None and current.item % 2 == 0 else 6.0
        else:
            level = 11.0
        luma.append(level + rng.gauss(0, 3))
    return luma


def selftest():
    run = synthetic_run()
    assert 11 not in {i.item for i in run.items}
    s = stats([i.actual - i.nominal for i in measured_items(run)])
    assert s.count == 199, s.count
    assert p95_nearest_rank([1, 2, 3, 4, 5, 6, 7, 8, 9, 30]) == 30
    assert p95_nearest_rank(list(range(1, 101))) == 95

    expected = expected_transitions(run)
    # 200 ítems vistos; el 10 y el 12 son pares, así que el paso 10 → 12 no cambia la marca
    assert len(expected) == 200 - 1, len(expected)
    assert 12 not in {e.item for e in expected}

    luma = synthetic_luma(run)
    video = detect_transitions(luma, 240.0)
    assert len(video) >= len(expected), (len(video), len(expected))
    origin, pairs = match(expected, video, 60.0 / run.wpm)
    assert len(pairs) == len(expected), (len(pairs), len(expected))
    first_video = pairs[0][1]
    first = expected[pairs[0][0]]
    worst = max(abs((t - first_video) * 1e9 - (expected[i].actual - first.actual)) for i, t in pairs)
    # la cámara resuelve 4,17 ms; con interpolación y ruido, menos de un fotograma de cámara
    assert worst < 1e9 / 240, worst
    # el 12 no cambia la marca (el 11 se saltó y el 10 y el 12 son blancos): solo lo dice el registro.
    # El 13 sí: se empareja y su error frente a lo nominal aparece entero, en vez de quedarse fuera
    late = next((i, t) for i, t in pairs if expected[i].item == 13)
    late_error = (late[1] - first_video) * 1e9 - (expected[late[0]].nominal - first.nominal)
    assert abs(late_error - 60_000_000) < 17_000_000, late_error

    # un móvil perfecto con el primer ítem adelantado dos fotogramas y 31 ms de latencia constante
    # tiene que pasar: la alineación no puede depender de ese primer cambio
    for early in (0.0, 2 / 60):
        video = detect_transitions(synthetic_luma(run, first_early=early), 240.0)
        assert report_compare(run, video), early

    lines = [
        "I LectioTiming: calibration device=Prueba refreshHz=60.0 frameNanos=16666667 wpm=400 items=3 interactions=0 pauses=1",
        "I LectioTiming: summary eventCount=2 meanAbsErrorNanos=1 meanSignedErrorNanos=1 p95AbsErrorNanos=1 maxAbsErrorNanos=1 meanAbsFrames=0.1 p95Frames=0.1 valid=true",
        "I LectioTiming: item=0 segment=0 word=0 nominalOnsetNanos=0 actualOnsetNanos=0 onsetErrorNanos=0 nominalDurationNanos=150000000 actualDurationNanos=150000000",
        "I LectioTiming: item=1 segment=0 word=1 nominalOnsetNanos=150000000 actualOnsetNanos=150000001 onsetErrorNanos=1 nominalDurationNanos=150000000 actualDurationNanos=150000000",
        "I LectioTiming: item=2 segment=0 word=2 nominalOnsetNanos=300000000 actualOnsetNanos=300000001 onsetErrorNanos=1 nominalDurationNanos=150000000 actualDurationNanos=-1",
        # formato antiguo: onsetOffsetNanos era el instante real
        "I LectioTiming: item=2 segment=0 word=2 nominalOnsetNanos=300000000 actualOnsetNanos=600000001 onsetOffsetNanos=300000001 nominalDurationNanos=150000000 actualDurationNanos=-1",
    ]
    parsed = parse_logcat(lines)
    assert [i.actual for i in parsed.items] == [0, 150000001, 300000001, 300000001]
    assert parsed.summary["p95Abs"] == 1
    assert parsed.pauses == 1 and parsed.interactions == 0
    # una cabecera anterior a la fase 6, sin el periodo medido: los tres campos son None
    assert parsed.measured_frame_nanos is None, parsed.measured_frame_nanos
    assert parsed.intervals is None and parsed.frame_period_valid is None
    old_report = quiet_report(parsed)
    assert "Periodo de fotograma" not in old_report[1] and "framePeriodValid" not in old_report[1]

    # la cabecera completa, como la escribe CalibrationReport
    header = lines[0] + " measuredFrameNanos=16700000 intervals=180 framePeriodValid=true"
    full = parse_logcat([header] + lines[1:])
    assert full.measured_frame_nanos == 16_700_000, full.measured_frame_nanos
    assert full.intervals == 180 and full.frame_period_valid is True
    ok, text = quiet_report(full)
    assert "16.700 ms frente a 16.667 ms declarados (+0.2%), sobre 180 intervalos" in text, text
    assert "AVISO: framePeriodValid" not in text

    # un display al doble del ritmo declarado: aviso, pero el veredicto no cambia
    doubled = parse_logcat([lines[0] + " measuredFrameNanos=8333333 intervals=180 framePeriodValid=false"] + lines[1:])
    assert doubled.frame_period_valid is False
    doubled_ok, doubled_text = quiet_report(doubled)
    assert "AVISO: framePeriodValid=false" in doubled_text, doubled_text
    assert "(-50.0%)" in doubled_text, doubled_text
    assert doubled_ok == ok

    # -1 es «no se midió»: None, y el informe lo dice sin inventar una desviación
    unmeasured = parse_logcat([lines[0] + " measuredFrameNanos=-1 intervals=0 framePeriodValid=false"] + lines[1:])
    assert unmeasured.measured_frame_nanos is None, unmeasured.measured_frame_nanos
    assert unmeasured.intervals == 0 and unmeasured.frame_period_valid is False
    unmeasured_ok, unmeasured_text = quiet_report(unmeasured)
    assert "no se midió" in unmeasured_text, unmeasured_text
    assert "frente a" not in unmeasured_text
    assert unmeasured_ok == ok

    # el registro volcado desde PowerShell 5.1 (UTF-16 con BOM), con BOM UTF-8 o sin nada
    text = chr(10).join(lines)
    with tempfile.TemporaryDirectory() as folder:
        for name, encoding in (("a.log", "utf-16"), ("b.log", "utf-8-sig"), ("c.log", "utf-8")):
            path = Path(folder) / name
            path.write_bytes(text.encode(encoding))
            assert len(parse_logcat(read_log(path)).items) == 4, encoding
    print("selftest: todo bien")


def quiet_report(run: Run):
    """report_logcat sin escribir en la consola: el veredicto y lo que habría impreso."""
    out = io.StringIO()
    with contextlib.redirect_stdout(out):
        ok = report_logcat(run)
    return ok, out.getvalue()


# ---------------------------------------------------------------------------- órdenes


def main(argv=None):
    parser = argparse.ArgumentParser(description="Verificación del timing (docs/08 §7).")
    sub = parser.add_subparsers(dest="command", required=True)
    p_log = sub.add_parser("logcat", help="informe interno del bloque de calibración")
    p_log.add_argument("log")
    p_video = sub.add_parser("video", help="cambios de la marca en la grabación")
    p_video.add_argument("video")
    p_video.add_argument("--capture-fps", type=float, default=240.0)
    p_video.add_argument("--roi", help="x,y,ancho,alto de la marca en píxeles del vídeo")
    p_video.add_argument("--out", default="cambios.csv")
    p_video.add_argument("--preview", default="marca.png")
    p_cmp = sub.add_parser("compare", help="compara la grabación con el registro")
    p_cmp.add_argument("log")
    p_cmp.add_argument("transitions")
    sub.add_parser("selftest", help="comprueba las partes sin OpenCV")
    args = parser.parse_args(argv)

    if args.command == "logcat":
        ok = report_logcat(parse_logcat(read_log(args.log)))
        return 0 if ok else 1
    if args.command == "video":
        roi = tuple(int(v) for v in args.roi.split(",")) if args.roi else None
        luma = video_luminance(args.video, args.capture_fps, roi, args.preview)
        times = detect_transitions(luma, args.capture_fps)
        with open(args.out, "w", newline="", encoding="utf-8") as f:
            writer = csv.writer(f)
            writer.writerow(["seconds"])
            for t in times:
                writer.writerow([f"{t:.6f}"])
        print(f"{len(times)} cambios en {args.out}")
        return 0
    if args.command == "compare":
        run = parse_logcat(read_log(args.log))
        ok = report_compare(run, read_transitions(args.transitions))
        return 0 if ok else 1
    selftest()
    return 0


if __name__ == "__main__":
    sys.exit(main())
