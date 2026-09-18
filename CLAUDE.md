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
| `docs/02` | Stack, capas, módulos (§3), subsistema de timing (§2.3), rendimiento (§5), CI (§6) |
| `docs/03` | Entidades Room, `SessionConfigSnapshot`, ajustes Proto (§3), migraciones (§4), exportación (§5) |
| `docs/04` | Tokenizador y sílabas, RSVP, ORP, agrupación, dificultad, adaptativo (§6), métricas (§7) |
| `docs/05` | Ingesta PDF/EPUB/TXT/MD, limpiadores, pantalla de revisión, fixtures |
| `docs/06` | Generadores de preguntas, `QuestionResolver`, corpus curado, retención |
| `docs/07` | Pantalla de lectura, controles, modos, niveles, sesión, dashboard, ajustes, i18n |
| `docs/08` | Experimentos, transferencia, tests (§6), verificación de timing (§7), **plan por fases (§8)** |
| `docs/09` | Dos revisiones: errores corregidos y huecos abiertos H1–H13 (la segunda en §7) |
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
7. **Permiso `INTERNET` solo en `qgen/remote`.** El manifiesto de `app` no lo declara.
8. **Línea base, transferencia y experimentos solo usan preguntas del corpus
   curado** (`docs/06` §1), nunca preguntas generadas automáticamente.

## Comandos

Necesitan `JAVA_HOME` en el JBR 21 de Android Studio (el `java` del PATH es 22) y el SDK
localizado por `ANDROID_HOME` o por el `local.properties` que crea Android Studio.

```bash
./gradlew :engine:rsvp:test              # tests de un motor (JVM, segundos)
./gradlew testDebugUnitTest              # todos los tests unitarios; en los módulos JVM es alias de `test`
./gradlew detekt ktlintCheck             # estilo; `ktlintFormat` corrige lo que puede
./gradlew koverVerify                    # 85 % de líneas en cada :engine:* (docs/10 §154b)
./gradlew :app:assembleDebug             # APK
./gradlew :core:database:testDebugUnitTest --tests '*Migration*'   # desde la primera entidad
./gradlew verifyRoborazziDebug           # desde el primer :feature:* (fase 1)
```

El CI (`.github/workflows/ci.yml`) ejecuta `assembleDebug testDebugUnitTest koverVerify
checkPresentationTiming detekt ktlintCheck`. `checkPresentationTiming` es la guarda de la regla 4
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
  durante el desarrollo y Google Play al publicar · v1 = camino corto 0→1→2→3→5.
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

Sin decidir: el hueco **H6** (`SpanishSyllables.isPlausible`, fase 2) y `docs/10` §169–170, que son
personales. Los documentos asumen "medición rigurosa" y "un resultado negativo es válido".

## Estado

Fase actual: **0 — esqueleto, en curso** en la rama `fase-0-esqueleto`. Hechas las tareas 1–10:
wrapper de Gradle 9.7.1, catálogo, `build-logic/` con los convention plugins y las guardas de
`docs/02` §6 (probadas en negativo), los 19 módulos, tema base, cadenas ES/EN con
`ForbiddenClaimsTest`, navegación vacía, detekt, ktlint, Kover, el workflow de CI, README y
CHANGELOG (se regenera con `scripts/changelog.sh` al cerrar cada fase). En local pasan los seis
pasos del CI.
Remoto: `origin` = github.com/PeioOrbe/lectio (privado); el CI pasó en verde en GitHub el
18-09-2026 sobre `fase-0-esqueleto`. Tarea 11 hecha: el APK arranca en el emulador (API 36) sin
excepciones, navega de ida y vuelta y muestra las cadenas en español y en inglés. Falta el cierre
(tarea 12). Android Studio necesita la versión Quail 4 (2026.1.4) o posterior para abrir el
proyecto: Panda 3 solo admite AGP hasta la 9.1. La regla 7 (sin `INTERNET`) se comprueba a mano sobre el
manifiesto fusionado; no hay guarda automática.
Pendiente de decidir: descargar Atkinson Hyperlegible (§109a; hoy va la fuente del sistema), la
contradicción del color de ancla en `docs/07` §1.1 (la tabla da tres colores, el texto dice que es
idéntico en todos los temas) y si `targetSdk` sube a 37 como `compileSdk`.
Versiones: AGP 9.4.0, que trae Kotlin incorporado —no se aplica `org.jetbrains.kotlin.android`—,
Kotlin 2.4.20, KSP 2.3.12, `compileSdk` 37 (lo exigen las AndroidX del catálogo), `targetSdk` 36.
Decisiones tomadas el 17-09-2026 al arrancar la fase: `docs/10` §154 **b** (Kover al 85 % sobre
`:engine:*`, rompiendo el build) y §156 **b** (Roborazzi en todos los `:feature:*`). Hay 19
módulos —`app`, los ocho `core/*`, `domain` y los nueve `engine/*`—; `data/*`, `qgen/*`,
`feature/*`, `tracking/*` y `tools/*` nacen en su fase. El árbol de `docs/02` §3 tiene 44 módulos,
no los "~25" que dice `docs/10` §15a: conviene corregir esa cuenta cuando se toque `docs/02`.
Plan en `docs/08` §8. Decisiones: ver arriba y `docs/10`.
Decisión sin responder (`docs/10` §180c): si es 🔴 o 🟠, o su recomendación es compuesta o no
existe, **pregunta antes de implementar**; si no, aplica la recomendación `→` y dilo.
