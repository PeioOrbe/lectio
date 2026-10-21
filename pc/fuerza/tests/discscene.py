"""Una escena sintética para el lector de los discos (contrato de la C2a, §9.1). **No sale de ningún vídeo**: una cámara
estenopeica, una barra olímpica con sus pilas de discos, un rack, un fondo con textura y una persona de palitos, todo
inventado y con semilla.

- **La cámara**: estenopeica, con `f`, `cx`, `cy` elegibles. Coordenadas de cámara: X a la derecha, Y hacia abajo, Z
  hacia delante; el suelo y las alturas van en un mundo con y hacia arriba (`Rig.camera_height`).
- **La barra**: su centro en 3D, guiñada (alrededor de la vertical) y alabeo (alrededor del eje óptico), con el eje, los
  collarines (la pestaña de la manga), las mangas, las pilas —cilindros del mismo radio, con el canto redondeado (r = 5
  mm), los surcos de las juntas de profundidad ajustable (0 = invisibles) y la cara interior con su propio brillo
  (igual que el canto: pliegue invisible)— y, si se quiere, un cierre fuera de la pila.
- **El rack**: dos postes junto a la cara interior de las pilas, detrás de la barra, y sus ganchos.
- **La persona**: palitos en 3D (de pie, tumbada en la banca vista desde los pies, agachada junto a una pila) que se
  proyectan con la misma cámara; da su postura y su caja como `Seen`, y se pinta en la imagen delante o detrás de la
  barra.
- **El ruido**: el de un H.264 con un clave por segundo, imitado en NumPy: uno por bloques de 4×4 y otro por píxel que
  cambian una vez por segundo (los P copian el ruido del clave) y uno pequeño por fotograma.

Solo se rinde de nuevo lo que cambia: el fondo y el rack, una vez; la barra, una vez por cada posición y carga
(con supermuestreo de 2×2 en su caja); la persona, por fotograma.
"""

from __future__ import annotations

import fractions
import math
from collections.abc import Callable, Iterable
from dataclasses import dataclass, field, replace

import numpy as np

from fuerza.detector.frames import Frame
from fuerza.detector.pose import KEYPOINTS, Box, Pose, Seen
from fuerza.records import FLAG_KEY_FRAME, KIND_CONFIG, KIND_FRAME, Lfz1Disc, Lfz1Header, encode_header, encode_record

MICROS = 1_000_000
ANALYSIS_STEP = round(MICROS / 15)  # los fotogramas analizados, a 15 fps

# Los discos de los ejemplos del contrato: 25/37/49/61 mm de grosor para 5/10/15/20 kg, 450 mm de diámetro.
THICKNESS = {20.0: 61.0, 15.0: 49.0, 10.0: 37.0, 5.0: 25.0}
DIAMETER = 450.0
GAP = 0.5
COLLAR_GAP = 1310.0  # entre las caras interiores de los collarines
SLEEVE_LEN = 415.0
SHAFT_R = 14.25
FLANGE_R = 35.0
FLANGE_W = 30.0
SLEEVE_R = 25.0


def inventory(thickness: dict[float, float] = THICKNESS, diameter: float = DIAMETER, count: int = 2) -> tuple[
        Lfz1Disc, ...]:
    """El inventario de la cabecera: dos de cada peso (o `count`), con su diámetro y su grosor en mm."""
    return tuple(
        Lfz1Disc(weight_kg=w, count=count, color_argb=None, diameter_mm=round(diameter), thickness_mm=round(t))
        for w, t in sorted(thickness.items(), reverse=True)
    )


def header(width: int = 1080, height: int = 1920, discs: tuple[Lfz1Disc, ...] | None = None,
           bar: float | None = 20.0, session: str = "discos-0001") -> Lfz1Header:
    """Una cabecera de pie (sin girar ni espejo) con la barra y los discos de la sesión."""
    return Lfz1Header(session, width, height, 0, False, 30, 8_000_000, "2026-10-21T08:00:00Z",
                      bar_weight_kg=bar, discs=inventory() if discs is None else discs)


# --------------------------------------------------------------------------------------------- la escena


@dataclass(frozen=True)
class Cam:
    width: int = 1080
    height: int = 1920
    f: float = 690.0
    cx: float | None = None
    cy: float | None = None

    @property
    def px(self) -> float:
        return self.width / 2.0 if self.cx is None else self.cx

    @property
    def py(self) -> float:
        return self.height / 2.0 if self.cy is None else self.cy

    def project(self, point: tuple[float, float, float]) -> tuple[float, float]:
        x, y, z = point
        return self.px + self.f * x / z, self.py + self.f * y / z


@dataclass(frozen=True)
class Look:
    """Los brillos de la escena, en grises."""

    rim: float = 58.0  # el canto de los discos
    face: float = 38.0  # la cara interior (igual que `rim`: el pliegue no se ve)
    groove: float = 0.0  # la profundidad de los surcos de las juntas, de 0 (invisibles) a 1
    rim_by_weight: tuple[tuple[float, float], ...] = ()  # un canto distinto por peso, si se quiere
    rounding: float = 5.0  # el radio del canto redondeado, en mm
    steel: float = 200.0
    post: float = 85.0
    background: float = 135.0
    texture: float = 18.0
    person: float = 95.0
    clip: bool = False  # un cierre fuera de cada pila
    fold: bool = True  # sin él, la cara interior tiene la luz del canto de su fila: el pliegue no se ve


@dataclass(frozen=True)
class Bar:
    """Una barra en la escena: su centro en coordenadas de cámara (mm), guiñada y alabeo (grados), y los discos de
    cada lado, de dentro afuera."""

    center: tuple[float, float, float]
    left: tuple[float, ...] = ()
    right: tuple[float, ...] = ()
    yaw: float = 0.0
    roll: float = 0.0
    tube: bool = False  # una barra de dominadas: un tubo del mismo grosor de punta a punta, sin collarines ni mangas

    def moved(self, dx: float = 0.0, dy: float = 0.0, dz: float = 0.0) -> Bar:
        x, y, z = self.center
        return replace(self, center=(x + dx, y + dy, z + dz))


@dataclass(frozen=True)
class Body:
    """Una persona: sus 17 puntos de COCO en coordenadas de cámara (mm), la confianza de cada uno, si está delante o
    detrás de la barra, y si el modelo acepta su postura (si no, solo se ve su caja)."""

    points: tuple[tuple[float, float, float], ...]
    scores: tuple[float, ...] = (0.9,) * 17
    in_front: bool = True
    accepted: bool = True


