# Turbo-Speed Reader frente a Lectio

Análisis del programa de Ramón Campayo instalado en
`C:\Program Files (x86)\Ramón Campayo\Turbo-Speed Reader` (21-10-2026), para comprobar qué métodos
suyos usa Lectio y cuáles no.

**Cómo se ha hecho.** Con el flujo de la skill `dotnet-reverse` de
[agentic-awesome-skills](https://github.com/sickn33/agentic-awesome-skills): identificar el binario
(.NET Framework 3.5, WinForms, sin ofuscar), descompilarlo con `ilspycmd` 11.1 y leer la lógica; y
volcar en solo lectura su base de datos `EntrenadorLR.dat`, que es un Access (Jet 4.0) con el catálogo
de ejercicios, la tabla de niveles y las preguntas de los tests. Nada de esto se ha copiado al
repositorio; lo de abajo son descripciones y parámetros.

**Lo que hay, en una frase.** Un entrenador de escritorio de 2009 con 22 ejercicios en cinco
familias, 9 niveles por ejercicio con parámetros fijos en una tabla, cuatro tests de comprensión
sobre textos **del libro en papel** cronometrados con un reloj en pantalla, y un metrónomo audible.
No hay adaptativo, no hay criterio para subir de nivel y los ejercicios de lectura no miden
comprensión.

---

## 1. Los ejercicios de Turbo-Speed Reader y su equivalente en Lectio

Leyenda: ✅ Lectio lo tiene con el mismo mecanismo · 🟡 lo tiene con otro mecanismo o en parte ·
❌ no lo tiene.

### 1.1 EL — Entrenamiento de lectura

| TSR | Qué hace | Niveles 1 → 9 | Lectio | |
|---|---|---|---|---|
| **EL1** Número formado | Dos cifras, una a cada lado, 500 ms y 10 ms en blanco, 40 veces. **No se responde nada.** | Separación 250 → 450 px | Campo visual, nivel B (dos palabras a la misma excentricidad), con punto, máscara, pregunta y escalera; asimétrico a la derecha | 🟡 |
| **EL2** Sílaba formada | Igual con consonante + vocal, para leer la sílaba | Igual que EL1 | El flash de letras excluye las vocales **a propósito**, para que no se formen sílabas | ❌ (contrario por diseño) |
| **EL3 / EL4** Lectura en línea | Un renglón de 2 o 3 palabras cada vez, al ritmo del metrónomo | 90 → 210 golpes/min (×2 o ×3 palabras) | Modo 4, grupos de 2–6 palabras; WPM del adaptativo | ✅ |
| **EL5 / EL6** Lectura en columna | Página de 20 renglones de 2 o 3 palabras, clic por renglón; en manual, velocidad por página | 90 → 210 golpes/min | Columnas (palabras sueltas, escalera en ms por salto) y texto continuo en dos columnas (modo 1) | 🟡 |
| **EL7 / EL8** Lectura guiada, 3 o 2 «fotos» por renglón | Página normal; dos puntos marcan cada zona y saltan al compás; las guías se apagan pasado cierto número de renglones (franja 1 roja, franja 2 gris, luego nada) | 90 → 210 golpes/min | **Modo 5**, fijaciones guiadas 3 → 2 → 1 por renglón con guía 3 → 0 | ✅ |
| **EL9** Textos libres | Está en la base, **no en el programa** | — | Importar PDF/TXT/MD y leer en cualquier modo | ✅ |

En EL3–EL8 se puede cargar un `.txt` propio en lugar del texto de ejemplo.

### 1.2 EO — Agilidad y precisión del ojo

| TSR | Qué hace | Niveles 1 → 9 | Lectio | |
|---|---|---|---|---|
| **EO1** Seguimiento de la «O» | Una «O» salta a posiciones al azar; seguirla con la vista. No se mide nada | 1000 → 200 ms; el 9, intervalo al azar 150–1000 ms | El calentamiento tiene seguimiento **suave** de un punto, no saltos | ❌ |
| **EO2** Seguimiento de números | 10 cifras en posiciones al azar, una repetida y una que falta; «¿cuál se repitió?» y «¿cuál no salió?» | 1000 → 250 ms | Recuento («¿cuál salió tres veces?»), en el centro y sin la pregunta de la ausente | 🟡 |
| **EO3** Seguimiento de palabras | Igual con sustantivos cortos | 6 → 10 palabras, 500 → 300 ms | Recuento | 🟡 |
| **EO4** Pares de palabras | Igual con dos palabras a la vez | 3 → 5 pares, 2000 → 1000 ms | Recuento / flash de grupo | 🟡 |

### 1.3 EPM — Velocidad de procesamiento

| TSR | Qué hace | Niveles 1 → 9 | Lectio | |
|---|---|---|---|---|
| **EPM1** Artículo + sustantivo | ¿Concuerdan en género y número? Tecla Z (sí) / X (no); se mide el tiempo de respuesta, fallo = +2 s; 10 ensayos | 490 → 250 ms de exposición | Nada parecido: el elemento distinto es perceptivo, no gramatical | ❌ |
| **EPM2** Sustantivo + adjetivo | Igual | 490 → 250 ms | — | ❌ |
| **EPM3** Artículo + sustantivo + adjetivo | Igual con tres | 600 → 300 ms | — | ❌ |

El resumen da el tiempo medio con un calificativo que va de «¿Eres Ramón Campayo?» (≤ 500 ms) a
«Tortuga coja».

### 1.4 EVM — Velocidad de memorización

| TSR | Qué hace | Niveles 1 → 9 | Lectio | |
|---|---|---|---|---|
| **EVM1–4** Frutas, meses, países, nombres | 10 palabras de una categoría, una a una; una sale dos veces (nunca seguidas); «¿cuál salió dos veces?» y «¿cuál no salió?» | 600 → 200 ms por palabra | Recuento (escalera sobre la longitud de la serie) | 🟡 |
| **EVM5** Repetir el orden | En la base, **sin implementar** | — | — | ❌ |
| **EVM6** Preguntas a frases rápidas | En la base, **sin implementar** | — | «Frase relámpago» de `docs/06` §8, especificada y sin implementar | 🟡 (solo en papel) |
| **EVM7** Simulador fotográfico | En la base, **sin implementar** | — | — | ❌ |

### 1.5 EMD — «Memoria eidética»

| TSR | Qué hace | Niveles 1 → 9 | Lectio | |
|---|---|---|---|---|
| **EMD1–3** 2, 4 y 6 dígitos | Dos números de 1, 2 o 3 cifras, separados, en un destello; teclear los dos | EMD1: 200 → 70 ms y separación 200 → 360 px (EMD2 y 3, parecido) | Flash de números: una serie central, escalera sobre la cantidad, con máscara | 🟡 |

Une dos cosas que Lectio separa: menos tiempo **y** más separación (campo visual) a la vez que la
cantidad (memoria).

---

## 2. Medida, niveles y progreso

| Aspecto | Turbo-Speed Reader | Lectio | |
|---|---|---|---|
| **Comprensión en los ejercicios de lectura** | No se mide: EL1–EL8 enseñan las ppm del velocímetro solas | Toda lectura con preguntas; ningún WPM de resultado sin su comprensión (regla 2) | Diferente a propósito |
| **Tests de comprensión** | 4 (Inicial, T1, T2, T3), de 1.497–1.712 palabras, ~23 preguntas a–d; el texto está **en el libro**, se cronometra con un reloj de 1 s | Corpus curado de 12 textos × 2 variantes × 6 preguntas; 10–12 en línea base y experimentos | 🟡 |
| **Fórmula** | Velocidad bruta = palabras/min; **velocidad de comprensión = bruta × (aciertos − N/4) / (N − N/4)** | `chance_corrected_v1`: la misma corrección por azar con 4 opciones; se enseña la bruta y la efectiva | ✅ (misma idea) |
| **Tope de credibilidad** | Rechaza más de 166 palabras/s («No me creo que vayas tan rápido») | Tope de 900 WPM en el lector | 🟡 |
| **Repetir un test** | Solo se guarda si es un test posterior al último hecho | Cada sesión guarda su configuración y sus respuestas | Diferente |
| **Niveles** | 9 por ejercicio, parámetros fijos en una tabla; se elige el nivel a mano | 9 niveles de lectura de una sola palanca + nivel propio por ejercicio con escalera al 80 % | 🟡 |
| **Qué desbloquea** | El test Inicial abre 1–3; T1, 4–6; T2, 7–9 (además, claves de compra por fase) | Comprensión sostenida en sesiones del programa; la línea base va antes | 🟡 |
| **Velocidad dentro del nivel** | La fija la tabla: EL7 va de 360 a 840 ppm nominales, EL8 de 540 a 1.260 | La gobierna el adaptativo; los niveles no cambian el WPM | Diferente a propósito |
| **Velocímetro** | ppm = golpes/min × palabras supuestas por golpe (2, 3, 4 o 6), no las palabras reales | WPM real, palabras presentadas / tiempo medido | Diferente |
| **Lectura manual** | Pasa páginas a mano; reloj de 0,5 s por página; palabras por página estimadas por el ancho del renglón (2/3/6/9/12) | Modo 1 con `nanoTime` y las palabras reales | 🟡 |
| **Metrónomo** | Clic audible en cada golpe (EL5–EL8) | Marcapasos visual (`CONVENTIONAL_PACED`, el resalte del modo 5) | 🟡 |
| **Temporización** | `System.Windows.Forms.Timer` en milisegundos (resolución de ~15 ms en Windows) | `withFrameNanos` sobre una línea temporal absoluta (regla 4) | Diferente |
| **Aleatoriedad** | `Random(DateTime.Now.Ticks)`, sin guardar la semilla | `Random(seed)` con la semilla guardada | Diferente |
| **Tiempo de uso** | Se cuenta | Minutos totales en el perfil | ✅ |
| **«Animador»** | ~80 frases de humor, varias de burla («¿Qué se siente al leer tan lento?») | Nada parecido | — |

---

## 3. Veredicto

**Lo que Lectio sí usa del método, con el mismo mecanismo de fondo:**
- Las **fotos por renglón** (EL7/EL8) son el modo 5, con la misma progresión de 3 a 2 a 1 fijaciones
  y la guía que se retira. Es el núcleo del método y está.
- La **lectura en línea de 2–3 palabras** (EL3/EL4) es el modo 4.
- El **ritmo impuesto** (metrónomo) es el marcapasos, visual en vez de sonoro.
- Las **columnas** (EL5/EL6), en dos formas.
- La **velocidad de comprensión corregida por azar** de los tests es, literalmente, la misma
  corrección que `chance_corrected_v1`.
- La **progresión por niveles** con tests que la abren.

**Lo que Lectio hace de otra manera, y es una decisión documentada, no un olvido:**
- Mide comprensión en cada lectura y no enseña ppm solas (P1, regla 2). TSR sí las enseña.
- La velocidad la decide el adaptativo y no una tabla; subir de nivel exige comprensión, no haber
  hecho un test.
- El campo visual se entrena asimétrico, con máscara y pregunta (`docs/01` §2.3, `docs/07` §4); EL1
  es simétrico, sin máscara y sin respuesta, así que no mide nada.
- No usa cifras de Campayo como referencia (`docs/01` §2.10); TSR las usa como calificativo.

**Lo que TSR tiene y Lectio no, por orden de cercanía a la lectura:**
1. **EPM, la concordancia gramatical con tiempo de respuesta.** Es el único ejercicio de TSR que
   procesa lenguaje y no solo percepción o memoria, y no tenía equivalente. **Implementado el
   21-10-2026** como la concordancia (`AGREEMENT`): `docs/04` §8.2 y `docs/07` §5 (umbral de
   exposición al 80 %, no tiempo de respuesta, con la advertencia de transferencia de `docs/01` §2.6).
2. **La pregunta por el ausente** («¿cuál no salió?») en EO2–EO4 y EVM. **Implementada el
   21-10-2026** como los niveles 5 y 6 del recuento (`docs/04` §8.3).
3. **Series en posiciones al azar** (EO2–EO4). **Implementadas el 21-10-2026** como la serie dispersa
   (`SCATTERED_SERIES`, `docs/04` §8.3).
4. **Los dos números separados** de EMD: memoria y excentricidad a la vez.
5. **Saltos sacádicos** (EO1): el calentamiento solo tiene seguimiento suave. EO1 no mide nada en TSR.
6. **Guía que se apaga dentro de un mismo texto** (las franjas de EL7/EL8), frente a la de Lectio,
   que se apaga de un nivel a otro. Dentro de un texto movería dos cosas a la vez en una sesión, lo
   que la regla de una sola palanca evita.
7. **EL2, leer la sílaba**: Lectio hace lo contrario a propósito.

Los tres que TSR anuncia y no implementa (EVM5–7) quedan fuera; uno de ellos, la frase relámpago, ya
está especificado en `docs/06` §8.

Lo que Lectio tiene y TSR no —RSVP, ORP, experimentos, transferencia, retención diferida— no es del
método de Campayo, y `docs/01` ya lo separa así.
