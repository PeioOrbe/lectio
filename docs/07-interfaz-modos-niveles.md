# 07 — Interfaz, modos, niveles, ejercicios y dashboard

---

## 1. Principio de diseño visual

Una regla por encima de todas: **durante la lectura, la pantalla es texto sobre fondo y nada más.** Cualquier píxel que no sea el texto compite con él por la atención, y en RSVP a 500 WPM esa competencia se paga en comprensión.

Fuera de la lectura, la interfaz puede y debe ser rica: el dashboard tiene mucho que contar. Pero la pantalla de lectura es un instrumento, no un panel de control.

**Las tres etiquetas de P2 todavía no aparecen en ninguna pantalla** (doc. 00 P2). Lo que la fase 2 estrena es otra cosa, más modesta: decir **quién produjo cada número**, en prosa y junto al número. El género lleva «(propuesto)» y la línea «Lo propuso la app a partir de las medidas del texto. Si eliges uno, se guarda como tuyo»; la calidad de la extracción va con su cifra y, si es baja, con el aviso de que las mediciones de velocidad pueden no ser fiables; la dificultad va como barra sin etiqueta de palabras, porque es una escala sin calibrar (doc. 05 §4 y §6). Los indicadores 🟩 🟨 🟦 llegan con el texto explicativo que cita literatura, es decir con el dashboard y las tarjetas de la fase 7; que un número de la app sea 🟦 una hipótesis está escrito hoy en doc. 01, no en la pantalla.

### 1.1 Color

Ni negro puro ni blanco puro. El contraste máximo produce *halación* (el texto claro "sangra" sobre fondo oscuro) y acelera la fatiga, que es justo la variable que queremos controlar.

Fuera del lector, el tema sigue al del sistema salvo que se fije en Ajustes (§9); dentro del lector, oscuro por defecto aunque el sistema esté en claro (doc. 10 §108c).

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
| **Atkinson Hyperlegible Next** (por defecto) | La de toda la app, dentro y fuera del lector (doc. 10 §109a). Diseñada para legibilidad, distingue bien caracteres confundibles, buen soporte de diacríticos españoles |
| **Atkinson Hyperlegible Mono** | Monoespaciada. Hace trivial el anclaje ORP a costa de legibilidad. Solo como condición experimental (§110b): *¿el anclaje mejora si la métrica es perfecta?* |
| **La del sistema** | Una opción más en Ajustes, y la de las sesiones anteriores al 19-09-2026 |

Las dos Atkinson van empaquetadas en el APK desde el 19-09-2026, como fuentes variables con licencia OFL 1.1 y sin nombres reservados; autoría y licencia, en `THIRD_PARTY.md`. Una fuente solo se ofrece si está empaquetada: la sesión congela el id de la fuente (`fontFamily`), y ofrecer una sin su fichero guardaría en la sesión una fuente que no se dibujó. El lector dibuja exactamente la del snapshot, así que una sesión antigua en la del sistema sigue en ella. *(Fase 1: Inter, Literata y JetBrains Mono, que proponía la versión anterior, no están.)*

`includeFontPadding = false` y `lineHeight` explícito, para que la línea base no salte entre `casa` y `ñandú` (doc. 04 §3.2).

Tamaño por defecto 34 sp en RSVP, 19 sp en lectura convencional, ambos ajustables (§9 y, en RSVP, el panel de §2.7, de 2 en 2 sp entre 18 y 64). **Sin reducción automática** (doc. 10 §111b): una palabra que no cabe con su letra ancla en el ancla se parte por sílaba con guion visible (§44b, doc. 04 §3.2), no se encoge. El tamaño se congela en `SessionConfigSnapshot`: leer a 34 sp y a 48 sp no es lo mismo y las sesiones no serían comparables.

---

## 2. La pantalla de lectura

**Orientación:** solo vertical (doc. 10 §8a), y bloqueada mientras dura un bloque (§9a). En la fase 1 la fija el manifiesto para toda la app (`android:screenOrientation="portrait"` en la única actividad). Desde `targetSdk` 36, Android ignora la orientación fija en pantallas de 600 dp o más; la app se excluye con `android.window.PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY`, y como con `targetSdk` 37 esa exclusión desaparece, `targetSdk` se queda en 36 (decidido el 18-09-2026). Todos los anchos de esta sección se calculan sobre el ancho en vertical.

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
- WPM y tiempo que queda se atenúan al 30 % pasados 4 segundos sin interacción, y vuelven al tocar. No desaparecen del todo: saber a qué velocidad vas es parte del entrenamiento.
- El WPM es el pedido. Si la renormalización no llega a él (doc. 10 §32c; pasa con frases muy cortas a mucha velocidad, doc. 04 §2.3), al lado sale el que resulta: `420 WPM, real 400`. El panel (§2.7) hace lo mismo (G21, fase 1).
- Nada más. Ni título, ni menú, ni botones, ni porcentaje, ni iconos.

