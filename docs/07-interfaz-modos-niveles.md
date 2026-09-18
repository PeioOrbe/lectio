# 07 — Interfaz, modos, niveles, ejercicios y dashboard

---

## 1. Principio de diseño visual

Una regla por encima de todas: **durante la lectura, la pantalla es texto sobre fondo y nada más.** Cualquier píxel que no sea el texto compite con él por la atención, y en RSVP a 500 WPM esa competencia se paga en comprensión.

Fuera de la lectura, la interfaz puede y debe ser rica: el dashboard tiene mucho que contar. Pero la pantalla de lectura es un instrumento, no un panel de control.

### 1.1 Color

Ni negro puro ni blanco puro. El contraste máximo produce *halación* (el texto claro "sangra" sobre fondo oscuro) y acelera la fatiga, que es justo la variable que queremos controlar.

Fuera del lector, el tema sigue al del sistema; dentro del lector, oscuro por defecto aunque el sistema esté en claro (doc. 10 §108c).

| | Oscuro (por defecto en el lector) | Claro | Sepia | Alto contraste |
|---|---|---|---|---|
| fondo | `#101014` | `#F4F2ED` | `#EDE4D3` | `#000000` |
| texto | `#E8E6E1` | `#1A1A1E` | `#3A3226` | `#FFFFFF` |
| ancla | `#E06C4A` | `#C0432A` | `#A8452C` | `#E06C4A` |
| guía | `#2A2A32` | `#DDD9D0` | `#D6C9B0` | `#3A3A3A` |
| contraste texto/fondo | 15,2:1 | 15,5:1 | 10,0:1 | 21:1 |
| contraste ancla/fondo | 5,8:1 | 4,6:1 | 4,7:1 | 6,4:1 |

Contraste texto/fondo entre 10:1 y 15,5:1: por encima del 7:1 de WCAG AAA, sin llegar al extremo. Solo el cuarto tema, el de alto contraste, llega a 21:1 (doc. 10 §112d); está para quien lo necesite y por eso mismo no es el predeterminado.

El color de ancla se usa **solo** para el marcador ORP. Cada tema tiene el suyo, ajustado a su fondo para que se vea bien: los cuatro superan el 4,5:1 de WCAG AA, y ningún color único para los cuatro fondos pasa de unos 3,8:1 en el peor de ellos. La comparación entre sesiones no depende de que el ancla sea idéntica en todos los temas: dentro de un tema no cambia nunca, y cada sesión congela sus colores —fondo, texto, ancla y guía— en `SessionConfigSnapshot` (doc. 03 §2.3), así que el tema queda registrado como una covariable más. *Decidido el 18-09-2026; resolvía una contradicción de la versión anterior, que daba tres anclas distintas y a la vez las declaraba idénticas. Un test de `:core:designsystem` comprueba los umbrales de contraste.*

### 1.2 Tipografía

| Opción | Cuándo |
|---|---|
| **Atkinson Hyperlegible** (por defecto) | Diseñada para legibilidad, distingue bien caracteres confundibles, licencia libre, buen soporte de diacríticos españoles |
| **Inter** | Alternativa neutra, muy legible en pantalla |
| **Literata** | Para lectura convencional y sesiones largas: serif diseñada para pantalla |
| **JetBrains Mono** | Monoespaciada. Hace trivial el anclaje ORP a costa de legibilidad. Útil como condición de control experimental: *¿el anclaje mejora si la métrica es perfecta?* |

`includeFontPadding = false` y `lineHeight` explícito, para que la línea base no salte entre `casa` y `ñandú` (doc. 04 §3.2).

Tamaño por defecto 34 sp en RSVP, 19 sp en lectura convencional, ambos ajustables. El tamaño se congela en `SessionConfigSnapshot`: leer a 34 sp y a 48 sp no es lo mismo y las sesiones no serían comparables.

---

## 2. La pantalla de lectura

**Orientación:** solo vertical (doc. 10 §8a), y bloqueada mientras dura un bloque (§9a). Todos los anchos de esta sección se calculan sobre el ancho en vertical.

### 2.1 Modos 2 y 3 — RSVP con y sin ORP

