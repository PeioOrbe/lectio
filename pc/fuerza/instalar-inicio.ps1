# El acceso directo que arranca el servicio de la fuerza al entrar en Windows: pc/fuerza/README.md, seccion 6.
#
# Lo pone en la carpeta Inicio del usuario (shell:startup): se ve, se quita borrandolo y no pide administrador. Lanza
# pythonw.exe -m fuerza serve del .venv que instalo instalar.ps1, sin ventana, con la carpeta del servicio como
# carpeta de trabajo (sin ella, python -m fuerza no encuentra el paquete). Sin consola, lo que pasa queda en
# %LOCALAPPDATA%\LectioFuerza\datos\servicio.log.
#
# Uso, desde la carpeta del repositorio, en PowerShell:
#     powershell -ExecutionPolicy Bypass -File pc\fuerza\instalar-inicio.ps1           crea el acceso directo
#     powershell -ExecutionPolicy Bypass -File pc\fuerza\instalar-inicio.ps1 -Quitar   lo quita
#
# Solo ASCII a proposito: PowerShell 5.1 lee como cp1252 un .ps1 en UTF-8 sin BOM, y una tilde saldria rota.

param([switch]$Quitar)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

if (-not $env:LOCALAPPDATA) {
    Write-Host 'No esta definida la variable LOCALAPPDATA.' -ForegroundColor Red
    exit 1
}
$Dest = Join-Path $env:LOCALAPPDATA 'LectioFuerza\servicio'
$Pythonw = Join-Path $Dest '.venv\Scripts\pythonw.exe'
$Startup = [Environment]::GetFolderPath('Startup')
$Link = Join-Path $Startup 'Lectio fuerza.lnk'

if ($Quitar) {
    if (Test-Path -LiteralPath $Link) {
        Remove-Item -LiteralPath $Link
        Write-Host "Quitado: $Link"
        Write-Host 'Si el servicio esta arrancado, sigue hasta que lo pares o cierres la sesion.'
    } else {
        Write-Host "No habia acceso directo en $Startup."
    }
    exit 0
}

if (-not (Test-Path -LiteralPath $Pythonw)) {
    Write-Host "No encuentro $Pythonw." -ForegroundColor Red
    Write-Host 'Instala antes el servicio:'
    Write-Host '    powershell -ExecutionPolicy Bypass -File pc\fuerza\instalar.ps1'
    exit 1
}

$Shell = New-Object -ComObject WScript.Shell
$Shortcut = $Shell.CreateShortcut($Link)
$Shortcut.TargetPath = $Pythonw
$Shortcut.Arguments = '-m fuerza serve'
$Shortcut.WorkingDirectory = $Dest
$Shortcut.Description = 'Lectio: el servicio de la fuerza (recibe y guarda lo que manda la tableta)'
$Shortcut.Save()

Write-Host "Creado: $Link" -ForegroundColor Green
Write-Host "Lanza: `"$Pythonw`" -m fuerza serve, en $Dest"
Write-Host 'Arrancara la proxima vez que entres en Windows. Para arrancarlo ahora:'
Write-Host "    Invoke-Item `"$Link`""
Write-Host 'Para comprobar que responde:'
Write-Host '    Invoke-RestMethod http://127.0.0.1:11435/v1/hello'
