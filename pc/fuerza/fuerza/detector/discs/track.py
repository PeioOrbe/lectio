"""Quietud, toques, cobertura y la cámara (contrato de la C2a, §4.4): lo que se mira en **cada fotograma analizado** (los
de 15 fps de `frames.py`; nada de subrejilla), con recortes pequeños.

- **La cámara**: dos parches de fondo del tercio de arriba, elegidos al confirmarse la primera zona; cada fotograma, su
  desplazamiento por correlación de fase (`numpy.fft`), con el pico refinado por parábola. Vale solo si los parches que
  ninguna caja toca se parecen de verdad a los de referencia (la correlación normalizada en el desplazamiento) y, si son
  dos, dicen lo mismo. Si no vale, **no se sabe**: ese fotograma no cuenta para nada.
- **El seguimiento rápido** de cada lado: los bordes de arriba y de abajo y, en una pila, el extremo exterior. Un lado
  está **en su sitio** si sus bordes aparecen sin saltar más de 0,2·H.
- **La quietud**: los dos lados en su sitio, ningún borde se mueve más de `still_step_px` de un fotograma al siguiente,
  y la mediana de cada borde en el último segundo no se separa más de `still_max_px` de la del primero.
- **Los toques**: una muñeca en la caja agrandada de un lado en ≥ 3 fotogramas, o cualquier caja que la corte ≥ 1 s.
- **La acumulación**: la suma `float32` del recorte rectificado en gris, ya compensado, y una aparte por segundo de vídeo.
"""

from __future__ import annotations

import math
from collections import deque
from dataclasses import dataclass, field

import numpy as np

from ...config import DiscReaderSettings
from ..pose import LEFT_WRIST, RIGHT_WRIST, Box, Seen
from .geometry import Line, derivative, gray, parabola_peak, rectify, sample

MICROS = 1_000_000


# --------------------------------------------------------------------------------------------- la cámara


@dataclass
class CameraShift:
    """Lo que dice la cámara de un fotograma: si se sabe, y cuánto se ha movido el fondo respecto a la referencia."""

    known: bool
    dx: float = 0.0
    dy: float = 0.0

    @property
    def size(self) -> float:
        return math.hypot(self.dx, self.dy)


