# El servicio de la fuerza, en tu PC

Un programa pequeño en Python que corre en tu PC y recibe lo que graba la tableta en la sección de **Fuerza** de
Lectio: el vídeo en directo por la red de casa y, si el directo falló, la grabación entera cuando la tableta la sube.
Lo guarda en el PC y le contesta a la tableta «recibido». Cuando la tableta se lo pide, corta de ahí **un clip de
cada serie**, que se queda en tu PC para verlo (§7).

**Desde la capa C1, analiza el vídeo con la gráfica**: reconoce el ejercicio por la postura (RTMPose) y cuenta las
repeticiones, en directo mientras grabas y otra vez, entera, cada grabación que la tableta le sube. Es un detector
**sin calibrar**: sus cifras son suposiciones hasta que se ajusten con tus primeras sesiones (capa C2). **Desde la
capa C2a lee también la carga**, por el grosor de los discos: con la barra quieta en los soportes mide el ancho de cada
pila, con el diámetro de los discos como regla, y lo compara con las medidas que escribiste una vez en la tableta
(«Discos y peso corporal»: el diámetro y el grosor de cada disco). Sin calibrar casi nunca está seguro de una carga
nueva, y la tableta te la pregunta; de que los discos **no han cambiado** desde la serie anterior sí suele estarlo, y
entonces la tableta no pregunta. **Desde la C2 (segunda entrega) mide de cada rep lo que el plano frontal deja ver**: el
recorrido y la velocidad de la subida, con el disco de 20 kg en los soportes como escala —sin su diámetro en «Discos y
peso corporal», nada—, y si llegó arriba (y abajo, en las dominadas). **Lo que no mide**: la profundidad de la
sentadilla ni la barra al pecho, que no se ven de frente; y no juzga nada. Sin la gráfica o sin sus modelos, **no
analiza** y lo dice al arrancar:
graba, guarda y corta clips igual. Para probar la tableta sin él está el modo de prueba (§8), que no mide nada. **Lo
que no hace nunca**: mandar nada fuera de tu red local, telemetría o tocar Ollama, que sigue en su puerto 11434 como
lo dejó la fase 9. Escucha en el **11435**.

El contrato con la tableta está en [`protocol.md`](protocol.md).

Todo lo de abajo es para **PowerShell** de Windows. Cada orden va en su línea: PowerShell 5.1 no acepta `&&`.

---

## 1. Instalar

Hace falta Python 3.13 con el lanzador `py` (el instalador de python.org lo trae). `py -0` tiene que listar la 3.13.

Desde la carpeta del repositorio:

```powershell
powershell -ExecutionPolicy Bypass -File pc\fuerza\instalar.ps1
```

