"""Dónde está la barra (contrato de la C2a, §4.3): la escala por los hombros, las candidatas desde el agarre, la búsqueda
de las pilas y de las mangas, y volver a encontrar una zona.

Una **zona** es una posición de la barra **en los soportes**: su recta, su centro, su escala `H` con su tolerancia, y lo
que hay a cada lado (una pila o una manga). Una **candidata** nace de un agarre quieto, y no dice que la barra esté en
los soportes; una **confirmada**, sí (la soltó y no se movió, o la sacó hacia arriba). Lo que hace cada una lo lleva
`reader.py`; aquí está lo que se busca en la imagen.

La escala del cuerpo es la distancia entre los dos hombros, **no el torso**: en la banca vista desde los pies el torso
sale escorzado unas cinco veces, y los hombros quedan de través a la cámara tanto de pie como tumbado.
"""

from __future__ import annotations

import math
import statistics
from dataclasses import dataclass

import numpy as np

from ...config import DiscReaderSettings
from ..pose import LEFT_SHOULDER, LEFT_WRIST, RIGHT_SHOULDER, RIGHT_WRIST, Seen
from .geometry import Line, derivative, parabola_peak, rectify
from .track import MICROS, SideRef, side_line_s

# Las cifras de la búsqueda están todas en `config.DiscReaderSettings` (en el `thresholdsHash`). Las que no venían en el
# contrato, con su porqué: una manga mide unos 5 px de semialtura y un 10 % es medio píxel, lo que baila la rejilla de
# alturas (`run_height_floor_px`); la manga es coherente «a lo largo de» `sleeve_coverage` de su largo, no de seguido,
# así que unas columnas sueltas que no casan —el ruido de un clave, un reflejo— no la cortan (`sleeve_gap_columns`); y
# el eje de una barra olímpica (28,5 mm) se busca, con la escala del cuerpo, que es mala, en `shaft_search_h` alturas de
# disco esperadas.


@dataclass(frozen=True)
class Grip:
    """Un agarre quieto (§4.3, paso 2): las dos muñecas de izquierda a derecha de la imagen y la escala de los
    hombros."""

    pts: int
    left: tuple[float, float]
    right: tuple[float, float]
    shoulders: float


class GripWatch:
    """El agarre quieto: `grip_still_seconds` seguidos con la postura aceptada, las dos muñecas a la vista, separadas
    entre 0,8 y 4 hombros, casi horizontales y quietas. Da un `Grip` una vez por agarre."""

    def __init__(self, settings: DiscReaderSettings) -> None:
        self._settings = settings
        self._run: list[tuple[int, tuple[float, float], tuple[float, float], float | None]] = []
        self._used = False

    def reset(self) -> None:
        self._run = []
        self._used = False

    def feed(self, pts: int, seen: Seen) -> Grip | None:
        frame = _grip_frame(seen, self._settings.keypoint_min_score)
        if frame is None:
            self.reset()
            return None
        left, right, shoulders = frame
        if self._run and not self._continues(left, right, shoulders):
            self.reset()
        self._run.append((pts, left, right, shoulders))
        known = [value for _, _, _, value in self._run if value is not None]
        if not known or not self._fits(left, right, statistics.median(known)):
            self.reset()
            return None
        if self._used or pts - self._run[0][0] < self._settings.grip_still_seconds * MICROS:
            return None
        self._used = True
        return Grip(pts, left, right, statistics.median(known))

    def _continues(self, left: tuple[float, float], right: tuple[float, float], shoulders: float | None) -> bool:
        known = [value for _, _, _, value in self._run if value is not None] + (
            [shoulders] if shoulders is not None else [])
        if not known:
            return False
        limit = self._settings.grip_still_shoulders * statistics.median(known)
        _, first_left, first_right, _ = self._run[0]
        return math.dist(left, first_left) <= limit and math.dist(right, first_right) <= limit

    def _fits(self, left: tuple[float, float], right: tuple[float, float], shoulders: float) -> bool:
        low, high = self._settings.grip_wrist_span_shoulders
        span = math.dist(left, right)
        if not low * shoulders <= span <= high * shoulders:
            return False
        tilt = math.degrees(math.atan2(abs(right[1] - left[1]), abs(right[0] - left[0])))
        return tilt <= self._settings.line_max_tilt_deg


def _grip_frame(seen: Seen, min_score: float) -> tuple[tuple[float, float], tuple[float, float], float | None] | None:
    pose = seen.pose
    if pose is None:
        return None
    a = pose.visible(LEFT_WRIST, min_score)
    b = pose.visible(RIGHT_WRIST, min_score)
    if a is None or b is None:
        return None
    left, right = (a, b) if a[0] <= b[0] else (b, a)
    return left, right, shoulder_width(seen, min_score)


