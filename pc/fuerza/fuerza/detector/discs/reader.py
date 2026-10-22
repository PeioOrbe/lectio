"""`DiscReader`: el lector de los discos de una tubería (contrato de la C2a, §4.3, §4.4, §4.7 y §4.8).

Junta lo demás y decide cuándo sale un `load`:

- **E1**: un estado quieto de una zona confirmada, con pilas o vacío afirmado, llega a `min_still_seconds`; en el
  fotograma de ahora.
- **E2**: mientras siga, como mucho cada `reemit_seconds`, si cambian las listas, la confianza en
  `reemit_confidence_delta` o el orden de las alternativas; con la ventana de los últimos `window_max_seconds`.
- **E3**: la barra se va de una zona confirmada, o una candidata se confirma al sacarla hacia arriba, y desde el último
  `load` de la zona hubo un toque sin un E1 después, o el estado quieto que acaba no dio ningún `load`, o la última
  lectura de la tubería es de otra zona; con `atMicros` en el último fotograma con la barra en su sitio (o, si la zona
  estuvo tapada sin retener la promesa, en el fotograma en que se ve que se fue).
- **La del toque**: un toque nuevo de la zona de la barra en uso; enseguida, en ese fotograma, sin lados (`null`,
  confianza 0) y con su `previous` (0,40). Lo que venga después ya no son los discos de antes, y así `LoadForSet` no
  elige la lectura de antes del cambio aunque la barra se saque sin otro estado quieto, sin que la zona tenga que
  retener la promesa mientras alguien cambia los discos tapándola: la tableta cierra una serie con un `progress`, y
  retenerlo medio minuto retrasaba el descanso, el pitido y las preguntas.

**Solo emite E1 y E2 la zona de la barra en uso**: la última que se confirmó, que se agarró (las dos muñecas en su
tramo, y en el de ninguna otra) o cuya barra se fue. Un `load` no dice de qué barra es, y la tableta toma la última
lectura antes de una serie (`LoadForSet`): con dos barras a la vista, la que está quieta sin usar seguiría sacando E2
(la ventana se desliza y la confianza baila) y un E1 nuevo cada vez que alguien le pasa por delante, y la serie de la
otra se quedaría con su lectura. Lo que esa zona no emitió no se pierde: lo lleva su estado quieto, y sale en cuanto
pasa a ser la barra en uso (al agarrarla) o con su E3 al sacarla.

Y su `previous` (§4.7): la confianza en que los dos lados llevan los mismos discos que la **última lectura que salió de
esta tubería**, nunca de otra. Nada de esto se guarda ni dura más que la tubería, y nada depende del reloj de pared ni
del azar: el mismo fichero da los mismos `load` en el directo de una conexión sin huecos y en la pasada del fichero
(criterio 2). **No crea ningún fichero.**

Un `previous` no es una decisión: es lo que el PC vio. Arrastrar una carga lo decide la tableta (G780).
"""

from __future__ import annotations

import logging
import math
from collections.abc import Callable
from dataclasses import dataclass, field

import numpy as np

from ...config import THICKNESS_METHOD, DiscReaderSettings
from ...records import Lfz1Header
from ..pose import Seen
from .configs import STACK, Inventory, Posterior, posterior
from .geometry import Line, rectify
from .locate import Found, Grip, GripWatch, find_candidate, refind
from .measure import (
    CropGrid,
    SideGeometry,
    SideResult,
    crop_grid,
    empty_side,
    measure_stack,
    unknown_side,
)
from .track import (
    MICROS,
    Camera,
    SideObs,
    SideRef,
    StillState,
    boxes_of,
    inside_box,
    overlaps,
    side_box,
    side_line_s,
    track_side,
    wrists,
)

logger = logging.getLogger("fuerza.detector")

Event = dict[str, object]
Debug = Callable[[dict[str, object]], None]

IN_PLACE, COVERED, DECIDING, AWAY = "in_place", "covered", "deciding", "away"


@dataclass
class _Reading:
    """Una lectura que salió, con lo que hace falta para comparar la siguiente (§4.5, paso 8)."""

    at: int
    zone: int
    state: int | None
    kinds: tuple[str, str]
    refs: tuple[float | None, float | None]  # el extremo exterior (pila) o el anclaje (manga), hacia fuera
    sigmas: tuple[float, float]
    height: float
    profiles: tuple[np.ndarray | None, np.ndarray | None]
    widths: tuple[float | None, float | None]
    event: Event
    debug: dict[str, object] = field(default_factory=dict)
    source: StillState | None = None  # el estado quieto del que sale (el medido, o el que acaba en un E3)


@dataclass
class _Lift:
    """La salida hacia arriba que se está decidiendo (§4.3, paso 6b)."""

    since: int
    axes: list[float]
    heights: list[float]
    state: StillState


