"""Las medidas de una pila sobre la imagen media de la ventana (contrato de la C2a, §4.5).

Todo sobre el **recorte rectificado** de un lado (`track.py` lo acumula): filas `t` en perpendicular a la barra, columnas
`s` a lo largo, **hacia fuera** (crecen del centro de la barra hacia el extremo del lado), un píxel de paso. Lo que sale:

1. **H y el eje**: el borde de arriba y el de abajo de cada columna de la pila; `H` es la mediana de su distancia y `t_c`
   la de sus puntos medios. `ρ = H / (2f)`.
2. **Las filas**: solo las de `0,40 ≤ |u| ≤ 0,90`, `u = 2(t − t_c)/H`: fuera la manga, los collarines, los cierres y el
   gancho, y la curva de arriba y de abajo. Cada una con su escala `k(u)` (`geometry.rim_scale`).
3. **El extremo exterior por fila** (disco contra fondo), por parábola: un arco, que se mide fila a fila.
4. **El perfil rectificado** `P(m)`: cada fila remuestreada en `m = (x_o,fila − s)·k(u)`, milímetros hacia dentro desde
   su extremo exterior, y la media recortada de las filas. En `m` el final del canto y las juntas son rectas.
5. **El ruido**: una muestra por píxel a lo largo, `filas/4` entre filas (bloques de 4×4) y los segundos de la ventana;
   el sobremuestreo no es información.
6. **El pliegue** (el final del canto) es el ancho `W`: un escalón de `P` que el arco lejano de la cara interior
   confirma en `m + E(u)`, fila a fila. Sin él, el lado **no tiene ancho** aunque la pila se vea.
7. **Las juntas**: `P` en `[0, W]`, sin su tendencia, una muestra por píxel (solo evidencia: `configs.py`).
8. Para comparar dos lecturas (`reader.py`): el extremo exterior, `H` y el perfil.

El arco lejano se busca **fila a fila**: `E(u)` va de ~39 a ~73 mm entre `|u| = 0,9` y `0,4`, así que en la media de las
filas un arco no es un escalón. Para cada candidato a pliegue `m_c` se promedian las filas en `m_c + q·E(u)` y el arco
de verdad sale en `q ≈ 1` en todas a la vez; el de otro candidato, o el borde recto de un poste, no se alinea.
"""

from __future__ import annotations

import math
from dataclasses import dataclass, field

import numpy as np

from ...config import DiscReaderSettings
from .configs import EMPTY, STACK, UNKNOWN, Inventory, SideMeasure
from .geometry import derivative, inner_face_mm, parabola_peak, rim_scale



@dataclass
class CropGrid:
    """La rejilla del recorte de un lado: `s` hacia fuera y `t` en perpendicular, en píxeles, respecto a la recta de la
    zona."""

    s: np.ndarray
    t: np.ndarray


@dataclass
class SideGeometry:
    """Lo que el seguimiento sabe de un lado al medir: dónde empieza la pila (su anclaje, el collarín), dónde acaba
    (el extremo exterior), dónde está su eje y su altura."""

    anchor_s: float
    outer_s: float
    axis_t: float
    height_px: float
    # Dónde cae el centro óptico en la recta, hacia fuera: con él se sabe por dónde va el arco del extremo exterior,
    # que se curva unos 5 px entre |u| = 0,4 y 0,9 (más cerca de la cámara, más lejos del centro). None: recto.
    optical_s: float | None = None


@dataclass
class SideResult:
    """La medida de un lado: lo que va al posterior (`measure`) y lo que se guarda para comparar lecturas."""

    measure: SideMeasure
    height_px: float | None = None
    outer_s: float | None = None
    outer_sigma_px: float = 0.0
    profile: np.ndarray | None = None
    debug: dict[str, object] = field(default_factory=dict)


