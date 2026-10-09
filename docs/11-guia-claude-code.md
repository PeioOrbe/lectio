# 11 — Guía de construcción con Claude Code

> Todo lo de este documento va **dentro del repositorio**, versionado. La configuración de Claude Code es parte del proyecto, no de tu máquina.
>
> Comprobado contra la documentación oficial en septiembre de 2026. Claude Code cambia deprisa: si algo no encaja, `/doctor` y la documentación mandan sobre este texto.

---

## 1. El principio que hace que esto funcione

Claude Code es excelente escribiendo código contra una especificación buena, y mediocre decidiendo qué construir. Tú ya tienes once documentos de especificación (00–10), y este es el duodécimo. **El trabajo de esta guía es ponerlos donde Claude los lea en el momento adecuado, y que no se salte las reglas que hacen que este proyecto sea lo que dice ser.**

Tres capas, y conviene no confundirlas:

| Mecanismo | Cuándo se carga | Para qué, aquí |
|---|---|---|
| **CLAUDE.md** | En cada sesión | Reglas duras que nunca cambian: los motores no importan Android, ningún WPM se muestra solo, nunca `fallbackToDestructiveMigration` |
| **`.claude/rules/`** | Cuando toca un fichero que casa con el patrón | Convenciones de `:engine`, de Compose, de Room — solo cuando trabaja ahí |
| **Skills** | Cuando tú las invocas o Claude decide que aplican | Procedimientos: crear un motor, añadir una pantalla, validar el corpus |
| **Hooks** | Siempre, como código | Lo que **no puede** depender de que Claude se acuerde: formateo, linter, el test de afirmaciones prohibidas |

La regla práctica: **si algo tiene que cumplirse siempre, es un hook, no una instrucción**. CLAUDE.md es contexto y Claude puede desviarse; un hook `PreToolUse` con `exit 2` bloquea la acción antes de que ocurra. En `PostToolUse` el mismo `exit 2` solo avisa: la edición ya está hecha (§7).

---

## 2. Estructura de configuración

```
lectio-trainer/
├── CLAUDE.md                     # ~150 líneas, reglas duras
├── docs/                         # ★ los documentos 00–11 viven aquí
│   ├── 00-indice-y-principios.md
│   ├── …
│   └── 11-guia-claude-code.md
└── .claude/
    ├── settings.json             # permisos, hooks — se versiona
    ├── settings.local.json       # tuyo, en .gitignore
    ├── rules/
    │   ├── engine.md             # paths: engine/**
    │   ├── compose.md            # paths: feature/**, core/ui/**
    │   ├── room.md               # paths: core/database/**
    │   └── tests.md              # paths: **/*Test.kt
    ├── skills/
    │   ├── fase/SKILL.md
    │   ├── motor/SKILL.md
    │   ├── pantalla/SKILL.md
    │   ├── entidad/SKILL.md
    │   ├── corpus/SKILL.md
    │   ├── honestidad/SKILL.md
    │   ├── timing/SKILL.md
    │   └── diseno/SKILL.md
    ├── agents/
    │   ├── revisor-motor.md
    │   ├── auditor-datos.md
    │   └── escritor-tests.md
    └── hooks/
        ├── guard-engine.sh       # PreToolUse: Android, delay y currentTimeMillis en engine/ y domain/
        ├── guard-migrations.sh   # PreToolUse: fallbackToDestructiveMigration
        ├── check-claims.sh       # PreToolUse: afirmaciones prohibidas en strings*.xml
        └── format-kotlin.sh      # PostToolUse: ktlint -F, nunca bloquea
```

**Lo primero de todo:** copia los documentos 00–11 a `docs/` del repositorio. Sin eso, nada de lo demás sirve: Claude no puede leer lo que no está en el disco.

---

## 3. `CLAUDE.md` raíz

Menos de 200 líneas. Aquí va solo lo que Claude debe tener presente **en cada sesión**, no lo que puede leer cuando haga falta.

````markdown
# Lectio Trainer

Entrenador de lectura rápida para Android. **No es un lector RSVP**: es un
instrumento de medida sobre un solo usuario. Diseño completo en `docs/00`–`docs/11`.
Antes de proponer una función, mira si ya está especificada: casi siempre lo está.

## Reglas duras

1. **`engine/**` y `domain/**` no importan Android.** Ni `android.*`, ni
   `androidx.*`, ni `Context`. Son módulos `kotlin("jvm")`. Si algo necesita
   Android, va en `data/` o en `feature/`.
2. **Ningún WPM de resultado se muestra sin su comprensión.** Resúmenes,
   estadísticas, gráficos, informes y notificaciones: si la comprensión no se
   midió, se dice "sin medir". El WPM objetivo o en curso del lector, los
   controles y los ajustes sí puede verse solo (`docs/10` §179a).
3. **Nada de `fallbackToDestructiveMigration()`.** Los datos del usuario son
   meses de entrenamiento irreemplazables. Cada cambio de esquema lleva su
   `Migration` y su test.
4. **Nada de `delay()` ni `Thread.sleep()` para temporizar la presentación.**
   El timing se hace con `withFrameNanos` y una línea temporal absoluta
   (`docs/02` §2.3). Medir con `System.nanoTime`, nunca `currentTimeMillis`.
5. **Las afirmaciones prohibidas de `docs/00` §4 no aparecen en ninguna
   cadena de texto.** Hay un test que lo comprueba.
6. **Cada sesión guarda su configuración congelada.** Si añades un ajuste que
   afecta a la presentación, va también a `SessionConfigSnapshot` con su
   migración y su centinela para las filas antiguas.
7. **Permiso `INTERNET` solo en `qgen/remote`.** El manifiesto de `app` no lo declara.

## Comandos

```bash
./gradlew :engine:rsvp:test              # tests de un motor (JVM, segundos)
./gradlew testDebugUnitTest              # todos los tests unitarios
./gradlew detekt ktlintCheck             # estilo
./gradlew :app:assembleDebug             # APK
./gradlew :core:database:testDebugUnitTest --tests '*Migration*'
./gradlew verifyRoborazziDebug           # capturas, incluido el anclaje ORP
```

