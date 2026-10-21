"""Dónde guarda el servicio lo que recibe (contrato §5.4) y los clips que corta (capa E, G822).

    <carpeta de datos>/
        token.txt                    el token (auth.py)
        servicio.log                 el registro del propio servicio (__main__.py)
        sessions/<id>/live-1.lfz     lo que llegó por la primera conexión del directo; live-2.lfz, la segunda…
        sessions/<id>/upload.lfz     la grabación entera subida después
        sessions/<id>/upload.ok      que upload.lfz es la grabación entera: su `complete` cuadró (tamaño y SHA-256)
        sessions/<id>/analysis.jsonl los eventos del detector sobre upload.lfz (la pasada del fichero, capa C1)
        sessions/<id>/analysis.ok    que analysis.jsonl está entero, de qué subida y con qué analizador
        sessions/<id>/log.jsonl      una línea JSON por evento de esa sesión
        clips/<id>/<AAAAMMDD>_<HHMMSS>-serie-<NN>.mp4   el clip de cada serie (clips.py)

La carpeta de datos es `%LOCALAPPDATA%\\LectioFuerza\\datos` en Windows, `~/.local/share/lectio-fuerza` en Linux (el
CI), o la de `LECTIO_FUERZA_HOME`. Nunca la del repositorio: el código se instala aparte (`instalar.ps1`) y los
vídeos del usuario no entran en git. El modo de prueba (`replay.py`) tiene la suya, con su propio token:
`%LOCALAPPDATA%\\LectioFuerza\\replay`, `~/.local/share/lectio-fuerza-replay` o la de `LECTIO_FUERZA_REPLAY_HOME`;
**nunca** la de `LECTIO_FUERZA_HOME`, para que no pueda guardar entre los datos de verdad ni usar su token.

Lo único que se borra es la grabación de una sesión —sus `live-<k>.lfz`, `upload.lfz` y `upload.ok`, y su análisis—,
y solo cuando la tableta lo pide (`DELETE …/recording`, `protocol.md` §2.4), que es cuando el registro es definitivo y
ya tiene todos sus clips. Los clips y `log.jsonl` no se borran nunca desde la tableta. El análisis se borra además
cuando empieza otra subida de la sesión, que lo deja sin valor (`detector/filepass.py`).
"""

from __future__ import annotations

import datetime as dt
import json
import logging
import os
import re
import time
from collections.abc import Callable, Mapping
from pathlib import Path
from typing import BinaryIO, NamedTuple, TypeVar

ENV_HOME = "LECTIO_FUERZA_HOME"
# La del modo de prueba, aparte: con una sola variable, quien la pusiera para sus datos de verdad (README §7)
# arrancaría el modo de prueba con su carpeta y su token.
ENV_REPLAY_HOME = "LECTIO_FUERZA_REPLAY_HOME"
SESSIONS_DIR = "sessions"
CLIPS_DIR = "clips"
UPLOAD_FILE = "upload.lfz"
UPLOAD_OK_FILE = "upload.ok"
ANALYSIS_FILE = "analysis.jsonl"
ANALYSIS_OK_FILE = "analysis.ok"
LOG_FILE = "log.jsonl"
SESSION_ID = re.compile(r"[A-Za-z0-9_-]{1,64}")
LIVE_FILE = re.compile(r"live-([0-9]+)\.lfz")
# El nombre de un clip (protocol.md §2.4). [0-9] y no \d, que en Python acepta también los dígitos de otros alfabetos.
# El grupo es el número de la serie (`NN`): con él se encuentra el clip ya cortado de una serie sin saber la fecha.
CLIP_NAME = re.compile(r"[0-9]{8}_[0-9]{6}-serie-([0-9]{2,})\.mp4")
# Un SHA-256 como lo escribe hashlib, en minúscula (protocol.md, convenciones).
SHA256_DIGEST = re.compile(r"[0-9a-f]{64}")

logger = logging.getLogger("fuerza.storage")


