"""La geometría del lector de los discos (contrato de la C2a, §4.5): funciones puras sobre NumPy.

Coordenadas: las del fotograma de pie y sin espejo (`frames.py`), x a la derecha e y hacia abajo. Una **recta** (`Line`)
es un punto y una dirección unitaria; sobre ella, `s` va a lo largo (hacia la derecha de la imagen si la dirección
apunta allí) y `t` en perpendicular, hacia abajo cuando la recta es horizontal. Un **recorte rectificado** es la imagen
muestreada sobre una rejilla de `(s, t)` con un píxel de paso: las filas son las `t` y las columnas las `s`.

La escala del canto, **sin ningún `cos θ`**: el canto visible de la fila `u` de un disco (u = −1 arriba, +1 abajo) es su
generatriz delantera, a la profundidad `Z − R·c` con `c = √(1 − u²)`; como `Z/f = D/H`, a lo largo de la barra son

    k(u) = (D / H) · (1 − ρ·c)   mm por píxel,   ρ = H / (2f).

Y la cara interior de la pila, que se ve de canto desde el centro de la barra, ocupa en esa fila, desde el final del
canto hacia dentro y en milímetros de esa misma escala,

    E(u) = |X_in| · 2ρc / (1 + ρc),

con `|X_in|` la distancia de la cara al eje óptico a lo largo de la barra.
"""

from __future__ import annotations

import math
from dataclasses import dataclass

import numpy as np

# Del BGR de OpenCV y de `frames.py` al gris (BT.601), convertido solo lo que se mira.
GRAY_WEIGHTS = np.array([0.114, 0.587, 0.299], dtype=np.float32)


def gray(image: np.ndarray) -> np.ndarray:
    """La imagen en gris, `float32`. Una imagen que ya es gris se devuelve en `float32`."""
    if image.ndim == 2:
        return image.astype(np.float32, copy=False)
    return image.astype(np.float32) @ GRAY_WEIGHTS


def sample(image: np.ndarray, xs: np.ndarray, ys: np.ndarray) -> np.ndarray:
    """Muestreo bilineal de `image` (gris, o BGR que se pasa a gris) en los puntos `(xs, ys)`, de cualquier forma.

    Los píxeles tienen su centro en las coordenadas enteras. Un punto fuera de la imagen da NaN: quien muestrea decide
    qué hacer con lo que no se ve."""
    xs = np.asarray(xs, dtype=np.float64)
    ys = np.asarray(ys, dtype=np.float64)
    height, width = image.shape[:2]
    inside = (xs >= 0.0) & (xs <= width - 1) & (ys >= 0.0) & (ys <= height - 1)
    x = np.clip(xs, 0.0, width - 1.000001)
    y = np.clip(ys, 0.0, height - 1.000001)
    x0 = np.floor(x).astype(np.intp)
    y0 = np.floor(y).astype(np.intp)
    fx = (x - x0).astype(np.float32)
    fy = (y - y0).astype(np.float32)
    if image.ndim == 3:
        a = image[y0, x0].astype(np.float32) @ GRAY_WEIGHTS
        b = image[y0, x0 + 1].astype(np.float32) @ GRAY_WEIGHTS
        c = image[y0 + 1, x0].astype(np.float32) @ GRAY_WEIGHTS
        d = image[y0 + 1, x0 + 1].astype(np.float32) @ GRAY_WEIGHTS
    else:
        a = image[y0, x0].astype(np.float32)
        b = image[y0, x0 + 1].astype(np.float32)
        c = image[y0 + 1, x0].astype(np.float32)
        d = image[y0 + 1, x0 + 1].astype(np.float32)
    top = a + (b - a) * fx
    bottom = c + (d - c) * fx
    values = top + (bottom - top) * fy
    return np.where(inside, values, np.float32(np.nan)).astype(np.float32)