def crop_grid(geometry: SideGeometry, inventory: Inventory, settings: DiscReaderSettings, inner_mm: float) -> CropGrid:
    """La rejilla que se acumula para un lado: del fondo de fuera del extremo exterior hasta pasado el arco lejano de
    la pila más ancha posible, y de arriba abajo del disco con un margen."""
    height = geometry.height_px
    k_min = float(rim_scale(0.0, _diameter(inventory, settings), height, settings.focal_px))
    reach = inventory.max_width_mm + _max_rim(inner_mm, height, settings) + settings.profile_margin_mm
    window = settings.outer_window_px
    inner = geometry.outer_s - reach / k_min - window - 3.0
    outer = geometry.outer_s + settings.profile_margin_mm / k_min + window + 3.0
    s = np.arange(math.floor(inner), math.ceil(outer) + 1, 1.0)
    half = height / 2.0 + 5.0
    t = np.arange(math.floor(geometry.axis_t - half), math.ceil(geometry.axis_t + half) + 1, 1.0)
    return CropGrid(s, t)


def measure_stack(
    mean: np.ndarray,
    seconds: list[tuple[np.ndarray, int]],
    grid: CropGrid,
    geometry: SideGeometry,
    inventory: Inventory,
    settings: DiscReaderSettings,
    inner_mm: float,
) -> SideResult:
    """La medida de una pila (los pasos del docstring). `mean` es el recorte medio de la ventana; `seconds`, el de cada
    segundo con cuántos fotogramas lleva. `inner_mm` es `|X_in|`, la distancia de su cara interior al eje óptico."""
    diameter = _diameter(inventory, settings)
    focal = settings.focal_px
    debug: dict[str, object] = {}
    # 1. H y el eje.
    edges = _height(mean, grid, geometry, focal, settings.band_u, settings.edge_window_h)
    if edges is None:
        return SideResult(SideMeasure(STACK), debug={"reason": "sin bordes de arriba y abajo"})
    height, center = edges
    debug["H"] = round(height, 3)
    # 2. Las filas de las bandas.
    u = 2.0 * (grid.t - center) / height
    low, high = settings.band_u
    rows = np.flatnonzero((np.abs(u) >= low) & (np.abs(u) <= high))
    if rows.size < 4:
        return SideResult(SideMeasure(STACK), height_px=height, debug={**debug, "reason": "pocas filas"})
    u_rows = u[rows]
    k_rows = rim_scale(u_rows, diameter, height, focal)
    k_mean = float(k_rows.mean())
    e_rows = inner_face_mm(u_rows, inner_mm, height, focal)
    # 3. El extremo exterior de cada fila.
    centers = _arc_centers(geometry, u_rows, height, focal)
    outer_rows = _outer_rows(mean[rows], grid, centers, settings.outer_window_px)
    valid = np.isfinite(outer_rows)
    if valid.sum() < 4:
        return SideResult(SideMeasure(STACK), height_px=height, debug={**debug, "reason": "sin extremo exterior"})
    # 4. El perfil rectificado.
    step = settings.profile_step_mm
    reach = inventory.max_width_mm + _max_rim(inner_mm, height, settings) + settings.profile_margin_mm
    m = np.arange(-settings.profile_margin_mm, reach + step / 2, step)
    profile = _profile(mean[rows], grid, outer_rows, k_rows, m, settings.row_trim)
    # 5. El ruido de una muestra de P (una por píxel), y los perfiles de cada segundo.
    per_second = []
    for crop, frames in seconds:
        second_outer = _outer_rows(crop[rows], grid, centers, settings.outer_window_px)
        second_outer = np.where(np.isfinite(second_outer), second_outer, outer_rows)
        per_second.append((_profile(crop[rows], grid, second_outer, k_rows, m, settings.row_trim), second_outer,
                           frames))
    sigma = _noise(mean[rows], grid, outer_rows, k_rows, m, per_second, settings)
    debug["sigmaP"] = round(sigma, 4)
    debug["seconds"] = len(per_second)
    # 6. El pliegue.
    window = settings.step_window_px * k_mean
    run_width = _run_width(geometry, height, diameter, focal, settings)
    debug["Wrun"] = None if run_width is None else round(run_width, 2)
    found = _fold(profile, m, sigma, window, k_mean, mean[rows], grid, outer_rows, k_rows, e_rows, inventory,
                  settings, run_width)
    debug.update(found.debug)
    outer_s = float(np.median(outer_rows[valid]))
    outer_sigma = _outer_sigma(outer_rows[valid], per_second, settings)
    if found.width is None:
        return SideResult(
            SideMeasure(STACK),
            height_px=height,
            outer_s=outer_s,
            outer_sigma_px=outer_sigma,
            profile=profile,
            debug=debug,
        )
    width = found.width
    # El σ del ancho: la navaja sobre los segundos, o el de una ventana corta.
    width_sigma = settings.sigma_short_mm
    if len(per_second) >= 3:
        estimates = []
        total = sum(frames for _, _, frames in per_second)
        for index in range(len(per_second)):
            rest = [(p, f) for j, (p, _, f) in enumerate(per_second) if j != index]
            weight = total - per_second[index][2]
            if weight <= 0:
                continue
            others = np.sum([np.nan_to_num(p) * f for p, f in rest], axis=0) / weight
            estimate = _refine(others, m, window, width)
            if estimate is not None:
                estimates.append(estimate)
        if len(estimates) >= 3:
            values = np.array(estimates)
            n = len(values)
            width_sigma = float(math.sqrt((n - 1) / n * float(np.sum((values - values.mean()) ** 2))))
    debug["W"] = round(width, 3)
    debug["sigmaW"] = round(width_sigma, 3)
    # 7. Las juntas: el canto entre sus dos bordes, una muestra por píxel. Lejos de los dos bordes una ventana del
    # escalón: la cola del extremo exterior (fondo contra disco) y la del pliegue no son juntas, y con un ruido de
    # décimas de gris cualquier plantilla que las rozara saldría «vista».
    edge = min(window, 0.3 * width)
    joint_m = np.arange(edge, width - edge + 1e-9, k_mean)
    joints = np.interp(joint_m, m, np.nan_to_num(profile, nan=_finite_mean(profile))) if joint_m.size else None
    measure = SideMeasure(
        kind=STACK,
        width_mm=width,
        sigma_mm=width_sigma,
        joints=joints,
        joints_start_mm=edge,
        joints_step_mm=k_mean,
        joints_sigma=sigma,
    )
    return SideResult(
        measure,
        height_px=height,
        outer_s=outer_s,
        outer_sigma_px=outer_sigma,
        profile=profile,
        debug=debug,
    )