```
┌───────────────────────────────────────┐
│                                       │  ← barra de estado oculta
│                                       │
│                                       │
│                  │                    │  ← guía superior (opcional)
│              comp r ensión            │  ← la "r" en color de ancla,
│                  │                    │     siempre en el mismo píxel
│                                       │
│                                       │
│                                       │
│                                       │
│                                       │
│                                       │
│   ▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔░░░░░░░░░░░░░░░    │  ← progreso, 2 dp de alto
│   420 WPM                       3:12  │  ← se atenúa al 30 % tras 4 s
└───────────────────────────────────────┘
```

- La palabra está **ligeramente por encima del centro vertical** (≈ 42 % de la altura): es la posición de reposo natural de la mirada y evita que el pulgar tape el texto.
- Las guías verticales superior e inferior se pueden ocultar. Con ORP activo, ayudan a mantener la mirada; sin ORP, no tienen sentido y desaparecen.
- WPM y tiempo se atenúan al 30 % pasados 4 segundos sin interacción, y vuelven al tocar. No desaparecen del todo: saber a qué velocidad vas es parte del entrenamiento.
- Nada más. Ni título, ni menú, ni botones, ni porcentaje, ni iconos.

### 2.2 Modo 4 — Grupos de palabras

```
┌───────────────────────────────────────┐
│                                       │
│                                       │
│                    │                  │
│      puede procesar información       │
│                    │                  │
│                                       │
│                                       │
│   ▔▔▔▔▔▔▔▔▔▔▔▔░░░░░░░░░░░░░░░░░░░    │
│   380 WPM · 3 palabras/fijación       │
└───────────────────────────────────────┘
```

El ancla del grupo se calcula igual que el de una palabra (doc. 04 §4.4). Con `guideLevel ≥ 2`, un punto tenue marca dónde mirar.

### 2.3 Modo 5 — Fijaciones guiadas sobre texto real

Aquí el texto **no se mueve**: es una página normal y lo que se mueve es el resalte. Es el modo más cercano a lo que propone Campayo y, no por casualidad, el que menos se aleja de la lectura real.

```
┌───────────────────────────────────────┐
│  El aprendizaje rápido requiere       │
│  práctica deliberada y una buena      │
│ ┌───────────────────┐                 │
│ │ capacidad de concentración, además  │  ← zona activa
│ └───────────────────┘                 │
│  de un entorno que permita mantener   │
│  la atención durante periodos largos. │
│                                       │
│   ▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔░░░░░░░░░░░░░░░    │
│   340 WPM · 3 fijaciones/línea        │
└───────────────────────────────────────┘
```

Progresión: 3 fijaciones por línea → 2 → 1, y en paralelo `guideLevel` de 3 a 0. Al llegar a 1 fijación y guía 0, el modo 5 **es** lectura convencional con marcapasos, que es exactamente el destino que persigue el entrenamiento.

### 2.4 Modo 1 — Lectura convencional

Texto maquetado, sin ritmo impuesto, cronometrado. Es la condición de control y la referencia de todo lo demás. Se le dedica el mismo cuidado tipográfico que a los demás modos: medida de línea de 60–70 caracteres, interlineado 1,55, márgenes generosos.

Opcional: un marcapasos discreto (línea que avanza al WPM objetivo) que el usuario puede seguir o ignorar. Tiene un ajuste propio porque cambia la naturaleza de la condición de control; queda registrado en la sesión.

### 2.5 Controles táctiles

Android primero. El teclado es para tablets y Chromebooks; el pulgar es para todo lo demás.

| Gesto | Acción |
|---|---|
| Toque en cualquier sitio | Pausa / reanudar |
| Deslizar izquierda | Retroceder una frase (pulsación larga: un párrafo) |
| Deslizar derecha | Avanzar una frase |
| Deslizar arriba | +25 WPM |
| Deslizar abajo | −25 WPM |
| Pulsación larga | Panel de control deslizante |
| Doble toque | Reiniciar el bloque |
| Botón atrás | Confirmar salida |
| Botones de volumen | ± WPM (opcional: útil con el móvil en un soporte) |

Cada acción confirma con un destello de 120 ms y una vibración breve (`HapticFeedbackConstants`). Sin sonidos.