def shoulder_width(seen: Seen, min_score: float = 0.3) -> float | None:
    """`A`: la distancia entre los dos hombros, con los dos a la vista (§4.3, paso 1)."""
    if seen.pose is None:
        return None
    a = seen.pose.visible(LEFT_SHOULDER, min_score)
    b = seen.pose.visible(RIGHT_SHOULDER, min_score)
    if a is None or b is None:
        return None
    distance = math.dist(a, b)
    return distance if distance > 0.0 else None


# --------------------------------------------------------------------------------------------- las pilas


@dataclass(frozen=True)
class StackHit:
    """Una pila encontrada a un lado: de su anclaje (el collarín, su extremo interior) a su extremo exterior, hacia
    fuera, con su semialtura y su eje respecto a la recta de la búsqueda, y la puntuación sumada."""

    anchor_s: float
    outer_s: float
    half_px: float
    axis_t: float
    score: float


def find_stack(
    image: np.ndarray,
    line: Line,
    sign: int,
    reach: tuple[float, float],
    half: tuple[float, float],
    axis: tuple[float, float],
    settings: DiscReaderSettings,
    offset: tuple[float, float] = (0.0, 0.0),
    coarse_step: float | None = None,
) -> StackHit | None:
    """Busca una pila hacia fuera (`reach`, de dónde a dónde) con la semialtura en `half` y el eje en `axis` (§4.3,
    paso 3): por columna, `G(t0 − h) + G(t0 + h)` con `G = |∂A/∂t|`, primero en una rejilla gruesa y después fina;
    una pila es una racha de columnas cuya mejor puntuación pasa de `stack_score_ratio` veces la mediana de `G`, con
    `h` y `t0` coherentes, de `stack_min_px` como poco. Se queda la de más puntuación sumada."""
    columns = np.arange(math.floor(reach[0]), math.ceil(reach[1]) + 1, 1.0)
    if columns.size < 2 or half[1] <= 0.0:
        return None
    coarse_step = settings.search_coarse_px if coarse_step is None else coarse_step
    rows = np.arange(math.floor(axis[0] - half[1]) - 2, math.ceil(axis[1] + half[1]) + 3, 1.0)
    crop = rectify(image, line, side_line_s(sign, columns), rows, offset)
    signed = derivative(crop, axis=0)
    signed = np.where(np.isfinite(signed), signed, 0.0)
    gradient = np.abs(signed)
    finite = gradient[1:-1]
    baseline = float(np.median(finite)) if finite.size else 0.0
    baseline = max(baseline, 0.5)
    heights = np.arange(max(1.0, half[0]), half[1] + 1e-9, coarse_step)
    centers = np.arange(axis[0], axis[1] + 1e-9, coarse_step)
    if heights.size == 0 or centers.size == 0:
        return None
    hh, cc = np.meshgrid(heights, centers, indexing="ij")
    score = _pair_score(gradient, rows[0], hh, cc)  # (h, t0, columna)
    flat = score.reshape(-1, columns.size)
    best = np.argmax(flat, axis=0)
    best_h = hh.reshape(-1)[best]
    best_c = cc.reshape(-1)[best]
    # Fina, columna a columna, alrededor de la mejor gruesa.
    fine_height, fine_center = settings.search_fine_height_px, settings.search_fine_center_px
    fine_h = np.arange(-fine_height[0], fine_height[0] + 1e-9, fine_height[1])
    fine_c = np.arange(-fine_center[0], fine_center[0] + 1e-9, fine_center[1])
    dh, dc = np.meshgrid(fine_h, fine_c, indexing="ij")
    # Sin salirse de lo que se pidió: la escala de una zona tiene su tolerancia, y una barra más lejos no es la suya.
    h_grid = np.clip(best_h[:, None, None] + dh[None], max(1.0, half[0]), half[1])
    c_grid = np.clip(best_c[:, None, None] + dc[None], axis[0], axis[1])
    fine = _pair_score_columns(gradient, rows[0], h_grid, c_grid)  # (columna, h, t0)
    flat_fine = fine.reshape(columns.size, -1)
    pick = np.argmax(flat_fine, axis=1)
    col_score = flat_fine[np.arange(columns.size), pick]
    col_h = h_grid.reshape(columns.size, -1)[np.arange(columns.size), pick]
    col_c = c_grid.reshape(columns.size, -1)[np.arange(columns.size), pick]
    # Los dos bordes, cada uno: con la suma sola, un borde fuerte (el de la manga, el de un brazo) haría pila con
    # cualquier cosa a la distancia buscada.
    weakest = np.minimum(
        _edge_at(gradient, rows[0], col_c - col_h), _edge_at(gradient, rows[0], col_c + col_h)
    )
    # Y de signos contrarios: una pila es una banda que se distingue del fondo por arriba y por abajo en el mismo
    # sentido (oscura sobre claro, o al revés); dos crestas de la textura del fondo, no.
    banded = _edge_at(signed, rows[0], col_c - col_h) * _edge_at(signed, rows[0], col_c + col_h) < 0.0
    # Y que la banda lo sea de verdad: lo de dentro, distinto de lo de justo encima y de lo de justo debajo, en el mismo
    # sentido y en al menos la mitad de lo que miden sus bordes. El borde de una manga y una cresta de la textura a la
    # distancia buscada pasan las dos pruebas de arriba, y por dentro son fondo, como por fuera.
    contrast = _band_contrast(crop, rows[0], col_h, col_c)
    strength = 0.5 * col_score / 2.0
    banded &= (np.abs(contrast[0]) >= strength) & (np.abs(contrast[1]) >= strength) & \
        (contrast[0] * contrast[1] > 0.0)
    passing = (col_score > settings.stack_score_ratio * baseline) & \
        (weakest > 0.5 * settings.stack_score_ratio * baseline) & banded
    runs = _runs(passing, col_h, col_c, settings.stack_run_height, settings.stack_run_center_px,
                 settings.run_height_floor_px)
    best_run = None
    for start, end, _ in runs:
        if end - start + 1 < settings.stack_min_px:
            continue
        total = float(col_score[start : end + 1].sum())
        if best_run is None or total > best_run[0]:
            best_run = (total, start, end)
    if best_run is None:
        return None
    total, start, end = best_run
    half_px = float(np.median(col_h[start : end + 1]))
    axis_t = float(np.median(col_c[start : end + 1]))
    outer = outer_extreme(image, line, sign, float(columns[end]), axis_t, 2.0 * half_px, settings, offset)
    return StackHit(
        anchor_s=float(columns[start]),
        outer_s=float(columns[end]) if outer is None else outer,
        half_px=half_px,
        axis_t=axis_t,
        score=total,
    )