def empty_side() -> SideResult:
    """Un lado con la manga a la vista y sin discos: vacío afirmado."""
    return SideResult(SideMeasure(EMPTY))


def unknown_side() -> SideResult:
    return SideResult(SideMeasure(UNKNOWN))


def profile_grid(inventory: Inventory, settings: DiscReaderSettings, inner_mm: float, height_px: float) -> np.ndarray:
    step = settings.profile_step_mm
    reach = inventory.max_width_mm + _max_rim(inner_mm, height_px, settings) + settings.profile_margin_mm
    return np.arange(-settings.profile_margin_mm, reach + step / 2, step)


# --------------------------------------------------------------------------------------------- piezas


def _diameter(inventory: Inventory, settings: DiscReaderSettings) -> float:
    """El diámetro común. Sin él no se lee la carga (§4.6), pero la zona se sigue buscando y comparando para decir si
    los discos cambiaron (§3.3): con el de `fallback_diameter_mm`, el de un disco olímpico."""
    return inventory.diameter_mm if inventory.diameter_mm is not None else settings.fallback_diameter_mm


def _max_rim(inner_mm: float, height: float, settings: DiscReaderSettings) -> float:
    """El arco lejano más alejado del pliegue que se mira: el de la fila de `|u|` menor, con el margen de `rim_ratio`."""
    return float(inner_face_mm(settings.band_u[0], inner_mm, height, settings.focal_px)) * settings.rim_ratio[1]