class Camera:
    """Los parches de fondo y su desplazamiento (el docstring del módulo)."""

    def __init__(self, settings: DiscReaderSettings) -> None:
        self._settings = settings
        self.patches: list[tuple[int, int, np.ndarray, np.ndarray]] = []  # (x, y, referencia, su FFT conjugada)

    @property
    def ready(self) -> bool:
        return bool(self.patches)

    def start(self, image: np.ndarray, avoid: list[Box]) -> None:
        """Elige los parches: los de más energía de gradiente del tercio de arriba, sin solaparse, fuera de las cajas
        de personas y de las zonas (`avoid`)."""
        size = self._settings.camera_patch_px
        height, width = image.shape[:2]
        top = gray(image[: max(size, height // 3)])
        stride = max(8, size // 4)
        scored = []
        gx = np.abs(np.diff(top, axis=1))
        gy = np.abs(np.diff(top, axis=0))
        for y in range(0, top.shape[0] - size + 1, stride):
            for x in range(0, width - size + 1, stride):
                box = (float(x), float(y), float(x + size), float(y + size))
                if any(_overlap(box, other) for other in avoid):
                    continue
                energy = float(np.square(gx[y : y + size, x : x + size - 1]).sum()
                               + np.square(gy[y : y + size - 1, x : x + size]).sum())
                scored.append((energy, x, y))
        scored.sort(reverse=True)
        chosen: list[tuple[int, int]] = []
        for energy, x, y in scored:
            if energy <= 0.0:
                break
            box = (float(x), float(y), float(x + size), float(y + size))
            if any(_overlap(box, (cx, cy, cx + size, cy + size)) for cx, cy in chosen):
                continue
            chosen.append((x, y))
            if len(chosen) == self._settings.camera_patches:
                break
        self.patches = []
        for x, y in chosen:
            reference = top[y : y + size, x : x + size].astype(np.float64)
            self.patches.append((x, y, reference, np.conj(np.fft.rfft2(reference - reference.mean()))))

    def rebase(self, image: np.ndarray) -> None:
        """La cámara se movió: los mismos sitios, con lo que se ve ahora como referencia."""
        size = self._settings.camera_patch_px
        renewed = []
        for x, y, _, _ in self.patches:
            reference = gray(image[y : y + size, x : x + size]).astype(np.float64)
            renewed.append((x, y, reference, np.conj(np.fft.rfft2(reference - reference.mean()))))
        self.patches = renewed

    def measure(self, image: np.ndarray, boxes: list[Box]) -> CameraShift:
        settings = self._settings
        size = settings.camera_patch_px
        found = []
        for x, y, reference, conjugate in self.patches:
            box = (float(x), float(y), float(x + size), float(y + size))
            if any(_overlap(box, other) for other in boxes):
                continue  # una persona delante: este parche no dice nada
            current = gray(image[y : y + size, x : x + size]).astype(np.float64)
            shift = _phase_shift(current, reference, conjugate)
            if shift is None or _ncc(current, reference, shift) < settings.camera_peak_min:
                return CameraShift(False)
            found.append(shift)
        if not found:
            return CameraShift(False)
        if len(found) == 2 and math.hypot(found[0][0] - found[1][0], found[0][1] - found[1][1]) > \
                settings.camera_agree_px:
            return CameraShift(False)
        dx = sum(shift[0] for shift in found) / len(found)
        dy = sum(shift[1] for shift in found) / len(found)
        return CameraShift(True, dx, dy)


def _phase_shift(current: np.ndarray, reference: np.ndarray, conjugate: np.ndarray) -> tuple[float, float] | None:
    """Cuánto se ha movido `current` respecto a `reference`, por correlación de fase con el pico por parábola."""
    spectrum = np.fft.rfft2(current - current.mean()) * conjugate
    magnitude = np.abs(spectrum)
    if not np.any(magnitude > 0):
        return None
    surface = np.fft.irfft2(spectrum / np.maximum(magnitude, 1e-12), s=current.shape)
    row, col = np.unravel_index(int(np.argmax(surface)), surface.shape)
    rows, cols = surface.shape
    up, down = surface[(row - 1) % rows, col], surface[(row + 1) % rows, col]
    left, right = surface[row, (col - 1) % cols], surface[row, (col + 1) % cols]
    peak = surface[row, col]
    dy = row + _vertex(up, peak, down)
    dx = col + _vertex(left, peak, right)
    if dy > rows / 2:
        dy -= rows
    if dx > cols / 2:
        dx -= cols
    return float(dx), float(dy)


def _vertex(before: float, peak: float, after: float) -> float:
    denominator = before - 2.0 * peak + after
    if denominator == 0.0:
        return 0.0
    return max(-0.5, min(0.5, 0.5 * (before - after) / denominator))


def _ncc(current: np.ndarray, reference: np.ndarray, shift: tuple[float, float]) -> float:
    """La correlación normalizada entre la referencia y el parche de ahora, en el desplazamiento entero: ≈ 1 con el
    mismo fondo, ≈ 0 con otra cosa delante."""
    dx, dy = round(shift[0]), round(shift[1])
    rows, cols = reference.shape
    if abs(dx) >= cols // 2 or abs(dy) >= rows // 2:
        return 0.0
    ref = reference[max(0, -dy) : rows - max(0, dy), max(0, -dx) : cols - max(0, dx)]
    cur = current[max(0, dy) : rows - max(0, -dy), max(0, dx) : cols - max(0, -dx)]
    a = ref - ref.mean()
    b = cur - cur.mean()
    denominator = math.sqrt(float((a * a).sum()) * float((b * b).sum()))
    return float((a * b).sum()) / denominator if denominator > 0.0 else 0.0


def _overlap(a: Box, b: Box) -> bool:
    return a[0] < b[2] and b[0] < a[2] and a[1] < b[3] and b[1] < a[3]


# --------------------------------------------------------------------------------------------- un lado


@dataclass
class SideRef:
    """Dónde está un lado de una zona: su clase (`stack` o `sleeve`), su anclaje y su extremo exterior, hacia fuera
    desde el centro de la zona, su eje y su semialtura (H/2 en una pila; la de la manga en una manga)."""

    kind: str
    anchor_s: float
    outer_s: float
    axis_t: float
    half_px: float

    @property
    def top_t(self) -> float:
        return self.axis_t - self.half_px

    @property
    def bottom_t(self) -> float:
        return self.axis_t + self.half_px


@dataclass
class SideObs:
    """Lo que el seguimiento vio de un lado en un fotograma."""

    in_place: bool
    top: float | None = None
    bottom: float | None = None
    outer: float | None = None

    def edges(self) -> list[float]:
        values = [self.top, self.bottom] + ([self.outer] if self.outer is not None else [])
        return [float(v) for v in values if v is not None]


def side_line_s(sign: int, outward: np.ndarray | float) -> np.ndarray | float:
    """De «hacia fuera» a la `s` de la recta: el lado izquierdo crece hacia la izquierda."""
    return sign * np.asarray(outward) if isinstance(outward, np.ndarray) else sign * outward


def track_side(
    image: np.ndarray,
    line: Line,
    sign: int,
    ref: SideRef,
    height: float,
    previous: SideObs | None,
    offset: tuple[float, float],
    settings: DiscReaderSettings,
    tolerance_h: float | None = None,
) -> SideObs:
    """El seguimiento rápido de un lado (§4.4): los bordes de arriba y abajo a ±3 px de los anteriores (o, si el
    anterior no estaba en su sitio, a ±0,2·H del suyo) y, en una pila, el extremo exterior a ±4 px, por filas alternas
    de las bandas."""
    near = previous is not None and previous.in_place
    tolerance_h = settings.place_tolerance_h if tolerance_h is None else tolerance_h
    if ref.kind == "stack":
        width = ref.outer_s - ref.anchor_s
        if width > 3.0:
            columns = np.linspace(ref.anchor_s + 0.3 * width, ref.outer_s - 0.3 * width, max(2, int(width * 0.4)))
        else:
            columns = np.array([ref.anchor_s + 0.4 * width, ref.anchor_s + 0.6 * width])
    else:
        length = max(6.0, 2.0 * ref.half_px * settings.sleeve_len_mm / settings.sleeve_mm * 0.5)
        columns = np.arange(ref.anchor_s + 3.0, ref.anchor_s + 3.0 + length, 2.0)
    reach = tolerance_h * height + 4.0
    t = np.arange(math.floor(ref.top_t - reach), math.ceil(ref.bottom_t + reach) + 1, 1.0)
    crop = rectify(image, line, side_line_s(sign, columns), t, offset)
    if not np.all(np.isfinite(crop)):
        return SideObs(False)
    gradient = np.abs(derivative(crop.mean(axis=1), axis=0))
    finite = gradient[np.isfinite(gradient)]
    noise = max(0.25, 1.4826 * float(np.median(np.abs(finite - np.median(finite))))) if finite.size else 1.0
    # Cada borde, en su mitad: en una manga (unos 5 px de semialtura) 0,2·H abarcaría los dos.
    own = 0.8 * ref.half_px
    if near:
        top = _peak(gradient, t, previous.top, min(settings.edge_track_px, own),  # type: ignore[union-attr]
                    settings.edge_noise_ratio * noise)
        bottom = _peak(gradient, t, previous.bottom, min(settings.edge_track_px, own),  # type: ignore[union-attr]
                       settings.edge_noise_ratio * noise)
    else:
        top = _peak(gradient, t, ref.top_t, min(tolerance_h * height, own), settings.edge_noise_ratio * noise)
        bottom = _peak(gradient, t, ref.bottom_t, min(tolerance_h * height, own), settings.edge_noise_ratio * noise)
    if top is None or bottom is None or bottom <= top:
        return SideObs(False)
    half = (bottom - top) / 2.0
    if abs(half - ref.half_px) > max(1.5, 0.15 * ref.half_px):
        return SideObs(False, top, bottom)
    outer = None
    if ref.kind == "stack":
        guess = previous.outer if near and previous.outer is not None else ref.outer_s  # type: ignore[union-attr]
        outer = _outer(image, line, sign, top, bottom, guess, offset, settings)
        if outer is None:
            return SideObs(False, top, bottom)
    limit = tolerance_h * height
    in_place = abs(top - ref.top_t) <= limit and abs(bottom - ref.bottom_t) <= limit and (
        outer is None or abs(outer - ref.outer_s) <= limit
    )
    return SideObs(in_place, top, bottom, outer)


def _peak(gradient: np.ndarray, t: np.ndarray, near: float | None, window: float, minimum: float) -> float | None:
    if near is None:
        return None
    inside = np.flatnonzero(np.abs(t - near) <= window)
    if inside.size < 3:
        return None
    values = np.where(np.isfinite(gradient[inside]), gradient[inside], 0.0)
    best = int(np.argmax(values))
    if values[best] < minimum:
        return None
    return float(t[inside[0]] + parabola_peak(values, best))


def _outer(
    image: np.ndarray,
    line: Line,
    sign: int,
    top: float,
    bottom: float,
    guess: float,
    offset: tuple[float, float],
    settings: DiscReaderSettings,
) -> float | None:
    """El extremo exterior: el pico de `|∂A/∂s|` a ±4 px de `guess`, fila a fila (alternas) en las bandas, y su
    mediana."""
    center, height = (top + bottom) / 2.0, bottom - top
    low, high = settings.band_u
    rows = []
    for row in np.arange(math.ceil(center - high * height / 2), math.floor(center + high * height / 2) + 1, 2.0):
        if abs(2.0 * (row - center) / height) >= low:
            rows.append(row)
    if len(rows) < 2:
        return None
    reach = settings.outer_track_px
    s = np.arange(guess - reach - 1.0, guess + reach + 1.5, 1.0)
    crop = rectify(image, line, side_line_s(sign, s), np.array(rows), offset)
    gradient = np.abs(derivative(crop, axis=1))
    found = []
    for values in gradient:
        inner = values[1:-1]
        if not np.all(np.isfinite(inner)):
            continue
        best = int(np.argmax(inner))
        found.append(float(s[1] + parabola_peak(inner, best)))
    if len(found) < 2:
        return None
    return float(np.median(found))


# --------------------------------------------------------------------------------------------- el estado quieto


@dataclass
class StillState:
    """Un estado quieto de una zona (o de una candidata): desde cuándo, sus bordes y lo acumulado.

    `sums` va por segundo de vídeo (`pts // 1e6`): un recorte por lado de pila (None en una manga) y cuántos
    fotogramas lleva. Solo los últimos `window_max_seconds`."""

    number: int
    start: int
    last: int
    first_edges: list[list[float]] = field(default_factory=list)  # los bordes del primer segundo
    recent: deque[tuple[int, list[float]]] = field(default_factory=deque)  # los del último segundo
    previous_edges: list[float] | None = None
    sums: dict[int, tuple[list[np.ndarray | None], int]] = field(default_factory=dict)
    emitted: bool = False
    last_emit: int | None = None  # el último E1/E2 de este estado
    last_check: int | None = None  # el último intento de E2
    grip: bool = False  # alguien la agarró en este estado (las candidatas: la salida hacia arriba)
    still_edges: list[float] | None = None  # los bordes del último fotograma quieto
    grids: list[object] = field(default_factory=list)  # la rejilla de cada lado con que se acumula
    geometries: list[object] = field(default_factory=list)  # y dónde estaban sus bordes al empezar

    @property
    def seconds(self) -> float:
        return (self.last - self.start) / MICROS

    def still(self, pts: int, edges: list[float], settings: DiscReaderSettings) -> bool:
        """Si este fotograma sigue el estado (`edges`, los bordes de los dos lados en un orden fijo)."""
        if self.previous_edges is not None:
            if len(edges) != len(self.previous_edges):
                return False
            if max(abs(a - b) for a, b in zip(edges, self.previous_edges, strict=True)) > settings.still_step_px:
                return False
        recent = [e for p, e in self.recent if pts - p <= MICROS] + [edges]
        first = self.first_edges + ([edges] if pts - self.start < MICROS else [])
        if first and recent:
            first_median = np.median(np.array(first), axis=0)
            recent_median = np.median(np.array(recent), axis=0)
            if float(np.max(np.abs(first_median - recent_median))) > settings.still_max_px:
                return False
        return True

    def add(self, pts: int, edges: list[float]) -> None:
        if pts - self.start < MICROS:
            self.first_edges.append(edges)
        self.recent.append((pts, edges))
        while self.recent and pts - self.recent[0][0] > MICROS:
            self.recent.popleft()
        self.previous_edges = edges
        self.still_edges = edges
        self.last = pts

    def accumulate(self, pts: int, crops: list[np.ndarray | None], window_seconds: float) -> None:
        second = pts // MICROS
        current = self.sums.get(second)
        if current is None:
            self.sums[second] = ([None if c is None else c.astype(np.float32) for c in crops], 1)
        else:
            sums, count = current
            for index, crop in enumerate(crops):
                if crop is not None and sums[index] is not None:
                    sums[index] = sums[index] + crop  # type: ignore[operator]
            self.sums[second] = (sums, count + 1)
        oldest = second - math.ceil(window_seconds) + 1
        for key in [key for key in self.sums if key < oldest]:
            del self.sums[key]

    def frames(self) -> int:
        return sum(count for _, count in self.sums.values())


# --------------------------------------------------------------------------------------------- los toques


def wrists(seen: Seen, min_score: float) -> list[tuple[float, float]]:
    """Las muñecas de la persona elegida que se ven con confianza."""
    if seen.pose is None:
        return []
    found = []
    for index in (LEFT_WRIST, RIGHT_WRIST):
        point = seen.pose.visible(index, min_score)
        if point is not None:
            found.append(point)
    return found


def boxes_of(seen: Seen) -> list[Box]:
    return ([seen.box] if seen.box is not None else []) + list(seen.others)


def side_box(
    line: Line,
    sign: int,
    ref: SideRef,
    height: float,
    offset: tuple[float, float],
    inner: float = 0.0,
    outer: float = 0.0,
    vertical: float = 0.0,
    extent: float | None = None,
) -> Box:
    """La caja de un lado en la imagen (sus cuatro esquinas, en caja alineada), agrandada `inner`, `outer` y
    `vertical` alturas de disco. En una manga, la pila que podría cargarse: `extent` píxeles desde el anclaje."""
    far = ref.outer_s if ref.kind == "stack" else ref.anchor_s + (extent if extent is not None else height * 0.5)
    s0, s1 = ref.anchor_s - inner * height, far + outer * height
    half = height / 2.0 + vertical * height
    corners = [line.moved(*offset).point(side_line_s(sign, s), ref.axis_t + t) for s in (s0, s1)
               for t in (-half, half)]
    xs = [p[0] for p in corners]
    ys = [p[1] for p in corners]
    return min(xs), min(ys), max(xs), max(ys)


def inside_box(point: tuple[float, float], box: Box) -> bool:
    return box[0] <= point[0] <= box[2] and box[1] <= point[1] <= box[3]


def overlaps(a: Box, b: Box) -> bool:
    return _overlap(a, b)


def sample_points(image: np.ndarray, points: list[tuple[float, float]]) -> np.ndarray:
    xs = np.array([p[0] for p in points])
    ys = np.array([p[1] for p in points])
    return sample(image, xs, ys)
