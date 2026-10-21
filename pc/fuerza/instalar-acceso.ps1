# El acceso a demanda del servicio de la fuerza de Lectio: pc/fuerza/README.md, seccion 6.
#
# Desde cualquier PowerShell, en la carpeta del repositorio (o de su copia); pide el solo el permiso de administrador:
#     powershell -ExecutionPolicy Bypass -File pc\fuerza\instalar-acceso.ps1           lo pone
#     powershell -ExecutionPolicy Bypass -File pc\fuerza\instalar-acceso.ps1 -Quitar   lo quita
#
# Deja el PC lo menos expuesto posible: el puerto 11435 solo esta abierto MIENTRAS el servicio escucha, y solo para
# la red local. En orden:
#   - Si el servicio esta arrancado, lo para: desde ahora se arranca con el acceso directo.
#   - Pone al dia el servicio instalado (instalar.ps1), con el lanzador del acceso directo (abrir.ps1).
#   - La regla del cortafuegos "Lectio fuerza (TCP 11435)", APAGADA: entrada, TCP 11435, perfil privado y solo desde
#     la subred local (LocalSubnet). Si ya habia una con ese nombre, la sustituye.
#   - Dos tareas programadas en \Lectio\, con privilegios de administrador, que el acceso directo lanza sin pedir
#     confirmacion. "abrir el puerto" espera (hasta 60 s) a que el servicio escuche en el 11435, enciende la regla
#     mientras escuche -la vuelve a encender en cada vuelta- y la apaga en cuanto deja de hacerlo; si se lanza otra
#     vez mientras vigila, para la vigilancia vieja y empieza otra. "cerrar el puerto" la apaga; corre tambien al
#     entrar en Windows, por si el PC se apago con el puerto abierto.
#   - "El servicio" es el Python con el que esta instalado (el "home" del pyvenv.cfg de su .venv, que es el que escucha:
#     el python.exe del .venv solo lo relanza) con "-m fuerza serve". La linea de ordenes la imita cualquier programa;
#     por eso tambien se mira el ejecutable, y la regla no se enciende con cualquier otro proceso escuchando en el
#     puerto. Si cambias el Python del servicio, vuelve a ejecutar este script: la tarea guarda el de ahora.
#   - El acceso directo "Lectio fuerza", en el menu Inicio y en el escritorio: abre el puerto y arranca el servicio en
#     su ventana; al cerrarla, el puerto se cierra solo.
#   - Quita el acceso de la carpeta Inicio que pone instalar-inicio.ps1, que lo arrancaba siempre al entrar en Windows.
#
# Lo que las tareas ejecutan va DENTRO de cada tarea y no en un fichero: un .ps1 en tu carpeta de usuario lo podria
# cambiar cualquier programa tuyo, y la tarea lo ejecutaria como administrador. El servicio, en cambio, corre siempre
# como tu usuario, sin privilegios.
#
# Solo ASCII a proposito: PowerShell 5.1 lee como cp1252 un .ps1 en UTF-8 sin BOM, y una tilde saldria rota.

param([switch]$Quitar)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$Port = 11435
$RuleName = 'Lectio fuerza (TCP 11435)'
$TaskPath = '\Lectio\'
$OpenTask = 'Lectio fuerza - abrir el puerto'
$CloseTask = 'Lectio fuerza - cerrar el puerto'
$LinkName = 'Lectio fuerza.lnk'

function Test-Admin {
    $Identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $Principal = New-Object Security.Principal.WindowsPrincipal($Identity)
    return $Principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
}

# Sin administrador, se vuelve a lanzar con el: Windows lo pregunta, y lo demas sale en la ventana nueva, que espera a
# que la leas. Asi da igual desde que ventana se lance.
if (-not (Test-Admin)) {
    $Arguments = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', "`"$PSCommandPath`"")
    if ($Quitar) { $Arguments += '-Quitar' }
    Write-Host 'Hace falta administrador: Windows te lo va a preguntar, y lo demas sale en la ventana nueva.'
    try {
        Start-Process -FilePath 'powershell.exe' -Verb RunAs -ArgumentList $Arguments
    } catch {
        Write-Host "No se ha hecho: no se concedio el permiso de administrador ($($_.Exception.Message))." -ForegroundColor Red
        exit 1
    }
    exit 0
}

