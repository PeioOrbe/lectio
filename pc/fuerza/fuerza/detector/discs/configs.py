"""Qué carga es (contrato de la C2a, §4.6): las configuraciones de un lado, el modelo de anchos y el posterior.

**Solo cuentan los pesos utilizables** (`count ≥ 2`): uno con `count` 1 no cabe en una carga simétrica y no entra en
nada, tampoco en el diámetro (§3.3). Cada uno, como mucho `count // 2` veces por lado, de mayor a menor de dentro
afuera, que es como se carga.

El ancho previsto de un lado es `W = Σ τ + g·(n − 1)`. Los dos anchos medidos, juntos, siguen una normal bivariante
alrededor de los previstos con

    Σ_ii = s²(σ_i² + σ_δ² + Σ_k n_ik² σ_τ² + (n_i − 1)⁺ σ_g²) + (σ_esc · W_i)²
    Σ_id = s²(σ_δ² + Σ_k n_k,izq n_k,der σ_τ²) + σ_esc² · W_izq · W_der

El sesgo de los extremos (δ), el error del grosor medido de cada peso y la escala son **comunes** a los dos lados: no se
promedian. `Σ_k n_ik²` es el `n_i σ_τ²` del contrato escrito para un peso que va dos veces en un lado (con `count` 4):
el error del grosor de un peso se repite en cada disco suyo. Con los inventarios de `count` 2 son lo mismo.

El posterior es sobre **pares de composiciones** (izquierda, derecha) y se agrupa por su **par de sumas**, que es la
carga: la confianza es la del par de sumas, y las listas, la composición más probable dentro de él. Una lectura, sus
alternativas y lo demás son sucesos disjuntos del mismo posterior: suman como mucho 1.
"""

from __future__ import annotations

import itertools
import logging
import math
import statistics
from collections.abc import Sequence
from dataclasses import dataclass, field

import numpy as np

from ...config import DiscReaderSettings
from ...records import Lfz1Disc
from .geometry import floor4

logger = logging.getLogger("fuerza.detector")

STACK = "stack"
EMPTY = "empty"
UNKNOWN = "unknown"


@dataclass(frozen=True)
class Config:
    """Una configuración de un lado: cuántos de cada peso (en el orden del inventario), sus discos de dentro afuera,
    lo que suma en gramos, su ancho previsto y dónde caen sus juntas contadas desde el extremo exterior."""

    counts: tuple[int, ...]
    discs: tuple[float, ...]
    grams: int
    width_mm: float
    joints_mm: tuple[float, ...]

    @property
    def n(self) -> int:
        return len(self.discs)


