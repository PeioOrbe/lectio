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
    # Hasta que se asienta (abajo), el suelo es el tobillo más bajo de quien estaba de pie en esta ventana.
    floor_memory_seconds: float = 120.0
    # El suelo se asienta donde están los tobillos cuando alguien lleva este tiempo de pie, quieto de pies (el 80 % de
    # los fotogramas a menos de `floor_settle_band` torsos de su mediana) y sin colgarse (las muñecas no más de
    # `hang_wrists_above` torsos por encima de los hombros). Sin esto, el tobillo más bajo de dos minutos dejaba «en el
    # aire» a quien da un paso atrás —al sacar la barra del rack, de frente, los pies suben en la imagen— o a quien un
    # solo fotograma le pone el tobillo un poco más abajo, y no se contaba ninguna sentadilla en dos minutos: lo vieron
    # 50 vídeos de sentadillas de frente (Mendeley kgbb3yn47p, 21-10-2026). Colgado de la barra, las muñecas quedan
    # más de un torso por encima de los hombros, y arriba de una dominada no se está quieto dos segundos.
    floor_settle_seconds: float = 2.0
    floor_settle_band: float = 0.1
    floor_settle_share: float = 0.8
    hang_wrists_above: float = 0.5
    # Colgado también se está **con las manos quietas en una barra por encima de la cabeza**, aunque los pies no se
    # vean o no se les vea despegar: las muñecas al menos `hang_wrists_above` torsos sobre los hombros (la misma cifra
    # que impide asentar el suelo colgado) y quietas —menos de `hang_wrist_still` torsos de vaivén, en x y en y—
    # durante `hang_wrist_still_seconds`. Lo pidieron las dos primeras sesiones reales (22-10-2026): en un rack bajo y
    # con la cámara en el suelo, los pies cuelgan a ras del borde de la imagen, «pies en el aire» no se cumplía nunca y
    # de 8 dominadas el detector no vio ninguna. El segundo de quietud deja fuera el salto a la barra, en el que las
    # muñecas suben con el cuerpo, y la bajada, en la que la sueltan.
    hang_wrist_still_seconds: float = 1.0
    hang_wrist_still: float = 0.1
    # Y se sueltan solo cuando el último punto de las muñecas se aleja más de esto de la mediana del último segundo:
    # el vaivén de un fotograma a otro de las muñecas en la barra, con la cámara baja, llega a 0,1 torsos, y sin
    # histéresis las manos se «soltaban» arriba de cada dominada y a mitad del colgado (la primera y la última de las
    # cuatro de la sesión de 34 s del 22-10-2026 se perdieron por eso). Una mano que suelta la barra baja medio torso o
    # más en el mismo segundo, y se mira en el acto: un fotograma de retraso ya mete la caída de los hombros en la rep.
    # El vaivén de agarrar se mide sin el 10 por ciento de cada punta, como los pies.
    hang_wrist_release: float = 0.3
    # Una sentadilla se hace con los pies plantados: si durante el ciclo de la cadera un pie se movió más de esto, en
    # torsos y en x o en y, la cadera bajó y subió andando —sacar la barra del rack y dar los pasos atrás, devolverla,
    # aterrizar al soltarse de la barra de dominadas— y el ciclo no es una rep. Lo mismo del 22-10-2026: de 33
    # «sentadillas» del detector, 8 eran eso. Un paso mueve el pie medio torso o más; el vaivén de los puntos y un
    # talón que se levanta, menos de la mitad de esto. Se mide **sin orden** —el pie de más abajo, el de más arriba, el
    # de más a la izquierda y el de más a la derecha, fotograma a fotograma—, porque de espaldas el modelo cambia
    # izquierda y derecha de un fotograma a otro y cada tobillo «se movía» una zancada; sin sus extremos (el 10 por
    # ciento de cada punta), para que un fotograma con el punto perdido no tire una rep buena; y **solo hasta que la
    # cadera vuelve a su nivel de salida**: los pasos de después —a dejar la barra, a girarse— son de después de la
    # rep, y con ellos dentro se perdían sentadillas buenas (las últimas de cada serie, en los vídeos de Mendeley). Al
    # nivel de salida la cadera no siempre vuelve —quien acaba la serie abriendo los pies se queda más bajo— y esa
    # última sentadilla se pierde; cortar antes, a la mitad de la subida (`return_fraction`), no la recuperaba (abre
    # los pies antes) y readmitía dos dips de entrar al encuadre: se queda así, y doc. 04 §9.10 lo cuenta.
    squat_feet_still: float = 0.2
    # Un tobillo a menos de esto del borde de la imagen (en fracción del ancho o del alto) no se sabe dónde está: el
    # pie sale del encuadre y el modelo pone el punto en el borde. No cuenta para la regla de los pies plantados; sin
    # tobillos que cuenten, la rep cuenta. Las dos primeras sesiones reales, con la cámara en el suelo, tenían los pies
    # ahí, y la regla tiraba las 25 sentadillas.
    frame_edge: float = 0.03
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
    # --- La técnica como medida (la C2, segunda entrega, 22-10-2026; doc. 04 §9.11): de cada rep, lo que el plano
    # frontal deja ver, y «sin medir» (null) lo demás. Ninguna de estas cifras está calibrada con una sesión real:
    # las dos primeras no traen el diámetro de los discos, así que no dan centímetros, y la tercera, con la cámara
    # a la altura de la cadera, es la que las valida.
    # `topReached` en la sentadilla: al final de la rep la cadera ha vuelto a menos de esto —en torsos, con la
    # escala del inicio de la rep— de su nivel de salida, el de pie de antes de bajar. Un bloqueo que se queda a
    # medias deja la cadera más baja; el vaivén de los puntos y la banda del reposo (`start_band`), menos de la
    # mitad.
    squat_top_band: float = 0.1
    # `topReached` en la banca y `bottomReached` en las dominadas: los brazos extendidos, cuando la distancia del
    # hombro a la muñeca es al menos esta fracción de la suma de los dos tramos (hombro–codo y codo–muñeca). Un
    # brazo recto da 1 desde cualquier punto de vista; uno doblado, menos, salvo que se doble hacia la cámara.
    arm_straight_ratio: float = 0.95
    # `topReached` en las dominadas: en el giro, la nariz por encima de la línea de las muñecas al menos esto, en
    # torsos (0: la nariz a la altura de las muñecas, que con la barbilla sobre la barra ya se cumple).
    pullup_nose_margin: float = 0.0
    # Cada instante de una rep —el inicio, el giro y el fin— se lee en la mediana de los fotogramas a esta distancia
    # del suyo (uno a cada lado: tres), para que un punto perdido en un fotograma no decida una marca ni un
    # recorrido.
    mark_frames: int = 1

    def min_amplitude(self, exercise: str) -> float:
        return {
            "SQUAT": self.squat_min_amplitude,
            "BENCH_PRESS": self.bench_min_amplitude,
            "PULL_UP": self.pullup_min_amplitude,
        }[exercise]