@dataclass
class _Zone:
    """Una zona, candidata o confirmada, y lo que se sigue de ella."""

    number: int
    found: Found
    confirmed: bool
    born: int
    status: str = IN_PLACE
    obs: list[SideObs | None] = field(default_factory=lambda: [None, None])
    lost: int = 0
    last_in_place: int | None = None
    away_since: int | None = None
    state: StillState | None = None
    # El último estado quieto que acabó (se movió la barra, la tocaron) mientras no empiece otro: si la barra se va
    # después, es «el estado quieto que acaba» de su E3 (al sacarla, primero se mueve y después se va).
    ended: StillState | None = None
    states: int = 0
    grids: list[CropGrid | None] = field(default_factory=lambda: [None, None])
    geometries: list[SideGeometry | None] = field(default_factory=lambda: [None, None])
    blocked: bool = False  # tras un toque, hasta que nada toque la zona
    dirty: bool = False  # un toque desde su último `load`, sin un E1 después
    # Un toque desde que se buscaron sus lados: los discos pueden ser otros (cargados o cambiados en los ganchos, sin
    # que la barra se vaya), así que lo que cada lado era —manga o pila, y hasta dónde llega— no vale hasta buscarlo de
    # nuevo, al empezar el siguiente estado quieto. Mientras, ningún lado se lee.
    stale: bool = False
    # Tapada sin nada pendiente que pida su último fotograma en su sitio: no retiene la promesa, y su E3, si llega, va
    # en el fotograma en que se ve que se fue. Hasta que su barra vuelva a estar en su sitio.
    unheld: bool = False
    last_reading: _Reading | None = None
    ever_emitted: bool = False
    # Desde su última lectura (§4.7).
    touched: bool = False
    wrist_frames: int = 0
    box_run: tuple[int, int] | None = None  # (pts de inicio, índice del último fotograma tocado)
    in_zone: int = 0
    seen_frames: int = 0
    max_away: float = 0.0
    # Las candidatas.
    release_since: int | None = None
    lift: _Lift | None = None

    @property
    def line(self) -> Line:
        return self.found.line

    @property
    def height(self) -> float:
        return self.found.height

    @property
    def sides(self) -> list[SideRef]:
        return self.found.sides