Copia el servicio a `%LOCALAPPDATA%\LectioFuerza\servicio\` y crea **allí** su propio `.venv` con las versiones
fijadas de `requirements.txt`: aiohttp y PyAV (`av`), que es lo que corta los clips y trae su propio FFmpeg (la
primera vez son unos 30 MB de descarga). Al acabar comprueba que los dos se importan. El servicio no corre nunca desde
el repositorio: una rama o un worktree se borran al fusionar, y el servicio se quedaría sin código.

Después instala **lo del detector**, con las versiones fijadas de `requirements-detector.txt` —onnxruntime con CUDA y
cuDNN para la gráfica NVIDIA, OpenCV y rtmlib: la primera vez, **unos 1,3 GB**—, y baja **una vez** sus dos modelos
(unos 145 MB, los de OpenMMLab, fijados por URL y SHA-256) a `servicio\.venv\modelos`. Al acabar dice si este PC
analizará y, si no, por qué. Si algo de esto falla, el servicio se instala igual y no analiza. El servicio no baja
nada mientras analiza.

**Para actualizarlo** tras un cambio en `pc/fuerza/`, para el servicio (§6) y vuelve a ejecutar `instalar.ps1`. Tus
datos no se tocan: están en otra carpeta (§7).

## 2. La primera vez: arrancarlo a mano y apuntar el token

```powershell
cd $env:LOCALAPPDATA\LectioFuerza\servicio
.\.venv\Scripts\python.exe -m fuerza serve
```

La primera vez enseña una línea `TOKEN NUEVO: …`. **Escríbelo en la tableta**, en Fuerza → El PC, junto con la
dirección del PC (§4). Es lo que impide que cualquier otro aparato de tu red le mande cosas al servicio.

Si no lo apuntaste, en otra consola:

```powershell
cd $env:LOCALAPPDATA\LectioFuerza\servicio
.\.venv\Scripts\python.exe -m fuerza token
```

Al arrancar dice también si analiza: `Analiza con la gráfica: fuerza-…` o `NO ANALIZA: …` con el motivo (faltan los
modelos, no encuentra la gráfica…). Lo mismo queda en `servicio.log`. Para saberlo sin arrancarlo:
`.\.venv\Scripts\python.exe -m fuerza models --check`.

El servicio se para con **Ctrl+C**. Si Windows pregunta si deja a Python acceder a la red, lo correcto es marcar solo
**redes privadas**; si cierras ese aviso o le das a Cancelar, Windows crea reglas de **bloqueo** que hay que borrar
(§3).

Para cambiar el token: para el servicio, borra `token.txt` (§7), arráncalo otra vez y vuelve a emparejar la tableta.

## 3. El cortafuegos

**Con el acceso a demanda (§6.1), que es lo recomendado, la regla la pone `instalar-acceso.ps1`** y no hace falta lo
de este párrafo: se queda apagada, y solo se enciende mientras el servicio escucha. Si prefieres el servicio siempre
arrancado (§6.2), en una PowerShell **como administrador**, una regla por **puerto**, solo para el perfil **privado** y
solo desde tu **subred local**:

```powershell
New-NetFirewallRule -DisplayName "Lectio fuerza (TCP 11435)" -Direction Inbound -Action Allow -Protocol TCP -LocalPort 11435 -Profile Private -RemoteAddress LocalSubnet
```

Por puerto y no por programa porque el `pythonw.exe` del `.venv` relanza el Python del sistema, y una regla para el
del `.venv` no se aplicaría. Solo privado porque en una red pública (un bar, un tren) no debe entrar nadie, y solo la
subred local porque la tableta está en tu misma red: si la del router de la tableta fuera otra (algunas redes de
invitados o en malla lo hacen), la tableta no llegaría, y entonces hay que quitar `-RemoteAddress LocalSubnet`.

**Que la red de casa sea privada.** Mira la categoría de la conexión que usa el PC:

```powershell
Get-NetConnectionProfile
```

Si en `NetworkCategory` pone `Public`, cámbiala (como administrador; el nombre es el `InterfaceAlias` que salió
arriba, por ejemplo `Ethernet`):

```powershell
Set-NetConnectionProfile -InterfaceAlias "Ethernet" -NetworkCategory Private
```

**Que la red privada admita conexiones entrantes.** Windows tiene un interruptor que gana a cualquier regla, también
a la de Lectio: Seguridad de Windows → Firewall y protección de red → Red privada → «Bloquear todas las conexiones
entrantes, incluidas las de la lista de aplicaciones permitidas». Encendido, la tableta no llega por la wifi aunque la
regla esté bien (era lo que pasaba en el PC del usuario el 22-10-2026). Para verlo sin abrir nada:

```powershell
Get-NetFirewallProfile -Name Private | Format-Table Name, Enabled, DefaultInboundAction, AllowInboundRules
```

`AllowInboundRules` tiene que decir `True` (o estar sin configurar); con `False`, está ese interruptor encendido.

**Las reglas de bloqueo que deja un aviso descartado.** Un bloqueo gana a cualquier permiso, así que mira si las hay:

```powershell
Get-NetFirewallRule -Direction Inbound -Action Block | Where-Object DisplayName -like "*python*" | Format-Table DisplayName, Profile, Enabled
```

Si sale alguna, bórralas (como administrador):

```powershell
Get-NetFirewallRule -Direction Inbound -Action Block | Where-Object DisplayName -like "*python*" | Remove-NetFirewallRule
```

**Norton.** Si Norton lleva el cortafuegos del PC, las reglas de Windows pueden no ser las que mandan: en los ajustes
del cortafuegos de Norton, permite las conexiones **entrantes** al puerto **TCP 11435** desde tu red local.

**La VPN.** El PC tiene un adaptador de VPN (en `10.2.0.2`). Con la VPN encendida, la tableta tiene que poder seguir
llegando al PC por la red de casa: activa en la VPN la opción de permitir la red local (en muchas se llama «permitir
conexiones LAN»), sobre todo si usas su *kill switch*. Por esa misma VPN el servicio **no** admite la red `10.0.0.0/8`
entera (§5).

## 4. La dirección del PC

```powershell
ipconfig
```

Busca el adaptador de tu red de casa —«Adaptador de Ethernet Ethernet» o «Adaptador de LAN inalámbrica Wi-Fi»— y su
«Dirección IPv4», por ejemplo `192.168.1.39`. No la de la VPN (`10.2.0.2`) ni la de un `vEthernet`.

En la tableta, Fuerza → El PC: `http://192.168.1.39:11435` (sin el puerto también vale: es el de por defecto) y el
token. «Probar conexión» tiene que decir «El PC responde».