function Wait-Reader {
    Write-Host ''
    Write-Host 'Pulsa Intro para cerrar esta ventana.'
    [void](Read-Host)
}

function Fail([string]$Message) {
    Write-Host ''
    Write-Host "No se ha hecho: $Message" -ForegroundColor Red
    Wait-Reader
    exit 1
}

# Los procesos del servicio que escuchan en el puerto: los de "python -m fuerza serve", y no cualquiera.
function Get-ServiceProcessIds {
    $Ids = @(Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue |
        ForEach-Object { $_.OwningProcess } | Sort-Object -Unique)
    $Found = @()
    foreach ($Id in $Ids) {
        $Process = Get-CimInstance Win32_Process -Filter "ProcessId=$Id" -ErrorAction SilentlyContinue
        if ($Process -and $Process.CommandLine -like '*-m fuerza serve*') { $Found += $Id }
    }
    return $Found
}

# El Python que escucha cuando corre el servicio instalado: el "home" del pyvenv.cfg de su .venv, mas python.exe. El
# python.exe del .venv no es el: solo lo relanza con el entorno del .venv. $null si no se encuentra.
function Get-ServicePython([string]$Venv) {
    $Config = Join-Path $Venv 'pyvenv.cfg'
    foreach ($Line in @(Get-Content -LiteralPath $Config -Encoding UTF8 -ErrorAction SilentlyContinue)) {
        if ($Line -match '^\s*home\s*=\s*(.+?)\s*$') {
            $Python = Join-Path $Matches[1] 'python.exe'
            if (Test-Path -LiteralPath $Python -PathType Leaf) { return $Python }
        }
    }
    return $null
}

# Lo que ejecuta la tarea de abrir, con el Python del servicio escrito dentro: va en la propia tarea, no en un fichero.
# La regla se enciende solo si todo lo que escucha en el puerto es el servicio -ese Python con "-m fuerza serve"-, y
# se vuelve a encender en cada vuelta: si la ventana se cierra y se abre otra enseguida, la tarea de cerrar de la vieja
# puede apagarla cuando ya escucha el servicio nuevo, y entonces esta la vuelve a encender (New-TaskSettings dice por
# que la nueva sustituye a la vieja).
function New-WatchScript([string]$ServicePython) {
    $Watch = @'
$ErrorActionPreference = 'SilentlyContinue'
$Rule = 'Lectio fuerza (TCP 11435)'
$Python = '__SERVICE_PYTHON__'
function Test-Listening {
    $Ids = @(Get-NetTCPConnection -LocalPort 11435 -State Listen | ForEach-Object { $_.OwningProcess } | Sort-Object -Unique)
    $Service = $false
    foreach ($Id in $Ids) {
        $Process = Get-CimInstance Win32_Process -Filter "ProcessId=$Id"
        if (-not $Process) { continue }
        if ($Process.ExecutablePath -ne $Python -or $Process.CommandLine -notlike '*-m fuerza serve*') { return $false }
        $Service = $true
    }
    return $Service
}
$Deadline = (Get-Date).AddSeconds(60)
while (-not (Test-Listening) -and (Get-Date) -lt $Deadline) { Start-Sleep -Seconds 1 }
while (Test-Listening) {
    Enable-NetFirewallRule -DisplayName $Rule
    Start-Sleep -Seconds 5
}
Disable-NetFirewallRule -DisplayName $Rule
'@
    return $Watch.Replace("'__SERVICE_PYTHON__'", "'" + $ServicePython.Replace("'", "''") + "'")
}