**Zona muerta inferior de 48 dp** para que el gesto de navegación del sistema no se confunda con el de la app.

### 2.6 Atajos de teclado

Exactamente los del punto 25 del encargo, más algunos:

| Tecla | Acción |
|---|---|
| `ESPACIO` | Pausa / reanudar |
| `←` | Retroceder |
| `→` | Avanzar |
| `↑` | Aumentar velocidad |
| `↓` | Disminuir velocidad |
| `ESC` | Salir |
| `R` | Reiniciar |
| `O` | Alternar ORP |
| `G` | Ciclar nivel de guía |
| `+` / `−` | Tamaño de fuente |
| `1`–`9` | Palabras por fijación |
| `?` | Lista de atajos |

Implementado con `onPreviewKeyEvent` en el contenedor del lector.

### 2.7 Panel de control

Deslizante desde abajo con pulsación larga. Mientras está abierto, la presentación se pausa; al cerrarse, cuenta atrás de 3 · 2 · 1 antes de reanudar, para que el usuario recoloque la mirada. Sin esa cuenta atrás se pierden dos o tres palabras cada vez que se toca un ajuste.

```
┌───────────────────────────────────────┐
│  ──                                   │
│  Velocidad        ◀  420 WPM  ▶       │
│  ░░░░░░░░░░░●░░░░░░░░░  100 ─── 900   │
│                                       │
│  Palabras/fijación   ◀  1  ▶          │
│  Modo ORP            [ON ]            │
│  Guía central        [OFF]            │
│  Temporización    Constante │ Natural │
│  Nivel de guía    ○──●──○──○          │
│                                       │
│  Tamaño  A⁻  A  A⁺     Tema  ●○○○     │
│                                       │
│  [ Ajustes completos ]  [ Terminar ]  │
└───────────────────────────────────────┘
```

---

## 3. Los diez modos

| # | Modo | Qué hace | Mide |
|---|---|---|---|
| 1 | **Lectura convencional** | Texto maquetado, cronometrado, con marcapasos opcional | WPM real, comprensión, retrocesos |
| 2 | **RSVP** | Palabra a palabra en posición fija | WPM nominal y real, comprensión |
| 3 | **RSVP + ORP** | Igual, con ancla | Lo mismo + estrategia ORP usada |
| 4 | **Grupos de palabras** | 2–6 palabras por presentación | Lo mismo + palabras por fijación |
| 5 | **Fijaciones guiadas** | Texto estático, resalte que avanza | Lo mismo + fijaciones por línea y nivel de guía |
| 6 | **Entrenamiento periférico** | Detección excéntrica, columnas, flash | Umbral de excentricidad, ms |
| 7 | **Test de velocidad** | Lectura convencional cronometrada con 10 preguntas | WPM basal, comprensión basal |
| 8 | **Test de comprensión** | Solo preguntas sobre texto ya leído | Comprensión, retención |
| 9 | **Entrenamiento adaptativo** | Sesión completa gobernada por el algoritmo | Todo |
| 10 | **Exploración** | Lectura en diagonal declarada, con criterio propio | Tiempo hasta localizar información, no comprensión completa |

El modo 10 merece justificación: Rayner et al. (2016) admiten que los programas de lectura rápida pueden entrenar **buenos lectores en diagonal**. Es una habilidad útil. Tenerla como modo declarado, con su propio criterio de éxito, es más honesto que fingir que leer rápido y entender del todo son compatibles siempre.

---

## 4. Ejercicios de campo visual

Basados en la evidencia del doc. 01 §1: la amplitud perceptiva es asimétrica (≈ 3–4 caracteres a la izquierda, ≈ 14–15 a la derecha). **Los ejercicios respetan esa asimetría**: se entrena más hacia la derecha, porque es donde hay información aprovechable en un alfabeto de izquierda a derecha. Un ejercicio simétrico gasta la mitad del esfuerzo donde no hay nada que ganar.

