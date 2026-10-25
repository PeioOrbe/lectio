# Lectio Trainer

Entrenador de lectura para Android (Kotlin 2.x + Jetpack Compose + Material 3).
**No es un lector RSVP**: es un instrumento de medida sobre un solo usuario (N=1).
Diseño completo en `docs/00`–`docs/11`. Antes de proponer una función, mira si ya
está especificada: casi siempre lo está.

## Mapa de la especificación

Son ~35.000 palabras: lee la sección que necesites, no los doce documentos enteros.

| Doc | Qué hay |
|---|---|
| `docs/00` | Principios P1–P5, frases prohibidas (§4), glosario (§6) |
| `docs/01` | Por característica: 🟩 evidencia, 🟨 propuesta de Campayo, 🟦 hipótesis de la app |
| `docs/02` | Stack, capas, módulos (§3), subsistema de timing (§2.3), rendimiento (§5), CI (§6), instalar en el móvil (§7) |
| `docs/03` | Entidades Room, `SessionConfigSnapshot`, ajustes Proto (§3), migraciones (§4), exportación (§5) |
| `docs/04` | Tokenizador y sílabas, RSVP, ORP, agrupación, dificultad, adaptativo (§6; las seis causas de exclusión, §6.8), métricas (§7) |
| `docs/05` | Ingesta PDF/EPUB/TXT/MD, limpiadores, pantalla de revisión, fixtures |
| `docs/06` | Generadores de preguntas, `QuestionResolver`, corpus curado, retención |
| `docs/07` | Pantalla de lectura, controles, modos, lector cómodo (§2.9), niveles, sesión, dashboard, biblioteca y tableta (§8.6), ajustes, i18n |
| `docs/08` | Experimentos, transferencia, tests (§6), verificación de timing (§7), **plan por fases (§8)** |
| `docs/09` | Dos revisiones (H1–H14, la segunda en §7) y lo que resolvió cada fase: §8 la 1, §9 la 2… §16 la 9; §17 la auditoría, §18 la instalación en el móvil; §19 la 11 |
| `docs/10` | Cuestionario de 180 decisiones; las 🔴 bloquean la fase 1 |
| `docs/11` | Configuración de Claude Code y flujo de trabajo por fases |

## Reglas duras

1. **`engine/**` y `domain/**` no importan Android.** Ni `android.*`, ni
   `androidx.*`, ni `Context`. Son módulos `kotlin("jvm")`. Si algo necesita
   Android, va en `data/` o en `feature/`.
2. **Ningún WPM de resultado se muestra sin su comprensión.** Resúmenes,
   estadísticas, gráficos, informes y notificaciones: si la comprensión no se
   midió, se dice "sin medir" (`docs/00` P1). El WPM objetivo o en curso del
   lector, los controles y los ajustes sí puede verse solo (`docs/10` §179a).
3. **Nada de `fallbackToDestructiveMigration()`.** Los datos del usuario son
   meses de entrenamiento irreemplazables. Cada cambio de esquema lleva su
   `Migration` y su test.
4. **Nada de `delay()` ni `Thread.sleep()` para temporizar la presentación.**
   El timing se hace con `withFrameNanos` y una línea temporal absoluta que
   cuantiza **instantes**, no duraciones (`docs/02` §2.3). Medir con
   `System.nanoTime`, nunca `currentTimeMillis`.
5. **Las afirmaciones prohibidas de `docs/00` §4 no aparecen en ninguna
   cadena de texto.** Hay un test que lo comprueba (`ForbiddenClaimsTest`).
6. **Cada sesión guarda su configuración congelada.** Si añades un ajuste que
   afecta a la presentación, va también a `SessionConfigSnapshot` con su
   migración y su centinela para las filas antiguas.
7. **Permiso `INTERNET` solo en `qgen/remote` y `data/strength-remote`.** El manifiesto de `app` no lo declara. Lo
   vigila `NetworkPermissionOriginTest` (`:app`) sobre el informe del fusionado de manifiestos: `INTERNET` y
   `usesCleartextTraffic` solo pueden llegar de `:qgen:remote` (el modelo de Ollama, fase 9) y de
   `:data:strength-remote` (el servicio de la fuerza del PC, fase 12), y del `okhttp-android` que trae este último;
   ningún `src/main` fuera de los dos abre conexiones. `CAMERA` solo llega de `:data:strength`
   (`CameraPermissionOriginTest`). El texto en claro vale para toda la app, así que lo que impide un `http` fuera de
   la red local no es el manifiesto sino `RemoteEndpoint`, antes de cada pasada y de cada conexión.
8. **Línea base, transferencia y experimentos solo usan preguntas del corpus
   curado** (`docs/06` §1), nunca preguntas generadas automáticamente.
9. **Una sesión de Claude instala o actualiza Lectio en el móvil del usuario solo con
   `scripts/movil/instalar.sh`.** Vale igual para su tableta, donde vive Lectio desde la fase 11. La regla va
   de instalar, actualizar, desinstalar o borrar los datos de `app.lectio.trainer` en su móvil: nunca `adb uninstall`, `pm clear` ni el «desinstalar y continuar» de
   Android Studio, y ese paquete no se instala ahí por ningún otro camino. Lanzar el bloque de calibración o
   leer logcat, como hace `/timing`, no es tocarlo. Android solo actualiza una app con un APK firmado con **la
   misma clave** —hay una sola, y vive fuera del repositorio— y con un `versionCode` que no baje; cuando algo
   de eso falla, la única salida es desinstalar, que borra `lectio.db`: la regla 3 por la puerta de atrás. Y
   que el número suba no basta: un commit que no contenga lo último instalado puede traer un esquema de Room
   más viejo que la base del móvil, que ya no se abriría nunca, porque no hay migraciones hacia abajo. Si no se
   puede recompilar, el APK de cada versión instalada está en `~/lectio-copias/apk/`, y lo instala **el
   usuario** a mano con `adb install -r` —nunca `-d`—, que también conserva los datos y que Android solo deja
   entrar con la misma clave y un `versionCode` igual o mayor. La de depuración es otra app,
   `app.lectio.trainer.debug` —«Lectio dev» en el lanzador, con su copia diaria en `Documents/Lectio-dev`—,
   que convive con ella sin tocar sus datos (`docs/02` §7).

## Comandos

El daemon de Gradle corre sobre Java 21, fijado en `gradle/gradle-daemon-jvm.properties` (lo
provisiona Gradle si falta). El wrapper arranca con cualquier Java 17+ del `JAVA_HOME` o del PATH,
pero un `JAVA_HOME` que apunte a una ruta rota lo impide. El SDK lo localiza `local.properties`. Los `.sh`
de `scripts/movil/` se lanzan con el bash de Git (`'C:\Program Files\Git\bin\bash.exe'`) o desde una ventana
de Git Bash: en PowerShell, `bash` resuelve al lanzador de WSL, que en esta máquina no tiene distribución, y
PowerShell tampoco acepta `&&` como separador (**G575**).

```bash
./gradlew :engine:rsvp:test              # tests de un motor (JVM, segundos)
./gradlew testDebugUnitTest              # todos los tests unitarios; en los módulos JVM es alias de `test`
./gradlew detekt ktlintCheck             # estilo; `ktlintFormat` corrige lo que puede
./gradlew koverVerify                    # 85 % de líneas en cada :engine:* (docs/10 §154b)
./gradlew :app:assembleDebug             # APK
./gradlew :core:database:testDebugUnitTest --tests '*Migration*'   # desde la primera entidad
./gradlew verifyRoborazziDebug           # capturas de cada :feature:* contra su src/test/screenshots
./gradlew recordRoborazziDebug           # regrabarlas tras un cambio visual deliberado; el PNG va al commit
scripts/timing/.venv/Scripts/python scripts/timing/timing_check.py selftest   # análisis de timing (docs/timing-verification.md)
./gradlew validateCorpus                 # valida el corpus curado (docs/06 §2.3); -Pcorpus= un fichero
bash scripts/movil/crear-clave.sh        # la clave de publicación: UNA vez en la vida de la app, y la ejecuta el usuario
bash scripts/movil/instalar.sh           # instala o actualiza en el móvil la versión de app/build.gradle.kts
bash scripts/movil/instalar.sh -s <serie>        # en la tableta; con más de un dispositivo conectado, nombrándolo
bash scripts/movil/instalar.sh --nueva-version   # con código nuevo: sube la versión en un commit propio e instala esa
```

Al móvil va la compilación de **publicación**, y la pone `instalar.sh` (regla 9, `docs/02` §7). Se firma con
la clave de Lectio, que vive fuera del repositorio —su ruta, en `~/.gradle/gradle.properties`; su huella
pública, en `scripts/movil/huella-clave.txt`—, y sin ella `:app:assembleRelease` se para en `packageRelease`
diciendo qué falta. La versión es `releaseNumber` en `app/build.gradle.kts`, y cada instalación deja la
etiqueta `movil-vN` en su commit en cuanto Android dice `Success`: ese N es el `appVersionCode` que cada sesión
guarda **al abrirse** —una que se retoma tras actualizar se queda con el de antes—, así que nunca se reutiliza
para otro código. El script exige el árbol limpio, sin ficheros sin seguimiento en lo que se compila, y un
commit que contenga la última `movil-vN`; comprueba firma, versión y commit antes de tocar el móvil; al
actualizar copia antes `Documents/Lectio` del móvil —la copia diaria y lo que exportes ahí a mano— a
`~/lectio-copias/` y dice de cuándo es lo más reciente, si el móvil lo da; compila sin la caché de
configuración, que guardaría la contraseña; no instala si compilar cambia algo que git ve o si el checkout
cambia de commit o de rama mientras compila; e instala con `adb install -r`, sin desinstalar ni bajar de
versión nunca. En un emulador solo instala si se le nombra, con `-s` o con `ANDROID_SERIAL`, y con un
dispositivo sin autorizar conectado no elige ninguno. `assembleDebug` y el «Run» de Android Studio dan otra
app, `app.lectio.trainer.debug`: «Lectio dev», con su copia diaria en `Documents/Lectio-dev`. El CI no compila
la de publicación: su `lintVitalRelease` solo corre dentro de `instalar.sh`.

`validateCorpus` **no entra en el CI**: mientras se escribe el corpus, los borradores fallan a
propósito. Lo que sí corre en el CI son los tests de `:tools:corpus-authoring`, y entre ellos el
golden que fija qué tiene que encontrar sobre el piloto de dos textos. Se reconsidera al cerrar la
fase 3, apuntando ya a `docs/corpus/aceptados`.

Las capturas se graban en Windows y el CI las compara en Linux: todas usan `LectioScreenshots.options`
(`:core:testing`), con una tolerancia por píxel de 0,15 que ignora el suavizado distinto de cada sistema
(medido: 0,027 como mucho) y detecta una línea de texto movida 1 px. No se sube: un cambio real la supera.

El entorno de Python con OpenCV y NumPy para `timing_check.py` está en `scripts/timing/.venv`
(ignorado por git). Si falta: `py -3.13 -m venv scripts/timing/.venv` y
`scripts/timing/.venv/Scripts/python -m pip install opencv-python numpy`.

El CI (`.github/workflows/ci.yml`) ejecuta `assembleDebug testDebugUnitTest koverVerify
checkPresentationTiming detekt ktlintCheck verifyRoborazziDebug`. `checkPresentationTiming` es la guarda de la regla 4
en cada `:engine:*`; va explícita porque el CI no ejecuta `check`.

## Convenciones

- Identificadores en inglés; comentarios y documentación en español.
- Commits: `feat(engine/orp): …`, `fix(data/pdf): …`, `docs: …`
- Una rama por fase: `fase-1-lector`, `fase-2-ingesta`…
- Tests de motor en JVM puro. Nada de emulador en el bucle de desarrollo.
- Los ajustes nuevos van a `UserSettings` (Proto) **y** a `SessionConfigSnapshot`.
- Nada de aleatoriedad sin semilla: todo lo que sortea recibe `Random(seed)` y la semilla se guarda.

## Decisiones fijadas (`docs/10`, 17-09-2026)

- **Proyecto:** Lectio · paquete `app.lectio.trainer` · minSdk 26 · repositorio privado, sin
  licencia mientras lo sea y **GPL-3.0 al publicar** · distribución: APK en GitHub Releases
  durante el desarrollo y Google Play al publicar; desde el 07-10-2026, el APK de publicación lleva
  una **firma propia**, con la clave fuera del repositorio, y al móvil va solo con
  `scripts/movil/instalar.sh` (`docs/02` §7); en Play, esa misma clave en Play App Signing y no una
  que genere Google · v1 = camino corto 0→1→2→3→5.
- **Estructura:** los ~25 módulos de `docs/02` §3 con Hilt · Room · DataStore Proto ·
  Navigation Compose con rutas tipadas · `libs.versions.toml`.
- **Lector:** solo vertical, orientación bloqueada durante el bloque · temporización natural por
  defecto, la constante disponible como condición de control · el bloque se renormaliza siempre y
  se muestra el WPM real · duración mínima de palabra 60 ms y tope de 900 WPM · paso de velocidad
  de 25 WPM · ORP proporcional `p = 0,35`, desactivado al instalar, con letra en color y guías ·
  tema del sistema fuera del lector, oscuro dentro.
- **Medida:** umbrales de comprensión en escala **bruta**; la curva se ajusta sobre la corregida y
  convierte el objetivo (`docs/04` §6.2) · línea base obligatoria antes de entrenar · corpus MVP
  de 12 textos × 2 variantes × 6 preguntas · niveles de una sola palanca, el WPM lo fija el
  adaptativo (`docs/07` §6) · **experimentos B y D** en la v1; C se analiza con las observaciones
  pareadas que dejan las sesiones, sin preregistro; E queda para después.
- **Datos:** Auto Backup más exportación diaria · muestras de timing podadas a los 6 meses · sin
  telemetría, los fallos a un fichero local.
- **Fase 11 (16 y 17-10-2026):** **todo en la tableta** (Galaxy Tab S10 FE+), solo en vertical; el
  Pixel 7 no entrena más · el lector cómodo, solo para los libros que entrenas, es **una sesión propia
  fuera de la medida** (§172c) · vuelve el EPUB sin DRM (§66d) · fuera de los lectores, la paleta de las
  maquetas **sin Material You** (§113c) · el lector cómodo en Sepia y Literata · una página cuenta como
  leída solo con tiempo (1.000 palabras por minuto como mucho) · la **sexta causa de exclusión** (G676).

Sin decidir: `docs/10` §168–170; §169 y §170 son personales. Los documentos asumen "medición rigurosa"
y "un resultado negativo es válido". El hueco **H6** se cerró al abrir la fase 2 (`docs/04` §1.1).

## Estado

**Hoy, 25-10-2026, lo último: Lectio 0.9 está en la tableta**, la de publicación, con `instalar.sh --nueva-version -s R52Y80C7D9A` desde `ejercicios-campayo` (etiqueta `movil-v9` en `9dd1a0fc`, APK en `~/lectio-copias/apk/lectio-0.9-9dd1a0fce.apk`), sin desinstalar. Lleva los **85 textos del corpus** (180 conjuntos), la opción «Textos del corpus primero» (apagada de fábrica) y el modo de refresco de G933. Calibración de timing en esa 0.9: pasa (error medio 0,34 fotogramas, p95 0,78, panel a 90 Hz). Antes de actualizar se copió `Documents/Lectio` a `~/lectio-copias/2026-10-25_144448-antes-de-la-9`, pero esa copia no trae lo de hoy: la última copia diaria de la app es del 23-10. `movil-v9` y el commit **no están subidos a GitHub**.

**Hoy, 25-10-2026, la oleada 3 del corpus: cincuenta textos más** (`div-029` a `div-078`), en `borradores/` con su ficha, calidad B y **en la app** (`data/corpus/src/main/assets/corpus`: **85 textos y 180 conjuntos** de preguntas): 26 de informática, redes y ciberseguridad y 24 de química, física, biología, astronomía, geología, matemáticas, tecnología y lingüística (lista en `temas-candidatos.md`). Mismo flujo mínimo v3 (G936, `docs/09` §28): una sola edición de Wikipedia, un agente `corpus-lector` por texto —ahora con `Write`, y 20 a la vez como mucho— y un script que repara lo que se puede sin modelo. Los 85 textos de `borradores/` pasan el validador con 0 errores y quedan 163 avisos de diseño en las fichas. **Coste real: 12,4 M de tokens brutos (247.000 por texto)**, no los ~4,5 M que se estimaron con la cifra de cada agente, que no cuenta la caché. Como los de la oleada 2, sin segunda fuente ni verificación por otro modelo: sus hechos piden más revisión humana. Sin subir ni instalar en la tableta.