def outer_extreme(
    image: np.ndarray,
    line: Line,
    sign: int,
    run_end: float,
    axis_t: float,
    height: float,
    settings: DiscReaderSettings,
    offset: tuple[float, float] = (0.0, 0.0),
) -> float | None:
    """El extremo exterior de una pila en las filas de las bandas (§4.5, pasos 2 y 3): por fila, el pico de
    `|∂A/∂s|` entre el final de la racha y `outer_reach_h`·H más fuera, y la mediana de las filas. La racha acaba donde
    acaban los bordes de arriba y abajo (|u| → 1), y en las bandas el canto está más cerca de la cámara: con una pila
    lejos del eje óptico y a 2,5 m, ~0,3·H más fuera."""
    low, high = settings.band_u
    rows = [t for t in np.arange(math.ceil(axis_t - high * height / 2), math.floor(axis_t + high * height / 2) + 1)
            if abs(2.0 * (t - axis_t) / height) >= low]
    if len(rows) < 2:
        return None
    columns = np.arange(run_end - 2.0, run_end + settings.outer_reach_h * height + 2.0, 1.0)
    crop = rectify(image, line, side_line_s(sign, columns), np.array(rows, dtype=float), offset)
    gradient = np.abs(derivative(crop, axis=1))
    found = []
    for values in gradient:
        inner = values[1:-1]
        if not np.all(np.isfinite(inner)):
            continue
        best = int(np.argmax(inner))
        found.append(float(columns[1] + parabola_peak(inner, best)))
    return float(np.median(found)) if len(found) >= 2 else None


def _pair_score(gradient: np.ndarray, t0: float, hh: np.ndarray, cc: np.ndarray) -> np.ndarray:
    top = _rows_at(gradient, cc - hh - t0)
    bottom = _rows_at(gradient, cc + hh - t0)
    return top + bottom


def _rows_at(gradient: np.ndarray, index: np.ndarray) -> np.ndarray:
    """`gradient[index, :]` con `index` fraccionario (lineal), para cada índice: forma `index.shape + (columnas,)`."""
    rows = gradient.shape[0]
    index = np.clip(index, 0.0, rows - 1.000001)
    low = np.floor(index).astype(np.intp)
    frac = (index - low)[..., np.newaxis]
    return gradient[low] * (1.0 - frac) + gradient[low + 1] * frac