# Los ajustes de una tarea: sin tope de tiempo (una sesion larga no debe dejar de vigilarse) y tambien con el portatil
# a bateria. Una segunda vez mientras corre la primera se ignora (IgnoreNew), menos en la de abrir (-StopExisting): ahi
# para la vieja y empieza otra. Si la ventana se cierra y se abre enseguida, la vigilancia vieja puede mirar justo en el
# hueco entre los dos servicios y acabar apagando la regla; con IgnoreNew la nueva ya se habria ignorado, y el puerto
# quedaria cerrado toda la sesion. StopExisting no esta en el enumerado de New-ScheduledTaskSettingsSet de PowerShell
# 5.1 (solo Parallel, Queue e IgnoreNew: con el nombre, el script se pararia), pero el Programador de tareas lo admite:
# es el 3, TASK_INSTANCES_STOP_EXISTING, y se pone en la propiedad del objeto.
function New-TaskSettings([switch]$StopExisting) {
    $TaskSettings = @{
        AllowStartIfOnBatteries    = $true
        DontStopIfGoingOnBatteries = $true
        ExecutionTimeLimit         = [TimeSpan]::Zero
        MultipleInstances          = 'IgnoreNew'
    }
    $Settings = New-ScheduledTaskSettingsSet @TaskSettings
    if ($StopExisting) { $Settings.CimInstanceProperties.Item('MultipleInstances').Value = 3 }
    return $Settings
}