**Hoy, 25-10-2026, la oleada 2 del corpus: diez textos de informática, redes y ciberseguridad** (`div-019` a `div-028`: año 2038, generales bizantinos, memoria virtual, coma flotante, BGP, Spanning Tree, ARP, Heartbleed, desbordamiento de búfer y Spectre), en `borradores/` con su ficha, calidad B y **en la app** (`data/corpus/src/main/assets/corpus`: **35 textos y 80 conjuntos** con los doce del MVP y los trece de Wikipedia; sin instalar en la tableta). Se escribieron con el **flujo mínimo v3** (`scripts/corpus/v3.py`, G935, `docs/09` §28), pedido por el usuario para gastar el menor número de tokens: una sola edición de Wikipedia, un agente `corpus-lector` por texto y todo lo demás en un script —167.000 tokens brutos por texto, contra ~1,5 M del v2—. Pasan el validador con 0 errores y las guardas de fidelidad (cifras y nombres de la fuente, sin copiar), pero **sin segunda fuente ni verificación por otro modelo**: sus hechos piden más revisión humana. Los temas 101–130 (informática, redes, ciberseguridad) se añadieron a `temas-candidatos.md`.

**Hoy, 25-10-2026, lo último: «Textos del corpus primero»** en Ajustes › Entrenamiento (G934, `docs/09` §27), apagado de fábrica. Encendido, los pasos de lectura de «Entrenar» usan antes los del corpus —los de Wikipedia y los del MVP sin reservar— que los PDF del usuario: en la completa, fijaciones, grupos y nivel, y el par en un PDF; en la corta, los dos. En `ejercicios-campayo`, probado en local (`:domain`, `:core:model`, `:core:datastore`, `:feature:settings` con sus dos capturas regrabadas, `:core:i18n`, estilo) y **sin instalar**.

**Hoy, 25-10-2026, al final: encontrada la causa del timing de la tableta, y arreglada** (G933, `docs/09` §26). La app pedía el modo de más refresco solo si era más rápido que el actual, y en la SM-X620 el «actual» ya es el de 90 Hz: no pedía nada, y el panel, de refresco variable, bajaba a **30 Hz** con la palabra quieta. Ahora lo pide siempre. Verificado en la tableta con Lectio dev: tres bloques de calibración que **pasan** (p95 de 0,76–0,79 fotogramas, el panel a 90 Hz), contra el 2,46 de la 0.7 de publicación. **Y ya está en la de publicación: Lectio 0.8** (`movil-v8` en `67695cc5`, APK en `~/lectio-copias/apk/lectio-0.8-67695cc5d.apk`), instalada con `instalar.sh --nueva-version` sin desinstalar, con dos bloques de calibración que pasan (p95 de 0,77 y 0,78 fotogramas). Desde ahora las lecturas de la tableta pueden contar; las hechas antes siguen fuera del análisis. Sin probar: 60 Hz fijos y el ahorro de batería.

**Hoy, 25-10-2026, después: Lectio 0.7 está en la tableta**, la de publicación, con `instalar.sh --nueva-version -s R52Y80C7D9A` desde `ejercicios-campayo` (etiqueta `movil-v7` en `ef6d466e`, APK en `~/lectio-copias/apk/lectio-0.7-ef6d466ed.apk`), sin desinstalar: lleva los distractores parecidos y los trece textos de Wikipedia. La copia previa de `Documents/Lectio` no traía lo de hoy; el volcado que el usuario exportó a las 11:47 —en Descargas— se guardó a mano en `~/lectio-copias/2026-10-25_114543-antes-de-la-7/`. **Lo que enseñó ese volcado:** la sesión completa de hoy (`825cc428`, 21 min) es de entrenamiento y no una línea base, que es otra sesión y no puede quedar medida hasta A5; los cuatro textos reservados siguen sin leer. Y **en la tableta ninguna lectura larga pasa el timing**: p95 de 25–31 ms a 90 Hz contra el límite de 1,5 fotogramas (16,7 ms), con las palabras 1–3 fotogramas tarde y la siguiente acortada, también el 21-10. Así que cada sesión de la tableta queda fuera del análisis y el adaptativo no aprende (`NOT_MEASURED`). La verificación de timing en la tableta, pendiente desde la fase 11, es lo siguiente.

**Hoy, 25-10-2026: los trece textos de Wikipedia van en la app**, en `ejercicios-campayo` y sin instalar en ningún dispositivo. `div-006` a `div-018` —los once de `docs/corpus/borradores` y los dos del piloto barato, `div-017` y `div-018`, traídos a `borradores`— están en `data/corpus/src/main/assets/corpus` junto a los doce del MVP: **25 textos y 60 conjuntos**, todos calidad B, y los 25 pasan `validateCorpus` con 0 errores (**G932**, `docs/09` §25). En el entrenamiento salen detrás de los textos propios, un trozo cada uno; el par de la completa sigue pidiendo un texto propio de dos trozos. Lo que cuesta, y el usuario lo aceptó: un texto con el que se entrena ya no sirve para un experimento. Probado: `:data:corpus` (tests, detekt, ktlint). Llegan a la tableta con la próxima instalación.

**Hoy, 23-10-2026: las opciones A–D de los ejercicios y del cloze se parecen a la correcta**, en `ejercicios-campayo` y sin instalar en ningún dispositivo. Lo pidió el usuario tras entrenar: en el campo visual de la sesión corta las opciones no se parecían en nada, y el cloze de un libro ponía un adjetivo entre tres sustantivos que no cabían. Ahora las falsas de los ejercicios comparten con la correcta la longitud, el marco —primera y última letra— y la silueta, por peldaños y con las letras de dentro al azar (`SimilarWords`, **G919**), en el campo visual, las columnas, el flash de grupo, la palabra objetivo y «¿cuál no salió?»; es otra tarea, `GENERATOR_VERSION` sube a **2** y la serie de umbrales, la tendencia y la tarjeta del panel solo juntan pasadas con los mismos estímulos, contando las que dejan fuera (**G923**). El cloze elige distractores con la forma gramatical de la palabra oculta y con la clase que el trozo deja adivinar por lo que cada palabra tiene a la izquierda, con la concordancia del determinante, y sin tres así no pregunta el hueco (**G920–G921**); y pregunta por lo que importa: las frases más centrales primero —también la frase alterada—, las palabras del tema y las raras, nada de gramática ni de mayúsculas, sin repetir la frase que otro ítem enseña entera (**G922**, versión `LOCAL_2`). Las decisiones, en `docs/09` §24; las cifras 🟦, en `docs/01` §2.21; el algoritmo, en `docs/04` §8.1 y `docs/06` §3.1. Probado lo tocado, en local: los tests de los cinco módulos, detekt y ktlint, y la captura `card_drill` regrabada. **Nada de esto se ha visto en la tableta**, y los cortes de subida de los cinco ejercicios con falsas parecidas quedan sin recalibrar: con la tarea nueva los umbrales serán más altos. Lo que queda de ayer sigue igual: la restauración con una copia diaria real de la tableta.

**Y una segunda vuelta el mismo día, con ejemplos delante (G924–G931, `docs/09` §24):** se generaron cuestionarios reales sobre los veintitrés textos del corpus y tres fragmentos de EPUB, y el usuario aprobó ocho pulidos: los numerales con letras como forma propia del cloze; «no», «ya», «nunca», «siempre» como pista de verbo y los infinitivos y gerundios con pronombre como lo que son; en un hueco de nombre, fuera lo visto dos veces sin determinante; más palabras que no son hueco; el conjunto **respeta el reparto pedido** y reparte lo libre de uno en uno —la idea principal, que no entraba en ningún texto, entra siempre que se genera—; la frase alterada **cambia también una palabra de contenido** y pasa de cinco textos a todos; el generador local **recibe por fin la lista de frecuencias** (`QuestionsModule`), sin la cual la rareza nunca había contado en la app; y el conjunto de palabras de los ejercicios deja fuera los nombres y el inglés que sus letras delatan (`…:3-8:v2`, misma serie). Cada conjunto trae ahora dos frases alteradas, un orden, dos huecos y la idea principal, más la trampa. Probado lo tocado: `:qgen:local`, `:data:sessions`, estilo, cobertura y la compilación de `:app`. La trampa sigue como estaba y se nota: queda apuntada en `docs/09` §24. **Lectio dev 0.6-dev está en la tableta desde el 23-10-2026 a las 14:23** —compilada desde `main` más los cinco commits de código, en un worktree corto, e instalada con `adb install -r` sin tocar la de publicación— para que el usuario pruebe allí los ejercicios y los cuestionarios; todavía no los ha probado. Las decisiones se renumeraron a **G919–G931** porque `main` ya usaba G909–G918 para la C2, y `main` está traído a la rama (fusión del 23-10-2026), que vuelve a llevar la versión 6; el CI entero en local pasó sobre la rama fusionada (605 suites y 6.108 tests, 0 fallos), y **`main` avanzó a ella por avance rápido el mismo día y se subió a GitHub** (`git push origin main`), con `[skip ci]` en la punta: ninguna pasada del CI.

**Hoy, 22-10-2026, lo último: Lectio 0.6 está instalada en la tableta** (SM-X620, Android 16), la de publicación,
con `instalar.sh --nueva-version -s R52Y80C7D9A` desde el worktree `sleepy-lamarr-1e24a7`, en el commit
`40a7af5c3` (etiqueta `movil-v6`), que es `main` con `ejercicios-campayo` fusionada: lleva la C2 entera (las dos
entregas), las pantallas de la tableta y los siete flecos de la fase 11. Actualizó la v5 **sin desinstalar**: la
misma firma, la versión 5 → 6, y `adb install -r`; el APK está en `~/lectio-copias/apk/lectio-0.6-40a7af5c3.apk`. La tableta
**no tenía nada en `Documents/Lectio`**, así que no se copió nada antes: la copia diaria no ha escrito todavía ahí,
y lo exportado a mano tampoco. Es la primera actualización de publicación sobre datos reales de la tableta (las
sesiones de fuerza del 22-10). Fue la primera vez que `--nueva-version` pasa por encima de datos que no se pueden
rehacer en un dispositivo de verdad, y la tableta dice `versionCode=6`. `main` avanzó a este commit, con esta nota
encima, por avance rápido el mismo día, y **subido a GitHub con la etiqueta** (`main` en `7e6d1522`, con `[skip ci]`
en la punta: ninguna pasada del CI); la rama `ejercicios-campayo` quedó por detrás hasta que se le trajo `main` el 23-10-2026.

**Hoy, 22-10-2026, más tarde: la C2, segunda entrega — la técnica como medida, sin juzgarla** (G914–G918 en `docs/09`
§20; las reglas en `docs/04` §9.11; la pantalla en `docs/07` §11.12). El detector rellena los cuatro atributos de cada rep
que iban a null desde la capa A: **el recorrido y la velocidad media de la subida**, en centímetros solo con **el disco
de 20 kg en los soportes como escala** (su diámetro de la cabecera sobre la altura en píxeles de sus pilas,
`DiscReader.mm_per_px`; sin ese disco con su diámetro, null), y **las dos marcas**: arriba en los tres ejercicios
(sentadilla: la cadera de vuelta a su altura de pie; banca: los brazos extendidos; dominadas: la nariz sobre la línea de
las muñecas) y abajo solo en las dominadas (los brazos extendidos), null en sentadilla y banca porque de frente no se
ven. Todas las cifras son 🟦 y entran en el `thresholdsHash`; el servicio pasa a **0.3.1**, desplegado en el PC desde la
pestaña del terminal, y reanalizó las dos grabaciones: las mismas 39 y 4 reps en los mismos instantes, **ni un
centímetro** (las cabeceras van sin el diámetro de los discos) y las marcas: en las dominadas, las dos «arriba no» son
las dos parciales que el usuario contó; en las 25 sentadillas, 20 «sí» y 5 «no» —la primera de cada serie, en la que
el usuario abre los pies tras salir del rack y la cadera queda más baja que al salir, y la rep partida por un tirón—.
La tableta no cambia de esquema: `SessionLog` da cada rep con su velocidad y su recorrido (solo con la escala congelada)
y cada serie con la media del recorrido y cuántas reps llegaron arriba y abajo; en el registro, **«Reps» despliega las
de una serie** —«Rep 3 · bajada 1,2 s · subida 0,8 s · 41 cm/s · recorrido 52 cm · arriba sí · abajo sin medir»— y
«N completas» sigue pidiendo las dos marcas, así que en banca y sentadilla se dice «arriba 5 de 5 · abajo sin medir».
Un defecto que solo las grabaciones reales enseñaron: la ventana de la mediana de cada instante medía un fotograma
justo y los de la cámara bailan; va a fotograma y medio (0.3.1). **Sin tocar**: las confianzas, su umbral y la
ventana de la escala del torso (G913). **Los centímetros no se dan por buenos hasta la tercera sesión**, con la
cámara a la altura de la cadera y el diámetro de los discos en «Discos y peso corporal»: la escala es la del plano de
los soportes, y quien se aparta de ellos sale algo largo (G914). Probado lo tocado: `pc/fuerza` entero (631 tests),
`:engine:strength` (245, Kover), `:feature:strength` (231, capturas regrabadas y una nueva), `:data:export` (191),
`:core:i18n` (17), detekt y ktlint.

**Hoy, 22-10-2026, al final: los siete flecos del cierre de la fase 11 están arreglados** en `ejercicios-campayo`,
encima de las pantallas de la tableta y sin instalar en ningún dispositivo: importar y pegar llevan a la **ficha del
texto** y no al RSVP de corrido, y atrás vuelve a donde se empezó (G902); el botón del RSVP se llama **«Entrenar en
RSVP»** en la tarjeta de seguir y en la ficha, para no confundirlo con el «Entrenar» del programa (G903); un subrayado
con nota lleva un punto donde acaba (G904); un título que viene del nombre del fichero pierde los guiones bajos, y la
portada generada encoge la letra para que quepa su palabra más larga (G905); el epígrafe va sin guiones (G906); tocar
una hoja, o hacer algo en ella, sujeta la pantalla como tocar la página (G907); y cerrar «Aa» con un cambio que no
repagina, sin sesión abierta, reinicia la visita (G908). Las decisiones, **G902–G908** en `docs/09` §23; la lista de
la fase 11 en `docs/08` §8 dice cuál se resolvió y cuál sigue: el renglón justificado que Android encoge. Probado lo
tocado, en local: los tests de los nueve módulos, detekt y ktlint, y las capturas del inicio, la biblioteca y el lector
regrabadas por la etiqueta nueva (once PNG), con las del lector cómodo y las de importar sin cambios. **Nada de esto se
ha visto en la tableta.** La **restauración con una copia diaria real** de la tableta en el emulador **no se hizo**: la
SM-X620 no estuvo conectada por USB en toda la tarde. Sigue pendiente, y es lo primero al enchufarla: traer
`Documents/Lectio` con `adb pull` —solo leer, nunca instalar— y restaurar el `lectio-full.json` en el emulador.

**Hoy, 22-10-2026, la fuerza: las dos primeras sesiones reales y la C2, primera entrega** (G909–G913 en `docs/09`
§20; las reglas en `docs/04` §9.10). El usuario grabó dos sesiones con la tableta **en el suelo** y las sentadillas de
espaldas: el detector de la C1 dio las 25 sentadillas más 8 que no lo eran (sacar y devolver la barra) y ninguna de
las 6 dominadas. Hecho: el detector ve **colgado por las manos quietas en la barra** (con histéresis) y **no cuenta
como sentadilla lo que se hace andando**, con una guarda que se abstiene si los tobillos están en el borde de la
imagen —en esas dos sesiones lo están siempre—; En la sesión de 11 min, **las mismas 33 sentadillas** que la C1 —las 25 y las 8 que no lo son, porque con los tobillos en el borde la regla de los pies se abstiene— y **las seis dominadas, seis** (3 + 3, con confianzas de 0,64 a 0,71; el colgado quieto de 16 s, ninguna), donde la C1 daba cero. En la de 34 s, **tres de las cuatro dominadas** —la C1 daba cero; antes de conservar las manos por un fotograma perdido, dos— y la misma «sentadilla» del aterrizaje, con los tobillos en el borde; la cuarta, la que se suelta de la barra a mitad de la bajada, es la de G913. En los 50 vídeos de Mendeley —de frente, con los pies a la vista, sin trípode y en un gimnasio con gente—, **284 → 279 reps estrictas y 645 → 636 relajadas**: de las cinco estrictas que se van, una es un dip recolocando los pies al empezar (`subject_006`), que no es una sentadilla; dos son sentadillas de verdad en los dos primeros segundos del vídeo, con la cámara todavía moviéndose y con ella los tobillos en la imagen (`016`, `022`); una, la última de una serie que acaba abriendo los pies (`015`); y una, hecha mientras otra persona cruza por delante (`022_bad`). Ninguna de las cuatro se da grabando con trípode y sin nadie delante, que es como graba el usuario; de las nueve relajadas, cinco son esas y cuatro no se han mirado una a una (el contador relajado no guarda instantes). El servicio pasa a **0.2.0** y **vuelve a analizar al
arrancar las grabaciones cuyo análisis es de otro analizador** (cierra G863): las sesiones provisionales se reanalizan
solas con cada detector mejor. Y **Fuerza vuelve a preguntar al PC y a pedir el análisis cada 30 s** sin salir de la
pantalla. **Sin tocar, a propósito**: las confianzas (0,40–0,65 frente al umbral de 0,80), que esperan a la tercera
sesión con la cámara a la altura de la cadera. Pulido también lo que se vio al conectar: el `README` del servicio
explica el interruptor de Windows que bloqueaba la wifi («Bloquear todas las conexiones entrantes» de la red privada).
Probado lo tocado: `pc/fuerza` entero (621 tests), `:feature:strength` y `:data:strength-remote` con detekt y ktlint.