class DiscReader:
    """El lector de los discos de una tubería (el docstring del módulo). `feed` con cada fotograma analizado y lo que
    vio el modelo; `hole` en un hueco del directo; `finish` al final; `bound` es su parte de la promesa."""

    def __init__(self, header: Lfz1Header, settings: DiscReaderSettings, debug: Debug | None = None) -> None:
        self._settings = settings
        self._debug = debug
        self._inventory = Inventory.from_discs(header.discs, settings)
        self._diameter = self._inventory.diameter_mm or settings.fallback_diameter_mm
        # La regla de los centímetros de cada rep (`mm_per_px`): el diámetro del disco de 20 kg, el mismo que exige la
        # tableta para enseñar una velocidad (`SessionLog`). Sin él no hay escala, aunque las pilas se busquen con el de
        # fábrica o con la mediana de los demás: un diámetro supuesto daría una escala supuesta.
        self._reference_mm = next(
            (float(disc.diameter_mm) for disc in header.discs or () if disc.weight_kg == 20.0 and disc.diameter_mm),
            None,
        )
        self._zones: list[_Zone] = []
        self._candidates: list[_Zone] = []
        self._numbers = 0
        self._grip = GripWatch(settings)
        self._camera = Camera(settings)
        self._unknown_since: int | None = None
        self._unknown_ended = False
        self._last: _Reading | None = None
        self._last_at: int | None = None
        self._current: int | None = None  # el número de la zona de la barra en uso (el docstring del módulo)
        self._frame = 0
        self._width = 0
        self._height = 0
        self._image: np.ndarray | None = None
        self._seen: Seen | None = None
        if not self._inventory.readable:
            logger.info("lector de los discos: no lee la carga (%s); dice si los discos cambian", self._inventory.reason)

    # ------------------------------------------------------------------------- la tubería

    def feed(self, frame: object, seen: Seen) -> list[Event]:
        pts: int = frame.pts_micros  # type: ignore[attr-defined]
        self._frame += 1
        grip = self._grip.feed(pts, seen)
        if not self._zones and not self._candidates and grip is None:
            return []
        image = frame.image()  # type: ignore[attr-defined]
        self._width, self._height = image.shape[1], image.shape[0]
        self._image, self._seen = image, seen
        offset, camera_known = self._camera_step(image, seen, pts)
        gripped = [zone for zone in self._zones if self._gripping(zone, seen, offset)]
        if len(gripped) == 1:
            self._current = gripped[0].number
        requests: list[tuple[int, int, Callable[[], _Reading | None]]] = []
        for zone in list(self._zones):
            self._update(zone, image, seen, pts, offset, camera_known, requests)
        for candidate in list(self._candidates):
            self._update(candidate, image, seen, pts, offset, camera_known, requests)
        if grip is not None:
            self._birth(grip, image, pts, offset)
        hands = wrists(seen, self._settings.keypoint_min_score)
        for zone in self._zones:
            # Volver a encontrarla «sin muñecas» (§4.3, paso 7): con una mano en su tramo, la barra está en las manos
            # —la traen a los ganchos, la sacan—, no en los soportes.
            if zone.status == AWAY and not any(self._segment(zone, hand, offset) for hand in hands):
                self._refind(zone, image, pts, offset)
        events = self._emit(requests)
        self._image = self._seen = None
        return events

    def hole(self) -> list[Event]:
        """Un hueco del directo: acaban todos los estados y mueren las candidatas; las zonas confirmadas se quedan, con
        su escala, y se vuelven a encontrar; la próxima lectura no compara con nada (`previous` a null)."""
        for zone in self._zones:
            zone.state = None
            zone.ended = None
            zone.status = AWAY
            zone.away_since = None
            zone.obs = [None, None]
            zone.lost = 0
            zone.blocked = False
            zone.dirty = False
            zone.unheld = False
            self._reset_since(zone)
        self._candidates = []
        self._grip.reset()
        self._unknown_since = None
        self._last = None
        return []

    def finish(self) -> list[Event]:
        return []

    def bound(self) -> int | None:
        """Con algo pendiente —una zona o una candidata con su barra en su sitio, tapada o a punto de irse—, el `pts`
        del último fotograma con su barra en su sitio, que es lo que llevaría su E3; sin nada pendiente, None. Una zona
        tapada (`unheld`) solo lo retiene mientras un toque suyo, de la barra en uso, no tenga su lectura."""
        values = [
            zone.last_in_place
            for zone in (*self._zones, *self._candidates)
            if zone.status != AWAY and zone.last_in_place is not None and not zone.unheld
        ]
        return min(values) if values else None

    def mm_per_px(self) -> float | None:
        """La escala de la barra en uso (la C2, segunda entrega): los milímetros que mide un píxel a la altura de sus
        discos, con el diámetro del disco de 20 kg sobre la altura en píxeles de sus pilas tal como se encontraron en
        los soportes. Con ella `Rep.to_event` pone en centímetros el recorrido y la velocidad de cada rep. None sin un
        disco de 20 kg con su diámetro en la cabecera, o sin una zona confirmada en uso: sin disco a la vista no hay
        escala. Es la del plano de los soportes, no el de quien se aparta de ellos (doc. 04 §9.11)."""
        if self._reference_mm is None or self._current is None:
            return None
        zone = next((zone for zone in self._zones if zone.number == self._current), None)
        if zone is None or zone.height <= 0.0:
            return None
        return self._reference_mm / zone.height

    # ------------------------------------------------------------------------- la cámara

    def _camera_step(self, image: np.ndarray, seen: Seen, pts: int) -> tuple[tuple[float, float], bool]:
        if not self._camera.ready:
            return (0.0, 0.0), True
        shift = self._camera.measure(image, boxes_of(seen))
        if not shift.known:
            if self._unknown_since is None:
                self._unknown_since = pts
                self._unknown_ended = False
            elif not self._unknown_ended and \
                    pts - self._unknown_since > self._settings.camera_unknown_max_seconds * MICROS:
                self._unknown_ended = True
                for zone in (*self._zones, *self._candidates):
                    self._end_state(zone)
            return (0.0, 0.0), False
        self._unknown_since = None
        if shift.size > self._settings.camera_shift_max_px:
            # La cámara se movió: se trasladan las zonas, acaban sus estados y la referencia es lo de ahora.
            for zone in (*self._zones, *self._candidates):
                zone.found.line = zone.line.moved(shift.dx, shift.dy)
                zone.obs = [None, None]
                self._end_state(zone)
            self._camera.rebase(image)
            return (0.0, 0.0), True
        return (shift.dx, shift.dy), True

    # ------------------------------------------------------------------------- una zona

    def _update(
        self,
        zone: _Zone,
        image: np.ndarray,
        seen: Seen,
        pts: int,
        offset: tuple[float, float],
        camera_known: bool,
        requests: list[tuple[int, int, Callable[[], _Reading | None]]],
    ) -> None:
        settings = self._settings
        if zone.status == AWAY:
            return
        if not zone.confirmed and pts - zone.born > settings.candidate_max_seconds * MICROS:
            self._candidates.remove(zone)
            return
        observed = [
            track_side(image, zone.line, sign, side, zone.height, zone.obs[index], offset, settings)
            for index, (sign, side) in enumerate(zip((-1, 1), zone.sides, strict=True))
        ]
        zone.obs = observed
        boxes = boxes_of(seen)
        if all(obs.in_place for obs in observed):
            zone.status, zone.lost, zone.last_in_place = IN_PLACE, 0, pts
            zone.unheld = False
        else:
            covered = any(
                not obs.in_place and any(overlaps(side_box(zone.line, sign, side, zone.height, offset), box)
                                         for box in boxes)
                for sign, side, obs in zip((-1, 1), zone.sides, observed, strict=True)
            )
            if covered:
                zone.status, zone.lost = COVERED, 0
            else:
                zone.lost += 1
                zone.status = AWAY if zone.lost >= settings.lost_frames else DECIDING
        touching = self._touching(zone, seen, offset) if zone.confirmed else False
        if zone.confirmed and zone.status != AWAY:
            self._watch_touches(zone, seen, pts, touching, offset, requests)
            if zone.status == COVERED and not (zone.dirty and self._in_use(zone)):
                zone.unheld = True
            if camera_known:
                zone.in_zone += 1
                if zone.status == IN_PLACE:
                    zone.seen_frames += 1
        if zone.status == AWAY:
            if zone.confirmed:
                self._current = zone.number  # la barra que se va es la que se usa
            self._gone(zone, pts, requests)
            return
        if not zone.confirmed and zone.lift is not None:
            if self._lift_step(zone, observed, pts, requests):
                return
        if zone.status != IN_PLACE or not camera_known:
            if zone.state is not None and zone.status != IN_PLACE:
                self._state_ended(zone, pts)
            zone.release_since = None
            return
        edges = observed[0].edges() + observed[1].edges()
        state = zone.state
        if state is not None and not state.still(pts, edges, settings):
            self._state_ended(zone, pts)
            state = None
        if state is None:
            if zone.blocked and touching:
                return
            zone.blocked = False
            if zone.stale and self._look_again(zone, image, offset):
                return  # el seguimiento, con los lados de ahora desde el fotograma siguiente
            zone.states += 1
            state = StillState(zone.states, pts, pts)
            zone.state = state
            self._grids(zone, observed)
            state.grids, state.geometries = list(zone.grids), list(zone.geometries)
        state.add(pts, edges)
        if not zone.confirmed and self._gripping(zone, seen, offset):
            state.grip = True
        state.accumulate(pts, self._crops(zone, image, offset), settings.window_max_seconds)
        if zone.confirmed:
            self._maybe_emit(zone, pts, requests)
        else:
            self._release_step(zone, seen, pts, offset, requests)

    def _grids(self, zone: _Zone, observed: list[SideObs]) -> None:
        """La rejilla que acumula el estado nuevo de cada lado de pila, donde están ahora sus bordes."""
        for index, (side, obs) in enumerate(zip(zone.sides, observed, strict=True)):
            if side.kind != STACK or obs.top is None or obs.bottom is None or obs.outer is None:
                zone.grids[index] = None
                zone.geometries[index] = None
                continue
            # El anclaje, con el extremo exterior de ahora: la zona lo guarda de cuando se encontró, y la barra puede
            # haberse asentado en los ganchos después (se encuentra mientras la traen). El ancho de la racha en
            # píxeles, a la escala de ahora.
            height = obs.bottom - obs.top
            span = (side.outer_s - side.anchor_s) * height / (2.0 * side.half_px)
            geometry = SideGeometry(obs.outer - span, obs.outer, (obs.top + obs.bottom) / 2.0, height,
                                    self._optical_s(zone, index))
            zone.geometries[index] = geometry
            zone.grids[index] = crop_grid(geometry, self._inventory, self._settings, self._inner_mm(zone, index))

    def _crops(self, zone: _Zone, image: np.ndarray, offset: tuple[float, float]) -> list[np.ndarray | None]:
        crops: list[np.ndarray | None] = []
        for sign, grid in zip((-1, 1), zone.grids, strict=True):
            if grid is None:
                crops.append(None)
                continue
            crops.append(rectify(image, zone.line, side_line_s(sign, grid.s), grid.t, offset))
        return crops

    def _optical_s(self, zone: _Zone, index: int) -> float | None:
        """Dónde cae el centro óptico (el centro del fotograma 🟦) en la recta de la zona, hacia fuera del lado
        `index`: con él, `measure.py` sabe por dónde va el arco del extremo exterior."""
        if not self._width:
            return None
        along = zone.line.coords(self._width / 2.0, self._height / 2.0)[0]
        return along if index == 1 else -along

    def _inner_mm(self, zone: _Zone, index: int) -> float:
        """`|X_in|` de un lado: la mitad de L, más o menos lo que el centro de la barra está desplazado del eje óptico
        (más en el lado al que está desplazado)."""
        half = self._settings.collar_gap_mm / 2.0
        if not self._width:
            return half
        offset_mm = (zone.line.x - self._width / 2.0) * self._diameter / zone.height
        return max(1.0, half + offset_mm if index == 1 else half - offset_mm)

    def _segment(self, zone: _Zone, point: tuple[float, float], offset: tuple[float, float]) -> bool:
        """Si un punto está en el tramo de la barra: entre los extremos exteriores de los dos lados, ±0,4·H."""
        s, t = zone.line.moved(*offset).coords(*point)
        reach = [self._reach(zone, side) for side in zone.sides]
        return -reach[0] <= s <= reach[1] and abs(t) <= self._settings.touch_vertical_h * zone.height

    def _reach(self, zone: _Zone, side: SideRef) -> float:
        if side.kind == STACK:
            return side.outer_s
        return side.anchor_s + 2.0 * side.half_px * self._settings.sleeve_len_mm / self._settings.sleeve_mm

    def _in_use(self, zone: _Zone) -> bool:
        """Si es la zona de la barra en uso (o todavía no hay ninguna)."""
        return self._current is None or self._current == zone.number

    def _gripping(self, zone: _Zone, seen: Seen, offset: tuple[float, float]) -> bool:
        points = wrists(seen, self._settings.keypoint_min_score)
        return len(points) == 2 and all(self._segment(zone, point, offset) for point in points)

    # ------------------------------------------------------------------------- los toques (§4.4)

    def _touch_boxes(self, zone: _Zone, offset: tuple[float, float]) -> list[tuple[float, float, float, float]]:
        settings = self._settings
        extent = self._inventory.max_width_mm * zone.height / self._diameter
        return [
            side_box(zone.line, sign, side, zone.height, offset, settings.touch_inner_h, settings.touch_outer_h,
                     settings.touch_vertical_h, extent)
            for sign, side in zip((-1, 1), zone.sides, strict=True)
        ]

    def _touching(self, zone: _Zone, seen: Seen, offset: tuple[float, float]) -> bool:
        boxes = self._touch_boxes(zone, offset)
        if any(inside_box(point, box) for point in wrists(seen, self._settings.keypoint_min_score) for box in boxes):
            return True
        return any(overlaps(other, box) for other in boxes_of(seen) for box in boxes)

    def _watch_touches(self, zone: _Zone, seen: Seen, pts: int, touching: bool, offset: tuple[float, float],
                       requests: list) -> None:
        settings = self._settings
        if not touching:
            return
        boxes = self._touch_boxes(zone, offset)
        touched = False
        if any(inside_box(point, box) for point in wrists(seen, self._settings.keypoint_min_score) for box in boxes):
            zone.wrist_frames += 1
            if zone.wrist_frames >= settings.touch_min_frames:
                touched = True
        if any(overlaps(other, box) for other in boxes_of(seen) for box in boxes):
            if zone.box_run is not None and self._frame - zone.box_run[1] <= settings.box_touch_gap_frames + 1:
                zone.box_run = (zone.box_run[0], self._frame)
            else:
                zone.box_run = (pts, self._frame)
            if pts - zone.box_run[0] >= settings.box_touch_seconds * MICROS:
                touched = True
        if touched:
            zone.touched = True
            zone.stale = True
            if not zone.blocked:
                # Un toque nuevo (no el mismo cambio de discos, que sigue): la lectura del toque, si es la barra en uso
                # (el docstring del módulo). Los toques que siguen no piden otra: su `previous` ya lo dicen.
                zone.dirty = True
                if self._in_use(zone):
                    requests.append((pts, zone.number, lambda: self._reading(zone, pts, None, "touch")))
            zone.blocked = True
            if zone.state is not None:
                self._state_ended(zone, pts)
            zone.ended = None  # lo de antes del toque ya no dice nada de los discos de ahora

    # ------------------------------------------------------------------------- los estados

    def _state_ended(self, zone: _Zone, pts: int) -> None:
        """El estado quieto de ahora acaba sin que la barra se vaya (se movió, se tocó, la cámara). En una candidata que
        se agarró quieta lo bastante, empieza a mirarse si la sacan hacia arriba."""
        state = zone.state
        zone.state = None
        if state is None:
            return
        # Uno de un fotograma (la barra que ya sube dentro de su tolerancia) no desplaza a uno que sí estuvo quieto.
        if zone.ended is None or state.seconds >= self._settings.final_min_still_seconds:
            zone.ended = state
        if not zone.confirmed and state.grip and state.seconds >= self._settings.final_min_still_seconds and \
                state.still_edges is not None and zone.lift is None:
            axes, heights = [], []
            edges = state.still_edges
            index = 0
            for side in zone.sides:
                top, bottom = edges[index], edges[index + 1]
                index += 3 if side.kind == STACK else 2
                axes.append((top + bottom) / 2.0)
                heights.append(bottom - top)
            zone.lift = _Lift(pts, axes, heights, state)

    def _end_state(self, zone: _Zone) -> None:
        zone.state = None
        zone.ended = None
        zone.lift = None
        zone.release_since = None

    def _maybe_emit(self, zone: _Zone, pts: int, requests: list) -> None:
        """E1 y E2 de una zona confirmada en un estado quieto, si es la de la barra en uso."""
        settings = self._settings
        state = zone.state
        assert state is not None
        if not self._in_use(zone):
            return
        if not state.emitted:
            if state.seconds >= settings.min_still_seconds:
                requests.append((pts, zone.number, lambda: self._reading(zone, pts, state, "E1")))
            return
        last = state.last_check if state.last_check is not None else state.last_emit
        if last is not None and pts - last < settings.reemit_seconds * MICROS:
            return
        state.last_check = pts
        reading = self._reading(zone, pts, state, "E2")
        previous = zone.last_reading
        if previous is not None and _changed(reading.event, previous.event, settings):
            requests.append((pts, zone.number, lambda: reading))

    def _gone(self, zone: _Zone, pts: int, requests: list) -> None:
        """La barra se fue de la zona (dos fotogramas fuera de su sitio sin ninguna caja encima)."""
        state = zone.state
        if state is None or (state.seconds < self._settings.final_min_still_seconds and zone.ended is not None):
            state = zone.ended
        zone.state = None
        zone.ended = None
        zone.release_since = None
        zone.away_since = zone.last_in_place if zone.last_in_place is not None else pts
        if not zone.confirmed:
            # Una candidata que no se confirma muere cuando su barra se va sin salir hacia arriba.
            if zone in self._candidates:
                self._candidates.remove(zone)
            return
        at = pts if zone.unheld else zone.last_in_place
        if at is None:
            return
        settings = self._settings
        pending = state is not None and not state.emitted and (
            zone.last_reading is None or state.seconds >= settings.final_min_still_seconds
        )
        # Si lo último que salió es de otra zona, sin este E3 la tableta mediría esta serie con la de otra barra.
        other = self._last is not None and self._last.zone != zone.number
        if zone.dirty or pending or other:
            usable = state if state is not None and state.seconds >= settings.final_min_still_seconds else None
            requests.append((at, zone.number, lambda: self._reading(zone, at, usable, "E3", ending=state)))

    def _release_step(self, zone: _Zone, seen: Seen, pts: int, offset: tuple[float, float], requests: list) -> None:
        """Confirmar al soltarla en los soportes (§4.3, paso 6a): `confirm_release_seconds` sin ninguna mano en la
        barra —o nadie— y los dos lados en su sitio y quietos."""
        settings = self._settings
        if seen.box is None:
            free = True
        elif seen.pose is None:
            free = False  # alguien, y no se le ven las muñecas: ante la duda, no confirmar
        else:
            points = wrists(seen, self._settings.keypoint_min_score)
            free = len(points) == 2 and not any(self._segment(zone, point, offset) for point in points)
        if not free:
            zone.release_since = None
            return
        if zone.release_since is None:
            zone.release_since = pts
        if pts - zone.release_since >= settings.confirm_release_seconds * MICROS:
            self._confirm(zone, pts)
            if zone.state is not None:
                self._maybe_emit(zone, pts, requests)

    def _lift_step(self, zone: _Zone, observed: list[SideObs], pts: int, requests: list) -> bool:
        """La salida hacia arriba (§4.3, paso 6b): en `lift_window_seconds` tras el estado quieto con agarre, los dos
        lados suben `lift_min_h`·H sin haber bajado antes `lift_max_drop_h`·H y con H dentro de `lift_height_change`.
        Devuelve True si se confirmó (y pidió su E3)."""
        settings = self._settings
        lift = zone.lift
        assert lift is not None
        if pts - lift.since > settings.lift_window_seconds * MICROS:
            zone.lift = None
            return False
        rises = []
        for obs, axis, height in zip(observed, lift.axes, lift.heights, strict=True):
            if obs.top is None or obs.bottom is None:
                zone.lift = None
                return False
            if abs((obs.bottom - obs.top) - height) > settings.lift_height_change * height:
                zone.lift = None
                return False
            rise = axis - (obs.top + obs.bottom) / 2.0
            if rise < -settings.lift_max_drop_h * zone.height:
                zone.lift = None
                return False
            rises.append(rise)
        if all(rise >= settings.lift_min_h * zone.height for rise in rises):
            state = lift.state
            zone.lift = None
            self._confirm(zone, pts)
            at = zone.last_in_place if zone.last_in_place is not None else pts
            usable = state if state.seconds >= settings.final_min_still_seconds else None
            requests.append((at, zone.number, lambda: self._reading(zone, at, usable, "E3", ending=state)))
            zone.state = None
            return True
        return False

    def _confirm(self, zone: _Zone, pts: int) -> None:
        """La candidata pasa a zona confirmada. Con la cuarta, sale la que lleva más tiempo sin ver su barra en su
        sitio (a igualdad, la que nunca emitió). Con la primera, la cámara elige sus parches."""
        if zone in self._candidates:
            self._candidates.remove(zone)
        zone.confirmed = True
        zone.release_since = None
        self._zones.append(zone)
        self._current = zone.number
        if len(self._zones) > self._settings.max_zones:
            others = [z for z in self._zones if z is not zone]
            victim = min(others, key=lambda z: (z.last_in_place if z.last_in_place is not None else -1,
                                                z.ever_emitted))
            self._zones.remove(victim)
        if not self._camera.ready and self._image is not None:
            avoid = boxes_of(self._seen) if self._seen is not None else []
            for other in self._zones:
                avoid.append(self._zone_box(other))
            self._camera.start(self._image, avoid)

    def _zone_box(self, zone: _Zone) -> tuple[float, float, float, float]:
        """La caja de una zona entera, con una altura de disco de margen: los parches de la cámara, fuera."""
        boxes = [
            side_box(zone.line, sign, side, zone.height, (0.0, 0.0), 1.0, 1.0, 1.0,
                     self._inventory.max_width_mm * zone.height / self._diameter)
            for sign, side in zip((-1, 1), zone.sides, strict=True)
        ]
        return (min(b[0] for b in boxes), min(b[1] for b in boxes), max(b[2] for b in boxes),
                max(b[3] for b in boxes))

    # ------------------------------------------------------------------------- nacer y volver a encontrar

    def _birth(self, grip: Grip, image: np.ndarray, pts: int, offset: tuple[float, float]) -> None:
        """Una candidata nace del agarre quieto (§4.3, paso 2), salvo si las muñecas están en el tramo de una zona
        confirmada: entonces es esa."""
        for zone in self._zones:
            # Esté o no su barra en su sitio: la pausa con la barra a la espalda tras sacarla es de esa zona.
            if self._segment(zone, grip.left, offset) and self._segment(zone, grip.right, offset):
                return
        found = find_candidate(image, grip, self._diameter, self._settings)
        if found is None:
            return
        self._numbers += 1
        candidate = _Zone(self._numbers, found, confirmed=False, born=pts, last_in_place=pts)
        for other in list(self._candidates):
            if _same_place(other.found, found):
                self._candidates.remove(other)
        self._candidates.append(candidate)
        while len(self._candidates) > self._settings.max_candidates:
            self._candidates.pop(0)

    def _refind(self, zone: _Zone, image: np.ndarray, pts: int, offset: tuple[float, float]) -> None:
        found = refind(image, zone.line, zone.height, zone.found.tolerance, zone.found.sleeve_scale, zone.sides,
                       self._diameter, self._settings, offset)
        if found is None:
            return
        if zone.away_since is not None:
            zone.max_away = max(zone.max_away, (pts - zone.away_since) / MICROS)
        zone.found = found
        zone.stale = False
        zone.unheld = False
        zone.status = IN_PLACE
        zone.lost = 0
        zone.obs = [None, None]
        zone.last_in_place = pts
        zone.away_since = None

    def _look_again(self, zone: _Zone, image: np.ndarray, offset: tuple[float, float]) -> bool:
        """Tras un toque, al empezar el siguiente estado quieto, los lados de la zona con la misma búsqueda que al
        volver a encontrarla (§4.3, paso 7): una pila que aparece en un lado que era manga, o una pila que cambió de
        ancho. True si se encontraron (y la zona los toma); si no, siguen sin valer y ningún lado se lee."""
        found = refind(image, zone.line, zone.height, zone.found.tolerance, zone.found.sleeve_scale, zone.sides,
                       self._diameter, self._settings, offset)
        if found is None:
            return False
        zone.found = found
        zone.stale = False
        zone.obs = [None, None]
        return True

    # ------------------------------------------------------------------------- las lecturas

    def _reading(
        self,
        zone: _Zone,
        at: int,
        state: StillState | None,
        kind: str,
        *,
        ending: StillState | None = None,
    ) -> _Reading:
        """La lectura de una zona con lo acumulado en `state` (None: los dos lados a null), con su `previous`."""
        results: list[SideResult] = []
        for index, side in enumerate(zone.sides):
            if state is None or zone.stale:
                results.append(unknown_side())
            elif side.kind != STACK:
                results.append(empty_side())
            else:
                results.append(self._measure_side(zone, index, state))
        sleeve_scale = zone.found.sleeve_scale
        post = (
            posterior(self._inventory, results[0].measure, results[1].measure, self._settings,
                      sleeve_scale=sleeve_scale)
            if state is not None
            else Posterior.none()
        )
        heights = [result.height_px for result in results if result.height_px]
        height = float(np.mean(heights)) if heights else zone.height
        refs: list[float | None] = []
        sigmas: list[float] = []
        for side, result in zip(zone.sides, results, strict=True):
            if state is None:
                refs.append(None)
                sigmas.append(0.0)
            elif side.kind == STACK:
                refs.append(result.outer_s)
                sigmas.append(result.outer_sigma_px)
            else:
                refs.append(side.anchor_s)
                sigmas.append(1.0)
        event: Event = {
            "type": "load",
            "atMicros": at,
            "leftKg": post.left,
            "rightKg": post.right,
            "confidence": post.confidence,
            "referenceCardVisible": False,
            "method": THICKNESS_METHOD,
            "alternatives": [
                {"leftKg": left, "rightKg": right, "probability": probability}
                for left, right, probability in post.alternatives
            ],
            "previous": None,
        }
        reading = _Reading(
            at=at,
            zone=zone.number,
            state=(state or ending).number if (state or ending) is not None else None,  # type: ignore[union-attr]
            kinds=(zone.sides[0].kind, zone.sides[1].kind),
            refs=(refs[0], refs[1]),
            sigmas=(sigmas[0], sigmas[1]),
            height=height,
            profiles=(results[0].profile, results[1].profile),
            widths=(results[0].measure.width_mm, results[1].measure.width_mm),
            event=event,
            source=state if state is not None else ending,
        )
        reading.debug = {
            "kind": kind,
            "zone": zone.number,
            "state": reading.state,
            "sides": [result.debug for result in results],
            "top": post.top,
            "joints": post.joints,
        }
        return reading

    def _measure_side(self, zone: _Zone, index: int, state: StillState) -> SideResult:
        grid = state.grids[index] if index < len(state.grids) else None
        geometry = state.geometries[index] if index < len(state.geometries) else None
        if grid is None or geometry is None or not state.sums:
            return unknown_side()
        total = None
        count = 0
        seconds: list[tuple[np.ndarray, int]] = []
        for second in sorted(state.sums):
            crops, frames = state.sums[second]
            crop = crops[index]
            if crop is None or frames == 0:
                continue
            total = crop.copy() if total is None else total + crop
            count += frames
            seconds.append((crop / frames, frames))
        if total is None or count == 0:
            return unknown_side()
        outer = zone.obs[index].outer if zone.obs[index] is not None and zone.obs[index].outer is not None \
            else geometry.outer_s  # type: ignore[union-attr]
        current = SideGeometry(geometry.anchor_s, float(outer), geometry.axis_t, geometry.height_px,
                               self._optical_s(zone, index))
        return measure_stack(total / count, seconds, grid, current, self._inventory, self._settings,
                             self._inner_mm(zone, index))

    def _same(self, zone: _Zone, now: _Reading) -> float | None:
        """`previous.sameConfidence` (§4.7) frente a la última lectura de esta tubería; None si no hay con qué."""
        settings = self._settings
        last = self._last
        if last is None:
            return None
        if last.zone != zone.number or zone.touched:
            return settings.same_unsure
        coverage = zone.seen_frames / zone.in_zone if zone.in_zone else 1.0
        if coverage < settings.coverage_min or zone.max_away > settings.away_max_seconds:
            return settings.same_unsure
        if last.state is not None and last.state == now.state:
            return settings.same_state
        if last.kinds != now.kinds:
            return settings.same_changed
        if None in last.refs or None in now.refs:
            return settings.same_unsure
        delta_now = (now.refs[0] + now.refs[1]) / now.height  # type: ignore[operator]
        delta_last = (last.refs[0] + last.refs[1]) / last.height  # type: ignore[operator]
        change_mm = abs(delta_now - delta_last) * self._diameter
        sigma_now = math.hypot(*now.sigmas) / now.height
        sigma_last = math.hypot(*last.sigmas) / last.height
        sigma_mm = math.hypot(sigma_now, sigma_last) * self._diameter
        if change_mm > settings.change_big_mm:
            return settings.same_changed
        if change_mm <= max(settings.change_sigmas * sigma_mm, settings.change_tolerance_mm) and \
                _profiles_agree(last, now, settings):
            return settings.same_across
        return settings.same_unsure

    def _emit(self, requests: list[tuple[int, int, Callable[[], _Reading | None]]]) -> list[Event]:
        """Las lecturas pedidas en este fotograma, por `atMicros`: cada una estrictamente después de la anterior que
        salió; si no lo está, no sale."""
        events = []
        for at, number, build in sorted(requests, key=lambda item: (item[0], item[1])):
            if self._last_at is not None and at <= self._last_at:
                continue
            zone = next((z for z in self._zones if z.number == number), None)
            if zone is None:
                continue
            reading = build()
            if reading is None:
                continue
            same = self._same(zone, reading)
            reading.event["previous"] = (
                None if same is None or self._last is None else {"atMicros": self._last.at, "sameConfidence": same}
            )
            if self._debug is not None:
                self._debug({**reading.debug, "load": reading.event})
            self._last = reading
            self._last_at = at
            zone.last_reading = reading
            zone.ever_emitted = True
            zone.dirty = False
            self._reset_since(zone)
            source = reading.source
            if source is not None:
                source.emitted = True
                source.last_emit = at
                source.last_check = at
            if zone.ended is not None and zone.ended is not source and source is zone.state:
                zone.ended = None  # una lectura nueva del estado de ahora: lo que acabó antes ya no es lo último
            events.append(reading.event)
        return events

    def _reset_since(self, zone: _Zone) -> None:
        zone.touched = False
        zone.wrist_frames = 0
        zone.box_run = None
        zone.in_zone = 0
        zone.seen_frames = 0
        zone.max_away = 0.0


