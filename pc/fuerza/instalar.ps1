# Instala (o actualiza) el servicio de la fuerza de Lectio en este PC: pc/fuerza/README.md, seccion 1.
#
# Copia el codigo a %LOCALAPPDATA%\LectioFuerza\servicio y crea alli su propio .venv con las versiones fijadas de
# requirements.txt: aiohttp y PyAV (av), que corta los clips de cada serie. Despues, lo del detector (capa C1): las
# versiones fijadas de requirements-detector.txt (onnxruntime-gpu con CUDA y cuDNN, OpenCV, rtmlib; la primera vez,
# unos 1,3 GB) y los dos modelos fijados por URL y SHA-256 (unos 145 MB), en .venv\modelos. Si eso falla, el servicio
# se instala igual y no analiza: graba, guarda y corta clips como siempre, y lo dice al arrancar.
# El servicio no corre nunca desde el repositorio ni desde un worktree, que se borra al fusionar.
# Los datos (el token, las grabaciones y los registros) estan aparte, en %LOCALAPPDATA%\LectioFuerza\datos, y este
# script no los toca.
#
# Uso, desde la carpeta del repositorio, en PowerShell:
#     powershell -ExecutionPolicy Bypass -File pc\fuerza\instalar.ps1
# Para actualizar tras un cambio de codigo: parar el servicio y volver a ejecutarlo (instalar-acceso.ps1 lo hace todo:
# para el servicio, lo pone al dia con esto y deja el acceso a demanda).
#
# -SinPistas: sin las indicaciones del final, que sobran cuando lo llama instalar-acceso.ps1.
#
# Solo ASCII a proposito: PowerShell 5.1 lee como cp1252 un .ps1 en UTF-8 sin BOM, y una tilde saldria rota.

param([switch]$SinPistas)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$Port = 11435
$Source = $PSScriptRoot

function Fail([string]$Message) {
    Write-Host ''
    Write-Host "No se ha instalado: $Message" -ForegroundColor Red
    exit 1
}

if (-not $env:LOCALAPPDATA) { Fail 'no esta definida la variable LOCALAPPDATA.' }
$Root = Join-Path $env:LOCALAPPDATA 'LectioFuerza'
$Dest = Join-Path $Root 'servicio'
$Package = Join-Path $Dest 'fuerza'
$Venv = Join-Path $Dest '.venv'
$Python = Join-Path $Venv 'Scripts\python.exe'
$Requirements = Join-Path $Dest 'requirements.txt'
$DetectorRequirements = Join-Path $Dest 'requirements-detector.txt'

if (-not (Test-Path (Join-Path $Source 'fuerza\__main__.py'))) {
    Fail "no encuentro el codigo del servicio en $Source\fuerza."
}

# Con el servicio arrancado, el python del .venv esta en uso y no se puede actualizar.
$Listening = @(Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue)
if ($Listening.Count -gt 0) {
    $Ids = ($Listening | ForEach-Object { $_.OwningProcess } | Sort-Object -Unique) -join ', '
    Fail ("hay algo escuchando en el puerto $Port (proceso $Ids). Si es el servicio de Lectio, paralo antes:`n" +
          "    Stop-Process -Id $Ids")
}

if (-not (Get-Command py -ErrorAction SilentlyContinue)) {
    Fail 'no encuentro el lanzador py. Instala Python 3.13 desde python.org (con el lanzador py).'
}
# Los programas de fuera se juzgan por su codigo de salida y sin redirigir stderr: en PowerShell 5.1, con 'Stop',
# redirigirlo convertiria cualquier aviso en un error que corta el script antes del mensaje que lo explica.
& py -3.13 -c "import sys"
if ($LASTEXITCODE -ne 0) { Fail 'py -3.13 no funciona: hace falta Python 3.13 (py -0 dice cuales hay).' }

Write-Host "Instalando el servicio de la fuerza en $Dest"
New-Item -ItemType Directory -Force -Path $Dest | Out-Null

# El paquete se copia entero de nuevo, para que no se quede un .py que ya no existe en el repositorio. Solo se
# borra la carpeta del codigo que puso este mismo script; el .venv se reutiliza y los datos ni se miran.
if (Test-Path $Package) { Remove-Item -Recurse -Force -LiteralPath $Package }
New-Item -ItemType Directory -Force -Path $Package | Out-Null
Copy-Item -Path (Join-Path $Source 'fuerza\*.py') -Destination $Package
# El detector va en su subcarpeta: se copia aparte, y tests/test_scripts.py vigila que no haya otra que no se copie.
New-Item -ItemType Directory -Force -Path (Join-Path $Package 'detector') | Out-Null
Copy-Item -Path (Join-Path $Source 'fuerza\detector\*.py') -Destination (Join-Path $Package 'detector')
# El lector de los discos (capa C2a) va en una subcarpeta del detector: se copia igual.
New-Item -ItemType Directory -Force -Path (Join-Path $Package 'detector\discs') | Out-Null
Copy-Item -Path (Join-Path $Source 'fuerza\detector\discs\*.py') -Destination (Join-Path $Package 'detector\discs')
Copy-Item -LiteralPath (Join-Path $Source 'requirements.txt') -Destination $Requirements -Force
Copy-Item -LiteralPath (Join-Path $Source 'requirements-detector.txt') -Destination $DetectorRequirements -Force
# El lanzador del acceso a demanda (instalar-acceso.ps1, README seccion 6) va con el servicio y no se lanza nunca
# desde el repositorio; al actualizar se pone al dia con lo demas.
Copy-Item -LiteralPath (Join-Path $Source 'abrir.ps1') -Destination (Join-Path $Dest 'abrir.ps1') -Force