**Cuenta atrás y punto de fijación.** 3 · 2 · 1 al empezar, al cerrar el panel o un diálogo que cortó la presentación y al volver de segundo plano (doc. 10 §38b, §104b). Al reanudar tras un toque, en cambio, un punto de fijación de 1 s en el ancla (§38c): la mirada vuelve sin esperar la cuenta entera. Mientras duran no se dibujan ni la palabra ni la marca del bloque de calibración (§9); la cifra sale en el ancla, sobre la línea base de la palabra y con su estilo, que es donde tiene que estar la mirada. Quedan el carril de progreso y las guías (G23, fase 1).

**Segundo plano.** Pausa automática y, al volver, 3 · 2 · 1 (§104b), también si se fue durante la cuenta atrás o la fijación; si ya estaba en pausa o con el panel abierto, sigue así. Es además un punto de guardado: el bloque en curso se guarda y otro sigue en el mismo ítem, así que la sesión se puede retomar aunque el sistema cierre la app (G17, §7).

**Qué trozo se va a leer** (fase 2). Sobre la cuenta atrás, una línea dice el material: «Capítulo 3 · trozo 2 de 5», o «Trozo 2 de 12» si el texto no tiene títulos (doc. 05 §5.3). Sale **solo en la primera cuenta atrás de cada lectura**, incluida la de una sesión que se retoma, que es justo cuando saber por dónde vas ayuda. Las cuentas atrás de después del panel, de un diálogo o de volver de segundo plano caen dentro del bloque, y ahí sigue sin haber ni título ni menú ni nada. Volver a preparar el texto por un ajuste del panel (hueco G12) no empieza una lectura nueva y la etiqueta no vuelve; «Leer otra vez» y «Repetir este trozo» sí lo son, y vuelve.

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

**Lo que fijó la fase 4** (doc. 09 §11): el grupo se compone token a token con sus signos y se ancla como una palabra, con la estrategia aplicada al grupo entero; su ancho máximo lo pone el lado más corto de su ancla real, y el que no cabe se vuelve a partir (G71). «3 palabras/fijación» es un tope, no una cuenta (G70). Con guía 1 no hay punto, aunque la tabla de doc. 04 §4.4 lo ponga: esa tabla es del modo 5 (G73). La sesión es `CHUNKED` lleve ORP o no (G72).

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

**Lo que fijó la fase 4** (doc. 09 §11):
- **La página es la del modo 1**, la misma maquetación a 18 sp e interlineado 1,55, y no la letra del RSVP (G79). Si no, la frase de arriba no sería cierta. La sesión congela esa letra (`asPaged`), y el panel y los atajos no ofrecen ni tamaño de letra ni guía central sobre una página.
- **Una zona es un grupo del modo 4**, con la misma línea temporal, el mismo reparto del tiempo y el mismo registro (G75). Las páginas cambian sin animación (doc. 10 §57b), en el fotograma en que aparece la primera zona de la siguiente.
- **Los niveles de guía siguen la tabla de doc. 04 §4.4** (G74): el nivel 2 no lleva punto. En una pausa de frase la zona anterior sigue marcada. Al reanudar tras un toque, la pausa de 1 s enseña la página con su zona, no el punto del RSVP.
- En el teclado, `1`–`9` piden fijaciones por renglón (G81). Al retomar manda la sesión, que guardó su modo, y el trozo siguiente se lee en el mismo modo (G80).

### 2.4 Modo 1 — Lectura convencional

Texto maquetado, sin ritmo impuesto, cronometrado. Es la condición de control y la referencia de todo lo demás. Se le dedica el mismo cuidado tipográfico que a los demás modos: medida de línea de 60–70 caracteres, interlineado 1,55, márgenes generosos.

Opcional: un marcapasos discreto (línea que avanza al WPM objetivo) que el usuario puede seguir o ignorar. Es **un modo propio**, `CONVENTIONAL_PACED`, y no un ajuste (doc. 10 §54d, fase 4): cambia la naturaleza de la condición de control, y así las dos no se pueden mezclar en el análisis.

**Cómo quedó en la fase 4** (doc. 09 §11, G83–G89):
- **Páginas, no desplazamiento** (doc. 10 §57b): se pasan deslizando, sin animación. Es la misma página que la del modo 5, con la misma letra.
- **Un toque marca «he releído»** (doc. 10 §58c), con un destello de 120 ms y, si está activada, una vibración. Se guarda la primera palabra de la página a la vista (doc. 03 §2.4). La explicación de los dos gestos va en la ficha del texto, junto al botón que abre el modo: en la pantalla de lectura tapaba el último renglón con la letra del sistema grande.
- **El marcapasos es el resalte del modo 5 con una fijación por renglón** (doc. 10 §55b), al WPM que da el adaptativo para el bucket de página con ritmo —su objetivo o, si el último ajuste lo anunció, su sondeo, con el papel de sondeo— y, sin estado todavía, al de los ajustes (fase 5). Sin marcapasos no se pide sugerencia ni papel: un sondeo necesita un ritmo impuesto, y el modo 1 libre tampoco anuncia sondeos en su resumen. No pasa la página: si quien lee va por otra, no se ve. La línea base no lo admite.
- **Lo que se mide es el tiempo de quien lee** hasta «he terminado», con o sin marcapasos, con `nanoTime` y sin el tiempo en segundo plano (doc. 10 §104b). Al volver no hay 3 · 2 · 1: el texto no se mueve.
- **«He terminado» sale al llegar a la última página.** Antes, terminar en la primera de tres guardaba el trozo entero en el tiempo de una página. Atrás pregunta, y salir sin terminar cierra la sesión como incompleta. **Una sesión del modo 1 no se retoma**: su cronómetro no se puede reanudar.
- La sesión congela lo que el modo aplica: una fijación por renglón, una palabra por fijación, guía 0, o el renglón resaltado con marcapasos, y el marcapasos con su velocidad. Así el modo 1 es, en sus datos, el modo 5 con una fijación y guía 0.
- Con TalkBack, la página se lee como texto y tiene sus acciones: pasar página y marcar relectura.
- La medida de 60–70 caracteres no se cumple en un móvil: en 411 dp a 18 sp salen unos 45 (G58, fase 3).

