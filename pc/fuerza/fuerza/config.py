"""La configuración del servicio, en un solo sitio (contrato §5).

Las cifras marcadas 🟦 son hipótesis de esta capa, no medidas: se corrigen con las primeras sesiones reales.
"""

from __future__ import annotations

import hashlib
import json
import os
import sys
import time
from collections.abc import Callable, Mapping
from dataclasses import asdict, dataclass, field
from pathlib import Path

from .auth import load_or_create_token
from .netcheck import Network, allowed_networks
from .storage import default_home

DEFAULT_HOST = "0.0.0.0"  # todas las interfaces: la IP de casa no se sabe de antemano; netcheck filtra
DEFAULT_PORT = 11435  # 🟦 el de Ollama más uno (contrato §3)
# El modo de prueba (replay.py), aislado del servicio de verdad: solo el propio PC, donde el emulador llega por
# 10.0.2.2, y otro puerto, para que los dos puedan estar arrancados a la vez (contrato de la capa D, §2).
REPLAY_HOST = "127.0.0.1"
REPLAY_PORT = 11436

# El registro más grande (8 MiB + 18 bytes) tiene que caber en un mensaje del WebSocket. Con los 4 MiB de fábrica de
# aiohttp, un fotograma clave grande cerraría la conexión con 1009 (contrato §5.3).
MAX_WS_MESSAGE = 9 * 1024 * 1024
ACK_INTERVAL_SECONDS = 1.0  # 🟦 «como mucho cada segundo» (protocol.md §3.4)
# «Como mucho uno por segundo» también para los progress (protocol.md §3.4): hoy los manda solo el modo de prueba.
PROGRESS_INTERVAL_SECONDS = 1.0
# 🟦 Sin nada que llegue en 20 s, un ping; sin respuesta en 10 s más (la mitad, así lo hace aiohttp), la conexión
# está muerta. Sin esto, una tableta que desaparece sin cerrar dejaría el fichero abierto hasta que la tumbe TCP.
HEARTBEAT_SECONDS = 20.0
# 🟦 Un PUT cuyo cuerpo deja de llegar 30 s se da por cortado y suelta el cerrojo de la sesión: si no, una conexión
# medio muerta bloquearía todas las subidas de esa sesión hasta reiniciar el servicio. Por encima del tiempo de
# escritura de OkHttp (10 s de fábrica), para no cortar a quien solo va despacio.
BODY_IDLE_SECONDS = 30.0
# 🟦 Lo que lleva cada clip antes del inicio de su serie y después de su fin (encargo de la fase 12, §3; clips.py).
CLIP_MARGIN_MICROS = 3_000_000


# --------------------------------------------------------------------------------------------- el detector (capa C1)
#
# Todas las cifras del detector son 🟦: el encargo manda calibrarlas sobre las primeras sesiones reales (capa C2), que
# no había al escribirlas. Ninguna está medida. Van en `DetectorSettings` y con ellas, y con los SHA-256 de los modelos,
# sale `thresholds_hash()`, el `thresholdsHash` de cada `analyzer` (protocol.md §3.4): cambiar una cambia el hash, y la
# tableta sabe con qué umbrales se analizó cada sesión.


