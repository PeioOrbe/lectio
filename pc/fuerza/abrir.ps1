# Lectio fuerza, a demanda: arranca el servicio en esta ventana y, al cerrarla, se para todo. README seccion 6.
#
# Por el cable USB, que es lo de fabrica: el servicio escucha solo en 127.0.0.1 -el PC no abre ningun puerto a la
# red, cambie lo que cambie el cortafuegos- y esta ventana monta con adb el tunel que lleva el 127.0.0.1:11435 de la
# tableta al del PC ("adb reverse"); lo vuelve a montar si se desconecta y se reconecta el cable, y lo quita al
# acabar. En la tableta, El PC es 127.0.0.1:11435. Hace falta la depuracion USB de la tableta autorizada en este PC.
#
# Con -Wifi, por la red de casa: el servicio escucha en todas las interfaces, y abrir y cerrar el puerto lo hacen las
# dos tareas programadas que dejo instalar-acceso.ps1. La de abrir vigila: en cuanto el servicio deja de escuchar
# -se cierre la ventana, se pulse Ctrl+C o se caiga-, apaga la regla. En la tableta, El PC es la IP del PC.
#
# Lo lanza el acceso directo "Lectio fuerza" que pone instalar-acceso.ps1, y corre como tu usuario, sin privilegios.
# instalar.ps1 lo copia junto al servicio, en %LOCALAPPDATA%\LectioFuerza\servicio: se lanza desde ahi, nunca desde
# el repositorio.
#
# Solo ASCII a proposito: PowerShell 5.1 lee como cp1252 un .ps1 en UTF-8 sin BOM, y una tilde saldria rota.

param([switch]$Wifi)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$Port = 11435
$TaskPath = '\Lectio\'
$OpenTask = 'Lectio fuerza - abrir el puerto'
$CloseTask = 'Lectio fuerza - cerrar el puerto'
$Python = Join-Path $PSScriptRoot '.venv\Scripts\python.exe'
# Cada cuanto se mira si hay una tableta nueva por el cable (o si se desconecto).
$TunnelCheckSeconds = 3

$Host.UI.RawUI.WindowTitle = 'Lectio fuerza (cierra esta ventana para pararlo)'

function Stop-WithMessage([string]$Message) {
    Write-Host ''
    Write-Host $Message -ForegroundColor Red
    Write-Host 'Pulsa Intro para cerrar.'
    [void](Read-Host)
    exit 1
}

# Un programa de fuera, sin que su salida de error corte el script: en PowerShell 5.1, con 'Stop', redirigirla la
# convierte en un error (adb avisa por ahi de cosas normales, como que arranca su servidor). Devuelve lo que escribio.
function Invoke-Native([string]$Exe, [string[]]$Arguments) {
    $ErrorActionPreference = 'Continue'
    $Output = & $Exe @Arguments 2>$null
    return ,@($Output)
}