def _band_contrast(
    crop: np.ndarray, t0: float, half: np.ndarray, center: np.ndarray, margin: float = 2.0, strip: float = 4.0
) -> tuple[np.ndarray, np.ndarray]:
    """Por columna, lo que la banda de `center ± half` se aparta de la franja de justo encima y de la de justo debajo
    (`strip` filas, a `margin` de cada borde): la media de dentro menos la de fuera."""
    filled = np.where(np.isfinite(crop), crop, 0.0)
    present = np.isfinite(crop).astype(np.float64)
    sums = np.vstack([np.zeros((1, crop.shape[1])), np.cumsum(filled, axis=0)])
    counts = np.vstack([np.zeros((1, crop.shape[1])), np.cumsum(present, axis=0)])
    column = np.arange(crop.shape[1])
    limit = crop.shape[0]

    def mean(start: np.ndarray, stop: np.ndarray) -> np.ndarray:
        a = np.clip(np.round(start - t0).astype(np.intp), 0, limit)
        b = np.clip(np.round(stop - t0).astype(np.intp), 0, limit)
        b = np.maximum(a, b)
        total = sums[b, column] - sums[a, column]
        number = counts[b, column] - counts[a, column]
        return np.where(number > 0, total / np.maximum(number, 1.0), np.nan)

    inside = mean(center - half + margin, center + half - margin + 1.0)
    above = mean(center - half - margin - strip, center - half - margin)
    below = mean(center + half + margin + 1.0, center + half + margin + 1.0 + strip)
    return np.nan_to_num(inside - above), np.nan_to_num(inside - below)


def _edge_at(gradient: np.ndarray, t0: float, rows: np.ndarray) -> np.ndarray:
    """`G` de cada columna en su fila (fraccionaria): un borde de cada columna."""
    count = gradient.shape[0]
    index = np.clip(rows - t0, 0.0, count - 1.000001)
    low = np.floor(index).astype(np.intp)
    frac = index - low
    column = np.arange(gradient.shape[1])
    return gradient[low, column] * (1.0 - frac) + gradient[low + 1, column] * frac


def _pair_score_columns(gradient: np.ndarray, t0: float, hh: np.ndarray, cc: np.ndarray) -> np.ndarray:
    """Como `_pair_score`, pero cada columna con su rejilla (`hh`, `cc` de forma columnas × …)."""
    rows = gradient.shape[0]
    column = np.arange(gradient.shape[1]).reshape((-1,) + (1,) * (hh.ndim - 1))

    def at(index: np.ndarray) -> np.ndarray:
        index = np.clip(index, 0.0, rows - 1.000001)
        low = np.floor(index).astype(np.intp)
        frac = index - low
        return gradient[low, column] * (1.0 - frac) + gradient[low + 1, column] * frac

    return at(cc - hh - t0) + at(cc + hh - t0)


def _runs(
    passing: np.ndarray, heights: np.ndarray, centers: np.ndarray, height_tol: float, center_tol: float,
    floor: float, *, max_gap: int = 0,
) -> list[tuple[int, int, int]]:
    """Las rachas de columnas que pasan, con la altura y el eje coherentes con la mediana de la racha: su primera, su
    última y cuántas la forman. La altura, a `height_tol` de su mediana y nunca menos que `floor` píxeles. Con
    `max_gap`, hasta tantas columnas seguidas que no casan no la cortan (ni cuentan)."""
    runs: list[tuple[int, int, int]] = []
    members: list[int] = []
    misses = 0
    for index in range(passing.size):
        if members:
            h_ref = float(np.median(heights[members]))
            c_ref = float(np.median(centers[members]))
            limit = max(height_tol * h_ref, floor)
            fits = bool(passing[index]) and abs(heights[index] - h_ref) <= limit and                 abs(centers[index] - c_ref) <= center_tol
            if fits:
                members.append(index)
                misses = 0
                continue
            misses += 1
            if misses <= max_gap:
                continue
            runs.append((members[0], members[-1], len(members)))
            members, misses = [], 0
        if passing[index]:
            members = [index]
    if members:
        runs.append((members[0], members[-1], len(members)))
    return runs


# --------------------------------------------------------------------------------------------- las mangas


@dataclass(frozen=True)
class SleeveHit:
    anchor_s: float
    half_px: float
    axis_t: float


def shaft(
    image: np.ndarray,
    line: Line,
    span: tuple[float, float],
    half: tuple[float, float],
    axis: tuple[float, float],
    settings: DiscReaderSettings,
    offset: tuple[float, float] = (0.0, 0.0),
) -> tuple[float, float] | None:
    """El eje de la barra entre las manos (§4.3, paso 4): su semialtura y su centro, la mediana de las columnas que lo
    ven. None si casi ninguna lo ve."""
    columns = np.arange(math.ceil(span[0]), math.floor(span[1]) + 1, 1.0)
    if columns.size < 8:
        return None
    hit = _thin_pairs(image, line, 1, columns, half, axis, offset, settings)
    if hit is None:
        return None
    passing, heights, centers, _ = hit
    if passing.sum() < max(8, 0.3 * columns.size):
        return None
    return float(np.median(heights[passing])), float(np.median(centers[passing]))


