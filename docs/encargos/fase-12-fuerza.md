# Encargo — fase 12: registro de fuerza con cámara

> Para pegar en una sesión nueva de Claude Code abierta en la raíz del repositorio. Lo escribió una sesión de
> preguntas (`/grill-me`, nueve rondas) el 16-10-2026; las decisiones de §2 son del usuario y no se vuelven a
> preguntar. Lo que el usuario **no** quiso decidir está en §9, con lo que el encargo hace al respecto.
>
> **El encargo de partida**, tal como lo dijo el usuario: «Como se podria añadir que con una camara registre mi
> entrenamiento de gimansio? Yo solo quiero poner la camara a grabar con la app y que registre todo el
> entrenamiento con descansos incluidos. Solo hago 3 ejercicios, press de banca, sentadillas y dominadas. tengo
> discos de 5, 10, 15, 20 kg se puedo poner colores para que se puedan identificar los pesos. La barra pesa 20 kg.»
>
> **Puesto al día el 16-10-2026, después de escribirlo**, con una decisión del usuario que cambia el orden: «pero
> esta fase es idependiente a la 11, por lo que ya podrias empezarlo no? solo que en el ultimo paso habria que
> poner un boton para acceder a la seccion de entreno de gimansio». La fase 12 va **en paralelo con la 11**, no
> detrás: empieza desde `main` sin esperarla, y su único punto de contacto con ella —la entrada «Fuerza» del inicio
> y su ruta— va en la última capa (§4, capa G), cuando `main` tenga la 11. De ahí salen ocho decisiones —base y
> ajustes propios, numeración que no choca, cómo se llega a la sección mientras tanto, la tableta solo con Lectio
> dev, los ficheros que se comparten con la 11, la capa de integración y una corrección sobre `RemoteEndpoint`—,
> que están donde tocan en §0, §2, §3, §4, §5, §6 y §8 y, con su porqué, en `docs/09` §20 (**G700–G708**). Donde
> este encargo decía otra cosa, manda lo de ahora.

---

## 0. Antes de escribir una línea

1. **Lee**, y solo esto: `CLAUDE.md`; `docs/00` entero (hay que reescribirlo, §3); `docs/02` §3, §5 y §7; `docs/03`
   §2.3, §3, §4 y §5; `docs/07` §1, §8 y §9; `docs/08` §7 y §8; `docs/10` §15, §24–§29 y §115; el módulo
   `qgen/remote` entero, sobre todo `RemoteEndpoint` y `NetworkPermissionOriginTest` (`:app`); la cola
   `text_summary` de la fase 9 (`docs/06` §4); `scripts/timing/timing_check.py`, que es el único Python del
   proyecto; `docs/encargos/fase-11-lector-comodo.md`; y la memoria del proyecto.
2. **La fase 12 va en paralelo con la 11** (G700). Empieza ya, sin esperar a que la 11 se fusione, y hasta la capa G
   no toca lo que la 11 vaya a tocar salvo lo imprescindible (G706). La tableta, que es la cámara y la pantalla de
   esta fase, recibe **solo Lectio dev** hasta entonces (G705). La verificación de timing de la tableta es de la 11
   (su capa F) y esta fase no la necesita: aquí no se presenta nada temporizado (regla 4, §3).