# adb del SDK de Android: el de ANDROID_HOME o ANDROID_SDK_ROOT, el de la carpeta de fabrica de Android Studio o el
# del PATH. null si no hay ninguno.
function Find-Adb {
    $Candidates = @()
    foreach ($Root in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT)) {
        if ($Root) { $Candidates += (Join-Path $Root 'platform-tools\adb.exe') }
    }
    if ($env:LOCALAPPDATA) { $Candidates += (Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe') }
    foreach ($Candidate in $Candidates) {
        if (Test-Path -LiteralPath $Candidate) { return $Candidate }
    }
    $Command = Get-Command adb -ErrorAction SilentlyContinue
    if ($Command) { return $Command.Source }
    return $null
}

# Las tabletas conectadas por el cable, con su estado: device (lista), unauthorized (falta aceptar en su pantalla la
# depuracion de este PC) u offline.
function Get-UsbDevices([string]$Adb) {
    $Devices = @{}
    foreach ($Line in (Invoke-Native $Adb @('devices'))) {
        if ($Line -match '^(\S+)\s+(device|unauthorized|offline)\s*$') { $Devices[$Matches[1]] = $Matches[2] }
    }
    return $Devices
}

# Que cada tableta lista tenga su tunel, y olvidar las que ya no estan. Avisa una vez por cambio, no en cada vuelta.
function Update-Tunnels([string]$Adb, [hashtable]$Tunnels, [hashtable]$Warned) {
    $Devices = Get-UsbDevices $Adb
    foreach ($Serial in @($Devices.Keys)) {
        $State = $Devices[$Serial]
        if ($State -eq 'device' -and -not $Tunnels.ContainsKey($Serial)) {
            [void](Invoke-Native $Adb @('-s', $Serial, 'reverse', "tcp:$Port", "tcp:$Port"))
            if ($LASTEXITCODE -eq 0) {
                $Tunnels[$Serial] = $true
                Write-Host "Tableta $Serial conectada por el cable: tunel listo." -ForegroundColor Green
            }
        } elseif ($State -eq 'unauthorized' -and -not $Warned.ContainsKey($Serial)) {
            $Warned[$Serial] = $true
            Write-Host "Tableta $Serial sin autorizar: acepta en su pantalla la depuracion USB de este PC." -ForegroundColor Yellow
        }
    }
    foreach ($Serial in @($Tunnels.Keys)) {
        if ($Devices[$Serial] -ne 'device') {
            $Tunnels.Remove($Serial)
            Write-Host "Tableta $Serial desconectada: el tunel se vuelve a montar al conectarla." -ForegroundColor Yellow
        }
    }
    foreach ($Serial in @($Warned.Keys)) {
        if ($Devices[$Serial] -ne 'unauthorized') { $Warned.Remove($Serial) }
    }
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

$Adb = $null
if ($Wifi) {
    try {
        Start-ScheduledTask -TaskPath $TaskPath -TaskName $OpenTask
    } catch {
        Stop-WithMessage ("No se pudo abrir el puerto ($($_.Exception.Message)). La tarea se pone una vez (pide " +
                          "administrador):`n    powershell -ExecutionPolicy Bypass -File pc\fuerza\instalar-acceso.ps1")
    }
    $ServiceArgs = @('-m', 'fuerza', 'serve')
    Write-Host 'Lectio fuerza, por la wifi: el puerto se abre para tu red local mientras esta ventana siga abierta.' -ForegroundColor Green
    Write-Host 'Para pararlo todo, cierra la ventana o pulsa Ctrl+C: el puerto se cierra solo en unos segundos.'
} else {
    $Adb = Find-Adb
    if (-not $Adb) {
        Stop-WithMessage ('No encuentro adb, y sin el no hay tunel por el cable. Instala las platform-tools del SDK de ' +
                          'Android, o define ANDROID_HOME. Para usar la wifi: abrir.ps1 -Wifi.')
    }
    $ServiceArgs = @('-m', 'fuerza', 'serve', '--host', '127.0.0.1')
    Write-Host 'Lectio fuerza, por el cable USB: el PC no abre ningun puerto a la red.' -ForegroundColor Green
    Write-Host 'En la tableta, El PC es 127.0.0.1:11435. Para pararlo todo, cierra la ventana o pulsa Ctrl+C.'
}
Write-Host ''

# 0 de partida: si Ctrl+C corta la ventana a mitad, no hay codigo que leer, y eso no es un fallo.
$Code = 0
$Tunnels = @{}
$Warned = @{}
$Service = Start-Process -FilePath $Python -ArgumentList $ServiceArgs -WorkingDirectory $PSScriptRoot -NoNewWindow -PassThru
# Sin pedir el handle ahora, ExitCode sale vacio al acabar (una rareza de Start-Process -PassThru).
$null = $Service.Handle
try {
    while (-not $Service.HasExited) {
        if ($Adb) {
            try { Update-Tunnels $Adb $Tunnels $Warned } catch { }
        }
        Start-Sleep -Seconds $TunnelCheckSeconds
    }
    $Code = $Service.ExitCode
} finally {
    # Con Ctrl+C el servicio tambien lo recibe y se cierra en orden: se le dan unos segundos antes de forzarlo.
    if (-not $Service.WaitForExit(5000)) { [void](Invoke-Native 'taskkill.exe' @('/PID', "$($Service.Id)", '/T', '/F')) }
    foreach ($Serial in @($Tunnels.Keys)) { [void](Invoke-Native $Adb @('-s', $Serial, 'reverse', '--remove', "tcp:$Port")) }
    if ($Wifi) {
        try { Start-ScheduledTask -TaskPath $TaskPath -TaskName $CloseTask } catch { }
    }
}
if ($Code -ne 0) {
    Stop-WithMessage ("El servicio se paro con el codigo $Code. Lo que paso esta arriba y en " +
                      '%LOCALAPPDATA%\LectioFuerza\datos\servicio.log.')
}