```
Nivel A — una zona pequeña
                    ·
                   luz

Nivel B — dos zonas
                    ·
              luz      mar

Nivel C — tres zonas
                    ·
        sol       luz       mar

Nivel D — grupos más amplios
                    ·
   el sol sale    con fuerza    sobre el mar

Nivel E — línea completa en varias fijaciones
   ·            ·            ·
   El sol sale con fuerza sobre el mar en calma

Nivel F — menor exposición (mismo contenido, menos tiempo)
Nivel G — mayor densidad (más contenido, mismo tiempo)
```

Procedimiento en cada ensayo:

1. Punto de fijación central durante 500 ms. **Hay que mirarlo.**
2. Estímulo durante *t* ms.
3. Máscara (`▨▨▨▨`) durante 100 ms — impide seguir procesando la imagen retiniana, y sin ella el ejercicio mide memoria icónica en lugar de percepción.
4. Pregunta: *"¿qué palabra apareció a la derecha?"* con 4 opciones.

La escalera adaptativa (doc. 04 §6.1) ajusta *t* o la excentricidad y devuelve un **umbral**. La progresión se detiene cuando los aciertos caen por debajo del 70 % de forma sostenida, como pide el punto 3 del encargo.

**Lo que la app dice sobre estos ejercicios:** *«Estos ejercicios entrenan tu capacidad de aprovechar información fuera del centro de la mirada. No amplían tu campo visual: el campo visual no cambia con la práctica.»*

### 4.1 Lectura en columnas

```
┌───────────────────────────────────────┐
│                                       │
│    casa                mundo          │
│    agua                rápido         │
│  ▸ libro           ▸   aprendizaje    │  ← guía de ritmo
│    mente               información    │
│    lectura             concentración  │
│                                       │
│    ●───────────────────●              │  ← separación regulable
│                                       │
│   Ritmo 320 · Guía ○──●──○──○         │
└───────────────────────────────────────┘
```

El objetivo es forzar fijaciones en posiciones predeterminadas y entrenar el salto entre ellas. La separación entre columnas crece con el nivel; la guía se atenúa. En vertical (doc. 10 §8a) el ancho disponible limita mucho esa separación: el ejercicio se queda en dos columnas estrechas, y la pantalla lo dice en lugar de fingir que entrena excentricidades que no caben. Al final del nivel se pregunta por el contenido: si solo se mira sin leer, el ejercicio no vale nada.

Variante con texto continuo: el mismo texto maquetado en dos columnas estrechas, que es la maquetación de periódico. Además de entrenar, comprueba si la mejora se transfiere a una maquetación real.

---

## 5. Ejercicios de velocidad de procesamiento

| Ejercicio | Pantalla | Escalera sobre |
|---|---|---|
| Elemento distinto | `casa casa casa CASO casa` | Exposición |
| Palabra objetivo | Buscar `árbol` entre distractores | Exposición y densidad |
| Flash de números | `4 7 2 9 1` 150 ms → teclear | Cantidad de dígitos |
| Flash de letras | `K R T M P` → teclear | Cantidad |
| Recuento | Serie → *"¿cuál salió 3 veces?"* | Longitud de la serie |
| Flash de grupo | `perro gato mesa ventana árbol` → *"¿qué recuerdas?"* | Nº de palabras |

Todos usan la misma secuencia fijación → estímulo → máscara → respuesta, y todos devuelven umbral, no porcentaje (doc. 04 §8).

**Y todos llevan la advertencia del doc. 01 §2.6**: la mejora en estos ejercicios puede ser específica de la tarea. El dashboard muestra la correlación entre la curva de umbrales y la curva de velocidad sostenible en lectura, y si no correlacionan, lo dice.

---

## 6. Los nueve niveles

Cada nivel cambia **una sola palanca**, y el WPM no es una de ellas: lo gobierna el adaptativo (doc. 04 §6). Tabla decidida en doc. 10 §178a.

