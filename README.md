# Lectio Trainer

Entrenador de lectura para Android. No es un lector rápido: es un instrumento de medida sobre
una sola persona. Cada sesión guarda la velocidad **junto con** la comprensión, los tiempos de
presentación que de verdad hubo en pantalla y la configuración con la que se leyó, para poder
responder a una pregunta concreta: ¿este entrenamiento me sirve a mí, fuera de la app?

La respuesta puede ser que no, y la app está diseñada para poder darla (`docs/00` P5, `docs/08`).

## Estado

**Fase 0 — esqueleto.** El proyecto compila y pasa todas las comprobaciones locales, con una
navegación vacía; todavía no se puede leer nada. El plan completo está en `docs/08` §8, y la v1
es el camino corto: fases 0 → 1 → 2 → 3 → 5.

## Documentación

La especificación está en [`docs/`](docs/), unas 35.000 palabras. No hace falta leerla entera:

| Documento | Qué hay |
|---|---|
| [`00`](docs/00-indice-y-principios.md) | Principios P1–P5, frases que la app no dirá nunca, glosario |
| [`01`](docs/01-revision-critica.md) | Cada característica clasificada: evidencia, propuesta del método o hipótesis de la app |
| [`02`](docs/02-arquitectura.md) | Stack, capas, módulos, el subsistema de temporización |
| [`03`](docs/03-modelo-de-datos.md) | Entidades de Room, configuración congelada por sesión, ajustes, exportación |
| [`04`](docs/04-algoritmos.md) | Tokenizador, RSVP, ORP, agrupación, dificultad, adaptativo, métricas |
| [`05`](docs/05-ingesta-de-texto.md) | Importación de PDF, EPUB, TXT y Markdown |
| [`06`](docs/06-comprension-y-retencion.md) | Preguntas de comprensión, corpus curado, retención |
| [`07`](docs/07-interfaz-modos-niveles.md) | Pantallas, modos, niveles, sesión, dashboard, ajustes |
| [`08`](docs/08-experimentos-y-plan.md) | Experimentos, transferencia, tests, verificación de timing, plan por fases |
| [`09`](docs/09-revision.md) | Dos revisiones del diseño y los huecos que dejaron abiertos |
| [`10`](docs/10-cuestionario.md) | Las 180 decisiones del proyecto y su estado |
| [`11`](docs/11-guia-claude-code.md) | Cómo se construye con Claude Code |

[`CLAUDE.md`](CLAUDE.md) resume las reglas duras, las decisiones fijadas y el estado de la fase.

## Compilar

Hace falta:

- **Un Java 17 o posterior para arrancar el wrapper**, el que sea. Gradle corre después sobre
  Java 21, fijado en `gradle/gradle-daemon-jvm.properties`, y lo descarga si la máquina no lo
  tiene; por eso da igual qué JDK traiga Android Studio. Si defines `JAVA_HOME`, que apunte a un
  JDK que exista: con una ruta rota no arranca ni el wrapper.
- **Android Studio Quail 4 (2026.1.4) o posterior** para abrir el proyecto: las versiones
  anteriores no admiten AGP 9.4.
- **Android SDK** con la plataforma 37 (AGP la descarga si falta), localizado por
  `local.properties` —Android Studio lo crea al abrir el proyecto— o por `ANDROID_HOME`.

Nada más: Gradle llega con el wrapper (9.7.1, con su suma SHA-256 comprobada).

Si un antivirus o un proxy intercepta el tráfico TLS, Gradle no resolverá ninguna dependencia
hasta que la JVM confíe en su certificado raíz. Eso se configura en `~/.gradle/gradle.properties`
con `javax.net.ssl.trustStore`, nunca en el `gradle.properties` del proyecto: es una corrección
de la máquina, no del código.

```bash
./gradlew :app:assembleDebug                 # APK de depuración
./gradlew testDebugUnitTest                  # todos los tests unitarios, JVM incluidos
./gradlew koverVerify checkPresentationTiming   # cobertura y temporización de los motores
./gradlew detekt ktlintCheck                 # estilo
```

Son los pasos que ejecuta el CI. La lista completa de comandos está en `CLAUDE.md`.

### Instalar en el móvil