@dataclass(frozen=True)
class DetectorSettings:
    """Las cifras del detector (`fuerza/detector/`), todas 🟦, con su porqué. Las distancias van en «torsos»: la
    distancia del punto medio de los hombros al de las caderas, que es el tamaño del cuerpo con el que se normaliza."""

    # Se decodifica todo y se analiza uno de cada dos fotogramas a 30 fps: una rep dura más de un segundo, y a 15 fps
    # su giro cae a 33 ms como mucho del de verdad. La mitad de trabajo para la gráfica.
    analysis_fps: int = 15
    # Un punto del cuerpo cuenta si su confianza llega a esto (el umbral habitual de RTMPose en las demos es 0,3-0,43).
    keypoint_min_score: float = 0.3
    # Una persona detectada cuenta si su caja llega a esto; con menos, YOLOX da sombras y reflejos.
    detection_min_score: float = 0.5
    # Una postura entera cuenta si la media de sus 17 puntos llega a esto: por debajo es un cuerpo que no se ve.
    pose_min_mean_score: float = 0.3
    # Un torso de menos píxeles es una persona demasiado lejos o una detección falsa: a 3-4 m, en 1080 de ancho, un
    # torso son unos 250 px.
    min_torso_px: float = 24.0
    # El tamaño del cuerpo es la mediana del torso en esta ventana: se mueve con quien se acerca o se aleja, y no con
    # el escorzo de un fotograma (el torso que se inclina al bajar en la sentadilla).
    scale_window_seconds: float = 3.0
    # De pie: el tronco a menos de esto de la vertical. Al bajar en una sentadilla, de frente, el tronco se inclina
    # hacia la cámara y en la imagen apenas se tuerce.
    standing_max_tilt_deg: float = 35.0
    # Tumbado: el tronco a menos de esto de la horizontal (el contrato de la C1: «tumbado con el tronco horizontal»).
    lying_max_tilt_deg: float = 35.0
    # Sentadilla: las muñecas a menos de esto de la altura de los hombros, por encima o por debajo (la barra a la
    # espalda, sobre los trapecios, deja las manos un poco por encima de los hombros).
    squat_wrist_band: float = 0.4
    # Dominadas: las muñecas por encima de los hombros al menos esto, y los pies en el aire. No «por encima de la
    # cabeza», que es lo que dice el contrato de la C1: colgado sí lo están, pero arriba, con la barbilla sobre la
    # barra, las muñecas quedan a la altura de la barbilla y apenas por encima de los hombros, y la mitad de cada
    # dominada saldría «sin ejercicio». Lo que la separa de la sentadilla, con las manos también a la altura de los
    # hombros, son los pies: se mira primero.
    pullup_wrist_above_shoulders: float = 0.0
    # Dominadas: los tobillos al menos esto por encima del suelo (sube el cuerpo entero). Sin suelo conocido no se sabe
    # y el fotograma no es de dominadas.
    pullup_feet_lift: float = 0.15
    # El suelo es el tobillo más bajo de quien estaba de pie en esta ventana: la cámara no se mueve en una sesión.
    floor_memory_seconds: float = 120.0
    # El ejercicio en curso cambia cuando esta fracción de la última ventana de fotogramas dice otro: un fotograma mal
    # clasificado no corta una serie.
    label_window_seconds: float = 1.0
    label_switch_share: float = 0.6
    # La señal de cada ejercicio se suaviza con la media de esta cantidad de fotogramas analizados, centrada.
    smooth_frames: int = 3
    # El reposo es lo más bajo de la señal en esta ventana: el de pie de la sentadilla, el bloqueo de la banca, el
    # colgado de las dominadas.
    rest_window_seconds: float = 2.0
    # A esto del reposo, todavía se está en él: la rep empieza en el último fotograma así y acaba en el primero así.
    start_band: float = 0.05
    # Una rep empieza a contar cuando la señal se aleja esto de su reposo...
    enter_amplitude: float = 0.15
    # ... y es una rep si llega a alejarse esto (el recorrido de la cadera en una sentadilla es de casi un torso; el de
    # la barra en la banca, algo menos; el de los hombros en una dominada, de más de medio torso).
    squat_min_amplitude: float = 0.3
    bench_min_amplitude: float = 0.25
    pullup_min_amplitude: float = 0.3
    # Y vuelve: cuando ha deshecho esta fracción de lo que se alejó (una rep parcial cuenta: el encargo dice que «toda
    # rep cuenta»).
    return_fraction: float = 0.5
    # Acaba en lo más bajo de la vuelta si en este tiempo no baja más ni empieza otra.
    settle_seconds: float = 0.5
    # Un ciclo que dura más de esto no es una rep (alguien que se sienta, que se tumba a descansar).
    max_rep_seconds: float = 12.0
    # Sin señal más de esto, la persona se ha perdido: lo que estaba a medias no cuenta.
    max_gap_seconds: float = 0.6
    # La confianza de una rep es entera cuando su recorrido es esta cantidad de veces el mínimo, y la mitad en el
    # mínimo.
    confident_amplitude_ratio: float = 2.0

    def min_amplitude(self, exercise: str) -> float:
        return {
            "SQUAT": self.squat_min_amplitude,
            "BENCH_PRESS": self.bench_min_amplitude,
            "PULL_UP": self.pullup_min_amplitude,
        }[exercise]