# Un .venv cuyo python ya no arranca (por ejemplo, tras desinstalar el Python del sistema) se rehace.
if (Test-Path $Python) {
    & $Python -c "import sys"
    if ($LASTEXITCODE -ne 0) {
        Write-Host 'El .venv que habia no arranca: lo rehago.'
        Remove-Item -Recurse -Force -LiteralPath $Venv
    }
}
if (-not (Test-Path $Python)) {
    Write-Host 'Creando el .venv con Python 3.13...'
    & py -3.13 -m venv $Venv
    if ($LASTEXITCODE -ne 0) { Fail 'no se pudo crear el .venv.' }
}

# Solo lo que usa el servicio (aiohttp, PyAV y sus dependencias): -c impone las versiones de requirements.txt sin
# instalar pytest, que es de los tests. PyAV trae su propio FFmpeg: la primera vez son unos 30 MB.
Write-Host 'Instalando aiohttp y PyAV (av) con las versiones fijadas de requirements.txt...'
& $Python -m pip install --disable-pip-version-check --quiet -c $Requirements aiohttp av
if ($LASTEXITCODE -ne 0) { Fail 'pip no pudo instalar aiohttp y av: mira el mensaje de arriba.' }

Push-Location $Dest
try {
    & $Python -c "import fuerza, aiohttp; print('lectio-fuerza', fuerza.__version__, '/ aiohttp', aiohttp.__version__)"
    if ($LASTEXITCODE -ne 0) { Fail 'el servicio instalado no arranca.' }
    # Sin PyAV el servicio arranca igual, pero no corta clips: mejor saberlo ahora que al pedir el primero.
    & $Python -c "import av; print('PyAV', av.__version__, '/ FFmpeg', av.ffmpeg_version_info)"
    if ($LASTEXITCODE -ne 0) { Fail 'PyAV (av) no se importa: el servicio no podria cortar los clips.' }

    # El detector (capa C1). Con --no-deps: requirements-detector.txt lo fija todo, tambien lo transitivo, y rtmlib
    # pediria el onnxruntime de CPU, que choca con el de la grafica. Nada de esto es imprescindible: si falla, el
    # servicio funciona igual y no analiza.
    Write-Host 'Instalando lo del detector (onnxruntime-gpu, OpenCV, rtmlib): la primera vez, unos 1,3 GB...'
    & $Python -m pip install --disable-pip-version-check --quiet --no-deps -r $DetectorRequirements
    if ($LASTEXITCODE -ne 0) {
        Write-Host 'Aviso: pip no pudo instalar lo del detector. El servicio funcionara, pero no analizara.' -ForegroundColor Yellow
    } else {
        # Los modelos, una vez: fijados por URL y SHA-256 (fuerza\config.py). El servicio no baja nada al analizar.
        Write-Host 'Bajando los modelos del detector (unos 145 MB la primera vez)...'
        & $Python -m fuerza models
        if ($LASTEXITCODE -ne 0) {
            Write-Host 'Aviso: no se pudieron bajar los modelos. El servicio funcionara, pero no analizara.' -ForegroundColor Yellow
        } else {
            # Como al arrancar el servicio: si con esto no analiza, dice por que (sin grafica, por ejemplo).
            & $Python -m fuerza models --check
        }
    }
} finally {
    Pop-Location
}

if ($SinPistas) {
    Write-Host "Servicio al dia en $Dest"
    exit 0
}
Write-Host ''
Write-Host 'Hecho. La primera vez, arrancalo a mano en una consola para ver el token:' -ForegroundColor Green
Write-Host "    cd `"$Dest`""
Write-Host '    .\.venv\Scripts\python.exe -m fuerza serve'
Write-Host 'Despues, para arrancarlo solo cuando lo uses y con el puerto cerrado el resto del tiempo (recomendado):'
Write-Host '    powershell -ExecutionPolicy Bypass -File pc\fuerza\instalar-acceso.ps1'
Write-Host 'O, para que arranque siempre al entrar en Windows:'
Write-Host '    powershell -ExecutionPolicy Bypass -File pc\fuerza\instalar-inicio.ps1'