La de depuración es otra app, `app.lectio.trainer.debug`, para el emulador y las pruebas: se llama
«Lectio dev» en el lanzador y deja su copia diaria en `Documents/Lectio-dev`. La que va al móvil es
la de publicación, firmada con la clave propia de Lectio, y la pone un script que nunca desinstala ni
baja de versión: Android solo actualiza una app con un APK firmado con la misma clave, y desinstalar
borra los datos. Los dos scripts son de bash (en Windows, Git Bash). El detalle, en `docs/02` §7.

**Una vez en la vida de la app**, en una terminal, porque la contraseña es tuya:

```bash
bash scripts/movil/crear-clave.sh
```

Deja la clave en `~/lectio-clave/lectio-release.jks`, su ruta en `~/.gradle/gradle.properties` y su
huella en `scripts/movil/huella-clave.txt`, que sí se commitea: es pública y no sirve para firmar.
**La clave no está en el repositorio ni debe estarlo** (`.gitignore` ignora `*.jks` y `*.keystore`).
Cópiala fuera del PC y guarda la contraseña en un gestor: sin las dos, la app del móvil no se puede
actualizar sin borrar sus datos. El script se niega a crear una segunda.

**Cada vez**, con el móvil conectado por USB y la depuración USB activada, sin cambios en los ficheros
versionados ni ficheros nuevos sin seguimiento en lo que se compila, y desde un commit que contenga la
última versión instalada (cada versión que va al móvil es un commit, con su etiqueta):

```bash
bash scripts/movil/instalar.sh                   # instala la versión de app/build.gradle.kts
bash scripts/movil/instalar.sh --nueva-version   # con código nuevo: sube la versión en un commit propio
bash scripts/movil/instalar.sh -s SERIE          # elige el dispositivo; un emulador, solo así o con ANDROID_SERIAL
bash scripts/movil/instalar.sh --sin-copia       # sin copiar antes Documents/Lectio del móvil al PC
```

Pide la contraseña —salvo que la guardaras al crear la clave—, comprueba el commit, el dispositivo, la
versión y las firmas antes de tocar nada, copia a `~/lectio-copias/` lo que hay en `Documents/Lectio`
del móvil —la copia diaria, y la exportación a mano si la guardas ahí— y dice de cuándo es lo más
reciente, compila, instala con `adb install -r` y, en cuanto Android dice que está, deja la etiqueta
`movil-vN` en el commit. Al terminar, súbelos: `git push origin HEAD movil-vN`. Si la Lectio del móvil
lleva otra firma, se para sin tocarla. Si no es de depuración, no la desinstales: desinstalar borra sus
datos, y `docs/02` §7.6 dice qué volcado puedes llevarte antes. Si lo es, como la de la fase 1, antes de
pararse copia sus datos al PC tal cual, y qué hacer con ella lo decides tú (`docs/02` §7.6). No lee
`local.properties`: busca el SDK en `ANDROID_HOME`, `ANDROID_SDK_ROOT` o la carpeta por defecto de
Android Studio.

## Estructura

```
app/            solo cableado: Application, MainActivity, navegación, DI raíz
core/           modelo compartido, base de datos, ajustes, tema, cadenas ES/EN, utilidades de test
domain/         casos de uso y puertos, en Kotlin puro
engine/         los nueve motores (RSVP, ORP, agrupación, adaptativo…), en Kotlin puro
build-logic/    convention plugins de Gradle
```

`data/`, `qgen/`, `feature/`, `tracking/` y `tools/` llegan en la fase que los estrena
(`docs/02` §3).

## Lo que el build hace cumplir

No son convenciones: si se incumplen, el build falla.

- Los motores, el dominio y el modelo son **Kotlin puro**: no pueden depender de Android.
- Un motor no depende de la persistencia ni de la interfaz, y ninguna pantalla depende de otra.
- En los motores no se temporiza con `delay` ni `Thread.sleep`, ni se mide con
  `currentTimeMillis` (`docs/02` §2.3).
- Cada motor tiene al menos un **85 % de líneas cubiertas** por tests.
- Ninguna cadena de la app contiene las afirmaciones que `docs/00` §4 prohíbe, y todas existen
  en español y en inglés.
- El permiso de acceso a internet solo llega al APK desde `:qgen:remote`, el cliente del modelo del
  PC (`CLAUDE.md`, regla 7), y ningún código de producción fuera de ese módulo abre conexiones. Lo
  comprueba `NetworkPermissionOriginTest` sobre el informe del fusionado de manifiestos, que dice de
  dónde viene cada permiso.

## Licencia

Sin licencia mientras el repositorio sea privado. Al publicarse, el código saldrá con
**GPL-3.0** (`docs/10` §3).
