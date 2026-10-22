"""Los fixtures: una carpeta de datos temporal por test y el servicio de verdad, escuchando en 127.0.0.1."""

from __future__ import annotations

from collections.abc import Awaitable, Callable
from pathlib import Path
from typing import Any

import pytest
from aiohttp.test_utils import TestClient
from support import make_config

from fuerza.server import create_app

MakeClient = Callable[..., Awaitable[TestClient]]


@pytest.fixture
def home(tmp_path: Path) -> Path:
    return tmp_path / "datos"


@pytest.fixture
def make_client(aiohttp_client: Any, home: Path) -> MakeClient:
    """Un cliente contra el servicio con la configuración de prueba cambiada en lo que se pida."""

    async def make(**overrides: Any) -> TestClient:
        return await aiohttp_client(create_app(make_config(home, **overrides)))

    return make


@pytest.fixture
async def client(make_client: MakeClient) -> TestClient:
    return await make_client()
