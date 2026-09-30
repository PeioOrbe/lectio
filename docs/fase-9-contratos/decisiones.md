# Fase 9 — Decisiones del integrador (30-09-2026)

Documento **temporal**, como el de la fase 6: fija lo que comparten las tareas mientras se escriben y
se reparte en `docs/00`–`docs/10` al cerrar la fase, en la tarea DOCS. Después se borra la carpeta.

**Orden de autoridad** cuando dos textos no coinciden: este fichero manda sobre `critica.md`, y
`critica.md` (sus «arreglos» y su plan de oleadas) manda sobre los tres contratos de área
(`lectura.md` = área 1, `resumenes.md` = área 2, `cuestionario.md` = área 3). Los identificadores de
tarea son los de la crítica: `A1-T2a` es la tarea `T2a` de `lectura.md`, `A2-T7` la `T7` de
`resumenes.md`, `A3-T4` la `T4` de `cuestionario.md`; `APP-DI`, `APP-NAV`, `EXPORT`, `FICHA` y `DOCS`
son tareas fusionadas que solo existen en la crítica.

## Se aceptan todos los arreglos de la crítica (1–24)

Con estas precisiones:

1. **`session.sittingId`** (arreglo 17): **sí**, en la v11. `TEXT` nulo; nulo en lo que no se leyó
   encadenado, y en las filas de la v10 es el hecho («no hubo tanda»), no un valor por defecto. Lo
   escribe `FreeSession` una vez por tanda (A1-T5a), lo llevan los traductores (A1-T2b) y lo cuenta
   `TransferSchedule.trainingSessionsIn` con `distinctBy { it.sittingId ?: it.id }` (A1-T3c, que
   **existe**). Va también a `session_step`, que es su espejo, y al CSV como `sitting_id`, al final.
2. **Volcados de la v10** (H14): **se aceptan** con una subida explícita —`pageMap = 'UNKNOWN'` en
   los PDF y null en el resto, `continuedToEnd = false`, `sittingId = null`, tablas nuevas vacías— y
   su test en EXPORT. Cualquier otra versión se sigue rechazando con `WrongSchema`.
3. **La racha de fatiga** que pone a cero cada trozo encadenado: no se toca el motor; lo escribe DOCS.

## Respuestas a las preguntas abiertas de los contratos

- **Un trozo que nunca se leyó entero bloquea su capítulo** y con él el libro: se aplica la regla
  literal. La ficha y el cuestionario dicen qué trozo falta; lo leído se puede preguntar igual.
- **Al encender la función no se envían los libros leídos antes y no tocados después**: solo los que
  se leen desde `remoteLlmAcceptedAt` (`enqueueTouchedSince`), con su relleno. No hay botón
  «Preparar preguntas» en esta fase.
- **Un servidor que tarda más de 180 s** es fallo de transporte: no gasta intento y se reintenta con
  backoff. Así queda.
- **Texto en inglés**: prompt en español con «escribe en inglés». Basta.
- **La sección «Avanzado / experimental» de Ajustes** es de A2-T12 (arreglo 3).
- **La puerta de la presentación** la sostienen las pantallas que presentan, desde
  `PresentationWindowEffects` (arreglo 2): lector y su calibración, modo 1, ejercicios y
  calentamiento. El cuestionario inmediato no presenta y no la toma.
- **`book_quizzes.csv` y `book_quiz_items.csv`** van al paquete de investigación y al volcado.
- **El cuestionario del libro no pide la seguridad** (desviación deliberada de `docs/10` §79b): no es
  una medida y la seguridad sirve para filtrar el azar en las medidas. DOCS lo escribe.
- **Dirección por defecto vacía.** Nada de `10.0.2.2` por defecto: solo sirve en el emulador.
- **Sin botón «de corrido» en el modo 5** en esta fase.
- **Marcar las sesiones encadenadas para el análisis de fatiga**: ya lo hace `sittingId`.

## Reglas para quien implementa

- **No ejecutes Gradle** (`./gradlew`, `gradlew.bat`) ni `--stop`: compila quien integra, y dos
  Gradle sobre el mismo árbol se pisan. **No hagas commits.**
- **Toca solo los ficheros de tu tarea** (la lista de la crítica). Si necesitas un cambio en otro,
  no lo hagas: dilo en tu respuesta con el fichero y el cambio exacto.
- Identificadores en inglés; KDoc y comentarios en español, con la densidad del código de alrededor.
- **Nunca escribas secuencias `\uXXXX`** con Write o Edit: llegan como el carácter invisible. Si
  hace falta un carácter especial, escríbelo literal si se ve, o constrúyelo (`Char(0x2009)`).
- Los tests se ajustan a `docs/` y a estos contratos, no al código (`.claude/rules/tests.md`).
- Si el contrato cita una línea que no existe, busca por el nombre de la función.
