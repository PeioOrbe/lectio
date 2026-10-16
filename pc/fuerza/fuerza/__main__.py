"""`python -m fuerza serve` y `python -m fuerza token` (contrato §5.5 y §5.7).

`serve` arranca el servicio; la primera vez crea el token y lo enseña en la consola. Con el acceso directo de Inicio
corre con `pythonw.exe`, que no tiene consola: entonces `print` no hace nada y lo que pasa queda en `servicio.log`
de la carpeta de datos. El token **no** va a ese registro: está en `token.txt` y lo enseña `token`.
"""

from __future__ import annotations

import argparse
import contextlib
import logging
import logging.handlers
import sys
from pathlib import Path

from aiohttp import web

from . import PROTOCOL, __version__
from .auth import load_or_create_token, token_path
from .config import DEFAULT_HOST, DEFAULT_PORT, load_config
from .netcheck import ENV_ALLOW
from .server import create_app
from .storage import ENV_HOME, default_home

SERVICE_LOG = "servicio.log"


def main(argv: list[str] | None = None) -> int:
    _tolerant_console()
    parser = argparse.ArgumentParser(
        prog="python -m fuerza",
        description="El servicio de la fuerza de Lectio: recibe y guarda lo que manda la tableta.",
    )
    parser.add_argument("--version", action="version", version=f"lectio-fuerza {__version__}")
    commands = parser.add_subparsers(dest="command", required=True, metavar="{serve,token}")
    serve = commands.add_parser("serve", help="arranca el servicio")
    serve.add_argument("--host", default=DEFAULT_HOST, help=f"dónde escucha (por defecto, {DEFAULT_HOST})")
    serve.add_argument("--port", type=int, default=DEFAULT_PORT, help=f"el puerto (por defecto, {DEFAULT_PORT})")
    commands.add_parser("token", help="enseña el token que hay que escribir en la tableta")
    args = parser.parse_args(argv)
    if args.command == "token":
        return _token()
    return _serve(args.host, args.port)


def _token() -> int:
    home = default_home()
    token, created = load_or_create_token(home)
    print(token)  # solo el token en la salida, para poder copiarlo o usarlo en un script
    if created:
        print(f"(Es nuevo: lo acabo de crear en {token_path(home)}.)", file=sys.stderr)
    return 0


def _serve(host: str, port: int) -> int:
    try:
        config, created = load_config(host, port)
    except ValueError as exc:
        print(f"No arranco: {exc}", file=sys.stderr)
        return 2
    except OSError as exc:
        print(f"No arranco: no puedo usar la carpeta de datos ({exc}). Cámbiala con {ENV_HOME}.", file=sys.stderr)
        return 1
    _setup_logging(config.home)
    log = logging.getLogger("fuerza")
    networks = ", ".join(str(network) for network in config.networks)
    log.info("lectio-fuerza %s, protocolo %s, en %s:%s; datos en %s; redes: %s",
             __version__, PROTOCOL, config.host, config.port, config.home, networks)

    print(f"Lectio, servicio de la fuerza {__version__} (protocolo {PROTOCOL})")
    print(f"Escucha en {config.host}:{config.port}. Para pararlo, Ctrl+C.")
    print(f"Guarda en {config.home}")
    print(f"Redes admitidas: {networks} (más, con {ENV_ALLOW})")
    if created:
        print()
        print(f"TOKEN NUEVO: {config.token}")
        print("Escríbelo en la tableta, en Fuerza > El PC. Para volver a verlo: python -m fuerza token")
        print()
        log.info("token nuevo creado en %s", token_path(config.home))
    else:
        print(f"Token: el de {token_path(config.home)} (python -m fuerza token lo enseña)")

    try:
        web.run_app(create_app(config), host=config.host, port=config.port, print=None)
    except OSError as exc:
        log.error("no se pudo escuchar en %s:%s: %s", config.host, config.port, exc)
        print(f"No puedo escuchar en {config.host}:{config.port}: {exc}", file=sys.stderr)
        print("¿Hay otro servicio de Lectio arrancado? Míralo en el Administrador de tareas (pythonw.exe).",
              file=sys.stderr)
        return 1
    log.info("servicio parado")
    return 0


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