Para comprobarlo desde el propio PC:

```powershell
Invoke-RestMethod http://127.0.0.1:11435/v1/hello
```

Contesta `service: lectio-fuerza` y `authorized: False` (sin token no está autorizado; con el de la tableta, sí).

Si la IP del PC cambia de un día para otro, la tableta deja de encontrarlo: en el router puedes reservarle siempre la
misma (una «reserva DHCP»).

## 5. Si tu red de casa no es 192.168.x.x

El servicio solo atiende a `192.168.0.0/16` y al propio PC, y a cualquier otra dirección le contesta `403` sin mirar
nada más. Si tu red es otra (`10.0.0.x`, `172.16.x.x`…), añádela con `LECTIO_FUERZA_ALLOW`, en CIDR y separadas por
comas:

```powershell
setx LECTIO_FUERZA_ALLOW "10.0.0.0/24"
```

`setx` vale para los programas que arranquen **después**: cierra la consola y reinicia el servicio. Un valor que no es
una red hace que el servicio **no arranque** y diga por qué, en la consola y en `servicio.log`. Añade solo tu red:
nunca `10.0.0.0/8` entero, que incluye la VPN.

Las peticiones rechazadas quedan apuntadas en `servicio.log` con la dirección que las hizo: si la tableta no conecta,
es lo primero que hay que mirar.

## 6. Arrancarlo: a demanda o siempre

### 6.1 A demanda (recomendado)

El servicio solo corre mientras lo usas. Una sola vez, desde cualquier PowerShell y en la carpeta del repositorio
(pide él solo el permiso de administrador, y lo demás sale en una ventana que espera a que la leas):

```powershell
powershell -ExecutionPolicy Bypass -File pc\fuerza\instalar-acceso.ps1
```