**Hoy, 22-10-2026: las pantallas que no miden usan el ancho de la tableta**, en `ejercicios-campayo` (Lectio 0.5),
fusionada por avance ese mismo día desde la rama en que se hizo, `claude/vigorous-blackburn-55f737`; **no está en
`main` ni instalada**.
Una columna de 720 dp centrada para Ajustes, «Entrenar», el perfil, el anfitrión de la sesión, los cuestionarios, la
fatiga, los resúmenes, la pestaña de sesiones, el preregistro y el informe, pegar un texto y la revisión de importar;
dos columnas para el inicio, las tarjetas iguales del panel y la lista de experimentos (`contentSideMargin` y
`WideGrid` en `:core:ui`, junto al umbral de 700 dp). Nada de lo que mide cambia —el lector RSVP, el modo 1, los
ejercicios, la calibración, el lector cómodo y la fuerza— y **en el móvil no cambia ni un píxel**: sus capturas no se
regrabaron y `verifyRoborazziDebug` pasa. Veinte capturas de tableta nuevas; las decisiones, **G897–G901** en `docs/09`
§22, y las pantallas en `docs/07` §8.6. Probado en el AVD `Lectio_Tableta` con Lectio dev (inicio, panel y Ajustes).
**Lo que queda:** verlo en la SM-X620 con Lectio dev —no estaba conectada— y llevarlo a la de publicación cuando lo
decidas (`instalar.sh --nueva-version`, regla 9).


**Hoy, 21-10-2026, al final: Lectio 0.3 está instalada en la tableta** (Samsung SM-X620, Android 16), la de
publicación, con `instalar.sh --nueva-version` desde `main`: `versionCode` 3, sin `DEBUGGABLE`, etiqueta `movil-v3` en
`5e741ac7` y el APK en `~/lectio-copias/apk/lectio-0.3-5e741ac7b.apk`. Fue su **primera instalación** allí —solo
estaba Lectio dev, que sigue y no comparte datos con ella—. Lleva la lectura entera y la fuerza con su entrada en el
inicio. Lo tuyo en la tableta, la primera vez: Lectio sin restricciones de batería y fuera de «Apps en suspensión»,
la verificación de timing (Ajustes → Diagnóstico) y la hora del aviso. El móvil sigue en la 0.2.

**Hoy, 21-10-2026: la fase 12 entra en `main`, sin cerrar.** Es el **registro de fuerza con cámara**: la tableta en
un trípode, de frente, graba la banca, la sentadilla y las dominadas; el PC del usuario (`pc/fuerza`, Python) las
analiza con RTMPose en la gráfica, y la tableta decide las series, las reps, la carga por el grosor de los discos y
lo dudoso, que pregunta en el descanso. Su propia base, `strength.db` **v1**, y sus ajustes en
`strength_settings.pb` (G758, G759); cuatro módulos, **46–49** —`:engine:strength`, `:data:strength`,
`:data:strength-remote` (el segundo con `INTERNET`) y `:feature:strength`—. Hechas las capas **A** (datos), **B**
(captura y enlace), **D** (la sesión en vivo), **E** (registro, clips y panel), **C1** (el detector sin calibrar) y
**C2a** (la carga por el grosor), con su revisión. Las decisiones, **G757–G886** en `docs/09` §20 —renumeradas al
fusionar: la fase empezó en G700 en su rama y chocaba con la 11, que llega a G756 (G760)—; la fase y su criterio, en
`docs/08` §8. **Lo que falta, y por qué no está:** la **C2**, calibrar el detector y la carga, y la **F**, las diez
sesiones del criterio, piden **sesiones reales tuyas** grabadas de frente con la tableta a la altura de la cadera; y
de la **G**, la de publicación en la tableta (`instalar.sh`, regla 9), que pide la contraseña de la clave. Desde el 21-10-2026 **la fuerza tiene su entrada en el inicio** (G891), también en la de publicación; el detector
sigue presentándose como `uncalibrated/`: ninguna sesión que analice queda definitiva (G849).
CI entero en local con `main` dentro: **619 suites y 6.187 tests**, 0 fallos, y los 615 de `pc/fuerza`. Antes de grabar: `pc/fuerza/instalar-acceso.ps1` otra vez en el PC (baja ~2 GB del detector), y el diámetro y el
grosor de cada disco en «Discos y peso corporal».

**También el 21-10-2026: los dos arreglos del 07-10-2026 que se habían quedado fuera entran en `main`.** Una
sesión abierta con otra versión de la app ya no se retoma: se cierra como incompleta, igual que una caducada
(`fix-retomar-otra-version`, **G571–G572**, que tenían el hueco reservado en `docs/09` §18); y el bloque de
calibración dice cómo cuenta una sesión que no deja (`fix-calibracion-sin-sesion`). Ninguno cambia el esquema. Al traerlos, los
tests de la fase 11 que construyen `SessionLifecycle` ganaron la versión instalada, y el doble del lector cómodo,
la consulta nueva. CI entero en local: **620 suites y 6.199 tests**, 0 fallos.