| Nivel | Única palanca que cambia | Criterio para desbloquear el siguiente |
|---|---|---|
| **1** | Punto de partida: palabras frecuentes, grupos de 1, guía 3, trozos de 400–600 palabras | 3 sesiones con comprensión ≥ 85 % |
| **2** | Grupos de 2 | 3 sesiones ≥ 85 % |
| **3** | Guía 2 | 3 sesiones ≥ 85 % |
| **4** | Grupos de 3 | 4 sesiones ≥ 85 % |
| **5** | Guía 1 | 4 sesiones ≥ 82 % |
| **6** | Textos completos (600–900 palabras), varios géneros | 5 sesiones ≥ 82 % en 2 géneros distintos |
| **7** | Guía 0 | 5 sesiones ≥ 80 % + 1 test de transferencia superado |
| **8** | Textos largos (1.500+ palabras) | 5 sesiones ≥ 80 % |
| **9** | Textos complejos (dificultad > 0,65) | Sin final: se mantiene y se mide |

Reglas del sistema de niveles:

- **No se salta.** El progreso estructurado exige orden. Pero el **modo libre** está siempre disponible desde el primer día, con cualquier texto, velocidad y modo, y sus sesiones cuentan para las estadísticas aunque no para el desbloqueo.
- **Se puede bajar.** Si la comprensión cae por debajo del 70 % en tres sesiones del nivel actual, la app **propone** volver al anterior. Propone; no obliga.
- **Cada nivel sube una sola palanca.** Nunca WPM y palabras por fijación y menos guía a la vez: si todo cambia, no se sabe qué produjo la caída. Esto es, además, buen diseño experimental.
- El criterio es siempre comprensión, nunca WPM. No hay ningún nivel que se desbloquee por velocidad.

### 6.1 Qué cambió al adoptar esta tabla

La tabla anterior movía dos o tres palancas a la vez en los niveles 2, 5 y 7, contra su propia regla, y fijaba el WPM en los niveles 2 y 5, donde chocaba con el adaptativo (doc. 09 §7.5, hueco H11). Respecto a ella se pierden dos cosas:

- la **"mayor densidad"** del nivel 7, que no estaba definida en ninguna parte;
- el nivel 9 como **"velocidad alta con comprensión ≥ 85 % en texto nuevo"**, que pasa a ser tarea del adaptativo dentro de cada nivel: es él quien busca la velocidad sostenible, y el nivel solo fija el material y la guía.

---

## 7. La sesión de entrenamiento

### 7.1 Sesión completa (27 min)

| # | Bloque | Min | Qué |
|---|---|---|---|
| 1 | Calentamiento visual | 2 | Seguimiento suave, cambios de foco, parpadeo consciente |
| 2 | Fijaciones | 3 | Grupos al nivel actual, guía alta |
| 3 | Campo visual | 3 | Detección excéntrica con escalera |
| 4 | RSVP | 4 | Al WPM objetivo, ORP OFF. Termina con 3 ítems sobre ese bloque (≈ 40 s, incluidos en los 4 min) |
| 5 | RSVP + ORP | 4 | Mismo WPM, ORP ON, texto de dificultad equiparada y 3 ítems al final sobre ese bloque — **par comparable dentro de la sesión** |
| 6 | Lectura por grupos | 3 | Nivel actual de palabras por fijación |
| 7 | Texto real | 4 | Modo 5 o 1, texto del nivel |
| 8 | Test de comprensión | 2 | 6–8 ítems sobre el bloque 7 |
| 9 | Test de retención | 1 | 3 ítems sobre el bloque 4 o 5 (≈10 min de retraso) |
| 10 | Fatiga | 30 s | Cuatro escalas 0–10 |
| 11 | Resumen y ajuste | 30 s | Qué cambia para la próxima y por qué |

Los bloques 4 y 5 son deliberadamente idénticos salvo por el ORP, y el orden se alterna entre sesiones. Cada uno termina con sus propias preguntas, que se guardan por bloque (doc. 03 §2.4). Sin ellas, la línea «RSVP sin ORP 86 % · con ORP 90 %» del resumen (§7.4) no tendría de dónde salir.

El par solo entra en el experimento C cuando **los dos bloques usan textos del corpus curado**. Si el texto es del usuario, las preguntas son de generación automática y la regla de oro del doc. 06 §1 lo impide: el par se muestra en el resumen como dato de entrenamiento y no cuenta para el experimento.

### 7.2 Sesión corta (8 min)