try {
    if (-not $env:LOCALAPPDATA) { Fail 'no esta definida la variable LOCALAPPDATA.' }
    $Dest = Join-Path $env:LOCALAPPDATA 'LectioFuerza\servicio'
    $Links = @(
        (Join-Path ([Environment]::GetFolderPath('Programs')) $LinkName),
        (Join-Path ([Environment]::GetFolderPath('Desktop')) $LinkName)
    )
    $StartupLink = Join-Path ([Environment]::GetFolderPath('Startup')) $LinkName

    if ($Quitar) {
        foreach ($Name in @($OpenTask, $CloseTask)) {
            if (Get-ScheduledTask -TaskPath $TaskPath -TaskName $Name -ErrorAction SilentlyContinue) {
                Unregister-ScheduledTask -TaskPath $TaskPath -TaskName $Name -Confirm:$false
                Write-Host "Quitada la tarea: $Name"
            }
        }
        $Rules = @(Get-NetFirewallRule -DisplayName $RuleName -ErrorAction SilentlyContinue)
        if ($Rules.Count -gt 0) {
            $Rules | Remove-NetFirewallRule
            Write-Host "Quitada la regla del cortafuegos: $RuleName"
        }
        foreach ($Link in $Links) {
            if (Test-Path -LiteralPath $Link) {
                Remove-Item -LiteralPath $Link
                Write-Host "Quitado: $Link"
            }
        }
        Write-Host 'El servicio instalado y tus datos siguen donde estaban. Sin la regla, la tableta ya no llega al PC.'
        Wait-Reader
        exit 0
    }

    # El servicio tiene que estar instalado en la carpeta de este mismo usuario: es la que lanza el acceso directo.
    # Con una cuenta de administrador distinta de la tuya, esta carpeta seria la de esa cuenta, y aqui se nota.
    if (-not (Test-Path -LiteralPath (Join-Path $Dest '.venv\Scripts\python.exe'))) {
        Fail ("no encuentro el servicio instalado en $Dest. Instalalo antes, en una PowerShell normal:`n" +
              '    powershell -ExecutionPolicy Bypass -File pc\fuerza\instalar.ps1')
    }

    $Running = @(Get-ServiceProcessIds)
    if ($Running.Count -gt 0) {
        Write-Host "Paro el servicio que estaba arrancado (proceso $($Running -join ', ')): desde ahora se abre con el acceso directo."
        foreach ($Id in $Running) { Stop-Process -Id $Id -Force }
        Start-Sleep -Seconds 2
    }

    Write-Host 'Pongo al dia el servicio instalado...'
    & (Join-Path $PSScriptRoot 'instalar.ps1') -SinPistas
    if ($LASTEXITCODE -ne 0) { Fail 'no se pudo poner al dia el servicio: el motivo esta justo arriba.' }
    # Despues de instalar.ps1, que rehace el .venv si su Python ya no arranca: el de ahora es el que escuchara.
    $ServicePython = Get-ServicePython (Join-Path $Dest '.venv')
    if (-not $ServicePython) { Fail "no encuentro el Python del servicio en el home de $Dest\.venv\pyvenv.cfg." }
    Write-Host "El servicio corre con $ServicePython"

    # La regla, apagada: solo la enciende la tarea de abrir, mientras el servicio escucha.
    Get-NetFirewallRule -DisplayName $RuleName -ErrorAction SilentlyContinue | Remove-NetFirewallRule
    $Rule = @{
        DisplayName   = $RuleName
        Description   = 'Lectio: el servicio de la fuerza. La enciende el acceso directo y se apaga sola al pararlo.'
        Direction     = 'Inbound'
        Action        = 'Allow'
        Protocol      = 'TCP'
        LocalPort     = $Port
        Profile       = 'Private'
        RemoteAddress = 'LocalSubnet'
        Enabled       = 'False'
    }
    New-NetFirewallRule @Rule | Out-Null
    Write-Host "Regla del cortafuegos: $RuleName (apagada; solo red privada y subred local)"

    # Lo que hacen las dos tareas, como texto: va codificado dentro de cada una (-EncodedCommand), no en un fichero.
    $Watch = New-WatchScript $ServicePython
    $Close = @'
Disable-NetFirewallRule -DisplayName 'Lectio fuerza (TCP 11435)' -ErrorAction SilentlyContinue
'@

    function New-HiddenAction([string]$Script) {
        $Encoded = [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($Script))
        $Arguments = "-NoProfile -NonInteractive -WindowStyle Hidden -EncodedCommand $Encoded"
        return New-ScheduledTaskAction -Execute 'powershell.exe' -Argument $Arguments
    }

    $User = "$env:USERDOMAIN\$env:USERNAME"
    $Principal = New-ScheduledTaskPrincipal -UserId $User -LogonType Interactive -RunLevel Highest
    $Open = @{
        TaskPath    = $TaskPath
        TaskName    = $OpenTask
        Action      = (New-HiddenAction $Watch)
        Principal   = $Principal
        Settings    = (New-TaskSettings -StopExisting)
        Description = 'Lectio fuerza: abre el puerto 11435 mientras el servicio escucha, y lo cierra cuando deja de hacerlo.'
        Force       = $true
    }
    Register-ScheduledTask @Open | Out-Null
    $Shut = @{
        TaskPath    = $TaskPath
        TaskName    = $CloseTask
        Action      = (New-HiddenAction $Close)
        Trigger     = (New-ScheduledTaskTrigger -AtLogOn -User $User)
        Principal   = $Principal
        Settings    = (New-TaskSettings)
        Description = 'Lectio fuerza: cierra el puerto 11435. Tambien al entrar en Windows.'
        Force       = $true
    }
    Register-ScheduledTask @Shut | Out-Null
    Write-Host "Tareas programadas: $TaskPath$OpenTask y $TaskPath$CloseTask"

    if (Test-Path -LiteralPath $StartupLink) {
        Remove-Item -LiteralPath $StartupLink
        Write-Host "Quitado el arranque al entrar en Windows: $StartupLink"
    }

    $Launcher = Join-Path $Dest 'abrir.ps1'
    $PowerShell = Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0\powershell.exe'
    $Shell = New-Object -ComObject WScript.Shell
    foreach ($Link in $Links) {
        $Shortcut = $Shell.CreateShortcut($Link)
        $Shortcut.TargetPath = $PowerShell
        $Shortcut.Arguments = "-NoProfile -ExecutionPolicy Bypass -File `"$Launcher`""
        $Shortcut.WorkingDirectory = $Dest
        $Shortcut.Description = 'Lectio: el servicio de la fuerza, a demanda. Cierra su ventana para pararlo.'
        $Shortcut.Save()
        Write-Host "Acceso directo: $Link"
    }

    Write-Host ''
    Write-Host 'Hecho. Para usarlo, "Lectio fuerza" en el menu Inicio o en el escritorio.' -ForegroundColor Green
    Write-Host 'Abre una ventana con el servicio; cierrala (o Ctrl+C) para pararlo todo. De fabrica va por el cable USB:'
    Write-Host 'el PC no abre ningun puerto a la red, y en la tableta El PC es 127.0.0.1:11435. Por la wifi, con'
    Write-Host 'abrir.ps1 -Wifi, la regla y las tareas abren el puerto solo mientras el servicio escucha.'
    Wait-Reader
} catch {
    Fail $_.Exception.Message
}