DETECTOR = DetectorSettings()


# --------------------------------------------------------------------------------- el lector de los discos (capa C2a)
#
# La carga por el grosor de los discos (contrato de la C2a, §4): con la barra quieta en los soportes, el ancho del canto
# de cada pila, con el diámetro común de los discos como regla. Todas las cifras son 🟦 —ningún vídeo real las ha
# medido— y van en el `thresholdsHash` (`thresholds_hash`), como las del detector. Su porqué, en el contrato (§10.2).

# El nombre corto del lector en el id del analizador: `…+rtmpose-<modelo>+discos-grosor1`.
DISC_READER_TAG = "discos-grosor1"
# El `method` de los `load` que salen de él (protocol.md §3.4): la tableta lo distingue de la lectura por color.
THICKNESS_METHOD = "thickness_v1"


@dataclass(frozen=True)
class DiscReaderSettings:
    """Las cifras del lector de los discos (`fuerza/detector/discs/`), todas 🟦. Las distancias en `_h` van en alturas
    de disco (H, el diámetro en píxeles); las de `_shoulders`, en anchos de hombros (A); las de `_mm`, en milímetros."""

    enabled: bool = True
    focal_px: float = 690.0  # ~76° en horizontal de pie; el comentario de min_torso_px implica ~1.750: lo decide el primer vídeo
    collar_gap_mm: float = 1310.0  # L: entre las caras interiores de los collarines de una barra olímpica de 20 kg
    shoulder_mm: float = 360.0  # entre los dos puntos de hombro de COCO: la escala antes de medir ninguna pila
    height_search: tuple[float, float] = (0.5, 2.0)  # H buscada, en veces H_esp (la escala del cuerpo es mala)
    grip_wrist_span_shoulders: tuple[float, float] = (0.8, 4.0)
    grip_still_seconds: float = 0.5
    grip_still_shoulders: float = 0.05
    line_max_tilt_deg: float = 15.0
    search_out_shoulders: float = 2.5
    stack_score_ratio: float = 4.0
    stack_min_px: float = 4.0
    pair_height_match: float = 0.06
    pair_center_tolerance_h: float = 0.15
    sleeve_mm: float = 50.0
    sleeve_len_mm: float = 400.0
    sleeve_coverage: float = 0.6
    sleeve_shaft_ratio: tuple[float, float] = (1.4, 2.2)
    sleeve_stack_match: tuple[float, float] = (0.75, 1.25)
    sleeve_height_tolerance: float = 0.15
    max_zones: int = 3
    max_candidates: int = 2
    candidate_max_seconds: float = 120.0
    confirm_release_seconds: float = 0.5
    lift_min_h: float = 0.04
    lift_max_drop_h: float = 0.02
    lift_height_change: float = 0.02
    lift_window_seconds: float = 0.6
    camera_patch_px: int = 128
    camera_patches: int = 2
    camera_peak_min: float = 0.3
    camera_agree_px: float = 1.0
    camera_unknown_max_seconds: float = 1.0
    camera_shift_max_px: float = 2.0
    still_step_px: float = 1.0
    still_max_px: float = 0.5
    lost_frames: int = 2
    touch_inner_h: float = 0.15
    touch_outer_h: float = 0.6
    touch_vertical_h: float = 0.4
    touch_min_frames: int = 3
    box_touch_seconds: float = 1.0
    box_touch_gap_frames: int = 2
    coverage_min: float = 0.8
    away_max_seconds: float = 90.0
    min_still_seconds: float = 1.0
    reemit_seconds: float = 2.0
    reemit_confidence_delta: float = 0.02
    window_max_seconds: float = 20.0
    final_min_still_seconds: float = 0.5
    band_u: tuple[float, float] = (0.40, 0.90)
    row_trim: float = 0.20
    rows_per_block: int = 4
    profile_step_mm: float = 0.5
    step_window_px: float = 2.0
    fold_snr_min: float = 5.0
    rim_ratio: tuple[float, float] = (0.6, 1.4)
    profile_noise_floor_gray: float = 0.8
    sigma_short_mm: float = 3.0
    mean_gap_mm: float = 0.5
    sigma_delta_mm: float = 3.0
    sigma_tau_mm: float = 1.5
    sigma_gap_mm: float = 1.0
    sigma_scale: float = 0.015
    uncalibrated_sigma_factor: float = 2.0
    joints_visible_prior: float = 0.3
    groove_sigma_mm: float = 2.0
    groove_amp_gray: float = 10.0
    asymmetric_prior: float = 0.02
    empty_other_likelihood: float = 1e-3
    stack_empty_likelihood: float = 1e-6
    empty_confidence_cap: float = 0.80  # los dos lados vacío afirmado, con la escala de la manga (§4.6)
    alternative_min_probability: float = 0.01
    max_configs_per_side: int = 1000
    diameter_spread_mm: float = 5.0
    same_state: float = 0.9999
    same_across: float = 0.99
    same_unsure: float = 0.40
    same_changed: float = 0.02
    change_tolerance_mm: float = 4.0
    change_sigmas: float = 3.0
    change_big_mm: float = 10.0
    profile_correlation_min: float = 0.9
    # --- Añadidas al escribir el lector (no estaban en el contrato de la C2a, §4.9): cifras que el código necesita y
    # que, como las demás, van en el `thresholdsHash`. Su porqué, junto a donde se usan.
    gross_error_probability: float = 0.05  # configs: un ancho medido que es basura (el arco o un poste por pliegue)
    # Las del texto del contrato (§4.3–§4.5) que su §4.9 no recogía:
    keypoint_min_score: float = 0.3  # las muñecas y los hombros cuentan con esta confianza
    stack_run_height: float = 0.03  # una pila: columnas con h coherente a ±3 %…
    stack_run_center_px: float = 2.0  # …y el eje a ±2 px
    sleeve_run_height: float = 0.10  # una manga: ±10 %…
    sleeve_run_center_px: float = 2.0  # …y ±2 px
    shaft_hand_shoulders: float = 0.3  # el eje entre las manos, fuera de ±0,3·A de cada muñeca
    edge_noise_ratio: float = 4.0  # un borde aparece si su pico pasa de esto por el ruido
    edge_track_px: float = 3.0  # el seguimiento de los bordes de arriba y abajo, a ±3 px del anterior
    outer_track_px: float = 4.0  # el del extremo exterior, a ±4 px
    place_tolerance_h: float = 0.2  # un lado está en su sitio si sus bordes no saltan más de 0,2·H
    outer_window_px: float = 3.0  # la medida del extremo exterior por fila, a ±3 px del seguimiento
    profile_margin_mm: float = 20.0  # el perfil, de −20 mm a W_max + E_max + 20 mm
    # Las que puso el código del lector, con su porqué donde se usan:
    search_coarse_px: float = 2.0  # locate: la rejilla gruesa de (h, t0)
    search_fine_height_px: tuple[float, float] = (4.0, 0.5)  # la fina de h: ±4 px en pasos de 0,5
    search_fine_center_px: tuple[float, float] = (4.0, 1.0)  # la de t0: ±4 px en pasos de 1
    shaft_search_h: tuple[float, float] = (0.01, 0.06)  # la semialtura del eje que se busca, en H_esp
    run_height_floor_px: float = 0.75  # una racha no pide menos que esto de coherencia en h (mangas de 5 px)
    sleeve_step_columns: int = 6  # el escalón del collarín: alguna de estas columnas de dentro no es la manga
    sleeve_gap_columns: int = 3  # columnas seguidas que no casan y no cortan una manga
    outer_reach_h: float = 0.35  # el extremo exterior de las bandas, hasta esto fuera del final de la racha
    edge_window_h: float = 0.08  # measure: los bordes de arriba y abajo por columna, a esto de lo seguido
    fallback_diameter_mm: float = 450.0  # sin diámetro: el de un disco olímpico, para buscar y comparar
    arc_alignment_q: float = 0.15  # el arco lejano, en la misma q en las dos mitades de la banda
    run_width_tolerance: tuple[float, float] = (15.0, 0.3)  # el pliegue, a esto del ancho de la racha (mm, fracción)
    # Las que puso la revisión del lector:
    outer_sigma_short_px: float = 0.15  # measure: el σ del extremo exterior con menos de tres segundos, sin navaja


DISC_READER = DiscReaderSettings()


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
# espera el ack final 10 s (G803). Si no acaba, el `progress` final dice hasta dónde llegó, no el final del vídeo.
STOP_DRAIN_SECONDS = 5.0


def thresholds_hash(
    settings: DetectorSettings = DETECTOR,
    models: tuple[ModelSpec, ...] = MODELS,
    discs: DiscReaderSettings = DISC_READER,
) -> str:
    """El `thresholdsHash` del analizador: el SHA-256 de las cifras del detector, las del lector de los discos (capa
    C2a) y los SHA-256 de los modelos, en un JSON canónico (claves ordenadas, compacto). Cambiar una cifra o un modelo
    lo cambia."""
    canonical = {
        "detector": asdict(settings),
        "discs": asdict(discs),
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