class VerifiedUpload(NamedTuple):
    """`upload.lfz` cuando su `complete` cuadró: dónde está y el SHA-256 que cuadró, el del fichero de la tableta."""

    path: Path
    sha256: str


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
        self.clips = home / CLIPS_DIR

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

    # ------------------------------------------------------------------------- upload.ok

    def upload_ok_path(self, session_id: str) -> Path:
        return self.session_dir(session_id) / UPLOAD_OK_FILE

    def mark_upload_ok(self, session_id: str, size: int, sha256: str) -> None:
        """Apunta que `upload.lfz` es la grabación entera: su `complete` cuadró (`protocol.md` §2.3). Va al disco de
        verdad antes del 200, porque desde ahí los clips salen de `upload.lfz`; y después de `upload.lfz`, que
        `complete` lleva al disco antes de compararlo: la marca no puede llegar sin lo que certifica. No hace falta
        escribirla aparte y renombrarla: una a medias no es un JSON con los dos campos, y no se lee como buena."""
        data = json.dumps({"bytes": size, "sha256": sha256}, separators=(",", ":")).encode("ascii")
        with open(self.ensure_session_dir(session_id) / UPLOAD_OK_FILE, "wb") as file:
            file.write(data)
            file.flush()
            os.fsync(file.fileno())

    def clear_upload_ok(self, session_id: str) -> None:
        """`upload.lfz` va a cambiar, o no cuadró: deja de contar como la grabación entera."""
        self.upload_ok_path(session_id).unlink(missing_ok=True)

    def clear_analysis(self, session_id: str) -> None:
        """El análisis de `upload.lfz` ya no vale: otra subida empieza encima. `analysis.ok` primero: sin él, lo que
        quede no se lee como un análisis."""
        for path in self.analysis_files(session_id):
            path.unlink(missing_ok=True)

    def analysis_files(self, session_id: str) -> list[Path]:
        """El análisis de la sesión que hay en el disco, en el orden en que se borra: `analysis.ok` primero."""
        directory = self.session_dir(session_id)
        return [path for path in (directory / ANALYSIS_OK_FILE, directory / ANALYSIS_FILE) if path.is_file()]

    def verified_upload(self, session_id: str) -> VerifiedUpload | None:
        """`upload.lfz` si su `complete` cuadró y no ha cambiado de tamaño desde entonces, con el SHA-256 que cuadró;
        si no, None.

        El SHA-256 no se vuelve a calcular aquí: leer gigas otra vez es justo lo que no se quiere al cortar (clips.py),
        y mientras `upload.ok` exista nada ha escrito en `upload.lfz` (lo quitan el `PUT` y el `complete` que no
        cuadra, con el cerrojo de la sesión). El corte lo recalcula en un solo caso, y para eso lo devuelve: cuando el
        lector se para en un registro malo con un clip a medio cortar.
        """
        try:
            mark = json.loads(self.upload_ok_path(session_id).read_bytes())
            size = self.upload_path(session_id).stat().st_size
        except (FileNotFoundError, ValueError):
            return None
        if not isinstance(mark, dict) or type(mark.get("bytes")) is not int or mark["bytes"] != size:
            return None
        digest = mark.get("sha256")
        if not isinstance(digest, str) or SHA256_DIGEST.fullmatch(digest) is None:
            return None
        return VerifiedUpload(self.upload_path(session_id), digest)

    # ------------------------------------------------------------------------- la grabación entera y los clips

    def live_files(self, session_id: str) -> list[Path]:
        """Los `live-<k>.lfz` de la sesión, por orden de `k`; ninguno si no hay carpeta."""
        try:
            entries = list(self.session_dir(session_id).iterdir())
        except FileNotFoundError:
            return []
        found = [(int(m.group(1)), path) for path in entries if (m := LIVE_FILE.fullmatch(path.name))]
        return [path for _, path in sorted(found) if path.is_file()]

    def recording_files(self, session_id: str) -> list[Path]:
        """La grabación de la sesión en el orden en que se borra (`DELETE …/recording`): su análisis primero, que sin
        la grabación no es de nada; `upload.ok` —sin él, `upload.lfz` ya no cuenta como entera, aunque borrar lo demás
        falle—, `upload.lfz` y los `live-<k>.lfz`. Ni los clips ni `log.jsonl`."""
        directory = self.session_dir(session_id)
        files = [path for path in (directory / UPLOAD_OK_FILE, directory / UPLOAD_FILE) if path.is_file()]
        return self.analysis_files(session_id) + files + self.live_files(session_id)

    def session_ids(self) -> list[str]:
        """Las sesiones que tienen carpeta, por orden de nombre."""
        try:
            entries = sorted(self.sessions.iterdir())
        except FileNotFoundError:
            return []
        return [entry.name for entry in entries if entry.is_dir() and is_valid_session_id(entry.name)]

    def clips_dir(self, session_id: str) -> Path:
        if not is_valid_session_id(session_id):
            raise ValueError(f"id de sesión no válido: {session_id!r}")
        return self.clips / session_id

    def clip_path(self, session_id: str, name: str) -> Path | None:
        """El fichero de un clip por su nombre; None si el nombre no es el de un clip o no queda dentro de
        `clips/<id>/`. Con el patrón ya no puede salir de ahí; lo segundo es la red de seguridad."""
        if CLIP_NAME.fullmatch(name) is None:
            return None
        base = self.clips_dir(session_id).resolve()
        path = (base / name).resolve()
        return path if path.parent == base else None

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


_T = TypeVar("_T")

# Cuántas veces y cada cuánto se reintenta un fichero que Windows tiene ocupado 🟦: un lector y un `os.replace` sobre el
# mismo nombre chocan durante unos milisegundos (`PermissionError`, violación de uso compartido), y medio segundo en
# total los cubre con mucho margen sin que nadie espere de más.
SHARING_RETRIES = 10
SHARING_RETRY_SECONDS = 0.05


def retry_sharing(action: Callable[[], _T]) -> _T:
    """`action`, reintentada si Windows dice que el fichero está ocupado por otro (`PermissionError`): pasa al leer un
    fichero en el instante en que otro hilo lo sustituye con `os.replace`, y al sustituirlo mientras alguien lo lee.
    Fuera de Windows no pasa. Si sigue ocupado tras los reintentos, el error sale tal cual."""
    for attempt in range(SHARING_RETRIES):
        try:
            return action()
        except PermissionError:
            if os.name != "nt" or attempt == SHARING_RETRIES - 1:
                raise
            time.sleep(SHARING_RETRY_SECONDS)
    raise AssertionError("inalcanzable")


def write_atomically(path: Path, data: bytes) -> None:
    """Escribe `path` entero o nada, como los clips: `<nombre>.part`, `fsync`, `os.replace`, y el nombre nuevo también
    al disco (en Windows, el `fsync` del fichero ya con su nombre vacía el registro de NTFS; en los demás, la
    carpeta)."""
    part = path.with_name(path.name + ".part")
    try:
        with open(part, "wb") as file:
            file.write(data)
            file.flush()
            os.fsync(file.fileno())
        retry_sharing(lambda: os.replace(part, path))
    finally:
        part.unlink(missing_ok=True)

    def sync() -> None:
        with open(path, "r+b") as file:
            os.fsync(file.fileno())

    retry_sharing(sync)
    if os.name != "nt":
        folder = os.open(path.parent, os.O_RDONLY)
        try:
            os.fsync(folder)
        finally:
            os.close(folder)
