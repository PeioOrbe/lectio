"""`python -m fuerza serve`, `python -m fuerza token` (contrato §5.5 y §5.7) y `python -m fuerza models` (capa C1).

`serve` arranca el servicio; la primera vez crea el token y lo enseña en la consola. Con el acceso directo de Inicio
corre con `pythonw.exe`, que no tiene consola: entonces `print` no hace nada y lo que pasa queda en `servicio.log`
de la carpeta de datos. El token **no** va a ese registro: está en `token.txt` y lo enseña `token`.

`serve --replay guion.jsonl` es el modo de prueba (`replay.py`; contrato de la capa D, §2): solo en 127.0.0.1, en el
11436 si no se dice otro puerto, con su carpeta de datos y su token, que enseña `token --replay`. El guion se
comprueba antes de nada: si no vale, no arranca (código 2) y dice la línea.

`serve` sin `--replay` carga al arrancar el detector (`detector/`): los modelos fijados de la carpeta de los modelos, en
la gráfica. Si no puede —faltan los modelos o las dependencias, o no hay gráfica—, arranca igual, **no analiza** y lo
dice en la consola y en `servicio.log`; el `hello` es el mismo. `models` baja esos modelos una vez (lo llama
`instalar.ps1`), y `models --check` dice, como `serve` al arrancar, si este PC analizará y si no, por qué.

`discs fichero.lfz` (capa C2a, contrato §4.10) es una herramienta para calibrar en la C2: pasa la grabación por la
tubería de siempre, con RTMPose (en la CPU si no hay gráfica), y escribe **por la salida estándar** una línea JSON por
cada lectura de los discos, con lo de dentro —la altura y el ancho de cada pila, su σ, la SNR del pliegue y del arco,
la evidencia de las juntas, las cinco configuraciones más probables— y el `load` que salió. **No guarda nada.**
"""

from __future__ import annotations

import argparse
import contextlib
import json
import logging
import logging.handlers
import sys
from pathlib import Path

from aiohttp import web

from . import PROTOCOL, __version__
from .auth import load_or_create_token, token_path
from .config import DEFAULT_HOST, DEFAULT_PORT, ENV_MODELS, REPLAY_HOST, REPLAY_PORT, load_config, models_dir
from .detector import Detector, DetectorUnavailable, load_detector
from .detector.models import ModelsError, check_models, ensure_models
from .netcheck import ENV_ALLOW
from .replay import Script, ScriptError
from .server import create_app
from .storage import ENV_HOME, ENV_REPLAY_HOME, default_home

SERVICE_LOG = "servicio.log"
# Lo que ve el emulador en el propio PC: su 10.0.2.2 es el 127.0.0.1 de aquí.
EMULATOR_HOST = "10.0.2.2"


def main(argv: list[str] | None = None) -> int:
    _tolerant_console()
    parser = argparse.ArgumentParser(
        prog="python -m fuerza",
        description="El servicio de la fuerza de Lectio: recibe y guarda lo que manda la tableta.",
    )
    parser.add_argument("--version", action="version", version=f"lectio-fuerza {__version__}")
    commands = parser.add_subparsers(dest="command", required=True, metavar="{serve,token,models,discs}")
    serve = commands.add_parser("serve", help="arranca el servicio")
    serve.add_argument("--host", help=f"dónde escucha (por defecto, {DEFAULT_HOST}; con --replay, solo {REPLAY_HOST})")
    serve.add_argument("--port", type=int, help=f"el puerto (por defecto, {DEFAULT_PORT}; con --replay, {REPLAY_PORT})")
    serve.add_argument(
        "--replay",
        type=Path,
        metavar="GUION",
        help="modo de prueba: en cada sesión manda a la tableta los eventos de GUION, sin mirar el vídeo",
    )
    token = commands.add_parser("token", help="enseña el token que hay que escribir en la tableta")
    token.add_argument("--replay", action="store_true", help="el del modo de prueba")
    models = commands.add_parser("models", help="baja los modelos del detector (una vez) y los comprueba")
    models.add_argument(
        "--dir", type=Path, help=f"dónde (por defecto, la carpeta modelos del .venv, o la de {ENV_MODELS})"
    )
    models.add_argument(
        "--check", action="store_true", help="no baja nada: dice si este PC analizará, y si no, por qué"
    )
    discs = commands.add_parser(
        "discs", help="pasa una grabación por la tubería y escribe lo que leyó de los discos (para calibrar)"
    )
    discs.add_argument("file", type=Path, metavar="FICHERO.lfz", help="una grabación LFZ1 (upload.lfz o live-1.lfz)")
    args = parser.parse_args(argv)
    if args.command == "token":
        return _token(args.replay)
    if args.command == "models":
        return _models(args.dir or models_dir(), args.check)
    if args.command == "discs":
        return _discs(args.file)
    if args.replay is None:
        host = DEFAULT_HOST if args.host is None else args.host
        return _serve(host, DEFAULT_PORT if args.port is None else args.port)
    if args.host is not None:
        serve.error(f"con --replay escucha solo en {REPLAY_HOST}: sobra --host")
    return _serve(REPLAY_HOST, REPLAY_PORT if args.port is None else args.port, args.replay)