Para el servicio si está arrancado, lo pone al día (`instalar.ps1`), deja la regla del cortafuegos **apagada**
(privada y solo desde la subred local), dos tareas programadas en `\Lectio\` que la encienden y la apagan sin pedir
confirmación, y el acceso directo **«Lectio fuerza»** en el menú Inicio y en el escritorio. Y quita el de la carpeta
Inicio (§6.2), si lo había. Para actualizar el servicio después de un cambio, basta con volver a ejecutarlo.

Para usarlo: **abre «Lectio fuerza»**. Sale una ventana con el servicio; **para pararlo todo, cierra la ventana** (o
Ctrl+C). Hay dos maneras de que la tableta llegue al PC:

- **Por el cable USB, que es lo de fábrica, y el PC no abre nada a la red.** El servicio escucha solo en `127.0.0.1`,
  y la ventana monta con `adb` el túnel que lleva el `127.0.0.1:11435` de la tableta al del PC (`adb reverse`); lo
  vuelve a montar si desconectas y reconectas el cable, y lo quita al acabar. En la tableta, Fuerza → El PC es
  `127.0.0.1:11435`. Hace falta `adb` (las *platform-tools* del SDK de Android; lo busca en `ANDROID_HOME`, en la carpeta
  de Android Studio y en el `PATH`) y la depuración USB de la tableta autorizada en este PC. Ni la regla del cortafuegos,
  ni Norton, ni la VPN entran en juego: nada viene de la red.
- **Por la wifi**, lanzando el lanzador con `-Wifi` (`abrir.ps1 -Wifi` en la carpeta del servicio, o añadiéndolo al
  acceso directo). El servicio escucha en todas las interfaces y **el puerto 11435 solo está abierto mientras escucha**:
  lo vigila la tarea de abrir, que enciende la regla cuando ve escuchar al servicio —y solo a él: el Python con el que
  se instaló, con `-m fuerza serve`; con cualquier otro programa escuchando en el puerto no la enciende— y la apaga en
  cuanto deja de escuchar —también si la ventana se cierra de golpe o el servicio se cae—, y la otra la vuelve a apagar
  al entrar en Windows. Antes hay que dejar entrar esa conexión en lo que la bloquee: «Bloquear todas las conexiones
  entrantes» de la red privada de Windows, el cortafuegos de Norton y, con una VPN con *kill switch*, su opción de
  permitir la red local (§3).

- **Por qué tareas programadas**: encender una regla del cortafuegos pide administrador. Con las tareas, eso se
  concede una vez, aquí, y el servicio corre siempre como tu usuario, sin privilegios. Lo que hacen va **dentro** de
  cada tarea y no en un fichero de tu carpeta, que podría cambiar cualquier programa tuyo. Por lo mismo, la de abrir
  guarda dentro el Python con el que se instaló el servicio: **si cambias de Python** (otra versión u otra carpeta),
  vuelve a ejecutar `instalar-acceso.ps1`, o la tarea no reconocerá el servicio y el puerto no se abrirá.
- **Quitarlo todo** (las tareas, la regla y los accesos directos; el servicio y tus datos se quedan), como
  administrador: `powershell -ExecutionPolicy Bypass -File pc\fuerza\instalar-acceso.ps1 -Quitar`.

### 6.2 Siempre, al entrar en Windows

```powershell
powershell -ExecutionPolicy Bypass -File pc\fuerza\instalar-inicio.ps1
```

Con la regla del cortafuegos de §3. Crea el acceso directo **«Lectio fuerza»** en tu carpeta Inicio
(`shell:startup`), que lanza `pythonw.exe -m fuerza serve` del `.venv` instalado, sin ventana, cada vez que entras en
Windows. No pide administrador. Para arrancarlo ahora sin cerrar sesión, haz doble clic en él (o `Invoke-Item` con su
ruta, que el script te escribe).

- **Quitarlo**: borra el acceso directo (Win+R → `shell:startup`) o ejecuta el script con `-Quitar`.
- **Pararlo**: en el Administrador de tareas, los procesos de Python (`pythonw.exe`); o, en PowerShell, el que
  escucha en el puerto:

  ```powershell
  Get-NetTCPConnection -LocalPort 11435 -State Listen | ForEach-Object { Stop-Process -Id $_.OwningProcess }
  ```

- **¿Está arrancado?** `Invoke-RestMethod http://127.0.0.1:11435/v1/hello`.

Sin consola no hay dónde enseñar nada: lo que pasa queda en `servicio.log` (§7). La primera vez arráncalo a mano
(§2), que es cuando se ve el token.

## 7. Dónde guarda

