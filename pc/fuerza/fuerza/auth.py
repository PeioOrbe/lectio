"""El token del servicio (contrato §5.5; `protocol.md` §2.1).

Uno por PC, creado la primera vez que arranca y guardado en `token.txt` de la carpeta de datos. El usuario lo copia
en la tableta al emparejar. No caduca ni se rota: para cambiarlo, se borra `token.txt`, se arranca otra vez y se
vuelve a emparejar.
"""

from __future__ import annotations

import hmac
import os
import secrets
from pathlib import Path

TOKEN_FILE = "token.txt"


def token_path(home: Path) -> Path:
    return home / TOKEN_FILE


def read_token(home: Path) -> str | None:
    """El token guardado, o `None` si no hay fichero o está vacío.

    `utf-8-sig`: si alguien lo abre y lo guarda con el Bloc de notas, puede ganar un BOM delante, y entonces ya no
    sería el token que tiene la tableta.
    """
    try:
        token = token_path(home).read_text(encoding="utf-8-sig").strip()
    except FileNotFoundError:
        return None
    return token or None


def load_or_create_token(home: Path) -> tuple[str, bool]:
    """El token y si se acaba de crear; la primera vez, `secrets.token_urlsafe(24)` (32 caracteres)."""
    existing = read_token(home)
    if existing is not None:
        return existing, False
    home.mkdir(parents=True, exist_ok=True)
    token = secrets.token_urlsafe(24)
    # 0o600: en Linux, que no lo lea nadie más. En Windows el modo no hace nada; la carpeta de datos ya es la del
    # perfil del usuario (%LOCALAPPDATA%).
    fd = os.open(token_path(home), os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8", newline="\n") as file:
        file.write(token + "\n")
    return token, True


def check_bearer(header: str | None, token: str) -> bool:
    """Si la cabecera `Authorization` es `Bearer <token>` con el token del PC.

    Compara con `hmac.compare_digest`, que tarda lo mismo acierte o no, y en bytes: con texto, un carácter que no
    es ASCII haría que lanzara en vez de decir que no. Una cabecera con bytes que no son UTF-8 llega de aiohttp con
    sustitutos (los caracteres de U+DC80 a U+DCFF), que no se codifican: eso también es que no, y no un 500.
    """
    if not header:
        return False
    scheme, _, value = header.strip().partition(" ")
    if scheme.lower() != "bearer":
        return False
    try:
        given = value.strip().encode("utf-8")
    except UnicodeEncodeError:
        return False
    return hmac.compare_digest(given, token.encode("utf-8"))