def find_sleeve(
    image: np.ndarray,
    line: Line,
    sign: int,
    reach: tuple[float, float],
    half: tuple[float, float],
    axis: tuple[float, float],
    shaft_half: float | None,
    sleeve_len_ratio: float,
    settings: DiscReaderSettings,
    offset: tuple[float, float] = (0.0, 0.0),
    disc_half_hint: float | None = None,
    diameter: float = 450.0,
) -> SleeveHit | None:
    """La manga de un lado (§4.3, paso 4): dos bordes de semialtura `h_s` coherentes a lo largo de al menos
    `sleeve_coverage` de su largo (`sleeve_len_ratio · 2h_s` píxeles), que empiezan en un escalón hacia fuera (el
    collarín) y, si se sabe el del eje, con `h_s / h_b` en `sleeve_shaft_ratio`. Su anclaje es ese escalón, y no puede
    ser un disco (`disc_half_hint`: la semialtura de un disco, si se sabe por el otro lado)."""
    columns = np.arange(math.floor(reach[0]), math.ceil(reach[1]) + 1, 1.0)
    if columns.size < 8:
        return None
    hit = _thin_pairs(image, line, sign, columns, half, axis, offset, settings)
    if hit is None:
        return None
    passing, heights, centers, scores = hit
    runs = _runs(passing, heights, centers, settings.sleeve_run_height, settings.sleeve_run_center_px,
                 settings.run_height_floor_px, max_gap=settings.sleeve_gap_columns)
    low, high = settings.sleeve_shaft_ratio
    best = None
    for start, end, count in runs:
        h_s = float(np.median(heights[start : end + 1]))
        needed = settings.sleeve_coverage * sleeve_len_ratio * 2.0 * h_s
        if count < needed:
            continue
        if shaft_half is not None and not low <= h_s / shaft_half <= high:
            continue
        # El escalón: lo de justo dentro no es esta manga (otra altura, o nada).
        inner = range(max(0, start - settings.sleeve_step_columns), start)
        tolerance = max(settings.sleeve_run_height * h_s, settings.run_height_floor_px)
        stepped = start > 0 and any(not passing[i] or abs(heights[i] - h_s) > tolerance for i in inner)
        if not stepped:
            continue
        if best is None or end - start > best[1] - best[0]:
            best = (start, end, h_s, float(np.median(centers[start : end + 1])))
    if best is None:
        return None
    start, end, h_s, center = best
    # Lo que mide cada borde de la manga (la mitad del par, en las columnas que pasan): la vara del disco de abajo.
    edge = float(np.median(scores[start : end + 1][passing[start : end + 1]])) / 2.0
    anchor = float(columns[start])
    # El escalón tiene que ser el collarín y no un disco: un disco fino (un 5 a 4 m son 4 px) se queda corto para ser
    # pila, y la manga que asoma detrás haría de este lado un «vacío afirmado». Con la altura de un disco a esta escala
    # —la de la manga misma, `H = 2·h_s·D / sleeve_mm`—, nada de un disco justo antes de la manga.
    disc_half = h_s * diameter / settings.sleeve_mm if disc_half_hint is None else disc_half_hint
    if _disc_before(image, line, sign, anchor, disc_half, center, 0.5 * edge, settings.sleeve_step_columns, offset):
        return None
    return SleeveHit(anchor_s=anchor, half_px=h_s, axis_t=center)


def _disc_before(
    image: np.ndarray,
    line: Line,
    sign: int,
    anchor: float,
    disc_half: float,
    axis: float,
    min_edge: float,
    step_columns: int,
    offset: tuple[float, float],
) -> bool:
    """Si en las columnas de justo dentro del anclaje de una manga hay un disco: un par de bordes de signos contrarios a
    ±`disc_half` (±15 %) del eje, cada uno de `min_edge` como poco (la mitad de lo que mide un borde de la manga: un
    disco contra el fondo no se queda en menos, y la textura del fondo sí), en dos columnas o más."""
    # Media altura de disco hacia dentro: el canto de un disco fino y su cara interior, que en el eje de la barra
    # ocupan más que el disco solo.
    columns = np.arange(anchor - max(step_columns, 0.5 * disc_half), anchor, 1.0)
    reach = 1.2 * disc_half
    rows = np.arange(math.floor(axis - reach) - 2, math.ceil(axis + reach) + 3, 1.0)
    crop = rectify(image, line, side_line_s(sign, columns), rows, offset)
    signed = derivative(crop, axis=0)
    signed = np.where(np.isfinite(signed), signed, 0.0)
    count = 0
    for column in range(columns.size):
        best = 0.0
        for half in np.arange(0.85 * disc_half, 1.15 * disc_half + 1e-9, 0.5):
            for center in np.arange(axis - 3.0, axis + 3.0 + 1e-9, 1.0):
                top = _edge_at(signed[:, [column]], rows[0], np.array([center - half]))[0]
                bottom = _edge_at(signed[:, [column]], rows[0], np.array([center + half]))[0]
                if top * bottom < 0.0 and min(abs(top), abs(bottom)) >= min_edge:
                    best = max(best, abs(top) + abs(bottom))
        if best > 0.0:
            count += 1
    return count >= 2


