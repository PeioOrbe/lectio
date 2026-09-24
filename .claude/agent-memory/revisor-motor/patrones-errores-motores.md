---
name: patrones-errores-motores
description: Errores que se repiten al revisar los :engine:* de Lectio contra docs/04 y docs/08 §6.2; lista de comprobación para el siguiente motor
metadata:
  type: project
---

Patrones vistos en revisiones de motores. Primera: `engine/tokenizer` (18-09-2026). Segunda: `rsvp`,
`orp`, `scheduling`, `difficulty` (18-09-2026, rama fase-1-lector). Tercera: `engine/adaptive`
(21-09-2026, fase 5). Cuarta: `recencyHalfLife` y `:tools:simulator` (21-09-2026, fase 5). Séptima:
`engine/drills` (23-09-2026, fase 6; §8.1 lo escribió quien implementó, así que la especificación
«de verdad» es §6.1, §8 tabla, docs/07 §4–5, docs/10 §115–121 y fase-6-diseno §6). Novena: la regla
de parada de niveles leída en la tasa de la escalera (24-09-2026, fase 6). Las
constantes de docs/04 estaban bien copiadas en todos los lotes; los fallos estaban alrededor
(otra vez en drills: estadística de la censura, semillas, regla de niveles).

1. **Heurísticas añadidas que no están en docs/04.** El código "mejora" la regla (tokenizador:
   abreviaturas; ORP: el ancla se calcula sin los signos finales, no solo sin los de apertura de
   §45b). Buscarlas siempre y pedir que pasen a `docs/` como los huecos G*.
2. **Propiedades casi tautológicas (SE REPITE en los dos lotes).** El test mide contra el recuento
   del propio motor: `TimingProperties` divide por `plan.items.wordCount()`, que es el mismo número
   que usa la renormalización como objetivo, en vez de `SpanishText.sample().words`. Lo mismo en
   `DifficultyTest` y en "instantes a ≤ ½ fotograma" (compara el planificador consigo mismo).
   Preguntar siempre: ¿contra qué verdad del generador se compara?
3. **Generador sin casos adversos (SE REPITE).** `SpanishText` (testFixtures del tokenizador,
   compartido) hace frases de 4 a 28 palabras: nunca diálogo corto (`—Sí.`), así que el régimen
   sin renormalización exacta de G2 (tope = 1000·palabras/ítems WPM) no aparece en las propiedades;
   tampoco textos con muchas cifras.
4. **La especificación también falla.** docs/04 §1.1 (ui/iu con tilde); docs/04 §5.2–5.3: con solo
   cinco conectores la escala de subordinación (6 por 100) no se alcanza nunca; cifras con 0 sílabas
   que cuentan como palabra en INFLESZ (docs/04 §1 dice `syllables` solo en WORD). Se reporta como
   defecto del documento.
5. **Estadística que no hace lo que dice su comentario.** p95 "por rango más cercano" calculado con
   `floor(0,95·n) − 1` en vez de `ceil(0,95·n) − 1`: un rango por debajo, marca válidos bloques
   que no lo son. Comprobar cada percentil/mediana con n no múltiplo de 20.
6. **Estado que no se reinicia al abrir tramo (G1).** Objetos con estado por bloque (`TimingRecorder`)
   dimensionados o cerrados pensando en un solo tramo desde el ítem 0: `endNanos` rancio tras
   `finish` + retroceso → duraciones negativas; tamaño `itemCount` del tramo en vez del texto →
   índice fuera de rango. Probar siempre: terminar, retroceder, cortar; y bloque con `firstItem > 0`.
7. **Consecuencias de una decisión con números mal estimados.** "Sin solución exacta a más de ~850
   WPM" era falso para diálogo (tope 500–667). Calcular el umbral con la fórmula, no aceptarlo.
8. **Un paso posterior deshace la regla anterior (NUEVO, adaptive).** El redondeo al `wpmStep` se
   aplica después de la regla «mantener» de docs/04 §6.3 y mueve el objetivo medio paso (410 → 400,
   420 → 425) aunque el motivo siga siendo RULE_HOLD. Comprobar siempre la rama «no cambiar»
   de una regla contra la salida final, no contra la propuesta intermedia.
9. **Literal al fragmento de código de docs/, contrario a la prosa que lo rodea (NUEVO, adaptive).**
   El fragmento de §6.3 no reinicia `consecutiveHighComprehension` tras subir, así que con seis
   sesiones ≥ 90 % el objetivo sube seis veces (400 → 500) en vez de dos. Cuando el documento trae
   código, leer también el párrafo y la pantalla que lo explica (docs/07 §7.4).
10. **Un parámetro que el snapshot ya congela leído de la configuración del motor (NUEVO,
   adaptive).** `optionCount` sale de `AdaptiveConfig` y no de `SessionConfigSnapshot`, que lo
   congela justo para que la corrección por azar se repita (docs/03 §2.3, docs/04 §6.3). Hoy es
   inerte porque los dos valen 4. Buscar cada valor que el motor lee de su config teniendo el
   snapshot delante.
