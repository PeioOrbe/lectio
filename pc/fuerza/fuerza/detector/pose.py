"""La postura de un fotograma: el puerto `PoseBackend` y sus dos implementaciones (contrato de la capa C1, §2.2).

- `RtmPoseBackend`: RTMPose de verdad en la gráfica, con `rtmlib` y `onnxruntime-gpu`. Primero YOLOX busca personas;
  de ellas se queda con **una**, la de más área por confianza (quien entrena está cerca de la cámara; detrás puede pasar
  alguien), y RTMPose le pone sus 17 puntos de COCO. Todo se importa al construirlo, como PyAV en los clips: el servicio
  sin las dependencias del detector (`requirements-detector.txt`) arranca igual y solo no analiza.
- `FakePoseBackend`: el modelo de pega de los tests, que da la postura que le digan para cada instante del vídeo sin
  mirar la imagen. Con él el CI prueba todo lo de detrás —el ejercicio, las reps, los eventos— sin gráfica ni modelos.

Los puntos van en píxeles del fotograma **de pie** (`frames.py` ya lo giró y le quitó el espejo): x a la derecha, y
hacia abajo, como en la imagen.

Desde la capa C2a el puerto da también las cajas (`see` → `Seen`): la de la persona elegida aunque su postura no se
acepte, y las de las demás. El lector de los discos las necesita para saber si alguien está delante de una pila o la
toca sin que se le vean las muñecas; `estimate` sigue siendo la postura sola.
"""

from __future__ import annotations

import contextlib
import io
import logging
import threading
from collections.abc import Callable, Sequence
from dataclasses import dataclass
from pathlib import Path
from typing import TYPE_CHECKING, Any, Protocol

from ..config import DETECTOR, PERSON_DETECTOR, POSE_MODEL, DetectorSettings

if TYPE_CHECKING:
    from .frames import Frame

logger = logging.getLogger("fuerza.detector")

# Los 17 puntos de COCO, en su orden: el de RTMPose y el de `rtmlib`.
KEYPOINTS = (
    "nose", "left_eye", "right_eye", "left_ear", "right_ear",
    "left_shoulder", "right_shoulder", "left_elbow", "right_elbow", "left_wrist", "right_wrist",
    "left_hip", "right_hip", "left_knee", "right_knee", "left_ankle", "right_ankle",
)
NOSE, LEFT_EYE, RIGHT_EYE, LEFT_EAR, RIGHT_EAR = range(5)
LEFT_SHOULDER, RIGHT_SHOULDER, LEFT_ELBOW, RIGHT_ELBOW, LEFT_WRIST, RIGHT_WRIST = range(5, 11)
LEFT_HIP, RIGHT_HIP, LEFT_KNEE, RIGHT_KNEE, LEFT_ANKLE, RIGHT_ANKLE = range(11, 17)


class DetectorUnavailable(Exception):
    """Este PC no puede analizar: faltan los modelos, las dependencias o la gráfica. El servicio arranca igual, no
    analiza y lo dice (contrato de la C1, §2)."""


@dataclass(frozen=True)
class Pose:
    """Una persona en un fotograma: sus 17 puntos de COCO, cada uno `(x, y, confianza)` en píxeles del fotograma de
    pie."""

    points: tuple[tuple[float, float, float], ...]

    def __post_init__(self) -> None:
        if len(self.points) != len(KEYPOINTS):
            raise ValueError(f"una postura tiene {len(KEYPOINTS)} puntos, y esta {len(self.points)}")

    def visible(self, index: int, min_score: float) -> tuple[float, float] | None:
        """El punto si se ve con esa confianza; None si no."""
        x, y, score = self.points[index]
        return (x, y) if score >= min_score else None

    def mean_score(self, indices: Sequence[int] = range(len(KEYPOINTS))) -> float:
        return sum(self.points[i][2] for i in indices) / len(indices)


Box = tuple[float, float, float, float]
"""Una caja de persona, `(x1, y1, x2, y2)` en píxeles del fotograma de pie."""


@dataclass(frozen=True)
class Seen:
    """Lo que el modelo vio en un fotograma (contrato de la C2a, §4.2).

    - `pose`: la postura **aceptada** de la persona elegida; None si no hay nadie o si su postura no llega a
      `pose_min_mean_score`.
    - `box`: la caja de esa persona **aunque su postura se rechace**; None solo si no hay ninguna caja que llegue a
      `detection_min_score`, es decir, si no hay nadie.
    - `others`: las demás cajas que llegan a `detection_min_score`.

    Así se distingue «no hay nadie» de «hay alguien y no se le ve bien», que en la C1 eran el mismo None: el lector de
    los discos cuenta un fotograma sin nadie como visto, y uno con alguien delante de la pila, no.
    """

    pose: Pose | None
    box: Box | None
    others: tuple[Box, ...] = ()


class PoseBackend(Protocol):
    """El puerto: lo que se vio en el fotograma (`see`), y su postura sola (`estimate`, que vale `see(frame).pose`)."""

    def see(self, frame: Frame) -> Seen: ...

    def estimate(self, frame: Frame) -> Pose | None: ...


class FakePoseBackend:
    """El modelo de pega: lo que dé `poses` para el `ptsMicros` del fotograma, sin mirar la imagen.

    `poses` puede devolver una `Pose` (sin cajas: `Seen(pose, None, ())`), un `Seen` tal cual (los tests del lector de
    los discos, que necesitan las cajas) o None (nadie: `Seen(None, None, ())`)."""

    def __init__(self, poses: Callable[[int], Pose | Seen | None]) -> None:
        self._poses = poses
        self.calls = 0  # cuántos fotogramas le han pedido: los tests miran que se analiza a 15 fps

    def see(self, frame: Frame) -> Seen:
        self.calls += 1
        found = self._poses(frame.pts_micros)
        if isinstance(found, Seen):
            return found
        return Seen(found, None, ())

    def estimate(self, frame: Frame) -> Pose | None:
        return self.see(frame).pose