def _thin_pairs(
    image: np.ndarray,
    line: Line,
    sign: int,
    columns: np.ndarray,
    half: tuple[float, float],
    axis: tuple[float, float],
    offset: tuple[float, float],
    settings: DiscReaderSettings,
) -> tuple[np.ndarray, np.ndarray, np.ndarray, np.ndarray] | None:
    """Por columna, el mejor par de bordes horizontales de semialtura pequeña (el eje, una manga): si pasa, su
    semialtura y su centro."""
    if half[1] <= 0.0:
        return None
    rows = np.arange(math.floor(axis[0] - half[1]) - 2, math.ceil(axis[1] + half[1]) + 3, 0.5)
    crop = rectify(image, line, side_line_s(sign, columns), rows, offset)
    signed = derivative(crop, axis=0) * 2.0  # por píxel, con filas de medio píxel
    signed = np.where(np.isfinite(signed), signed, 0.0)
    gradient = np.abs(signed)
    baseline = max(float(np.median(gradient)), 0.5)
    heights = np.arange(max(0.75, half[0]), half[1] + 1e-9, 0.25)
    centers = np.arange(axis[0], axis[1] + 1e-9, 0.5)
    if heights.size == 0 or centers.size == 0:
        return None
    hh, cc = np.meshgrid(heights, centers, indexing="ij")
    score = (_rows_at(gradient, (cc - hh - rows[0]) * 2.0) + _rows_at(gradient, (cc + hh - rows[0]) * 2.0))
    flat = score.reshape(-1, columns.size)
    best = np.argmax(flat, axis=0)
    col_score = flat[best, np.arange(columns.size)]
    col_h, col_c = hh.reshape(-1)[best], cc.reshape(-1)[best]
    weakest = np.minimum(_edge_at(gradient, rows[0] * 2.0, (col_c - col_h) * 2.0),
                         _edge_at(gradient, rows[0] * 2.0, (col_c + col_h) * 2.0))
    banded = _edge_at(signed, rows[0] * 2.0, (col_c - col_h) * 2.0) * \
        _edge_at(signed, rows[0] * 2.0, (col_c + col_h) * 2.0) < 0.0
    passing = (col_score > settings.stack_score_ratio * baseline) & \
        (weakest > 0.5 * settings.stack_score_ratio * baseline) & banded
    return passing, col_h, col_c, col_score


# --------------------------------------------------------------------------------------------- la candidata


@dataclass
class Found:
    """Lo encontrado alrededor de un agarre, o al volver a buscar una zona: la recta por los ejes de los dos lados en
    sus anclajes, la escala con su tolerancia, si sale de la manga, y los dos lados respecto a esa recta."""

    line: Line
    height: float
    tolerance: float
    sleeve_scale: bool
    sides: list[SideRef]


