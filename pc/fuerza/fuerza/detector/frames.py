"""Los fotogramas de una grabación `LFZ1`: los registros entran en orden y salen los fotogramas que se analizan
(contrato de la capa C1, §2.1).

- **Se decodifica todo**, con el decodificador H.264 de PyAV: un fotograma depende de los de antes hasta el último
  clave. La configuración (SPS y PPS) va dentro del paquete del fotograma siguiente, como en los clips.
- **Se analiza a 15 fps** 🟦 (`DetectorSettings.analysis_fps`): de cada celda de 1/15 s de la rejilla absoluta del vídeo,
  el primer fotograma que cae en ella. La rejilla va corrida un cuarto de celda: a 30 fps, los fotogramas caen justo en
  el borde de las celdas, y un milisegundo de vaivén del reloj de la cámara cambiaría cuál se analiza. Con la rejilla
  absoluta, el directo y el fichero analizan los mismos fotogramas aunque el directo empiece en otro sitio.
- **Cada fotograma, de pie y sin espejo**: se gira `rotationDegrees` en el sentido de las agujas del reloj (lo que hay
  que girarlo para verlo de pie, `protocol.md` §1.2) y, si `mirrored`, se voltea de izquierda a derecha ya de pie, que
  es el espejo de la cámara frontal tal como se ve. La imagen se saca cuando el modelo la pide (`Frame.image`): el de
  pega no la mira, y así no se convierte un fotograma de 1080p que nadie va a ver.
- **Un paquete que no se decodifica** se salta y se cuenta (`errors`): un fotograma roto no para el análisis. Antes del
  primer clave no se decodifica nada, y eso no es un error: el directo empieza a veces a mitad de un GOP.

PyAV se importa al construirlo, no al cargar el módulo, como en los clips.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from fractions import Fraction
from typing import Any

from ..records import KIND_CONFIG, KIND_FRAME, Lfz1Header

TIME_BASE = Fraction(1, 1_000_000)


@dataclass
class Frame:
    """Un fotograma que se analiza: su instante y, cuando se pide, su imagen de pie (BGR, `uint8`, alto × ancho × 3)."""

    pts_micros: int
    width: int  # de pie
    height: int
    _video: Any = field(repr=False, default=None)
    _rotation: int = 0
    _mirrored: bool = False
    _image: Any = field(repr=False, default=None)

    def image(self) -> Any:
        if self._image is None:
            import numpy as np

            array = self._video.to_ndarray(format="bgr24")
            if self._rotation:
                array = np.rot90(array, k=-(self._rotation // 90))  # k negativo: en el sentido de las agujas del reloj
            if self._mirrored:
                array = array[:, ::-1]
            self._image = np.ascontiguousarray(array)
            self._video = None  # ya no hace falta: que no se queden dos copias del fotograma
        return self._image


class FrameDecoder:
    """Registros `LFZ1` → los fotogramas que se analizan, en orden."""

    def __init__(self, header: Lfz1Header, analysis_fps: int) -> None:
        import av

        self._av = av
        self._header = header
        self._fps = analysis_fps
        self._codec = av.CodecContext.create("h264", "r")
        self._prefix = b""  # la configuración pendiente, para el paquete del fotograma siguiente
        self._last_cell: int | None = None
        rotated = header.rotation_degrees in (90, 270)
        self._width = header.height_px if rotated else header.width_px
        self._height = header.width_px if rotated else header.height_px
        self.decoded = 0  # fotogramas que salieron del decodificador
        self.errors = 0  # paquetes que no se pudieron decodificar

    @property
    def size(self) -> tuple[int, int]:
        """El ancho y el alto del fotograma de pie."""
        return self._width, self._height

    def feed(self, kind: int, pts_micros: int, payload: bytes) -> list[Frame]:
        if kind == KIND_CONFIG:
            self._prefix += payload
            return []
        if kind != KIND_FRAME:
            return []
        packet = self._av.Packet(self._prefix + payload)
        self._prefix = b""
        packet.pts = pts_micros
        packet.dts = pts_micros  # sin fotogramas B (G800): se decodifica en el orden en que se muestra
        packet.time_base = TIME_BASE
        return self._decode(packet)

    def flush(self) -> list[Frame]:
        """Lo que el decodificador todavía tenga dentro: al final de la grabación."""
        return self._decode(None)

    def _decode(self, packet: Any) -> list[Frame]:
        try:
            decoded = self._codec.decode(packet)
        except self._av.error.FFmpegError:
            self.errors += 1
            return []
        frames = []
        for video in decoded:
            self.decoded += 1
            if video.pts is None:
                continue
            frame = self._select(int(video.pts), video)
            if frame is not None:
                frames.append(frame)
        return frames

    def _select(self, pts: int, video: Any) -> Frame | None:
        # La celda de 1/fps s de la rejilla absoluta, corrida un cuarto de celda (el docstring del módulo dice por qué).
        cell = (pts * self._fps + 250_000) // 1_000_000
        if self._last_cell is not None and cell <= self._last_cell:
            return None
        self._last_cell = cell
        header = self._header
        return Frame(pts, self._width, self._height, video, header.rotation_degrees, header.mirrored)