def _height(
    mean: np.ndarray,
    grid: CropGrid,
    geometry: SideGeometry,
    focal: float | None = None,
    band: tuple[float, float] = (0.4, 0.9),
    window_h: float = 0.08,
) -> tuple[float, float] | None:
    """`H` y `t_c` de las columnas de la pila (paso 1): las que tienen el borde de arriba y el de abajo del canto, que
    acaban más dentro que el extremo exterior de las bandas (en |u| → 1 el canto está más lejos de la cámara: con la
    proyección del arco, desde la `u` media de las bandas hasta `c = 0`)."""
    end = geometry.outer_s
    if geometry.optical_s is not None and focal is not None:
        rho = geometry.height_px / (2.0 * focal)
        c = math.sqrt(1.0 - ((band[0] + band[1]) / 2.0) ** 2)
        end = geometry.optical_s + (geometry.outer_s - geometry.optical_s) * (1.0 - rho * c)
    columns = np.flatnonzero((grid.s > geometry.anchor_s + 0.5) & (grid.s < end - 0.5))
    if columns.size == 0:
        middle = (geometry.anchor_s + geometry.outer_s) / 2.0
        columns = np.array([int(np.argmin(np.abs(grid.s - middle)))])
    gradient = np.abs(derivative(mean[:, columns], axis=0))
    half = geometry.height_px / 2.0
    window = max(3.0, window_h * geometry.height_px)
    tops, bottoms = [], []
    for column in range(columns.size):
        top = _edge(gradient[:, column], grid.t, geometry.axis_t - half, window)
        bottom = _edge(gradient[:, column], grid.t, geometry.axis_t + half, window)
        if top is not None and bottom is not None:
            tops.append(top)
            bottoms.append(bottom)
    if not tops:
        return None
    tops_a, bottoms_a = np.array(tops), np.array(bottoms)
    height = float(np.median(bottoms_a - tops_a))
    if height <= 4.0:
        return None
    return height, float(np.median((tops_a + bottoms_a) / 2.0))


def _edge(gradient: np.ndarray, t: np.ndarray, near: float, window: float) -> float | None:
    """El borde más fuerte a `window` de `near`, por parábola, en coordenadas `t`."""
    inside = np.flatnonzero(np.abs(t - near) <= window)
    if inside.size < 3:
        return None
    values = np.where(np.isfinite(gradient[inside]), gradient[inside], -1.0)
    best = int(np.argmax(values))
    if values[best] <= 0.0:
        return None
    position = parabola_peak(values, best)
    return float(t[inside[0]] + position)


def _run_width(
    geometry: SideGeometry, height: float, diameter: float, focal: float, settings: DiscReaderSettings
) -> float | None:
    """El ancho de la pila según la racha de la búsqueda: de su anclaje al final de sus bordes de arriba y abajo (el
    extremo exterior llevado a |u| → 1 por el arco), a la escala de `D / H`. None sin el centro óptico."""
    if geometry.optical_s is None:
        return None
    rho = height / (2.0 * focal)
    c = math.sqrt(1.0 - ((settings.band_u[0] + settings.band_u[1]) / 2.0) ** 2)
    end = geometry.optical_s + (geometry.outer_s - geometry.optical_s) * (1.0 - rho * c)
    width = (end - geometry.anchor_s) * diameter / height
    return width if width > 0.0 else None


def _arc_centers(geometry: SideGeometry, u_rows: np.ndarray, height: float, focal: float) -> np.ndarray:
    """Dónde se espera el extremo exterior en cada fila: el del seguimiento (la mediana de las filas de las bandas),
    llevado a cada fila por la proyección, `x(u) ∝ 1 / (1 − ρ·c)` desde el centro óptico."""
    if geometry.optical_s is None:
        return np.full(u_rows.size, geometry.outer_s)
    rho = height / (2.0 * focal)
    c = np.sqrt(np.clip(1.0 - u_rows ** 2, 0.0, 1.0))
    reference = float(np.median(c))
    distance = geometry.outer_s - geometry.optical_s
    return geometry.optical_s + distance * (1.0 - rho * reference) / (1.0 - rho * c)