def find_candidate(
    image: np.ndarray, grip: Grip, diameter: float, settings: DiscReaderSettings
) -> Found | None:
    """Las pilas y las mangas alrededor de un agarre, y si forman una barra (§4.3, pasos 3 a 5)."""
    line = Line.through(grip.left, grip.right)
    if line.tilt_deg > settings.line_max_tilt_deg:
        return None
    a = grip.shoulders
    expected = a * diameter / settings.shoulder_mm
    low, high = settings.height_search
    half_range = (low * expected / 2.0, high * expected / 2.0)
    axis_range = (-0.3 * expected, 0.3 * expected)
    s_left = -line.coords(*grip.left)[0]  # hacia fuera, positiva
    s_right = line.coords(*grip.right)[0]
    out = settings.search_out_shoulders * a
    sides = ((-1, s_left), (1, s_right))
    stacks: list[StackHit | None] = []
    for sign, wrist in sides:
        hit = find_stack(image, line, sign, (wrist, wrist + out), half_range, axis_range, settings)
        # Una «pila» con el eje fuera del tramo de las muñecas no es la de esta barra (el paso 5 la rechazaría): ese
        # lado se mira como si no tuviera pila, por si lo que tiene es la manga.
        if hit is not None and abs(hit.axis_t) > settings.touch_vertical_h * 2.0 * hit.half_px:
            hit = None
        stacks.append(hit)
    shaft_found: list[tuple[float, float] | None] = []  # el eje entre las manos, si hace falta: se busca una vez

    def sleeves(hits: list[StackHit | SleeveHit | None]) -> list[StackHit | SleeveHit | None]:
        """Un lado sin pila: la manga, con la escala del eje entre las manos."""
        if all(hit is not None for hit in hits):
            return hits
        if not shaft_found:
            hand = settings.shaft_hand_shoulders * a
            shaft_found.append(shaft(
                image, line, (-s_left + hand, s_right - hand),
                (max(0.75, settings.shaft_search_h[0] * expected), max(2.0, settings.shaft_search_h[1] * expected)),
                axis_range, settings,
            ))
        if shaft_found[0] is None:
            return hits
        h_b, shaft_axis = shaft_found[0]
        low_r, high_r = settings.sleeve_shaft_ratio
        sleeve_half = (h_b * low_r * 0.9, h_b * high_r * 1.1)
        sleeve_axis = (shaft_axis - max(3.0, 0.1 * expected), shaft_axis + max(3.0, 0.1 * expected))
        ratio = settings.sleeve_len_mm / settings.sleeve_mm
        filled = list(hits)
        for index, (sign, wrist) in enumerate(sides):
            if filled[index] is None:
                other = filled[1 - index]
                hint = other.half_px if isinstance(other, StackHit) else None
                filled[index] = find_sleeve(
                    image, line, sign, (wrist, wrist + out), sleeve_half, sleeve_axis, h_b, ratio, settings,
                    disc_half_hint=hint, diameter=diameter,
                )
        return filled

    found = _accept(line, sleeves(list(stacks)), diameter, settings)
    if found is not None:
        return found
    # Con el tramo de las muñecas (±0,4·H) caben más cosas que la pila: el gancho del rack bajo el collarín, una banda
    # oscura del alto de un disco pequeño. Si con ella no hay barra, ese lado se mira como si no tuviera pila.
    for dropped in ((0,), (1,), (0, 1)):
        if any(stacks[index] is None for index in dropped):
            continue
        found = _accept(line, sleeves([None if index in dropped else stacks[index] for index in range(2)]), diameter,
                        settings)
        if found is not None:
            return found
    return None


def _accept(
    line: Line, hits: list[StackHit | SleeveHit | None], diameter: float, settings: DiscReaderSettings
) -> Found | None:
    """Los dos lados forman una barra (§4.3, paso 5)."""
    left, right = hits
    if left is None or right is None:
        return None
    stacks = [hit for hit in hits if isinstance(hit, StackHit)]
    sleeves = [hit for hit in hits if isinstance(hit, SleeveHit)]
    if stacks:
        height = sum(2.0 * hit.half_px for hit in stacks) / len(stacks)
        tolerance = settings.pair_height_match
        sleeve_scale = False
        if len(stacks) == 2 and abs(2.0 * stacks[0].half_px - 2.0 * stacks[1].half_px) > \
                settings.pair_height_match * height:
            return None
        for sleeve in sleeves:
            expected = height * settings.sleeve_mm / diameter
            low, high = settings.sleeve_stack_match
            if not low * expected <= 2.0 * sleeve.half_px <= high * expected:
                return None
    else:
        height = sum(2.0 * hit.half_px for hit in sleeves) / len(sleeves) * diameter / settings.sleeve_mm
        tolerance = settings.sleeve_height_tolerance
        sleeve_scale = True
    # Los ejes de los dos lados, a ±0,15·H entre sí (la misma barra) y en el tramo de las muñecas (±0,4·H de su
    # recta, el de `reader._segment`), no a ±0,15·H de ella: el punto «muñeca» de COCO es la articulación, y con la
    # barra en la palma queda unos 5–9 cm por debajo de su eje (unas 0,1–0,2·H con D = 450). Los discos guardados más
    # abajo en el rack siguen fuera.
    limit = settings.pair_center_tolerance_h * height
    reach = settings.touch_vertical_h * height
    if abs(left.axis_t) > reach or abs(right.axis_t) > reach or abs(left.axis_t - right.axis_t) > limit:
        return None
    if abs(right.anchor_s - left.anchor_s) / 2.0 > limit:
        return None
    return _found(line, [left, right], height, tolerance, sleeve_scale)


