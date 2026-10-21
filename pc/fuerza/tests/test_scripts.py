"""Los scripts de PowerShell de pc/fuerza (README §1 y §6).

No se pueden probar enteros aquí —instalan, ponen reglas del cortafuegos y tareas programadas, y el CI corre en
Linux—, pero sí lo que los rompería sin que nadie lo viera hasta el PC del usuario: un carácter que no es ASCII, que
PowerShell 5.1 lee mal en un .ps1 en UTF-8 sin BOM, y que el lanzador y las tareas que lo abren y lo cierran se llamen
distinto. Y lo que hace la tarea de abrir el puerto, que se ejecuta de verdad en PowerShell, si lo hay, con el
cortafuegos, la red y los procesos sustituidos por dobles: sin administrador y sin tocar nada del sistema.
"""

from __future__ import annotations

import json
import re
import shutil
import subprocess
from pathlib import Path
from typing import Any

import pytest

ROOT = Path(__file__).resolve().parents[1]
SCRIPTS = sorted(ROOT.glob("*.ps1"))
# PowerShell 5.1 en Windows; pwsh donde no está (el CI de Linux lo trae). Sin ninguno, esos tests se saltan.
POWERSHELL = shutil.which("powershell") or shutil.which("pwsh")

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
    # Los clips (capa E, G822) los corta PyAV: instalar.ps1 lo instala con la versión fijada, como aiohttp, y comprueba
    # que se importa, porque sin él el servicio arranca igual y el fallo saldría al pedir el primer clip.
    installer = (ROOT / "instalar.ps1").read_text(encoding="ascii")
    assert "-c $Requirements aiohttp av" in installer
    assert '-c "import av;' in installer
    requirements = (ROOT / "requirements.txt").read_text(encoding="utf-8").splitlines()
    assert len([line for line in requirements if line.startswith("av==")]) == 1
    # Copia fuerza\*.py y, aparte, cada subcarpeta del paquete: una que no nombrara no llegaría al PC del usuario, y el
    # servicio no arrancaría allí. Hoy hay una, la del detector (capa C1).
    assert "'fuerza\\*.py'" in installer
    folders = [path.name for path in (ROOT / "fuerza").iterdir() if path.is_dir() and path.name != "__pycache__"]
    assert folders == ["detector"]
    for folder in folders:
        assert f"'fuerza\\{folder}\\*.py'" in installer, folder
    assert (ROOT / "fuerza" / "clips.py").is_file()


def test_installer_copies_every_subfolder_of_the_detector() -> None:
    # Las subcarpetas de una subcarpeta, también (capa C2a: el lector de los discos): sin ella, Pipeline no puede crear
    # el lector y el servicio instalado no analiza nada con discos.
    installer = (ROOT / "instalar.ps1").read_text(encoding="ascii")
    inner = [path.name for path in (ROOT / "fuerza" / "detector").iterdir()
             if path.is_dir() and path.name != "__pycache__"]
    assert inner == ["discs"]
    for folder in inner:
        assert f"'fuerza\\detector\\{folder}\\*.py'" in installer, folder


def test_installer_installs_the_detector_without_deps_and_its_models() -> None:
    # rtmlib pediría el onnxruntime de CPU, que choca con el de la gráfica: requirements-detector.txt lo fija todo y se
    # instala con --no-deps (contrato de la capa C1, §2). Los modelos los baja `python -m fuerza models`, una vez.
    installer = (ROOT / "instalar.ps1").read_text(encoding="ascii")
    assert "--no-deps -r $DetectorRequirements" in installer
    assert "'requirements-detector.txt'" in installer
    assert "-m fuerza models" in installer
    pins = [line for line in (ROOT / "requirements-detector.txt").read_text(encoding="utf-8").splitlines()
            if line and not line.startswith("#")]
    assert all("==" in line for line in pins), pins
    names = {line.split("==")[0].lower() for line in pins}
    assert {"onnxruntime-gpu", "rtmlib", "numpy", "opencv-python"} <= names
    assert "onnxruntime" not in names  # el de CPU, nunca


def test_the_launcher_goes_by_usb_unless_told_wifi() -> None:
    launcher = (ROOT / "abrir.ps1").read_text(encoding="ascii")
    # Por el cable, el servicio solo en el propio PC y el tunel de adb; la wifi, solo con -Wifi.
    assert "'--host', '127.0.0.1'" in launcher
    assert "'reverse', \"tcp:$Port\", \"tcp:$Port\"" in launcher
    assert "param([switch]$Wifi)" in launcher