Todo en `%LOCALAPPDATA%\LectioFuerza\datos\` (en el Explorador: Win+R → `%LOCALAPPDATA%\LectioFuerza\datos`):

| Qué | Para qué |
|---|---|
| `token.txt` | el token |
| `servicio.log` | el registro del servicio: arranques, peticiones, rechazos por red y errores. Hasta cuatro ficheros de 1 MB. **No** lleva el token |
| `sessions\<id>\live-1.lfz`, `live-2.lfz`… | lo que llegó por cada conexión del directo de esa sesión (una por reconexión) |
| `sessions\<id>\upload.lfz` | la grabación entera, si la tableta la subió |
| `sessions\<id>\upload.ok` | que `upload.lfz` está entera: su tamaño y su SHA-256 cuadraron con los de la tableta |
| `sessions\<id>\analysis.jsonl`, `analysis.ok` | lo que vio el detector en `upload.lfz` (las repeticiones y las lecturas de los discos, una por línea), y de qué subida es; la tableta lo recoge y lo pone en lugar de lo que vio en directo |
| `sessions\<id>\log.jsonl` | una línea por cosa que pasó en esa sesión: conexiones, huecos, paradas, subidas, clips, borrados, errores |
| `clips\<id>\20261017_191233-serie-01.mp4`… | el clip de cada serie: un MP4 con la fecha y la hora de la sesión (las de tu PC) y el número de la serie |

Los `.lfz` no son MP4: son el formato de Lectio (`protocol.md` §1), que aguanta un corte de luz a mitad de sesión. No
los abre un reproductor; los lee el detector.

**Los clips sí son MP4**, y se ven de pie con cualquier reproductor: abre la carpeta `clips` y la de la sesión. Cada
uno va de 3 s 🟦 antes de la serie a 3 s después; es el vídeo tal como lo grabó la tableta, sin recodificar. La
tableta los pide para enseñártelos, pero **no los guarda ni los borra nunca**: son tuyos, y solo se van si los borras
tú.

Ocupan: a 8 Mbps, unos **3,6 GB por hora** de sesión. **La grabación entera de una sesión** —sus `.lfz`,
`upload.ok` y su análisis— **se borra solo cuando la tableta lo pide**, y la tableta solo lo pide cuando el registro
de esa sesión es definitivo **y** ya tiene todos sus clips; `log.jsonl` y los clips se quedan. **Con el detector de
la capa C1 ninguna sesión llega a definitiva**, y no se borra ninguna grabación: sus cifras todavía no están calibradas,
y su analizador lo dice (`uncalibrated/…`, `protocol.md` §3.4), así que la tableta trata lo que analiza como lo del
modo de prueba. Esas grabaciones son el material con el que se calibrará el detector (capa C2): no las borres tú
tampoco. Volver a analizar una grabación con otro detector no tiene camino todavía: un análisis terminado vale para su
grabación sea cual sea el detector que lo hizo. Desde la C2, ya calibrado, las sesiones sí quedarán definitivas y sus grabaciones
se borrarán al tener sus clips. Para guardar los datos en otro disco, antes de la primera sesión:

```powershell
setx LECTIO_FUERZA_HOME "D:\LectioFuerza"
```

(y reinicia el servicio; el token se crea de nuevo en la carpeta nueva si no lo copias).

## 8. El modo de prueba: un PC de pega

Para probar la tableta —o Lectio dev en el emulador— **sin el detector** y sin hacer ejercicio delante de la cámara:
el servicio de siempre que, además, en cada sesión del directo le va mandando a la tableta las repeticiones y las
lecturas de los discos de un **guion**, como si las detectara. Con él se ven el recuento en vivo, el cierre de cada
serie y las dudas del descanso (también las de la carga y su arrastre de una serie a la siguiente, con
`guion-grosor.jsonl`) sin gráfica.
El modo de prueba no analiza nunca el vídeo, aunque el PC tenga la gráfica y los modelos.

**No mide nada.** No mira el vídeo: de él solo toma el reloj, y cada línea del guion sale en cuanto llega el
fotograma de su instante. La tableta contará lo que diga el guion, hagas lo que hagas delante de la cámara. Por eso
su analizador se llama `replay/…` y **la tableta no da nunca por definitiva** una sesión grabada con él.

Se arranca desde el repositorio, con el `.venv` de desarrollo (abajo):

```powershell
cd pc\fuerza
.\.venv\Scripts\python.exe -m fuerza serve --replay protocol\examples\guion-dos-series.jsonl
```

La consola dice que es un modo de prueba. Está aislado del servicio de verdad, que puede seguir arrancado a la vez:

- Escucha **solo en 127.0.0.1**, en el puerto **11436** (`--port` lo cambia; `--host` no se admite): por la wifi no
  llega ninguna tableta, a propósito, y no hace falta tocar el cortafuegos. **Por el cable sí llega**, si le montas el
  túnel tú (`adb reverse tcp:11436 tcp:11436`, y en la tableta `127.0.0.1:11436` con el token del modo de prueba): es
  como se ve el recuento en vivo en la tableta de verdad. Para eso su `hello` dice que es el modo de prueba
  (`"replay": true`, `protocol.md` §2.2), y con él la tableta graba con directo pero **no le sube ninguna grabación,
  no le pide clips ni le borra nada**: tus sesiones de verdad no acaban en su carpeta.
- Guarda en su propia carpeta, `%LOCALAPPDATA%\LectioFuerza\replay` (o la de `LECTIO_FUERZA_REPLAY_HOME`), y tiene
  **su propio token**: la primera vez lo
  enseña la consola, como en §2, y después:

  ```powershell
  .\.venv\Scripts\python.exe -m fuerza token --replay
  ```

- **El emulador sí llega**, porque su `10.0.2.2` es el propio PC: en Lectio dev, Fuerza → El PC,
  `http://10.0.2.2:11436` y el token del modo de prueba.