@dataclass(frozen=True)
class Inventory:
    """Los pesos utilizables de la cabecera, con sus medidas; y si se puede leer la carga con ellos."""

    weights: tuple[float, ...]  # de mayor a menor
    per_side: tuple[int, ...]  # count // 2
    thickness_mm: tuple[float | None, ...]
    diameter_mm: float | None  # la mediana de los diámetros de los utilizables
    readable: bool
    reason: str | None
    configs: tuple[Config, ...] = field(default=(), repr=False)

    @classmethod
    def from_discs(cls, discs: Sequence[Lfz1Disc] | None, settings: DiscReaderSettings) -> Inventory:
        """La misma regla que `DiscWidths.check` de la tableta, letra por letra (§3.3): sin diámetro, con diámetros que
        difieren más de `diameter_spread_mm` o sin grosor en alguno de los utilizables, no se lee la carga."""
        merged: dict[float, list[Lfz1Disc]] = {}
        for disc in discs or ():
            merged.setdefault(float(disc.weight_kg), []).append(disc)
        usable = []
        for weight, entries in merged.items():
            count = sum(max(0, entry.count) for entry in entries)
            if count >= 2 and weight > 0.0 and math.isfinite(weight):
                diameters = [entry.diameter_mm for entry in entries if entry.diameter_mm is not None]
                thicknesses = [entry.thickness_mm for entry in entries if entry.thickness_mm is not None]
                diameter = None if len(diameters) < len(entries) else statistics.median(diameters)
                thickness = None if len(thicknesses) < len(entries) else statistics.median(thicknesses)
                usable.append((weight, count // 2, diameter, thickness))
        usable.sort(key=lambda item: -item[0])
        weights = tuple(item[0] for item in usable)
        per_side = tuple(item[1] for item in usable)
        diameters = [item[2] for item in usable]
        thickness = tuple(None if item[3] is None else float(item[3]) for item in usable)
        known = [float(d) for d in diameters if d is not None]
        diameter = statistics.median(known) if known else None
        reason = None
        if not usable:
            reason = "ningún peso con dos discos o más"
        elif any(d is None for d in diameters):
            reason = "falta el diámetro de algún disco"
        elif max(known) - min(known) > settings.diameter_spread_mm:
            reason = "los diámetros de los discos no son iguales"
        elif any(t is None for t in thickness):
            reason = "falta el grosor de algún disco"
        inventory = cls(weights, per_side, thickness, diameter, reason is None, reason)
        if reason is not None:
            return inventory
        size = math.prod(count + 1 for count in per_side)
        if size > settings.max_configs_per_side:
            logger.warning("lector de los discos: %s configuraciones por lado, más de %s; no lee la carga",
                           size, settings.max_configs_per_side)
            return cls(weights, per_side, thickness, diameter, False, "demasiadas configuraciones")
        configs = tuple(_configs(weights, per_side, thickness, settings.mean_gap_mm))  # type: ignore[arg-type]
        return cls(weights, per_side, thickness, diameter, True, None, configs)

    @property
    def min_width_mm(self) -> float:
        """El ancho de la configuración más estrecha con algún disco."""
        widths = [config.width_mm for config in self.configs if config.n]
        return min(widths) if widths else 0.0

    @property
    def max_width_mm(self) -> float:
        return max((config.width_mm for config in self.configs), default=0.0)


def _configs(
    weights: tuple[float, ...], per_side: tuple[int, ...], thickness: tuple[float, ...], gap: float
) -> list[Config]:
    configs = []
    for counts in itertools.product(*(range(count + 1) for count in per_side)):
        discs: list[float] = []
        taus: list[float] = []
        for weight, count, tau in zip(weights, counts, thickness, strict=True):
            discs += [weight] * count
            taus += [tau] * count
        n = len(discs)
        width = sum(taus) + gap * max(0, n - 1)
        # Las juntas, desde fuera: el disco de fuera es el último (el más ligero).
        joints = []
        edge = 0.0
        for tau in reversed(taus[1:]):
            edge += tau
            joints.append(edge + gap / 2.0)
            edge += gap
        configs.append(
            Config(
                counts=tuple(counts),
                discs=tuple(discs),
                grams=grams_of(discs),
                width_mm=width,
                joints_mm=tuple(joints),
            )
        )
    return configs


def grams_of(discs: Sequence[float]) -> int:
    """Lo que suma un lado en gramos, como `roundToLong(kg · 1000)` de Kotlin."""
    return math.floor(sum(discs) * 1000.0 + 0.5)


# --------------------------------------------------------------------------------------------- lo medido de un lado


@dataclass
class SideMeasure:
    """Lo que el lector midió de un lado (`measure.py`), para el posterior.

    - `kind`: `stack` (se ve una pila), `empty` (vacío afirmado: se ve la manga sin discos) o `unknown`.
    - `width_mm`, `sigma_mm`: el ancho del canto y su σ; None en una pila sin pliegue, que no tiene ancho.
    - `joints`: el perfil del canto sin su tendencia, una muestra por píxel desde el extremo exterior, para las juntas;
      `joints_step_mm` su paso y `joints_sigma` su ruido, en grises.
    """

    kind: str
    width_mm: float | None = None
    sigma_mm: float | None = None
    joints: np.ndarray | None = None
    joints_start_mm: float = 0.0
    joints_step_mm: float = 1.0
    joints_sigma: float = 1.0

    @property
    def measured(self) -> bool:
        """Si el lado dice algo de su carga: un ancho, o que está vacío."""
        return self.kind == EMPTY or (self.kind == STACK and self.width_mm is not None)


@dataclass
class Posterior:
    """La lectura que sale (`load`), y lo de dentro para la herramienta de la C2 (§4.10)."""

    left: list[float] | None
    right: list[float] | None
    confidence: float
    alternatives: list[tuple[list[float], list[float], float]]
    top: list[dict[str, object]] = field(default_factory=list)
    joints: dict[str, list[float]] = field(default_factory=dict)

    @classmethod
    def none(cls) -> Posterior:
        return cls(None, None, 0.0, [])


def posterior(
    inventory: Inventory,
    left: SideMeasure,
    right: SideMeasure,
    settings: DiscReaderSettings,
    *,
    sleeve_scale: bool = False,
) -> Posterior:
    """La lectura de la carga con lo medido de los dos lados (§4.6). `sleeve_scale`: la escala de la zona sale de la
    manga (sin pilas medidas), y con los dos lados vacíos la confianza se recorta a `empty_confidence_cap`."""
    if not inventory.readable or not (left.measured or right.measured):
        return Posterior.none()
    configs = inventory.configs
    count = len(configs)
    widths = np.array([config.width_mm for config in configs])
    sizes = np.array([config.n for config in configs])
    counts = np.array([config.counts for config in configs], dtype=np.float64).reshape(count, -1)
    grams = np.array([config.grams for config in configs])

    loglik = np.zeros((count, count))
    joints: dict[str, list[float]] = {}
    for axis, (side, name) in enumerate(((left, "left"), (right, "right"))):
        if side.kind == EMPTY:
            loglik += _along(axis, np.where(sizes == 0, 0.0, math.log(settings.empty_other_likelihood)))
        elif side.kind == STACK:
            loglik += _along(axis, np.where(sizes == 0, math.log(settings.stack_empty_likelihood), 0.0))
            if side.width_mm is not None and side.joints is not None:
                evidence = _joint_evidence(side, configs, settings)
                loglik += _along(axis, evidence)
                joints[name] = [round(float(value), 3) for value in evidence]
    loglik += _width_loglik(left, right, widths, sizes, counts, settings)

    # El prior: `1 − asymmetric_prior` repartido por igual entre las cargas **cargadas igual a los dos lados** (la misma
    # composición; cada configuración es una composición distinta), y `asymmetric_prior` entre todo lo demás: las
    # asimétricas y las simétricas con dos composiciones distintas de la misma suma (10 + 5 | 15). Con el inventario por
    # pares, cualquier carga simétrica se puede cargar igual a los dos lados, así que cargarla distinta es tan raro como
    # cargarla asimétrica. Y es lo que hace falta para que una asimetría real salga y no infle la confianza (§4.6): el
    # modelo conjunto sabe la diferencia entre lados a ±3 mm pero no su nivel (el sesgo común, ~6 mm sin calibrar), así
    # que 15 | 10 (49 y 37 mm) y 10 + 5 | 15 (62,5 y 49) se separan por unos 2 nats; con la composición mezclada dentro
    # de la masa simétrica (433 veces más prior por par), 15 | 10 salía 15 | 15 con 0,93, y con ruido, ≥ 0,95.
    same = np.eye(count, dtype=bool)
    prior = np.where(
        same,
        (1.0 - settings.asymmetric_prior) / count,
        settings.asymmetric_prior / max(1, count * count - count),
    )
    logpost = np.log(prior) + loglik
    logpost -= logpost.max()
    post = np.exp(logpost)
    post /= post.sum()

    groups: dict[tuple[int, int], float] = {}
    best: dict[tuple[int, int], tuple[float, int, int]] = {}
    for i in range(count):
        for j in range(count):
            key = (int(grams[i]), int(grams[j]))
            p = float(post[i, j])
            groups[key] = groups.get(key, 0.0) + p
            if key not in best or p > best[key][0]:
                best[key] = (p, i, j)
    top_key = max(groups, key=lambda key: (groups[key], -key[0] - key[1], -key[0]))
    _, i_top, j_top = best[top_key]
    left_kg = _side_list(left, configs[i_top])
    right_kg = _side_list(right, configs[j_top])
    confidence = groups[top_key]
    if sleeve_scale and left.kind == EMPTY and right.kind == EMPTY:
        confidence = min(confidence, settings.empty_confidence_cap)

    read_sums = [config.grams for config, side in ((configs[i_top], left_kg), (configs[j_top], right_kg))
                 if side is not None]
    excluded = {top_key}
    if len(read_sums) == 1 or (len(read_sums) == 2 and read_sums[0] == read_sums[1]):
        excluded.add((read_sums[0], read_sums[0]))
    symmetric_groups = [
        (key, p) for key, p in groups.items()
        if key[0] == key[1] and key not in excluded and p >= settings.alternative_min_probability
    ]
    symmetric_groups.sort(key=lambda item: (-item[1], item[0][0]))
    alternatives = []
    for key, p in symmetric_groups[:3]:
        _, i, j = best[key]
        alternatives.append(([float(w) for w in configs[i].discs], [float(w) for w in configs[j].discs], floor4(p)))

    ranked = sorted(((float(post[i, j]), i, j) for i in range(count) for j in range(count)), reverse=True)[:5]
    top = [
        {"left": list(configs[i].discs), "right": list(configs[j].discs), "probability": round(p, 6)}
        for p, i, j in ranked
    ]
    return Posterior(
        left=left_kg,
        right=right_kg,
        confidence=floor4(confidence),
        alternatives=alternatives,
        top=top,
        joints=joints,
    )


def _along(axis: int, values: np.ndarray) -> np.ndarray:
    return values[:, np.newaxis] if axis == 0 else values[np.newaxis, :]


def _side_list(side: SideMeasure, config: Config) -> list[float] | None:
    """La lista de un lado: None si el lado no se midió (aunque el posterior le dé una suma, sale del otro lado y del
    prior, no de verlo)."""
    if not side.measured:
        return None
    return [float(weight) for weight in config.discs]


def _width_loglik(
    left: SideMeasure,
    right: SideMeasure,
    widths: np.ndarray,
    sizes: np.ndarray,
    counts: np.ndarray,
    settings: DiscReaderSettings,
) -> np.ndarray:
    """La verosimilitud de los anchos medidos para cada par de configuraciones (el modelo del docstring)."""
    count = len(widths)
    s2 = settings.uncalibrated_sigma_factor ** 2
    tau2 = settings.sigma_tau_mm ** 2
    common = settings.sigma_delta_mm ** 2

    def variance(side: SideMeasure) -> np.ndarray:
        # Nunca menos que el paso del perfil: la navaja puede dar 0 (los segundos coinciden) y entonces, con la misma
        # configuración a los dos lados, la covarianza sería singular.
        own = max(side.sigma_mm or 0.0, settings.profile_step_mm) ** 2
        tau = (counts ** 2).sum(axis=1) * tau2
        gaps = np.maximum(sizes - 1, 0) * settings.sigma_gap_mm ** 2
        return s2 * (own + common + tau + gaps) + (settings.sigma_scale * widths) ** 2

    # Un ancho medido puede ser basura —el arco lejano o el borde de un poste tomados por el pliegue— con probabilidad
    # `gross_error_probability` por lado, y entonces vale lo mismo cualquier ancho del intervalo que se mide. Sin esto, un
    # lado mal medido y el otro bien darían una carga segura que explica la diferencia con dos composiciones distintas de
    # la misma suma (20 + 10 frente a 15 + 10 + 5): el modelo conjunto sabe la diferencia entre lados a ±3 mm.
    epsilon = settings.gross_error_probability
    log_uniform = -math.log(max(widths.max(), 1.0) + 2.0 * settings.profile_step_mm + 40.0)

    def univariate(side: SideMeasure) -> np.ndarray:
        var = variance(side)
        return -0.5 * (side.width_mm - widths) ** 2 / var - 0.5 * np.log(2.0 * math.pi * var)  # type: ignore[operator]

    has_left = left.kind == STACK and left.width_mm is not None
    has_right = right.kind == STACK and right.width_mm is not None
    if has_left and has_right:
        var_l = variance(left)[:, np.newaxis]
        var_r = variance(right)[np.newaxis, :]
        cov = s2 * (common + (counts @ counts.T) * tau2) + settings.sigma_scale ** 2 * np.outer(widths, widths)
        det = var_l * var_r - cov ** 2
        dl = left.width_mm - widths[:, np.newaxis]  # type: ignore[operator]
        dr = right.width_mm - widths[np.newaxis, :]  # type: ignore[operator]
        quad = (var_r * dl ** 2 - 2.0 * cov * dl * dr + var_l * dr ** 2) / det
        joint = -0.5 * quad - 0.5 * np.log(det) - math.log(2.0 * math.pi)
        only_right = math.log(epsilon) + log_uniform + _along(1, univariate(right))
        only_left = math.log(epsilon) + _along(0, univariate(left)) + log_uniform
        return np.logaddexp(math.log(1.0 - 2.0 * epsilon) + joint, np.logaddexp(only_left, only_right))
    out = np.zeros((count, count))
    for axis, (side, has) in enumerate(((left, has_left), (right, has_right))):
        if has:
            values = np.logaddexp(math.log(1.0 - epsilon) + univariate(side), math.log(epsilon) + log_uniform)
            out += _along(axis, values)
    return out


def _joint_evidence(side: SideMeasure, configs: Sequence[Config], settings: DiscReaderSettings) -> np.ndarray:
    """`J(H) = log((1 − π) + π·BF(H))` de cada configuración (§4.6): el factor de Bayes de una plantilla de surcos
    gaussianos en sus juntas, con su amplitud ~ N(0, a²) y signo libre, frente a solo ruido. Con un disco o ninguno, 0.

    Una muestra del perfil por píxel, sin su tendencia lineal; la plantilla, sin la suya. Así un perfil sin surcos
    apenas inclina nada, y uno con surcos separa 20 de 10 + 5."""
    profile = np.asarray(side.joints, dtype=np.float64)
    out = np.zeros(len(configs))
    if profile.size < 4:
        return out
    m = side.joints_start_mm + side.joints_step_mm * np.arange(profile.size)
    basis = np.stack([np.ones_like(m), m - m.mean()], axis=1)
    projector = np.eye(profile.size) - basis @ np.linalg.pinv(basis)
    y = projector @ profile
    # El ruido de una muestra, y no menos que lo que el propio perfil se aparta de su recta (la mediana de las
    # desviaciones, que unos pocos surcos no mueven): lo que no es ruido ni surco —el sombreado, un borde mal cortado—
    # no puede certificar ninguna junta.
    spread = 1.4826 * float(np.median(np.abs(y - np.median(y))))
    sigma2 = max(side.joints_sigma, spread, 1e-6) ** 2
    amp2 = settings.groove_amp_gray ** 2
    width = max(settings.groove_sigma_mm, 0.6 * side.joints_step_mm)
    pi = settings.joints_visible_prior
    for index, config in enumerate(configs):
        if config.n < 2:
            continue
        template = np.zeros_like(m)
        for joint in config.joints_mm:
            template += np.exp(-0.5 * ((m - joint) / width) ** 2)
        t = projector @ template
        tt = float(t @ t)
        if tt <= 1e-9:
            continue
        ty = float(t @ y)
        log_bf = -0.5 * math.log1p(amp2 * tt / sigma2) + 0.5 * amp2 * ty * ty / (sigma2 * (sigma2 + amp2 * tt))
        # log((1 − π) + π·e^{log BF}) sin desbordar.
        out[index] = np.logaddexp(math.log(1.0 - pi), math.log(pi) + log_bf)
    return out