def _outer_rows(rows: np.ndarray, grid: CropGrid, centers: np.ndarray, window: float) -> np.ndarray:
    """El extremo exterior de cada fila: el pico de `|∂A/∂s|` a ±3 px del del seguimiento (llevado a su fila por el
    arco), por parábola (paso 3)."""
    gradient = np.abs(derivative(rows, axis=1))
    out = np.full(rows.shape[0], np.nan)
    for row in range(rows.shape[0]):
        inside = np.flatnonzero(np.abs(grid.s - centers[row]) <= window)
        if inside.size < 3:
            continue
        values = gradient[row, inside]
        if not np.all(np.isfinite(values)):
            continue
        best = int(np.argmax(values))
        out[row] = grid.s[inside[0]] + parabola_peak(values, best)
    return out


def _profile(
    rows: np.ndarray, grid: CropGrid, outer_rows: np.ndarray, k_rows: np.ndarray, m: np.ndarray, trim: float
) -> np.ndarray:
    """`P(m)`: cada fila en `m = (x_o − s)·k`, y la media recortada de las filas (paso 4)."""
    resampled = _resample(rows, grid, outer_rows, k_rows, m)
    return _trimmed_mean(resampled, trim)


def _resample(rows: np.ndarray, grid: CropGrid, outer_rows: np.ndarray, k_rows: np.ndarray, m: np.ndarray) -> np.ndarray:
    out = np.full((rows.shape[0], m.size), np.nan, dtype=np.float64)
    for index in range(rows.shape[0]):
        if not math.isfinite(outer_rows[index]):
            continue
        s = outer_rows[index] - m / k_rows[index]
        row = rows[index]
        good = np.isfinite(row)
        if good.sum() < 2:
            continue
        values = np.interp(s, grid.s[good], row[good], left=np.nan, right=np.nan)
        out[index] = values
    return out


def _resample_at(
    rows: np.ndarray, grid: CropGrid, outer_rows: np.ndarray, k_rows: np.ndarray, m_rows: np.ndarray
) -> np.ndarray:
    """Como `_resample`, pero cada fila en sus propias `m` (`m_rows`, filas × muestras)."""
    out = np.full(m_rows.shape, np.nan, dtype=np.float64)
    for index in range(rows.shape[0]):
        if not math.isfinite(outer_rows[index]):
            continue
        row = rows[index]
        good = np.isfinite(row)
        if good.sum() < 2:
            continue
        s = outer_rows[index] - m_rows[index] / k_rows[index]
        out[index] = np.interp(s, grid.s[good], row[good], left=np.nan, right=np.nan)
    return out


def _trimmed_mean(values: np.ndarray, trim: float) -> np.ndarray:
    """La media recortada por columnas: fuera `trim` de cada punta, sin contar los NaN."""
    ordered = np.sort(values, axis=0)  # los NaN, al final
    counts = np.sum(np.isfinite(values), axis=0)
    cut = np.floor(trim * counts).astype(np.intp)
    rank = np.arange(values.shape[0])[:, np.newaxis]
    keep = (rank >= cut) & (rank < counts - cut)
    kept = keep.sum(axis=0)
    total = np.where(keep, ordered, 0.0).sum(axis=0)
    with np.errstate(invalid="ignore", divide="ignore"):
        out = np.where(kept > 0, total / np.maximum(kept, 1), np.nan)
    return out


def _noise(
    rows: np.ndarray,
    grid: CropGrid,
    outer_rows: np.ndarray,
    k_rows: np.ndarray,
    m: np.ndarray,
    per_second: list[tuple[np.ndarray, np.ndarray, int]],
    settings: DiscReaderSettings,
) -> float:
    """`σ_P`, el ruido de una muestra de `P` (paso 5): la desviación entre los perfiles de cada segundo dividida por
    `√n_seg` con tres segundos o más; si no, la dispersión entre filas, contadas de cuatro en cuatro, con su suelo."""
    if len(per_second) >= 3:
        stack = np.array([profile for profile, _, _ in per_second])
        spread = _column_std(stack)
        finite = spread[np.isfinite(spread)]
        if finite.size:
            # La mediana a lo largo de m: los bordes (el extremo, el pliegue, el arco), que se mueven una fracción de
            # píxel de un segundo a otro, no son ruido del canto.
            return max(float(np.median(finite)) / math.sqrt(len(per_second)), 1e-6)
    if len(per_second) == 2:
        # Con dos segundos, su diferencia: la dispersión entre filas mezcla con el ruido lo que cambia de verdad de una
        # fila a otra (la luz, el arco lejano, que va a otra m en cada una), y con ella un pliegue de diez grises
        # quedaría por debajo de su SNR. Con su suelo, como la de las filas.
        difference = per_second[0][0] - per_second[1][0]
        finite = difference[np.isfinite(difference)]
        if finite.size:
            per_second_sigma = 1.4826 * float(np.median(np.abs(finite - np.median(finite)))) / math.sqrt(2.0)
            return max(per_second_sigma / math.sqrt(2.0), settings.profile_noise_floor_gray)
    resampled = _resample(rows, grid, outer_rows, k_rows, m)
    residual = _row_residuals(resampled)
    spread = _column_std(residual)
    finite = spread[np.isfinite(spread)]
    blocks = max(1.0, rows.shape[0] / settings.rows_per_block)
    value = float(np.median(finite)) / math.sqrt(blocks) if finite.size else 0.0
    return max(value, settings.profile_noise_floor_gray)


