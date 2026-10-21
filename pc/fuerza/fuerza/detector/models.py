"""Los modelos del detector en el disco: bajarlos una vez y comprobarlos (contrato de la capa C1, §2).

`python -m fuerza models` los baja a la carpeta de los modelos (`config.models_dir`): cada zip de su URL fijada —la
de OpenMMLab y, si no responde, la réplica—, comprueba su SHA-256, saca de él **solo** su ONNX (por su nombre exacto:
nada de `extractall`), comprueba el SHA-256 del ONNX y lo deja en su sitio con `.part`, `fsync` y `os.replace`, como
los clips. Si ya está y cuadra, no baja nada. Lo llama `instalar.ps1`; en desarrollo se llama a mano.

El servicio **no baja nada al analizar**: al arrancar, `check_models` mira que estén y que su SHA-256 sea el fijado, y
si no, no analiza y lo dice.
"""

from __future__ import annotations

import contextlib
import hashlib
import os
import urllib.request
import zipfile
from collections.abc import Callable
from pathlib import Path

from ..config import MODELS, ModelSpec

_CHUNK = 1024 * 1024
_TIMEOUT_SECONDS = 60


class ModelsError(Exception):
    """Un modelo no está, o no es el fijado, o no se pudo bajar."""


def file_sha256(path: Path) -> str:
    with open(path, "rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def check_models(directory: Path, models: tuple[ModelSpec, ...] = MODELS) -> None:
    """Lanza `ModelsError` si falta un modelo o no es el fijado. Lee los dos enteros (unos 150 MB: menos de un
    segundo)."""
    for model in models:
        path = directory / model.file_name
        if not path.is_file():
            raise ModelsError(f"falta {path} (se baja con: python -m fuerza models)")
        digest = file_sha256(path)
        if digest != model.sha256:
            raise ModelsError(f"{path} no es el modelo fijado: su SHA-256 es {digest} y tiene que ser {model.sha256}")


def ensure_models(
    directory: Path,
    models: tuple[ModelSpec, ...] = MODELS,
    say: Callable[[str], None] = print,
    opener: Callable[[str], object] | None = None,
) -> None:
    """Deja en `directory` los modelos que falten o no cuadren. `opener(url)` abre la descarga (los tests le pasan
    uno de pega); por defecto, `urllib`."""
    directory.mkdir(parents=True, exist_ok=True)
    open_url = opener or _open_url
    for model in models:
        final = directory / model.file_name
        if final.is_file() and file_sha256(final) == model.sha256:
            say(f"{model.file_name}: ya está")
            continue
        archive = directory / f"{model.name}.zip.part"
        failures = []
        for url in model.urls:
            say(f"{model.file_name}: bajando {url} ({model.zip_bytes / 1e6:.0f} MB)")
            try:
                _download(open_url, url, archive, model.zip_sha256)
                break
            except (OSError, ModelsError) as exc:
                failures.append(f"{url}: {exc}")
                say(f"  no: {exc}")
        else:
            raise ModelsError(f"no se pudo bajar {model.name}: " + "; ".join(failures))
        try:
            _extract(archive, model, final)
        finally:
            archive.unlink(missing_ok=True)
        say(f"{model.file_name}: listo (SHA-256 {model.sha256[:12]}…)")


def _open_url(url: str) -> object:
    request = urllib.request.Request(url, headers={"User-Agent": "lectio-fuerza"})
    return urllib.request.urlopen(request, timeout=_TIMEOUT_SECONDS)


def _download(open_url: Callable[[str], object], url: str, target: Path, sha256: str) -> None:
    digest = hashlib.sha256()
    with contextlib.closing(open_url(url)) as response, open(target, "wb") as file:  # type: ignore[type-var]
        while chunk := response.read(_CHUNK):  # type: ignore[attr-defined]
            digest.update(chunk)
            file.write(chunk)
    if digest.hexdigest() != sha256:
        target.unlink(missing_ok=True)
        raise ModelsError(f"el zip bajado no es el fijado (SHA-256 {digest.hexdigest()})")


def _extract(archive: Path, model: ModelSpec, final: Path) -> None:
    """Saca del zip su ONNX, por su nombre, y lo deja en `final` solo si su SHA-256 es el fijado."""
    part = final.with_name(final.name + ".part")
    digest = hashlib.sha256()
    try:
        with zipfile.ZipFile(archive) as bundle, bundle.open(model.member) as source, open(part, "wb") as file:
            while chunk := source.read(_CHUNK):
                digest.update(chunk)
                file.write(chunk)
            file.flush()
            os.fsync(file.fileno())
        if digest.hexdigest() != model.sha256:
            raise ModelsError(f"el ONNX de {model.name} no es el fijado (SHA-256 {digest.hexdigest()})")
        os.replace(part, final)
    except KeyError:
        raise ModelsError(f"el zip de {model.name} no trae {model.member}") from None
    finally:
        part.unlink(missing_ok=True)
