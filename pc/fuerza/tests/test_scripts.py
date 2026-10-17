"""Los scripts de PowerShell de pc/fuerza (README §1 y §6).

No se pueden probar aquí —instalan, ponen reglas del cortafuegos y tareas programadas, y el CI corre en Linux—, pero
sí lo que los rompería sin que nadie lo viera hasta el PC del usuario: un carácter que no es ASCII, que PowerShell 5.1
lee mal en un .ps1 en UTF-8 sin BOM, y que el lanzador y las tareas que lo abren y lo cierran se llamen distinto.
"""

from __future__ import annotations

from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
SCRIPTS = sorted(ROOT.glob("*.ps1"))

# Lo que comparten instalar-acceso.ps1, que pone las tareas, y abrir.ps1, que las lanza (README §6.1).
SHARED_NAMES = ("\\Lectio\\", "Lectio fuerza - abrir el puerto", "Lectio fuerza - cerrar el puerto")
RULE = "Lectio fuerza (TCP 11435)"


def test_the_four_scripts_are_there() -> None:
    names = {script.name for script in SCRIPTS}
    assert {"instalar.ps1", "instalar-inicio.ps1", "instalar-acceso.ps1", "abrir.ps1"} <= names


@pytest.mark.parametrize("script", SCRIPTS, ids=lambda script: script.name)
def test_scripts_are_ascii(script: Path) -> None:
    data = script.read_bytes()
    bad = [(line, text) for line, text in enumerate(data.splitlines(), 1) if not text.isascii()]
    assert not bad, f"{script.name}: líneas con caracteres que no son ASCII: {[line for line, _ in bad]}"


def test_the_launcher_starts_the_tasks_that_the_installer_registers() -> None:
    installer = (ROOT / "instalar-acceso.ps1").read_text(encoding="ascii")
    launcher = (ROOT / "abrir.ps1").read_text(encoding="ascii")
    for name in SHARED_NAMES:
        assert name in installer, name
        assert name in launcher, name


def test_the_rule_is_the_one_the_readme_and_the_tasks_name() -> None:
    installer = (ROOT / "instalar-acceso.ps1").read_text(encoding="ascii")
    readme = (ROOT / "README.md").read_text(encoding="utf-8")
    # El nombre de la regla, en la regla y dentro de lo que ejecutan las dos tareas.
    assert installer.count(RULE) >= 3
    assert RULE in readme


def test_installer_copies_the_launcher_next_to_the_service() -> None:
    assert "'abrir.ps1'" in (ROOT / "instalar.ps1").read_text(encoding="ascii")


def test_installer_installs_pyav_and_checks_that_it_imports() -> None:
    # Los clips (capa E, G765) los corta PyAV: instalar.ps1 lo instala con la versión fijada, como aiohttp, y comprueba
    # que se importa, porque sin él el servicio arranca igual y el fallo saldría al pedir el primer clip.
    installer = (ROOT / "instalar.ps1").read_text(encoding="ascii")
    assert "-c $Requirements aiohttp av" in installer
    assert '-c "import av;' in installer
    requirements = (ROOT / "requirements.txt").read_text(encoding="utf-8").splitlines()
    assert len([line for line in requirements if line.startswith("av==")]) == 1
    # Copia fuerza\*.py y nada más: el código del servicio, el de los clips incluido, no puede ir en una subcarpeta.
    assert "'fuerza\\*.py'" in installer
    assert not [path.name for path in (ROOT / "fuerza").iterdir() if path.is_dir() and path.name != "__pycache__"]
    assert (ROOT / "fuerza" / "clips.py").is_file()


def test_the_launcher_goes_by_usb_unless_told_wifi() -> None:
    launcher = (ROOT / "abrir.ps1").read_text(encoding="ascii")
    # Por el cable, el servicio solo en el propio PC y el tunel de adb; la wifi, solo con -Wifi.
    assert "'--host', '127.0.0.1'" in launcher
    assert "'reverse', \"tcp:$Port\", \"tcp:$Port\"" in launcher
    assert "param([switch]$Wifi)" in launcher