**El 21-10-2026, antes: la fase 11 está hecha.** Es el **lector cómodo, el EPUB y la tableta**, en la rama
`fase-11-lector-comodo`, que sale de `main` con `movil-instalacion` dentro (PR #23) y trajo también el PR #24.
Lo que hay, por capas: **A**, `lectio.db` **v12** —`ReadingMode.COMFORT`, marcadores y subrayados anclados al
texto, el cuestionario del libro con alcance de capítulo, la serie, la portada y los ajustes del cómodo en el
Proto y en `SessionConfigSnapshot`—, con su `MIGRATION_11_12` y el `12.json` en git; **B**, el EPUB sin DRM en
`:data:ingest-epub` (módulo **44**), con Jsoup solo para analizar; **C**, la página rica de `:feature:bookreader`
(módulo **45**) —cursivas, escenas, citas y epígrafes, justificado y guiones—, aparte del modo 1, que no cambió;
**D**, el lector cómodo: toques 30/40/30, «Aa», índice, marcas, búsqueda, diccionario sin red, páginas de fin y
«Entrenar desde aquí», que abre el RSVP de corrido en la página y vuelve a ella en la palabra a la que se llegó;
**E**, la biblioteca al estilo ReadEra —Libros · Autores · Series · Corpus, estantes y la carpeta vigilada—, la
ficha con «Seguir leyendo» (páginas) y «Entrenar» (RSVP) y cuatro pestañas, la tarjeta del inicio como la ficha y
la paleta de las maquetas sin Material You; **F**, la tableta medida —Android 16 (API 36), **900 × 1.440 dp**—, con
la rejilla y la ficha al lado desde 700 dp; y **G**, el cierre: el CI entero, el barrido de honestidad, el auditor
de datos, una revisión ligera y el recorrido en el emulador. Las decisiones, **G576–G676** en `docs/09` §19; las
pantallas, en `docs/07` §2.9 y §8.6; la fase y su criterio, en `docs/08` §8. **Del criterio, cinco de ocho
cumplidos** —los fixtures EPUB, las puertas de la medida, las marcas en el volcado y el paquete, la v12 y el CI
entero en verde, **514 suites y 5.230 tests**—, **el 2 con su límite**, **el 6 salvo un paso** y **el 8,
tuyo**. El recorrido entero, en un emulador de móvil y en uno de tableta, salió sin un cierre, menos abrir el
cuestionario del capítulo con preguntas, porque Ollama no corría en el PC; la pestaña «Preguntas» sí se vio.

**Lo que de verdad importa de la fase 11, en cuatro cosas:**
- **Leer en páginas no es una medida, y no se hace pasar por una.** Cada trozo leído es una sesión `COMFORT`
  fuera de todo lo que mide —el análisis (la quinta causa de exclusión), el adaptativo, los niveles, la
  transferencia, las estadísticas—, pero mueve el marcador y deja leídos sus trozos. Y deja huella en lo que sí
  se mide: una lectura medida de un trozo ya empezado en páginas queda fuera del análisis (**la sexta causa,
  G676**, decisión tuya) y una sonda releída en páginas sale de la tarjeta de retención (G596). Las dos se deducen
  de las sesiones, sin columna nueva.
- **Una página solo cuenta como leída con tiempo** (tu regla: como mucho 1.000 palabras por minuto), y nada se
  escribe hasta la primera que cuenta: abrir, mirar o saltar no mueven el marcador.
- **Releer no mueve el marcador** (G582), y ese es el límite del criterio 2: con un capítulo sin leer, las
  páginas aterrizan donde paró el RSVP y la ficha y el inicio dicen lo mismo, visto en el emulador; con uno **ya
  leído**, las páginas aterrizan bien, pero la ficha y el inicio siguen en el marcador.
- **La revisión del cierre encontró un defecto grave que ningún test veía**: en la tableta, la ficha de al lado
  mandaba las acciones del libro anterior con el identificador del nuevo, y podía gastar un texto reservado.
  Arreglado. El recorrido dejó cuatro arreglos más y límites que `docs/08` §8 escribe: lo importado se abre al
  momento en el RSVP de corrido, un subrayado con nota no se ve en la página, hay dos «Entrenar» en el inicio y el
  diálogo de parar el RSVP nombra una lista de trozos que ya no existe.

**Dónde está la rama.** Desde el 17-10-2026 no se sube nada que dispare el CI de GitHub (lo pediste tú), así
que **la fase no está subida como `fase-*`**: en GitHub, `fase-11-lector-comodo` se quedó en la capa C
(`2243a3f1`, subida antes de esa petición), y la copia entera está en **`respaldo/fase-11-lector-comodo`**. **El
PR a `main` está pendiente** de cómo lo quieras abrir, porque un PR dispara el CI. Desde el 17-10-2026, además,
se prueba solo lo que cambia, sin revisiones por capa ni pruebas de mutación: la capa E y el cierre no tuvieron
revisión adversarial con refutadores, como las anteriores. **Lo tuyo** está en «Lo que queda, y es tuyo», más
abajo: lo que era del móvil —la batería, el timing y la hora del aviso— pasa a la tableta, con su instalación.

**El 09-10-2026:** **Lectio está instalada en tu móvil.** `scripts/movil/instalar.sh` hizo la primera
instalación en tu Pixel 7 —físico, Android 17 (**API 37**), 411 dp de ancho— desde el commit `3bfc60bc` de
`movil-instalacion`: `app.lectio.trainer` **0.2** (`versionCode` 2), sin la marca `DEBUGGABLE`, con la
etiqueta `movil-v2` en ese commit y el APK guardado en `~/lectio-copias/apk/lectio-0.2-3bfc60bce.apk`.
Comprobado leyendo el APK del propio móvil, y no por lo que dijo el script: un solo firmante, y la huella
SHA-256 de su certificado es la commiteada, así que el requisito de la firma que Android exige para actualizar sin
desinstalar está comprobado; la otra mitad es que el `versionCode` no baje, y ninguna actualización ha pasado
todavía por ese teléfono. En ese móvil **no había ninguna Lectio** —tampoco la de depuración de la fase 1, que se instaló allí el
19-09-2026 y ya no estaba; no consta cuándo se quitó—, así que la
instalación fue limpia y allí no se ejercitaron la copia previa de `Documents/Lectio`, el rescate con
`run-as` (G564), la parada por firma distinta ni **ninguna actualización**: la única 2 → 3 → … → 6 sigue
siendo la del emulador, y la próxima vez que `instalar.sh` toque ese móvil, **si antes has usado la
app**, será la primera que este camino pase por encima de datos que no se pueden rehacer. El script tal como está hoy —con `5752e581` dentro, que es
posterior al código con que se probó el 07-10— **se ha ejecutado una sola vez**, esa. **Y la app no se ha
abierto todavía:** nada de la interfaz, ni una sesión, ni una copia diaria escrita por la app, ni un PDF tuyo,
ni el libro contra tu PC se han visto en un dispositivo de verdad, y `Documents/Lectio` ni existe aún en el
móvil. Todo lo que las fases anteriores dejaron como «probar en tu móvil» **ya tiene la app allí** y sigue sin
hacerse: cambió la causa, no el veredicto. Dos cosas que costó el día y quedan escritas: la contraseña de la
clave tiene que ser **solo ASCII** (**G573**), porque la que se escribe en el prompt de `keytool` no es la
cadena que llega por `-storepass:env`, y los dos scripts se lanzan con el bash de Git, porque en PowerShell
`bash` es el lanzador de WSL (**G575**). Lo que entonces quedaba —`git push origin HEAD movil-v2`, que ya
está en GitHub; Lectio **sin restricciones** de batería; la verificación de timing (`docs/08` §7); y la hora
del aviso— **pasó a la tableta** con la fase 11: la primera viñeta de «Lo que queda».

**El 07-10-2026:** se escribió con qué instalar Lectio en tu móvil y actualizarla sin desinstalar nunca, en la rama
`movil-instalacion`, que sale de `fix-auditoria` (ninguna de las dos está en `main`). Lo que hay: la
compilación de publicación con **firma propia** —la clave, fuera del repositorio; sin ella `packageRelease`
se para—; `versionCode` desde **2** (el 1 lo llevan todas las compilaciones hasta el 07-10-2026, también la de
depuración de la fase 1 que se instaló en tu móvil), con la etiqueta `movil-vN` en el commit de cada versión;
la de depuración como otra app, `app.lectio.trainer.debug`, que se llama «Lectio dev» y deja su copia diaria
en `Documents/Lectio-dev`; `scripts/movil/crear-clave.sh`, que se niega a crear una segunda clave; y
`scripts/movil/instalar.sh`, que nunca desinstala ni baja de versión, en un emulador solo instala si se le
nombra —con `-s` o con `ANDROID_SERIAL`— y se para antes de tocar el móvil si la firma, la versión o el commit
no cuadran (regla 9; el cómo, en `docs/02` §7; las decisiones, **G543–G570** y, de la instalación de
verdad, **G573–G575**, en `docs/09` §18). **Probado en
un emulador limpio** con dos claves de usar y tirar —la primera instalación, una sesión que sobrevive a la
actualización 2 → 3 y ocho de las paradas del script—. Después, una revisión adversarial —cinco lentes, tres
refutadores por hallazgo— dejó 35 hallazgos en pie, y sus arreglos, **G559–G570**, cambiaron los dos scripts
y la app. CI entero en verde en local con ellos: **400 suites y 4.193 tests**, 0 fallos (399 y 4.189 antes de
la revisión). **Vuelto a probar el 07-10-2026 con el `instalar.sh` de entonces** —`467107ed` y `2a638539`,
antes de que `5752e581` lo volviera a tocar— en el mismo emulador y, al final, en el AVD `Pixel_7`:
la sesión de la 2 sigue ahí tras 2 → 3 → 4 → 5 → 6; `--nueva-version` copia `Documents/Lectio` y dice de
cuándo es lo más reciente, compila sin la caché de configuración, etiqueta en cuanto Android dice `Success` y
avisa de la sesión a medias; una versión instalada sin etiqueta da sus dos salidas, sin bucle; se para con un
emulador sin nombrar, con la instalada más nueva, con un fichero sin seguimiento y con un commit sin la
última etiqueta; las dos apps se llaman «Lectio» y «Lectio dev»; y con una Lectio de depuración vieja con
datos, en el `Pixel_7`, copia sus datos con `run-as` y se para sin tocarla. **Sin probar con el código de
aquel día:** la parada si el commit o la rama cambian mientras compila, la segunda comprobación de primer plano,
un dispositivo sin autorizar junto a otro, `keytool` que falta, los mensajes nuevos de `crear-clave.sh` y la
verificación de timing por enlace profundo (se probó con el APK de antes). **Y sin probar aquel día:** las
preguntas de `crear-clave.sh` en una terminal, una copia diaria escrita por la app de verdad y nada en tu
móvil. Qué pasó de eso el 09-10-2026 y qué sigue sin pasar, en el párrafo de arriba.

**Y encima, en la rama `fix-retomar-otra-version`** (también del 07-10-2026, sale de `movil-instalacion`;
**fusionada en `main` el 21-10-2026**):
**una sesión abierta con otra versión de la app ya no se retoma**, aunque esté dentro de los 30 minutos; se
cierra como incompleta, igual que una caducada, en `SessionLifecycle.closeExpired`, por donde pasan todos los
caminos de retomar. Era la tarea aparte de G568: sin ella, lo leído tras actualizar quedaba bajo el número de
la versión con que se abrió la sesión. Sin cambio de esquema, y el calentamiento, que no miraba ni la ventana,
ahora la mira. `instalar.sh` deja de avisarlo. CI entero en verde en local: **400 suites y 4.200 tests**, 0
fallos. Sin probar en un dispositivo. Las decisiones, **G571–G572** al final de `docs/09` §18.

**El 02-10-2026:** la fase 9 sigue siendo la última fase y está hecha. Encima de ella hay una
**auditoría de la app ya cerrada** con 24 arreglos, en la rama `fix-auditoria`. `main` sigue en el PR
#18 (la fase 8): ni la fase 9 ni la auditoría están fusionadas.

Fase **9 — LLM aplicado**, abierta y hecha entera el 30-09-2026 en la rama `fase-9-llm-aplicado`, que
sale de `main` con la fase 8 ya fusionada (PR #18, merge `09a8b745`). **Reducida por decisión tuya** a
una sola función: leer un libro **de corrido** —la app lleva la cuenta del capítulo, la página y la
palabra exacta— y, al terminarlo, responder preguntas A–D que genera un **modelo local en tu PC con
Ollama** (`qwen3.5:9b`). Fuera: EPUB, LLM en el móvil, promoción a calidad A y APIs de pago. Sus
preguntas **no son una medida**: no mueven el adaptativo (regla 8), y el modelo no trabaja nunca
mientras el lector presenta (regla 4). Cuatro piezas: leer de corrido, con la **tanda** (lo leído sin
parar, `session.sittingId`) contando como **una** sesión de entrenamiento en el calendario de
transferencia y con la continuación en la palabra exacta, que nunca es completa; la cola
`text_summary`, que procesa `:qgen:remote` (**módulo 43**, el único con `INTERNET`) desde WorkManager y
solo con trozos leídos enteros de textos propios; el cuestionario del libro en `book_quiz` y
`book_quiz_item`, **fuera de `answer`**, para que ninguna media lo pueda contar; y Ajustes → «Avanzado
/ experimental», con la dirección vacía de fábrica. Y la **v11** de `lectio.db`, con su migración y su
`11.json` en git. CI entero en verde con **386 suites y 3.896 tests**, y probada en el emulador contra
un Ollama de verdad: trece preguntas de un libro leído de corrido a 900 WPM. De los ocho puntos del
criterio, siete cumplidos y uno tuyo. Las decisiones, **G439–G502** en `docs/09` §16; las conjeturas
🟦, en `docs/01` §2.16; el criterio, en `docs/08` §8.

**La auditoría del 01 y 02-10-2026.** La fase 9 cerró con el CI en verde y probada en el emulador, así
que lo auditado no fue lo nuevo sino **la app entera ya cerrada**, por dos caminos: las **deudas que
los documentos y este fichero llevaban anotadas** —«anotado para cuando haya datos», «pendiente»,
«sin decidir», algunas desde la fase 2— y **ocho lentes** sobre el código, cada hallazgo pasado por
**tres refutadores** obligados a tumbarlo citando el fichero. En total **174 agentes**. Salieron **24
defectos confirmados** y **38 deudas revisadas**, en cinco áreas: la copia de seguridad, la medida, el
lector, la red y la interfaz.

Arreglados en **24 commits** de `fix-auditoria`; veintiuno de ellos son una tarea cada uno, repartidos
en **seis oleadas**, y el CI tenía que estar entero en verde antes de abrir la siguiente: de **386
suites y 3.896 tests** a **399 y 4.189**, 0 fallos. Los otros tres son anteriores a las oleadas —el
atrás de la barra, un plural y la configuración congelada en el paquete—. **Probado en el emulador**:
los tres defectos de la interfaz se vieron mirando la app el 01-10-2026 y sus arreglos se comprobaron
ahí mismo, igual que la pantalla en blanco del doble atrás. Guardas nuevas en `:app`, que leen el
código o los recursos del disco: `DeviceModelOriginTest` (nadie lee `Build.MODEL` suelto),
`BackupRulesTest`, `PersistenceModuleTest`, `AppResourcesTest`, `SystemBarsTest` y una más en
`LectioNavGraphTest` (ninguna entrada al lector se escribe a mano). Las decisiones que tomó el código, **G503–G542**
en `docs/09` §17; las tres cifras que hubo que elegir, 🟦 en `docs/01` §2.17; lo que quedó abierto a
propósito, en `docs/08` §8.

Lo más grave, y casi todo es de la copia de seguridad:
- **Restaurar en un móvil nuevo tiraba las sesiones de los textos curados.** Cada instalación da a los
  doce curados un identificador propio, así que el plan los descartaba por `contentHash` sin
  reasignarlo y la cascada se llevaba **todas** las sesiones sobre texto curado, que son las medidas
  (regla 8). Ahora un texto cuyo contenido y todos sus trozos coinciden se enlaza con el de aquí y se
  reescriben sus referencias; `TextsRelinked` lo dice en Ajustes.
- **El corpus quedaba ilegible tras Auto Backup.** El respaldo deja fuera `files/texts/` a propósito,
  porque un texto se recupera reimportándolo; un curado **no se puede reimportar**, viaja dentro del
  APK. Los doce quedaban en «Ese texto ya no existe» para siempre. La recarga del arranque repone el
  cuerpo.
- **Un cambio de móvil falso y permanente.** La restauración comparaba `Build.MODEL` con «fabricante
  modelo», que es lo que guarda cada sesión, así que restaurar en el **mismo** móvil dejaba una marca
  de discontinuidad que nada borra. `DeviceModel.of` es la única forma de nombrarlo.
- **El lector restaurado abría otra sesión.** Tras matar el proceso, la ruta volvía a llamar a `start`
  con sus mismos argumentos, que no dicen qué sesión abrió esa entrada: el lector empezaba una lectura
  nueva en la palabra 0, gastando otra variante. Ahora la entrada recuerda su sesión en el
  `SavedStateHandle`.
- **El cuestionario libre podía sobrescribir una comprensión medida.** Restaurado tras matar el
  proceso volvía a preparar las mismas preguntas y, al responderlas conociendo ya las respuestas,
  guardaba una comprensión inflada encima de la que se midió. Ahora enseña la corrección guardada y no
  vuelve a puntuar.
- **Dos toques dejaban dos lectores o la app en blanco.** Dos toques en un trozo apilaban dos
  lectores, y el de abajo abría otra sesión sobre el mismo trozo al salir del de arriba; dos toques en
  el «Atrás» de la barra desapilaban dos pantallas y dejaban el `NavHost` sin destino, con la app viva
  en primer plano pintando una pantalla en blanco. Los dos se arreglan **por construcción** y no por
  temporización —`launchSingleTop` y un atrás que nombra la pantalla de la que sale—, igual que los
  callbacks de las rutas, que al perder su valor por defecto convierten un botón sin conectar en un
  error de compilación.

**Lo que de verdad importa de la auditoría, en cuatro cosas:**
- **El CI estaba verde con los 24 defectos dentro**, y los más graves no los puede ver ningún test de
  este árbol: viven en un móvil nuevo que restaura una copia o en un proceso que el sistema mató. Lo
  que los encontró fue leer el código preguntándole a cada dato cómo se guarda y cómo vuelve, y abrir
  la app en el emulador. **Las dos cosas, y ninguna cubre a la otra** (G319 otra vez).
- **Una deuda anotada no es una deuda revisada.** Varias de las 38 no eran notas sino defectos vivos:
  la barra del inicio con la letra grande, que la fase 7 dejó «para ver con el APK delante», partía
  «Ajustes» en dos líneas y hacía desaparecer el nombre de la app; el editor de la revisión, «decisión
  pendiente» desde la fase 2, se cuelga con un libro. Apuntar algo no lo pone en ninguna lista que
  alguien mire después.
- **La crítica antes del código, cuarta vez seguida** (G324, G374). Los tres diseños por área traían
  piezas con dos dueños y piezas sin ninguno, y además arreglos que **no habrían compilado o cuyos
  tests no podían pasar**: un `Log.w` dentro de tests de JVM sin Robolectric, dobles que no
  implementaban lo que el arreglo iba a llamarles. Se cazaron cruzando los diseños antes de escribir.
- **Arreglar la medida mete P1 por el otro lado.** Al retener lo leído antes de reconfirmar el aviso,
  el cuestionario quedó diciendo «tu PC procesó lo leído» y «no se ha enviado nada», las dos falsas
  con lo retenido dentro, y hubo que añadir el motivo `HELD`. Es la forma de G315: lo que suena
  prudente también afirma.

**Lo que queda, y es tuyo:**
- **La tableta** (`docs/02` §7; encargo de la fase 11, §6). Desde el 16-10-2026 Lectio vive en ella —ahí se
  entrena y ahí se lee—, y el Pixel 7 se queda como está, con la 2 instalada, sin abrir y sin entrenar más en él.
  Lo que aquí era del móvil **pasa a la tableta**, por orden: **instalarla** con
  `bash scripts/movil/instalar.sh -s <serie>` —será una **primera instalación**, y con el móvil también conectado
  hay que nombrarla—; Lectio **sin restricciones** de batería y **fuera de «Apps en suspensión»** de One UI, porque
  si no, la suspensión se lleva las sondas y la copia diaria; la **verificación de timing** allí (`docs/08` §7,
  habilidad `timing`), obligatoria en un dispositivo nuevo, con un bloque de prueba antes, el ahorro de batería
  general apagado y su refresco, que está sin medir; y la **hora del aviso** en Ajustes → Entrenamiento. Las
  series empiezan allí: el móvil no tiene datos, así que no hay nada que restaurar. `movil-v2` ya está en GitHub.
- **El criterio 8 de la fase 11**: con Lectio ya en la tableta, un capítulo de una novela tuya leído en páginas
  y en RSVP. Y **el cuestionario del capítulo con Ollama corriendo** en el PC, que es el paso del criterio 6 que no
  se pudo dar en el emulador.
- **Lo que la fase 11 dejó para que lo decidas** (`docs/08` §8): que lo importado —también desde la carpeta
  vigilada— se abra al momento en el RSVP de corrido y mueva el marcador; los dos «Entrenar» del inicio; el
  diálogo de parar el RSVP, que nombra una lista de trozos que ya no existe; y cómo abrir el PR de la fase a
  `main`, que dispara el CI de GitHub.
- **La clave** sigue valiendo para los dos dispositivos. Guarda fuera del PC
  `~/lectio-clave/lectio-release.jks` y, en tu gestor, **la contraseña definitiva: la solo ASCII con la que se
  cambió ese día** (G573), que es la única con la que coinciden el prompt de `keytool`, Gradle e `instalar.sh`
  —el certificado no cambió, así que la huella commiteada sigue valiendo—; de que el `.jks` esté ya fuera del
  PC no hay comprobación. Para actualizar con código nuevo, desde un commit que contenga la última `movil-vN`,
  `instalar.sh --nueva-version` y después `git push origin HEAD movil-vN`; la etiqueta es por versión y no por
  dispositivo, así que la tableta puede ir por la 3 con el móvil en la 2. **Eso sigue sin ejercitarse en un
  dispositivo de verdad** —la actualización probada es la del emulador— y será la primera vez que el camino pase
  por encima de datos que no se pueden rehacer. Una sesión que dejaste a medias antes de actualizar ya no se retoma: la app
  la cierra como incompleta, igual que una caducada (G571). Y al publicar en Google Play, sube **esta** clave a Play App Signing: con una que genere Google,
  la versión de Play no actualizaría la que instalaste a mano.
- **A5**, la revisión de los 168 ítems: es lo único que sube el corpus a calidad A y lo único que no
  puede hacer nadie más. Bloquea la línea base y cualquier experimento de la fase 8. Antes de
  empezarla, decidir **H14** (abajo). Detrás va la **ampliación del corpus**: cada experimento pide 24
  textos de calidad A nunca leídos y del mismo género, y hoy hay doce de calidad B en cuatro géneros
  (`docs/corpus/temas-candidatos.md` espera a que taches temas).
- **Leer un libro en tu tableta contra tu PC** (punto 8 del criterio de la fase 9, que con la mudanza de la
  fase 11 pasa del móvil a la tableta). En el PC, Ollama
  tiene que escuchar en la red y no solo en el propio PC —`OLLAMA_HOST=0.0.0.0`, que no es lo que trae
  por defecto— y el **puerto 11434 abierto en el cortafuegos** de Windows. En Ajustes → Avanzado /
  experimental, la IP del PC en tu red (`http://192.168.x.y:11434`), «Probar conexión» y encender
  confirmando el aviso. El emulador no prueba nada de esto: llega al PC por `10.0.2.2`, que es el
  propio PC visto desde dentro.
- **`docs/10` §168–170**, sin decidir; §169 y §170 son personales.
- **Lo que la auditoría dejó abierto a propósito**, en `docs/08` §8. Los puntos que pedían decisión de
  producto se aplicaron en su **opción mínima** y cuatro quedan sin tocar: la versión completa de
  `docs/10` §25d —marcar el cambio de móvil al arrancar, cortar las series del panel y proponer
  remedir la línea base—, las «respuestas sospechosas» de `docs/03` §2.3, el refresco que se aplica de
  forma asíncrona al retomar (se mide en el dispositivo con el `framePeriodNanos` que ya se guarda, sin
  elegir ninguna cifra antes) y una sesión libre cerrada con 0 palabras, que sigue contando en el
  calendario de transferencia.

**Un hueco que no es de ninguna fase y corre prisa (H14, sin decidir):** revisar un ítem es conocer su
respuesta, así que A5 sobre los textos de la línea base la contamina. No empieces A5 por los cuatro
reservados hasta decidirlo.

**Anotado para cuando haya datos**, de la fase 9 y sin cambios: las cifras de la cola y del
cuestionario son conjeturas contra un modelo y un puñado de trozos; un trozo sin leer entero bloquea
su capítulo y el libro, y la tarjeta no lo dice; una fila fallida es final. Un trozo de más de unas
mil palabras sigue sin caber en el contexto del modelo, pero ahora la descripción del tamaño de trozo
lo avisa antes de subirlo.

Fase anterior: **8 — experimentos y transferencia, abierta el 26-09-2026 y fusionada en `main` con el
PR #18** el 30-09-2026, en la rama `fase-8-experimentos`, que salió de `main` con la fase 7 ya
fusionada (PR #14, merge `f28ab93b`).
Son el preregistro, `ExperimentRunner` con su contrapeso, los cinco experimentos base, las seis
pruebas de transferencia y sus informes (`docs/08` §2–§4 y §8). `docs/08` no le pone criterio de
aceptación: se le puso uno al abrirla, en seis puntos, en su §8.

Decidido al abrir, las doce: **§129a** (el preregistro bloqueado al empezar **y sin borrador**),
**§131b** (sin valor p), **§179c** a partir de esta fase (el WPM del lector oculto durante un
experimento), y cinco que `docs/10` no tenía —**D compara el modo 4 contra el modo 2** y no contra el
1, resolviendo la contradicción que `docs/09` §11 dejó abierta; el **WPM de los brazos con marcapasos
se congela en el preregistro**; **superar la prueba del nivel 7** es una prueba número 2 medida con
comprensión bruta ≥ 0,80, que ningún documento definía; si ningún texto cumple las **tolerancias de
equiparación** de `docs/08` §4.2 se usa el más cercano y la fila lo dice; y **C se retira de la v1**—.
Aplicadas con su recomendación: §132b y §134c. Cada una con su línea ✅ en `docs/10`.

**Hecha la capa A**, con el CI entero en verde: **315 suites y 2.905 tests**, 0 fallos (la fase empezó
con 311 y 2.866). Son los datos y nada más: en `:core:model` los tres registros y el **catálogo de los
cinco experimentos como datos**, sin una sola cadena para el usuario; en `:core:database` la **v10**
con `experiment_run`, `experiment_slot` y `transfer_test`, su migración, sus dos DAO y sus tests, con
el `10.json` **ya en git**. Las tres tablas nacen vacías y **nadie las escribe todavía**: la capa A no
se puede usar desde la app. Las decisiones, **G334–G349** en `docs/09` §15; la única conjetura 🟦 —los
20,0 WPM efectivos de la predicción sugerida de B y C—, en `docs/01` §2.15.

**Lo que de verdad importa de la capa A, en tres cosas:**
- **El preregistro no se bloquea: nace bloqueado.** No hay borrador, y lo que lo garantiza no es una
  bandera sino que **ninguna consulta de ningún DAO** puede escribir la hipótesis ni la predicción. La
  guarda que lo vigila lee el código de los DAO, y su primera versión tenía cuatro boquetes —`@Upsert`,
  la segunda columna de un `SET`, otras formas de escribir `REPLACE` y un `UPDATE` escondido en otro
  DAO—. **Probados por mutación los cuatro**: tres ponen el test en rojo y el cuarto ni compila.
- **La predicción se guarda estructurada y no en prosa** (G334), porque una prosa no se puede
  comprobar y guardar las dos es el defecto G309 otra vez. La pantalla la redactará desde ahí.
- **`coherentWith` aceptaba una predicción que no se puede comprobar nunca**: la de retrocesos contra
  el modo 1, que no los cuenta —guarda marcas de relectura—. El propio enum lo decía y la función lo
  dejaba pasar, así que el preregistro habría bloqueado para siempre una predicción cuyo veredicto iba
  a ser «no se puede decir».

**Hecha la capa B**, con el CI entero en verde: **322 suites y 3.007 tests**, 0 fallos. Es el motor y
`:domain`, y sigue sin poder usarse desde la app —los puertos no tienen implementación de Room hasta la
capa C y no hay pantalla hasta la D—: los dos puertos, `ExperimentRunner` con el contrapeso ABBA y el
emparejamiento por dificultad, el preregistro con sus **ocho negativas**, el informe de `docs/08` §3.2,
el calendario de las pruebas de transferencia con su equiparación, la sesión de una plaza y el nivel 7,
que deja de tener su TODO. Las decisiones, **G350–G379** en `docs/09` §15.

**Lo que de verdad importa de la capa B, en cuatro cosas:**
- **El informe se había quedado sin dueño**, y el fallo es de reparto, no de código: una tarea escribió
  la aritmética y ninguna armaba las filas desde las sesiones, así que la pieza que el criterio de
  aceptación nombra se habría quedado sin escribir sin que nada fallara. Es la forma exacta de G324 de
  la fase 7, y van dos fases seguidas (G374).
- **Mi derivación del tope de 750 WPM estaba incompleta** y lo encontró una lente: las pausas de frase y
  de párrafo van al mismo presupuesto fijo, así que el tope **rechaza lo imposible** pero no garantiza
  que todo texto cuadre. El informe dice que no filtra por `fit.exact`, que es la mitad que `docs/09`
  G63 dejaba elegir (G376). Un tope que sí fuera suficiente caería a ~200 WPM.
- **La reserva de textos se descontaba en una de las tres puertas.** En los niveles 1–5 los pasos de
  lectura de la sesión completa eligen **antes** que el del nivel, así que el par podía gastar el trozo
  virgen que una plaza espera; y la ronda de transferencia come del mismo fondo. Ahora las tres, con su
  test cada una, y entre un experimento y una ronda **manda el experimento** (G377, G378).
- **Un refutador puede refutar el fichero equivocado.** Dos hallazgos reales se tumbaron porque los
  refutadores leyeron `docs/`, donde la frase estaba bien, y el defecto estaba en un KDoc. Al integrar
  hay que comprobar cada hallazgo refutado **en el fichero que nombra**.

**Hecha la capa C**, con el CI entero en verde: **325 suites y 3.059 tests**, 0 fallos. Es lo primero de
la fase que llega a la app: `RoomExperimentRepository` y `RoomTransferRepository` detrás de los puertos,
provistos por Hilt y pasados a las tres puertas que eligen texto —así la reserva de un experimento se
descuenta **de verdad** y no solo en los tests—; los tres ficheros del paquete de investigación
(`experiments.csv`, `slots.csv` y `transfers.csv`) con sus cabeceras en el `schema.json` y su sección
del diccionario; y las tres tablas en el volcado y en la restauración, con dos avisos nuevos. Las
decisiones, **G380–G405** en `docs/09` §15.

**Lo que de verdad importa de la capa C, en cuatro cosas:**
- **El compilador es ahora la guarda que faltaba.** Los dos puertos pierden su valor por defecto, así
  que un sitio que construya un plan sin decidir qué puerto le pasa **no compila**. Era el cabo que la
  capa B dejó abierto y no había forma automática de detectarlo.
- **La restauración no atraviesa `preregister`**, así que puede dejar un experimento en curso que
  impide preregistrar otro: ahora lo **dice**. Y una plaza que entra cumplida sin su sesión **conserva
  su `sessionId`**: ponerlo a null diría que está libre cuando su texto ya se gastó (G395, G396).
- **Una prueba de transferencia se filtra también por su texto** (G402). Sin eso entraba una fila cuyo
  trozo no está, y la prueba siguiente de ese número se anotaba con «no había con qué equiparar», que
  es falso: la había, y es su texto el que no entró. Mismo razonamiento que G289.
- **El documento de estado se escribió en paralelo con la capa que describía** y negaba en indicativo
  lo que esa capa acababa de hacer (G405): el error simétrico de P1, en el sitio del que sale el plan
  de la capa siguiente. **Quien documenta una capa no puede correr en paralelo con quien la escribe.**

**Hecha la capa D**, con el CI entero en verde: **332 suites y 3.129 tests**, 0 fallos, y **probada en el
emulador** (Pixel 7, API 36, cero excepciones). Es `:feature:experiments`, el módulo **42**: la lista de
los cinco con su estado, el preregistro entero y el experimento con su informe; la entrada desde el
inicio; el WPM del lector oculto durante un bloque de experimento (§179c); y las 23 capturas del módulo.
Las decisiones, **G406–G431** en `docs/09` §15.

**Lo que de verdad importa de la capa D, en cuatro cosas:**
- **El formulario escribía una predicción que el lector no había elegido.** `docs/08` §3 deja la de **D**
  y la de **E** abiertas —abierta significa que la escribe quien preregistra— y el formulario caía en «a
  favor de la primera condición»: el informe la habría enseñado después como «tu predicción». Es justo lo
  que el preregistro existe para impedir. Ahora la dirección nace sin elegir (G428).
- **El nombre no se prellenaba nunca**, por una carrera, y la fila nace bloqueada: un experimento sin
  nombre dejaba **para siempre** inservible el aviso que dice cuál bloquea el siguiente (G429).
- **La app muere al arrancar con una base de la v7 de una compilación intermedia de la fase 6** —tiene
  `stepIndex` y no `framePeriodNanos`, y las dos las añade la misma migración—. **Es la conducta
  correcta**: la regla 3 prohíbe borrar datos para cuadrar un esquema. Pero si tu móvil tiene una base de
  aquella compilación, esta versión no abre y lo único que lo arregla es borrar los datos (G431). **No era
  el caso:** el 09-10-2026 el móvil no tenía ninguna Lectio, así que la 2 entró como primera instalación.
- **Nada de esto lo habrían visto los tests.** Lo del formulario y lo del nombre los cazaron las lentes;
  lo de la base, el emulador. El CI estaba en verde con los tres dentro.

**Hecho el cierre**, con el CI entero en verde: **335 suites y 3.154 tests**, 0 fallos, y probado otra vez
en el emulador. Es la pieza que las cuatro capas dejaron sin dueño y es pequeña de código:
`StartExperimentSession` y `StartTransferRound` escriben la sesión, las dos pantallas ofrecen «Empezar» y
`SessionPlanKind` gana `EXPERIMENT` y `TRANSFER` —al final del enum, guardadas por su nombre, sin
migración—. Las decisiones, **G432–G438** en `docs/09` §15.

**Lo que de verdad importa del cierre, en tres cosas:**
- **La fase deja de estar bloqueada por código.** El instrumento se puede construir, enseñar, exportar y
  **usar**; lo que no hay es con qué medir. Los dos puntos del criterio que no cumplen han cambiado de
  causa: hasta el 29-09-2026 les faltaba la pieza, y desde el 30 les falta solo A5 y el tamaño del corpus.
- **Los dos «Empezar» nuevos no se pueden probar todavía**, y no es un defecto: uno pide un experimento
  preregistrado —que pide 24 trozos de calidad A— y el otro diez sesiones de entrenamiento. En el emulador
  la tarjeta de la ronda dice «faltan 10 sesiones». O sea que lo que se escribió está cableado y **sin
  ejercitar sobre datos reales**.
- **Un `ordinal` no es un formato de transporte, y lo estaba siendo** (G433): `PreferencesMapper` guardaba
  la sesión por defecto por su `ordinal + 1`, así que cualquier valor nuevo del enum daba un número que el
  proto no conoce. Era **latente** —`coherent()` lo devolvía a la completa antes de llegar ahí— y lo cazó
  un **test de propiedad**, que recorre el enum entero. Su hermano sí está vivo: una clase nueva tiene que
  ir al final o los ajustes ya guardados se leerían como otros.

**El requisito previo de `docs/08` §8 no se cumple, y hay que decirlo desde el principio**: cada
experimento pide 24 textos curados **de calidad A**, nunca leídos y del mismo género, y hoy hay doce
textos de calidad B (A5 sin hacer) repartidos entre cuatro géneros, cuatro de ellos reservados para la
línea base. La fase puede construir el instrumento entero y probarlo con un corpus de pruebas, pero
**no puede ejecutar un experimento de verdad** hasta A5 y la ampliación del corpus
(`docs/corpus/temas-candidatos.md`, que espera a que taches temas). Tampoco una prueba de
transferencia medida: la regla de oro solo admite calidad A.

Fase anterior: **7 — retención y dashboard, abierta el 24-09-2026 y fusionada en `main` con el PR #14**
el 26-09-2026, en la rama `fase-7-retencion`,
que salió de `fase-5-adaptativo` antes de que la 5 se fusionara, igual que la 4 salió de la 3, y que
lleva ya `main` con las fases 5 y 6 dentro. Son las pruebas
diferidas con WorkManager, el dashboard entero con Vico y la exportación (`docs/08` §8). `docs/08` no
le puso criterio de aceptación, como sí tienen las fases 1, 2 y 3: se le propone uno al abrirla.

La **fase 6 está fusionada en `main`** con el PR #12 (24-09-2026), y con ella la 5 (PR #11). El
24-09-2026 se le trajo `main` a esta rama: seis conflictos, todos en el cauce de preguntas que las dos
fases tocaron. Como estaba decidido, la **v7 es de la fase 6** (`drill_result`) y la retención es la
**v8**, que ya se puede escribir porque la v7 existe.

Decidido al abrir, las cuatro que bloqueaban: **la v8** (arriba); **los 6 ítems de la variante C van
enteros a la ventana de 24 h**, y la de 10 minutos espera a la fase 6, que es la que trae su bloque
anfitrión —resuelve de un golpe que `docs/06` §7 se contradiga sola y que 3 ítems violen el suelo de
4 de G51—; **«Borrar» sale de la fase** hasta que esté especificada, que es la única operación aquí
capaz de destruir datos (regla 3); y **`predictError` se añade a `:engine:adaptive`**, porque la
covarianza es privada y sin él no hay banda de confianza que dibujar (§125b). Tuyas también: **§96
b+d**, **§127 d** y **§173 b**. Aplicadas con su recomendación (`docs/10` §180c): §87b, §94b, §95b,
§97b, §124d, §125b, §140b, §141b, §142d, §143a y §144b. Los huecos de la fase siguen en **G221**, detrás de los de la 6.

**La variante C del corpus no existe** —los doce textos traen A y B—, así que la retención diferida en
texto curado dice «sin medir», que es lo que `docs/06` §7 ya escribió que pasaría. En texto propio se
mide con preguntas generadas. Escribir la C son 72 ítems y va detrás de A5, no dentro de esta fase.

**Hecha la capa 0**, con el CI entero en verde (commit `83bb36e`) y dos revisiones adversariales. Es el
cimiento, no la fase: la entidad, el record y el DAO de `retention_probe` —escritos y **sin cablear a
`@Database`**, que es de la v8—; `Purpose.RETENTION` con su camino en el resolutor; la recarga del
corpus que recalifica, que es lo que cierra A5 sin tocar código; y `predictError` con `fittedCurve`.
Las decisiones de la capa 0, **G221–G249**, en `docs/09` §14. Las dos que más arrastran:

- **La sonda servía las preguntas de la prueba inmediata.** `stableIdOf` sale de
  `generatorId:generatorVersion:segmentHash:variant` y **la semilla no entra**, así que salarla no
  bastaba: mismo identificador, `persist` devolvía el conjunto viejo y la sonda preguntaba lo que el
  lector acababa de responder (G221, G222).
- **La recarga del corpus no subía la calidad.** Con «solo lo que falta» ningún conjunto subía nunca a
  A, y ese es el camino por el que este documento promete cerrar A5 (G240, G241).

Y un hallazgo sobre la fase 5, **corregido** después de haberlo contado mal: el test «la curva recupera
w50 dentro del 8 %» no corría sin semilla —`lectio.jvm.engine` fija una para todos los motores—, así que
sus cuarenta curvas son siempre las mismas y con ellas el 8 % se cumple. **Con otra semilla no.** O sea
que el 8 % no es una propiedad del ajuste sino de esas cuarenta curvas, y debajo está el límite de
información que `docs/04` §6.5 ya había escrito. Ahora el test cuenta fallos, con una cota puesta a mano
—no medida— e imprime el recuento (G249).

**Hechas después**, con `main` ya dentro (las decisiones, **G250–G258**):

- **La v8.** `retention_probe` cableada a `@Database`, con su migración, su DAO por Hilt y su test.
  El `8.json` lo escribe KSP al compilar, y el contenedor de la fase no compilaba, así que no
  quedó en git hasta el **25-09-2026**, ya comprometido (G296). Mientras faltó, el CI validaba la
  v8 contra el esquema que él mismo acababa de regenerar; ahora **la v9 se puede abrir**.
- **La capa C, su mitad de Kotlin puro.** El puerto `RetentionScheduler`, `ScheduleRetention` y
  `RescheduleRetention`. Programa **solo las dos ventanas largas**: la de 10 minutos la trajo la
  fase 6 con su reparto 3 + 3, así que la mitad de la decisión de apertura que la aparcaba «hasta
  que tenga bloque anfitrión» ya no aplica (G251). Y las exclusiones de `androidx.work.workdb` del
  respaldo, que van **antes** de meter WorkManager y no después.
- **La capa G, entera por su mitad de datos** (las decisiones nuevas, **G259–G271**). `:data:export`
  (módulo **41**), sin dependencias externas nuevas: las **doce tablas** del paquete, el `.zip` con
  `java.util.zip`, el `schema.json` y el diccionario de variables; y en `:domain`, el puerto
  `DataExporter` y la exportación diaria de `docs/10` §24c. Cuatro cosas que no son mecánicas:
  **`probes.csv` no estaba en la lista de `docs/03` §5** y se añade, porque la sonda que **nunca se
  respondió** no está en ningún otro sitio y sin ella la retención se dibuja solo con los
  supervivientes; el `schema.json` **sale de las cabeceras de verdad**, con un test que las compara
  fichero a fichero; las opciones de un ítem van en **cinco columnas fijas** y un ítem con más falla
  la exportación en vez de perderlas; y **«diaria» es por día del calendario local**, no por 24 h
  rodantes, con la marca anotada **solo si la escritura termina bien**.
- **La exportación funciona de punta a punta** (menos el botón). `RoomDataExporter` en `:data:sessions`
  —donde están los traductores de entidad a registro, que duplicarlos en `:data:export` es como se
  separan dos copias sin que nadie lo note— lee las **dos** bases con una consulta de exportación por
  tabla y escribe los tres formatos. Recibe las bases enteras y no sus DAO sueltos: así las versiones
  de esquema salen de las propias bases. Y `RoomRetentionRepository`, con la única decisión de la capa
  C que no es traducción: **`save` se traga el choque del índice único**, porque mirar-antes e
  insertar-después no es atómico y ese fallo significa «ya estaba», no un error.
- **El DAO de retención no tenía ni un test** —sus consultas nunca se habían ejercitado— y ahora tiene
  cinco, más los cuatro de la exportación. Y **dos TODO falsos**, en la entidad y en el DAO, los dos
  diciendo que `retention_probe` «todavía no cuelga de `LectioDatabase`»: la v8 lo hizo.
- **Doce fallos del CI**, todos míos, el primero tapando a los demás: la inserción de
  `NO_PARALLEL_VARIANT` se comió el `/**` que abría el KDoc siguiente y tumbó
  `:feature:comprehension` entero. Con él, un `AnswerEntity` sin las dos columnas de la v7, un
  `CountingIds` duplicado y seis avisos de estilo. **Ninguno venía de `main`.**

**El CI vuelve a estar verde** en el commit `b436829` (pasada 61), la primera pasada limpia desde
`c052a5e`. Valida de golpe todo lo que se había apilado: los registros de `:core:model` como
`@Serializable`, el volcado, `RoomRetentionRepository`, `RoomDataExporter`, las dieciocho consultas de
exportación, las dos dependencias nuevas entre módulos y las seis tablas que le faltaban al volcado. No
hay recuento de tests de esa pasada: el paso «Informes» se salta cuando va bien.

**Y sigue verde** en `c6f6bfb` (pasada 72), que es la que valida los quince arreglos de la revisión
adversarial, la guarda de destinos alcanzables y la capa H. Tampoco trae recuento, por lo mismo.

**La restauración, por su mitad de decisiones** (`FullJsonReader` y `RestorePlan`, decisiones
**G277–G285**). La escritura en Room llegó después, con `RoomDataImporter` (más abajo). Lo que fija:

- **Un fichero que no se entiende se rechaza diciendo por qué**, con tres negativas distintas
  —`NotABackup`, `WrongSchema`, `BrokenTable`—, porque cada una se arregla distinto. Un volcado de otra
  versión del esquema **no se intenta**: dejaría columnas a su valor por defecto sin avisar, y un valor
  por defecto en una medida es indistinguible de una medida.
- **Una restauración no es una fusión.** Nunca se reescribe una fila que ya está: una fila que vuelve de
  una copia no es más reciente que la que hay, es más vieja. Lo garantiza un `IGNORE` por inserción, no
  el plan, que se ocupa solo de lo que la base no puede decidir: el mismo texto con otro identificador
  (`contentHash` no es clave primaria) y la integridad de lo que cuelga, en cascada y contada.
- **El estado del adaptativo, los niveles y el perfil entran enteros**: no cuelgan de ninguna sesión.
  Filtrarlos haría que restaurar sobre una base con otras sesiones tirara la curva.
- **El cambio de dispositivo se avisa; la marca de discontinuidad de `docs/10` §25d no se guarda**,
  porque sería una columna nueva y entonces la v9. **Ese bloqueo ya no está**: el `8.json` se
  comprometió el 25-09-2026, así que la v9 se puede abrir cuando se decida su contenido.

**La restauración está entera por dentro.** `RoomDataImporter` escribe en Room lo que `RestorePlan`
decide, en una transacción sobre `lectio.db` y fuera de ella lo de `timing.db`, que es otro fichero y
no entra en la misma transacción por más que se quiera. Hay un test del viaje entero de una base a
otra. Lo que falta de la restauración es de fuera: ningún fichero real se ha restaurado y no hay
botón, porque Ajustes → Datos es pantalla.

**La revisión adversarial de la fase**, que las fases 4, 5 y 6 tuvieron y esta no: seis lentes sobre
los 71 ficheros del diff, tres refutadores por hallazgo. 23 encontrados, **15 sobreviven**, y los tres
graves son los tres pérdida de datos en la copia de seguridad (las decisiones, **G287–G291**):

- **Las muestras de timing se tiraban siempre.** Dar una fila por escrita «porque su padre ya estaba»
  vale para `answer` y `interaction_event`, que viven en `lectio.db` con su padre, y es **falso** para
  `presentation_sample`, que vive en `timing.db`: la copia del sistema se lleva `lectio.db` y deja
  fuera `timing.db`, así que al cambiar de móvil los fragmentos están y las muestras no. La regla
  tiraba justo lo que la exportación existe para rescatar, y el informe lo anunciaba como «ya
  estaban». Ahora las tres se comparan **una a una** contra lo que hay.
- **El perfil y los niveles no se podían restaurar nunca.** `seed` los escribe al crear la base, así
  que sus claves existen **siempre** y el `IGNORE` descartaba los de la copia en toda restauración: se
  perdían la línea base, el nivel, los totales y la racha —lo irreemplazable de la regla 3—. Son las
  **únicas dos** inserciones con `REPLACE`, y solo sobre lo recién sembrado; con progreso propio no se
  toca nada **y se dice**.
- **La cascada del texto no protegía a las sesiones con plan**, que desde la fase 6 son las normales:
  su `textId` es nulo —lo nombran sus pasos—, así que entraban con pasos apuntando a un texto no
  importado, y `session_step` no tiene clave ajena que lo impidiera.

**Qué queda para cerrar la fase**, agrupado y en orden, en `docs/08` §8, justo antes de la tabla del
criterio: el desbloqueo que hay que traer de una máquina con Gradle, lo que es Kotlin puro y se puede
escribir sin compilar, lo que va detrás del desbloqueo y lo que es tuyo.

**Dónde está el criterio de aceptación**, punto por punto, en la tabla de `docs/08` §8. Resumido: de
los cinco puntos, **uno cumplido, dos a medias y dos no**, y los dos que no comparten causa. Y una
cosa que conviene no perder de vista:

- **Las sondas no se cablean todavía, y es una decisión.** Con `RetentionScheduler` sin implementar,
  cablear `ScheduleRetention` al cierre de una sesión escribiría filas que **nunca se disparan**: la
  cita quedaría pendiente para siempre y `probes.csv` se llenaría de sondas con `notifiedAt` vacío,
  que es justo la señal con la que ese fichero distingue «avisó y no contestó» de «nunca avisó».
  Ensuciar la medida es peor que no tener la función.
- **`:feature:stats` no se podía abrir desde la app**, y no era de esta fase: `Stats` estaba declarado
  y registrado, pero **nadie navegaba a él**. La pantalla de estadísticas es de la fase 3, con lo que
  le añadieron la 4 y la 6, y llevaba inalcanzable desde entonces. Es la forma exacta del defecto que
  la fase 6 encontró en el emulador. Lo arregló el **grupo 3 de esta misma fase**: el panel tiene su
  entrada en el inicio, y la guarda `ReachableDestinationsTest` vigila que siga estando (G293, G326).

**Lo que bloqueaba de verdad era `dl.google.com`**, y ya no bloquea: el **grupo 1 de `docs/08` §8 se
hizo el 25-09-2026 en la máquina de siempre** (Windows, con SDK y con red). Con él caen los dos
cuellos de botella de la fase: el `8.json` está en git y las cinco versiones que faltaban están en
el catálogo —WorkManager 2.12.0, `androidx.hilt` 1.4.0 con **su compilador**, que es la quinta que
`docs/08` no listaba (G295), y Vico 3.3.1—, comprobadas resolviendo y no solo existiendo. El
trabajador de WorkManager vive en **`:data:sessions`**, sin módulo nuevo (G294). El CI entero pasa
aquí: **282 suites y 2.491 tests**, 0 fallos, `verifyRoborazziDebug` incluido —o sea que **las
capturas sí se pueden verificar y regrabar**, que es lo que tenía el dashboard fuera de alcance.

**Y el grupo 2, entero** (25 y 26-09-2026), en cuatro oleadas de agentes con revisión adversarial y el
CI en verde al integrar: **294 suites y 2.688 tests**, 0 fallos (empezó con 269 y 2.373). Las
decisiones, **G297–G319** en `docs/09` §14; el detalle por pieza, en `docs/08` §8. Las seis: el plazo de
las ventanas con un solo dueño y la gracia al 25 % 🟦; los cuatro ajustes de las sondas; las
contradicciones documentales, que eran seis y no dos; el caso de uso que abre y cierra una sonda; la
copia diaria a `Documents/Lectio/`; y los agregados del dashboard, que dejan el grupo 3 en capa de
pintura sobre datos ya probados.

**Lo que de verdad importa del grupo 2, en cuatro cosas:**
- **Ajustes prometía en presente unas sondas que nadie programa** (G305), con el interruptor encendido
  de fábrica. No se arregla cableándolo —`docs/08` §8 lo deja por escrito—, así que se arregla lo que la
  app **dice**: condicional arriba, el hecho en indicativo debajo, sin prometer fecha.
- **El error simétrico también es P1, y lo cometimos** (G315). Al arreglar «no digas que mides lo que no
  mides» se introdujo «dice que no puede medir una ventana que sí puede»: la ventana inmediata, porque
  el «no puede» se infería de las filas y los tres ítems de un paso del par son media pareja, no un
  techo. Suena prudente, y por eso cuela.
- **Mover un dato a un solo sitio no basta: hay que ir a por las copias** (G309). El plazo nominal
  seguía escrito a mano en el esbozo de `docs/06` §7, que es el único código de WorkManager del proyecto
  y de donde iba a copiar el grupo 3.
- **Un test que solo podía ser rojo en Windows** (G313), y el diagnóstico está en el reparto de fallos:
  los cinco casos que escriben una vez pasan, el único que escribe dos no. Verde en el CI y rojo en la
  máquina de desarrollo es el espejo de lo que encontró la fase 6.

**Sobre el método**, que es lo que más sirve para el grupo 3: los agentes escriben sin compilar (dos
Gradle a la vez sobre el mismo árbol se pisan los bloqueos), así que compila quien integra. Las lentes
adversariales encontraron **treinta** defectos de medida que ningún compilador habría visto; y en dos
vueltas dijeron «probablemente compila» y no compilaba. **Ninguna de las dos comprobaciones cubre a la
otra** (G319). Y cuando un cambio mío puso tres tests en rojo, el equivocado era el cambio: la regla de
`.claude/rules/tests.md` —un test se ajusta a `docs/`, no al código— evitó que cambiara el valor
esperado para que encajara lo mío.

**Y el grupo 3, entero** (26-09-2026), en tres oleadas más: WorkManager y el primer aviso del proyecto,
la sección «Datos» de Ajustes, la pantalla de responder una sonda, el dashboard de `docs/07` §8.1–8.3 y
la v9 con la marca de cambio de dispositivo. Las decisiones, **G320–G333**; el detalle, en `docs/08` §8.
**El CI entero en verde: 311 suites y 2.866 tests**, 0 fallos (la fase empezó con 269 y 2.373).

**Con eso, los cuatro puntos del criterio que faltaban están cumplidos por dentro**, y lo que les falta
es lo mismo: **que los uses tú**. La fase deja de estar bloqueada por el entorno y pasa a estarlo por lo
único que no se puede delegar.

**Lo que de verdad importa del grupo 3, en cuatro cosas:**
- **El cable que justificaba el grupo se quedó sin dueño**, y es un fallo de reparto, no de código:
  anotar las citas al cerrar una lectura vive en `feature/`, que estaba asignado a otros para sus
  pantallas. Lo cazaron las tres lentes a la vez. Y al arreglarlo apareció el defecto de debajo: con el
  bloque a null la sonda se escribe y **no se puede abrir nunca**, y encima ocupa la única plaza que el
  índice único da a la sesión (G325).
- **Enlazado no es usable** (G326), que es la tercera forma del defecto que la fase 6 pagó caro: al
  panel se navegaba, pero solo terminando una sesión entera. La guarda pasa porque **alguien** lo
  enlaza; que se llegue **cuando quieres** no lo comprueba nadie.
- **Las medias de velocidad efectiva mezclaban fórmulas distintas** (G331). `docs/10` §122d deja dos
  elegibles, y una prueba igual de buena valía otro número según cuál tuvieras puesta: la serie se movía
  por un ajuste y no por ti. Es lo que `SessionConfigSnapshot` evita a nivel de sesión, un piso arriba.
- **El barrido de honestidad encontró el error simétrico en su forma más difícil de ver** (G332): la
  sonda decía tener tres o cuatro preguntas —pide seis— y justificaba no dar un porcentaje con que
  «diría más de lo que miden», que con seis ítems es falso. No exagera: se queda corta, y suena
  prudente.

**Lo que queda, y es tuyo** (`docs/08` §8, grupo 4): **A5** —la revisión de los 168 ítems, que no
depende de nada y bloquea la línea base y la fase 8, empezando por los cuatro reservados—; `docs/10`
§168–170; y, ya con un APK, los cuatro puntos del criterio que ningún test sustituye: una sonda de 24 h
que llegue de verdad a tu móvil, el paquete abierto en R o en Python, un `lectio-full.json` restaurado
y el gráfico sobre sesiones reales.

**Y lo que queda anotado para validar con datos delante**, no por falta de tiempo sino porque hoy no
hay nada que mirar: los cinco detalles de la tarjeta de retención del grupo 2 y uno del panel, que el
`±` de la sostenible significa una cosa en el gráfico y otra en la tarjeta. Con el APK y tres sesiones
se ven en una tarde. Los otros dos que esta línea anotaba los arregló la auditoría del 02-10-2026:
`summaryOf` de la pestaña de sesiones ya elige una sola fórmula de velocidad efectiva, y la barra
superior del inicio recoge las tres acciones en un menú cuando no caben.

**Comprobado, no supuesto** (25-09-2026): `maven.google.com` responde, pero solo redirige a
`dl.google.com`, que es el host denegado; y `androidx.work` **no está en Maven Central**, que sí
responde. No hay por dónde leer la versión de verdad desde aquí.

**El contenedor de la fase no compilaba**, y es lo que explica cómo está repartida: no trae SDK de
Android y su red deniega `dl.google.com`, donde vive
AGP: no arranca ni un módulo de Kotlin puro, porque el `build.gradle.kts` raíz declara los plugins de
Android. Dos consecuencias que mandan sobre el orden de la fase: la verificación la hace el CI, y
**cualquier cambio de pantalla deja `verifyRoborazziDebug` en rojo**, porque `recordRoborazziDebug`
necesita compilar. Por eso las capas se hacen al revés de como estaban planteadas: primero todo lo que
no es interfaz —entidad, DAO, motor, casos de uso y exportación—, y las pantallas y el dashboard al
final, en una máquina con Gradle.

Y **el clon es superficial**, que es otra cosa que muerde: `scripts/changelog.sh` genera el registro de
la historia, así que ejecutarlo aquí lo reescribía **sin** las entradas de los commits que el clon no
tiene. Ahora el script sale con error y dice qué ejecutar (`git fetch --unshallow`), pero hay que
hacerlo en cada contenedor nuevo.

Fase anterior: **6 — ejercicios, abierta el 23-09-2026 y cerrada el 24-09-2026** en la rama
`fase-6-ejercicios`, que salió de
`fase-5-adaptativo` antes de que la fase 5 se fusionara (como la 4 salió de la 3) y que lleva ya `main`
con ella dentro (PR #11, fusionado el 24-09-2026). **Aprobada con
«empieza»**, con todas las recomendaciones (las decisiones, en la cabecera de `docs/10`; el criterio de
aceptación, en `docs/08` §8):
- **§115**: solo la distancia introducida a mano; la cámara frontal espera a la fase 10.
- **§119c**: columnas con palabras sueltas (el ejercicio con escalera) y con texto continuo en dos
  columnas (cronometrado, con preguntas). **§120 b+d**: calentamiento de 2 min (1 en la corta), saltable.
- **§103**: los 30 minutos para retomar cuentan desde el último bloque guardado, no desde `startedAt`.
- **«Entrenar»** ofrece la completa (~27 min) y la corta (~8 min); la de por defecto, en Ajustes; con la
  racha de fatiga ≥ 3, la corta primero. La sesión de un bloque de la fase 5 desaparece.
- **Cada bloque de lectura lee un trozo entero**; los minutos de `docs/07` §7.1 son orientativos. Los
  bloques 4 y 5 leen dos trozos seguidos del mismo texto, **propio si lo hay**: los curados no se gastan
  en el par mientras el corpus sea el del MVP.
- **El bloque 9 entra ya**: 4 y 5 generan 6 preguntas, enseñan 3 y guardan 3 para los 10 minutos.
- Aplicadas sin preguntar: §116b, §117b, §121d, escaleras al 80 %, exposiciones en fotogramas,
  `drill_trial`, `COUNTING` en lugar de `FLASH_RECALL`, orden 4/5 y rotación por contador, campo visual y
  «elemento distinto» en la línea base, y nada congelado cambia a mitad de una sesión de varios bloques.

Qué pide la fase (`docs/08` §8): campo visual con escalera, lectura en columnas, los seis ejercicios de
procesamiento, calentamiento visual y las sesiones completa (27 min) y corta (8 min) de `docs/07` §7.1–7.2.
Arrastra de la fase 5 la **sesión de varios bloques** —bloques con su texto y su snapshot, el par con y
sin ORP del resumen, la palanca de grupos (G133)— y de la fase 3 los dos ejercicios de la línea base
(`docs/10` §84d). No es del camino corto de la v1 (`docs/10` §166d): es la primera ampliación tras él.
Fuera, a propósito: el modo exploración (§171), los ejercicios de retentiva de `docs/06` §8 y la tarjeta
«Ejercicios» del dashboard (fase 7).

**Hecha**, en seis oleadas de agentes con revisión adversarial (tres lentes por tarea, cada arreglo con
test probado por mutación) y el CI entero en verde tras cada integración. Las decisiones que tomó el
código, **G153–G220**, están en `docs/09` §13; las conjeturas 🟦, en `docs/01` §2.13. Los contratos que
compartían las tareas se repartieron al cerrar en `docs/02`, `03`, `04`, `05`, `06`, `07`, `09` y `10`, y
el documento temporal que los fijaba ya no existe. El vocabulario que fijaron: una **sesión** tiene
**pasos** (los «bloques» de `docs/07` §7.1), y un paso de lectura interrumpido deja varios **fragmentos**
(las filas de `session_block`, G17).

- **`:engine:drills`** (el ensayo en fotogramas con su comprobación **exacta** —cualquier desvío de un
  fotograma queda marcado y el ensayo se repite—, la escalera al 80 % con umbral censurado, los ocho
  generadores con semilla, la geometría del campo visual, los niveles y el calentamiento).
- **`lectio.db` v7**: `session_step`, con el paso 0 de una sesión de un texto como **espejo** de la
  sesión; `drill_result` y `drill_trial`; el `stepIndex` de los fragmentos y de las respuestas.
- **`:domain`**: los planes de la completa (once pasos), la corta (cuatro) y la línea base (seis); empezar,
  seguir y cerrar una sesión con plan; la lectura y las preguntas de un paso con el reparto 3+3 del par y
  la retención a 10 minutos; y el adaptativo y los niveles **por pasos** —el par es **una** observación y
  todas las actualizaciones de una sesión van en una transacción—.
- **Pantallas**: el anfitrión `TrainingSession`, el lector y el modo 1 leyendo un paso, el texto continuo
  en dos columnas, el cuestionario por pasos, el resumen y la fatiga por pasos, las estadísticas por pasos
  con su apartado de ejercicios, «Entrenar» con las dos sesiones, Ajustes, el inicio y la ficha del texto.
- **`:feature:drills`** (módulo **40**, el único nuevo: **40** en total) con los ocho ejercicios y el
  calentamiento.

El CI pasa entero: **269 suites y 2.373 tests**, 0 fallos (la fase empezó con 177 y 1.569). El APK de
depuración son 21 MB.

**Lo que de verdad importa de la fase, en tres cosas:**
- **La prueba en el emulador encontró que nada de la fase era alcanzable en la app.** Un puente de
  pantallas de relleno que una oleada dejó en `app/navigation` hacía que el `NavHost` resolviera a ellas
  en vez de a las de los módulos: en «Entrenar», «Empezar» no hacía nada y dejaba una sesión huérfana por
  toque. 263 suites en verde no lo vieron, porque **ningún test recorría la navegación con los módulos
  reales**. Ahora hay tres guardas en `:app` que lo detectan, probadas volviendo a interponer una.
- **La evidencia del corrector citaba el pasaje equivocado** en todo trozo que no fuera el primero —un
  fallo de la fase 3 que no se veía porque en el trozo 1 los dos offsets coinciden—. La convención («los
  offsets son del cuerpo del trozo») quedó escrita donde se generan y donde se leen, con un test por
  origen.
- **Dos afirmaciones falsas sobre por qué algo no se había medido**, que es justo lo que vigila P1: la
  línea base decía que no quedaban variantes del corpus cuando lo que les falta es tu firma (A5), y el
  resumen de una lectura en columnas decía «sin comprensión medida» de una lectura que sí se corrigió.

Decidido al integrar (24-09-2026), lo que la revisión dejó como decisión y no como parche: en los
ejercicios, **el acierto que se guarda y se enseña es el de todos los ensayos que cuentan**, y la regla de
parada de niveles lee **la tasa de los ensayos que mueven la escalera** (G217). En el campo visual, uno de
cada cuatro ensayos va a la izquierda a propósito (`docs/10` §117b) y se acierta cerca del azar: con él
dentro, el acierto de la pasada ronda el 69 %, por debajo del corte del 70 %, y el nivel no subiría nunca
aunque el umbral llegue al corte. El 70 % está calibrado contra la tasa de la escalera (`docs/04` §8).

**Del criterio de aceptación** (`docs/08` §8, punto por punto en su tabla): cumplidos los ejercicios con
su observador simulado y su reproducibilidad por semilla, la marca de cualquier estímulo desviado un
fotograma, el par con y sin ORP en el resumen, la migración v6 → v7 con su test, el CI entero, y **la
sesión completa y la corta de principio a fin en el emulador con las tres formas de retomar** (que solo
se cumplió tras borrar el puente). **No cumplido:** leerla en tu móvil. Sin ejecutar con datos reales: la
migración v6 → v7.

**Abierto al cerrar**, por orden de urgencia (el detalle, en `docs/09` §13):
- **Tu parte:** probar en tu móvil una sesión completa y una corta, y **A5**, la revisión de los 168 ítems.
  Hasta A5 la línea base se puede recorrer pero **no mide**: el corpus viaja como calidad B y una medida
  comparable solo admite A. La app lo dice antes de empezar, y avisa de que la pasada **gasta** los textos
  reservados que lea. Siguen leer un PDF tuyo (fase 2) y `docs/10` §168–170.
- **El experimento C se queda sin datos** con el corpus del MVP: el par lee dos trozos seguidos del mismo
  texto y cada texto curado es de un solo trozo, así que el par es siempre de un texto propio con
  preguntas generadas, y la regla de oro lo deja fuera. Sin decidir: si el par admite dos curados de la
  misma familia de género —dos conjuntos más por sesión, fuera del presupuesto de `docs/06` §2.5— o si C
  se retira (`docs/08` §3).
- **Un test intermitente de `:feature:import`** hizo fallar una pasada del CI. El mecanismo está
  diagnosticado y arreglado (un test con hilos de verdad no recogía su ámbito, y la excepción se
  atribuía al test siguiente), pero el bucle de veinte pasadas **no lo reproduce en esta máquina**: la
  prueba de que estaba roto es una sonda del mecanismo, no el bucle.
- Dos corrutinas de `ImportFileViewModel` llaman a Android sin pasar por su envoltorio, y en
  `viewModelScope` una excepción no absorbida se lleva el proceso.
- Nada impide escribir otro test que ponga un dispatcher real como `Dispatchers.Main` sin recoger su
  ámbito: no hay guarda.
- Los números de la fase son conjeturas 🟦 (`docs/01` §2.13): los cortes de subida de nivel, el 0,69 de
  la regla de parada, las tolerancias del periodo de fotograma, la geometría del campo visual, el hueco
  entre columnas y los 220 caracteres de la evidencia.
- El aviso de TalkBack de `docs/07` §10, ahora también en los ejercicios. **Hecho** en la auditoría
  del 02-10-2026: el lector y los ejercicios lo avisan al detectar la exploración táctil.

Fase anterior: **5 — adaptativo y niveles, abierta el 21-09-2026 y cerrada el 23-09-2026** en la rama
`fase-5-adaptativo`, **fusionada en `main` con el PR #11 el 24-09-2026** (merge `a185b03`); la rama se
conserva. Salió de `main` con la fase 4 ya fusionada (PR #10).
Es la última del camino corto de la v1 (`docs/08`
§8.1): escalera micro, ajuste psicométrico meso, mesetas y sondeos, modulación por fatiga, los nueve
niveles con su desbloqueo, la pantalla de fatiga, el perfil y `tools/simulator` con sus tres criterios
de `docs/04` §6.5, que bloquean (`docs/10` §159a). Aprobada con «empieza» (todas las recomendaciones:
§89 leído como `docs/04` §6.5, §137 c→d, la sesión del programa como la parte de lectura de `docs/07`
§7.1, el nivel 7 conserva su prueba de transferencia). **A5 sigue pendiente**, y con ella la línea base:
el programa arranca sin ella, con el prior por defecto de la curva.

Hecho el 21-09-2026, en tres oleadas de agentes con revisión adversarial y el CI entero en verde tras
cada integración (las decisiones, G96–G140, en `docs/09` §12; las hipótesis, en `docs/01` §2.12):
- **`:engine:adaptive`**: la escalera, la curva con su prior y su ±, las reglas, la fatiga, la meseta y
  el sondeo, los nueve niveles como datos, y el controlador que compone y explica cada ajuste.
- **`lectio.db` v6**: `session.role`, `fatigue_report`, `adaptive_state` (por familias, con el prior),
  `adaptive_update` (un registro por sesión y bucket), `level_progress` y `user_profile`.
- **`:domain`**: `ApplySessionOutcome` (idempotente y transaccional), el barrido de pendientes, que **no
  corre al arrancar** (G124), `SuggestedStart`, `PlanProgramSession`, la reconstrucción del estado.
- **Pantallas**: la fatiga (once celdas), el resumen con «Qué cambia», `:feature:profile` (módulo 39:
  perfil y «Entrenar») y la tarjeta «Entrenar» en el inicio. La sesión del programa es por ahora **un
  bloque en el modo 5**; «texto completo» (niveles 6–9) es un texto de un solo trozo (G132).
- **`:tools:simulator`** (módulo 38) con los tres criterios de `docs/04` §6.5 como tests del CI.

**Cerrada con dos decisiones tuyas del 23-09-2026** (commit `0979c03`):
1. **D1a — el adaptativo entra aunque cumpla 3 de 9 pares** (tabla en `docs/04` §6.5). Los criterios no
   se reescriben para que pasen: los nueve siguen en el CI, los seis que fallan desactivados con su cifra.
   La causa es de información —seis ítems por sesión leídos a la sostenible—; siguen abiertos, sin
   decidir, más sondeos por encima de la sostenible o más ítems por sesión (`docs/10` §159).
2. **D2c — la sesión de varios bloques pasa a la fase 6**, con la completa de 27 minutos: el
   `ReaderViewModel` tiene 861 líneas, no tiene arnés de tests y no sabe leer un bloque dentro de una
   sesión ya abierta.

**Pendiente de ti**, como en las fases anteriores: probarla en tu móvil (nada de la fase se ha visto
fuera de los tests y de las capturas de Robolectric), A5 y `docs/10` §168–170.

Fase anterior: **4 — grupos y fijaciones, arrancada el 20-09-2026 y fusionada en `main` con el PR #10 el
21-09-2026**; la rama `fase-4-grupos` se conserva. Salió de `fase-3-comprension` antes de que la
fase 3 se fusionara; el 21-09-2026 se le trajo `main`, ya con la fase 3 (PR #6) y tres subidas de
Dependabot (AGP 9.4.1, protobuf 4.36.2 y junit-vintage 6.1.3), y el CI pasa igual.

junit-vintage 6 arrastra la plataforma de JUnit entera a la 6.1.3, también bajo kotest, que pedía la
1.13.4. Se comprobó por el **recuento** y no por el color: con él se descubren y pasan las mismas 137
suites y 1.201 pruebas. Si una subida deja de descubrir las de JUnit 4 (Room, Robolectric, Roborazzi),
el CI sale verde con menos pruebas.

La fase 4 **no está en el camino corto** de la v1 (0 → 1 → 2 → 3 → 5, `docs/10` §166d): es una
ampliación, y hacerla ahora retrasó el adaptativo de la fase 5. Se hizo porque tú lo pediste.

Decidido al abrir la fase, las cuatro que bloqueaban: **§47c** (el ancho objetivo de un grupo se
mide en píxeles), **§48b+d** (`msGrupo = a + b·caracteres` por defecto, con `PROPORTIONAL`
disponible y guardada, y **§49b**: `a` = 80 ms de partida, estimarlo de los datos espera a la fase
7), **§50b+d** (un grupo cruza el final de frase penalizado y **nunca** el de párrafo) y **§54d**
(el marcapasos es un modo propio, `CONVENTIONAL_PACED`). Aplicadas con su recomendación, sin preguntar
(`docs/10` §180c): §51b, §52b, §53b, §55b, §56b, §57b, §58c y §107d. **§8** se queda en **a**: solo
vertical también en los modos 4 y 5.

Hecho, en seis capas con el CI entero en verde tras cada una. Cada decisión tomada sobre la marcha está
en `docs/09` §11 (**G62–G95**), y los documentos que implementa —`docs/03`, `docs/04` §4, `docs/07` §2 y
el estado de sus preguntas en `docs/10`— están al día:

- **A y B.** `:engine:chunking`, vacío desde la fase 0: el `Chunker` por programación dinámica con el
  ancho en píxeles y el párrafo como frontera dura, y el `LineZoner` de las zonas por renglón. La capa
  de datos: `FixationLimits`, `GuideLevel`, los dos valores de enum y la sección de Ajustes con su P2.
- **C, el modo 4.** Los grupos viven en `RsvpItems` y `RsvpPlan`, la línea temporal de todo el lector,
  y no en una propia: el experimento D compara dos disposiciones y no dos implementaciones.
- **D, el modo 5.** Una zona es un grupo del modo 4, sobre la página del modo 1.
- **E, el modo 1 entero.** Páginas, marcas de relectura (`REREAD_MARK`) y el marcapasos como modo aparte.
- **F, el cierre.** La revisión de E, las estadísticas por modo, §107d y §39d, la documentación, el
  barrido de honestidad y la auditoría de datos, que encontró que la letra del lector seguía la escala
  del sistema —una sesión congelada a 18 sp se pintaba a 27 con la letra al 150 %— y que el bloque del
  modo 1 no guardaba su segmento (G93–G95).

Lo que de verdad importa de la fase, en tres cosas:
- **El modo 4 y el modo 2 duran lo mismo al mismo WPM nominal** —la condición del experimento D—
  porque los dos apuntan al mismo objetivo, `palabras × 60 000 / WPM`, no porque se afine una
  fórmula. Tiene una precondición y el código no finge lo contrario: a 900 WPM con grupos de dos el
  coste fijo puede no caber, y entonces el bloque sale más lento, nunca más rápido (G63).
- **El modo 1 es la condición de control y ahora mide lo que dice**: el tiempo de quien lee hasta «he
  terminado», sin el segundo plano; «he terminado» sale al llegar a la última página; salir pregunta
  y cierra la sesión como incompleta; y una sesión del modo 1 no se retoma nunca, ni se abre en el
  RSVP (G83–G89). Lo encontró la revisión adversarial de E, que confirmó 19 hallazgos, todos arreglados.
- **Las estadísticas promedian por modo** (G90): con seis condiciones de lectura, una media de todas
  no describía ninguna.

Tres revisiones adversariales en la fase (C, D y E), y cada arreglo que tiene test se probó con
mutación. Ningún módulo nuevo: 37 en total. El CI pasa entero: 137 suites y 1.201 tests.

**Abierto al cerrar**, por orden de urgencia (el detalle, en `docs/09` §11):
- **Tu parte:** probar los modos 4, 5 y 1 en tu móvil. Esta fase **no** se ha comprobado en el
  emulador ni en un dispositivo: todo sale de tests JVM, de capturas de Robolectric y de revisiones.
  Además siguen A5 (fase 3), leer un PDF tuyo (fase 2) y `docs/10` §168–170.
- `ReaderViewModel` y `ConventionalViewModel` no tienen arnés de tests: lo que vive en ellos lo han
  comprobado las revisiones, no un test. Lo que se pudo sacar a una pieza pura sí lo tiene.
- Los números de la fase son conjeturas 🟦 (`docs/01`): los 80 ms del coste fijo, la penalización de
  4,0 por cruzar una frase y el ancho medio de palabra como unidad del objetivo.
- La fase 8 tiene que filtrar por la precondición del experimento D (`fit.exact`) o decir que no lo
  hace. **Resuelto**: el informe dice que no filtra (G376), y desde la auditoría del 02-10-2026 su
  nota cuenta qué temporización congeló cada lectura en vez de afirmar un tope.
- La incoherencia entre `docs/07` §2.2 y `docs/04` §4.4 sobre el punto con guía 1 (G73). El aviso de
  TalkBack de `docs/07` §10 lo hizo la auditoría del 02-10-2026.

La fase 3 está fusionada en `main` con el PR #6 (20-09-2026), **sin A5**: el corpus viaja como
calidad B. La rama `fase-3-comprension` se conserva. Lo que dejó:

Fase anterior: **3 — comprensión, arrancada el 20-09-2026**, en la rama `fase-3-comprension`, que sale
de `main` con la fase 2 ya fusionada (PR #5). Su trabajo dominante es el **corpus curado** —doce textos
× dos variantes—, que es el riesgo principal del proyecto (`docs/08` §9) y lo único que no puede
cerrarse sin ti: un ítem que no hayas revisado no es calidad A (`docs/06` §2.4).

Decidido al abrir la fase: **§76b** (la comprensión se corrige por azar por dentro y se muestra la
bruta), **§122d** (`chance_corrected_v1` por defecto, `thresholded_v1` disponible en Ajustes),
**§123** (WPM, comprensión y velocidad efectiva juntos, la efectiva destacada) y que la **línea base
entra parcial en esta fase**, con un modo 1 mínimo y sin los dos ejercicios de §84d, que esperan a la
fase 6.

Hechas **A1 y A2**: el esquema del corpus (`docs/06` §2.2) vive en `:core:model` porque lo leen el
validador y el futuro cargador; y `:tools:corpus-authoring` —el módulo 31— comprueba los ficheros con
veintiuna reglas calibradas sobre el piloto de dos textos, más una hoja de tapado y otra de evidencia
para la revisión humana. De los cinco ítems que el piloto mandaba descartar, la máquina decide uno: el
filtro 1 no se automatiza, y el informe lo dice en cada pasada. El CI pasa entero: 107 suites y 999
tests. Los umbrales están medidos sobre **dos** textos (`docs/01` 🟦): al llegar al cuarto hay que
volver a imprimir las tablas antes de darlos por fijados.

Hecha **A3**: los dos textos del piloto rehechos, en el esquema v1 y por su revisión 2, con cero errores del validador. Un segundo revisor respondió los veintiocho ítems a ciegas y los acertó todos; `docs/corpus/borradores/validacion-r2.md` explica por qué eso **no** es un veredicto sobre los ítems —el filtro 1 mide una propiedad de **este** lector (`docs/06` §2.3)—, qué doce defectos generales dejó (arreglados) y qué siete quedan abiertos para ti.

Hecha **A4**: el corpus del MVP está escrito. **Doce textos y 168 ítems, cero errores del validador**; cinco de divulgación, cinco de narrativa sencilla, un ensayo y una noticia, con el jurídico fuera a propósito. Cuatro están reservados para la línea base (`div-002`, `div-004`, `nar-004` y `nar-005`): **no se entrena con ellos**. El corpus **no dice a qué ronda va cada uno** —`reservedFor: BASELINE` y nada más—, y el reparto por rondas que esta línea daba antes («`div-004` y `nar-004` la primera») era prosa que el código no podía cumplir: cada ronda toma dos reservados sin leer de géneros distintos (`PlanBaselineSession`, fase 6), y con el corpus del MVP eso es `div-002` y `nar-004` la primera y `div-004` y `nar-005` la segunda. Las dos parejas valen igual —un texto de cada género, los cuatro elegidos con el mismo criterio—; si alguna vez importa qué par mide primero, el dato tiene que ir en el corpus (`baselineRound`), y eso está **sin decidir**.

La capa mecánica converge y está cerrada. La otra no, y es el resultado de la fase: iterar los ítems contra un revisor de máquina **no converge** —cada ronda arregla lo que señaló la anterior y la siguiente señala otra cosa—, que es justo lo que `docs/06` §2.3 decía antes de empezar: el filtro 1 mide una propiedad de **este** lector. `docs/corpus/borradores/validacion-a4.md` lo cuenta con las cifras, y `revisiones/` trae por texto lo que encontró la máquina, para usarlo como pista.

Hecho el resto de la máquina, en seis capas (B–F), con el CI entero en verde tras cada una:

- **`lectio.db` v4 y v5.** Las tres tablas de la comprensión (`docs/03` §2.5) con sus migraciones y
  sus tests, y `text.reservedFor`, que impide que una sesión de entrenamiento gaste las preguntas de
  un texto que la línea base necesita virgen. Los centinelas, explícitos: `"UNKNOWN"` y no `"NONE"`
  aunque se pudiera deducir, porque lo deducido no debe confundirse con lo medido.
- **`:engine:metrics`.** La comprensión en las dos escalas y las tres fórmulas de velocidad efectiva.
  La trampa queda fuera del porcentaje: si contara, un 100 % se leería como un 88 %, y hay un test
  con ese número. `Comprehension.of` devuelve null cuando no hay nada que puntuar, que es «sin
  medir» y no un cero.
- **`:qgen:api`, `:qgen:local`, `:qgen:curated` y el `QuestionResolver`.** Los seis tipos de
  `docs/06` §3.1, la puerta de §3.3 y la regla de oro con un test por cada `Purpose`. La calidad A
  pide firma **y** huella del texto: los doce borradores entran como **B**, sirven para entrenar y
  no para una línea base.
- **`:data:corpus` y las respuestas.** Los doce ficheros viajan en el APK y se cargan al arrancar,
  sin normalizar el cuerpo —los offsets y la huella apuntan a ese texto exacto—, con un segmento por
  texto y de forma idempotente. `persist` no reescribe un conjunto ya respondido.
- **`:feature:comprehension`, el modo 1 y `:feature:stats`.** Responder, corregir con la evidencia
  del texto delante, y los tres números de `docs/10` §123 juntos con la efectiva destacada. El modo 1
  (`docs/07` §2.4) es la condición de control, cronometrada con `nanoTime` y sin marcapasos, que es
  de la fase 4. Las estadísticas no tienen columna de WPM: cada fila lleva su comprensión al lado.
- **Honestidad.** El barrido no encuentra ninguna frase prohibida, y la velocidad efectiva lleva ya
  su etiqueta 🟦 de P2 en los dos sitios donde sale. El barrido P2 pendiente de la fase 1 se cierra
  en falso positivo: ni Ajustes ni el lector prometen un beneficio, describen lo que hace cada
  control.

Seis módulos nuevos —`:qgen:api`, `:qgen:local`, `:qgen:curated`, `:data:corpus`,
`:feature:comprehension` y `:feature:stats`—, 37 en total. El CI pasa entero: 124 suites y 1.121
tests, y el manifiesto fusionado sigue sin declarar `INTERNET` (regla 7, comprobada a mano).

Siguiente: **A5, tu revisión de los 168 ítems**, que es lo único que convierte esto en calidad A y lo
único que no puede hacer nadie más. Empieza por los cuatro de la línea base, que no admiten una
segunda oportunidad.

**Hasta que A5 esté hecha, la línea base no puede completarse**, y por eso el entrenamiento **no**
está bloqueado aunque `docs/10` §83b pida que lo esté: `findUnused` solo admite calidad A, todo lo
empaquetado es B, y bloquear hoy dejaría la app inservible. Se cierra copiando los ficheros a
`docs/corpus/aceptados` con su `reviewedBy` y su `textSha256`; entonces cada conjunto sube a A solo,
sin tocar código. Lo que eso arrastra —la orquestación de las dos rondas de §85b, entre otras cosas—
está en `docs/09` §10.

Decidido sobre la marcha en las capas B–F: catorce huecos, G48–G61 en `docs/09` §10. Los tres que
más arrastran: la calidad A pide firma y huella (G49), el suelo de cuatro ítems para declarar «sin
medir» (G51) y que las medias de las estadísticas dejen fuera las sesiones excluidas del análisis
(G57), que lo enseñó una captura y no la lectura del código.

La fase 2 se cerró el 20-09-2026 y está fusionada en `main` con el PR #5; la rama `fase-2-ingesta` se
conserva. De su criterio de aceptación están comprobados los fixtures de `docs/05` §7 contra sus
`.expected.txt` y el CI entero en verde; **queda que leas un PDF tuyo en tu móvil**, que es lo que
puede mandar a recalibrar la calidad de extracción y el troceo: hasta ahora se ha medido todo con
prosa generada.

Qué dejó la fase 2 (el detalle, en `docs/08` §8, y las decisiones sobre la marcha, en `docs/09` §9):
cuatro módulos nuevos —`:engine:ingest` con el modelo intermedio, los nueve limpiadores, la
composición, el troceo y la calidad; `:data:ingest-pdf`; `:data:ingest-text`; `:feature:library`—,
30 en total; la cadena de `docs/05` entera detrás de puertos; las pantallas de importar con su
revisión, la biblioteca, la ficha de cada texto, el inicio rehecho, el lector leyendo trozos y la
sección de trozos en Ajustes; compartir texto o ficheros con Lectio (§67b); `lectio.db` v2 y v3 con
sus migraciones y sus tests; H6 cerrado y la lista de frecuencias en 50.000 formas. El CI pasa
entero: 97 suites y 907 tests. El APK de depuración son 17,5 MB, con PdfBox y sin BouncyCastle, que
se excluye porque los tres cifrados de contraseña se descifran sin él y hay un test de cada uno.

Comprobado en el emulador sobre datos reales, no solo en tests: la migración v1 → v2 → v3 sin perder
nada, importar un PDF de 8 páginas con su revisión (7 encabezados y 8 números de página fuera, 46
palabras cortadas unidas, 159 saltos de línea unidos, una unión dudosa confirmada a mano), leerlo por
trozos y el resumen con su «sin medir».

Abierto al cerrar, por orden de urgencia:
- **Tu parte:** leer un PDF propio en tu móvil (el criterio que falta) y responder `docs/10` §168–170.
- P2 llega solo a las tres cifras de la fase 2 (dificultad, calidad de extracción y género propuesto)
  y al INFLESZ: falta el barrido por los textos explicativos de la fase 1 (Ajustes y lector).
- `session.textDifficultyScore` se congela sin identificador de fórmula, mientras `text` sí lo guarda
  (`difficultyFormulaId`): decidir si la sesión lo guarda también, antes de que las sesiones cuenten.
- La ventana de 30 minutos para retomar contaba desde `startedAt` y no desde la última lectura.
  **Decidido en la fase 6** (`docs/10` §103, desde el último bloque guardado) y con una sola dueña
  desde la auditoría del 02-10-2026, `SessionLifecycle.closeExpired()`.
- De `docs/07`, sin implementar: el aviso de TalkBack de §10, que hizo la auditoría del 02-10-2026.
  §39d y §107d los hizo la fase 4.
- `displayRefreshHz` se lee después de pedir el modo de más refresco.
- `MIN_STEM = 3` se queda como está: cambiarlo movería la dificultad ya guardada de los textos.
- Los umbrales de la calidad de extracción, del troceo y de la heurística de género son conjeturas
  calibradas con prosa generada (`docs/01` 🟦): el primer PDF real puede obligar a recalibrarlos.
- Fase 5: bloques con distinta configuración o texto dentro de una sesión (`docs/07` §7.1); la consulta
  de la curva de §6 filtra por `timingValid` y no por `excludedFromAnalysis`.
- Fase 8: el esbozo de `ExperimentRunner` en `docs/08` §3.1 usa `SplitMix64Random`, que vive en
  `:engine:orp`; es una propuesta, no una decisión.

La fase 1 se cerró el 19-09-2026 y está fusionada en `main` con el PR #4; la rama `fase-1-lector` se
conserva. Qué dejó la fase 1: los cinco motores (`tokenizer`, `rsvp`, `orp`, `scheduling`, `difficulty`, con
Kover ≥ 98 %), `:core:model`, `:core:datastore`, `:core:database` (v1 sin publicar: `lectio.db` y
`timing.db`), `:domain`, `:data:library`, `:data:sessions`, `:tracking:api` y las pantallas `home`,
`import` (pegar texto), `reader` (RSVP con ORP, panel, resumen, retomar, bloque de calibración) y
`settings`. Atkinson Hyperlegible Next y Mono empaquetadas y la lista de frecuencias de P7, con sus
licencias en `THIRD_PARTY.md`. `scripts/timing/timing_check.py` para analizar el registro y una
grabación. El CI pasa entero con `verifyRoborazziDebug`: 33 suites y 192 tests.

Todas las decisiones de la fase están en `docs/`. El índice de los huecos G1–G25, con dónde quedó
escrito cada uno, está en `docs/09` §8. Además:
- **P7**: FrequencyWords 2018, 5.000 formas (`docs/04` §5.2).
- **Muestras de timing** en `timing.db`, fuera del respaldo en la nube (`docs/03` §2.10 y §5.1).
- **Fuente**: Atkinson Hyperlegible Next en toda la app (`docs/07` §1.2).
- **Verificación de timing**: la interna, en el móvil del usuario, sin cámara lenta por decisión suya
  del 19-09-2026 (`docs/08` §7, `docs/timing-verification.md`). Sin cámara no se mide la latencia
  variable entre el reloj de fotogramas y la pantalla, y los valores de ese día no se registraron.

Lo que la fase 1 dejó abierto y la fase 2 cerró: la unidad de `session.charsPresented` (ahora cuenta
letras y cifras, como `TextMetrics.charCount`), la poda de las muestras de timing (la llama
`LectioApplication` al arrancar, `docs/10` §29b), las 5.000 formas para unir palabras cortadas (ahora
50.000) y el hueco H6.

La fase 0 se cerró el 18-09-2026 y está fusionada en `main` con un commit de merge; la rama
`fase-0-esqueleto` se conserva. Plan en `docs/08` §8.

Qué dejó la fase 0: 19 módulos (`app`, los ocho `core/*`, `domain` y los nueve `engine/*`; `data/*`,
`qgen/*`, `feature/*`, `tracking/*` y `tools/*` nacen en su fase) con sus convention plugins, tema
base, cadenas ES/EN, navegación vacía con rutas tipadas, README, CHANGELOG (`scripts/changelog.sh`,
al cerrar cada fase) y CI en verde en github.com/PeioOrbe/lectio (privado). El APK arranca en el
emulador (API 36) en los dos idiomas.

Guardas del build, todas probadas en negativo: `engine`, `domain` y `core:model` sin Android; ningún
motor depende de persistencia ni de interfaz, ninguna pantalla de otra; `checkPresentationTiming`
(regla 4) en cada `:engine:*`; Kover al 85 % en `:engine:*` (§154b); `ForbiddenClaimsTest` con las
ocho frases de `docs/00` §4 en español e inglés; mismas claves en los dos idiomas. El hook
`check-claims.sh` solo lleva patrones en español: el juez es el test. La regla 7 (sin `INTERNET`)
se comprueba a mano sobre el manifiesto fusionado; no hay guarda automática. *(Desde la fase 9 sí la
hay, `NetworkPermissionOriginTest`, porque con `:qgen:remote` el permiso está de verdad y lo que hay que
vigilar es de dónde viene: ver la regla 7.)*

Decidido el 18-09-2026, tras el cierre: **un ancla ORP por tema**, ajustada a su fondo (todas
≥ 4,5:1; un color único no pasa de ~3,8:1), y `SessionConfigSnapshot` congela también
`anchorColorArgb` y `guideColorArgb` (`docs/07` §1.1, `docs/03` §2.3). `ReaderColorsTest` vigila
los contrastes. La fase 1 crea el snapshot con esos dos campos desde la primera versión.

Sobre `targetSdk`: desde la 36, Android ignora la orientación fija en pantallas de 600 dp o más
(§9a en tablets y plegables). Con 36 aún se puede excluir la app con
`android.window.PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY`; con 37 esa exclusión desaparece
(comprobado en developer.android.com el 18-09-2026). Por eso se queda en 36.

Entorno: AGP 9.4.0, que trae Kotlin incorporado —no se aplica `org.jetbrains.kotlin.android`—,
Kotlin 2.4.20, KSP 2.3.12. Android Studio Quail 4 (2026.1.4) o posterior; Panda 3 solo admite AGP
hasta la 9.1. Roborazzi irá en todos los `:feature:*` (§156b) y `verifyRoborazziDebug` entra en el
CI con el primero. `ForbiddenClaimsTest` lleva más patrones que los cinco de `docs/08` §6.2, que
dejaban pasar cinco de las ocho frases de `docs/00` §4. El árbol de `docs/02` §3 tiene 46 módulos,
no los "~25" de `docs/10` §15a.
Decisión sin responder (`docs/10` §180c): si es 🔴 o 🟠, o su recomendación es compuesta o no
existe, **pregunta antes de implementar**; si no, aplica la recomendación `→` y dilo.