def _row_residuals(resampled: np.ndarray) -> np.ndarray:
    """Cada fila menos lo que se explica con la media de las filas, con su propia ganancia y su propio nivel (`a + b·P`):
    la luz llega distinta a cada altura del canto, y eso no es ruido."""
    mean = _trimmed_mean(resampled, 0.0)
    out = np.full(resampled.shape, np.nan)
    for index in range(resampled.shape[0]):
        row = resampled[index]
        good = np.isfinite(row) & np.isfinite(mean)
        if good.sum() < 3:
            continue
        design = np.stack([np.ones(int(good.sum())), mean[good]], axis=1)
        coefficients, *_ = np.linalg.lstsq(design, row[good], rcond=None)
        out[index, good] = row[good] - design @ coefficients
    return out


def _outer_sigma(outer_rows: np.ndarray, per_second: list[tuple[np.ndarray, np.ndarray, int]],
                 settings: DiscReaderSettings) -> float:
    """El σ del extremo exterior (la mediana de las filas): la navaja sobre los segundos o, con menos de tres,
    `outer_sigma_short_px` 🟦.

    No la dispersión de las filas: cada fila está por construcción en otro sitio del arco (unos 5 px entre |u| = 0,4 y
    0,9), y lo que el arco previsto no explica —el fondo, el canto redondeado— es el mismo en dos lecturas de la misma
    zona. Ni lo uno ni lo otro es ruido de la mediana de un momento a otro, que es lo que compara §4.7: tomarlo por
    ruido daba unos 0,44 px por lado, diez veces la navaja, y con ellos 3σ_Δ ≈ 13 mm, más que `change_big_mm`, así que
    cualquier cambio de hasta 10 mm salía «los mismos discos». Hasta que haya tres segundos, una cifra fija."""
    if len(per_second) >= 3:
        medians = np.array([_finite_median(outer) for _, outer, _ in per_second])
        medians = medians[np.isfinite(medians)]
        if medians.size < 3:
            return 1.0
        n = medians.size
        jack = np.array([np.mean(np.delete(medians, i)) for i in range(n)])
        return float(math.sqrt((n - 1) / n * float(np.sum((jack - jack.mean()) ** 2))))
    return settings.outer_sigma_short_px if outer_rows.size > 1 else 1.0


def _steps(profile: np.ndarray, window_samples: int) -> np.ndarray:
    """`S(m) = media(P[m, m + w]) − media(P[m − w, m])` en cada muestra (NaN donde no cabe la ventana)."""
    n = profile.size
    out = np.full(n, np.nan)
    if window_samples < 1 or n < 2 * window_samples + 1:
        return out
    filled = np.nan_to_num(profile, nan=0.0)
    present = np.isfinite(profile).astype(np.float64)
    csum = np.concatenate([[0.0], np.cumsum(filled)])
    ccount = np.concatenate([[0.0], np.cumsum(present)])
    w = window_samples
    index = np.arange(w, n - w + 1)
    right = (csum[index + w] - csum[index]) / np.maximum(ccount[index + w] - ccount[index], 1e-9)
    left = (csum[index] - csum[index - w]) / np.maximum(ccount[index] - ccount[index - w], 1e-9)
    complete = ((ccount[index + w] - ccount[index]) >= w * 0.5) & ((ccount[index] - ccount[index - w]) >= w * 0.5)
    out[index] = np.where(complete, right - left, np.nan)
    return out