class RtmPoseBackend:
    """RTMPose en la gráfica (`CUDAExecutionProvider`). Los modelos, de `models_dir`, ya comprobados (`models.py`).

    Sin gráfica, si `allow_cpu`, corre en la CPU y lo dice; el servicio no lo permite (`load_detector`): en la CPU no
    llega a analizar el directo a 15 fps, y un análisis que se queda atrás no sirve de nada en vivo. Una llamada a la
    vez: la gráfica es una, y la comparten el directo y la pasada del fichero.
    """

    def __init__(
        self,
        models_dir: Path,
        *,
        allow_cpu: bool = False,
        settings: DetectorSettings = DETECTOR,
    ) -> None:
        try:
            import numpy as np
            import onnxruntime as ort
            from rtmlib import YOLOX, RTMPose
        except ImportError as exc:
            raise DetectorUnavailable(
                f"faltan las dependencias del detector ({exc.name or exc}): requirements-detector.txt"
            ) from None
        self._np = np
        self._settings = settings
        # Las DLL de CUDA y cuDNN vienen en las ruedas de nvidia-* (`onnxruntime-gpu[cuda,cudnn]`): hay que cargarlas
        # antes de crear la sesión, o onnxruntime no encuentra CUDA y se queda en la CPU sin decir nada.
        preload = getattr(ort, "preload_dlls", None)
        if preload is not None:
            try:
                preload()
            except Exception as exc:  # sin las DLL no hay CUDA; se ve abajo, en los proveedores de la sesión
                logger.warning("no se pudieron cargar las DLL de CUDA: %s", exc)
        available = ort.get_available_providers()
        device = "cuda" if "CUDAExecutionProvider" in available else "cpu"
        if device == "cpu" and not allow_cpu:
            raise DetectorUnavailable(f"onnxruntime no tiene la gráfica (CUDA); tiene {', '.join(available)}")
        # Solo los errores: los avisos de onnxruntime (que deja en la CPU las operaciones de forma, por ejemplo) los
        # escribe en la consola por su cuenta, y no dicen nada que haya que hacer.
        ort.set_default_logger_severity(3)
        detector_path = models_dir / PERSON_DETECTOR.file_name
        pose_path = models_dir / POSE_MODEL.file_name
        try:
            # rtmlib dice «load …» con print al cargar cada modelo: a la consola del servicio no le aporta nada.
            with contextlib.redirect_stdout(io.StringIO()):
                self._detector = YOLOX(
                    str(detector_path), model_input_size=PERSON_DETECTOR.input_size[::-1], backend="onnxruntime",
                    device=device,
                )
                self._pose = RTMPose(str(pose_path), model_input_size=POSE_MODEL.input_size, backend="onnxruntime",
                                     device=device)
        except Exception as exc:
            raise DetectorUnavailable(f"no se pudieron cargar los modelos: {exc}") from None
        # onnxruntime, si no puede con CUDA, se queda en la CPU sin lanzar nada: se mira qué sesión salió de verdad.
        providers = [*self._detector.session.get_providers(), *self._pose.session.get_providers()]
        self.on_gpu = device == "cuda" and providers.count("CUDAExecutionProvider") == 2
        if not self.on_gpu and not allow_cpu:
            raise DetectorUnavailable(f"onnxruntime no pudo usar la gráfica (proveedores: {', '.join(providers)})")
        if not self.on_gpu:
            logger.warning("el detector corre en la CPU: no le llegará para el directo")
        self._lock = threading.Lock()

    def see(self, frame: Frame) -> Seen:
        image = frame.image()
        with self._lock:
            boxes = self._persons(image)
            if not boxes:
                return Seen(None, None, ())
            # Una sola persona: la de más área por confianza.
            chosen = max(range(len(boxes)), key=lambda i: _area(boxes[i]) * boxes[i][4])
            box = boxes[chosen]
            keypoints, scores = self._pose(image, bboxes=[box[:4]])
        points = tuple(
            (float(x), float(y), float(score)) for (x, y), score in zip(keypoints[0], scores[0], strict=True)
        )
        pose = Pose(points)
        accepted = pose if pose.mean_score() >= self._settings.pose_min_mean_score else None
        others = tuple(other[:4] for index, other in enumerate(boxes) if index != chosen)
        return Seen(accepted, box[:4], others)

    def estimate(self, frame: Frame) -> Pose | None:
        return self.see(frame).pose

    def _persons(self, image: Any) -> list[tuple[float, float, float, float, float]]:
        """Las cajas de las personas, `(x1, y1, x2, y2, confianza)` en píxeles de `image`.

        Como `YOLOX.__call__` de `rtmlib`, pero sin tirar la confianza de cada caja, que hace falta para elegir. El
        ONNX de HumanArt lleva la supresión de no máximos dentro: su salida es `[1, N, 5]`, la caja y su confianza.
        """
        detector = self._detector
        padded, ratio = detector.preprocess(image)
        output = detector.inference(padded)[0]
        if output.shape[-1] != 5:
            raise RuntimeError(f"el detector de personas da {output.shape} y se esperaba [1, N, 5]")
        boxes = output[0, :, :4] / ratio
        scores = output[0, :, 4]
        minimum = self._settings.detection_min_score
        return [
            (float(b[0]), float(b[1]), float(b[2]), float(b[3]), float(s))
            for b, s in zip(boxes, scores, strict=True)
            if s >= minimum and b[2] > b[0] and b[3] > b[1]
        ]


def _area(box: tuple[float, ...]) -> float:
    return (box[2] - box[0]) * (box[3] - box[1])
