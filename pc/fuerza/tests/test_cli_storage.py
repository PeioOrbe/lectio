"""La línea de órdenes (`python -m fuerza serve | token`) y dónde guarda (contrato §5.4, §5.5 y §5.7)."""

from __future__ import annotations

import json
import os
import socket
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

import pytest
from support import ROOT

from fuerza import PROTOCOL, SERVICE, __version__
from fuerza.__main__ import main
from fuerza.storage import ENV_HOME, Storage, default_home, is_valid_session_id

# --------------------------------------------------------------------------------------------- la carpeta de datos


def test_the_environment_variable_wins(tmp_path: Path) -> None:
    assert default_home({ENV_HOME: str(tmp_path)}, windows=True) == tmp_path
    assert default_home({ENV_HOME: str(tmp_path)}, windows=False) == tmp_path


def test_on_windows_it_is_under_localappdata(tmp_path: Path) -> None:
    home = default_home({"LOCALAPPDATA": str(tmp_path)}, windows=True, user_home=Path("/nadie"))
    assert home == tmp_path / "LectioFuerza" / "datos"
    fallback = default_home({}, windows=True, user_home=tmp_path)
    assert fallback == tmp_path / "AppData" / "Local" / "LectioFuerza" / "datos"


def test_elsewhere_it_is_under_local_share(tmp_path: Path) -> None:
    assert default_home({}, windows=False, user_home=tmp_path) == tmp_path / ".local" / "share" / "lectio-fuerza"


@pytest.mark.parametrize("session_id", ["a", "A-b_9", "0" * 64, "3f2b6c1e-8a4d-4f0e-9b7a-1c2d3e4f5a6b"])
def test_valid_session_ids(session_id: str) -> None:
    assert is_valid_session_id(session_id)


@pytest.mark.parametrize("session_id", ["", "0" * 65, "abc\n", "a b", "a/b", "a\\b", "..", "ñ", "a.lfz"])
def test_invalid_session_ids(session_id: str) -> None:
    assert not is_valid_session_id(session_id)
    with pytest.raises(ValueError):
        Storage(Path("datos")).session_dir(session_id)


def test_a_session_key_follows_the_case_rules_of_the_disk() -> None:
    # En Windows, ABC y abc son la misma carpeta, así que tienen que ser el mismo cerrojo y la misma conexión viva.
    assert Storage.key("ABC") == os.path.normcase("ABC")
    assert (Storage.key("ABC") == Storage.key("abc")) == (os.name == "nt")


# --------------------------------------------------------------------------------------------- token


def test_token_creates_it_once_and_then_shows_the_same(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    monkeypatch.setenv(ENV_HOME, str(tmp_path))
    assert main(["token"]) == 0
    first = capsys.readouterr()
    token = first.out.strip()
    assert len(token) == 32
    assert "nuevo" in first.err.lower()
    assert main(["token"]) == 0
    second = capsys.readouterr()
    assert second.out.strip() == token
    assert second.err == ""


def test_serve_refuses_to_start_with_a_network_it_cannot_read(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    monkeypatch.setenv(ENV_HOME, str(tmp_path))
    monkeypatch.setenv("LECTIO_FUERZA_ALLOW", "casa")
    assert main(["serve", "--port", "1"]) == 2
    assert "LECTIO_FUERZA_ALLOW" in capsys.readouterr().err


# --------------------------------------------------------------------------------------------- serve, de verdad


def free_port() -> int:
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


def get_json(url: str, token: str | None = None) -> object:
    # Sin proxies: con un HTTP_PROXY en el entorno, urllib mandaría esto a otra máquina.
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    request = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}"} if token else {})
    with opener.open(request, timeout=2) as response:
        return json.load(response)


def test_serve_answers_hello_and_shows_the_new_token(tmp_path: Path) -> None:
    port = free_port()
    env = {**os.environ, ENV_HOME: str(tmp_path), "PYTHONIOENCODING": "utf-8"}
    env.pop("LECTIO_FUERZA_ALLOW", None)
    process = subprocess.Popen(
        [sys.executable, "-u", "-m", "fuerza", "serve", "--host", "127.0.0.1", "--port", str(port)],
        cwd=ROOT,
        env=env,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    try:
        url = f"http://127.0.0.1:{port}/v1/hello"
        deadline = time.monotonic() + 30
        while True:
            try:
                hello = get_json(url)
                break
            except OSError:
                if process.poll() is not None:
                    stderr = process.stderr.read() if process.stderr else b""
                    raise AssertionError(f"el servicio se paró: {stderr.decode('utf-8', 'replace')}") from None
                assert time.monotonic() < deadline, "el servicio no contestó en 30 s"
                time.sleep(0.1)
        assert hello == {"service": SERVICE, "protocol": PROTOCOL, "version": __version__, "authorized": False}
        token = (tmp_path / "token.txt").read_text(encoding="utf-8").strip()
        assert get_json(url, token) == {**hello, "authorized": True}
    finally:
        process.terminate()
        out, _ = process.communicate(timeout=30)
    assert f"TOKEN NUEVO: {token}" in out.decode("utf-8", "replace")
    service_log = (tmp_path / "servicio.log").read_text(encoding="utf-8")
    assert "lectio-fuerza" in service_log
    assert token not in service_log  # el token no va al registro: está en token.txt