@dataclass
class _Fold:
    width: float | None
    debug: dict[str, object]


def _fold(
    profile: np.ndarray,
    m: np.ndarray,
    sigma: float,
    window: float,
    k_mean: float,
    rows: np.ndarray,
    grid: CropGrid,
    outer_rows: np.ndarray,
    k_rows: np.ndarray,
    e_rows: np.ndarray,
    inventory: Inventory,
    settings: DiscReaderSettings,
    run_width: float | None = None,
) -> _Fold:
    """El pliegue (paso 6): los candidatos de `|S|` con su SNR, y de ellos el que forma pareja con el arco lejano.

    Solo los que caben en el ancho de la racha de la búsqueda (`run_width`, ± `run_width_tolerance`): la racha va de un
    extremo del canto al otro en |u| → 1, que es el ancho a la escala de `D / H`, y no depende de ver el pliegue ni el
    arco. Con la barra girada (la guiñada no está en el modelo) la cara interior de un lado se ve más de frente, su arco
    se va fuera de `rim_ratio`, y el arco lejano podría hacer pareja con el borde de un poste y pasar por pliegue."""
    step = m[1] - m[0]
    samples = max(1, round(window / step))
    steps = _steps(profile, samples)
    independent = max(1.0, window / k_mean)
    sigma_step = sigma * math.sqrt(2.0 / independent)
    snr = np.abs(steps) / max(sigma_step, 1e-9)
    w_min = inventory.min_width_mm
    w_max = inventory.max_width_mm
    lo = max(window + step, 0.5 * w_min)
    hi = w_max + max(10.0, 0.1 * w_max)
    if run_width is not None:
        slack = max(settings.run_width_tolerance[0], settings.run_width_tolerance[1] * run_width)
        lo, hi = max(lo, run_width - slack), min(hi, run_width + slack)
    magnitude = np.where(np.isfinite(steps), np.abs(steps), 0.0)
    candidates = []
    for i in range(1, m.size - 1):
        if not lo <= m[i] <= hi or not math.isfinite(snr[i]) or snr[i] < settings.fold_snr_min:
            continue
        if magnitude[i] >= magnitude[i - 1] and magnitude[i] > magnitude[i + 1]:
            candidates.append(i)
    e_low, e_high = settings.rim_ratio
    pairs = []
    for i in candidates:
        arc = _arc(rows, grid, outer_rows, k_rows, e_rows, float(m[i]), window, e_low, e_high, settings.row_trim,
                   settings.arc_alignment_q)
        if arc is None:
            continue
        arc_step, arc_q = arc
        arc_snr = abs(arc_step) / max(sigma_step, 1e-9)
        if arc_snr >= settings.fold_snr_min:
            pairs.append((magnitude[i] + abs(arc_step), i, arc_snr, arc_q))
    debug: dict[str, object] = {"foldCandidates": [round(float(m[i]), 2) for i in candidates]}
    chosen: int | None = None
    if pairs:
        _, chosen, arc_snr, arc_q = max(pairs)
        debug["arcSnr"] = round(float(arc_snr), 2)
        debug["arcQ"] = round(float(arc_q), 3)
    else:
        e_min = float(e_rows.min()) if e_rows.size else 0.0
        limit = w_min + e_low * e_min
        early = [i for i in candidates if m[i] < limit]
        if early:
            chosen = max(early, key=lambda i: magnitude[i])
            debug["arcSnr"] = None
    if chosen is None:
        debug["reason"] = "sin pliegue"
        return _Fold(None, debug)
    debug["foldSnr"] = round(float(snr[chosen]), 2)
    position = parabola_peak(magnitude, chosen)
    width = float(m[0] + position * step)
    return _Fold(width, debug)