| # | Bloque | Min |
|---|---|---|
| 1 | Calentamiento | 1 |
| 2 | Un ejercicio rotatorio (campo visual / procesamiento / fijaciones) | 2 |
| 3 | Lectura en el modo del nivel | 3 |
| 4 | Comprensión (4 ítems) | 1,5 |
| 5 | Fatiga (2 escalas) + resumen | 30 s |

### 7.3 Pantalla de fatiga

```
┌───────────────────────────────────────┐
│  ¿Cómo ha ido?                        │
│                                       │
│  Fatiga visual                        │
│  0 ──────●──────────── 10      3      │
│                                       │
│  Fatiga mental                        │
│  0 ──────────●──────── 10      5      │
│                                       │
│  Dificultad percibida                 │
│  0 ────────────●────── 10      6      │
│                                       │
│  Concentración                        │
│  0 ──────────────●──── 10      7      │
│                                       │
│  Nota (opcional) ______________       │
│                     [ Guardar ]       │
└───────────────────────────────────────┘
```

Los deslizadores **no tienen posición inicial por defecto**: empiezan vacíos y hay que tocarlos. Un valor por defecto en 5 hace que la mitad de los registros sean 5 sin que nadie lo haya pensado.

### 7.4 Resumen de sesión

```
┌───────────────────────────────────────┐
│  Sesión 47 · Divulgación · Nivel 5    │
├───────────────────────────────────────┤
│                                       │
│      420        88%        370        │
│      WPM    Comprensión  Vel. efectiva│
│                                       │
│  ▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓░░  Objetivo 85 %  │
│                                       │
│  RSVP sin ORP   86 %   ·  con ORP 90 %│
│  Retrocesos: 4 (0,9 por 100 palabras) │
│  Fatiga visual 3 · mental 5           │
│                                       │
│  ── Qué cambia ──────────────────────│
│  ↑ Velocidad objetivo: 420 → 440 WPM  │
│    Tres sesiones seguidas por encima  │
│    del 85 %.                          │
│                                       │
│  Velocidad sostenible estimada        │
│  435 WPM  (±38)                       │
│                                       │
│  [ Ver detalle ]    [ Terminar ]      │
└───────────────────────────────────────┘
```

Tres cosas de esta pantalla:

1. **La velocidad efectiva aparece junto al WPM, no debajo.** Es la métrica que manda.
2. **El ajuste se explica.** "440 WPM porque llevas tres sesiones por encima del 85 %" enseña el criterio; "440 WPM" a secas es un oráculo.
3. **La estimación lleva su incertidumbre.** `±38` es tan informativo como el `435`.

---

## 8. Dashboard

### 8.1 Gráfico principal: WPM × comprensión

```
Comprensión (corregida)
100% ┤
     │  ●○ = RSVP        ▲△ = convencional      ■□ = grupos
 95% ┤     (relleno = con ORP)
     │   ▲
 90% ┤  ● ▲ ■        ╌╌ curva ajustada
     │    ●   ■      ▁▁ banda de confianza
 85% ┼┄┄┄┄┄┄┄●┄┄┄╌╌●╌┄┄┄┄┄┄┄┄┄┄┄┄  ← objetivo
     │         ■   ╌╌●
 80% ┤              ○  ╌╌
     │                  ╌●╌
 75% ┤                      ╌╌○
     │                          ╌╌
 70% ┤                              ╌╌
     └──┬─────┬─────┬─────┬─────┬─────┬──
       250   350   450   550   650   750  WPM
                          ↑
                    435 sostenible
```

Es el gráfico que responde a la pregunta del proyecto. El objetivo no es empujar los puntos a la derecha: **es empujar la curva entera hacia arriba y a la derecha.** Un selector permite superponer la curva de hace 20 sesiones para ver el desplazamiento.

Implementado con Vico y una capa a medida: dispersión + línea ajustada + banda + línea de objetivo + curvas de isovelocidad efectiva.

### 8.2 Las demás tarjetas