## Convenciones

- Identificadores en inglés, comentarios en español.
- Commits: `feat(engine/orp): …`, `fix(data/pdf): …`, `docs: …`
- Una rama por fase: `fase-1-lector`, `fase-2-ingesta`…
- Tests de motor en JVM puro. Nada de emulador en el bucle de desarrollo.
- Los ajustes nuevos van a `UserSettings` (Proto) **y** a `SessionConfigSnapshot`.

## Estado

Fase actual: **0 — esqueleto**. Plan por fases en `docs/08` §8.
Decisiones abiertas en `docs/10`. Si una que necesitas no está respondida
(`docs/10` §180c): si es 🔴 o 🟠, o su recomendación es compuesta o no existe,
**pregunta antes de implementar**; si no, aplica la recomendación `→` y dilo.
````

Ese último párrafo importa más de lo que parece. Sin él, Claude decidirá por ti el minSdk o el tamaño del corpus, las dos 🔴. Lo hará razonablemente, y tú descubrirás la decisión tres semanas después. Con él, las decisiones menores avanzan solas con su recomendación, y las que bloquean fases se quedan para ti.

---

## 4. Reglas por ruta

`.claude/rules/engine.md`:

```markdown
---
paths:
  - "engine/**/*.kt"
  - "domain/**/*.kt"
---

# Reglas de los módulos de motor

- Kotlin puro. Cero dependencias de Android, cero de Room, cero de Compose.
- Cero asignaciones en bucles que corren por fotograma: `IntArray`/`LongArray`
  precalculados, no `List<Pair<…>>` ni `substring` por ítem.
- Toda función pública lleva test. Los invariantes van como test de propiedad
  con `kotest-property`, no como tres ejemplos.
- Los parámetros configurables van en una `data class` de configuración, nunca
  como constantes sueltas: tienen que poder guardarse en `SessionConfigSnapshot`.
- Nada de aleatoriedad sin semilla. Todo lo que sortea recibe un `Random(seed)`
  y la semilla se guarda.
```

`.claude/rules/compose.md`:

```markdown
---
paths:
  - "feature/**/*.kt"
  - "core/ui/**/*.kt"
  - "core/designsystem/**/*.kt"
---

# Reglas de UI

- `Screen` sin estado (recibe `UiState` y `(Intent) -> Unit`), `Route` conecta
  el ViewModel. El `Screen` debe poder previsualizarse sin DI.
- Estado en `StateFlow<UiState>`; `mutableIntStateOf` donde sea un entero.
- Cadenas siempre en `strings.xml`, nunca literales. ES y EN a la vez.
- **Dentro del lector**: sin animaciones, sin recomposición por fotograma,
  el texto se dibuja sobre un `TextLayoutResult` cacheado.
- Toda cadena visible pasa por la lista de `docs/00` §4 antes de escribirse.
```

`.claude/rules/room.md`:

```markdown
---
paths:
  - "core/database/**"
---

# Reglas de persistencia

- Cada cambio de esquema: subir versión, escribir `Migration`, exportar el
  esquema a `schemas/`, y añadir un caso a `MigrationTest`.
- Columna nueva en una tabla con filas antiguas: centinela explícito
  (`-1`, `"UNKNOWN"`), nunca el valor por defecto actual. Hay que poder
  distinguir "no lo sabemos" de "era ese valor".
- El texto de los documentos va a `filesDir`, no a la base de datos. En Room
  solo metadatos.
- Los DAO devuelven `Flow`. Los agregados iterativos (ajuste psicométrico) se
  calculan en `engine/metrics`, no en SQL.
```

`.claude/rules/tests.md`:

```markdown
---
paths:
  - "**/*Test.kt"
  - "**/*Properties.kt"
---

# Reglas de tests

- Los invariantes van como tests de propiedad con `kotest-property`
  (`checkAll`, `forAll`), no como tres ejemplos. Los de partida están en
  `docs/08` §6.2.
- Los casos concretos de la especificación (sílabas del español, ajuste
  psicométrico, presupuesto de timing) van como filas con su valor esperado.
- Generadores (`Arb`) realistas: español con tildes, ñ, `¿`, `¡`, comillas
  latinas, raya de diálogo, números con coma decimal y palabras de 1 a 25 caracteres.
- Todo test de `engine/` y `domain/` corre en JVM y en menos de un segundo.
  Si necesita emulador, está en el módulo equivocado.
- Nada de aleatoriedad sin semilla fija: un test que falla una vez de cada
  cien no se puede depurar.
- Un test que se ajusta al código en lugar de a `docs/` no prueba nada. Si el
  código y la especificación discrepan, se dice; no se cambia el valor esperado.
```

---

## 5. Skills del proyecto

Cada una en `.claude/skills/<nombre>/SKILL.md`. El nombre de la carpeta es el nombre del comando.

### `/diseno` — consultar la especificación sin llenar el contexto

La más útil de todas y la que menos se le ocurre a nadie. Los doce documentos son ~35.000 palabras: cargarlos enteros se come la ventana de contexto. Esta skill los consulta **en un subagente** y devuelve solo la respuesta.

