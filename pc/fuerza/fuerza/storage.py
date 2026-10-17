"""Dónde guarda el servicio lo que recibe (contrato §5.4).

    <carpeta de datos>/
        token.txt                    el token (auth.py)
        servicio.log                 el registro del propio servicio (__main__.py)
        sessions/<id>/live-1.lfz     lo que llegó por la primera conexión del directo; live-2.lfz, la segunda…
        sessions/<id>/upload.lfz     la grabación entera subida después
        sessions/<id>/log.jsonl      una línea JSON por evento de esa sesión

La carpeta de datos es `%LOCALAPPDATA%\\LectioFuerza\\datos` en Windows, `~/.local/share/lectio-fuerza` en Linux (el
CI), o la de `LECTIO_FUERZA_HOME`. Nunca la del repositorio: el código se instala aparte (`instalar.ps1`) y los
vídeos del usuario no entran en git. El modo de prueba (`replay.py`) tiene la suya, con su propio token:
`%LOCALAPPDATA%\\LectioFuerza\\replay`, `~/.local/share/lectio-fuerza-replay` o la de `LECTIO_FUERZA_REPLAY_HOME`;
**nunca** la de `LECTIO_FUERZA_HOME`, para que no pueda guardar entre los datos de verdad ni usar su token.

En esta capa no se borra nada: las grabaciones las quitará la capa E cuando el registro sea definitivo.
"""

from __future__ import annotations

import datetime as dt
import json
import logging
import os
import re
from collections.abc import Mapping
from pathlib import Path
from typing import BinaryIO

ENV_HOME = "LECTIO_FUERZA_HOME"
# La del modo de prueba, aparte: con una sola variable, quien la pusiera para sus datos de verdad (README §7)
# arrancaría el modo de prueba con su carpeta y su token.
ENV_REPLAY_HOME = "LECTIO_FUERZA_REPLAY_HOME"
SESSIONS_DIR = "sessions"
UPLOAD_FILE = "upload.lfz"
LOG_FILE = "log.jsonl"
SESSION_ID = re.compile(r"[A-Za-z0-9_-]{1,64}")
LIVE_FILE = re.compile(r"live-([0-9]+)\.lfz")

logger = logging.getLogger("fuerza.storage")


def default_home(
    env: Mapping[str, str] | None = None,
    windows: bool | None = None,
    user_home: Path | None = None,
    *,
    replay: bool = False,
) -> Path:
    """La carpeta de datos; con `replay`, la del modo de prueba, que no se mezcla con la de verdad: cada una con su
    variable, y el modo de prueba no mira nunca la de los datos de verdad.

    `env`, `windows` y `user_home` solo existen para probar las dos ramas en cualquier sistema.
    """
    env = os.environ if env is None else env
    windows = (os.name == "nt") if windows is None else windows
    user_home = Path.home() if user_home is None else user_home
    variable = ENV_REPLAY_HOME if replay else ENV_HOME
    if env.get(variable):
        return Path(env[variable]).expanduser()
    if windows:
        local = env.get("LOCALAPPDATA")
        base = Path(local) if local else user_home / "AppData" / "Local"
        return base / "LectioFuerza" / ("replay" if replay else "datos")
    return user_home / ".local" / "share" / ("lectio-fuerza-replay" if replay else "lectio-fuerza")


def is_valid_session_id(value: str) -> bool:
    """`[A-Za-z0-9_-]{1,64}` (`protocol.md` §2.1). Con eso no hay `..`, barras ni nada que salga de su carpeta."""
    return SESSION_ID.fullmatch(value) is not None


def utc_now() -> str:
    """La hora de pared, para el registro: aquí no se mide nada con ella (regla 4 de la app, que no aplica)."""
    return dt.datetime.now(dt.UTC).isoformat(timespec="milliseconds").replace("+00:00", "Z")


class Storage:
    def __init__(self, home: Path) -> None:
        self.home = home
        self.sessions = home / SESSIONS_DIR

    @staticmethod
    def key(session_id: str) -> str:
        """La clave de una sesión en memoria (cerrojos, conexiones vivas).

        El protocolo distingue mayúsculas y el disco de Windows no: `ABC` y `abc` son la misma carpeta, así que en
        Windows tienen que ser también el mismo cerrojo y la misma conexión viva. En Linux, `normcase` no cambia nada.
        """
        return os.path.normcase(session_id)

    def session_dir(self, session_id: str) -> Path:
        if not is_valid_session_id(session_id):
            # Las rutas ya lo comprueban (400); esto es la red de seguridad de quien llame desde otro sitio.
            raise ValueError(f"id de sesión no válido: {session_id!r}")
        return self.sessions / session_id

    def ensure_session_dir(self, session_id: str) -> Path:
        path = self.session_dir(session_id)
        path.mkdir(parents=True, exist_ok=True)
        return path

    def create_live_file(self, session_id: str) -> tuple[str, BinaryIO]:
        """Un `live-<k>.lfz` nuevo, con `k` el siguiente al mayor que haya: la numeración sigue tras reiniciar.

        Se abre en modo exclusivo (`xb`): si otro fichero con ese nombre aparece entre mirar y crear, se prueba el
        siguiente, y nunca se escribe encima de lo que ya llegó.
        """
        directory = self.ensure_session_dir(session_id)
        used = [int(m.group(1)) for p in directory.iterdir() if (m := LIVE_FILE.fullmatch(p.name))]
        index = max(used, default=0) + 1
        while True:
            name = f"live-{index}.lfz"
            try:
                # Sin `with`: el fichero vive lo que la conexión del directo, que es quien lo cierra.
                return name, open(directory / name, "xb")
            except FileExistsError:
                index += 1

    def upload_path(self, session_id: str) -> Path:
        return self.session_dir(session_id) / UPLOAD_FILE

    def upload_size(self, session_id: str) -> int:
        """Lo que hay subido; 0 si nada. No crea la carpeta: preguntar no deja rastro."""
        try:
            return self.upload_path(session_id).stat().st_size
        except FileNotFoundError:
            return 0

    def log(self, session_id: str, event: str, **fields: object) -> None:
        """Añade una línea a `log.jsonl` de la sesión. Nunca lanza: un registro que no se escribe no para nada.

        Se abre y se cierra en cada línea porque los eventos son pocos (conexiones, cabeceras, huecos, trozos de
        64 MiB) y así el fichero se puede leer o copiar con el servicio en marcha.
        """
        line = json.dumps({"at": utc_now(), "event": event, **fields}, ensure_ascii=False)
        try:
            directory = self.ensure_session_dir(session_id)
            with open(directory / LOG_FILE, "a", encoding="utf-8", newline="\n") as file:
                file.write(line + "\n")
        except (OSError, ValueError) as exc:
            logger.warning("no se pudo escribir el registro de la sesión %s: %s (%s)", session_id, exc, line)