11. **Lo que sí funcionó (repetir).** Reproducir los goldens del documento como filas con ±
   (docs/04 §6.2: A 0,927 · w50 466 · s 25,2 · 420 WPM) y probar la convergencia con un lector
   simulado de curva conocida y semilla fija, midiendo la tasa real: eso no es tautológico y
   distingue el motor de sí mismo.

12. **El porcentaje del documento aplicado a la magnitud equivocada (NUEVO, simulador).** «Deriva
   verdadera del +15 %» (docs/04 §6.5) implementada como `w50 × 1,15`, cuando lo que se sigue y se
   compara es la **velocidad sostenible**: como `sostenible = w50 + s·ln(A/t − 1)`, sumar el 15 %
   de `w50` mueve la sostenible un +17 % a +24 % según el lector. El número está bien copiado y la
   magnitud no. Comprobar siempre a qué serie se refiere el porcentaje de un criterio.
13. **Operacionalizar un criterio y perder su plazo (NUEVO, simulador).** «Converge a menos del 8 %
   en ≤ 25 sesiones» se midió como error medio de las sesiones 25–50: el 8 % se conserva y el
   plazo desaparece (una realización mala hasta la 30 y buena después pasa). Cuando el documento
   da umbral **y** plazo, mirar que el código compruebe los dos.
14. **Una cota teórica presentada como universal cuando depende del diseño (NUEVO, simulador).** La
   cota de Cramér-Rao se calculó con todos los ítems leídos **en el cruce**, que es donde lee el
   lazo, y se citó como «ningún estimador lo consigue». Leyendo en `w50` la información por ítem es
   ~2,5 veces mayor. Si una cota se usa para pedir que se afloje un criterio, comprobar sobre qué
   diseño se calculó. **SE REPITE (detector de cambio, 2c):** la cota de Lorden (asintótica) se
   citó como «para cualquier detector» con la KL de leer a la sostenible; con todas las lecturas al
   115 % el estrecho da 1,0 nats/sesión y ln(100)/1,0 = 4,6 < 6. Además Lorden acota el retraso de
   *detección*, no el de entrar en una banda del ±8 % (el (c) real), que se cumple a veces con 0.
15. **Tests verdes borrados al mover un criterio de módulo (NUEVO, simulador).** Al llevar los
   criterios de `ClosedLoopTest` a `:tools:simulator` con lectores nuevos, dos aserciones que
   pasaban desaparecieron y sus sucesoras quedaron `enabled = false`. Al revisar un movimiento de
   tests, listar qué se afirmaba antes y dónde se afirma ahora.
16. **El simulador honra una salida del motor que el dominio ignora (NUEVO, exploración por
   racha).** `ClosedLoop` lee `adjustment.probeNext`; `:domain` (`AdaptiveQueries`) solo lanza el
   sondeo si además `state.probeDue` lo dice. La rejilla mide así un comportamiento que la app no
   tendría. Comprobar siempre cómo consume el dominio cada campo nuevo del `Adjustment`.
17. **Huella «bit a bit» comprimida (NUEVO).** La huella de regresión guardaba el motivo por su
   primera letra: CURVE/CURVE_CAPPED/CURVE_EXPLORE → «C». Leer qué codifica una huella antes de
   aceptar que prueba identidad.
   Lote 5 (exploración por racha, 21-09-2026): lógica bien, refactor sin cambio de flujo; los
   fallos, otra vez alrededor (docs sin actualizar, integración con el dominio).

**Why:** el usuario pidió anotar lo que se repite entre motores; un parámetro o regla desviada
no rompe tests y falsea medidas.
**How to apply:** al revisar `chunking`, `adaptive`, `metrics`…, comprobar estos puntos además de
fórmulas y constantes; en especial 2 y 3, que ya salieron dos veces. Ver [[sonda-java-sin-editar]].

19. **Un caso límite protegido en una rama y no en su gemela (NUEVO, cierre fase 5, 23-09-2026).**
   `TargetBounds.bound` maneja `maxWpm` del snapshot < `minTargetWpm` de hoy (G22: el dominio pasa
   el `minWpm` de hoy y el snapshot congela el `maxWpm` de entonces); `probeWpm` hace
   `coerceIn(minTargetWpm, maxWpm)` sin la guarda y lanza. Cuando el código documenta una
   contradicción entre límites, buscar **todos** los `coerceIn` con esos dos límites.
20. **Texto de veredicto que caduca con una decisión del usuario (NUEVO).** `Report.kt` seguía
   imprimiendo «el algoritmo no entra en la app» tras decidirse que entra (docs/10 §159). Tras una
   decisión que cambia el estado de un criterio, grep de las frases que lo afirmaban.
   Lote 6 (cierre fase 5): constantes, orden de operaciones, cotas y tabla de §6.5 reproducidos
   exactos (se corrió el simulador desde build/classes: mismas cifras); los fallos, otra vez alrededor.