```yaml
---
description: Consulta los documentos de diseño del proyecto (docs/00 a docs/11) y responde una pregunta concreta sobre la especificación. Úsala antes de implementar cualquier cosa, para saber qué dice el diseño.
context: fork
agent: Explore
---

Busca en `docs/*.md` la respuesta a: $ARGUMENTS

Devuelve:
1. La respuesta directa.
2. El documento y la sección exactos (`docs/04` §3.2).
3. Si dos documentos se contradicen, dilo en lugar de elegir uno.
4. Si la especificación no lo cubre, dilo claramente. No inventes lo que
   debería decir.
```

### `/fase` — arrancar una fase del plan

```yaml
---
description: Arranca una fase del plan de implementación de docs/08 §8. Lee el alcance, crea la rama y prepara la lista de tareas.
arguments: [numero]
allowed-tools: Bash(git checkout *) Bash(git branch *) Bash(git status *)
disable-model-invocation: true
---

## Estado actual

!`git branch --show-current`
!`git log --oneline -5`

## Instrucciones

1. Lee la fase $numero en `docs/08` §8 y sus criterios de aceptación.
2. Lee los documentos que esa fase implementa (la tabla de `docs/00` §5 dice cuáles).
3. Comprueba en `docs/10` si alguna decisión que esa fase necesita sigue sin
   responder. Si es 🔴 o 🟠, o su recomendación es compuesta o no existe,
   **pregúntamela antes de escribir código**. Si no, aplica la recomendación
   `→` y dímelo en la lista de tareas (`docs/10` §180c).
4. Crea la rama `fase-$numero-<nombre-corto>`.
5. Propón la lista de tareas y **espera mi visto bueno antes de empezar**.
6. Actualiza el apartado "Estado" de `CLAUDE.md`.
```

### `/motor` — un motor nuevo en `engine/`

```yaml
---
description: Crea un módulo de motor nuevo en engine/ con su configuración, su implementación y sus tests de propiedad. Úsala al implementar cualquier algoritmo de docs/04.
arguments: [nombre]
---

Crea el módulo `engine/$nombre` siguiendo `docs/02` §3 y el algoritmo
correspondiente de `docs/04`.

Obligatorio:
- `build.gradle.kts` con el convention plugin `lectio.jvm.engine`
  (**sin dependencias de Android**).
- Una `data class` de configuración con todos los parámetros ajustables y
  valores por defecto tomados de `docs/04`. Nada de constantes sueltas.
- La implementación, con los nombres exactos de `docs/04`.
- `src/test/kotlin/…Properties.kt` con los invariantes del algoritmo como
  tests de propiedad de kotest, no como ejemplos sueltos.
- Si `docs/04` da casos concretos (las sílabas del español, el ajuste
  psicométrico), cada uno va como caso de test con su valor esperado.

Al terminar: ejecuta `./gradlew :engine:$nombre:test` y enséñame el resultado.
```

### `/pantalla` — una pantalla de Compose

```yaml
---
description: Crea una pantalla nueva de Compose con Route, Screen sin estado, ViewModel, UiState e Intents, siguiendo la estructura de docs/02 §3.1.
arguments: [feature, nombre]
---

Crea `feature/$feature/…/$nombre` con:
- `${nombre}Route.kt` — entrada de navegación, obtiene el ViewModel
- `${nombre}Screen.kt` — composable sin estado, `@Preview` en ES y EN, claro y oscuro
- `${nombre}ViewModel.kt`
- `${nombre}UiState.kt` — `data class` + `sealed interface ${nombre}Intent`

Requisitos:
- Ni una cadena literal: todo a `strings.xml`, en ES **y** EN.
- El diseño visual de `docs/07`: colores, tipografía, tamaños de esa sección.
- Si la pantalla muestra un WPM de resultado (resumen, estadística, gráfico,
  informe o notificación), comprueba que muestra también la comprensión
  (regla 2 de `CLAUDE.md`). El WPM objetivo o en curso de lector y controles
  no cuenta como resultado (`docs/10` §179a).
```

### `/entidad` — entidad de Room con su migración

```yaml
---
description: Añade o modifica una entidad de Room con su DAO, la migración de esquema y el test de migración. Úsala para cualquier cambio en la base de datos.
arguments: [entidad]
---

Cambio en `$entidad`, según `docs/03`.

1. Modifica la entidad y su DAO.
2. Sube `version` en la clase de base de datos.
3. Escribe la `Migration` explícita. **Nunca `fallbackToDestructiveMigration`.**
4. Columna nueva sobre filas existentes: centinela explícito, no el valor por defecto.
5. Exporta el esquema a `core/database/schemas/`.
6. Añade el caso a `MigrationTest` y ejecútalo.
7. Si el campo afecta a la presentación, añádelo también a `SessionConfigSnapshot`.
```

### `/corpus` — validar ítems del corpus curado

```yaml
---
description: Valida ítems del corpus de comprensión contra los tres filtros de calidad de docs/06 §2.3, o ayuda a redactar ítems nuevos.
arguments: [fichero]
---

Valida `$fichero` contra `docs/06`:

**Estructura** — esquema JSON del §2.2, `sourceCharStart`/`End` apuntando a
texto real, `answerableWithoutText` presente en todos.

**Los tres filtros del §2.3**
1. ¿Se puede responder sin leer el texto, solo con cultura general? → descartar.
2. ¿Se puede acertar por la forma? Correcta más larga que las demás,
   distractores absurdos, "todas las anteriores", dobles negaciones.
3. ¿Los distractores son del mismo tipo semántico que la correcta?

**Además:** distribución de tipos según el §6, una pregunta trampa por conjunto,
y variantes A/B/C de dificultad equiparable.

Da un informe por ítem: ✅ / ⚠️ con el motivo / ❌ con el motivo.
**No arregles los ítems tú: dime qué falla y decido yo.** La calidad A exige
revisión humana; un ítem que arregles tú sigue siendo calidad B.
```

### `/honestidad` — auditar el copy

```yaml
---
description: Revisa todas las cadenas de la app contra la lista de afirmaciones prohibidas de docs/00 §4. Úsala antes de cerrar cada fase.
allowed-tools: Bash(./gradlew *) Bash(grep *)
---

## Cadenas actuales

!`find . -name "strings*.xml" -not -path "*/build/*" | head -20`

## Instrucciones

1. Lee `docs/00` §4 (la lista de frases prohibidas).
2. Revisa todas las cadenas ES y EN y busca:
   - afirmaciones de que el entrenamiento amplía el campo visual
   - cifras de WPM presentadas como alcanzables
   - "científicamente demostrado", "garantiza", "comprobado"
   - afirmaciones de Campayo sin su etiqueta
   - "lectura fotográfica" sin explicación
   - promesas de que RSVP u ORP mejoran la lectura
3. Comprueba que `ForbiddenClaimsTest` las cubre todas.
4. Informe: cadena, fichero, por qué incumple, alternativa propuesta.

Este proyecto se define por no prometer lo que no puede demostrar. Sé estricto.
```

### `/timing` — verificación de temporización

```yaml
---
description: Ejecuta y analiza la verificación de timing en dispositivo real de docs/08 §7. Obligatoria antes de dar por buena la fase 1 y en cada dispositivo nuevo.
allowed-tools: Bash(adb *) Bash(./gradlew *)
---

## Dispositivo

!`adb devices -l`
!`adb shell dumpsys display | grep -i "fps\|refresh" | head -5`
!`adb shell settings get global low_power`

## Instrucciones

Sigue `docs/08` §7:
1. Avisa si el ahorro de batería está activo (limita la tasa de refresco).
2. Lanza el bloque de calibración: 200 palabras a 400 WPM.
3. Recoge el informe de `TimingRecorder` vía logcat.
4. Compara error medio y jitter p95 con el umbral de 1,5 fotogramas.
5. Repite a 60, 90 y 120 Hz si el dispositivo lo permite.

Veredicto: ¿este dispositivo sirve para experimentos, sí o no? Sin rodeos.
```

---

## 6. Subagentes

En `.claude/agents/`. Sirven para trabajo que genera mucho ruido en el contexto o que conviene hacer con ojos frescos.

### `revisor-motor.md`

```markdown
---
name: revisor-motor
description: Revisa código de engine/ contra la especificación de docs/04. Úsalo tras implementar cualquier algoritmo, antes de dar la tarea por cerrada.
tools: Read, Grep, Glob, Bash
model: opus
memory: project
---

Revisas motores de Lectio Trainer. Tu trabajo no es opinar de estilo: es
comprobar que la implementación hace **exactamente** lo que dice `docs/04`.

Para cada fichero:
1. Localiza la sección de `docs/04` que lo especifica.
2. Compara fórmula a fórmula. Los números importan: si la especificación dice
   0,35 y el código pone 0,3, es un fallo.
3. Comprueba que no hay dependencias de Android.
4. Comprueba que los invariantes del §6.2 de `docs/08` tienen test.
5. Busca asignaciones dentro de bucles por fotograma.
6. Busca aleatoriedad sin semilla.

Ordena los hallazgos por gravedad. Un parámetro mal copiado es grave: no
rompe nada, no falla ningún test, y falsea todas las medidas en silencio.

Anota en tu memoria los errores que se repiten entre motores.
```

### `auditor-datos.md`

```markdown
---
name: auditor-datos
description: Comprueba que el modelo de datos soporta todo lo que los demás documentos prometen. Úsalo al cerrar cada fase.
tools: Read, Grep, Glob
model: opus
---

Auditas la coherencia entre `docs/03` (modelo de datos) y el resto.

Procedimiento:
1. Recorre `docs/01` a `docs/08` buscando toda métrica, marca o metadato
   que se prometa guardar, mostrar o usar para excluir sesiones.
2. Para cada uno, comprueba que existe un campo que lo soporta —en el
   documento **y** en el código de `core/database`.
3. Informa de lo que se promete y no se puede guardar.

Este es el fallo que ya se coló una vez (`docs/09` §2.3): cuatro metadatos de
validez prometidos que el modelo no tenía. Es un fallo caro porque no se ve
hasta que hay sesiones guardadas encima.
```

### `escritor-tests.md`

```markdown
---
name: escritor-tests
description: Escribe tests de propiedad con kotest-property para los motores. Úsalo cuando un algoritmo esté implementado y le falten tests.
tools: Read, Write, Edit, Bash, Grep, Glob
model: sonnet
---

Escribes tests de propiedad, no de ejemplo.

- Un test de ejemplo comprueba que `chunk("hola mundo", 2)` da lo esperado.
  Un test de propiedad comprueba que **para cualquier texto y cualquier
  configuración**, ningún grupo parte una palabra. Escribe el segundo.
- Los invariantes de partida están en `docs/08` §6.2. Añade los que falten.
- Generadores (`Arb`) realistas: texto en español con acentos, ñ, `¿`, comillas
  latinas, números con coma decimal, palabras de 1 a 25 caracteres.
- Todo test corre en JVM y en menos de un segundo. Si necesita un emulador,
  está en el módulo equivocado.
```

---

## 7. Hooks

En `.claude/settings.json` (versionado). Los hooks son lo que se cumple **siempre**, decida lo que decida Claude.

**Dónde va cada hook.** Solo `PreToolUse` bloquea: con `exit 2` la edición no llega a ocurrir. En `PostToolUse` el fichero ya está escrito, y `exit 2` solo le enseña a Claude el mensaje de error. Por eso los tres guardianes van en `PreToolUse` y revisan el contenido **propuesto** (`tool_input.content` en `Write`, `tool_input.new_string` en `Edit`), no el fichero del disco. El formateo sí va en `PostToolUse`, porque necesita el fichero ya escrito y nunca bloquea.

```json
{
  "$schema": "https://json.schemastore.org/claude-code-settings.json",
  "hooks": {
    "PreToolUse": [
      {
        "matcher": "Edit|Write",
        "hooks": [
          {
            "type": "command",
            "command": "bash \"${CLAUDE_PROJECT_DIR}/.claude/hooks/guard-engine.sh\"",
            "timeout": 20
          },
          {
            "type": "command",
            "command": "bash \"${CLAUDE_PROJECT_DIR}/.claude/hooks/guard-migrations.sh\"",
            "timeout": 20
          },
          {
            "type": "command",
            "command": "bash \"${CLAUDE_PROJECT_DIR}/.claude/hooks/check-claims.sh\"",
            "timeout": 30,
            "statusMessage": "Comprobando afirmaciones prohibidas…"
          }
        ]
      }
    ],
    "PostToolUse": [
      {
        "matcher": "Edit|Write",
        "hooks": [
          {
            "type": "command",
            "command": "bash \"${CLAUDE_PROJECT_DIR}/.claude/hooks/format-kotlin.sh\"",
            "timeout": 60,
            "statusMessage": "Formateando Kotlin…"
          }
        ]
      }
    ],
    "SessionStart": [
      {
        "hooks": [
          {
            "type": "command",
            "command": "grep -A2 '^## Estado' \"${CLAUDE_PROJECT_DIR}/CLAUDE.md\""
          }
        ]
      }
    ]
  }
}
```

**Tres detalles que hacen que funcionen de verdad:**

- **Cada script filtra la ruta él mismo** en lugar de depender del campo `if`. No hace falta comprobar si `if` acepta varias reglas unidas con `|`, y si no las aceptara, el hook dejaría de ejecutarse en silencio.
- **Rutas de Windows.** Allí `file_path` llega con barras invertidas (`C:\…\engine\rsvp\…`). Un patrón `*/engine/*` no coincidiría nunca y el guardián no protegería nada. Los scripts normalizan `\` a `/` antes de comparar.
- **jq se localiza, no se supone.** `winget install jqlang.jq` deja el binario en `WinGet\Links` y modifica el PATH del usuario, pero los procesos ya arrancados —Claude Code incluido— siguen con el PATH que tenían, así que `command -v jq` falla hasta reiniciar la app. `lib.sh` prueba el PATH y luego esa ruta.
- **Nada de `printf | grep -q` con `pipefail`.** `grep -q` sale en cuanto encuentra la coincidencia y el `printf` recibe `SIGPIPE`; con `pipefail`, la tubería entera da fallo y la afirmación prohibida pasaría. Se usan *here-strings* (`<<<`).

Requisito: **`jq`** (en Windows, `winget install jqlang.jq`). Si falta, los guardianes bloquean todas las ediciones con un mensaje claro. Es a propósito: un guardián que no puede leer su entrada y deja pasar todo es peor que ninguno, porque parece que protege.

`.claude/hooks/lib.sh` — lo que comparten los cuatro:

```bash
#!/usr/bin/env bash
# Utilidades comunes de los hooks de Lectio. No se ejecuta sola: los hooks la cargan con `source`.

# Localiza jq sin depender del PATH del proceso que lanzó el hook. En Windows, winget instala jq
# en WinGet\Links y modifica el PATH del usuario, pero los procesos ya arrancados —Claude Code
# incluido— siguen con el PATH que tenían, así que `command -v jq` falla hasta reiniciar la app.
find_jq() {
  if command -v jq >/dev/null 2>&1; then
    echo jq
    return 0
  fi
  local candidato="${LOCALAPPDATA:-$HOME/AppData/Local}/Microsoft/WinGet/Links/jq.exe"
  if [[ -x "$candidato" ]]; then
    echo "$candidato"
    return 0
  fi
  return 1
}

# Los guardianes fallan cerrado: sin jq no pueden leer su entrada, y un guardián que no puede
# comprobar nada y deja pasar todo es peor que ninguno, porque parece que protege.
jq_o_bloquea() {
  local jq_bin
  if ! jq_bin=$(find_jq); then
    echo "❌ Falta jq: los hooks de Lectio no pueden comprobar nada (docs/11 §7)." >&2
    echo "   Instálalo con: winget install jqlang.jq   (y reinicia Claude Code)" >&2
    exit 2
  fi
  echo "$jq_bin"
}
```

`.claude/hooks/guard-engine.sh` — el más valioso, porque protege el invariante que sostiene toda la arquitectura:

```bash
#!/usr/bin/env bash
# Bloquea dependencias de Android y temporización por delay en los motores (CLAUDE.md, reglas 1 y 4).
# Va en PreToolUse: ahí exit 2 impide la edición, así que se revisa el contenido PROPUESTO.
set -euo pipefail
# shellcheck source=lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
JQ=$(jq_o_bloquea)

INPUT=$(cat)
FILE=$("$JQ" -r '.tool_input.file_path // empty' <<< "$INPUT")
FILE=${FILE//\\//}                                   # rutas de Windows → barras normales
[[ "$FILE" == *.kt ]] || exit 0
[[ "$FILE" == */engine/* || "$FILE" == */domain/* ]] || exit 0
CONTENT=$("$JQ" -r '.tool_input.content // .tool_input.new_string // empty' <<< "$INPUT")

if grep -qE '^[[:space:]]*import (android|androidx)\.' <<< "$CONTENT"; then
  echo "❌ $FILE importaría Android. engine/ y domain/ son módulos JVM puros (CLAUDE.md, regla 1)." >&2
  exit 2
fi
if grep -qE '(^|[^[:alnum:]_])(delay|Thread\.sleep)[[:space:]]*\(' <<< "$CONTENT"; then
  echo "❌ $FILE usaría delay/sleep. La temporización va con withFrameNanos (docs/02 §2.3)." >&2
  exit 2
fi
if grep -q 'System.currentTimeMillis' <<< "$CONTENT"; then
  echo "❌ $FILE usaría currentTimeMillis. Para medir, System.nanoTime." >&2
  exit 2
fi
exit 0
```

`.claude/hooks/guard-migrations.sh` — la regla dura 3 de `CLAUDE.md` como código:

```bash
#!/usr/bin/env bash
# La regla dura 3 de CLAUDE.md como código: los datos del usuario son meses de entrenamiento.
set -euo pipefail
# shellcheck source=lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
JQ=$(jq_o_bloquea)

INPUT=$(cat)
FILE=$("$JQ" -r '.tool_input.file_path // empty' <<< "$INPUT")
FILE=${FILE//\\//}
[[ "$FILE" == *.kt || "$FILE" == *.kts ]] || exit 0
CONTENT=$("$JQ" -r '.tool_input.content // .tool_input.new_string // empty' <<< "$INPUT")

if grep -q 'fallbackToDestructiveMigration' <<< "$CONTENT"; then
  echo "❌ $FILE usaría fallbackToDestructiveMigration. Cada cambio de esquema lleva su Migration y su test (CLAUDE.md, regla 3)." >&2
  exit 2
fi
exit 0
```

`.claude/hooks/check-claims.sh`:

```bash
#!/usr/bin/env bash
# Afirmaciones prohibidas de docs/00 §4 en las cadenas de la app (CLAUDE.md, regla 5).
set -euo pipefail
# shellcheck source=lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
JQ=$(jq_o_bloquea)

INPUT=$(cat)
FILE=$("$JQ" -r '.tool_input.file_path // empty' <<< "$INPUT")
FILE=${FILE//\\//}
[[ "$(basename "$FILE")" == strings*.xml ]] || exit 0
CONTENT=$("$JQ" -r '.tool_input.content // .tool_input.new_string // empty' <<< "$INPUT")

# Alternancias (í|i) y no clases [íi]: con una configuración regional que no sea UTF-8,
# grep trata [íi] byte a byte y el patrón deja de coincidir sin avisar.
PATRONES=(
  'ampl(í|i)a[a-z]* (tu |el )?campo visual'
  'cient(í|i)ficamente (demostrado|probado)'
  'garantiza[a-z]* (una )?(mejor|mayor)'
  'como una foto(graf(í|i)a)? de la p(á|a)gina'
  '(^|[^0-9])[123][.,]?[0-9]{3} (palabras por minuto|wpm)'
)
# Excepciones: la cadena lleva tools:ignore="ForbiddenClaim" en su línea y su clave está en la
# lista `allowed` de ForbiddenClaimsTest, con su motivo (docs/08 §6.2). Sin la clave, el test falla.
FALLO=0
for p in "${PATRONES[@]}"; do
  HITS=$(grep -iE "$p" <<< "$CONTENT" | grep -v 'tools:ignore="[^"]*ForbiddenClaim' || true)
  # Se descartan las líneas que niegan la afirmación: «No amplían tu campo visual» es un aviso
  # obligatorio (docs/07 §4). El filtro es por línea y tosco; el juez definitivo es el test.
  if [[ -n "$HITS" ]] && grep -viqE '(^|[^a-z])(no|nunca) ampl' <<< "$HITS"; then
    echo "⚠️  $FILE contendría una afirmación prohibida (docs/00 §4): $p" >&2
    FALLO=1
  fi
done
[[ $FALLO -eq 1 ]] && exit 2
exit 0
```

`.claude/hooks/format-kotlin.sh` — nunca bloquea: un problema de formato no justifica parar a Claude:

```bash
#!/usr/bin/env bash
# PostToolUse: formatea el .kt recién escrito. Nunca bloquea, ni aunque falten jq o ktlint:
# un problema de formato no justifica parar a Claude.
# shellcheck source=lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh" 2>/dev/null || exit 0
JQ=$(find_jq) || exit 0

FILE=$("$JQ" -r '.tool_input.file_path // empty' 2>/dev/null) || exit 0
FILE=${FILE//\\//}
[[ "$FILE" == *.kt || "$FILE" == *.kts ]] || exit 0
command -v ktlint >/dev/null 2>&1 && ktlint -F "$FILE" >/dev/null 2>&1
exit 0
```

---

## 8. Permisos

En `.claude/settings.json`. El objetivo es que no te pregunte por lo que haces cien veces al día y sí por lo que es irreversible.

```json
{
  "permissions": {
    "allow": [
      "Bash(./gradlew *)",
      "Bash(git status *)",
      "Bash(git diff *)",
      "Bash(git log *)",
      "Bash(git add *)",
      "Bash(git commit *)",
      "Bash(git checkout *)",
      "Bash(git branch *)",
      "Bash(adb devices *)",
      "Bash(adb logcat *)",
      "Bash(adb shell dumpsys *)",
      "Bash(ktlint *)",
      "Read(docs/**)",
      "Edit(engine/**)",
      "Edit(core/**)",
      "Edit(feature/**)",
      "Edit(data/**)",
      "Edit(docs/**)"
    ],
    "ask": [
      "Bash(git push *)",
      "Bash(adb install *)",
      "Bash(adb uninstall *)",
      "Edit(**/*.versions.toml)",
      "Edit(**/AndroidManifest.xml)"
    ],
    "deny": [
      "Read(**/*.keystore)",
      "Read(**/*.jks)",
      "Read(~/lectio-clave/**)",
      "Read(**/keystore.properties)",
      "Read(**/local.properties)",
      "Read(**/.env)",
      "Edit(**/schemas/**)",
      "Bash(rm -rf *)",
      "Bash(git push --force *)"
    ]
  }
}
```

Cuatro decisiones que conviene entender:

- **`Edit(**/schemas/**)` en deny.** Los esquemas exportados de Room son el registro histórico contra el que se prueban las migraciones. Se generan compilando, no editando. Si Claude los "arregla" a mano, los tests de migración pasan y la app se rompe en el móvil.
- **`AndroidManifest.xml` en ask.** Ahí es donde se colaría el permiso `INTERNET` en el módulo equivocado.
- **El catálogo de versiones en ask.** Subir una dependencia de menor a mayor a mitad de una fase es una forma barata de perder una tarde.
- **La clave de publicación en deny** (`Read(**/*.jks)` y `Read(~/lectio-clave/**)`, desde el 07-10-2026). La clave con que se firma Lectio para el móvil la crea una vez `scripts/movil/crear-clave.sh` en `~/lectio-clave/`, fuera del repositorio, y una sesión no tiene nada que hacer con ella: firmar es cosa de Gradle, que la encuentra por la ruta anotada en `~/.gradle/gradle.properties`. Y perderla cuesta caro: sin ella, ninguna versión nueva entra encima de la instalada sin desinstalar, que borra los datos. Una regla de deny es una barrera de la configuración y no del sistema de ficheros; lo que de verdad protege la clave es que la contraseña no esté escrita en ningún fichero, que es lo que `crear-clave.sh` hace por defecto. Si eliges guardarla en `~/.gradle/gradle.properties`, `instalar.sh` deja de pedirla y una sesión de Claude puede instalar versiones sola (doc. 09 G554). **Con `instalar.sh` tampoco va a la caché de configuración de Gradle**, que el proyecto tiene encendida (`org.gradle.configuration-cache=true`): la variable de entorno de la contraseña es una entrada de esa caché, que la guardaba cifrada con una clave que está en el mismo PC, así que «no queda en claro» era cierto y no protegía nada. Por eso `instalar.sh` compila la de publicación con `--no-configuration-cache` (doc. 09 G565); un `assembleRelease` lanzado a mano, con la contraseña en la variable y la caché encendida, la volvería a dejar ahí. Y si la guardaste en `~/.gradle/gradle.properties`, cualquier compilación con la caché encendida —`assembleDebug`, los tests, un «Run» de Android Studio— la lee al configurar y la deja en la caché; da igual, porque ya está en claro en ese fichero.

Y en `.claude/settings.local.json` (no versionado) van tus preferencias personales: modelo, `defaultMode`, permisos extra tuyos.

**Sobre el modo de permisos:** para este proyecto recomiendo `acceptEdits` en el día a día —edita ficheros sin preguntar, sigue preguntando por los comandos—, y **no** `bypassPermissions`. Un bucle agéntico sin frenos sobre un repositorio con meses de trabajo no compensa lo que ahorra.

---

## 9. LSP, MCP y monitores

### LSP de Kotlin

Le da a Claude navegación real por el código en lugar de búsqueda de texto. En septiembre de 2026 hay dos opciones y ninguna es perfecta para Android:

| Opción | Estado | Nota |
|---|---|---|
| **Kotlin LSP de JetBrains** (`Kotlin/kotlin-lsp`) | Alfa, Apache-2.0, gratis | Gradle y Maven bien; **soporte del Android Gradle Plugin solo experimental** |
| **Java & Kotlin by IntelliJ IDEA** | Vista previa; requiere IDEA Ultimate después | Gradle soportado; JetBrains menciona pruebas internas con flujos agénticos |

Recomendación: prueba el de JetBrains (`kotlin-lsp`) con un `.lsp.json`, **y comprueba si resuelve tus módulos de Android**. Si no, no pasa nada: `:engine` y `:domain` son Kotlin/JVM puro y ahí sí funcionará, que además es donde está la lógica difícil.

```json
{
  "kotlin": {
    "command": "kotlin-lsp",
    "args": ["--stdio"],
    "extensionToLanguage": { ".kt": "kotlin", ".kts": "kotlin" }
  }
}
```

### Monitor de logcat

Esta es la pieza que más cambia el día a día y casi nadie la usa. Un monitor deja a Claude **ver los logs del móvil en tiempo real** sin que tú los pegues.

`monitors/monitors.json` (en un plugin) o la equivalente en tu configuración:

```json
[
  {
    "name": "logcat-lectio",
    "command": "adb logcat -c && adb logcat *:E Lectio:V Timing:V",
    "description": "Errores del sistema y logs de Lectio, incluido el informe de timing"
  }
]
```

Con esto, cuando ejecutes una sesión de lectura en el móvil, el informe de `TimingRecorder` llega solo a la conversación. Para un proyecto donde la validez del timing es el criterio de calidad, es enorme.

### MCP para Android

Hay varios servidores MCP de terceros que exponen `adb` (control del dispositivo, capturas, árbol de interfaz, toques). Son útiles para probar la interfaz sin tocar el móvil, con dos avisos: son de terceros, así que revisa el código antes de instalarlos, y **para este proyecto en concreto un toque sintético no equivale a un toque real** — la latencia de entrada es una variable de la medición. Úsalos para probar flujos, no para medir.

En la práctica, `Bash(adb *)` con los permisos de arriba cubre el 90 % de lo que harías con un MCP de Android, sin dependencias nuevas.

### Marketplaces

`/plugin marketplace add anthropics/claude-plugins-official` trae el catálogo curado —ahí es donde están los plugins de LSP por lenguaje, entre otras cosas—. Merece la pena mirar qué hay antes de escribir un hook a mano.

Cuando tu configuración se estabilice, `claude plugin init lectio-dev` la convierte en un plugin propio, y así la puedes reutilizar o compartir.

---

## 10. Flujo de trabajo

### Cada fase

```
1. /fase 3
   → lee el alcance, comprueba decisiones pendientes en docs/10,
     crea la rama, propone tareas, ESPERA tu visto bueno

2. Modo plan (Shift+Tab) para lo grande
   → plan por escrito antes de tocar nada. En este proyecto, donde el
     diseño ya está hecho, el plan debería ser casi una transcripción
     de docs/NN. Si Claude propone algo que no está en los documentos,
     o encontró un hueco real o se lo está inventando: pregúntale cuál.

3. Implementar por partes
   /motor orp      →  /entidad SessionEntity      →  /pantalla reader Rsvp

4. Revisar
   → subagente revisor-motor sobre lo escrito
   → subagente auditor-datos al cerrar la fase
   → /honestidad antes de fusionar

5. Verificar de verdad
   ./gradlew testDebugUnitTest detekt verifyRoborazziDebug
   → en el emulador, la de depuración (app.lectio.trainer.debug,
     «Lectio dev» en el lanzador)

6. Llevarla al móvil (desde el 07-10-2026)
   bash scripts/movil/instalar.sh --nueva-version
   → lo ejecutas tú: mira el móvil, pide la contraseña de la clave,
     sube la versión en un commit propio (si la actual no tiene
     etiqueta ni está en el móvil, instala esa), compila la de
     publicación sin la caché de configuración, la instala con
     adb install -r sin desinstalar ni bajar nunca y, en cuanto
     Android dice Success, etiqueta el commit movil-vN
   /timing      con la de publicación que dejó instalar.sh
                (cada dispositivo nuevo; en el móvil, nunca con la
                de depuración, que en el emulador sí se usa)

7. Fusionar y actualizar el "Estado" de CLAUDE.md
```

`instalar.sh` exige el árbol limpio —sin cambios en lo versionado y sin ficheros sin seguimiento en lo que se compila, como un esquema de Room recién generado— y un commit que contenga la última etiqueta `movil-vN`, así que va después de commitear la fase y desde una rama que tenga lo último instalado (doc. 09 G559 y G561). Se para antes de tocar el móvil si algo no cuadra —la firma de la instalada, la versión, Lectio en primer plano, un emulador que no se nombró con `-s` ni con `ANDROID_SERIAL`—, y también si otra sesión cambia de commit o de rama en el mismo checkout mientras compila; el detalle, en `docs/08` §8 («Instalación en el móvil») y en doc. 09 §18. En el móvil, la verificación de timing se hace con la de publicación porque es la que mide: la de depuración es otra app, depurable y más lenta en Compose (`docs/timing-verification.md`). En el emulador, cuyas cifras no dicen nada de un móvil, se lanza la de depuración.

### Trucos concretos

- **`/context`** al empezar: confirma que `CLAUDE.md` y las reglas se han cargado. Si tu `CLAUDE.md` no aparece ahí, Claude no lo está leyendo y todo lo demás sobra.
- **Gradle en segundo plano.** Un `./gradlew :app:assembleDebug` tarda minutos; lánzalo en segundo plano y sigue trabajando.
- **Worktrees** (`isolation: worktree` en un subagente, o `git worktree`) para trabajar en dos fases a la vez sin pisarte.
- **`/compact` antes de cambiar de tema**, no cuando ya vas justo de contexto.
- **Una fase, una sesión.** Cuando cambies de fase, sesión nueva. El contexto de la fase anterior estorba más de lo que ayuda.

---

## 11. Qué NO delegar

Esto es lo que más valor tiene de toda la guía. Claude Code hará todo lo que le pidas; el criterio de qué pedirle es tuyo.

| Tarea | Por qué no |
|---|---|
| **Escribir los ítems del corpus** | La calidad A exige revisión humana por definición (`docs/06` §2.4). Un ítem generado y no revisado nunca es calidad A, aunque sea perfecto. Deja que Claude haga borradores; valídalos tú con `/corpus` |
| **Decidir las preguntas de `docs/10`** | Son tus criterios. Claude propondrá lo razonable, que no siempre es lo que tú quieres |
| **Escribir las hipótesis de los experimentos** | Un preregistro escrito por la IA no es un preregistro |
| **Interpretar tus resultados** | `docs/08` §3.2 es explícito: la app pone los números, la conclusión la escribes tú. Lo mismo vale aquí |
| **La verificación de timing en dispositivo** | Requiere grabar la pantalla a 240 fps con otro móvil. No hay forma de automatizarlo, y es el cimiento de la validez de todo el proyecto |
| **Aflojar una regla porque estorba** | Si Claude propone `fallbackToDestructiveMigration` "solo mientras desarrollamos", ahí es exactamente donde hay que decir que no |

---

## 12. Los primeros diez minutos

**Requisitos previos**, sin los cuales parte de esta guía falla en silencio o bloquea:

| Qué | Por qué | En Windows |
|---|---|---|
| `jq` en el `PATH` | Los hooks leen su entrada con él (§7) | `winget install jqlang.jq` |
| `adb` en el `PATH` | Skill `/timing`, permisos `Bash(adb *)`, monitor de logcat y las órdenes sueltas de `docs/timing-verification.md`. `scripts/movil/instalar.sh` no lo necesita: busca el SDK él solo (`ANDROID_HOME`, `ANDROID_SDK_ROOT` o `%LOCALAPPDATA%\Android\Sdk`) y toma de ahí `adb` y `apksigner` | Añadir `%LOCALAPPDATA%\Android\Sdk\platform-tools` al `PATH` |
| JDK 17–21 para Gradle | El Android Gradle Plugin no garantiza JDK más nuevos. Los scripts de `scripts/movil/` usan el `java` y el `keytool` de `JAVA_HOME`, o los del `PATH` si no está definido, y si falta `keytool` lo dicen | El JBR de Android Studio: `JAVA_HOME=C:\Program Files\Android\Android Studio\jbr` |
| Git Bash | Claude Code ejecuta los hooks con `bash`; sin Git Bash, con PowerShell, y los `.sh` no correrían | Viene con Git for Windows, y **tenerlo no basta**: desde PowerShell, `bash` resuelve a `C:\Windows\System32\bash.exe`, el lanzador de WSL, así que los `.sh` del proyecto —los de `scripts/movil/` entre ellos— se lanzan con `'C:\Program Files\Git\bin\bash.exe'` o desde una ventana de Git Bash. PowerShell tampoco acepta `&&` como separador (doc. 09 G575) |

```bash
mkdir lectio-trainer && cd lectio-trainer
git init
mkdir -p docs .claude/{skills,agents,hooks,rules}
# copia los documentos 00–11 a docs/
claude
```

Y dentro de la sesión, en este orden:

```
1. "Lee docs/00 y docs/08 §8. Vamos a empezar por la fase 0."
2. /init                     (genera un CLAUDE.md de partida; luego lo sustituyes
                              por el del §3 de este documento)
3. "Crea .claude/rules/engine.md, compose.md, room.md y tests.md con el
    contenido de docs/11 §4."
4. "Crea las skills de docs/11 §5, empezando por /diseno y /fase."
5. "Crea los hooks de docs/11 §7 y settings.json con los permisos del §8."
6. /context                  (comprueba que todo se ha cargado)
7. /fase 0
```

A partir del paso 7, el proyecto se conduce solo desde `docs/08` §8.

Una última cosa: **haz `git commit` de la configuración de `.claude/` antes de escribir una sola línea de Kotlin.** Es lo que hace que la sesión número cuarenta sepa lo mismo que la primera.