@dataclass(frozen=True)
class Line:
    """Una recta de la imagen: un punto `(x, y)` y una dirección unitaria `(dx, dy)`."""

    x: float
    y: float
    dx: float
    dy: float

    @classmethod
    def through(cls, a: tuple[float, float], b: tuple[float, float]) -> Line:
        """La recta de `a` a `b`, con el punto en medio de los dos."""
        vx, vy = b[0] - a[0], b[1] - a[1]
        length = math.hypot(vx, vy)
        if length == 0.0:
            raise ValueError("una recta necesita dos puntos distintos")
        return cls((a[0] + b[0]) / 2.0, (a[1] + b[1]) / 2.0, vx / length, vy / length)

    def point(self, s: float, t: float = 0.0) -> tuple[float, float]:
        return self.x + s * self.dx - t * self.dy, self.y + s * self.dy + t * self.dx

    def coords(self, x: float, y: float) -> tuple[float, float]:
        """`(s, t)` del punto `(x, y)`."""
        rx, ry = x - self.x, y - self.y
        return rx * self.dx + ry * self.dy, -rx * self.dy + ry * self.dx

    def moved(self, ox: float, oy: float) -> Line:
        return Line(self.x + ox, self.y + oy, self.dx, self.dy)

    def recentered(self, s: float, t: float = 0.0) -> Line:
        x, y = self.point(s, t)
        return Line(x, y, self.dx, self.dy)

    @property
    def tilt_deg(self) -> float:
        """Lo que se separa de la horizontal, en grados (0 a 90)."""
        return math.degrees(math.atan2(abs(self.dy), abs(self.dx)))


def rectify(
    image: np.ndarray,
    line: Line,
    s_values: np.ndarray,
    t_values: np.ndarray,
    offset: tuple[float, float] = (0.0, 0.0),
) -> np.ndarray:
    """El recorte rectificado: `[len(t_values), len(s_values)]`, en gris, con NaN fuera de la imagen. `offset` es el
    desplazamiento de la cámara que se compensa al recortar (§4.4)."""
    s = np.asarray(s_values, dtype=np.float64)[np.newaxis, :]
    t = np.asarray(t_values, dtype=np.float64)[:, np.newaxis]
    xs = line.x + offset[0] + s * line.dx - t * line.dy
    ys = line.y + offset[1] + s * line.dy + t * line.dx
    return sample(image, xs, ys)


def rim_scale(u: np.ndarray | float, diameter_mm: float, height_px: float, focal_px: float) -> np.ndarray:
    """`k(u)`: los milímetros por píxel a lo largo de la barra en el canto de la fila `u` (el docstring del módulo)."""
    rho = height_px / (2.0 * focal_px)
    c = np.sqrt(np.clip(1.0 - np.square(u), 0.0, 1.0))
    return (diameter_mm / height_px) * (1.0 - rho * c)


def inner_face_mm(
    u: np.ndarray | float, inner_mm: float, height_px: float, focal_px: float
) -> np.ndarray:
    """`E(u)`: lo que ocupa la cara interior de la pila en la fila `u`, desde el final del canto, en los milímetros de
    esa fila (el docstring del módulo). `inner_mm` es `|X_in|`."""
    rho = height_px / (2.0 * focal_px)
    c = np.sqrt(np.clip(1.0 - np.square(u), 0.0, 1.0))
    return inner_mm * 2.0 * rho * c / (1.0 + rho * c)


def parabola_peak(values: np.ndarray, index: int) -> float:
    """La posición fraccionaria del extremo en `index` por la parábola de sus dos vecinos; `index` si está en un borde
    o la parábola no tiene vértice."""
    if index <= 0 or index >= len(values) - 1:
        return float(index)
    left, middle, right = float(values[index - 1]), float(values[index]), float(values[index + 1])
    denominator = left - 2.0 * middle + right
    if not math.isfinite(denominator) or denominator == 0.0:
        return float(index)
    shift = 0.5 * (left - right) / denominator
    return index + max(-0.5, min(0.5, shift))


def derivative(values: np.ndarray, axis: int) -> np.ndarray:
    """La derivada centrada a lo largo de `axis`, del mismo tamaño (con NaN donde no hay vecinos)."""
    values = np.asarray(values, dtype=np.float32)
    out = np.full(values.shape, np.nan, dtype=np.float32)
    head = [slice(None)] * values.ndim
    tail = [slice(None)] * values.ndim
    middle = [slice(None)] * values.ndim
    head[axis], tail[axis], middle[axis] = slice(2, None), slice(None, -2), slice(1, -1)
    out[tuple(middle)] = 0.5 * (values[tuple(head)] - values[tuple(tail)])
    return out


def floor4(value: float) -> float:
    """Truncado hacia abajo a cuatro decimales (`protocol.md` §3.4): redondear podría subir un 0,94996 a 0,95 y hacer
    «segura» una lectura que el PC no dio por tal."""
    return math.floor(value * 10_000.0) / 10_000.0
