"""El detector de la fuerza, sin calibrar (capa C1 de la fase 12; contrato de la C1, §2).

Mira el vídeo y le dice a la tableta lo que vio: las reps, con su ejercicio y su confianza, y hasta dónde ha mirado (los
eventos `analyzer`, `rep` y `progress` de `protocol.md` §3.4). No decide series ni cargas: eso es de la tableta (G723).
En la C1 **no lee los discos** —no manda ningún `load`— y deja a null los atributos de la técnica; la C2 calibrará las
cifras con las primeras sesiones reales y añadirá la lectura de la carga. **Ninguna cifra está calibrada** (🟦,
`config.DetectorSettings`).

- `frames.py`: los registros `LFZ1` → los fotogramas que se analizan, de pie y sin espejo, a 15 fps.
- `pose.py`: el puerto `PoseBackend`; RTMPose en la gráfica y el modelo de pega de los tests.
- `motion.py`: la postura → el ejercicio de cada fotograma → las reps.
- `pipeline.py`: todo junto (`Pipeline`), y la promesa de la sesión (`Promise`).
- `live.py`: el análisis del directo, en otro hilo, sin frenar la escritura del fichero.
- `filepass.py`: la pasada del fichero subido, en segundo plano y de una en una.
- `models.py`: bajar los modelos fijados y comprobarlos.

Lo de fuera (numpy, OpenCV, onnxruntime-gpu, rtmlib) se importa al usarlo, como PyAV en los clips: sin ello, ni modelos
ni gráfica, el servicio arranca igual, no analiza y lo dice (`load_detector` lanza `DetectorUnavailable`).
"""

from __future__ import annotations

import threading
from dataclasses import dataclass, field
from pathlib import Path

from .. import __version__
from ..config import DETECTOR, POSE_MODEL_TAG, UNCALIBRATED_PREFIX, DetectorSettings, thresholds_hash
from .models import ModelsError, check_models
from .pose import DetectorUnavailable, PoseBackend, RtmPoseBackend

__all__ = ["Detector", "DetectorUnavailable", "analyzer_id", "load_detector"]


def analyzer_id() -> str:
    """`uncalibrated/fuerza-<versión del servicio>+rtmpose-<modelo>` (contrato de la C1, §2.5). Con `uncalibrated/`
    delante mientras las cifras no estén calibradas (`config.UNCALIBRATED_PREFIX`): la tableta no hace definitiva
    ninguna sesión que analice, ni en el directo ni en la pasada del fichero."""
    return f"{UNCALIBRATED_PREFIX}fuerza-{__version__}+rtmpose-{POSE_MODEL_TAG}"


@dataclass
class Detector:
    """Lo que el servicio necesita para analizar: el modelo de postura, quién es (el `analyzer`) y con qué cifras.

    Lleva además la cuenta de los directos que están analizando: mientras haya alguno, la pasada del fichero espera
    (`live_idle`), porque la gráfica es una y lo que se está grabando no puede quedarse atrás por lo que ya se grabó.
    """

    backend: PoseBackend
    id: str
    thresholds_hash: str
    settings: DetectorSettings = DETECTOR
    live_idle: threading.Event = field(default_factory=threading.Event)
    _live: int = 0
    _lock: threading.Lock = field(default_factory=threading.Lock)

    def __post_init__(self) -> None:
        self.live_idle.set()

    def analyzer(self) -> dict[str, object]:
        return {"type": "analyzer", "id": self.id, "thresholdsHash": self.thresholds_hash}

    def live_started(self) -> None:
        with self._lock:
            self._live += 1
            self.live_idle.clear()

    def live_ended(self) -> None:
        with self._lock:
            self._live -= 1
            if self._live <= 0:
                self._live = 0
                self.live_idle.set()


def load_detector(models_dir: Path) -> Detector:
    """El detector de verdad: los modelos fijados de `models_dir`, comprobados, en la gráfica.

    Lanza `DetectorUnavailable` con el motivo si no puede: faltan los modelos o no son los fijados, faltan las
    dependencias, o no hay gráfica. Sin gráfica no analiza, aunque `RtmPoseBackend` sepa correr en la CPU: en la CPU no
    llega al directo a 15 fps.
    """
    try:
        check_models(models_dir)
    except ModelsError as exc:
        raise DetectorUnavailable(str(exc)) from None
    backend = RtmPoseBackend(models_dir)
    return Detector(backend=backend, id=analyzer_id(), thresholds_hash=thresholds_hash())