DETECTOR = DetectorSettings()


@dataclass(frozen=True)
class ModelSpec:
    """Un modelo del detector, fijado: de dónde se baja, el SHA-256 del zip y el del ONNX que se lee (`models.py`).

    Los ONNX de OpenMMLab (Apache-2.0) que usa `rtmlib` en su modo equilibrado (`Body(mode="balanced")`), con la
    réplica en Hugging Face que el propio `rtmlib` usa si el servidor de OpenMMLab no responde: lo que valida es el
    SHA-256, no el sitio.
    """

    name: str  # el fichero en la carpeta de los modelos es `<name>.onnx`
    urls: tuple[str, ...]
    zip_sha256: str
    zip_bytes: int
    member: str  # el ONNX dentro del zip
    sha256: str  # el del ONNX: el que se comprueba al arrancar y entra en `thresholds_hash`
    input_size: tuple[int, int]  # (ancho, alto) de entrada del modelo

    @property
    def file_name(self) -> str:
        return f"{self.name}.onnx"


_OPENMMLAB = "https://download.openmmlab.com/mmpose/v1/projects/rtmposev1/onnx_sdk/"
_HF_MIRROR = "https://huggingface.co/Tau-J/RTMPose/resolve/main/rtmposev1/onnx_sdk/"

# El detector de personas: YOLOX-m entrenado en HumanArt, 640 × 640. Da las cajas; la de más área por confianza es la
# persona (una sola: el contrato de la C1).
PERSON_DETECTOR = ModelSpec(
    name="yolox_m_8xb8-300e_humanart-c2c7a14a",
    urls=(
        _OPENMMLAB + "yolox_m_8xb8-300e_humanart-c2c7a14a.zip",
        _HF_MIRROR + "yolox_m_8xb8-300e_humanart-c2c7a14a.zip",
    ),
    zip_sha256="a000224fd8ba283202bc62d4a5fcdfe353adb9f468777dbac1ea2ada2093adde",
    zip_bytes=94_223_081,
    member="20230928/yolox_onnx/yolox_m_8xb8-300e_humanart-c2c7a14a/end2end.onnx",
    sha256="3dea6513388889f0fff4b77bf7a26013600321b9eb9ceb0e9a400a82572f5f23",
    input_size=(640, 640),
)
# La postura: RTMPose-m entrenado en Body7, 192 × 256, con los 17 puntos de COCO.
POSE_MODEL = ModelSpec(
    name="rtmpose-m_simcc-body7_pt-body7_420e-256x192-e48f03d0_20230504",
    urls=(
        _OPENMMLAB + "rtmpose-m_simcc-body7_pt-body7_420e-256x192-e48f03d0_20230504.zip",
        _HF_MIRROR + "rtmpose-m_simcc-body7_pt-body7_420e-256x192-e48f03d0_20230504.zip",
    ),
    zip_sha256="f7fbb6c5c11a1bb70f3d445e4ddec5d144ea89ad5649c081ef976f9b24a0b741",
    zip_bytes=50_799_818,
    member="20230831/rtmpose_onnx/rtmpose-m_simcc-body7_pt-body7_420e-256x192-e48f03d0_20230504/end2end.onnx",
    sha256="5c0a4bf67953e6d2ac43ce15e77dc9d5d354ae18430a47d2c5963a7bc5683e3c",
    input_size=(192, 256),
)
MODELS = (PERSON_DETECTOR, POSE_MODEL)
# El nombre corto del modelo de postura en el id del analizador: `fuerza-<versión>+rtmpose-<esto>`.
POSE_MODEL_TAG = "m-body7-256x192-e48f03d0"
# Lo que va delante del id del analizador mientras sus cifras no estén calibradas sobre sesiones reales (capa C1;
# decisión del integrador del 21-10-2026): la tableta no hace definitiva ninguna sesión que analice, como con el modo de
# prueba (`replay/`). Así no se borra ninguna grabación antes de calibrar, y la C2 las puede volver a analizar. Lo quita
# la C2, al calibrar.
UNCALIBRATED_PREFIX = "uncalibrated/"