@dataclass(frozen=True)
class Moment:
    """Lo que hay en un instante: la barra, la persona, otras cajas y cuánto se ha movido la cámara (px)."""

    bar: Bar | None
    body: Body | None = None
    others: tuple[Box, ...] = ()
    shift: tuple[int, int] = (0, 0)
    props: tuple[Bar, ...] = ()  # otras barras quietas: los discos guardados, una barra de dominadas


@dataclass
class Rig:
    """La escena fija: la cámara, los brillos, el rack (o ninguno), el fondo y el ruido."""

    cam: Cam = field(default_factory=Cam)
    look: Look = field(default_factory=Look)
    thickness: dict[float, float] = field(default_factory=lambda: dict(THICKNESS))
    diameter: float = DIAMETER
    camera_height: float = 1000.0
    rack: tuple[float, float, float] | None = (0.0, 1400.0, 3500.0)  # el centro de los ganchos: x, altura, z
    post_inset: float = 60.0  # el centro de cada poste, hacia dentro de la cara del collarín
    seed: int = 7
    key_noise: float = 2.0  # por píxel, cada segundo
    block_noise: float = 1.5  # por bloque de 4×4, cada segundo
    frame_noise: float = 0.0  # por píxel, cada fotograma (los P de un fondo quieto apenas cambian)
    texture_seed: int | None = None  # la textura del fondo (sin él, la de `seed`); se comparte entre escenas
    noise_rows: tuple[int, int] | None = None  # el ruido, solo en estas filas (las que se miran): para ir rápido
    _base: np.ndarray | None = field(default=None, repr=False)
    _clean: dict[Moment, np.ndarray] = field(default_factory=dict, repr=False)
    _images: dict[tuple[Moment, int], np.ndarray] = field(default_factory=dict, repr=False)
    _bars: dict[object, tuple[np.ndarray, np.ndarray, tuple[int, int]]] = field(default_factory=dict, repr=False)
    _noise: tuple[int, np.ndarray] | None = field(default=None, repr=False)

    # ------------------------------------------------------------------------- dónde está cada cosa

    def world(self, x: float, height: float, z: float) -> tuple[float, float, float]:
        """De un punto del mundo (altura sobre el suelo) a coordenadas de cámara."""
        return x, self.camera_height - height, z

    def rack_bar(self, left: Iterable[float] = (), right: Iterable[float] = (), **kwargs: float) -> Bar:
        """La barra en los ganchos del rack."""
        assert self.rack is not None
        x, height, z = self.rack
        return Bar(self.world(x, height, z), tuple(left), tuple(right), **kwargs)

    def bar_image_line(self, bar: Bar) -> tuple[tuple[float, float], tuple[float, float]]:
        """Los dos collarines de la barra en la imagen (izquierdo y derecho)."""
        return self.cam.project(_on_bar(bar, -COLLAR_GAP / 2)), self.cam.project(_on_bar(bar, COLLAR_GAP / 2))

    def disc_height_px(self, bar: Bar) -> float:
        return self.cam.f * self.diameter / bar.center[2]

    # ------------------------------------------------------------------------- la imagen

    def base(self) -> np.ndarray:
        """El fondo con su textura, los postes y los ganchos: una vez por escena."""
        if self._base is not None:
            return self._base
        cam = self.cam
        look = self.look
        image = _texture(cam.width, cam.height, self.seed if self.texture_seed is None else self.texture_seed,
                         look.background, look.texture).copy()
        if self.rack is not None:
            x0, height, z0 = self.rack
            for sign in (-1, 1):
                center = x0 + sign * (COLLAR_GAP / 2 - self.post_inset)
                left = cam.project(self.world(center - 37.5, 2300.0, z0 + 120.0))
                right = cam.project(self.world(center + 37.5, 0.0, z0 + 120.0))
                xa, xb = sorted((left[0], right[0]))
                ya, yb = sorted((left[1], right[1]))
                _fill_rect(image, xa, ya, xb, yb, look.post)
                # El gancho: una pieza bajo el eje, delante del poste.
                hook_a = cam.project(self.world(center - 30.0, height - 15.0, z0 - 20.0))
                hook_b = cam.project(self.world(center + 30.0, height - 70.0, z0 - 20.0))
                _fill_rect(image, min(hook_a[0], hook_b[0]), min(hook_a[1], hook_b[1]),
                           max(hook_a[0], hook_b[0]), max(hook_a[1], hook_b[1]), look.post * 0.6)
        self._base = image
        return image

    def render(self, moment: Moment) -> np.ndarray:
        """La imagen limpia (gris, `float32`) de un instante."""
        canvas = self.base().copy()
        body = moment.body
        if body is not None and not body.in_front:
            self._draw_body(canvas, body)
        for bar in (*moment.props, *([moment.bar] if moment.bar is not None else [])):
            color, alpha, (x0, y0) = self._bar(bar)
            h, w = alpha.shape
            ys, xs = slice(max(0, y0), min(canvas.shape[0], y0 + h)), slice(max(0, x0), min(canvas.shape[1], x0 + w))
            sub_y = slice(ys.start - y0, ys.stop - y0)
            sub_x = slice(xs.start - x0, xs.stop - x0)
            region = canvas[ys, xs]
            a = alpha[sub_y, sub_x]
            canvas[ys, xs] = color[sub_y, sub_x] * a + region * (1.0 - a)
        if body is not None and body.in_front:
            self._draw_body(canvas, body)
        if moment.shift != (0, 0):
            canvas = _shifted(canvas, *moment.shift)
        return canvas

    def image(self, moment: Moment, pts: int) -> np.ndarray:
        """El fotograma de `pts`: la imagen limpia con el ruido de su segundo y el suyo, en `uint8` gris. Sin ruido
        por fotograma, los de un mismo instante quieto dentro de un segundo son el mismo (como los P de un fondo
        quieto): se dan de nuevo, sin rehacerlos. Nadie los modifica."""
        key = (moment, pts // MICROS)
        if not self.frame_noise and key in self._images:
            return self._images[key]
        clean = self._clean.get(moment)
        if clean is None:
            clean = self.render(moment)
            if len(self._clean) > 8:
                self._clean.clear()
            self._clean[moment] = clean
        image = self.noisy(clean, pts)
        if not self.frame_noise:
            if len(self._images) > 4:
                self._images.clear()
            self._images[key] = image
        return image

    def noisy(self, clean: np.ndarray, pts: int) -> np.ndarray:
        second = pts // MICROS
        if self._noise is None or self._noise[0] != second:
            rng = np.random.default_rng((self.seed, second))
            h, w = clean.shape
            top, bottom = (0, h) if self.noise_rows is None else (max(0, self.noise_rows[0] // 4 * 4),
                                                                  min(h, self.noise_rows[1]))
            band = bottom - top
            noise = np.zeros((h, w), np.float32)
            if self.key_noise:
                noise[top:bottom] = rng.normal(scale=self.key_noise, size=(band, w)).astype(np.float32)
            if self.block_noise:
                blocks = rng.normal(scale=self.block_noise, size=((band + 3) // 4, (w + 3) // 4)).astype(np.float32)
                noise[top:bottom] += np.repeat(np.repeat(blocks, 4, axis=0), 4, axis=1)[:band, :w]
            self._noise = (second, noise)
        image = clean + self._noise[1]
        if self.frame_noise:
            rng = np.random.default_rng((self.seed, pts, 1))
            image += rng.normal(scale=self.frame_noise, size=image.shape).astype(np.float32)
        return np.clip(image + 0.5, 0, 255).astype(np.uint8)

    def frame(self, moment: Moment, pts: int, bgr: bool = False) -> Frame:
        image = self.image(moment, pts)
        if bgr:
            image = np.repeat(image[:, :, np.newaxis], 3, axis=2)
        return Frame(pts, self.cam.width, self.cam.height, _image=image)

    def seen(self, moment: Moment) -> Seen:
        """Lo que daría el modelo: la postura (si se acepta) y la caja de la persona, y las demás cajas."""
        body = moment.body
        if body is None:
            return Seen(None, None, moment.others)
        points = [self._project(p, moment.shift) for p in body.points]
        pose = Pose(tuple((x, y, s) for (x, y), s in zip(points, body.scores, strict=True)))
        xs = [x for x, _ in points]
        ys = [y for _, y in points]
        margin = 0.03 * max(max(xs) - min(xs), max(ys) - min(ys))  # como la de un detector: ajustada
        box = (min(xs) - margin, min(ys) - margin, max(xs) + margin, max(ys) + margin)
        return Seen(pose if body.accepted else None, box, moment.others)

    # ------------------------------------------------------------------------- piezas

    def _project(self, point: tuple[float, float, float], shift: tuple[int, int] = (0, 0)) -> tuple[float, float]:
        x, y = self.cam.project(point)
        return x + shift[0], y + shift[1]

    def _bar(self, bar: Bar) -> tuple[np.ndarray, np.ndarray, tuple[int, int]]:
        key = (bar, self.look, tuple(sorted(self.thickness.items())), self.diameter, self.cam)
        cached = self._bars.get(key)
        if cached is None:
            cached = _render_bar(bar, self.cam, self.look, self.thickness, self.diameter)
            if len(self._bars) > 64:
                self._bars.clear()
            self._bars[key] = cached
        return cached

    def _draw_body(self, canvas: np.ndarray, body: Body) -> None:
        points = [self.cam.project(p) for p in body.points]
        shoulders = math.dist(points[5], points[6])
        hips = math.dist(points[11], points[12])
        thick = max(3.0, 0.12 * max(shoulders, hips, 20.0))
        value = self.look.person
        segments = [(5, 7), (7, 9), (6, 8), (8, 10), (11, 13), (13, 15), (12, 14), (14, 16), (5, 6), (11, 12)]
        for a, b in segments:
            _capsule(canvas, points[a], points[b], thick, value)
        middle_shoulders = ((points[5][0] + points[6][0]) / 2, (points[5][1] + points[6][1]) / 2)
        middle_hips = ((points[11][0] + points[12][0]) / 2, (points[11][1] + points[12][1]) / 2)
        _capsule(canvas, middle_shoulders, middle_hips, max(thick, 0.45 * shoulders), value)
        _capsule(canvas, points[0], points[0], max(thick, 0.3 * shoulders), value * 1.1)


# --------------------------------------------------------------------------------------------- la barra, por rayos


def _rotation(bar: Bar) -> np.ndarray:
    yaw, roll = math.radians(bar.yaw), math.radians(bar.roll)
    ry = np.array([[math.cos(yaw), 0.0, math.sin(yaw)], [0.0, 1.0, 0.0], [-math.sin(yaw), 0.0, math.cos(yaw)]])
    rz = np.array([[math.cos(roll), -math.sin(roll), 0.0], [math.sin(roll), math.cos(roll), 0.0], [0.0, 0.0, 1.0]])
    return ry @ rz


def _on_bar(bar: Bar, along: float, radial: tuple[float, float] = (0.0, 0.0)) -> tuple[float, float, float]:
    point = _rotation(bar) @ np.array([along, radial[0], radial[1]]) + np.array(bar.center)
    return float(point[0]), float(point[1]), float(point[2])


@dataclass(frozen=True)
class _Piece:
    """Un cilindro de la barra en su propio marco (eje x): de `x0` a `x1`, de radio `r`, y qué es."""

    x0: float
    x1: float
    r: float
    kind: str  # "steel", "stack-left", "stack-right"


def _pieces(bar: Bar, thickness: dict[float, float], diameter: float, look: Look) -> list[_Piece]:
    half = COLLAR_GAP / 2
    if bar.tube:
        return [_Piece(-650.0, 650.0, 16.0, "steel")]
    pieces = [
        _Piece(-half + FLANGE_W, half - FLANGE_W, SHAFT_R, "steel"),
        _Piece(-half, -half + FLANGE_W, FLANGE_R, "steel"),
        _Piece(half - FLANGE_W, half, FLANGE_R, "steel"),
        _Piece(-half - SLEEVE_LEN, -half, SLEEVE_R, "steel"),
        _Piece(half, half + SLEEVE_LEN, SLEEVE_R, "steel"),
    ]
    for side, discs in (("left", bar.left), ("right", bar.right)):
        if not discs:
            continue
        width = stack_width(discs, thickness)
        if side == "left":
            pieces.append(_Piece(-half - width, -half, diameter / 2, "stack-left"))
            if look.clip:
                pieces.append(_Piece(-half - width - 20.0, -half - width, 40.0, "steel"))
        else:
            pieces.append(_Piece(half, half + width, diameter / 2, "stack-right"))
            if look.clip:
                pieces.append(_Piece(half + width, half + width + 20.0, 40.0, "steel"))
    return pieces


def stack_width(discs: Iterable[float], thickness: dict[float, float] = THICKNESS) -> float:
    discs = list(discs)
    return sum(thickness[d] for d in discs) + GAP * max(0, len(discs) - 1)


def _render_bar(
    bar: Bar, cam: Cam, look: Look, thickness: dict[float, float], diameter: float, ss: int = 2
) -> tuple[np.ndarray, np.ndarray, tuple[int, int]]:
    """La barra por trazado de rayos en su caja, con supermuestreo `ss`×`ss`: su color y su cobertura por píxel."""
    rotation = _rotation(bar)
    center = np.array(bar.center)
    pieces = _pieces(bar, thickness, diameter, look)
    corners = []
    for piece in pieces:
        for x in (piece.x0, piece.x1):
            for a in (-piece.r, piece.r):
                for b in (-piece.r, piece.r):
                    corners.append(cam.project(_on_bar(bar, x, (a, b))))
    xs = [c[0] for c in corners]
    ys = [c[1] for c in corners]
    x0, y0 = math.floor(min(xs)) - 2, math.floor(min(ys)) - 2
    x1, y1 = math.ceil(max(xs)) + 2, math.ceil(max(ys)) + 2
    width, height = x1 - x0, y1 - y0
    sub = (np.arange(ss) + 0.5) / ss - 0.5
    gx = (x0 + np.arange(width)[:, None] + sub[None, :]).reshape(-1)
    gy = (y0 + np.arange(height)[:, None] + sub[None, :]).reshape(-1)
    depth = np.full((gy.size, gx.size), np.inf)
    value = np.zeros((gy.size, gx.size), dtype=np.float64)
    origin = -rotation.T @ center
    light = rotation.T @ np.array([0.0, -0.6, -0.8])
    light /= np.linalg.norm(light)
    for piece in pieces:
        bx = [cam.project(_on_bar(bar, x, (a, b))) for x in (piece.x0, piece.x1) for a in (-piece.r, piece.r)
              for b in (-piece.r, piece.r)]
        px0 = max(0, int(math.floor((min(p[0] for p in bx) - 1 - x0) * ss)))
        px1 = min(gx.size, int(math.ceil((max(p[0] for p in bx) + 1 - x0) * ss)))
        py0 = max(0, int(math.floor((min(p[1] for p in bx) - 1 - y0) * ss)))
        py1 = min(gy.size, int(math.ceil((max(p[1] for p in bx) + 1 - y0) * ss)))
        if px1 <= px0 or py1 <= py0:
            continue
        rx = (gx[px0:px1] - cam.px) / cam.f
        ry = (gy[py0:py1] - cam.py) / cam.f
        dirs = np.stack(np.broadcast_arrays(rx[None, :], ry[:, None], np.ones((1, 1))), axis=-1)
        v = dirs @ rotation  # = (Rᵀ d) para cada rayo
        t, shade = _hit(origin, v, piece, light, bar, look, thickness)
        sub_depth = depth[py0:py1, px0:px1]
        closer = t < sub_depth
        sub_depth[closer] = t[closer]
        value[py0:py1, px0:px1][closer] = shade[closer]
    hit = np.isfinite(depth)
    alpha = hit.reshape(height, ss, width, ss).mean(axis=(1, 3))
    total = np.where(hit, value, 0.0).reshape(height, ss, width, ss).sum(axis=(1, 3))
    count = hit.reshape(height, ss, width, ss).sum(axis=(1, 3))
    color = np.where(count > 0, total / np.maximum(count, 1), 0.0)
    return color.astype(np.float32), alpha.astype(np.float32), (x0, y0)


def _hit(
    origin: np.ndarray, v: np.ndarray, piece: _Piece, light: np.ndarray, bar: Bar, look: Look,
    thickness: dict[float, float],
) -> tuple[np.ndarray, np.ndarray]:
    """El primer punto de cada rayo en un cilindro (canto y tapas), y su brillo. Los rayos que no lo tocan llevan
    `inf` y su brillo no se usa: sin avisos de NumPy, que en los tests son errores."""
    with np.errstate(invalid="ignore", divide="ignore", over="ignore"):
        return _hit_inside(origin, v, piece, light, bar, look, thickness)


def _hit_inside(
    origin: np.ndarray, v: np.ndarray, piece: _Piece, light: np.ndarray, bar: Bar, look: Look,
    thickness: dict[float, float],
) -> tuple[np.ndarray, np.ndarray]:
    vx, vy, vz = v[..., 0], v[..., 1], v[..., 2]
    ox, oy, oz = origin
    r = piece.r
    a = vy * vy + vz * vz
    b = 2.0 * (oy * vy + oz * vz)
    c = oy * oy + oz * oz - r * r
    disc = b * b - 4.0 * a * c
    with np.errstate(invalid="ignore", divide="ignore"):
        t_rim = (-b - np.sqrt(np.maximum(disc, 0.0))) / (2.0 * a)
    x_rim = ox + t_rim * vx
    rim = (disc >= 0) & (t_rim > 0) & (x_rim >= piece.x0) & (x_rim <= piece.x1)
    t = np.where(rim, t_rim, np.inf)
    cap_side = np.zeros(t.shape, dtype=np.int8)
    for code, xc in ((1, piece.x0), (2, piece.x1)):
        with np.errstate(invalid="ignore", divide="ignore"):
            tc = (xc - ox) / vx
        yc, zc = oy + tc * vy, oz + tc * vz
        cap = (tc > 0) & (yc * yc + zc * zc <= r * r) & (tc < t)
        t = np.where(cap, tc, t)
        cap_side = np.where(cap, code, cap_side)
    py, pz = oy + t * vy, oz + t * vz
    px = ox + t * vx
    if piece.kind == "steel":
        normal_y, normal_z = py / r, pz / r
        lambert = np.clip(normal_y * light[1] + normal_z * light[2], 0.0, 1.0)
        shade = look.steel * (0.8 + 0.2 * lambert)  # acero: claro también por debajo, con su borde
        shade = np.where(cap_side > 0, look.steel * 0.7, shade)
        return t, shade
    # Una pila: el canto por discos, con sus juntas y su redondeo; la cara interior, con su brillo.
    discs = bar.left if piece.kind == "stack-left" else bar.right
    half = COLLAR_GAP / 2
    out = -px - half if piece.kind == "stack-left" else px - half  # mm hacia fuera desde la cara interior
    normal_y, normal_z = py / r, pz / r
    lambert = np.clip(normal_y * light[1] + normal_z * light[2], 0.0, 1.0)
    base = np.full(t.shape, look.rim)
    by_weight = dict(look.rim_by_weight)
    edges = []
    position = 0.0
    for index, weight in enumerate(discs):
        start, end = position, position + thickness[weight]
        if weight in by_weight:
            base = np.where((out >= start) & (out <= end + GAP), by_weight[weight], base)
        edges.append((start, end))
        position = end + GAP
    total = position - GAP
    rounding = max(look.rounding, 1e-6)
    shade = base * (0.6 + 0.4 * lambert)
    # Las juntas: un surco en V del ancho del redondeo a cada lado.
    for index in range(len(edges) - 1):
        joint = (edges[index][1] + edges[index + 1][0]) / 2.0
        closeness = np.clip(1.0 - np.abs(out - joint) / rounding, 0.0, 1.0)
        shade = shade * (1.0 - look.groove * closeness ** 2)
    # El redondeo de fuera oscurece; el de dentro se funde con la cara.
    outer_close = np.clip(1.0 - (total - out) / rounding, 0.0, 1.0)
    shade = shade * (1.0 - 0.5 * outer_close ** 2)
    inner_close = np.clip(1.0 - out / rounding, 0.0, 1.0)
    inner_cap = 2 if piece.kind == "stack-left" else 1
    if look.fold:
        shade = shade + (look.face - shade) * 0.5 * inner_close ** 2
        shade = np.where(cap_side == inner_cap, look.face, shade)
    else:
        # La cara con la luz del canto de su misma fila (la de una normal de cilindro a esa altura): de canto a cara no
        # cambia nada.
        row_y = np.clip(py / r, -1.0, 1.0)
        row_lambert = np.clip(row_y * light[1] - np.sqrt(1.0 - row_y ** 2) * light[2], 0.0, 1.0)
        shade = np.where(cap_side == inner_cap, base * (0.6 + 0.4 * row_lambert), shade)
    shade = np.where((cap_side > 0) & (cap_side != inner_cap), look.rim * 0.5, shade)
    return t, shade


# --------------------------------------------------------------------------------------------- dibujo


_TEXTURES: dict[tuple[int, int, int, float, float], np.ndarray] = {}


def _texture(width: int, height: int, seed: int, background: float, amplitude: float) -> np.ndarray:
    """El fondo con textura (manchas de tres tamaños y grano), el mismo para la misma semilla: se guarda y se
    reutiliza entre escenas."""
    key = (width, height, seed, background, amplitude)
    cached = _TEXTURES.get(key)
    if cached is not None:
        return cached
    rng = np.random.default_rng(seed)
    image = np.full((height, width), background, dtype=np.float32)
    for scale, weight in ((96, 1.0), (24, 0.5), (6, 0.25)):
        coarse = rng.normal(size=(height // scale + 3, width // scale + 3)).astype(np.float32)
        image += amplitude * weight * _upsample(coarse, scale, height, width)
    image += rng.normal(scale=1.5, size=image.shape).astype(np.float32)
    if len(_TEXTURES) > 16:
        _TEXTURES.clear()
    _TEXTURES[key] = image
    return image


def _upsample(coarse: np.ndarray, scale: int, height: int, width: int) -> np.ndarray:
    ys = (np.arange(height) + 0.5) / scale
    xs = (np.arange(width) + 0.5) / scale
    y0 = np.floor(ys).astype(int)
    x0 = np.floor(xs).astype(int)
    fy = (ys - y0)[:, None].astype(np.float32)
    fx = (xs - x0)[None, :].astype(np.float32)
    a = coarse[y0][:, x0]
    b = coarse[y0][:, x0 + 1]
    c = coarse[y0 + 1][:, x0]
    d = coarse[y0 + 1][:, x0 + 1]
    return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy


def _fill_rect(image: np.ndarray, x0: float, y0: float, x1: float, y1: float, value: float) -> None:
    """Un rectángulo con los bordes en fracción de píxel (cobertura por eje)."""
    h, w = image.shape
    xs = np.arange(max(0, math.floor(x0)), min(w, math.ceil(x1) + 1))
    ys = np.arange(max(0, math.floor(y0)), min(h, math.ceil(y1) + 1))
    if xs.size == 0 or ys.size == 0:
        return
    cx = np.clip(np.minimum(xs + 1, x1) - np.maximum(xs, x0), 0.0, 1.0)
    cy = np.clip(np.minimum(ys + 1, y1) - np.maximum(ys, y0), 0.0, 1.0)
    cover = (cy[:, None] * cx[None, :]).astype(np.float32)
    region = image[ys[0] : ys[-1] + 1, xs[0] : xs[-1] + 1]
    region[:] = region * (1 - cover) + value * cover


def _capsule(image: np.ndarray, a: tuple[float, float], b: tuple[float, float], radius: float, value: float) -> None:
    h, w = image.shape
    x0 = max(0, int(math.floor(min(a[0], b[0]) - radius - 1)))
    x1 = min(w, int(math.ceil(max(a[0], b[0]) + radius + 2)))
    y0 = max(0, int(math.floor(min(a[1], b[1]) - radius - 1)))
    y1 = min(h, int(math.ceil(max(a[1], b[1]) + radius + 2)))
    if x1 <= x0 or y1 <= y0:
        return
    ys, xs = np.mgrid[y0:y1, x0:x1].astype(np.float32) + 0.5
    dx, dy = b[0] - a[0], b[1] - a[1]
    length2 = dx * dx + dy * dy
    if length2 > 0:
        along = np.clip(((xs - a[0]) * dx + (ys - a[1]) * dy) / length2, 0.0, 1.0)
    else:
        along = np.zeros_like(xs)
    distance = np.hypot(xs - (a[0] + along * dx), ys - (a[1] + along * dy))
    cover = np.clip(radius + 0.5 - distance, 0.0, 1.0)
    region = image[y0:y1, x0:x1]
    region[:] = region * (1 - cover) + value * cover


def _shifted(image: np.ndarray, dx: int, dy: int) -> np.ndarray:
    out = np.empty_like(image)
    out[:] = image.mean()
    h, w = image.shape
    out[max(0, dy) : h + min(0, dy), max(0, dx) : w + min(0, dx)] = \
        image[max(0, -dy) : h + min(0, -dy), max(0, -dx) : w + min(0, -dx)]
    return out


# --------------------------------------------------------------------------------------------- la persona


def standing(rig: Rig, x: float, z: float, hands: tuple[tuple[float, float, float], tuple[float, float, float]] |
             None = None, *, hip_drop: float = 0.0, scores: dict[int, float] | None = None, in_front: bool = False,
             accepted: bool = True) -> Body:
    """De pie, de frente, en `(x, z)` del mundo. `hands`: dónde están sus muñecas (coordenadas de cámara); sin ellas,
    los brazos caídos. `hip_drop`: cuánto baja (mm), como en una sentadilla."""
    w = rig.world
    head = 1620.0 - hip_drop
    shoulder_h = 1450.0 - hip_drop
    hip_h = 950.0 - hip_drop
    points = {
        "nose": w(x, head, z - 90), "left_eye": w(x + 30, head + 30, z - 80), "right_eye": w(x - 30, head + 30, z - 80),
        "left_ear": w(x + 75, head + 10, z - 20), "right_ear": w(x - 75, head + 10, z - 20),
        "left_shoulder": w(x + 180, shoulder_h, z), "right_shoulder": w(x - 180, shoulder_h, z),
        "left_hip": w(x + 120, hip_h, z), "right_hip": w(x - 120, hip_h, z),
        "left_knee": w(x + 130, 500.0 - 0.3 * hip_drop, z - 0.6 * hip_drop),
        "right_knee": w(x - 130, 500.0 - 0.3 * hip_drop, z - 0.6 * hip_drop),
        "left_ankle": w(x + 130, 80.0, z), "right_ankle": w(x - 130, 80.0, z),
    }
    _arms(points, hands, rig, x, shoulder_h, hip_h, z)
    return _body(points, scores, in_front, accepted)


def lying(rig: Rig, x: float, head_z: float, hands: tuple[tuple[float, float, float], tuple[float, float, float]],
          *, scores: dict[int, float] | None = None) -> Body:
    """Tumbada en la banca, con la cabeza lejos y los pies hacia la cámara (vista desde los pies): el torso, escorzado;
    los hombros, de través."""
    w = rig.world
    bench = 480.0
    shoulder_z = head_z - 120.0
    hip_z = shoulder_z - 480.0
    points = {
        "nose": w(x, bench + 120.0, head_z), "left_eye": w(x + 30, bench + 140.0, head_z - 10),
        "right_eye": w(x - 30, bench + 140.0, head_z - 10), "left_ear": w(x + 75, bench + 90.0, head_z + 20),
        "right_ear": w(x - 75, bench + 90.0, head_z + 20),
        "left_shoulder": w(x + 180, bench + 60.0, shoulder_z), "right_shoulder": w(x - 180, bench + 60.0, shoulder_z),
        "left_hip": w(x + 120, bench + 40.0, hip_z), "right_hip": w(x - 120, bench + 40.0, hip_z),
        "left_knee": w(x + 200, bench + 40.0, hip_z - 420.0), "right_knee": w(x - 200, bench + 40.0, hip_z - 420.0),
        "left_ankle": w(x + 250, 80.0, hip_z - 500.0), "right_ankle": w(x - 250, 80.0, hip_z - 500.0),
    }
    shoulders = {"left": points["left_shoulder"], "right": points["right_shoulder"]}
    for side, hand in zip(("left", "right"), sorted(hands, key=lambda p: -p[0]), strict=True):
        s = shoulders[side]
        points[f"{side}_wrist"] = hand
        points[f"{side}_elbow"] = ((s[0] + hand[0]) / 2 + (60 if side == "left" else -60), (s[1] + hand[1]) / 2,
                                   (s[2] + hand[2]) / 2)
    return _body(points, scores, in_front=False, accepted=True)


def crouching(rig: Rig, x: float, z: float, hands: tuple[tuple[float, float, float], tuple[float, float, float]],
              *, scores: dict[int, float] | None = None, in_front: bool = True) -> Body:
    """De lado y agachada junto a una pila, cambiando discos: las manos en la pila."""
    w = rig.world
    points = {
        "nose": w(x, 1250.0, z - 100), "left_eye": w(x + 20, 1270.0, z - 90), "right_eye": w(x - 20, 1270.0, z - 90),
        "left_ear": w(x + 50, 1260.0, z - 20), "right_ear": w(x - 50, 1260.0, z - 20),
        "left_shoulder": w(x + 60, 1150.0, z - 120), "right_shoulder": w(x - 60, 1150.0, z + 120),
        "left_hip": w(x + 60, 800.0, z - 80), "right_hip": w(x - 60, 800.0, z + 80),
        "left_knee": w(x + 80, 450.0, z - 250), "right_knee": w(x - 80, 450.0, z - 50),
        "left_ankle": w(x + 80, 80.0, z - 150), "right_ankle": w(x - 80, 80.0, z + 50),
    }
    _arms(points, hands, rig, x, 1150.0, 800.0, z)
    return _body(points, scores, in_front, accepted=True)


def _arms(points: dict[str, tuple[float, float, float]],
          hands: tuple[tuple[float, float, float], tuple[float, float, float]] | None,
          rig: Rig, x: float, shoulder_h: float, hip_h: float, z: float) -> None:
    if hands is None:
        hands = (rig.world(x + 260, hip_h - 80, z), rig.world(x - 260, hip_h - 80, z))
    for side, hand in zip(("left", "right"), sorted(hands, key=lambda p: -p[0]), strict=True):
        shoulder = points[f"{side}_shoulder"]
        points[f"{side}_wrist"] = hand
        points[f"{side}_elbow"] = ((shoulder[0] + hand[0]) / 2 + (40 if side == "left" else -40),
                                   (shoulder[1] + hand[1]) / 2 + 60, (shoulder[2] + hand[2]) / 2 - 80)


def _body(points: dict[str, tuple[float, float, float]], scores: dict[int, float] | None, in_front: bool,
          accepted: bool) -> Body:
    values = [0.9] * 17
    for index, score in (scores or {}).items():
        values[index] = score
    return Body(tuple(points[name] for name in KEYPOINTS), tuple(values), in_front, accepted)


def hands_on(bar: Bar, grip: float = 480.0, drop: float = 0.0) -> tuple[tuple[float, float, float],
                                                                      tuple[float, float, float]]:
    """Las muñecas en la barra, a `grip` mm del centro a cada lado, y `drop` mm por debajo de su eje: el punto «muñeca»
    de COCO es la articulación, y con la barra en la palma queda unos 5–9 cm por debajo de ella."""
    return _on_bar(bar, grip, (drop, 0.0)), _on_bar(bar, -grip, (drop, 0.0))


# --------------------------------------------------------------------------------------------- guiones


@dataclass
class Script:
    """Tramos seguidos de instantes: cada uno, su duración y lo que hay en cada momento de él."""

    segments: list[tuple[float, Callable[[float], Moment]]] = field(default_factory=list)

    @property
    def duration(self) -> float:
        return sum(seconds for seconds, _ in self.segments)

    def hold(self, seconds: float, moment: Moment) -> Script:
        self.segments.append((seconds, lambda _s: moment))
        return self

    def then(self, seconds: float, shape: Callable[[float], Moment]) -> Script:
        """Un tramo cuya forma recibe la fracción recorrida, de 0 a 1."""
        self.segments.append((seconds, lambda s: shape(min(1.0, s / seconds))))
        return self

    def at(self, seconds: float) -> Moment:
        for length, shape in self.segments:
            if seconds < length:
                return shape(seconds)
            seconds -= length
        return self.segments[-1][1](self.segments[-1][0])

    def times(self, step: int = ANALYSIS_STEP, start: float = 0.0) -> list[int]:
        return list(range(round(start * MICROS), round(self.duration * MICROS), step))


def run(rig: Rig, script: Script, reader: object, start: float = 0.0, end: float | None = None,
        bgr: bool = False) -> list[dict[str, object]]:
    """Pasa el guion por un `DiscReader` a 15 fps y devuelve los `load` que salen."""
    events: list[dict[str, object]] = []
    stop = round((script.duration if end is None else end) * MICROS)
    for pts in range(round(start * MICROS), stop, ANALYSIS_STEP):
        moment = script.at(pts / MICROS)
        events += reader.feed(rig.frame(moment, pts, bgr=bgr), rig.seen(moment))  # type: ignore[attr-defined]
    return events


# --------------------------------------------------------------------------------------------- el códec


def encode_lfz(rig: Rig, script: Script, *, session: str = "discos-0001", fps: int = 30,
               discs: tuple[Lfz1Disc, ...] | None = None, seconds: float | None = None) -> bytes:
    """El guion grabado como lo grabaría la tableta: H.264 Baseline de `libx264` (sin B, GOP de un segundo, ~8 Mbps)
    dentro de un `LFZ1`, con la barra y los discos en la cabecera. Si el códec no está, falla (no se salta)."""
    import av

    cam = rig.cam
    codec = av.CodecContext.create("libx264", "w")
    codec.width, codec.height = cam.width, cam.height
    codec.pix_fmt = "yuv420p"
    codec.time_base = fractions.Fraction(1, MICROS)
    codec.framerate = fps
    codec.bit_rate = 8_000_000
    codec.gop_size = fps
    codec.max_b_frames = 0
    codec.options = {"profile": "baseline", "preset": "veryfast", "bf": "0", "g": str(fps),
                     "keyint_min": str(fps), "sc_threshold": "0"}
    out = [encode_header(header(cam.width, cam.height, discs, session=session))]
    total = script.duration if seconds is None else seconds
    for index in range(round(total * fps)):
        pts = round(index * MICROS / fps)
        moment = script.at(pts / MICROS)
        gray_image = rig.image(moment, pts)
        frame = av.VideoFrame.from_ndarray(np.repeat(gray_image[:, :, None], 3, axis=2), format="bgr24")
        frame.pts = pts
        for packet in codec.encode(frame):
            out += _records(packet)
    for packet in codec.encode(None):
        out += _records(packet)
    return b"".join(out)


def _records(packet: object) -> list[bytes]:
    """Un paquete de Annex B → su configuración (SPS y PPS) en un registro aparte y el fotograma en otro, como la
    tableta."""
    data = bytes(packet)  # type: ignore[call-overload]
    units = [b"\x00\x00\x00\x01" + unit for unit in _split(data)]
    config = b"".join(unit for unit in units if unit[4] & 0x1F in (7, 8))
    body = b"".join(unit for unit in units if unit[4] & 0x1F not in (7, 8))
    pts = int(packet.pts)  # type: ignore[attr-defined]
    key = bool(packet.is_keyframe)  # type: ignore[attr-defined]
    records = []
    if config:
        records.append(encode_record(KIND_CONFIG, 0, pts, config))
    records.append(encode_record(KIND_FRAME, FLAG_KEY_FRAME if key else 0, pts, body))
    return records


def _split(data: bytes) -> list[bytes]:
    """Las unidades NAL de un Annex B, sin su código de inicio (de 3 o 4 bytes)."""
    parts = []
    index = 0
    starts = []
    while True:
        found = data.find(b"\x00\x00\x01", index)
        if found < 0:
            break
        starts.append(found)
        index = found + 3
    for i, start in enumerate(starts):
        end = starts[i + 1] if i + 1 < len(starts) else len(data)
        unit = data[start + 3 : end]
        if i + 1 < len(starts) and unit.endswith(b"\x00"):
            unit = unit[:-1]
        parts.append(unit)
    return parts


# --------------------------------------------------------------------------------------------- los ejercicios


@dataclass
class Rack:
    """Una sentadilla en el rack: la barra en sus ganchos (`bar`), quien la agarra detrás de ella y lo que hace.

    Cada método da la forma de un tramo (para `Script.then`) o un instante (para `Script.hold`)."""

    rig: Rig
    bar: Bar
    grip: float = 480.0
    lift: float = 60.0  # lo que la sube para sacarla de los ganchos (mm)
    step: float = 700.0  # el paso atrás con la barra a la espalda (mm)

    def holding(self, bar: Bar | None = None, *, hip_drop: float = 0.0) -> Body:
        bar = self.bar if bar is None else bar
        return standing(self.rig, bar.center[0], bar.center[2] + 100.0, hands_on(bar, self.grip),
                        hip_drop=hip_drop)

    def standing_free(self) -> Body:
        return standing(self.rig, self.bar.center[0], self.bar.center[2] + 100.0)

    def gripped(self) -> Moment:
        return Moment(self.bar, self.holding())

    def released(self) -> Moment:
        return Moment(self.bar, self.standing_free())

    def empty(self, bar: Bar | None = None) -> Moment:
        return Moment(self.bar if bar is None else bar, None)

    @property
    def out(self) -> Bar:
        """Fuera de los ganchos: subida y un paso atrás, a la espalda."""
        return self.bar.moved(dy=-self.lift, dz=self.step)

    def unrack(self, fraction: float) -> Moment:
        """Sacarla: primero hacia arriba (un 30 % del tramo) y después el paso atrás."""
        if fraction < 0.3:
            bar = self.bar.moved(dy=-self.lift * fraction / 0.3)
        else:
            bar = self.bar.moved(dy=-self.lift, dz=self.step * (fraction - 0.3) / 0.7)
        return Moment(bar, self.holding(bar))

    def back(self) -> Moment:
        """Quieto con la barra a la espalda, fuera de los ganchos."""
        return Moment(self.out, self.holding(self.out))

    def squat(self, fraction: float) -> Moment:
        """Una sentadilla con la barra a la espalda: empieza bajando."""
        depth = 400.0 * cycle(fraction)
        bar = self.out.moved(dy=depth)
        return Moment(bar, self.holding(bar, hip_drop=depth))

    def rerack(self, fraction: float) -> Moment:
        """Volver andando a los ganchos (un 70 % del tramo) y dejarla bajando sobre ellos."""
        if fraction < 0.7:
            bar = self.bar.moved(dy=-self.lift, dz=self.step * (1.0 - fraction / 0.7))
        else:
            bar = self.bar.moved(dy=-self.lift * (1.0 - (fraction - 0.7) / 0.3))
        return Moment(bar, self.holding(bar))

    def changing(self, side: int, bar: Bar | None = None, *, wrists: float = 0.9) -> Moment:
        """Agachada junto a la pila de un lado (`side`: −1 izquierda, 1 derecha), con las manos en ella."""
        bar = self.bar if bar is None else bar
        hands = (_on_bar(bar, side * (COLLAR_GAP / 2 + 40.0), (-150.0, -150.0)),
                 _on_bar(bar, side * (COLLAR_GAP / 2 + 70.0), (100.0, -150.0)))
        body = crouching(self.rig, bar.center[0] + side * 1050.0, bar.center[2] - 300.0, hands,
                         scores={9: wrists, 10: wrists})
        return Moment(bar, body)


def cycle(fraction: float) -> float:
    """De 0 a 1 y vuelta a 0, suave: la forma de una rep."""
    return (1.0 - math.cos(2.0 * math.pi * fraction)) / 2.0


def rack_session(rack: Rack, rest: float = 2.0) -> Script:
    """Nadie un segundo; la agarra en los ganchos un segundo; la suelta y se queda de pie un segundo; y se va."""
    return (Script().hold(1.0, rack.empty()).hold(1.0, rack.gripped()).hold(1.0, rack.released())
            .hold(rest, rack.empty()))


def bench_rig(**kwargs: object) -> Rig:
    """La banca vista desde los pies: los ganchos de la banca a 1,05 m y a 3,3 m de la cámara, que está a 0,9 m."""
    return Rig(rack=(0.0, 1050.0, 3300.0), camera_height=900.0, **kwargs)  # type: ignore[arg-type]


@dataclass
class Bench:
    """La banca vista desde los pies: quien está tumbado agarra la barra en los ganchos, la saca hacia arriba y la
    lleva sobre el pecho, se queda con los brazos estirados y empieza bajando."""

    rig: Rig
    bar: Bar
    grip: float = 520.0
    head_z: float = 3450.0

    def lying(self, bar: Bar | None = None) -> Body:
        bar = self.bar if bar is None else bar
        return lying(self.rig, bar.center[0], self.head_z, hands_on(bar, self.grip))

    def gripped(self) -> Moment:
        return Moment(self.bar, self.lying())

    def released(self) -> Moment:
        hands = (self.rig.world(400.0, 600.0, self.head_z - 150.0),
                 self.rig.world(-400.0, 600.0, self.head_z - 150.0))
        return Moment(self.bar, lying(self.rig, self.bar.center[0], self.head_z, hands))

    @property
    def lockout(self) -> Bar:
        """Con los brazos estirados sobre el pecho: más alta que en los ganchos y algo más cerca de los pies."""
        return self.bar.moved(dy=-60.0, dz=-120.0)

    def unrack(self, fraction: float) -> Moment:
        if fraction < 0.3:
            bar = self.bar.moved(dy=-60.0 * fraction / 0.3)
        else:
            bar = self.bar.moved(dy=-60.0, dz=-120.0 * (fraction - 0.3) / 0.7)
        return Moment(bar, self.lying(bar))

    def held(self) -> Moment:
        return Moment(self.lockout, self.lying(self.lockout))

    def press(self, fraction: float) -> Moment:
        bar = self.lockout.moved(dy=350.0 * cycle(fraction))
        return Moment(bar, self.lying(bar))


# --------------------------------------------------------------------------------------------- medir sin el lector entero


def grip_of(rig: Rig, bar: Bar, grip: float = 480.0, pts: int = 0, drop: float = 0.0) -> object:
    """El agarre de alguien con las manos en la barra a `grip` mm del centro (y las muñecas `drop` mm por debajo de su
    eje), sin pintarlo: las muñecas y los hombros de la escena (360 mm entre hombros, a la profundidad de la barra)."""
    from fuerza.detector.discs.locate import Grip

    a, b = (rig.cam.project(p) for p in hands_on(bar, grip, drop))
    left, right = sorted((a, b))
    shoulders = rig.cam.f * 360.0 / bar.center[2]
    return Grip(pts, left, right, shoulders)


def measure_bar(rig: Rig, bar: Bar, settings: object, seconds: int = 4, others: tuple[Bar, ...] = ()) -> tuple[
        object, list[object]] | None:
    """Lo que el lector mediría de una barra quieta: la candidata del agarre (`locate.find_candidate`) y la medida de
    cada lado (`measure.measure_stack`) sobre `seconds` segundos de fotogramas con el ruido de la escena. None si la
    búsqueda no la encuentra."""
    from fuerza.detector.discs.configs import Inventory
    from fuerza.detector.discs.geometry import rectify
    from fuerza.detector.discs.locate import find_candidate
    from fuerza.detector.discs.measure import SideGeometry, crop_grid, empty_side, measure_stack

    inventory = Inventory.from_discs(inventory_of(rig), settings)  # type: ignore[arg-type]
    moment = Moment(bar, None, props=others)
    found = find_candidate(rig.image(moment, 0), grip_of(rig, bar), inventory.diameter_mm or 450.0,
                           settings)  # type: ignore[arg-type]
    if found is None:
        return None
    results = []
    for index, (sign, side) in enumerate(zip((-1, 1), found.sides, strict=True)):
        if side.kind != "stack":
            results.append(empty_side())
            continue
        optical = sign * found.line.coords(rig.cam.px, rig.cam.py)[0]
        geometry = SideGeometry(side.anchor_s, side.outer_s, side.axis_t, 2.0 * side.half_px, optical)
        shift = (found.line.x - rig.cam.px) * (inventory.diameter_mm or 450.0) / found.height
        inner = settings.collar_gap_mm / 2.0 + (shift if index == 1 else -shift)  # type: ignore[attr-defined]
        grid = crop_grid(geometry, inventory, settings, inner)  # type: ignore[arg-type]
        crops = [(rectify(rig.image(moment, second * MICROS), found.line, sign * grid.s, grid.t), 15)
                 for second in range(seconds)]
        mean = sum(crop for crop, _ in crops) / len(crops)
        results.append(measure_stack(mean, crops, grid, geometry, inventory, settings, inner))  # type: ignore[arg-type]
    return found, results


def inventory_of(rig: Rig) -> tuple[Lfz1Disc, ...]:
    return inventory(rig.thickness, rig.diameter)


def true_height(rig: Rig, bar: Bar) -> float:
    """La altura del disco en la imagen, a la altura del centro de la barra: la del círculo del canto proyectado, con la
    barra más alta o más baja que la cámara (vista desde abajo, un círculo sale más alto en la imagen)."""
    radius = rig.diameter / 2.0
    _, y, z = bar.center
    theta = np.linspace(0.0, 2.0 * math.pi, 20_001)
    ys = rig.cam.f * (y + radius * np.sin(theta)) / (z + radius * np.cos(theta))
    return float(ys.max() - ys.min())