# --------------------------------------------------------------------------------------------- la tarea de abrir


def watch_template() -> str:
    """Lo que ejecuta la tarea de abrir, tal como está en instalar-acceso.ps1, antes de escribirle el Python."""
    installer = (ROOT / "instalar-acceso.ps1").read_text(encoding="ascii")
    found = re.search(r"\$Watch = @'\n(.*?)\n'@", installer, re.DOTALL)
    assert found is not None, "instalar-acceso.ps1 ya no tiene el texto de la tarea de abrir"
    return found.group(1)


def test_the_watch_knows_the_python_of_the_service_and_opens_only_while_it_listens() -> None:
    # La línea de órdenes la imita cualquier programa; el ejecutable, no sin ser el Python del servicio, que el
    # instalador escribe dentro de la tarea. Y la regla se enciende dentro de la vigilancia, en cada vuelta, y no antes:
    # encendida de entrada, un programa que lanzara la tarea tendría el puerto abierto mientras la tarea espera.
    watch = watch_template()
    assert watch.count("'__SERVICE_PYTHON__'") == 1
    assert "$Process.ExecutablePath -ne $Python" in watch
    loop = watch.index("while (Test-Listening) {")
    assert watch.index("Enable-NetFirewallRule") > loop
    assert "Enable-NetFirewallRule" in watch[loop : watch.index("}", loop)]
    installer = (ROOT / "instalar-acceso.ps1").read_text(encoding="ascii")
    assert "$ServicePython = Get-ServicePython (Join-Path $Dest '.venv')" in installer
    assert "(New-HiddenAction $Watch)" in installer and "$Watch = New-WatchScript $ServicePython" in installer


def test_the_open_task_replaces_a_watch_that_is_still_running() -> None:
    # Si la ventana se cierra y se abre enseguida, la vigilancia vieja puede mirar justo en el hueco entre los dos
    # servicios y apagar la regla al acabar: la tarea de abrir, lanzada otra vez, tiene que parar la vieja y empezar
    # otra (StopExisting), no ignorarse (IgnoreNew). La de cerrar sigue con IgnoreNew. StopExisting va por su número,
    # el 3: con el nombre, New-ScheduledTaskSettingsSet de PowerShell 5.1 se para, y con él el instalador.
    installer = (ROOT / "instalar-acceso.ps1").read_text(encoding="ascii")
    assert "if ($StopExisting) { $Settings.CimInstanceProperties.Item('MultipleInstances').Value = 3 }" in installer
    assert "MultipleInstances          = 'IgnoreNew'" in installer
    assert "'StopExisting'" not in installer
    open_task = installer[installer.index("$Open = @{") : installer.index("Register-ScheduledTask @Open")]
    close_task = installer[installer.index("$Shut = @{") : installer.index("Register-ScheduledTask @Shut")]
    assert "Settings    = (New-TaskSettings -StopExisting)" in open_task
    assert "Settings    = (New-TaskSettings)" in close_task