# Dónde busca el servicio los modelos: la carpeta `modelos` de su `.venv` (en el PC del usuario, la del servicio; en
# desarrollo, la de pc/fuerza/.venv, que git ignora), o la de esta variable. `python -m fuerza models` los baja ahí.
ENV_MODELS = "LECTIO_FUERZA_MODELS"
MODELS_DIR_NAME = "modelos"

# 🟦 En el directo, lo que se deja ir por detrás el análisis antes de darse por vencido en esa conexión: 256 MiB son
# unos cuatro minutos a 8 Mbps. Por encima, la conexión deja de analizar (el fichero sigue igual: es lo primero), y su
# `progress` se queda donde llegó; la pasada del fichero lo hará entero.
LIVE_QUEUE_MAX_BYTES = 256 * 1024 * 1024
# 🟦 Tras el `stop`, cuánto se espera a que el análisis del directo acabe lo que tiene antes del ack final: la tableta
# espera el ack final 10 s (G746). Si no acaba, el `progress` final dice hasta dónde llegó, no el final del vídeo.
STOP_DRAIN_SECONDS = 5.0


def thresholds_hash(settings: DetectorSettings = DETECTOR, models: tuple[ModelSpec, ...] = MODELS) -> str:
    """El `thresholdsHash` del analizador: el SHA-256 de las cifras del detector y de los SHA-256 de los modelos, en un
    JSON canónico (claves ordenadas, compacto). Cambiar una cifra o un modelo lo cambia."""
    canonical = {
        "detector": asdict(settings),
        "models": {model.name: model.sha256 for model in models},
    }
    text = json.dumps(canonical, sort_keys=True, separators=(",", ":"), ensure_ascii=True)
    return hashlib.sha256(text.encode("ascii")).hexdigest()


def models_dir(env: Mapping[str, str] | None = None) -> Path:
    """La carpeta de los modelos: la de `LECTIO_FUERZA_MODELS` o `modelos` dentro del `.venv` que ejecuta esto."""
    env = os.environ if env is None else env
    if env.get(ENV_MODELS):
        return Path(env[ENV_MODELS]).expanduser()
    return Path(sys.prefix) / MODELS_DIR_NAME


@dataclass(frozen=True)
class Config:
    home: Path
    token: str
    networks: tuple[Network, ...]
    host: str = DEFAULT_HOST
    port: int = DEFAULT_PORT
    ack_interval: float = ACK_INTERVAL_SECONDS
    heartbeat: float | None = HEARTBEAT_SECONDS
    body_idle_timeout: float = BODY_IDLE_SECONDS
    progress_interval: float = PROGRESS_INTERVAL_SECONDS
    # El reloj de los ack y de los progress: monótono, nunca la hora de pared.
    clock: Callable[[], float] = field(default=time.monotonic, repr=False)


def load_config(
    host: str = DEFAULT_HOST,
    port: int = DEFAULT_PORT,
    env: Mapping[str, str] | None = None,
    *,
    replay: bool = False,
) -> tuple[Config, bool]:
    """La configuración de `serve` y si el token se acaba de crear (para enseñarlo).

    Con `replay`, la carpeta de datos —y con ella el token— es la del modo de prueba (`storage.default_home`).

    Lanza `ValueError` si `LECTIO_FUERZA_ALLOW` trae algo que no es una red: mejor no arrancar que arrancar
    admitiendo otra cosa de la que se pidió.
    """
    home = default_home(env, replay=replay)
    networks = tuple(allowed_networks(env))
    token, created = load_or_create_token(home)
    return Config(home=home, token=token, networks=networks, host=host, port=port), created