def _token(replay: bool = False) -> int:
    home = default_home(replay=replay)
    token, created = load_or_create_token(home)
    print(token)  # solo el token en la salida, para poder copiarlo o usarlo en un script
    if created:
        print(f"(Es nuevo: lo acabo de crear en {token_path(home)}.)", file=sys.stderr)
    return 0


def _models(directory: Path, check: bool) -> int:
    """Baja los modelos que falten (o solo comprueba, con `check`, cargándolos como `serve`). 0 si quedan bien."""
    if not check:
        try:
            ensure_models(directory)
        except (ModelsError, OSError) as exc:
            print(f"No se han bajado los modelos: {exc}", file=sys.stderr)
            return 1
        print(f"Modelos del detector, listos en {directory}")
        return 0
    try:
        detector = load_detector(directory)
    except DetectorUnavailable as exc:
        print(f"Este PC NO ANALIZARÁ: {exc}")
        return 1
    print(f"Este PC analizará con la gráfica: {detector.id} (umbrales {detector.thresholds_hash[:12]}…)")
    return 0


def _discs(path: Path) -> int:
    """La herramienta de la C2 (contrato de la C2a, §4.10): una línea JSON por lectura de los discos, por la salida
    estándar, y nada en disco. 0 si recorrió la grabación entera."""
    from .config import DETECTOR, DISC_READER
    from .detector.pipeline import Pipeline
    from .detector.pose import RtmPoseBackend
    from .records import HeaderError, Lfz1Reader

    directory = models_dir()
    try:
        check_models(directory)
        backend = RtmPoseBackend(directory, allow_cpu=True)
    except (ModelsError, DetectorUnavailable) as exc:
        print(f"No puedo analizar: {exc}", file=sys.stderr)
        return 1

    def print_line(item: dict[str, object]) -> None:
        print(json.dumps(item, ensure_ascii=False, default=float), flush=True)

    try:
        with open(path, "rb") as stream:
            try:
                reader = Lfz1Reader(stream)
            except HeaderError as exc:
                print(f"{path}: la cabecera no vale: {exc}", file=sys.stderr)
                return 2
            header = reader.header
            if header.discs is None or header.bar_weight_kg is None:
                print(f"{path}: la cabecera no trae la barra y los discos de la sesión: no hay qué leer",
                      file=sys.stderr)
                return 2
            pipeline = Pipeline(header, backend, DETECTOR, DISC_READER, debug=print_line)
            for record in reader:
                pipeline.feed(record.kind, record.pts_micros, record.payload)
            pipeline.finish()
    except OSError as exc:
        print(f"{path}: no se puede leer: {exc.strerror or exc}", file=sys.stderr)
        return 1
    return 0