### 2.5 Controles táctiles

Android primero. El teclado es para tablets y Chromebooks; el pulgar es para todo lo demás.

| Gesto | Acción |
|---|---|
| Toque en cualquier sitio | Pausa / reanudar, con punto de fijación de 1 s (§2.1) |
| Deslizar izquierda | Retroceder una frase; un deslizamiento largo, de al menos el 40 % del ancho, un párrafo |
| Deslizar derecha | Avanzar una frase |
| Deslizar arriba | + un paso de WPM (25 por defecto, §9) |
| Deslizar abajo | − un paso de WPM |
| Pulsación larga | Panel de control deslizante |
| Doble toque | Reiniciar el bloque: vuelve a su primer ítem, que tras un punto de guardado (§2.1, G17) o un cambio de sesión (§2.7, G12) es donde se siguió, no el principio del texto |
| Botón atrás | Confirmar salida |
| Botones de volumen | ± WPM (opcional y desactivado por defecto: útil con el móvil en un soporte) |

Cada acción confirma con un destello de 120 ms y una vibración breve, desactivable en Ajustes (doc. 10 §101b). Sin sonidos, ni siquiera opcionales (§102a).

**Zona muerta inferior de 48 dp** para que el gesto de navegación del sistema no se confunda con el de la app.

### 2.6 Atajos de teclado

Exactamente los del punto 25 del encargo, más algunos:

| Tecla | Acción |
|---|---|
| `ESPACIO` | Pausa / reanudar |
| `←` | Retroceder una frase; mantenida, un párrafo (doc. 10 §39d) |
| `→` | Avanzar una frase |
| `↑` | Aumentar velocidad |
| `↓` | Disminuir velocidad |
| `ESC` | Salir, con la misma confirmación que el botón atrás |
| `R` | Reiniciar el bloque (§2.5) |
| `O` | Alternar ORP |
| `G` | Ciclar nivel de guía |
| `+` / `-` | Tamaño de fuente, de 2 en 2 sp (no en el modo 5: la página tiene su letra) |
| `1`–`9` | Palabras por fijación; en el modo 5, fijaciones por renglón |
| `?` | Lista de atajos |

Implementado con `onPreviewKeyEvent` en el contenedor del lector. Los atajos de símbolo (`+`, `-`, `?`) se resuelven por el carácter que produce la tecla, no por su código; los demás (flechas, espacio, `ESC`, `R`, `O` y los botones de volumen), por código. En la distribución española `?` es Shift más la tecla que Android llama `MINUS` (la del apóstrofo) y `+` sale de `RIGHT_BRACKET`: decidir por código hacía que pedir la lista de atajos cambiara el tamaño de letra y, con él, la sesión (G15, fase 1). `G` y `1`–`9` llegan con la fase 4. `O` y `+`/`-` cambian ajustes que congela el snapshot, así que abren sesión nueva como el panel (§2.7). `←` se decide al soltarla o al hacerse larga, no al pulsarla (doc. 10 §39d, fase 4): corta retrocede una frase y larga, en cuanto lo es, un párrafo, una sola vez por mucho que se repita. Larga es el tiempo de pulsación larga del sistema, o la marca `FLAG_LONG_PRESS` que Android pone a la repetición que lo cruza.

### 2.7 Panel de control

Deslizante desde abajo con pulsación larga. Mientras está abierto, la presentación se pausa; al cerrarse, cuenta atrás de 3 · 2 · 1 antes de reanudar, para que el usuario recoloque la mirada. Sin esa cuenta atrás se pierden dos o tres palabras cada vez que se toca un ajuste. Los diálogos de salir y de atajos hacen lo mismo: paran la presentación y el reloj, y el tiempo que están abiertos no cuenta como tiempo activo (G16, fase 1).