Los tres guiones de `protocol\examples` (`protocol.md` §5.4):

| Guion | Qué manda |
|---|---|
| `guion-dos-series.jsonl` | dos series de cinco sentadillas, con la lectura de los discos antes de cada una: 80 y 90 kg con la barra de 20. En la segunda, la tercera rep es dudosa. La primera serie va de los 4 a los 17,6 s de grabación, y la segunda, de los 45 a los 58,6 |
| `guion-dominadas.jsonl` | seis dominadas, de los 5 a los 22,6 s; la última no llega arriba. Sin lecturas: su carga es el peso corporal |
| `guion-grosor.jsonl` | tres series de cinco sentadillas con la lectura **por el grosor** delante de cada una (capa C2a): la primera, 80 kg seguros; la segunda, una lectura dudosa pero con los mismos discos que la primera, que la tableta arrastra sin preguntar; la tercera, tras cambiar los discos, dudosa entre 60 y 50 kg, que la tableta pregunta. Las series empiezan a los 4, 35 y 66 s, a 17,4 s unas de otras: con la pausa de cierre de fábrica (15 s) son tres series; con una de más de 17 s, la tableta las junta y no se ve el arrastre ni la pregunta |

Para que salga todo, graba un poco más de lo que dura el guion —con el de dos series, más de un minuto; con el de la
carga por el grosor, más de minuto y medio, para que la tercera serie se cierre y salga su pregunta—: lo que el
vídeo no llega a cubrir cuando paras no se manda nunca. Tampoco lo que cae en un corte del directo o entre dos
conexiones, igual que no lo vería el detector; y, como él, la primera lectura de los discos después de un corte no
compara con ninguna de antes (`previous` a `null`): la carga no se arrastra por encima del corte.

**Un guion propio**: un mensaje `rep` o `load` de `protocol.md` §3.4 por línea, en JSON; los instantes, en micros
desde el primer fotograma de la grabación; las `rep`, en orden de fin y sin que ninguna empiece antes que la
anterior. Se comprueba al arrancar: si una línea no vale, no arranca y dice cuál.

**Su carpeta es solo suya**: el modo de prueba no mira nunca `LECTIO_FUERZA_HOME`, la variable de tus datos de verdad
(§7), así que no puede guardar entre ellos ni usar su token aunque la hayas puesto con `setx`. La tableta no le pide
clips; si alguien se los pide, los corta igual, de lo que recibió, y en su carpeta. Su carpeta se cambia con su propia
variable:

```powershell
$env:LECTIO_FUERZA_REPLAY_HOME = "$env:TEMP\fuerza-replay"
```

---

## Para desarrollar