21. **Clasificar con una tasa puntual igual al objetivo y n diminuto (NUEVO, drills, 23-09-2026).**
   La censura «≥ tope/≤ suelo» de `DrillStaircase` exige ≥5 ensayos en la casilla extrema con tasa
   ≥ 0,80 y **sustituye** a la media de reversiones: con el umbral a 1 casilla del extremo, 17–29 %
   de pasadas mal censuradas (sonda Java, 2.000 pasadas). Los tests ponían el umbral «lejos de los
   extremos». Probar siempre un observador a 1–2 casillas de cada extremo y medir la tasa de error.
22. **Semilla por ensayo `semillaPasada + índice` (NUEVO, drills).** Pasadas p y p+1 dan los mismos
   estímulos desplazados uno (24 de 24). El test «otra semilla, otros estímulos» compara listas
   enteras y no lo ve. Buscar derivaciones aditivas de semillas; pedir mezclar la de la pasada antes.
23. **Regla de progreso que exige tocar un límite elegido «holgado» (NUEVO, drills).** Subir de
   nivel = umbral censurado en el extremo difícil, con extremos de 1 fotograma, 12 cifras…: con las
   curvas del propio simulador, P(extremo) ≈ azar en 7 de 8 ejercicios. Cruzar la regla con los
   límites por defecto y con el observador simulado, no solo con filas sintéticas.

24. **Dos fuentes para la misma magnitud (NUEVO, D2 fase 6, 23-09-2026).** La observación de un
   paso solo usa la comprensión **guardada** en el paso; la del par la **recalcula** de las respuestas
   inmediatas. Un escritor posterior (la retención que completa el paso de lectura) puede pisar la
   guardada y solo una de las dos ramas lo nota. Buscar ramas que lean lo mismo de sitios distintos.
25. **Patrón 10 SE REPITE en el dominio.** El snapshot congela `questionTypeWeights` (docs/06 §6: «se
   guardan por sesión») y `ScoreAnswers` y la comprensión conjunta del par usan los pesos por defecto.
26. **Sub-medidas con pocos ítems que se cuelan en un máximo mostrado (NUEVO).** El par son 3+3 ítems
   (§3.4: un % de tres ítems finge resolución) y el adaptativo lo junta, pero `recordMaxima` toma el
   mejor paso suelto → «mejor comprensión 100 %» del perfil con 3 ítems.
   Lote 8 (D2, adaptativo por pasos): lógica de buckets, racha, par, historial y reconstrucción
   conformes; otra vez los fallos alrededor (KDoc del motor caducado, patrón 20).

27. **Se actualiza el documento temporal de la fase y no el durable (NUEVO, 24-09-2026).** Un cambio de
   esquema tocó `docs/fase-6-diseno.md` §2.1 (temporal, se reparte al cerrar la fase) y `docs/04`,
   pero dejó `docs/03` §2 con la `data class` de la entidad sin las columnas nuevas y la prosa
   diciendo «los **tres** recuentos» cuando ya son cinco. Al revisar un cambio de columnas: grep del
   nombre de la tabla en `docs/03` **además** del documento de la fase.
28. **Un `null` de P1 metido en una ventana deslizante tapa el veredicto (NUEVO).** Al volver nulable
   una tasa («sin medir no es un cero»), la pasada sin medida sigue ocupando una de las dos casillas
   de `takeLast(2)` y con `all { rate != null && rate < corte }` **cancela** una parada que las dos
   anteriores ya habían establecido. Lo coherente es excluirla de la lista, como a las que no
   cuentan. Buscar siempre: ¿la magnitud nueva puede ser null? ¿entra en algún `takeLast`/`all`?
29. **Comprobar el número con el motor antes de llamarlo mal copiado (SE CONFIRMA, lo contrario del 12).**
   «El acierto de la pasada del campo visual ronda el 0,69» parecía no cerrar (0,75·0,80 + 0,25·0,25
   = 0,66), pero la sonda da 0,685: la tasa **empírica** de la escalera no es su objetivo del 0,80
   sino 0,829, porque la pasada arranca en el extremo fácil. Una tasa objetivo no es la tasa medida
   de la pasada entera. Los premisas conjeturales alrededor (aquí, que la izquierda se acierte cerca
   del azar) sí faltaban marcar 🟦: el `Observer` de los tests ignora `trial.side`, así que ninguna
   simulación del repo reproduce ese régimen.

18. **Métrica de retraso de detección contaminada por falsas alarmas (NUEVO, 2c).** «Primera
   alarma hacia arriba tras el escalón» cuenta también las falsas: con 8 arranques/100 sesiones,
   el techo bajo «detecta» en 93 cuando la cota de información pide >200. Restar o comparar con la
   tasa del estable antes de leerla como detección.