```
┌───────────────────────────────────────┐
│  ──                                   │
│  Velocidad      −25  420 WPM  +25     │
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

- Los botones de velocidad llevan el paso real, el que congeló la sesión (`wpmStep`), no un 25 fijo; el deslizador solo enseña dónde está la velocidad, que se cambia a pasos como con los gestos. Junto al pedido sale el WPM que resulta cuando no coinciden (G21, fase 1).
- Cambiar el WPM no cambia de sesión ni de bloque: abre un tramo dentro del bloque (G1 revisado, §7).
- ORP, guía central, temporización, tamaño y tema los congela el snapshot. Se pueden cambiar desde aquí, pero hacerlo cierra la sesión como incompleta y abre otra en la misma palabra y a la misma velocidad, con el texto medido de nuevo; el panel lo avisa (G12, fase 1).
- **Ajustes completos** abre §9. Al volver, lo que congela el snapshot, incluidos el tope de WPM, el paso y la vibración, pasa por G12; el WPM mínimo y las teclas de volumen se aplican sin cambiar de sesión (G22, fase 1). **Terminar** pide la misma confirmación que el botón atrás.
- La guía central solo sale con ORP activo. Palabras por fijación y nivel de guía llegan con la fase 4. Sobre una página (modo 5) salen fijaciones por renglón en vez de palabras por fijación, y no salen ni la guía central ni el tamaño (G79).
- **También se abre al pausar** (doc. 10 §107d, fase 4): la pausa enseña, bajo «En pausa · toca para seguir», un botón «Abrir el panel». La «d» se leyó como la pulsación larga **y** un botón que aparece con la pausa, no como abrir el panel en cada pausa: un panel se cierra con la cuenta atrás de 3 · 2 · 1, y §2.1 deja a propósito un punto de 1 s tras un toque, así que cada pausa costaría tres segundos (G91).

---

## 3. Los diez modos

| # | Modo | Qué hace | Mide |
|---|---|---|---|
| 1 | **Lectura convencional** | Texto maquetado, cronometrado, con marcapasos opcional (otro modo, §2.4) | WPM real, comprensión, marcas de relectura (no son retrocesos: no hay ←, doc. 03 §2.4) |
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

**Lo que fijó la fase 5** (doc. 09 §12). La tabla vive como datos en `LevelTable` (`:engine:adaptive`), y cada nivel acumula las palancas de los anteriores: el 3 es «grupos de 2 y guía 2», el 5 «grupos de 3 y guía 1», y así hasta el 9. Las reglas que la tabla no decía:

- **Cuentan solo las sesiones del programa** (`plannedBy = LEVEL_PROGRAM`) con comprensión medida y dentro del análisis. Una sesión libre del mismo nivel no cuenta (doc. 10 §90b y §118b), y un sondeo del adaptativo (doc. 04 §6.5) tampoco: lee al 115 % del techo a propósito, y contarlo castigaría al lector por un experimento del controlador.
- **El criterio se acumula dentro del nivel; no pide sesiones seguidas.** Con el adaptativo apuntando al 85 % y seis ítems por sesión, «≥ 85 %» es seis de seis, que ocurre en un 38 % de las sesiones en el objetivo: exigir seguidas las cuatro del nivel 4 costaría unas 78 sesiones, y las tres de los niveles 1–3, unas 28 (con p = 0,85⁶ ≈ 0,38 por sesión). El simulador de doc. 04 §6.5 lo mide (🟦, lectores sintéticos): de mediana, 5 · 5 · 6 · 7 · 5 · 6 · 6 · 7 sesiones por nivel desde el primer día —unas 47 hasta el nivel 9— y 7 · 6 · 7 · 12 · 5 · 7 · 6 · 6 en régimen, unas 56.
- **Bajar** (doc. 10 §91b): tres sesiones del programa **seguidas** por debajo del 70 % bruto, y solo como propuesta. La app no baja sola; y tras bajar no vuelve a subir sola aunque el nivel superior siga superado: se sube a mano, solo a niveles ya desbloqueados.
- El nivel 6 cuenta géneros distintos del texto (`TextGenre`, no la familia del bucket). El nivel 7 exige una prueba de transferencia, que llega en la fase 8: hasta entonces el veredicto dice qué falta y el 8 no se abre; no se salta.
- Los umbrales se comparan con la comprensión **bruta** (doc. 10 §175a).
- «Palabras frecuentes» del nivel 1 no está modelada: el nivel 1 es el punto de partida y no filtra los textos por su léxico.

**La sesión del programa** («Entrenar», `PlanProgramSession`) es **un solo bloque** en el modo 5 —fijaciones guiadas sobre la página— con la guía del nivel y el texto que el nivel pide (congela también las palabras por fijación del nivel, aunque el modo 5 no las use: las usará el bloque de grupos), y al terminar va derecha al cuestionario; la sesión de varios bloques de §7.1 llega en la fase 6 (decidido el 23-09-2026). Qué texto pide cada nivel:

- **Niveles 1–5**: un trozo no leído —el siguiente del texto leído más recientemente sin terminar, y si no, de uno no empezado—, del tamaño que pongan los ajustes (doc. 10 §68d): no se filtra por las 400–600 palabras de la tabla, porque el último trozo de un texto casi siempre es más corto.
- **Niveles 6–9: «texto completo» es un texto cuyo cuerpo entero es un solo trozo.** El rango de palabras (600–900; 1.500 o más) y la dificultad se miden sobre él. Así el lector y el cuestionario, que leen y preguntan por trozos, no cambian, y los textos del corpus curado —un segmento cada uno— valen tal cual. Un texto de dos trozos no es completo aunque sume las palabras; uno propio lo es si al trocearlo el máximo del trozo de Ajustes era mayor que el texto. Si no hay ninguno, «Entrenar» dice qué hace falta.
- **Nivel 9**: dificultad **por encima** de 0,65, estricto, como la tabla.
- Se excluyen los textos reservados para la línea base o la transferencia, los quitados, los terminados y los leídos enteros antes de haber trozos; en los niveles con variedad de géneros se prefiere un género que todavía no cuente.
- **La palanca «grupos de N» (niveles 2 y 4) no actúa en el modo 5**, donde las zonas las decide el número de fijaciones por renglón. Actuará en el bloque de grupos de la sesión de varios bloques, en la fase 6; hasta entonces «Entrenar» y el perfil lo dicen, y dicen qué aplica esta sesión: la guía y el texto del nivel.
- En una sesión del programa el panel y los atajos no ofrecen cambiar la guía ni las palabras por fijación: las fija el nivel. Una sesión del programa retomada sigue siéndolo, con su nivel y su papel.
- El WPM de partida sale del objetivo del bucket (`SuggestedStart`), acotado a los límites de Ajustes, o del sondeo que anunció el último ajuste; sin estado, del WPM inicial de Ajustes. Se enseña con su procedencia: es una consigna, no un resultado (doc. 10 §179a).

El perfil enseña el nivel vigente con su palanca y su criterio en palabras, la línea base («sin hacer»: además de A5 faltan la entrada que abre una sesión de línea base —el modo 1 con `origin = BASELINE` y el cuestionario con `purpose = BASELINE`— y el caso de uso que, al cerrarla medida, escribe `baselineWpm`, `baselineComprehension` y `baselineMeasuredAt` en el perfil; doc. 09 §10), los totales (sesiones, minutos, palabras) y la mejor comprensión, y la lista de los nueve niveles con su estado; «Elegir» solo entre los desbloqueados. **No enseña el mayor WPM registrado**: su comprensión es de otra sesión (regla 2).

### 6.1 Qué cambió al adoptar esta tabla

La tabla anterior movía dos o tres palancas a la vez en los niveles 2, 5 y 7, contra su propia regla, y fijaba el WPM en los niveles 2 y 5, donde chocaba con el adaptativo (doc. 09 §7.5, hueco H11). Respecto a ella se pierden dos cosas:

- la **"mayor densidad"** del nivel 7, que no estaba definida en ninguna parte;
- el nivel 9 como **"velocidad alta con comprensión ≥ 85 % en texto nuevo"**, que pasa a ser tarea del adaptativo dentro de cada nivel: es él quien busca la velocidad sostenible, y el nivel solo fija el material y la guía.

---

## 7. La sesión de entrenamiento

**Sesión, bloque y tramo.** La sesión congela una configuración (`SessionConfigSnapshot`) y un texto. El bloque es la unidad del plan (§7.1, doc. 02 §2.2). Cambiar el WPM no abre otro bloque: abre un *tramo* dentro de él (`block_segment`), en el mismo ítem y con su WPM nominal; muestras y eventos llevan su `segmentIndex`, y el bloque agrega el jitter de sus tramos (G1 revisado, fase 1). Cambiar un ajuste que congela el snapshot —desde el panel, con un atajo o en Ajustes— cierra la sesión como incompleta y abre otra en la misma palabra y a la misma velocidad (G12). Pasar a segundo plano es un punto de guardado: el bloque en curso se guarda con la sesión abierta y otro sigue en el mismo ítem; un bloque nunca se guarda dos veces (G17).

**Retomar** (doc. 10 §103b+d). Una sesión que quedó abierta, porque la app pasó a segundo plano y el sistema la cerró, se ofrece en Inicio (§8) durante los 30 minutos siguientes a su comienzo (cuentan desde `startedAt`, no desde la interrupción; doc. 03 §2.3); pasado ese plazo se cierra como incompleta y no cuenta para las estadísticas. Salir con el botón atrás o con «Terminar» la cierra en el acto, también como incompleta. La sesión retomada se presenta con **su** snapshot, no con los ajustes de ahora, y arranca a la velocidad de su último tramo guardado. Si la tasa de refresco cambió, se cierra y otra empieza en la misma palabra; si ahora está activo el ahorro de batería, queda marcada como si lo hubiera estado al empezar (G18, fase 1).

**Completa** solo si se vio todo el texto. Un salto hacia delante deja palabras sin ver: la sesión queda incompleta y fuera del análisis (G18).

En la fase 1 todas las sesiones son libres (`plannedBy = FREE`, sin nivel) y no cuentan para niveles ni series (doc. 10 §168). Mientras valga G12, cada sesión tiene una sola configuración y un solo texto. Los bloques 4 y 5 de §7.1, que difieren en ORP y en texto, necesitan configuración y texto por bloque: llegan en la fase 6 (decidido el 23-09-2026, al cerrar la fase 5: el lector no sabe leer un bloque dentro de una sesión ya abierta, y la sesión de varios bloques se hace junto a la completa de 27 minutos), y los bloques anteriores se rellenan copiando los de su sesión (decidido el 19-09-2026).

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

**Cómo quedó en la fase 5** (doc. 09 §12). No son deslizadores sino **once celdas seleccionables**, de 0 a 10, sin ninguna marcada hasta el primer toque: un `Slider` de Material tiene siempre marcador, y TalkBack lo lee como un valor («0 %») aunque nadie lo haya tocado, que es justo el registro que se quiere evitar. «Guardar» se activa cuando están todas las escalas que se piden: las cuatro en todos los modos mientras no exista la sesión corta de §7.2, y la subvocalización (doc. 01 §2.8) en las familias palabra a palabra y grupos, que presentan una palabra o un grupo cada vez. Si guardar falla, se conserva lo respondido y se dice. Atrás pregunta: la sesión sigue cerrada, y su ajuste se hará más tarde, sin fatiga.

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

Hasta la fase 3 no hay preguntas, y el resumen es el del texto leído: «Texto terminado» o, si la sesión no quedó completa, «Lectura interrumpida». Enseña el WPM real y, justo debajo, la comprensión, que dice «sin medir»: ningún WPM de resultado sale sin su comprensión (doc. 00 P1, doc. 10 §179a). Después, el WPM pedido —la media de los pedidos ponderada por el tiempo nominal de cada tramo (G19)—, palabras, tiempo activo, retrocesos y si el timing fue válido, con su jitter p95 (fase 1).

**Cómo quedó en la fase 5** (doc. 09 §12). El resumen con «Qué cambia» es una pantalla aparte, detrás del cuestionario y de la fatiga, y enseña, de arriba abajo: la cabecera (título del texto y «modo · género · nivel»; sin número de sesión), los tres números de doc. 10 §123 o «sin medir», los retrocesos por cada 100 palabras (solo en los modos del lector RSVP: el modo 1 no los mide) y la fatiga declarada; después **«Qué cambia»**: el objetivo antes → después con una frase propia para cada motivo del controlador, con los números que usó —«tres sesiones seguidas con la comprensión en el 90 % o más»—, y una frase neutra para un motivo que esta versión no conozca; la velocidad sostenible con su ± y el objetivo de comprensión al lado, o por qué no la hay (la curva empieza con 8 observaciones y se dice cuántas lleva; o el objetivo no se alcanza a ninguna velocidad en este modo y género); el sondeo anunciado, si lo hay; el consejo de fatiga con el dato de Benedetto et al. (2015), de 8,5 a 4,67 parpadeos por minuto; los consejos contra la meseta en su orden; y el nivel, con «x de n sesiones ≥ Y %», los géneros y la prueba de transferencia que falta, el nivel desbloqueado y la propuesta de bajar con dos botones. Una sesión cuyo modo no tiene familia dice que no tiene ajuste. Si el ajuste no se puede calcular, lo dice, y distingue si falló esta sesión o una anterior, que va antes por el orden del historial. **Pendiente:** el par «RSVP sin ORP · con ORP», que necesita la sesión de varios bloques (fase 6); la barra «Objetivo 85 %» y «Ver detalle», que no están.

Desde la **fase 2** lo que se termina es un trozo, y el título lo dice: «Trozo terminado», no «Texto terminado», que sería decir de más. El resumen ofrece además **Siguiente trozo** y **Repetir este trozo** (doc. 05 §5.3), cada uno en una sesión nueva. Cuál es el siguiente se consulta **después** de pintar el resumen, para que lo leído no espere a una consulta, y su botón ocupa su sitio desde el principio, vacío mientras no se sepa: si apareciera después, empujaría hacia abajo a «Repetir este trozo» y a «Terminar» con el dedo ya en camino. El hueco vacío ni se ve, ni se toca, ni lo lee TalkBack.

---

## 8. Inicio y dashboard

En la fase 1 el inicio hacía de biblioteca: tres entradas y, debajo, los textos guardados. Desde la **fase 2** el inicio deja de hacer de biblioteca y lleva a ella; el dashboard de §8.1–8.3 llega en la fase 7 (doc. 08 §8). De arriba abajo:

- **Entrenar** (fase 5): la primera tarjeta, con «Nivel N · palanca», que lleva al plan de la sesión del programa (§6).
- **Retomar**: si hay una sesión abierta que empezó hace menos de 30 minutos, una tarjeta con el título del texto, las palabras leídas y el botón para seguir (doc. 10 §103d, §7).
- **Seguir leyendo**: el trozo que toca del texto leído más recientemente que no esté terminado, con su capítulo y su posición —«Capítulo 3 · trozo 2 de 5»— y el criterio de doc. 10 §70d. Empieza una **sesión nueva**, que no es lo mismo que retomar la que quedó abierta: si el texto es el mismo, pueden salir las dos tarjetas, y dicen cosas distintas.
- **Biblioteca** (doc. 05 §6), **Importar un archivo** («PDF, TXT o Markdown») y **Pegar un texto**: título, texto y género, que elige el usuario al pegar porque separa las estadísticas (G6).
- **Textos recientes**: los tres últimos con su autor, si lo tienen, su género, sus palabras y su dificultad. Tocar uno abre su **ficha**, no el lector, porque desde la fase 2 es la ficha la que dice por qué trozo se lee.
- **Ajustes** (§9) y, desde la fase 5, **Perfil y niveles**, en la barra superior.

Recién instalada, la app dice: «Pega un texto o importa un archivo para empezar». El inicio no enseña ningún WPM.

«Seguir leyendo» solo propone **textos troceados**. Los de la fase 1, guardados sin trocear, no salen ahí porque no hay trozo que proponer: se abren desde su ficha o desde los textos recientes, y es el lector quien los trocea al entrar.

**La biblioteca y la ficha de cada texto** están en doc. 05 §6, con la ingesta que las llena, y no se repiten aquí. Lo que es de esta sección: la búsqueda va bajo la barra superior y no dentro de su título —un campo de texto en una barra de 64 dp queda apretado—, y los filtros se despliegan desde una acción de la barra. Cada acción de la ficha que puede fallar —trocear un texto de la fase 1, quitarlo, guardar el género, abrir las notas— dice qué pasó en un aviso cerrable, y ninguna deja un control desactivado; si la ficha entera no se puede leer, se dice en lugar de quedarse cargando. El motivo es concreto: una excepción en un hijo de `viewModelScope` no la absorbe su `SupervisorJob` y se llevaría el proceso.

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

- **No enseña un WPM de resultado sin su comprensión.** Ni en tarjetas, ni en gráficos, ni en resúmenes: si la comprensión no se midió, lo dice, «sin medir» (doc. 00 P1). La regla es para resultados; el WPM objetivo o en curso del lector, los controles y los ajustes sí pueden ir solos (doc. 10 §179a).
- **No felicita por subir el WPM.** Felicita por subir la velocidad **efectiva** o por desplazar la curva.
- **No muestra tendencias con menos de 5 puntos.** Muestra los puntos y dice "aún no hay datos suficientes para una tendencia".
- **No compara al usuario con nadie.** No hay medias de otros usuarios, no hay percentiles, no hay tabla de clasificación. Este es un instrumento N=1.
- **No oculta los resultados incómodos.** Si RSVP sale peor que la lectura convencional, la tarjeta lo muestra con la misma prominencia que si saliera mejor.

---

## 9. Ajustes

Ocho secciones, todas plegadas al entrar, con valores por defecto sensatos para que nadie tenga que entrar nunca. Cada una llega con la fase que la usa (doc. 08 §8); en la fase 1 están la 1, la 2, la 3 y la 5:

1. **Velocidad y controles** — WPM mín./máx./inicial, paso, teclas de volumen (doc. 10 §100b) y vibración (§101b). *Fase 1.*
2. **Temporización** — constante/natural, duración mínima, tope relativo a la duración base, peso de la longitud y de las sílabas, pausas por coma/punto y coma/punto/párrafo, extra por palabra rara y extra por cifra (`numberExtraMillis`, §46d). *Fase 1.*
3. **ORP** — activar, estrategia (una de las cuatro, o el par A/B, que alterna por frase), proporción, desplazamiento e índice máximo de la personalizada, las dos estrategias del par, guía central. *Fase 1.*
4. **Agrupación** — palabras por fijación, estrategia, fijaciones por línea, nivel de guía. *Fase 4.*
5. **Apariencia** — tema del lector, fuente, tamaño, espaciado entre letras, márgenes y tema fuera del lector (el del sistema, claro, oscuro o alto contraste, que fuera del lector es el oscuro sin colores dinámicos). La fila de fuente solo ofrece las empaquetadas (§1.2). *Fase 1.*
6. **Entrenamiento** — tamaño del trozo de lectura, mínimo y máximo de palabras (doc. 10 §68d). *Fase 2.* Duración de sesión, objetivo de comprensión, umbrales del adaptativo, fórmula de velocidad efectiva y número de preguntas. *Fases 3, 5 y 6.*
7. **Datos** — exportar, importar, borrar, tasa de muestreo del timing, informe de diagnóstico. *Fase 7.*
8. **Avanzado / experimental** — LLM remoto (con su aviso), LLM en dispositivo, eye tracking. *Fases 9 y 10.*

No hay colores personalizados ni color de ancla propio: los colores salen del tema, con un ancla por tema ajustada a su fondo (§1.1), y la sesión congela los cuatro colores del tema en que se leyó.

Cada ajuste con una línea de explicación. Los que afectan a la comparabilidad entre sesiones —temporización, ORP y los de Apariencia que se ven dentro del lector— llevan un aviso: *«Cambiar esto hace que tus sesiones anteriores no sean directamente comparables con las nuevas.»* Una nota encima de las secciones lo resume. El tope de WPM, el paso y la vibración también los congela el snapshot (regla 6), aunque la pantalla no les pone el aviso, y cambiarlos a mitad de lectura pasa igual por G12 (§2.7).

**El tamaño del trozo no lleva ese aviso**, y no por descuido: no cambia la presentación y no va al snapshot, porque cada segmento guarda sus propias palabras y es eso lo que el análisis compara (doc. 03 §3). Lo que sí dice la pantalla es a qué textos se aplica: *«Se aplica a los textos que importes a partir de ahora; los que ya tienes conservan sus trozos»*, que es la consecuencia de no volver a trocear un texto con trozos leídos (doc. 03 §2.1). Las dos filas avanzan de 50 en 50 palabras y se acotan entre sí con los límites de doc. 03 §3. «Restaurar» de una sección solo restaura los ajustes que esa sección tiene en pantalla: en Entrenamiento, hoy, el tamaño del trozo y nada más.

Los ajustes se guardan y se leen siempre coherentes (`UserPreferences.coherent()`): WPM mínimo por debajo del máximo, el inicial entre los dos, y `minWordMillis < 60 000 / maxWpm`, que es la condición para que la renormalización tenga solución (doc. 04 §2.2). En pantalla, cada límite se acota con sus vecinos. Los ajustes decimales avanzan por pasos y se cuantizan a dos decimales: sumar 0,05 diez veces en coma flotante no da 0,5, y ese valor iría al snapshot (G22, fase 1).

Botón **«Restaurar»** por sección, que vuelve a los valores por defecto de esa sección y deja el resto como está. El **perfil de ajustes** que se puede guardar con nombre (útil para experimentos: "config A", "config B") no está en la fase 1.

**Diagnóstico**, al final y sin «Restaurar» porque no es un ajuste: abre el bloque de calibración de doc. 08 §7, 200 palabras a 400 WPM con una marca de alto contraste que alterna en cada ítem. No deja sesión, y su informe va a logcat con la etiqueta `LectioTiming`. También se abre por `adb` con `lectio://calibration`, nombrando la actividad y con `--activity-clear-task` (G24, doc. 08 §7): el manifiesto no declara el esquema. Ocupa el sitio del «modo depuración de timing» que la versión anterior ponía en la sección 8. La comparación con una grabación a 240 fps queda para quien quiera hacerla: la fase 1 se verificó con el registro interno (decidido el 19-09-2026, doc. 08 §7).