Desde la raíz del repositorio, con el bash de Git (en PowerShell, las mismas órdenes con `\`):

```bash
py -3.13 -m venv pc/fuerza/.venv
pc/fuerza/.venv/Scripts/python -m pip install -r pc/fuerza/requirements.txt
pc/fuerza/.venv/Scripts/python -m pytest pc/fuerza -q
```

Para el detector de verdad (la gráfica), además —son unos 1,3 GB y no hacen falta para los tests, que usan un modelo
de pega—:

```bash
pc/fuerza/.venv/Scripts/python -m pip install --no-deps -r pc/fuerza/requirements-detector.txt
cd pc/fuerza && .venv/Scripts/python -m fuerza models && .venv/Scripts/python -m fuerza models --check
```

`--no-deps` porque `rtmlib` pide el onnxruntime de CPU, que choca con el de la gráfica: `requirements-detector.txt` lo
fija todo, también lo transitivo. Los modelos van a `pc/fuerza/.venv/modelos`, que git no ve (o a la carpeta de
`LECTIO_FUERZA_MODELS`).

- El CI los pasa en el trabajo `pc-fuerza`, en Linux. Dependabot sube `requirements.txt` cada semana.
- `requirements.txt` es el `pip freeze` del `.venv`, con lo transitivo fijado.
- `protocol.md` es el contrato con la tableta. Los ejemplos de `protocol/examples/` los escribe
  `protocol/examples/generar.py`, y los leen los tests de los dos lados: no se editan a mano.
- Para arrancarlo desde el repositorio sin mezclarlo con tus datos de verdad ni con el servicio instalado, otra
  carpeta de datos y otro puerto, que no sea el 11436 del modo de prueba (en PowerShell):

  ```powershell
  cd pc\fuerza
  $env:LECTIO_FUERZA_HOME = "$env:TEMP\fuerza-pruebas"
  .\.venv\Scripts\python.exe -m fuerza serve --port 11437
  ```

- El código: `fuerza/server.py` (las rutas y el directo), `records.py` (el formato), `storage.py` (dónde guarda),
  `clips.py` (el corte de los clips, con PyAV), `auth.py` (el token), `netcheck.py` (las redes admitidas),
  `config.py` (las cifras, también las del detector y sus modelos), `replay.py` (el modo de prueba, §8),
  `__main__.py` (las órdenes) y, en `fuerza/detector/`, el detector: `frames.py` (los fotogramas), `pose.py` (la
  postura, RTMPose y el modelo de pega), `motion.py` (el ejercicio y las reps), `pipeline.py` (todo junto y la
  promesa), `live.py` (el directo), `filepass.py` (la pasada del fichero) y `models.py` (los modelos); y, en
  `fuerza/detector/discs/` (capa C2a), el lector de la carga por el grosor de los discos: `geometry.py`, `configs.py`
  (las configuraciones y el posterior), `locate.py` (dónde está la barra), `track.py` (la cámara, la quietud y los
  toques), `measure.py` (el ancho de una pila) y `reader.py` (cuándo sale un `load`). `instalar.ps1` copia `fuerza\*.py`
  y `fuerza\detector\*.py`; una subcarpeta nueva hay que añadírsela, y `tests/test_scripts.py` lo vigila (la de los
  discos, también).
- Lo del detector (numpy, OpenCV, onnxruntime, rtmlib) se importa al cargarlo, no con el servicio: sin ello, sin los
  modelos o sin la gráfica, el servicio arranca, no analiza y lo dice; `GET …/analysis` contesta `unavailable`
  (`protocol.md` §2.5). El lector de los discos, solo con NumPy y solo si la cabecera trae la barra y los discos. Todas
  sus cifras son 🟦, con su porqué, en `config.DetectorSettings` y `config.DiscReaderSettings`.
- `python -m fuerza discs <fichero.lfz>` pasa una grabación por la tubería con RTMPose (en la gráfica o, si no hay, en
  la CPU) y escribe por la salida estándar una línea JSON por lectura de los discos, con lo de dentro: la altura y el
  ancho de cada pila, su σ, la SNR del final del canto y del arco de su cara, la evidencia de las juntas, las cinco
  configuraciones más probables y el `load` que salió. No guarda nada. Es con lo que la capa C2 calibrará el lector
  contra lo que contestaste en la tableta.
- Los tests del detector no usan vídeo tuyo: la tubería entera corre sobre la escena del emulador
  (`tests/fixtures/escena-emulador.h264`), y las posturas las pone un modelo de pega con un cuerpo de palitos que hace
  sentadillas, banca o dominadas (`tests/synthetic.py`). Los del lector de los discos, sobre una escena con una barra,
  sus discos, un rack y una persona de palitos trazados por rayos (`tests/discscene.py`), y algunos pasan por el
  H.264 de `libx264` de PyAV.
- PyAV se importa al cortar el primer clip, no al arrancar: un servicio sin él funciona igual, y los clips contestan
  `clips_unavailable` (`protocol.md` §2.4).
- Los tests de los clips cortan de un H.264 de verdad, `tests/fixtures/escena-emulador.h264`: tres segundos de la
  escena sintética del emulador, no vídeo tuyo.
- Los de los scripts (`tests/test_scripts.py`) ejecutan de verdad lo que hace la tarea de abrir el puerto, con el
  PowerShell que haya (`powershell` o `pwsh`; sin ninguno, se saltan) y con el cortafuegos, la red, los procesos y el
  reloj sustituidos por dobles: no piden administrador ni tocan nada del sistema.
