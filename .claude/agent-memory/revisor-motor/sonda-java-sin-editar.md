---
name: sonda-java-sin-editar
description: Cómo ejecutar casos concretos contra un motor compilado sin tocar el repo (revisión de solo lectura), y cómo buscar asignaciones en el bytecode
metadata:
  type: reference
---

Como revisor no se editan ficheros del repo, pero se pueden probar entradas concretas:
compilar un `Probe.java` en el scratchpad contra
`engine/<motor>/build/classes/kotlin/main` (varios motores separados por `;`, rutas con
`cygpath -w`) más el `kotlin-stdlib-2.4.20.jar` de
`~/.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/`, con el `javac`/`java`
de `/c/Program Files/Android/Android Studio1/jbr/bin` (`-encoding UTF-8`,
`-Dstdout.encoding=UTF-8`). Los `object` de Kotlin se usan como `X.INSTANCE`, los companion como
`X.Companion.f(...)`; un parámetro `(Int) -> T?` se pasa como lambda Java `x -> null`; las data
class con todos los parámetros por defecto tienen constructor sin argumentos. Antes,
`./gradlew :engine:<motor>:test` para que existan las clases.

Asignaciones en el bucle de fotograma: `javap -c -p Clase.class` y buscar `new`/`valueOf` dentro
del método (un `?.f() ?: -1` con Int no encajó en Kotlin 2.4.20).

Los escapes `\uXXXX` se estropean al pasar por Write/sed: usar `(char) 0x2009` en el Java.

Data class con muchos parámetros por defecto (`UserPreferences`, `AdaptiveConfig`): por reflexión,
el constructor sintético cuyo último parámetro es `DefaultConstructorMarker`, con la máscara a −1
salvo los bits de los índices que se fijan (orden de campos = `getDeclaredFields` no estáticos).
El simulador entero corre con `java -cp` sobre `tools/simulator` + `engine/adaptive` +
`engine/metrics` + `core/model` + stdlib + `kotlinx-serialization-core-jvm`, `MainKt --csv f`.

En un worktree (`.claude/worktrees/<id>`) las clases están en su propio `build/`; `javac`/`javap`
no están en el PATH de Git Bash: usar la ruta de la jbr. `:engine:drills` necesita además
`engine/scheduling`, `core/model` y `kotlinx-serialization-json-jvm-1.11.0` (y core) en el classpath;
`DrillConfig.Companion.defaultFor(tipo, nivel, geometría)` y `new DrillPass(cfg, semilla, pool, frameNanos)`.

Una pasada entera en Java, sin las clases de test: `DrillTrial t = pass.nextTrial()`,
`TrialRun r = t.newRun()`, `long now = 5_000_000_000L; while (r.onFrame(now) >= 0) now += FRAME;`,
`pass.submit(t, r.evaluate(), respuesta, 600L)`. El observador simulado se escribe en Java con
`t.getAnswer().getGuessRate()` y `t.getParameterValue()`. `new FieldGeometry(pxPerMm, cm, anchoPx,
margenPx, anchoCarácterPx, FieldGeometry.DEFAULT_FIXATION_FRACTION)`. Medido así (300 pasadas,
campo visual, nivel 1): la tasa de la escalera sale **0,829** y no 0,80, y el acierto de la pasada
0,685 con la izquierda al azar, 0,852 con un observador simétrico.

**How to apply:** para construir el caso "entrada → salida errónea" de cada hallazgo.
Relacionado: [[patrones-errores-motores]].