---

## 10. Accesibilidad e internacionalización

- Todos los controles con `contentDescription`; el lector es navegable con TalkBack fuera de los bloques de presentación (durante un bloque, TalkBack y RSVP son incompatibles por naturaleza, y la app lo dice al detectarlo).
- Tamaño de fuente independiente del sistema **dentro del lector** (donde el tamaño es una variable experimental), pero respetando el del sistema en el resto de la app.
- Respeto a `prefers reduced motion`: sin animaciones de transición. Dentro del lector nunca hay animaciones, con o sin esa preferencia.
- Objetivos táctiles de 48 dp mínimo fuera del lector.
- **Cadenas en ES y EN desde el primer día.** `values/strings.xml` (es) y `values-en/strings.xml`, en `:core:i18n`, con pluralización correcta. Las claves llevan prefijo de pantalla (`reader_panel_speed`) y hay un test que verifica que ninguna clave esté sin traducir en ninguno de los dos idiomas.
- **Texto grande.** Cada pantalla que no sea el lector lleva al menos una captura con el tamaño de letra del sistema al 200 % (doc. 10 §156b), donde se comprueba que los controles siguen alcanzables y que lo que no cabe rueda en lugar de cortarse: por eso la búsqueda, el panel de filtros y la lista de la biblioteca son una sola lista que rueda, y por eso los títulos de las barras van a una línea con puntos suspensivos. Se emula en el test con la densidad, porque la escala de fuente no es un cualificador de recursos de Android y no se puede pedir con un `@Config`.
- **Lo que cambia sin tocar nada se anuncia.** Lo que la pantalla escribe por su cuenta —«Recalculando…» mientras la revisión se vuelve a evaluar (doc. 05 §4)— va como región activa cortés, para que TalkBack lo lea al aparecer. Una barra de progreso muda no dice nada a quien no la ve.
- **Pluralización.** Los recuentos que acompañan a un número van en `<plurals>` y no en una cadena con `%d`: «0 de 1 trozos» no es español. Y los números llevan separador de miles, que en español y en inglés no es el mismo: «2.816 palabras», «2,816 words». Los dos tests de las cadenas —el de traducción y el de las frases prohibidas— **entran en los plurales** desde el 20-09-2026, con la clave `nombre#quantity`: la fase 2 estrenó dieciséis, y hasta entonces una frase prohibida o una forma sin traducir pasaban el CI si estaban dentro de un `<item>`. Comprobado con mutación: una de las ocho frases de doc. 00 §4 metida en un plural rompe el build. Los dos tests leen además los `strings.xml` de **todos** los módulos, declarados como entradas de su tarea, porque si no un cambio de cadenas en otro módulo salía de la caché sin comprobarse.
- **Sin biblioteca de iconos.** Los glifos que hacen de icono (la «×» de borrar la búsqueda, el «✓» de un trozo leído, los chevrones) son cadenas traducibles con su descripción aparte, no imágenes: es lo que ya hacía la fase 1 y evita meter una dependencia de iconos por cuatro glifos.
- El motor lingüístico (sílabas, léxico, palabras funcionales) está tras una interfaz `LanguageProfile` con implementación `SpanishProfile` y hueco para `EnglishProfile`. La interfaz ES/EN no significa que el entrenamiento en inglés esté afinado: al añadirlo, habrá que traer una lista de frecuencias y un contador de sílabas propios del inglés, y la app avisará de que el perfil inglés es preliminar.