def _serve(host: str, port: int, script_path: Path | None = None) -> int:
    script: Script | None = None
    if script_path is not None:
        # Antes de crear nada: un guion que no vale no deja ni carpeta ni token.
        try:
            script = Script.load(script_path)
        except ScriptError as exc:
            print(f"No arranco: el guion no vale. {script_path}: {exc}", file=sys.stderr)
            return 2
    try:
        config, created = load_config(host, port, replay=script is not None)
    except ValueError as exc:
        print(f"No arranco: {exc}", file=sys.stderr)
        return 2
    except OSError as exc:
        variable = ENV_HOME if script is None else ENV_REPLAY_HOME
        print(f"No arranco: no puedo usar la carpeta de datos ({exc}). Cámbiala con {variable}.", file=sys.stderr)
        return 1
    _setup_logging(config.home)
    log = logging.getLogger("fuerza")
    networks = ", ".join(str(network) for network in config.networks)
    log.info("lectio-fuerza %s, protocolo %s, en %s:%s; datos en %s; redes: %s",
             __version__, PROTOCOL, config.host, config.port, config.home, networks)
    token_command = "python -m fuerza token"
    if script is not None:
        token_command += " --replay"
        log.warning("MODO DE PRUEBA: reproduce el guion %s (%s eventos, analizador %s); nada de lo que mande es "
                    "una medida", script.name, len(script.events), script.analyzer_id)

    print(f"Lectio, servicio de la fuerza {__version__} (protocolo {PROTOCOL})")
    if script is not None:
        print(f"MODO DE PRUEBA: en cada sesión manda los {len(script.events)} eventos del guion {script.name}")
        print("como si los detectara. No mira el vídeo, solo su reloj: nada de lo que mande es una medida.")
    print(f"Escucha en {config.host}:{config.port}. Para pararlo, Ctrl+C.")
    if script is not None:
        print(f"Desde el emulador: http://{EMULATOR_HOST}:{config.port}")
    print(f"Guarda en {config.home}")
    print(f"Redes admitidas: {networks} (más, con {ENV_ALLOW})")
    detector = _detector(log) if script is None else None
    if created:
        print()
        print(f"TOKEN NUEVO: {config.token}")
        print(f"Escríbelo en la tableta, en Fuerza > El PC. Para volver a verlo: {token_command}")
        print()
        log.info("token nuevo creado en %s", token_path(config.home))
    else:
        print(f"Token: el de {token_path(config.home)} ({token_command} lo enseña)")

    try:
        web.run_app(create_app(config, script, detector), host=config.host, port=config.port, print=None)
    except OSError as exc:
        log.error("no se pudo escuchar en %s:%s: %s", config.host, config.port, exc)
        print(f"No puedo escuchar en {config.host}:{config.port}: {exc}", file=sys.stderr)
        print("¿Hay otro servicio de Lectio arrancado? Míralo en el Administrador de tareas (pythonw.exe).",
              file=sys.stderr)
        return 1
    log.info("servicio parado")
    return 0


def _detector(log: logging.Logger) -> Detector | None:
    """El detector, si este PC puede analizar; si no, None, y lo dice en la consola y en el registro (contrato de la C1,
    §2): el servicio graba, guarda y corta clips igual."""
    directory = models_dir()
    try:
        detector = load_detector(directory)
    except DetectorUnavailable as exc:
        log.warning("NO ANALIZA: %s", exc)
        print(f"NO ANALIZA: {exc}")
        print("Graba, guarda y corta clips igual; la tableta deja sus sesiones provisionales.")
        return None
    log.info("analiza con la gráfica: %s, umbrales %s, modelos en %s", detector.id, detector.thresholds_hash, directory)
    print(f"Analiza con la gráfica: {detector.id} (umbrales {detector.thresholds_hash[:12]}…)")
    return detector


def _setup_logging(home: Path) -> None:
    """`servicio.log` en la carpeta de datos (cuatro de 1 MB como mucho) y, si hay consola, también la consola."""
    handlers: list[logging.Handler] = [
        logging.handlers.RotatingFileHandler(
            home / SERVICE_LOG, maxBytes=1_000_000, backupCount=3, encoding="utf-8"
        )
    ]
    if sys.stderr is not None:
        handlers.append(logging.StreamHandler(sys.stderr))
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s %(levelname)s %(name)s: %(message)s",
        handlers=handlers,
        force=True,
    )


def _tolerant_console() -> None:
    """Que una tilde no tumbe el servicio: con la salida redirigida, Windows escribe en cp1252."""
    for stream in (sys.stdout, sys.stderr):
        reconfigure = getattr(stream, "reconfigure", None)
        if reconfigure is not None:
            with contextlib.suppress(OSError, ValueError):
                reconfigure(errors="replace")


if __name__ == "__main__":
    sys.exit(main())