# El arnés: saca del instalador sus dos funciones por el árbol sintáctico —de él no ejecuta nada más—, sustituye el
# cortafuegos, la red, los procesos y el reloj por dobles, y ejecuta la tarea de abrir como la ejecutaría la tarea, en
# su propio ámbito. Solo ASCII, como los .ps1.
HARNESS = r"""
param([string]$Installer, [string]$Case, [string]$Venv)
$ErrorActionPreference = 'Stop'
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }

$Tokens = $null
$Errors = $null
$Ast = [System.Management.Automation.Language.Parser]::ParseFile($Installer, [ref]$Tokens, [ref]$Errors)
if ($Errors) { throw "el instalador no se analiza: $($Errors[0].Message)" }
$Definition = [System.Management.Automation.Language.FunctionDefinitionAst]
$Functions = @($Ast.FindAll({ param($Node) $Node -is $Definition }, $true))
foreach ($Name in @('Get-ServicePython', 'New-WatchScript', 'New-TaskSettings')) {
    $Found = @($Functions | Where-Object { $_.Name -eq $Name })
    if ($Found.Count -ne 1) { throw "el instalador no define $Name una vez" }
    . ([scriptblock]::Create($Found[0].Extent.Text))
}

if ($Case -eq 'python') {
    [pscustomobject]@{ python = (Get-ServicePython $Venv) } | ConvertTo-Json -Compress
    exit 0
}

if ($Case -eq 'settings') {
    # Solo crea los objetos de los ajustes, como hace el instalador antes de registrar: no registra nada.
    if (-not (Get-Command New-ScheduledTaskSettingsSet -ErrorAction SilentlyContinue)) {
        [pscustomobject]@{ skip = $true } | ConvertTo-Json -Compress
        exit 0
    }
    $Open = New-TaskSettings -StopExisting
    $Shut = New-TaskSettings
    $OpenValue = $Open.CimInstanceProperties['MultipleInstances'].Value
    $ShutValue = $Shut.CimInstanceProperties['MultipleInstances'].Value
    [pscustomobject]@{ open = $OpenValue; close = $ShutValue } | ConvertTo-Json -Compress
    exit 0
}

# El servicio, con una comilla en la ruta de su Python; y otro programa con la misma linea de ordenes.
$ServicePython = "C:\Users\O'Brien\AppData\Local\Programs\Python\Python313\python.exe"
$VenvPython = "C:\Users\O'Brien\AppData\Local\LectioFuerza\servicio\.venv\Scripts\python.exe"
$Processes = @{
    100 = [pscustomobject]@{ ExecutablePath = $ServicePython; CommandLine = "$VenvPython -m fuerza serve" }
    200 = [pscustomobject]@{ ExecutablePath = 'C:\Temp\x\python.exe'; CommandLine = 'python.exe -m fuerza serve' }
}
$script:Start = [datetime]'2026-10-17T10:00:00'
$script:Now = $script:Start
$script:Enabled = $false
$script:Closed = $false
$script:Timeline = New-Object System.Collections.Generic.List[object]
$script:Wrong = New-Object System.Collections.Generic.List[string]

function Get-Elapsed { [int](($script:Now - $script:Start).TotalSeconds) }
function Get-Date { $script:Now }
function Start-Sleep([int]$Seconds) {
    $script:Now = $script:Now.AddSeconds($Seconds)
    if ($Case -eq 'watch-service' -and -not $script:Closed -and (Get-Elapsed) -ge 20) {
        # La tarea de cerrar, desde fuera: se cerro la ventana y se abrio otra con esta vigilancia todavia viva.
        $script:Enabled = $false
        $script:Closed = $true
    }
    $script:Timeline.Add([pscustomobject]@{ t = (Get-Elapsed); enabled = $script:Enabled })
    if ((Get-Elapsed) -gt 600) { [Environment]::Exit(3) }
}
function Enable-NetFirewallRule([string]$DisplayName) {
    if ($DisplayName -ne 'Lectio fuerza (TCP 11435)') { $script:Wrong.Add("enable $DisplayName") }
    $script:Enabled = $true
}
function Disable-NetFirewallRule([string]$DisplayName) {
    if ($DisplayName -ne 'Lectio fuerza (TCP 11435)') { $script:Wrong.Add("disable $DisplayName") }
    $script:Enabled = $false
}
function Get-NetTCPConnection($LocalPort, $State) {
    if ("$LocalPort" -ne '11435' -or "$State" -ne 'Listen') { $script:Wrong.Add("connections $LocalPort $State") }
    $t = Get-Elapsed
    $Ids = switch ($Case) {
        'watch-service' { if ($t -ge 3 -and $t -lt 40) { 100 } }
        'watch-impostor' { 200 }
        'watch-company' { if ($t -ge 3 -and $t -lt 40) { 100; 200 } }
    }
    foreach ($Id in @($Ids)) { if ($null -ne $Id) { [pscustomobject]@{ OwningProcess = $Id } } }
}
function Get-CimInstance($ClassName, $Filter) {
    if ("$ClassName" -ne 'Win32_Process' -or "$Filter" -notmatch '^ProcessId=(\d+)$') {
        $script:Wrong.Add("cim $ClassName $Filter")
        return
    }
    $Processes[[int]$Matches[1]]
}

$Watch = New-WatchScript $ServicePython
$Errors = $null
[void][System.Management.Automation.Language.Parser]::ParseInput($Watch, [ref]$Tokens, [ref]$Errors)
if ($Errors) { $script:Wrong.Add("la tarea no se analiza: $($Errors[0].Message)") }
& ([scriptblock]::Create($Watch)) | Out-Null
$Timeline = $script:Timeline.ToArray()
$Wrong = $script:Wrong.ToArray()
$Ended = Get-Elapsed
[pscustomobject]@{ timeline = $Timeline; ended = $Ended; enabled = $script:Enabled; wrong = $Wrong } |
    ConvertTo-Json -Depth 4 -Compress
"""

