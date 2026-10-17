"""La configuración del servicio, en un solo sitio (contrato §5).

Las cifras marcadas 🟦 son hipótesis de esta capa, no medidas: se corrigen con las primeras sesiones reales.
"""

from __future__ import annotations

import time
from collections.abc import Callable, Mapping
from dataclasses import dataclass, field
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