3. **La rama**, `fase-12-fuerza`, sale de `origin/main` —no de `main` local, que puede ir atrasado— en una carpeta
   de trabajo hermana, `C:\DBcatalogo\lecturaT\l12` (`git worktree add ../l12 -b fase-12-fuerza origin/main`),
   como la 11 en `l11`: el checkout principal sigue en su rama, con lo que tenga sin seguimiento. Este encargo llegó
   fusionando `movil-instalacion` (PR #24), no con un cherry-pick, para que la fusión de ese PR no choque con esta
   versión del fichero. En el worktree no hay `local.properties`: Gradle se lanza con `ANDROID_HOME` exportado. Se
   numera 12 porque la 10 (seguimiento ocular) sigue sin empezar y la 11 está en marcha.
4. **Maquetas antes que pantallas**, como en la fase 11: la entrada «Fuerza» en el inicio, la pantalla grande entre
   series, la pregunta de lo dudoso, el registro de una sesión y el panel, en la tableta **en vertical** (la cifra
   de dp se mide con `adb`, no se supone). **No se escribe ninguna pantalla hasta que el usuario elija.** Como la
   capa B ya necesita con qué empezar y parar una grabación, las maquetas se enseñan antes de que la capa B llegue a
   la interfaz, y la entrada del inicio se dibuja con el lenguaje visual que la 11 elija para él.
5. **La primera capa produce el primer vídeo real.** El usuario no va a grabar una sesión de prueba antes de que
   exista código (§9), así que el detector **no se escribe antes que el camino de captura**: primero la tableta
   graba y sube al PC (capa B), y las primeras sesiones reales del usuario son el material con que se diseña y
   calibra el detector (capa C). Nada del detector se da por calibrado sobre vídeo ajeno o inventado.

---

## 1. Qué es la fase y qué no

**Lectio deja de ser solo lectura y pasa a ser el cuaderno personal de entrenamiento del usuario**: un instrumento
de medida sobre un solo usuario (N=1) con, por ahora, dos instrumentos dentro, la lectura y la fuerza. El nombre se
queda. Lo que une a los dos es el método —medir, no prometer; congelar la configuración de cada sesión; no mostrar
nada que no se haya medido— y no el tema. `docs/00` tiene que decir eso (§3).

La fase añade **el registro de una sesión de fuerza por cámara**: la tableta, en un trípode, graba con la cámara
frontal una sesión de **press de banca, sentadilla y dominadas** en el rack de casa; el PC del usuario, por la red
local y en directo, detecta ejercicio, series, repeticiones, carga por el color de los discos y descansos; la
tableta pita en cada repetición, enseña en grande el resultado de cada serie con el descanso corriendo, pregunta en
el descanso lo dudoso y guarda el registro. Al terminar, el PC conserva un clip por serie y el vídeo entero se borra.

**No es un entrenador.** No propone programas, cargas ni descansos; no corrige la técnica; no promete nada. Cuenta,
cronometra, mide lo que se puede medir desde un plano frontal fijo y dice «sin medir» en lo demás (P1). Sus datos
no tocan nada de la lectura: ni el adaptativo, ni los niveles, ni el calendario de transferencia, ni las sondas.

---

## 2. Decidido por el usuario (16-10-2026)

Cada línea va a su sitio de `docs/10` con su ✅ y su fecha (las que no tengan pregunta, como pregunta nueva al final
del cuestionario), y a `docs/08` §8 en la ficha de la fase.

| Qué | Decisión | Dónde queda escrito |
|---|---|---|
| Dónde vive | **Dentro de Lectio**, que pasa a ser su app de entrenamiento (lectura, fuerza y lo que venga). **El nombre se queda.** `docs/00` se reescribe para que los principios hablen de medir y no de leer | `docs/00` §1, `docs/08` §8 |
| Orden | **Fase 12, en paralelo con la 11** (16-10-2026, después de escribir este encargo, que decía «detrás de la 11»): es independiente de ella, y lo único que las une, **el botón del inicio que lleva a la sección del gimnasio, va en el último paso** | `docs/08` §8, `docs/09` G700 |
| Qué se registra | **Todo, en la V1**: serie a serie (ejercicio, carga, reps, inicio y fin), descansos y duración, técnica (profundidad de sentadilla, tempo y velocidad de barra, rango completo) y **un clip por serie** | `docs/07` §11 (nueva), `docs/03` §7 (nueva) |
| Escena | **Casa, gimnasio propio, siempre solo.** Rack con la barra de dominadas encima; el banco se mete en el rack. **Luz natural que cambia** | `docs/07` §11 |
| Cámara | **La Galaxy Tab S10 FE+**, fija en un trípode, **un solo encuadre**, **de frente** al usuario (la barra cruza la imagen), con la **cámara frontal** para que la pantalla mire al usuario. **A batería**. Sesiones de **30 a 45 min** | `docs/07` §11, `docs/02` §7 |
| Discos | **Dos de cada** (5, 10, 15 y 20 kg): carga máxima 20 + 2×50 = **120 kg**, **cuatro discos por lado** como mucho. **Siempre simétrica.** Diámetros **distintos, de mayor a menor**, y grosores distintos. **Papel de color pegado**, con colores concretos que elige el usuario, para leer la carga. **Misma barra de 20 kg** en banca y sentadilla, y se recarga dentro del encuadre. **Dominadas solo con el peso corporal** | `docs/07` §11, `docs/04` §9 (nueva) |
| Programa | **Libre: el detector lo descubre.** No se apunta nada antes de grabar | `docs/07` §11 |
| Quién analiza | **El PC, con el vídeo en directo**, por un **puerto de la red local como el de Ollama**. **Un solo detector.** Sin PC o sin Wi‑Fi, la tableta **solo graba** y se analiza al reconectar; ese día no hay nada en vivo. El PC tiene **GPU NVIDIA dedicada** (una RTX 3070 de 8 GB, según la memoria del proyecto) y el usuario **lo enciende antes de entrenar**. El servicio del PC **va en este repositorio** | `docs/02` §3 y §8 (nueva), regla 7 |
| En vivo | **Pitidos** (uno por rep, otro al cerrar la serie; nada de voz), **pantalla grande entre series** (reps, carga y el descanso corriendo) y **el descanso en vivo** | `docs/07` §11 |
| Lo dudoso | **Se pregunta en el descanso**, en la pantalla grande, y se corrige con un toque antes de la siguiente serie | `docs/07` §11 |
| Dónde los datos | **Solo en la tableta**, en una base propia, `strength.db` (G701). El Pixel 7 no sabe nada del gimnasio. El PC no guarda registro, solo clips | `docs/02` §7, `docs/03` §7 (nueva, G703) |
| Qué es una rep | **Toda subida y bajada es una rep**; el rango completo y la profundidad son **atributos** de cada rep. La serie dice «5 reps, 4 completas» | `docs/04` §9 |
| Qué es una serie | **Reps separadas por una pausa corta**; una pausa mayor la cierra. La cifra se guarda con la sesión | `docs/04` §9 |
| Qué es un descanso | **Del fin de la última rep al inicio de la primera de la siguiente serie.** Cambiar discos y salir del plano están dentro del descanso | `docs/04` §9 |
| La barra vacía | **Cuenta**: una serie con la barra sola es una serie de 20 kg | `docs/04` §9 |
| El vídeo | **El entero se borra** cuando el registro es definitivo. **Los clips se quedan en el PC** | `docs/03` §5, `docs/10` §28 |
| Inicio y fin | **Todo a mano, nada automático**: un toque para grabar, otro para parar | `docs/07` §11 |
| Panel | **Carga y reps por sesión** (mejor serie y tonelaje), **descansos y duración**, **1RM estimado** etiquetado 🟦 con su fórmula guardada, y **peso corporal apuntado a mano** | `docs/07` §11 (nueva, G703) |
| Criterio | **En diez sesiones seguidas, como mucho una rep mal por sesión antes de la corrección, y la carga por color sin fallar nunca** | `docs/08` §8 |

---

## 3. Lo que se sigue de ahí y decides tú (aplícalo y dilo)

Estas no se preguntan: o las fuerza una regla dura o una decisión de §2, o tienen una recomendación clara
(`docs/10` §180c). Cada una va a `docs/09` §20 (nueva), de **G700** en adelante (G703): la 11 numera las suyas
desde G576 y en paralelo, y empezar en el 700 deja sitio de sobra para que no se pisen.

**Identidad y reglas.**

- **`docs/00` se reescribe, no se parchea.** P1–P5 pasan a hablar de medir sobre un solo usuario; la lectura y la
  fuerza son dos instrumentos del mismo método. Las frases prohibidas de §4 ganan las de la fuerza («ganarás
  fuerza», «quema», «óptimo», «tu técnica mejora», cualquier promesa de resultado o consejo de carga), en los dos
  idiomas, y `ForbiddenClaimsTest` las vigila igual. El glosario de §6 gana sesión de fuerza, serie, rep, descanso,
  carga, dudoso.
- **La regla 7 cambia de letra, no de espíritu.** La decisión «acepto el puerto, como Ollama» obliga a que un módulo
  más abra conexiones. `INTERNET` y `usesCleartextTraffic` pueden venir **solo** de `:qgen:remote` y de
  `:data:strength-remote`; `NetworkPermissionOriginTest` nombra **exactamente esos dos** y sigue comprobando que
  ningún otro `src/main` abre conexiones. `RemoteEndpoint` —la comprobación de red local antes de cada conexión—
  **ya vive en `:core:model`** desde la fase 9, y de ahí la leen los ajustes, la cola y el transporte: la regla tiene
  un solo sitio, y `:data:strength-remote` la usa igual (G708, que corrige lo que este encargo decía). Lo que hoy es
  privado de `:qgen:remote` es el **transporte** —`http` sin proxy, sin redirecciones, cancelable—: si el cliente de
  la fuerza necesita lo mismo, se saca a un `:core:remote` en la capa B en vez de copiarlo (G309). La regla 7 de
  `CLAUDE.md` gana los dos nombres en la capa G (G706).
- **El permiso `CAMERA` nace aquí y tiene origen vigilado**, como `INTERNET`: solo puede venir de
  `:data:strength`. Una guarda nueva en `:app` sobre el informe del fusionado de manifiestos, al estilo de
  `NetworkPermissionOriginTest`. El comentario del manifiesto de `app` que hoy dice que `CAMERA` no hace falta se
  reescribe. La fase 10 (cámara frontal para la mirada) reutilizará este módulo de captura: no lo ates a la fuerza
  más de lo necesario.
- **La regla 6 vale por analogía, con su propio snapshot.** Una sesión de fuerza congela lo que determina su
  resultado: la versión del servicio del PC y de sus modelos (un identificador y un hash de umbrales), la pausa que
  cierra una serie, la versión de la definición de rep, el mapa color → kg y el inventario de discos, el peso de la
  barra, la cámara (lente, resolución, fps), el modelo del dispositivo con `DeviceModel.of` y el `appVersionCode`.
  Va en `StrengthConfigSnapshot`, **no** en `SessionConfigSnapshot`, que es de presentar texto. Cambiar un ajuste a
  mitad no cambia la sesión abierta. Y los ajustes de los que sale van en **`StrengthSettings`, con su propio
  fichero de DataStore**, y no en `UserSettings` (G702): es una excepción a la convención de `CLAUDE.md`, con el
  mismo par —ajuste y snapshot— que la convención pide, y evita que los números de campo choquen con los de la 11.
- **La regla 4 no aplica** (no se presenta nada temporizado), pero **la base de tiempo sí importa**: cada evento
  lleva **el instante del vídeo** (el `presentationTimeUs` del fotograma en que ocurrió), que la tableta ancla a
  `System.nanoTime` al empezar a grabar; nunca la hora de llegada por la red. El descanso que se ve en la pantalla
  grande se cuenta con `nanoTime` desde ese instante. La hora de pared solo entra en `startedAt`.
- **La regla 8 no aplica**: aquí no hay preguntas ni corpus. **La regla 3 sí**, entera, y en una **base propia**:
  `strength.db` nace en su **v1**, con su `1.json` en git, y cada cambio posterior lleva su migración y su test
  aunque todavía no haya llegado a la de publicación (G701). `lectio.db` no cambia en esta fase: su v12 es de la 11.

**Módulos** (numéralos siguiendo `docs/02` §3, detrás de los de la fase 11: la 11 estrena el 44 y el 45, así que
los de esta van del **46** en adelante, provisionales hasta la capa G, G703):

- **`:engine:strength`**, Kotlin puro, Kover ≥ 85 %: el modelo de una sesión de fuerza y las reglas que la tableta
  tiene que poder aplicar sola —cerrar una serie por la pausa, derivar los descansos de las series, la mejor serie,
  el tonelaje, el 1RM estimado con su identificador de fórmula, la carga desde una lista de discos leídos, y cuándo
  un resultado del detector es dudoso según su confianza y el umbral congelado—. Nada de Android ni de red.
- **`:data:strength`**: CameraX con la cámara frontal, la grabación local (siempre, en paralelo a la transmisión),
  el repositorio de Room de las tablas nuevas y el permiso `CAMERA`.
- **`:data:strength-remote`**: el único cliente del servicio del PC —emparejar, transmitir, recibir eventos, subir
  un fichero, pedir un clip— y el único módulo nuevo con `INTERNET`.
- **`:feature:strength`**: las pantallas, con la habilidad `pantalla`.
- **`pc/fuerza/`**: el servicio del PC, en Python 3.13 con su `.venv` ignorado por git como el de
  `scripts/timing/`, su `requirements.txt` con versiones fijadas y sus tests. Es el **detector**, y es uno.

**El servicio del PC y el enlace.**

- **Un solo detector, dos entradas.** El mismo código analiza el flujo en directo y un fichero subido después; lo
  que cambia es de dónde salen los fotogramas. Así «sin PC, solo graba» no es un segundo camino de análisis.
- **El puerto**, uno (recomendado 11435 🟦), escuchando solo en la interfaz de la red local; `RemoteEndpoint` lo
  comprueba antes de cada conexión como hace con Ollama. **«Seguro» significa**: red local y nada más, un **token**
  que el servicio enseña al arrancar la primera vez y que la tableta guarda en Proto al emparejar, y **nada
  escuchando en la tableta**: es ella quien conecta. La regla del cortafuegos de Windows, solo para el perfil
  privado. Texto en claro en la red local, como Ollama (`docs/09` G474, de la fase 9): no hay nada que un TLS con
  certificado propio arreglara que el token y la red local no arreglen ya.
- **El protocolo**: una conexión por sesión (WebSocket sobre HTTP); la tableta envía segmentos H.264 con sus
  `presentationTimeUs`; el PC devuelve eventos JSON con el instante del vídeo, el tipo (`exercise`, `rep`,
  `set_start`, `set_end`, `load`, `doubt`, `technique`), su carga y su **confianza**. Fija el contrato en un
  fichero que lean los dos lados (`pc/fuerza/protocol.md` y un test en cada lado contra los mismos ejemplos), para
  que no se separen dos copias sin que nadie lo note.
- **1080p a 30 fps, H.264** 🟦: bastan para contar y para leer el color a 3–4 m con el gran angular; si la primera
  sesión real dice otra cosa, se cambia y se guarda en el snapshot. Unos 8 Mbps por Wi‑Fi; cómprobalo con la
  tableta del usuario, no con el emulador.
- **El registro de verdad sale de una sola pasada.** Si la pasada en directo no tuvo huecos, es el registro. Si los
  tuvo (el enlace cayó, el PC se saturó), la tableta sube su grabación completa al reconectar y **esa pasada
  sustituye** a la provisional; las confirmaciones que el usuario dio en los descansos se conservan si la serie que
  confirmó vuelve a encontrarse en el mismo instante del vídeo (±2 s 🟦), y si no, se vuelven a preguntar al final.
  Es el **único** caso en que algo se pregunta al terminar y no en el descanso, y la app dice por qué.
- **Sin PC al empezar**, la app lo dice antes de grabar («el PC no responde: se grabará y se analizará cuando
  responda») y graba. La subida pendiente se guarda como la cola `text_summary` de la fase 9 (una fila por sesión,
  con sus intentos), pero el fichero son GB: solo se intenta con el PC alcanzable, y nunca se borra una grabación
  cuyo registro no sea definitivo.

**El detector** (se diseña **sobre las primeras sesiones reales**, §0.5; esto es lo que tiene que hacer, no cómo):

- **El ejercicio se reconoce por la postura**, con un modelo de pose: tumbado con la barra sobre el pecho, banca; de
  pie con la barra en los hombros, sentadilla; colgado con los pies en el aire, dominadas. Tres posturas que no se
  parecen. Un fragmento que no encaje en ninguna no es un cuarto ejercicio: es «sin ejercicio» y no cuenta reps.
- **La rep** es un ciclo de bajada y subida de la barra (banca y sentadilla) o del cuerpo (dominadas), medido sobre
  la trayectoria vertical. **Toda rep cuenta** (§2); el rango completo, la profundidad y la barbilla sobre la barra
  son atributos **nulos cuando no se pueden medir**, nunca adivinados. Las fallidas y parciales son reps con sus
  atributos en falso.
- **La serie** la cierra la pausa (recomendado 15 s 🟦, en el snapshot). Por construcción, el pitido de fin de
  serie suena **cuando la pausa ha pasado**, no en la última rep; dilo en la pantalla y no lo disimules.
- **La carga** se lee con la barra **quieta** en los soportes antes de la primera rep: los cantos de los discos por
  su color y, como segunda señal, su grosor. Los dos lados tienen que coincidir (§2: simétrica); si no coinciden o
  un disco no se lee, la carga es **dudosa** y se pregunta. Carga = 20 + 2 × suma del lado. Barra sin discos = 20.
  Una carga que no se pudo leer ni confirmar es **«sin medir»**, y la serie cuenta sus reps igual.
- **La luz cambia, así que el color se calibra en cada fotograma, no en cada sesión**: una **tarjeta de referencia**
  con los cuatro colores del usuario pegada al rack, siempre en el encuadre, y el detector lee los discos **relativo
  a la tarjeta**. Sin ritual al empezar y sin depender de la hora. Si la tarjeta no se ve, la carga de esa serie es
  dudosa. El mapa color → kg lo fija el usuario una vez en Ajustes, con una foto de cada disco, y viaja en el
  snapshot.
- **La escala en centímetros** sale del diámetro conocido del disco de 20 kg en la imagen: con ella la velocidad de
  barra se da en cm/s y el tempo en ms por fase. Sin disco en la barra (dominadas, barra vacía) la velocidad se da
  solo en relativo o no se da.
- **De frente se mide bien** la trayectoria y la velocidad de la barra, el tempo, la barbilla sobre la barra y los
  brazos extendidos en las dominadas. **De frente se mide mal** la profundidad de la sentadilla (cadera bajo la
  rodilla) y la barra al pecho en la banca. Esos dos atributos nacen **nulos** y solo se activan si las primeras
  sesiones reales demuestran que se leen; hasta entonces el registro dice «sin medir» y el panel no los enseña.
  No hay verdad de referencia para la técnica salvo el ojo del usuario sobre el clip: todas sus cifras son 🟦.
- **Lo dudoso** lo decide la confianza del detector contra el umbral congelado: una serie con reps dudosas, una
  carga ilegible o un ejercicio sin clasificar. La tableta lo pregunta **en el descanso siguiente**, en la pantalla
  grande, con un toque por opción. Tope de preguntas por sesión, recomendado **3** 🟦: a partir de ahí la sesión se
  marca «poco fiable», el resto se pregunta al terminar y la app lo dice. Lo que queda sin confirmar es **«sin
  confirmar»** y no entra en ningún total ni gráfico (P1).

**Datos** (`strength.db` v1, G701).

- `strength_session` (con su snapshot, el estado del enlace —en directo, diferida, con huecos—, cómo acabó:
  parada por el usuario o **interrumpida** por batería o espacio, que no es un cierre automático sino el relato de
  lo que pasó), `strength_set` (ejercicio, instantes del vídeo, carga con su origen `DETECTED`, `CONFIRMED`,
  `CORRECTED` o `UNMEASURED`, estado de confirmación, nombre y hash del clip en el PC), `strength_rep` (instantes,
  tempo, velocidad y los atributos nulos), `strength_doubt` (qué se preguntó, cuándo y qué se respondió, para medir
  el criterio de §5) y `body_weight` (fecha y kg, a mano). **Los descansos no se guardan**: se derivan de dos series
  consecutivas; guardarlos sería guardar dos veces lo mismo (G309).
- **Ninguna tabla nueva sin sus cuatro cosas**: el volcado completo, la restauración (con su cascada por sesión en
  `RestorePlan`), el paquete de investigación (CSV, `schema.json` desde las cabeceras de verdad y su sección del
  diccionario) y las reglas de respaldo. Es donde la auditoría del 02-10-2026 encontró casi todo. Como base
  propia, `strength.db` entra **entera** en Auto Backup —es pequeña e irreemplazable, al revés que `timing.db`—, con
  sus auxiliares de SQLite, y `BackupRulesTest` lo comprueba; y el volcado lleva su versión de esquema junto a las
  de las otras dos bases. Un volcado de antes de esta fase, sin nada de la fuerza, se sigue restaurando (G701).
- **Los clips no están en la tableta**: ni en el respaldo ni en la exportación; la tableta guarda el nombre y el
  hash y los pide al PC cuando está. Sin PC, la pantalla dice «el PC no responde», no «no hay clip». El PC corta el
  clip de cada serie de su propia grabación del flujo (3 s antes y después 🟦), **borra su grabación completa**
  cuando el registro de la sesión es definitivo y conserva los clips en una carpeta del usuario. La tableta borra su
  vídeo completo cuando el registro es definitivo **y** su subida, si hizo falta, está confirmada.
- **El peso corporal** vale para las dominadas y el tonelaje durante **7 días** 🟦 desde que se apunta; pasado eso,
  la carga de las dominadas dice «sin introducir» y el tonelaje de dominadas no se calcula.
- **El 1RM estimado** usa Epley 🟦 y guarda su identificador (`epley_v1`) como se guarda el de la velocidad
  efectiva; el panel lo enseña siempre con «estimado» y nunca como una medida.

**Pantallas** (según las maquetas que elija el usuario, §0.4).

- **«Fuerza»** en el inicio, junto a lo de leer, **en la capa G**; hasta entonces se llega como dice G704. Dentro:
  empezar sesión (con el estado del PC y de la batería a la
  vista antes de grabar; aviso si la batería no da para 45 min 🟦, sin impedir nada), la sesión en curso, el
  registro de sesiones, el peso corporal y la configuración de discos y colores.
- **La sesión en curso** es una sola pantalla que la tableta enseña desde el trípode: mientras hay serie, nada más que
  un recuento enorme; entre series, reps, carga, «4 completas» si se midió, el descanso corriendo y, si la hay, la
  pregunta dudosa con sus botones. En vertical (fase 11, §8a no cambia), que es como cabe un rack con las dominadas
  encima. Los pitidos son del sistema (`ToneGenerator` o un `SoundPool` con dos tonos), no una voz.
- **El panel**, en `:feature:stats` o junto a él (decídelo mirando dónde vive hoy el de lectura, y sabiendo que la
  11 le cambia el aspecto: lo que no tenga que vivir allí, mejor en `:feature:strength`): por ejercicio, la
  mejor serie de cada día y el tonelaje, el descanso medio y la duración, el 1RM estimado con su etiqueta. Un
  tonelaje con una carga «sin medir» dentro dice «incompleto», no un número menor.
- **Todas las frases nuevas pasan por `honestidad`**: P1 vale para «4 completas», para «estimado» y para «sin
  medir». Una serie dudosa no se puede pintar igual que una confirmada.

---

## 4. Las capas, en este orden

Una capa por commit o por grupo de commits, con el CI entero en verde antes de abrir la siguiente.

- **A. Identidad y datos.** `docs/00` reescrito con las frases prohibidas nuevas y `ForbiddenClaimsTest` ampliado;
  `:engine:strength` con sus reglas y sus tests de propiedad; `strength.db` en su v1 con sus tablas, su snapshot,
  su test de creación, el `1.json` en git y las cuatro cosas de cada tabla (habilidad `entidad`, G701); y
  `StrengthSettings` en su propio fichero de DataStore (G702).
- **B. Captura y enlace.** `:core:remote` solo si hay transporte que compartir (`RemoteEndpoint` ya está en
  `:core:model`, G708); `:data:strength` con la cámara frontal y la grabación local; `:data:strength-remote`; la
  regla 7 y `NetworkPermissionOriginTest` con los dos módulos; la guarda de `CAMERA`; la primera pantalla de
  `:feature:strength`, la de empezar y parar, según la maqueta elegida; el camino provisional a la sección (G704);
  y en `pc/fuerza/` un servicio que **solo recibe, guarda y responde «recibido»**. Con esto la app graba una
  sesión, la transmite y la sube si el enlace falla. **Se instala Lectio dev en la tableta con `adb install -r`
  (G705) y el usuario graba sus primeras sesiones reales**: son el material de la capa C. El vídeo de esas sesiones
  queda en el PC del usuario y **no entra en el repositorio**.
- **C. El detector.** Sobre esas grabaciones: pose, ejercicio, reps, series por pausa, carga por color y grosor con la
  tarjeta de referencia, descansos derivados, técnica con atributos nulos donde no se lee, confianza y dudas. Tests
  de `pc/fuerza/` con fixtures **sintéticos o anonimizados** en el repositorio (trayectorias y máscaras, no vídeo
  del usuario) y una pasada local contra las sesiones reales cuyo resultado se anota en `docs/09`. El mismo código
  para el directo y el fichero.
- **D. La sesión en vivo** (`:feature:strength`, habilidad `pantalla`): empezar, el recuento, los pitidos, la pantalla
  grande, el descanso, lo dudoso en el descanso, parar, el estado sin PC y la sesión interrumpida.
- **E. Registro, clips y panel.** El registro de sesiones con sus clips pedidos al PC, el peso corporal, la
  configuración de discos y colores con sus fotos, el panel con sus etiquetas, la exportación y la restauración
  probadas de punta a punta.
- **F. Cierre.** Las diez sesiones del criterio (§5), medidas desde `strength_doubt` y las correcciones del usuario;
  el barrido de `honestidad`; el `auditor-datos`; una revisión adversarial con lentes y refutadores; los documentos
  al día **después** de la capa que describen (G405); y el `CHANGELOG`. Las diez sesiones se graban con la app que
  haya en la tableta: si la capa G llega antes, con la de publicación; si no, con Lectio dev, y entonces su registro
  pasa a la de publicación exportando y restaurando, que es el punto 5 del criterio, cuando el usuario lo decida.
- **G. Integración** (G707), en cuanto `main` tenga la fase 11, antes o después de F según llegue: traer `main` y
  resolver los conflictos en los ficheros compartidos (G706); la entrada **«Fuerza» en el inicio**, con su captura
  regrabada; la ruta en la navegación, con su comprobación por nombre en `ReachableDestinationsTest` como la de
  Experimentos; quitar el camino provisional de G704; la **numeración definitiva** de módulos, secciones, G y
  preguntas (G703); `CLAUDE.md`, con la regla 7 nombrando los dos módulos y el estado; y la **instalación de la de
  publicación** en la tableta con `bash scripts/movil/instalar.sh --nueva-version -s <serie>`, desde un commit
  que contenga la última `movil-vN` (regla 9), y después `git push origin HEAD movil-vN`.

---

## 5. Criterio de aceptación (propuesto, va a `docs/08` §8)

1. **Diez sesiones reales seguidas** en el gimnasio del usuario con, como mucho, **una rep de más o de menos por
   sesión** antes de su corrección y **ninguna carga mal leída** entre las que el detector dio por seguras. Se mide
   comparando lo detectado con lo confirmado o corregido en los descansos (`strength_doubt` y los orígenes de la
   carga), no de memoria.
2. Una sesión con el PC apagado se graba, se sube al encender y produce el mismo registro que habría producido en
   directo (test del detector con el mismo fichero por las dos entradas).
3. Lo dudoso se pregunta en el descanso y lo no confirmado no entra en ningún total ni gráfico: un test por puerta.
   Una sesión de fuerza no toca nada de la lectura: un test por puerta (adaptativo, niveles, transferencia, sondas).
4. `INTERNET` solo desde `:qgen:remote` y `:data:strength-remote`; `CAMERA` solo desde `:data:strength`; ningún otro
   `src/main` abre conexiones. Con las dos guardas probadas en negativo.
5. `strength.db` en su v1 con el `1.json` en git y su test de creación, y cada cambio de esquema posterior con su
   migración y su test con datos dentro (G701); las tablas nuevas sobreviven a exportar → restaurar en una base
   vacía y salen en el paquete de investigación con su diccionario; y un volcado de antes de la fase se sigue
   restaurando.
6. El vídeo completo no existe en la tableta ni en el PC cuando el registro es definitivo; los clips sí, en el PC, y
   la tableta los enseña con el PC encendido y dice «el PC no responde» sin él.
7. El recorrido entero en el emulador de tableta en vertical con un servicio del PC de pega que reproduce un fichero:
   empezar, pitidos, pantalla grande, una duda, parar, el registro, el panel. El CI en verde no prueba que la app se
   pueda usar (memoria del proyecto).
8. El CI entero en verde, con el recuento de suites y tests y no solo el color, y los tests de `pc/fuerza/` en un
   trabajo propio del CI.
9. **Del usuario:** los discos con su papel de color y la tarjeta de referencia en el rack, el servicio del PC
   arrancando con el PC, el cortafuegos abierto solo para el perfil privado, Lectio emparejada, y las diez sesiones.

---

## 6. El PC y la tableta, paso a paso

- **Mide antes de suponer.** La GPU y su versión de CUDA (`nvidia-smi`), la versión de Python disponible (`py -0`), el
  ancho de banda real del Wi‑Fi de la tableta al PC, y la batería que gasta la tableta en 45 min grabando y
  transmitiendo. Las cifras 🟦 de este encargo se corrigen con eso.
- **El servicio** se arranca con el PC (una tarea programada de Windows o un acceso directo en Inicio, elige y
  documéntalo en `pc/fuerza/README.md`), escucha solo en la red local, enseña su token la primera vez y escribe un
  registro local de cada sesión recibida. Sin telemetría, como todo lo demás.
- **Ollama no se toca**: su puerto, su `OLLAMA_HOST` y su regla del cortafuegos siguen como la fase 9 los dejó.
- **En la tableta, lo que hace el usuario:** emparejar con el token; fotografiar cada disco para el mapa color → kg;
  colocar la tarjeta de referencia; la app con que grabe sin restricciones de batería; y grabar.
- **Instalar, hasta la capa G, solo Lectio dev** (`app.lectio.trainer.debug`, G705), con `adb install -r` y nunca
  `-d`, y nunca la de publicación desde esta rama. Antes de instalar, mirar la que hay: si la Lectio dev de la
  tableta trae una versión o una base más nueva que las de esta rama —la 11 también la puede instalar allí—, no se
  instala encima: se pregunta. **La de publicación, en la capa G**, solo con `bash scripts/movil/instalar.sh
  --nueva-version -s <serie>` (regla 9), desde un commit que contenga la última `movil-vN`, y después
  `git push origin HEAD movil-vN`. La regla 9 no cambia: es la de `app.lectio.trainer`.

---

## 7. Fuera de la fase, a propósito

Otros ejercicios; más de una persona en el plano; lastre en las dominadas; programas, recomendaciones de carga o de
descanso y cualquier corrección de técnica; voz; el Pixel 7; sincronizar entre dispositivos; cualquier nube o
cuenta; Health Connect o Google Fit; un segundo encuadre o una segunda cámara; empezar o parar solos; el plano
lateral; el 1RM medido; el vídeo en la tableta; y el modelo de lenguaje del PC, que aquí no tiene nada que hacer. Si
alguna hace falta a mitad de la fase, pregunta antes.

---

## 8. Cómo trabajar

- Lo que esté sin decidir y no sea 🔴 ni 🟠, **decídelo y déjalo escrito** con su G; lo que sí lo sea, pregúntalo.
- Commits por capa (`feat(engine/strength): …`, `feat(data/strength): …`, `feat(pc/fuerza): …`), con el CI en verde
  antes de seguir.
- **Dos Gradle a la vez se pisan y Python no**: el servicio del PC se puede desarrollar y probar sin compilar la app.
  Pero el contrato del protocolo tiene un test en cada lado, y los dos corren antes de integrar.
- Si usas oleadas de agentes: un worktree por tarea, la **crítica del diseño antes del código** y una revisión
  adversarial con refutadores que lean **el fichero que nombra el hallazgo**. Compila quien integra.
- Antes de integrar, comprueba la rama y el reflog: otra sesión puede haber cambiado la rama activa.
- **La 11 compila en la misma máquina.** Dos CI enteros a la vez agotan la memoria de este PC (memoria del
  proyecto): antes de lanzar el CI entero en local, comprueba que no haya otro Gradle compilando. Mientras lo haya,
  tareas de un solo módulo y los tests de `pc/fuerza/`, o sube la rama y deja que lo pase el CI de GitHub.
- **Los ficheros que se comparten con la 11, lo mínimo** (G706): `settings.gradle.kts`, `libs.versions.toml`,
  `NetworkPermissionOriginTest`, el código del volcado y la restauración, el manifiesto de `app`, `docs/00`,
  `docs/02` y `docs/08` §8. `CLAUDE.md`, solo en la capa G. No se toca la carpeta `l11` ni la rama
  `fase-11-lector-comodo`.
- **El vídeo del usuario no entra nunca en el repositorio**, ni como fixture ni como captura. Igual que sus novelas.
- Una frase nueva para el usuario es una frase que puede afirmar de más: «4 completas» es una medida con error, y
  «estimado» tiene que leerse como lo que es.

---

## 9. Lo que la entrevista no cerró, y qué hace el encargo con ello

- **No habrá vídeo de prueba antes del código.** Se le propuso cuatro veces y no lo eligió. Por eso la capa B va
  antes que el detector y las primeras sesiones reales son su material (§0.5). Hasta que existan, **toda cifra del
  detector es una suposición** y el encargo no finge otra cosa.
- **La profundidad de la sentadilla y la barra al pecho de frente.** El usuario pidió medirlas y eligió el plano
  frontal, donde se ven mal. Nacen «sin medir» y solo se activan si las sesiones reales demuestran que se leen. Si
  nunca se leen, el encargo está cumplido igual: P1 manda.
- **La tableta a batería durante 45 min de cámara y transmisión.** Sin medir. Si no llega, la primera opción es
  bajar la resolución o los fps y guardarlo en el snapshot; la segunda, pedirle al usuario un cable, que es su
  decisión.
- **La luz natural que cambia.** La tarjeta de referencia es la respuesta del encargo; si el color no se lee ni con
  ella, la carga pasa a dudosa y se pregunta, y el criterio de §5 lo dirá.
- **Los colores concretos** los elige el usuario; el detector los recibe por configuración y no los supone. Si elige
  dos que la cámara frontal no distingue bajo su luz, lo dirá la configuración al fotografiarlos, no la décima
  sesión.
- **El tope de preguntas por sesión** (3), **la pausa que cierra la serie** (15 s), **los 7 días del peso corporal**,
  **los ±2 s de reconciliación**, **los 3 s del clip**, **1080p30** y **el puerto** son cifras 🟦 puestas a mano
  para arrancar: van a `docs/01` §2.20 (nueva; la 18 y la 19 quedan para la 11, G703) con esa etiqueta y se
  revisan con las diez sesiones del criterio.
