# Lectio fuerza, a demanda: abre el puerto, arranca el servicio en esta ventana y, al cerrarla, se para todo.
# pc/fuerza/README.md, seccion 6.
#
# Lo lanza el acceso directo "Lectio fuerza" que pone instalar-acceso.ps1, y corre como tu usuario, sin privilegios:
# abrir y cerrar el puerto lo hacen las dos tareas programadas que dejo instalar-acceso.ps1. La de abrir vigila: en
# cuanto el servicio deja de escuchar -se cierre la ventana, se pulse Ctrl+C o se caiga-, apaga la regla. Esta
# ventana, al acabar bien, la apaga ademas en el acto.
#
# instalar.ps1 lo copia junto al servicio, en %LOCALAPPDATA%\LectioFuerza\servicio: se lanza desde ahi, nunca desde
# el repositorio.
#
# Solo ASCII a proposito: PowerShell 5.1 lee como cp1252 un .ps1 en UTF-8 sin BOM, y una tilde saldria rota.

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$Port = 11435
$TaskPath = '\Lectio\'
$OpenTask = 'Lectio fuerza - abrir el puerto'
$CloseTask = 'Lectio fuerza - cerrar el puerto'
$Python = Join-Path $PSScriptRoot '.venv\Scripts\python.exe'

$Host.UI.RawUI.WindowTitle = 'Lectio fuerza (cierra esta ventana para pararlo)'

function Stop-WithMessage([string]$Message) {
    Write-Host ''
    Write-Host $Message -ForegroundColor Red
    Write-Host 'Pulsa Intro para cerrar.'
    [void](Read-Host)
    exit 1
}

if (-not (Test-Path -LiteralPath $Python)) {
    Stop-WithMessage "No encuentro el servicio en $PSScriptRoot. Instalalo con pc\fuerza\instalar.ps1."
}

$Listening = @(Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue)
if ($Listening.Count -gt 0) {
    $Ids = ($Listening | ForEach-Object { $_.OwningProcess } | Sort-Object -Unique) -join ', '
    Stop-WithMessage ("Ya hay algo escuchando en el puerto $Port (proceso $Ids): seguramente el servicio, abierto " +
                      'en otra ventana.')
}

try {
    Start-ScheduledTask -TaskPath $TaskPath -TaskName $OpenTask
} catch {
    Stop-WithMessage ("No se pudo abrir el puerto ($($_.Exception.Message)). La tarea se pone una vez (pide " +
                      "administrador):`n    powershell -ExecutionPolicy Bypass -File pc\fuerza\instalar-acceso.ps1")
}

Write-Host 'Lectio fuerza: el puerto se abre para tu red local mientras esta ventana siga abierta.' -ForegroundColor Green
Write-Host 'Para pararlo todo, cierra la ventana o pulsa Ctrl+C: el puerto se cierra solo en unos segundos.'
Write-Host ''
Push-Location $PSScriptRoot
# 0 de partida: si Ctrl+C corta la ventana a mitad, no hay codigo que leer, y eso no es un fallo.
$Code = 0
try {
    & $Python -m fuerza serve
    $Code = $LASTEXITCODE
} finally {
    Pop-Location
    try { Start-ScheduledTask -TaskPath $TaskPath -TaskName $CloseTask } catch { }
}
if ($Code -ne 0) {
    Stop-WithMessage ("El servicio se paro con el codigo $Code. Lo que paso esta arriba y en " +
                      '%LOCALAPPDATA%\LectioFuerza\datos\servicio.log.')
}