| Tarjeta | Contenido |
|---|---|
| **Velocidad sostenible** | Serie temporal con banda de confianza. La métrica principal del progreso, no el WPM máximo |
| **Comparación de modos** | Barras de velocidad efectiva por modo, solo con textos equiparados por dificultad. Debajo, en letra pequeña, el número de sesiones de cada uno: cuatro sesiones no deciden nada |
| **Por género** | Mapa de calor género × velocidad sostenible |
| **Fatiga vs. velocidad** | Dispersión que responde a *"¿a qué velocidad mantengo comprensión sin disparar la fatiga?"* |
| **Transferencia** | Barras pre/post en texto convencional no entrenado. La tarjeta más importante y la que más tarda en tener datos |
| **Retención** | Curva de olvido: inmediata / 10 min / 24 h, y 7 días solo en textos propios (doc. 06 §7) |
| **Retrocesos** | Retrocesos por cada 100 palabras frente a WPM. Si suben con la velocidad, la velocidad es prestada |
| **Ejercicios** | Umbrales de campo visual y procesamiento, con su correlación con la lectura |
| **Volumen** | Sesiones, tiempo entrenado, palabras procesadas, racha — deliberadamente en último lugar |

### 8.3 Lo que el dashboard no hace

- **No felicita por subir el WPM.** Felicita por subir la velocidad **efectiva** o por desplazar la curva.
- **No muestra tendencias con menos de 5 puntos.** Muestra los puntos y dice "aún no hay datos suficientes para una tendencia".
- **No compara al usuario con nadie.** No hay medias de otros usuarios, no hay percentiles, no hay tabla de clasificación. Este es un instrumento N=1.
- **No oculta los resultados incómodos.** Si RSVP sale peor que la lectura convencional, la tarjeta lo muestra con la misma prominencia que si saliera mejor.

---

## 9. Ajustes

Ocho secciones, plegadas, con valores por defecto sensatos para que nadie tenga que entrar nunca:

1. **Velocidad** — WPM mín./máx./por defecto, incremento
2. **Temporización** — constante/natural, duración mínima, tope relativo a la duración base, factor de longitud, pausas por coma/punto y coma/punto/párrafo, extra por palabra rara
3. **ORP** — activar, estrategia, proporción, guía central, color de ancla
4. **Agrupación** — palabras por fijación, estrategia, fijaciones por línea, nivel de guía
5. **Apariencia** — tema, fuente, tamaño, espaciado, márgenes, colores personalizados
6. **Entrenamiento** — duración de sesión, objetivo de comprensión, umbrales del adaptativo, fórmula de velocidad efectiva, número de preguntas
7. **Datos** — exportar, importar, borrar, tasa de muestreo del timing, informe de diagnóstico
8. **Avanzado / experimental** — LLM remoto (con su aviso), LLM en dispositivo, eye tracking, modo depuración de timing

Cada ajuste con una línea de explicación. Los que afectan a la comparabilidad entre sesiones llevan un aviso: *«Cambiar esto hace que tus sesiones anteriores no sean directamente comparables con las nuevas.»*

Botón **"Restaurar valores por defecto"** por sección, y un **perfil de ajustes** que se puede guardar con nombre (útil para experimentos: "config A", "config B").

---

## 10. Accesibilidad e internacionalización

- Todos los controles con `contentDescription`; el lector es navegable con TalkBack fuera de los bloques de presentación (durante un bloque, TalkBack y RSVP son incompatibles por naturaleza, y la app lo dice al detectarlo).
- Tamaño de fuente independiente del sistema **dentro del lector** (donde el tamaño es una variable experimental), pero respetando el del sistema en el resto de la app.
- Respeto a `prefers reduced motion`: sin animaciones de transición. Dentro del lector nunca hay animaciones, con o sin esa preferencia.
- Objetivos táctiles de 48 dp mínimo fuera del lector.
- **Cadenas en ES y EN desde el primer día.** `strings.xml` (es) y `strings-en.xml`, con pluralización correcta. Las claves llevan prefijo de módulo (`reader_speed_label`) y hay un test que verifica que ninguna clave esté sin traducir en ninguno de los dos idiomas.
- El motor lingüístico (sílabas, léxico, palabras funcionales) está tras una interfaz `LanguageProfile` con implementación `SpanishProfile` y hueco para `EnglishProfile`. La interfaz ES/EN no significa que el entrenamiento en inglés esté afinado: al añadirlo, habrá que traer una lista de frecuencias y un contador de sílabas propios del inglés, y la app avisará de que el perfil inglés es preliminar.