def _arc(
    rows: np.ndarray,
    grid: CropGrid,
    outer_rows: np.ndarray,
    k_rows: np.ndarray,
    e_rows: np.ndarray,
    fold_mm: float,
    window: float,
    low: float,
    high: float,
    trim: float,
    alignment: float = 0.15,
) -> tuple[float, float] | None:
    """El escalón del arco lejano visto desde un pliegue `fold_mm`: las filas en `fold + q·E(u)`, alineadas, y el mayor
    escalón con `q` entre `low` y `high`. Devuelve el escalón y su `q`; None si no hay, o si **no está alineado**: las
    filas de arriba de la banda (|u| hacia 0,4) y las de abajo (hacia 0,9) tienen que verlo en la misma `q`. Un arco de
    verdad está en `fold + E(u)` en todas; un borde recto de la imagen (un poste junto a la cara) cae en una `q` que
    cambia con `u`, porque `E` casi se dobla de un extremo de la banda al otro."""
    if e_rows.size == 0 or float(e_rows.mean()) <= 0.0:
        return None
    q_step = 0.02
    q = np.arange(max(0.1, low - 0.5), high + 0.5 + q_step / 2, q_step)
    m_rows = fold_mm + np.outer(e_rows, q)
    values = _resample_at(rows, grid, outer_rows, k_rows, m_rows)
    samples = max(1, round(window / float(e_rows.mean()) / q_step))
    found = []
    order = np.argsort(-e_rows)  # de la E mayor (|u| pequeña) a la menor
    halves = (order[: order.size // 2], order[order.size // 2 :])
    for part in (np.arange(e_rows.size), *halves):
        if part.size == 0:
            return None
        steps = _steps(_trimmed_mean(values[part], trim), samples)
        inside = np.flatnonzero((q >= low) & (q <= high) & np.isfinite(steps))
        if inside.size == 0:
            return None
        best = inside[int(np.argmax(np.abs(steps[inside])))]
        # Un máximo de verdad, no el borde de la ventana: si `|S|` sigue subiendo fuera, el escalón está fuera.
        magnitude = np.where(np.isfinite(steps), np.abs(steps), 0.0)
        if best == 0 or best == q.size - 1 or magnitude[best - 1] > magnitude[best] or \
                magnitude[best + 1] > magnitude[best]:
            return None
        found.append((float(steps[best]), float(q[best])))
    (step, at), (_, upper), (_, lower) = found
    if abs(upper - lower) > alignment:
        return None
    return step, at



def _refine(profile: np.ndarray, m: np.ndarray, window: float, near: float) -> float | None:
    """El pliegue de un perfil cerca de `near` (la navaja): el mayor `|S|` a una ventana, por parábola."""
    step = m[1] - m[0]
    steps = _steps(profile, max(1, round(window / step)))
    inside = np.flatnonzero((np.abs(m - near) <= window) & np.isfinite(steps))
    if inside.size == 0:
        return None
    magnitude = np.where(np.isfinite(steps), np.abs(steps), 0.0)
    best = inside[int(np.argmax(magnitude[inside]))]
    return float(m[0] + parabola_peak(magnitude, best) * step)


def _finite_mean(values: np.ndarray) -> float:
    finite = values[np.isfinite(values)]
    return float(finite.mean()) if finite.size else 0.0


def _finite_median(values: np.ndarray) -> float:
    finite = values[np.isfinite(values)]
    return float(np.median(finite)) if finite.size else math.nan


def _column_std(values: np.ndarray) -> np.ndarray:
    """La desviación típica de cada columna sin contar los NaN (con `ddof` 1); NaN con menos de dos valores. Sin los
    avisos de `np.nanstd`, que en los tests son errores."""
    present = np.isfinite(values)
    counts = present.sum(axis=0)
    filled = np.where(present, values, 0.0)
    with np.errstate(invalid="ignore", divide="ignore"):
        mean = filled.sum(axis=0) / counts
        squares = np.where(present, (values - mean) ** 2, 0.0).sum(axis=0)
        return np.where(counts >= 2, np.sqrt(squares / np.maximum(counts - 1, 1)), np.nan)