needs_powershell = pytest.mark.skipif(POWERSHELL is None, reason="sin PowerShell no se puede ejecutar la tarea")


def run_harness(tmp_path: Path, *arguments: str) -> Any:
    harness = tmp_path / "vigilancia.ps1"
    harness.write_text(HARNESS, encoding="ascii")
    assert POWERSHELL is not None
    command = [POWERSHELL, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", str(harness),
               str(ROOT / "instalar-acceso.ps1"), *arguments]
    result = subprocess.run(command, capture_output=True, encoding="utf-8", errors="replace", timeout=120)
    assert result.returncode == 0, result.stderr or result.stdout
    return json.loads(result.stdout)


def watch(tmp_path: Path, case: str) -> dict[str, Any]:
    out = run_harness(tmp_path, case)
    assert out["wrong"] == []
    return out


@needs_powershell
def test_the_python_of_the_service_is_the_one_in_the_home_of_its_venv(tmp_path: Path) -> None:
    # El python.exe del .venv solo relanza el del home de su pyvenv.cfg, que es el que escucha (README §6.1).
    base = tmp_path / "Python O'Brien"
    base.mkdir()
    venv = tmp_path / "venv"
    venv.mkdir()
    (venv / "pyvenv.cfg").write_text(f"home = {base}\ninclude-system-site-packages = false\n", encoding="utf-8")
    # Sin python.exe en ese home no hay Python del servicio, y el instalador se para diciéndolo.
    assert run_harness(tmp_path, "python", str(venv)) == {"python": None}
    (base / "python.exe").write_bytes(b"")
    assert run_harness(tmp_path, "python", str(venv)) == {"python": str(base / "python.exe")}


@needs_powershell
def test_the_settings_of_the_open_task_stop_the_old_watch_and_the_others_ignore_a_new_one(tmp_path: Path) -> None:
    # Ejecuta los ajustes de verdad, sin registrar nada: así se ve que el instalador no se para al crearlos (con el
    # nombre StopExisting, PowerShell 5.1 se pararía) y qué número les queda.
    out = run_harness(tmp_path, "settings")
    if out.get("skip"):
        pytest.skip("sin el módulo ScheduledTasks de Windows")
    # 3 es TASK_INSTANCES_STOP_EXISTING; 2, TASK_INSTANCES_IGNORE_NEW.
    assert (out["open"], out["close"]) == (3, 2)


@needs_powershell
def test_the_watch_opens_the_port_while_the_service_listens_and_opens_it_again(tmp_path: Path) -> None:
    # El servicio escucha de los 3 a los 40 s, y a los 20 la tarea de cerrar apaga la regla desde fuera: la ventana se
    # cerró y se abrió otra enseguida, con esta vigilancia todavía viva y la nueva sin arrancar (no hay dos). Su Python
    # lleva una comilla en la ruta, que el instalador tiene que escribir bien dentro de la tarea.
    out = watch(tmp_path, "watch-service")
    enabled = {step["t"]: step["enabled"] for step in out["timeline"]}
    assert not any(on for t, on in enabled.items() if t <= 3)  # cerrada hasta que lo ve escuchar
    assert all(on for t, on in enabled.items() if 25 <= t <= 40)  # la vuelve a encender
    assert out["ended"] <= 45  # y la apaga a los 5 s, como mucho, de que deje de escuchar
    assert out["enabled"] is False


@needs_powershell
@pytest.mark.parametrize("case", ["watch-impostor", "watch-company"], ids=["otro programa", "el servicio y otro"])
def test_the_watch_does_not_open_the_port_to_another_program(tmp_path: Path, case: str) -> None:
    # Cualquier programa tuyo puede lanzar la tarea y escuchar en el 11435 con «-m fuerza serve» en su línea de órdenes,
    # pero no con el Python del servicio. Ni solo ni junto al servicio: la regla no se enciende, y a los 60 s la tarea
    # se rinde.
    out = watch(tmp_path, case)
    assert not any(step["enabled"] for step in out["timeline"])
    assert 60 <= out["ended"] <= 61
    assert out["enabled"] is False