def _changed(now: Event, before: Event, settings: DiscReaderSettings) -> bool:
    """Si una lectura de E2 dice otra cosa que la anterior: otras listas, otra confianza o otro orden de
    alternativas."""
    if now["leftKg"] != before["leftKg"] or now["rightKg"] != before["rightKg"]:
        return True
    if abs(float(now["confidence"]) - float(before["confidence"])) >= settings.reemit_confidence_delta:  # type: ignore[arg-type]
        return True
    order_now = [(a["leftKg"], a["rightKg"]) for a in now["alternatives"]]  # type: ignore[union-attr]
    order_before = [(a["leftKg"], a["rightKg"]) for a in before["alternatives"]]  # type: ignore[union-attr]
    return order_now != order_before


def _profiles_agree(last: _Reading, now: _Reading, settings: DiscReaderSettings) -> bool:
    """Si los perfiles de cada lado que los tiene en las dos lecturas se parecen (correlación en `[0, máx W]`).

    Los dos perfiles de un lado empiezan en el mismo `m` y con el mismo paso; dónde acaban depende de la H de cada
    lectura (`measure.profile_grid`), y unas décimas de milímetro de H los separan una muestra. Así que se comparan en
    lo que comparten, que está alineado. Y dos perfiles que no se pudieron comparar no se dan por iguales: si algún
    lado tiene perfil en las dos lecturas y ninguno se comparó (sin el ancho de ninguna, o sin muestras en `[0, W]`),
    no son los mismos discos (§4.7: «si los dos tienen perfil, correlación ≥ 0,9»)."""
    both = compared = 0
    for index in range(2):
        a, b = last.profiles[index], now.profiles[index]
        if a is None or b is None:
            continue
        both += 1
        size = min(a.size, b.size)
        a, b = a[:size], b[:size]
        widths = [w for w in (last.widths[index], now.widths[index]) if w is not None]
        if not widths:
            continue
        reach = max(widths)
        m = -settings.profile_margin_mm + settings.profile_step_mm * np.arange(size)
        inside = (m >= 0.0) & (m <= reach) & np.isfinite(a) & np.isfinite(b)
        if inside.sum() < 4:
            continue
        compared += 1
        x, y = a[inside], b[inside]
        x, y = x - x.mean(), y - y.mean()
        denominator = math.sqrt(float((x * x).sum()) * float((y * y).sum()))
        if denominator == 0.0 or float((x * y).sum()) / denominator < settings.profile_correlation_min:
            return False
    return compared > 0 or both == 0


def _same_place(a: Found, b: Found) -> bool:
    """Si dos candidatas son la misma barra: el centro a ≤ 0,5·H y la H dentro de la tolerancia (§4.3, paso 8)."""
    distance = math.hypot(a.line.x - b.line.x, a.line.y - b.line.y)
    return distance <= 0.5 * a.height and abs(a.height - b.height) <= a.tolerance * a.height