def _found(
    line: Line, hits: list[StackHit | SleeveHit], height: float, tolerance: float, sleeve_scale: bool
) -> Found:
    """La zona en su recta nueva: la de los ejes de los dos lados en sus anclajes, con el centro en medio."""
    points = []
    for sign, hit in zip((-1, 1), hits, strict=True):
        points.append(line.point(sign * hit.anchor_s, hit.axis_t))
    zone_line = Line.through(points[0], points[1])
    sides = []
    for sign, hit in zip((-1, 1), hits, strict=True):
        anchor = zone_line.coords(*line.point(sign * hit.anchor_s, hit.axis_t))
        if isinstance(hit, StackHit):
            outer = zone_line.coords(*line.point(sign * hit.outer_s, hit.axis_t))
            sides.append(SideRef("stack", sign * anchor[0], sign * outer[0], 0.5 * (anchor[1] + outer[1]),
                                 hit.half_px))
        else:
            sides.append(SideRef("sleeve", sign * anchor[0], sign * anchor[0], anchor[1], hit.half_px))
    return Found(zone_line, height, tolerance, sleeve_scale, sides)


# --------------------------------------------------------------------------------------------- volver a encontrar


def refind(
    image: np.ndarray,
    line: Line,
    height: float,
    tolerance: float,
    sleeve_scale: bool,
    sides: list[SideRef],
    diameter: float,
    settings: DiscReaderSettings,
    offset: tuple[float, float],
) -> Found | None:
    """Una zona confirmada cuya barra se fue (§4.3, paso 7): la búsqueda del paso 3 —o la del 4 en un lado sin pila— a
    ±0,5·H de su sitio, con su H y su tolerancia, y los dos lados simétricos respecto a su centro (±0,15·H). Una pila que
    aparece en un lado que era manga se toma si su H está dentro de la tolerancia, y una manga en un lado que era pila
    (se descargó), si es de la escala de la zona. También tras un toque con la barra en los ganchos (`reader.py`)."""
    shifted = line.moved(*offset)
    half = (height / 2.0 * (1.0 - tolerance), height / 2.0 * (1.0 + tolerance))
    margin = 0.5 * height
    hits: list[StackHit | SleeveHit | None] = []
    for sign, side in zip((-1, 1), sides, strict=True):
        reach = (side.anchor_s - margin, max(side.outer_s, side.anchor_s + 0.3 * height) + margin)
        axis = (side.axis_t - margin, side.axis_t + margin)
        hit: StackHit | SleeveHit | None = find_stack(image, shifted, sign, reach, half, axis, settings,
                                                      coarse_step=1.0)
        if hit is None:
            # Sin pila, la manga: la de antes, o la de un lado que se descargó en los ganchos, con la escala de la zona
            # (`2·h_s = H · sleeve_mm / D`).
            sleeve = side.half_px if side.kind == "sleeve" else height * settings.sleeve_mm / diameter / 2.0
            sleeve_half = (sleeve * (1.0 - settings.sleeve_run_height), sleeve * (1.0 + settings.sleeve_run_height))
            ratio = settings.sleeve_len_mm / settings.sleeve_mm
            hit = find_sleeve(image, shifted, sign, (side.anchor_s - margin, side.anchor_s + margin + 2.0 * ratio *
                                                     sleeve), sleeve_half, axis, None, ratio, settings,
                              offset, height / 2.0, diameter)
            if hit is not None and abs(hit.anchor_s - side.anchor_s) > margin:
                hit = None
        hits.append(hit)
    left, right = hits
    if left is None or right is None:
        return None
    if abs(right.anchor_s - left.anchor_s) / 2.0 > settings.pair_center_tolerance_h * height:
        return None
    stacks = [hit for hit in hits if isinstance(hit, StackHit)]
    measured = sum(2.0 * hit.half_px for hit in stacks) / len(stacks) if stacks else height
    # De collarín a collarín, en alturas de disco: no cambia con la profundidad ni si la barra se desliza en los
    # ganchos. Lo que no lo cumple no es esta barra (los hombros de quien pasa por delante, por ejemplo).
    gap_before = (sides[0].anchor_s + sides[1].anchor_s) / height
    gap_now = (left.anchor_s + right.anchor_s) / measured
    if abs(gap_now - gap_before) > settings.pair_center_tolerance_h:
        return None
    if stacks:
        new_height = measured
        new_tolerance = settings.pair_height_match if sleeve_scale else tolerance
        scale_from_sleeve = False
    else:
        new_height, new_tolerance, scale_from_sleeve = height, tolerance, sleeve_scale
    found = _found(shifted, hits, new_height, new_tolerance, scale_from_sleeve)  # type: ignore[arg-type]
    # La recta, sin el desplazamiento de la cámara: las zonas viven en las coordenadas de la referencia.
    found.line = found.line.moved(-offset[0], -offset[1])
    return found
