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

**Leyendo de corrido** (fase 9, §2.8) esa línea dice otra cosa: **dónde va la lectura en el libro**, «La memoria · página 132 de 300 · 44 %», y si el trozo abre un capítulo con título, el título va en grande encima del ancla. Sale igual, solo en la primera cuenta atrás de cada trozo, y durante la presentación tampoco hay nada: ni título, ni porcentaje.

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
- **Lo que se mide es el tiempo de quien lee** hasta «he terminado», con o sin marcapasos, con `nanoTime` y sin el rato en que quien lee no está: la app en segundo plano (doc. 10 §104b), el diálogo de salir abierto y la ventana sin foco —la cortina de notificaciones, un diálogo del sistema—, que se suman y paran también el marcapasos (§2.7). Al volver no hay 3 · 2 · 1: el texto no se mueve.
- **«He terminado» sale al llegar a la última página.** Antes, terminar en la primera de tres guardaba el trozo entero en el tiempo de una página. Atrás pregunta, y salir sin terminar cierra la sesión como incompleta. **Una sesión del modo 1 no se retoma**: su cronómetro no se puede reanudar.
- La sesión congela lo que el modo aplica: una fijación por renglón, una palabra por fijación, guía 0, o el renglón resaltado con marcapasos, y el marcapasos con su velocidad. Así el modo 1 es, en sus datos, el modo 5 con una fijación y guía 0.
- Con TalkBack, la página se lee como texto y tiene sus acciones: pasar página y marcar relectura.
- La medida de 60–70 caracteres no se cumple en un móvil: en 411 dp a 18 sp salen unos 45 (G58, fase 3).

**Cómo quedó en la fase 6:**
- **Texto continuo en dos columnas** (doc. 10 §119c; la variante de §4.1). Es el modo 1 con la página partida en dos columnas estrechas, la maquetación de periódico: la misma medida de la página, dividida por un hueco de un cuadratín de la letra (18 dp 🟦), unos 18 caracteres por renglón en un móvil de pie. Se leen como en el papel, la izquierda de arriba abajo y después la derecha, y ningún renglón se parte entre dos columnas. El hueco entre dos párrafos no abre una columna ni una página —se queda, sin nada que ver, al final de la anterior—: si no, la columna de la derecha empezaba un renglón más abajo que la izquierda. Vale también para las páginas de una columna de los modos 1 y 5. Se guarda con el modo 1, y lo que la separa de él es su configuración congelada, `columnCount = 2` (`readsInColumns`, en `:domain`): mide lo mismo —el tiempo hasta «he terminado» y las marcas de relectura, con la primera palabra de la página a la vista, que abre su columna izquierda— y va a las preguntas como él. Va **sin marcapasos**, pida lo que pida la navegación: con él sería `CONVENTIONAL_PACED`, que comparte bucket con el modo 5 del programa, y un sondeo en columnas estrechas movería el objetivo de los pasos del nivel. Y **no alimenta la curva del adaptativo**, como la transferencia (doc. 09 G98): comprueba si lo entrenado se transfiere a otra maquetación, y con renglones de unos 18 caracteres su velocidad no es la de la página libre del modo 1. Se abre desde **Ejercicios** y **no es un paso de ningún plan**: ni la completa ni la corta la programan, así que `BlockKind.COLUMNS` no lo emite nadie —el anfitrión sabe nombrar un paso así y `StepRoutes` abrirlo, pero el día que un plan lo programe hay que revisar lo que la sesión dura (§7.2)—. La línea base lee siempre una columna, pida lo que pida la navegación: es la condición de control.
- **Un paso de una sesión con plan** (la línea base, §6): el modo 1 se presenta con lo que el plan congeló, «he terminado» cierra el paso —no la sesión— y vuelve al anfitrión, y salir cierra la sesión entera. El cronómetro tampoco se retoma aquí: un paso interrumpido se vuelve a leer desde el principio.
- **Y esa relectura queda fuera de la medida.** Al abrir la lectura el paso queda **empezado**, así que una pasada posterior sabe que el texto ya se vio. La segunda lectura se guarda igual —sus palabras, su tiempo y sus marcas son lo que pasó—, pero el paso se cierra **incompleto y fuera del análisis**, y las preguntas de ese texto se saltan porque su lectura no está hecha. Media lectura contamina el texto (doc. 10 §84b) y dar por limpia una relectura sería afirmar lo que no se midió (doc. 00 P1); en la línea base, además, el texto reservado ya está gastado. Si la marca de empezado no se puede escribir, la pasada se trata como relectura: se prefiere perder la medida a darla por limpia. Lo decide la pantalla del modo 1, que es quien sabe si el texto ya se había visto.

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

Implementado con `onPreviewKeyEvent` en el contenedor del lector. Los atajos de símbolo (`+`, `-`, `?`) se resuelven por el carácter que produce la tecla, no por su código; los demás (flechas, espacio, `ESC`, `R`, `O` y los botones de volumen), por código. En la distribución española `?` es Shift más la tecla que Android llama `MINUS` (la del apóstrofo) y `+` sale de `RIGHT_BRACKET`: decidir por código hacía que pedir la lista de atajos cambiara el tamaño de letra y, con él, la sesión (G15, fase 1). `G` y `1`–`9` llegan con la fase 4. `O` y `+`/`-` cambian ajustes que congela el snapshot, así que abren sesión nueva como el panel (§2.7) —**en un paso de una sesión con plan no hacen nada**, como el panel: ni esos dos, ni `G`, ni `1`–`9`, y en los dos pasos del par tampoco `↑`/`↓` (§2.7 y §7)—. `←` se decide al soltarla o al hacerse larga, no al pulsarla (doc. 10 §39d, fase 4): corta retrocede una frase y larga, en cuanto lo es, un párrafo, una sola vez por mucho que se repita. Larga es el tiempo de pulsación larga del sistema, o la marca `FLAG_LONG_PRESS` que Android pone a la repetición que lo cruza.

### 2.7 Panel de control

Deslizante desde abajo con pulsación larga. Mientras está abierto, la presentación se pausa; al cerrarse, cuenta atrás de 3 · 2 · 1 antes de reanudar, para que el usuario recoloque la mirada. Sin esa cuenta atrás se pierden dos o tres palabras cada vez que se toca un ajuste. Los diálogos de salir y de atajos hacen lo mismo: paran la presentación y el reloj, y el tiempo que están abiertos no cuenta como tiempo activo (G16, fase 1).

**Perder el foco cuenta como no estar, y no solo pasar a segundo plano.** La cortina de notificaciones bajada o un diálogo del sistema encima dejan la app visible y sin foco, y hasta entonces el reloj seguía corriendo con nadie leyendo. Ahora, en el lector RSVP, la ventana sin foco da **la misma pausa automática** que el segundo plano —presentando, para el reloj; en la cuenta atrás o en la fijación, también, para que al volver haya 3 · 2 · 1 y no arranque de golpe—, sin punto de guardado, que es lo propio del segundo plano. Con un diálogo del propio lector o con el panel abiertos no hace nada: son ventanas, quitan el foco al abrirse y ya pararon el reloj, y al cerrarse dan su cuenta atrás; así un segundo plano que llega tras perder el foco tampoco registra una segunda pausa. En el **modo 1**, donde el tiempo **es** la medida, las tres causas se suman y se descuentan igual: la app en segundo plano, el diálogo de salir abierto y la ventana sin foco. El cronómetro y el marcapasos se paran al aparecer la primera y siguen al irse la última, así que volver del segundo plano con el diálogo todavía abierto no vuelve a contar; y aquí no hay 3 · 2 · 1, porque el texto no se mueve y quien lee sigue donde lo dejó. Sin esto, una llamada de cinco minutos en mitad de un trozo de dos minutos guardaba 71 WPM como lectura de control, y al volver el resalte del marcapasos saltaba los renglones que no había marcado.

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
- **En un paso de una sesión con plan, nada de esto se ofrece** (fase 6, `StepLocks.lockedByPlan`; §7). No hay G12: cada paso se presenta con lo que el plan le congeló al empezar la sesión, así que el panel no enseña ORP, guía central, temporización, tamaño, tema, palabras por fijación, fijaciones por renglón ni nivel de guía —y dice por qué—, los atajos y los gestos que los piden no hacen nada, y **volver de Ajustes no reabre nada**: lo cambiado vale para la sesión siguiente. En los **dos pasos del par** tampoco se cambia la velocidad, que es la condición de la comparación (§7.1); en los demás pasos de lectura, sí. Lo que el panel conserva es la velocidad (o la nota de por qué no se puede cambiar), los minutos y el texto del paso, «Ajustes completos» y «Terminar», que aquí cierra la **sesión entera** (§7).
- **Ajustes completos** abre §9. Al volver, lo que congela el snapshot, incluidos el tope de WPM, el paso y la vibración, pasa por G12; el WPM mínimo y las teclas de volumen se aplican sin cambiar de sesión (G22, fase 1). **Terminar** pide la misma confirmación que el botón atrás.
- La guía central solo sale con ORP activo. Palabras por fijación y nivel de guía llegan con la fase 4. Sobre una página (modo 5) salen fijaciones por renglón en vez de palabras por fijación, y no salen ni la guía central ni el tamaño (G79).
- **En un bloque de un experimento no hay fila de velocidad en absoluto** (fase 8, doc. 10 §179c): ni la cifra, que no se enseña mientras el experimento mide, ni los botones, porque la velocidad **es** la condición que congeló el preregistro. En su sitio va una frase que dice las dos cosas. El detalle y el porqué, en §8.4.
- **Leyendo de corrido** (fase 9, §2.8), arriba del todo, dónde va la lectura en el libro —capítulo, página y porcentaje— en la palabra en que se pausó. Se lee una vez, al abrir el panel: con él abierto la presentación no corre. Es un lugar y no un resultado, así que no lleva WPM.
- **También se abre al pausar** (doc. 10 §107d, fase 4): la pausa enseña, bajo «En pausa · toca para seguir», un botón «Abrir el panel». La «d» se leyó como la pulsación larga **y** un botón que aparece con la pausa, no como abrir el panel en cada pausa: un panel se cierra con la cuenta atrás de 3 · 2 · 1, y §2.1 deja a propósito un punto de 1 s tras un toque, así que cada pausa costaría tres segundos (G91).

### 2.8 Leer de corrido (fase 9)

**Qué es.** Leer un libro propio de principio a fin **sin decidir cuánto**: al acabar un trozo empieza el siguiente dentro del mismo lector, sin navegar, sin resumen y sin preguntas, y la app lleva la cuenta de por dónde se va —capítulo, página y porcentaje—. Es lo que hace **«Seguir leyendo» sobre un texto propio**: la tarjeta del inicio (§8), el botón principal de la ficha (doc. 05 §6) y «Retomar» de una lectura libre suya (§8); y lo que abre un texto recién importado o pegado (doc. 05 §4.1). **No es un ajuste** ni va al snapshot: encadenar no cambia cómo se presenta ninguna sesión (regla 6), y un ajuste global alcanzaría también al corpus. Abrir un trozo desde la lista de la ficha y «Repetir» siguen yendo trozo a trozo, con su resumen y sus preguntas: **medir sigue a un toque**.

**Nunca va de corrido**, y lo decide el lector con el texto delante (`ContinuousReading.applies`), porque lo que llega por la navegación es una petición: un texto **curado**, porque su primera lectura gasta variantes que solo sirven como medida (doc. 06 §2.5, regla 8); una sesión **del programa** con nivel, porque su cierre va al cuestionario (§6); un **paso** de una sesión con plan; y el **modo 1**, cuya medida es el cronómetro hasta «He terminado» y que es la condición de control. Encadenan los modos 2, 3 y 4 y el 5. El 5 no tiene botón propio de corrido en esta fase: lo hereda una sesión guiada que se retoma.

**Una sesión por trozo, y la tanda.** Cada trozo sigue siendo su propia sesión (doc. 05 §5.3): la sesión es la unidad de medida y el trozo la del libro. La **tanda** es lo leído sin parar, y existe para el resumen que sale al parar o al llegar al final (§7.4). No tiene fila propia, pero sus sesiones comparten un **`sittingId`** —el id de la primera sesión que la tanda abre—, y eso es lo que la cuenta como **una sola** sesión de entrenamiento en el calendario de las pruebas de transferencia y en el eje de su gráfico (doc. 08 §4.1 y §4.3; §8.4): sin él, una tanda de 150 trozos serían 150 sesiones y dispararía de golpe la ronda que toca cada diez. Cada tanda tiene el suyo, nunca uno por libro ni el de otro día, y «Seguir leyendo» desde el resumen abre otra. Una sesión que se retoma al empezar la tanda conserva el que tenía, o ninguno, y entonces cuenta aparte.

**Entre dos trozos**, la cuenta atrás de siempre y nada más: el reloj arranca al terminarla, no hay ningún `delay` nuevo (regla 4) y el trozo siguiente se prepara cuando el anterior ya no presenta (doc. 02 §5). Sobre ella, en lugar de «Capítulo 3 · trozo 2 de 5» (§2.1), **dónde va la lectura en el libro**, en la palabra por la que se empieza: «La memoria · página 132 de 300 · 44 %», con lo que se sepa —sin mapa de páginas (doc. 05 §5.4), «La memoria · 44 %»; sin capítulo, «Página 132 de 300 · 44 %»; sin ninguno de los dos, «Vas por el 44 %»—. El **porcentaje es una posición** y no cuánto se ha leído: por palabras, redondeado hacia abajo y 100 solo al terminar; con trozos leídos fuera de orden no coinciden, y por eso la plantilla sin capítulo ni página dice «Vas por el» y no «leído». El **capítulo** es la etiqueta de su título tal como la guardó el libro —«Parte I · Capítulo 1»—, no un ordinal, y sin título no se nombra. La **página** es la del PDF original, que no es la numeración impresa. Si el trozo **abre un capítulo con título** y se empieza por su primera palabra, el título va en grande, centrado encima del ancla, que es donde va a salir la primera palabra: es la única señal de un capítulo nuevo cuando no hay resumen entre trozos. Como todo lo de antes de empezar, no se mueve ni se anima y desaparece con la cuenta atrás. Los avisos de antes de empezar salen una vez por lector, no en cada trozo.

**La velocidad.** El primer trozo de cada tanda pide su WPM al adaptativo, como cualquier lectura (§2.4), pero **sin sondeo** y con papel corriente: un sondeo se mide con preguntas, y de corrido no las hay; el anunciado queda para la próxima lectura que las tenga. Los trozos siguientes **heredan el WPM que se llevaba** al acabar el anterior: un salto de velocidad a mitad de libro no lo ha pedido nadie.

**Sin preguntas: «sin medir».** Cada sesión de un trozo leído de corrido se cierra sin comprensión. El adaptativo la recibe como no medida, así que solo mueve la fatiga (§7.2; doc. 04 §6.7), y no se programa ninguna sonda de retención, porque se programan al escribir una comprensión. Dos consecuencias que se dicen en vez de descubrirse: la lista de sesiones de las estadísticas se llena de sesiones «sin medir», una por trozo (§8), aunque las medias no las cuentan; y quien solo lea de corrido no le enseña nada al adaptativo. Es lo honesto: sin preguntas no hay nada que enseñarle.

**Parar.** Salir es un diálogo propio: «¿Parar aquí?», con «Se guarda la palabra por la que vas: «Seguir leyendo» te devuelve a ella, también otro día, mientras no leas otro trozo de este libro fuera de la lectura de corrido, como al abrirlo desde la lista. Leyendo de corrido no se mide la comprensión, así que parar no cambia ninguna medida», y los botones «Parar» y «Seguir leyendo». La promesa es condicional porque el marcador no es una columna: sale de la última lectura del libro, y leer otro trozo por otro camino lo mueve (doc. 05 §5.3). Confirmar guarda el fragmento, cierra la sesión del trozo como incompleta y enseña el **resumen de la tanda** sin salir del lector (§7.4). Salir sin confirmar —la app a segundo plano, el sistema que la cierra— es el punto de guardado de siempre (G17): la sesión queda abierta.

**El final del libro** es que no quede ningún trozo sin leer **detrás** del que se acaba de cerrar: de corrido no se vuelve al principio (doc. 05 §5.3). Si tampoco queda ninguno **antes**, el libro está terminado, y el resumen de la tanda lo dice y puede ofrecer el cuestionario del libro. Si quedan **huecos** —trozos saltados, o abiertos desde la lista y sin terminar—, el resumen dice que se ha llegado al final, **sin** «Terminado», y cuántos trozos faltan, y ofrece «Seguir leyendo», que lleva al primero sin leer desde el principio (§7.4).

**Retomar otro día.** La ventana de 30 minutos no cambia (doc. 10 §103, §7). Dentro de ella, «Seguir leyendo» retoma la **misma** sesión abierta de ese trozo, que todavía puede terminarlo —y completarlo, si empezó en su primera palabra—. Fuera, abre una sesión **nueva que empieza en la palabra exacta**: una **continuación** (doc. 05 §5.3), que hereda como vistas las palabras de antes sin contarlas, puede terminar el trozo y nunca es completa. Ampliar la ventana no servía: una sesión que durara días no describiría ni un dispositivo ni una sentada. Una continuación que se quedó abierta sin llegar a guardar ningún fragmento —el sistema mató la app en la cuenta atrás— se retoma en la palabra del marcador y no en la 0, y al encadenar, un trozo que alguien dejó a medias empieza también en su marcador: empezarlos en la 0 haría releer lo leído y retroceder el marcador.

**La cola del modelo del PC** no corre mientras el lector está en pantalla —tampoco entre dos trozos ni mientras se ve el resumen de la tanda—: corre al salir (doc. 06 §4.3).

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

La escalera adaptativa (doc. 04 §6.1) ajusta *t* o la excentricidad y devuelve un **umbral**. La progresión se detiene cuando los aciertos caen por debajo del 70 % de forma sostenida, como pide el punto 3 del encargo, y desde la fase 6 las dos partes de esa frase están precisadas (doc. 04 §8.1): **«los aciertos» son la tasa de los ensayos que mueven la escalera**, no el acierto de la pasada, y **«de forma sostenida» son dos pasadas seguidas medidas** del mismo nivel 🟦. La distinción no es cosmética: en el campo visual tres de cada cuatro ensayos van a la derecha y llevan la escalera al 80 %, mientras el cuarto va a la izquierda y se acierta cerca del azar, así que el acierto de una pasada normal ronda el 0,69 🟦 —por debajo del corte— y leído así la progresión estaría detenida siempre y nadie subiría nunca de nivel. La pasada guarda las dos cifras por separado (`drill_result.accuracy` y los recuentos `staircaseTrialCount`/`staircaseCorrectCount`, doc. 03 §2.8), el resumen enseña las dos y dice cuál decide, y **detenerse solo informa**: se sube de nivel por el umbral (doc. 04 §8.1) y nunca se baja solo. Una pasada sin ningún ensayo que mueva la escalera no tiene tasa: no detiene, y tampoco borra la parada que dejaron las dos anteriores.

**Lo que la app dice sobre estos ejercicios:** *«Estos ejercicios entrenan tu capacidad de aprovechar información fuera del centro de la mirada. No amplían tu campo visual: el campo visual no cambia con la práctica.»*

**Cómo quedó en la fase 6** (`:feature:drills`; el motor, en doc. 04 §8.1). **Ejercicios** es una lista que rueda: el calentamiento arriba, el campo visual y las columnas, y los seis de procesamiento, cada uno con su nivel —el que da la regla de niveles de doc. 04 §8.1 sobre su historial, libre y de sesiones juntos— y el último umbral que midió lo pedido con el nivel en que se midió, porque los de niveles distintos no se comparan —el de una pasada con el refresco equivocado o parada por marcados no cuenta, como en la serie del resumen, y si ninguna cuenta se dice—; con la progresión detenida, lo dice. Tocar uno abre su pasada en práctica libre, que se guarda y cuenta para el nivel del ejercicio, no para los nueve de lectura (doc. 10 §118b).

La introducción del campo visual lleva el aviso de arriba, literal y partido en dos: que estos ejercicios entrenan el aprovechamiento de lo que queda fuera del centro de la mirada es lo que la app supone y mide, 🟦; que no amplían el campo visual es lo que respalda la literatura, 🟩, con su referencia (doc. 01 §2.3: Rayner, Slattery y Bélanger, 2010). Lleva también la **distancia ojo-pantalla** (doc. 10 §115, a mano en esta fase): si no está en Ajustes se pide aquí —de 20 a 80 cm, sin valor inicial, porque uno por defecto sería inventado— y se guarda allí; si está, se recuerda («Mantén el móvil a 35 cm de los ojos durante todo el ejercicio») con un botón para cambiarla, y se dice hasta cuántos grados caben a la derecha del punto con esa pantalla y esa distancia, o que el nivel no cabe, y entonces no se puede empezar. Los grados salen de la densidad **física** (`xdpi`), no de los dp, y el ancho que se reserva por carácter es el de la «m» con la letra de los estímulos: 20 sp 🟦, fijos, que no siguen la escala del sistema (§10), porque el tamaño cambia lo que se percibe en una exposición breve y entra en la geometría congelada. El punto de fijación va al 35 % del ancho; la sonda, a la excentricidad de la escalera, y tres de cada cuatro ensayos a la derecha. La pregunta es «¿Qué palabra apareció a la derecha?» (o «a la izquierda») con cuatro opciones de 48 dp. La máscara es un rayado dibujado sobre el sitio de cada palabra, no un carácter, que dependería de la fuente.

Cada ensayo se mide y se coloca en segundo plano **antes** de presentarse, y se presenta con el bucle de fotograma de `:core:ui`, el mismo del lector: la pantalla solo dibuja la fase que devuelve el ensayo (fijación, estímulo, máscara), sin recomponer ni animar nada. El tiempo de respuesta se mide con `nanoTime` desde el fotograma en que terminó la máscara. Toda la pasada va a pantalla completa, encendida y con el modo de más refresco, para que el periodo que se lee al pulsar «Empezar» sea ya el del modo pedido. **El bloque dura como mucho los minutos que el plan puso al paso** —3 min el campo visual de la sesión completa (§7.1), 2 min el paso que rota en la corta (§7.2)—, los mismos que el anfitrión anuncia; se mira al responder y la pasada se cierra con lo hecho. Un paso sin minutos, de una sesión migrada, se queda con los 3. **En la práctica libre no hay tope** 🟦: la escalera para sola, hacia los 50 ensayos, y un tope la cortaría antes de tener reversiones para un umbral. **Salir pregunta, y pasar a segundo plano abandona la pasada**: no se guarda nada, el ejercicio se repite entero y la pantalla lo dice. Pedir salir detiene el ensayo en pantalla; si se sigue, ese ensayo queda marcado por la pausa y se repite con otro estímulo, sin preguntar nada.

El **resumen** enseña, de arriba abajo: el umbral en su unidad —«3,5°»—, o, si toca un extremo, «≤ 17 ms» o «≥ 12 cifras» con qué significa ese límite («es un límite, no una medida»), o «sin umbral» con cuántas reversiones contaron; qué es un umbral (lo que se resuelve con un 80 % de aciertos, comparable entre pasadas del mismo nivel); los aciertos entre los ensayos no marcados y, aparte, los de la izquierda, que no mueven la escalera; los ensayos repetidos, separando los que se repitieron por un fotograma de más o de menos de los que se detuvieron a mitad —pedir salir, la cortina de notificaciones—, que no dicen nada de la pantalla (P3); el tiempo medio de respuesta, sin el rato con el diálogo de salir abierto o sin el foco; si se acabó el tiempo del bloque, si la pasada se paró por demasiados repetidos —achacado a la pantalla o a las paradas, según cuáles fueran más— o si su refresco medido no era el declarado —y entonces la pasada no cuenta para el nivel—; la distancia con que se midió; la serie de umbrales del mismo ejercicio y nivel —y, en el campo visual, del mismo método de distancia—, en puntos y en números, los puntos a escala desde cero y no estirados entre el menor y el mayor, y con lo mejor siempre arriba, con «Aún no hay datos suficientes para una tendencia» mientras haya menos de 5 (§8.3); el nivel —sube, sigue con el corte que falta para subir, o la progresión está detenida—; y los mismos avisos que la introducción. En la práctica libre, «Otra pasada» y «Terminar»; en una sesión, «Continuar», que marca el paso hecho y vuelve al anfitrión.

**El aviso del lector de pantalla** (§10) está hecho: con un lector de pantalla que explora al tacto, la **introducción** lo dice justo antes de «Empezar» —los estímulos se ven una fracción de segundo y no se pueden decir en voz alta, así que el ejercicio no se puede hacer con él—, igual que en el lector. Avisa y no bloquea.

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

**Cómo quedó en la fase 6.** Las palabras sueltas son el ejercicio con escalera (doc. 10 §119c): dos columnas de cinco palabras, separadas por la fracción del ancho útil que fija el nivel (0,40 → 0,70), y una guía —un triángulo a la izquierda de la casilla, que se atenúa con el nivel del texto entero a una cuarta parte— que salta de casilla al ritmo de la escalera. Solo la casilla guiada enseña su palabra; las demás están tapadas por la máscara 🟦, porque con todas a la vista la pregunta se respondería de un vistazo a cualquier ritmo. Al final, «¿Cuál de estas palabras apareció?» con cuatro opciones. El umbral es un ritmo y se enseña **en milisegundos por salto, nunca en WPM** (CLAUDE.md, regla 2). La introducción lleva solo la negación del aviso de §4, como 🟩 con su referencia —la frase afirmativa no, porque aquí la palabra se lee en la fijación, en la casilla guiada—, el ejercicio como propuesta del método 🟨, que en vertical la separación se queda en dos columnas estrechas y, si la distancia está en Ajustes, los grados que abarca el salto. **La variante con texto continuo no es un ejercicio con escalera** sino una lectura cronometrada con sus preguntas, así que va con el lector y está descrita en §2.4: se abre desde **Ejercicios**, sobre el trozo de «Seguir leyendo», y **no es un paso de ningún plan**. Ni la completa ni la corta la programan, así que `BlockKind.COLUMNS` no lo emite nadie —el anfitrión sabe nombrar un paso así y `StepRoutes` sabe abrirlo, y las ramas se quedan a propósito—; el día que un plan lo programe hay que revisar lo que la sesión dura y lo que mide (§7.2).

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

**Cómo quedó en la fase 6.** Los seis siguen la secuencia de §4 —punto, estímulo, máscara, pregunta—, con la misma pasada, los mismos tiempos y el mismo resumen, y su escalera (doc. 04 §8.1). Se responde: la posición de la distinta o de la objetivo, con los botones en los mismos renglones en que se vio la fila si no cabía en uno —y, si los botones de un renglón no caben en el ancho, siguen en el siguiente, en el mismo orden—; las cifras o las letras en orden, con un teclado propio (las diez cifras; las diecisiete consonantes que se usan) y «Borrar»; «¿Cuál salió tres veces?» con cuatro opciones; y en el flash de grupo se marcan las vistas entre el doble de opciones, y «Responder» solo se activa con tantas marcadas como se vieron. La palabra objetivo se enseña antes de cada ensayo, sin tiempo, y el ensayo empieza con «Listo». La introducción y el resumen llevan la advertencia de doc. 01 §2.6 como 🟩, con su referencia —«la mejora en estos ejercicios puede ser específica de la tarea: lo habitual es mejorar en lo que se entrena y no en tareas distintas (Simons et al., 2016)»— y la hipótesis de la app como 🟦 —que los umbrales y la lectura mejoren juntos, y que si se mejora en los ejercicios y la velocidad sostenible no, el ejercicio se está entrenando a sí mismo; «mejorar» y no «subir», porque en las exposiciones mejorar es bajar—, **sin prometer todavía la correlación**, que es del dashboard de la fase 7. Los umbrales se enseñan en su unidad: milisegundos las exposiciones; cifras, letras, palabras de la serie o del grupo las cantidades.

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
- El nivel 6 cuenta géneros distintos del texto (`TextGenre`, no la familia del bucket).
- **Qué es «1 test de transferencia superado»** (nivel 7), que ningún documento definía y que la fase 8 decidió al abrirse (doc. 08 §8, decisión 11): una prueba de transferencia **número 2** —texto convencional, una página normal— **medida** y dentro del análisis, con comprensión **bruta ≥ 0,80**. Se elige la 2 porque es la que dice si la mejora **sale del formato** y no del manejo de la app (doc. 08 §4.1); el 0,80, porque es el umbral que ya gobierna el adaptativo, en la misma escala bruta (doc. 10 §175a), y no una cifra nueva. Tres precisiones que la regla necesita: una prueba **sin medir no la supera** —sin comprensión no hay nada que comparar con el 0,80, y darla por superada abriría el nivel 8 con una lectura de la que solo se sabe el tiempo (regla 2)—; el 0,80 es una **constante propia** y no se lee de la tabla de niveles aunque hoy coincida con el umbral de las cinco sesiones del propio nivel 7, porque son dos exigencias distintas y tomar una de la otra haría que cambiar el criterio del nivel moviera en silencio lo que se le pide a la transferencia (G371); y el veredicto **se recalcula de las filas** cada vez, como los de los demás criterios, así que no hay ninguna columna que pueda contradecirlas.
- **Y hoy no está superada por nada**, porque no hay ninguna prueba. La regla está escrita en `:domain` y el cierre de la fase 8 escribe ya la sesión de una ronda y sus filas de `transfer_test`, así que el camino existe; lo que falta es recorrerlo: la primera ronda cae a las **diez sesiones** de entrenamiento y el corpus sin firmar (A5) no da preguntas para una medida comparable (doc. 08 §8). Mientras siga así, el veredicto dice qué falta y el 8 **no se abre**; no se salta.
- Los umbrales se comparan con la comprensión **bruta** (doc. 10 §175a).
- «Palabras frecuentes» del nivel 1 no está modelada: el nivel 1 es el punto de partida y no filtra los textos por su léxico.

**La sesión del programa** («Entrenar») es, desde la fase 6, la **completa** o la **corta** de §7.1–7.2, que planifica `PlanTrainingSession`; la sesión de un solo bloque en el modo 5 de la fase 5 desaparece (decidido el 23-09-2026). Sale elegida la de Ajustes (§9; la completa por defecto) y, con la racha de fatiga visual de doc. 10 §137c, la corta, con el consejo de acortar; las dos se eligen con un toque, y la elegida a mano manda. Antes de empezar, «Entrenar» enseña el plan: el nivel con su palanca y cada paso en orden, con sus minutos orientativos, lo que lee —texto y trozo, o «texto completo»—, el WPM con que empieza y de dónde sale, si es un sondeo y, en el par, que los dos pasos van al mismo WPM. Si no hay plan dice qué falta, sin inventar un texto: el que pide el nivel o, en la completa, **un texto propio con dos trozos seguidos sin leer** para el par —el corpus es de un trozo por texto—, e invita a importar. En los niveles 1–5, si hay trozos sin leer pero los demás pasos de lectura se los llevan antes que el del nivel, no dice que no haya ninguno: dice cuántos lee la sesión (`TrainingPlan.Missing.levelTextAfterOthers`). «Empezar» escribe la sesión con todos sus pasos (`StartTrainingSession`) y lleva a su anfitrión, que va paso a paso (§7 y doc. 02 §4).

El **paso del nivel** (`forLevel`: el bloque 7 de la completa, el paso 2 de la corta) lee en el modo 5 —fijaciones guiadas sobre la página— con la guía del nivel el texto que el nivel pide (`PlanProgramSession`), y es su comprensión la que cuenta para el nivel, salvo si ese paso sale como sondeo: entonces no cuenta, y «Entrenar» lo dice debajo del paso, con su WPM como el del sondeo y no como el objetivo del adaptativo. Qué texto pide cada nivel:

- **Niveles 1–5**: un trozo no leído —el siguiente del texto leído más recientemente sin terminar, y si no, de uno no empezado—, del tamaño que pongan los ajustes (doc. 10 §68d): no se filtra por las 400–600 palabras de la tabla, porque el último trozo de un texto casi siempre es más corto. En la completa, el trozo siguiente del mismo texto que leen los demás pasos de lectura (§7.1).
- **Niveles 6–9: «texto completo» es un texto cuyo cuerpo entero es un solo trozo.** El rango de palabras (600–900; 1.500 o más) y la dificultad se miden sobre él. Así el lector y el cuestionario, que leen y preguntan por trozos, no cambian, y los textos del corpus curado —un segmento cada uno— valen tal cual. Un texto de dos trozos no es completo aunque sume las palabras; uno propio lo es si al trocearlo el máximo del trozo de Ajustes era mayor que el texto. Si no hay ninguno, «Entrenar» dice qué hace falta.
- **Nivel 9**: dificultad **por encima** de 0,65, estricto, como la tabla.
- Se excluyen los textos reservados para la línea base o la transferencia, los quitados, los terminados y los leídos enteros antes de haber trozos; en los niveles con variedad de géneros se prefiere un género que todavía no cuente.
- **La palanca «grupos de N» (niveles 2 y 4) actúa en el paso de grupos de la completa** (el bloque 6 de §7.1), que lee un trozo con las palabras por fijación del nivel: cierra G133. No actúa en el modo 5, donde las zonas las decide el número de fijaciones por renglón, así que tampoco en el paso del nivel ni en la corta, que no tiene paso de grupos: en la corta de esos niveles «Entrenar» lo dice debajo del nivel. El paso de grupos no lleva preguntas (§7.1), así que la comprensión que cuenta para el nivel es la del paso del nivel, en el modo 5, y el perfil lo dice debajo del nivel vigente y en las filas de los niveles 2 y 4: «Grupos de 2» junto a su criterio haría creer que el 85 % mide la lectura en grupos.
- En una sesión del programa el panel y los atajos no ofrecen cambiar la guía ni las palabras por fijación: las fija el nivel. Una sesión del programa retomada sigue siéndolo, con su nivel y su papel.
- El WPM de partida de cada paso que lee sale del objetivo de su bucket —la familia de su modo por la familia del género de su texto— (`SuggestedStart`, una vez por bucket al planificar), acotado a los límites de Ajustes, o del sondeo que anunció el último ajuste, que solo cae en un paso con preguntas; sin estado, del WPM inicial de Ajustes. Se enseña con su procedencia: es una consigna, no un resultado (doc. 10 §179a).

El perfil enseña el nivel vigente con su palanca y su criterio en palabras, **la línea base** (abajo), los totales (sesiones, minutos, palabras) y la mejor comprensión, y la lista de los nueve niveles con su estado; «Elegir» solo entre los desbloqueados. **No enseña el mayor WPM registrado**: su comprensión es de otra sesión (regla 2).

**La tarjeta de la línea base** (fase 6; doc. 10 §83b, §84d y §85b) dice en qué punto está y la abre:

- **Qué es**, siempre: dos textos de géneros distintos leídos a tu ritmo con sus preguntas, y dos ejercicios; unos 20 minutos. Es el punto de partida con el que se comparan las sesiones.
- **Medida**, el WPM **con** su comprensión y la fecha (regla 2), que es lo que el perfil guarda (`baselineWpm`, `baselineComprehension`, `baselineMeasuredAt`). Sin medir, «sin hacer».
- **«Hacer la línea base»** cuando se puede: escribe la sesión con todos sus pasos (`StartTrainingSession`) y lleva a su anfitrión, el mismo de «Entrenar» (§7 y doc. 02 §4). La sesión es la de **§6.2**, y nace con `plannedBy = BASELINE` y **sin nivel**: se mide antes de entrenar, así que no cuenta para ninguno ni alimenta la curva (doc. 09 G98 y G143).
- **Cuándo se podrá, si no ahora**: la segunda ronda se ofrece a los siete días de la primera y se propone, no se impone (§85b); si se ha entrenado entre medias, se dice que la segunda ya no estima solo la práctica de hacer tests. Y si faltan textos reservados sin leer, cuántos hay de los que pide, en vez de un botón que no haría nada.
- **Lo que la pasada va a poder medir, antes de empezarla.** Mientras el corpus no esté revisado (A5) la regla de oro no admite sus preguntas (doc. 06 §1), así que la comprensión saldrá «sin medir», el perfil **no** escribirá la línea base —un WPM sin su comprensión no es un resultado, y el prior de la curva se construye con los dos juntos (doc. 04 §6.2)— y la pasada no servirá como línea base. La lectura y su tiempo se guardan igual, en sus pasos.
- **Y que el entrenamiento no está bloqueado** mientras tanto, aunque §83b lo pida: es la decisión de la fase 3 (doc. 09 §10), y se dice aquí en lugar de bloquear.

### 6.1 Qué cambió al adoptar esta tabla

La tabla anterior movía dos o tres palancas a la vez en los niveles 2, 5 y 7, contra su propia regla, y fijaba el WPM en los niveles 2 y 5, donde chocaba con el adaptativo (doc. 09 §7.5, hueco H11). Respecto a ella se pierden dos cosas:

- la **"mayor densidad"** del nivel 7, que no estaba definida en ninguna parte;
- el nivel 9 como **"velocidad alta con comprensión ≥ 85 % en texto nuevo"**, que pasa a ser tarea del adaptativo dentro de cada nivel: es él quien busca la velocidad sostenible, y el nivel solo fija el material y la guía.

### 6.2 El plan de la línea base

Lo planifica `PlanBaselineSession`, lo escribe `StartTrainingSession` y lo lleva el mismo anfitrión que la completa y la corta (§7). Son **seis pasos**, unos 21 minutos —los «unos 20» de doc. 10 §84d, repartidos 🟦; como en el resto de la fase, los minutos son orientativos y cada lectura lee su texto entero—:

| Paso | `kind` | `mode` | Min | Qué |
|---|---|---|---|---|
| 0 | `REAL_TEXT` | `CONVENTIONAL` | 5 | texto 1 de la ronda, a tu ritmo |
| 1 | `TEST` | `COMPREHENSION_TEST` | 3 | las preguntas del paso 0 |
| 2 | `REAL_TEXT` | `CONVENTIONAL` | 5 | texto 2 de la ronda |
| 3 | `TEST` | `COMPREHENSION_TEST` | 3 | las preguntas del paso 2 |
| 4 | `VISUAL_FIELD` | `PERIPHERAL_DRILL` | 3 | campo visual con escalera (§4) |
| 5 | `DRILL` | `PERIPHERAL_DRILL` | 2 | elemento distinto (`ODD_ONE_OUT`, §5) |

Las reglas que la separan de las otras dos sesiones con plan:

- **Ningún paso es `forLevel` y la sesión nace sin nivel**, con `plannedBy = BASELINE`: se mide antes de entrenar (doc. 10 §83b), así que no cuenta para ningún nivel ni alimenta la curva. Lo «principal» de su fila —género y dificultad del texto, configuración congelada, WPM de partida y papel— sale de su **primera lectura**, que es lo que `TrainingPlan.Ready.principal` devuelve cuando no hay paso del nivel. La fila lleva **WPM pedido 0**, como una lectura libre del modo 1, y ninguna comprensión: una línea base son dos lecturas y ninguna es «la» de la sesión (doc. 03 §2.3). Las estadísticas lo dicen con una frase propia en vez de «se cerró antes del texto del nivel», que de una línea base sería falso (§8).
- **Los dos textos se leen en el modo 1, en una columna y sin marcapasos**, con la misma configuración congelada y **sin `targetWpm`**: es la condición de control (§2.4) y el ritmo lo pone quien lee, que es lo que se mide. Una columna **pida lo que pida la navegación**. Como cualquier paso del modo 1, no se retoma a medias: interrumpido, se vuelve a leer desde el principio, y **esa relectura se cierra incompleta y fuera del análisis**, con sus preguntas saltadas (§2.4): el texto reservado ya está gastado y una medida inicial sobre un texto leído dos veces no es la de la primera lectura.
- **Los textos son los reservados de la ronda**: los del corpus con `reservedFor = BASELINE` (doc. 06 §2.2) que **no se han leído**, dos de géneros distintos (doc. 10 §84b), en orden estable por género e identificador. Cuál toca a cada ronda sale de lo que queda sin leer y **no de una lista de identificadores**, porque el corpus no lleva ese dato: leer uno lo gasta y a la segunda ronda le quedan los otros dos. **Empezar a leerlo ya lo gasta**: el paso se marca al abrirse (`markStepStarted`), porque media lectura contamina la medida inicial igual que una entera. Sin dos así, el plan dice cuántos hay de los que pide, y la tarjeta avisa de que una pasada que no puede medir **gasta** igual los textos que lee.
- **Las preguntas son las dos variantes del texto a la vez, sin reparto** (doc. 06 §2.4 y §7): una medida comparable son 10–12 ítems y partir un conjunto perdería la mitad para siempre. Se enseñan **variante a variante** —cada una en su orden, porque el `orderIndex` se repite entre conjuntos— y se deja **una sola trampa**, la de la primera: dos medirían lo mismo dos veces (G61). El `questionSetId` del paso es el de la primera, que es la referencia, y `questionCount` queda con los ítems que puntúan de verdad, que con el corpus del MVP son 12 y no los «10» de doc. 10 §84b. **Ningún paso de línea base tiene retención**: con el MVP las dos variantes se gastan en la inmediata.
- **La línea base no lleva calentamiento**: un calentamiento entrena, y esto mide antes de entrenar.
- **Las rondas** (doc. 10 §85b): la que toca es el número de líneas base **medidas** más una, hasta dos, así que una pasada sin comprensión no la hace avanzar. La segunda se ofrece a los siete días de la primera y no se impone.
- **Lo que deja en el perfil** (`RecordBaseline`, desde `ApplySessionOutcome`): `baselineWpm`, `baselineComprehension` y `baselineMeasuredAt`, **solo** si las dos lecturas están medidas y dentro del análisis, y **solo la primera vez** —la primera ronda es la referencia y la segunda no la sustituye; su resultado vive en sus pasos—. El WPM es la **media** de los WPM reales de las dos lecturas 🟦 y la comprensión, la media de sus brutas (doc. 01 §2.13). Hasta A5 la regla de oro no admite las preguntas del corpus, las dos lecturas quedan sin comprensión y **el perfil no escribe nada**: la sesión se guarda igual, y la pantalla lo dice antes de empezar y al terminar.

---

## 7. La sesión de entrenamiento

**Sesión, paso, fragmento y tramo** (fase 6; el mismo vocabulario, en doc. 02 §2.2 y doc. 03 §2.4). La **sesión** es lo que se empieza y se termina de una vez —una lectura libre, una sesión completa, una corta, la línea base— y tiene una fatiga y un resumen. Desde la fase 6 **toda sesión tiene pasos** (`session_step`): el **paso** es lo que las tablas de §7.1 y §7.2 llaman «bloque» —el calentamiento, una lectura, un ejercicio, unas preguntas—, con su propio texto y trozo, su configuración congelada (`SessionConfigSnapshot`), su modo, su WPM, su papel, su estado y su resultado. Una lectura de un texto (`planKind = READING`: la libre, el modo 1) tiene un solo paso, el 0, que el repositorio mantiene como espejo de la sesión; una completa o una corta nace con todos los suyos, y el plan no cambia después. El **fragmento** es lo que doc. 03 llama bloque (`session_block`): lo leído en un paso entre dos puntos de guardado, así que un paso de lectura interrumpido deja varios. Cambiar el WPM no abre otro fragmento: abre un **tramo** dentro de él (`block_segment`), en el mismo ítem y con su WPM nominal; muestras y eventos llevan su `segmentIndex`, y el fragmento agrega el jitter de sus tramos (G1 revisado, fase 1). Pasar a segundo plano es un punto de guardado: el fragmento en curso se guarda con la sesión abierta y otro sigue en el mismo ítem; un fragmento nunca se guarda dos veces (G17).

Cambiar un ajuste que congela el snapshot —desde el panel, con un atajo o en Ajustes— cierra una lectura de un texto como incompleta y abre otra en la misma palabra y a la misma velocidad (G12). En una sesión con plan, no: **nada congelado cambia a mitad de una sesión de varios pasos** (decidido al abrir la fase 6). Cada paso se presenta con la configuración que el plan le congeló al empezar la sesión, y lo cambiado en Ajustes vale para la siguiente.

**Retomar** (doc. 10 §103b+d, precisado el 23-09-2026). Una sesión que quedó abierta, porque la app pasó a segundo plano y el sistema la cerró, se ofrece en Inicio (§8) mientras su **última actividad guardada** —su comienzo, el cierre de un fragmento o el final de un paso— sea de hace menos de 30 minutos (doc. 10 §103, precisado; la consulta, en doc. 03 §2.3); pasado ese plazo se cierra como incompleta y no cuenta para las estadísticas. Con la sesión completa de 27 minutos, contar desde el comienzo dejaba cinco minutos para retomar una interrumpida en el minuto 25. Salir con el botón atrás o con «Terminar» la cierra en el acto, también como incompleta. La sesión retomada se presenta con **su** snapshot, no con los ajustes de ahora, y arranca a la velocidad de su último tramo guardado. Si la tasa de refresco cambió, se cierra (una lectura de un texto sigue en otra, en la misma palabra); si ahora está activo el ahorro de batería, queda marcada como si lo hubiera estado al empezar (G18, fase 1). Una del modo 1 no se ofrece nunca (§2.4). **Desde la fase 9**, retomar una lectura libre, sin nivel, de un texto propio sigue **de corrido** después (§2.8); y una sesión que empezó a mitad de su trozo —una **continuación**— sigue siéndolo al retomarla: hereda otra vez las palabras de antes, puede terminar el trozo y no es completa (doc. 05 §5.3).

Una **sesión con plan** se ofrece igual, sea cual sea su modo —el de la sesión es `ADAPTIVE`, y cada paso lleva el suyo—, y se retoma por su **primer paso pendiente** (`NextStep`): una lectura sigue en su palabra, con los fragmentos de ese paso; un ejercicio o el calentamiento empiezan de nuevo, porque sus datos solo se guardan al terminar; unas preguntas ya preparadas enseñan las mismas.

**Completa.** Una lectura de un texto lo es solo si se vio todo el texto **en esa sesión**: un salto hacia delante deja palabras sin ver, y la sesión queda incompleta y fuera del análisis (G18). Una continuación que llega al final tampoco lo es: se cierra con `continuedToEnd`, que deja el trozo leído para el libro y fuera de toda medida (fase 9, doc. 05 §5.3). Una sesión con plan lo es si **ningún paso quedó abandonado**: todos hechos, y cada lectura y cada ejercicio hasta el final; el calentamiento saltado y unas preguntas saltadas porque no había qué preguntar no la hacen incompleta. Abandonada a mitad, lo ya hecho se conserva y cada paso medido cuenta con su propia exclusión (doc. 04 §6.6).

**El anfitrión de la sesión** (fase 6, `TrainingSession`; la navegación, en doc. 02 §4). Una sesión con plan se hace paso a paso desde una pantalla que enseña el que toca —«3 de 11 · Campo visual · unos 3 min», con lo que hay que saber antes: el texto que lee y, en una lectura, el WPM que le fija el plan, que es una consigna y no un resultado (doc. 10 §179a); en el par, que es el mismo en las dos lecturas y no se cambia—, con «Empezar», «Saltar» en el calentamiento (queda anotado, doc. 10 §120d) y «Salir», que pregunta: la sesión se cierra como incompleta, lo hecho se conserva y los pasos ya medidos cuentan. Atrás es «Salir». Lo que enseña sale de la base cada vez que vuelve a primer plano, y tras matar el proceso sigue por el primer paso pendiente. Sin pasos pendientes cierra la sesión y lleva a la fatiga y al resumen, como siempre.

**Las preguntas de un paso** (el reparto, en doc. 06 §7). Es el cuestionario de siempre sobre un paso de preguntas: enseña las del paso —las mismas si se vuelve a él—, corrige con la evidencia del texto delante y, al terminar, «Continuar» vuelve al anfitrión en lugar de ir a la fatiga; una vez corregido, atrás no vuelve a la lectura ni a las preguntas, sino al paso siguiente. Si el paso queda «sin medir» —la lectura no llegó al final, el texto está reservado o el trozo no dio preguntas—, lo dice con su motivo y sigue; el WPM de la lectura sale con «sin medir» al lado (regla 2). **La retención saltada se dice en las inmediatas**: el anfitrión sigue por el primer paso pendiente y no llega nunca a un paso saltado, así que si unas inmediatas quedan sin medir dicen también que la retención de esa lectura tampoco se hará, y si al repartir las preguntas no quedaron dos para la retención, lo dice su corrección (doc. 06 §7: «la pantalla lo dice»). Con menos de cuatro ítems, que son los tres de cada paso del par, los aciertos se dan en **recuento** —«2 de 3»— al lado del WPM de la lectura, sin porcentaje ni velocidad efectiva, que fingirían una resolución que tres ítems no dan (G51); en el par, una nota dice que para el adaptativo las dos lecturas son una sola medida. Con cuatro o más, los tres números de doc. 10 §123. **La retención** dice antes de la primera pregunta hace cuánto se leyó lo que pregunta, con el retraso **real** en minutos enteros —«Preguntas sobre lo que leíste hace 13 minutos», nunca «10» si fueron 13—, y que mide lo que se recuerda y no cambia la comprensión de aquella lectura; se corrige en recuento y **sin ningún WPM**: el de aquella lectura ya salió con su comprensión inmediata. Si las preguntas no se pueden preparar, o lo respondido no se puede guardar, se dice cuál de las dos cosas falló, el paso sigue pendiente y el anfitrión lo vuelve a ofrecer. Lo que falle después de guardar —leer el texto para la evidencia— no esconde la corrección: se enseña sin evidencia, porque el paso ya está hecho y no habría otra ocasión de verla.

**Las preguntas de una lectura de un texto, al volver a abrirse, enseñan la corrección guardada y no vuelven a puntuar.** El cuestionario de una lectura libre se abre a veces sobre una sesión que **ya se corrigió**: el proceso murió en la corrección, o se abrió un segundo cuestionario sobre la misma sesión. Entonces no prepara preguntas, no escribe nada y no vuelve a programar sondas: enseña lo que se eligió en cada pregunta, con la evidencia como siempre, y **como cifra la que guarda la sesión** (regla 2). Si la sesión tiene sus respuestas y no su comprensión —se guardaron las respuestas y falló escribir la sesión—, la corrección sale con «sin medir» y sin velocidad efectiva: no se enseña una cifra que la sesión no tiene. El aviso de la trampa sí sale, porque se lee de las respuestas guardadas. Si se respondió y su conjunto de preguntas ya no se puede cargar, la corrección sale vacía con «sin medir»: no hay qué enseñar, y volver a preguntar mediría memoria de la prueba y no comprensión del texto. Debajo está la guarda que lo hace posible: lo respondido se guarda **una sola vez por sesión, conjunto y ventana** (doc. 06 §6). Y si la sesión ya no existe, se dice, en vez de dejar la pantalla cargando para siempre.

**La evidencia de la corrección se recorta sobre el trozo que se leyó**, no sobre el texto entero: los `sourceCharStart`/`sourceCharEnd` de una pregunta son índices del **cuerpo del trozo** (doc. 06 §2.2), así que recortar el documento citaba un pasaje de otra parte del libro en cualquier trozo que no fuera el primero. Era un fallo de la fase 3 que solo se veía leyendo trozos que no son el primero, y por eso lo encontró la prueba en el emulador de la fase 6 y no un test (doc. 09 §13). Va además acotada a **220 caracteres** 🟦 —una cifra calibrada contra las frases del corpus, que rondan los 75–160, no medida en pantalla—, cortada en el último espacio que quepa para no partir una palabra, con puntos suspensivos y conservando los saltos de línea del pasaje. El recorte vive en el estado y no en el `Text` de la pantalla, para que un solo mecanismo sea el que se prueba.

En la fase 1 todas las sesiones son libres (`plannedBy = FREE`, sin nivel) y no cuentan para niveles ni series (doc. 10 §168). Hasta la fase 5 cada sesión tenía una sola configuración y un solo texto (G12); desde la fase 6 los lleva cada paso, y las sesiones anteriores tienen su paso 0 copiado de la sesión (la migración 6 → 7; decidido el 19-09-2026 para los bloques, al preverlos).

### 7.1 Sesión completa (27 min)

| # | Bloque (paso) | Min | Qué |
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

**Cómo la hace la fase 6** (`PlanTrainingSession`). El plan se calcula antes de empezar, como datos y sin escribir nada, y «Entrenar» lo enseña; al empezar se escribe la sesión con **todos** sus pasos en una transacción (`StartTrainingSession`). Son **once pasos**, del 0 al 10, que no son los once números de la tabla de arriba: el par y sus preguntas se desdoblan en cuatro pasos, y la fatiga y el resumen quedan fuera del plan. La correspondencia, que es la que implementan `PlanTrainingSession` y `SessionStepRecord.kindFor`:

| Paso | Bloque | `kind` | `mode` | Qué |
|---|---|---|---|---|
| 0 | 1 | `WARMUP` | `PERIPHERAL_DRILL` | 2 min, saltable (doc. 10 §120 b+d) |
| 1 | 2 | `FIXATION` | `GUIDED_FIXATIONS` | un trozo, guía 3, sin preguntas |
| 2 | 3 | `VISUAL_FIELD` | `PERIPHERAL_DRILL` | campo visual con escalera (§4) |
| 3 | 4 o 5 | `RSVP` o `RSVP_ORP` | `RSVP` / `RSVP_ORP` | primero del par |
| 4 | — | `TEST` | `COMPREHENSION_TEST` | 3 inmediatas sobre el paso 3 |
| 5 | 5 o 4 | el otro | el otro | segundo del par: mismo WPM, trozo siguiente del mismo texto |
| 6 | — | `TEST` | `COMPREHENSION_TEST` | 3 inmediatas sobre el paso 5 |
| 7 | 6 | `CHUNKED` | `CHUNKED` | un trozo, palabras por fijación del nivel, sin preguntas (G133) |
| 8 | 7 | `REAL_TEXT` | `GUIDED_FIXATIONS` | el texto del nivel, guía del nivel; `forLevel = true` |
| 9 | 8 | `TEST` | `COMPREHENSION_TEST` | `questionsPerBlock` inmediatas sobre el paso 8 |
| 10 | 9 | `TEST` | `COMPREHENSION_TEST` | retención: las 3 guardadas del paso 3, `MIN_10` |

En el nivel 1 el paso 7 lleva una palabra por fijación, así que su modo guardado es `RSVP` y no `CHUNKED`: el modo de un paso es lo que de verdad se presenta (`readerMode`), y el lector lo deduciría igual del snapshot. Los bloques 10 y 11 de la tabla de arriba —fatiga y resumen— no son pasos: van detrás del plan, como en cualquier sesión (§7.3 y §7.4).

**Cada paso se llama igual en las tres pantallas** que lo nombran —«Entrenar», el anfitrión y el resumen—, con una sola función (`planStepName`, en `:core:ui`): un paso que se llamaba de tres formas distintas fue uno de los defectos que encontró la prueba en el emulador. El paso 7 se nombra por lo que presenta, «Palabra a palabra» con una palabra por fijación y «Grupos de N palabras» con dos o más, porque en el nivel 1 no hay grupos que enseñar.

- **Los minutos son orientativos** (decidido al abrir la fase): cada paso de lectura lee un **trozo entero**, dure lo que dure. Cada paso guarda los de la tabla como `plannedMillis`; en el par, 3 min 20 s de lectura y 40 s de preguntas.
- **El orden del par**, sin sorteo: con las sesiones completas empezadas antes en número par, RSVP primero; en impar, RSVP con ORP primero. La retención es siempre del **primero** del par, el de retraso mayor, así que alterna sola entre las dos condiciones.
- **Los textos.** Las fijaciones, el par y los grupos leen **trozos sin leer en su orden**, de un texto hasta agotarlo y **propio** mientras lo haya (`source != CURATED`: el corpus del MVP no se gasta en el par), empezando por el de «Seguir leyendo». Un trozo leído en medio —uno abierto desde la ficha— no corta el texto: los pasos siguen tras él antes de pasar a otro. El par son dos trozos seguidos de verdad del mismo texto, sin uno leído entre ellos, que es como sale por construcción la «dificultad equiparada» de la tabla. El paso de fijaciones lee el primer trozo disponible, el de «Seguir leyendo», y el par sale del primer texto al que le queden dos seguidos después: si al texto de «Seguir leyendo» le quedan uno o dos, el par sigue así en el siguiente texto que tenga dos seguidos. Solo cuando ninguno los tiene y a ese texto le quedaban justo dos, el par son esos dos, y fijaciones y grupos leen de otros textos. El texto del nivel lo elige `PlanProgramSession` (§6): en los niveles 1–5, el trozo siguiente del mismo texto; en los 6–9, un texto completo, que se elige primero para que los demás pasos no se lo lleven. Ningún paso relee: con una relectura a medias como última lectura, todos leen desde el siguiente sin leer. Desde la fase 9 un trozo terminado por una continuación —una tanda de corrido parada en él y terminada otro día— cuenta como leído, y ningún paso lo vuelve a leer como si fuera virgen (doc. 05 §5.3). Los reservados para la línea base o la transferencia no los lee ningún paso.
- **Sin texto propio, pendiente de decidir.** El diseño de la fase daba por hecho que sin texto propio se usan curados no reservados, pero los textos del corpus son de un solo trozo y no pueden dar el par, que son dos trozos seguidos del mismo texto. Las opciones: un par de dos curados de la misma familia de género y dificultad parecida (sigue siendo un solo bucket, pero ya no es «el trozo siguiente»), o una completa sin par. Hasta que se decida, sin un texto propio con dos trozos sin leer seguidos el plan dice qué falta —cuatro trozos, dos de ellos seguidos de un texto propio— en vez de ofrecer la completa; la corta sí se puede hacer solo con el corpus.
- **La configuración congelada** de cada paso sale de los ajustes con la presentación del nivel encima (su guía y sus palabras por fijación): las fijaciones y el texto del nivel, sobre la página del modo 5 (la letra de la página, `asPaged`), las fijaciones con guía 3; el par, palabra a palabra, con el ORP apagado en el RSVP y encendido en el RSVP con ORP, y nada más distinto entre los dos; los grupos, con las palabras por fijación del nivel (la palanca de los niveles 2 y 4 actúa aquí: cierra G133). La de la sesión es la del texto del nivel, y los pasos que no leen llevan esa.
- **El WPM y el papel** de cada paso de lectura, de `SuggestedStart` con el género de su texto y su modo, **una vez por bucket**: los dos del par comparten bucket y salen al **mismo WPM**, y en ellos el lector no deja cambiar la velocidad (es la condición del par). Si el bucket pide un sondeo, lo llevan solo sus pasos con preguntas inmediatas —en el par, los dos, que son una sola observación—, y los demás van al objetivo del bucket con papel normal. Se enseñan como consigna, no como resultado (doc. 10 §179a).
- **Las preguntas** se preparan al llegar a su paso, no al planificar. Tras cada paso del par se piden seis, se enseñan tres y las otras tres se guardan para la retención, que las hace a los diez minutos (decidido al abrir la fase); el texto del nivel lleva `questionsPerBlock` (6 por defecto). El reparto, en doc. 06 §7.
- **La sesión** (su fila) es del programa de niveles (`plannedBy = LEVEL_PROGRAM`, con su nivel), en el modo `ADAPTIVE` —la sesión compuesta—, con el género y la dificultad del texto, la configuración, el WPM de partida y el **papel** del paso del nivel, que es su paso «principal»: si ese paso es un sondeo, la fila también, y no cuenta para el nivel (§6), porque lleva su WPM y su comprensión. La fila **no nombra texto ni trozo** (`textId` y `segmentId` nulos): los nombran sus pasos, que leen varios. Si nombrara los del paso del nivel, la biblioteca, que mira las filas además de los pasos, no dejaría borrar ni volver a trocear ese texto aunque la sesión se abandonara antes de leerlo. Por lo mismo, lo que lee filas de sesión como lecturas de un texto tiene que tratar aparte las que tienen plan o leer sus pasos: la tarjeta «Retomar» del inicio (§8) no sale para ellas y la sesión con plan se retoma desde su anfitrión, y las estadísticas por modo no deben mezclar su WPM con el del modo 5. Al cerrarse, su fila **suma** las palabras, el tiempo activo y los retrocesos de todos los pasos —lo que acumula el perfil—, y lleva la **velocidad y la comprensión del paso del nivel**, no una media: con modos distintos en una sesión, una media de WPM no describe ninguno (G90), y así la velocidad de la fila va siempre con la comprensión de la misma lectura (regla 2). Lo de cada paso está en sus pasos.

### 7.2 Sesión corta (8 min)

| # | Bloque | Min |
|---|---|---|
| 1 | Calentamiento | 1 |
| 2 | Un ejercicio rotatorio (campo visual / procesamiento / fijaciones) | 2 |
| 3 | Lectura en el modo del nivel | 3 |
| 4 | Comprensión (4 ítems) | 1,5 |
| 5 | Fatiga (2 escalas) + resumen | 30 s |

**Cómo la hace la fase 6** (`PlanTrainingSession`, como la completa): cuatro pasos —el 0, el calentamiento (1 min, saltable, `WARMUP`); el 1, el que rota (`VISUAL_FIELD`, `DRILL` o `FIXATION`); el 2, el texto del nivel en el modo 5 con su guía (`REAL_TEXT`, `forLevel = true`), y el 3, cuatro preguntas inmediatas sobre él (`TEST`; con un conjunto del corpus, las seis de su variante)—; la fatiga, con dos escalas, y el resumen quedan fuera del plan. Los minutos, orientativos, como en la completa. **El paso que rota** lo decide el número de cortas empezadas antes: campo visual, un ejercicio de procesamiento, fijaciones sobre un trozo con guía 3, y vuelta a empezar; en el turno del ejercicio, los seis de §5 van uno detrás de otro, en el orden de la tabla. Las fijaciones leen un trozo sin leer con la misma regla que la completa, y el texto del nivel, el siguiente. «Entrenar» ofrece primero la sesión de Ajustes (la completa por defecto) y, con la racha de fatiga visual de doc. 10 §137 —tres sesiones seguidas por encima de 7—, la corta; las dos siguen a mano.

**Leer de corrido pone la racha a cero** (fase 9). De corrido no hay pantalla de fatiga, así que cada trozo es una sesión que se cierra **sin informe**, y una sesión sin informe corta la racha: «tres sesiones seguidas con fatiga alta tienen que estar medidas, no supuestas» (`FatigueCap.nextStreak`). La racha es de la persona, no de un bucket, así que después de una tanda «Entrenar» deja de ofrecer primero la corta aunque las tres sesiones de antes pasaran de 7, hasta que otras tres vuelvan a pasarlo. Se decidió en la fase 9 no tocar el motor y decirlo (aquí y en doc. 04 §6.7): una tanda sin informe no dice si hubo fatiga, y dar la racha por mantenida sería suponerla, para esta y para cualquier otra sesión sin informe.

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

**Desde la fase 6** las escalas las decide la **clase de sesión** (`scalesFor(planKind, mode)`), no su modo: la fila de una sesión con plan va en el modo `ADAPTIVE`, que por el modo daría cuatro. La **completa**, las cuatro y la subvocalización, porque su plan lee palabra a palabra (el par) y por grupos (bloque 10 de §7.1). La **corta**, solo la visual y la mental (bloque 5 de §7.2, doc. 10 §135d), que son las dos que lee la modulación por fatiga (doc. 04 §6.4); la dificultad percibida y la concentración se guardan a null, «no se preguntó», y no como un valor. La **línea base**, las cuatro, sin subvocalización: lee sobre la página, en el modo 1. Una **lectura de un texto**, como en la fase 5, por su modo.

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

**Cómo quedó en la fase 5** (doc. 09 §12). El resumen con «Qué cambia» es una pantalla aparte, detrás del cuestionario y de la fatiga, y enseña, de arriba abajo: la cabecera (título del texto y «modo · género · nivel»; sin número de sesión), los tres números de doc. 10 §123 o «sin medir», los retrocesos por cada 100 palabras (solo en los modos del lector RSVP: el modo 1 no los mide) y la fatiga declarada; después **«Qué cambia»**: el objetivo antes → después con una frase propia para cada motivo del controlador, con los números que usó —«tres sesiones seguidas con la comprensión en el 90 % o más»—, y una frase neutra para un motivo que esta versión no conozca; la velocidad sostenible con su ± y el objetivo de comprensión al lado, o por qué no la hay (la curva empieza con 8 observaciones y se dice cuántas lleva; o el objetivo no se alcanza a ninguna velocidad en este modo y género); el sondeo anunciado, si lo hay; el consejo de fatiga con el dato de Benedetto et al. (2015), de 8,5 a 4,67 parpadeos por minuto; los consejos contra la meseta en su orden; y el nivel, con «x de n sesiones ≥ Y %», los géneros y la prueba de transferencia que falta, el nivel desbloqueado y la propuesta de bajar con dos botones. Una sesión cuyo modo no tiene familia dice que no tiene ajuste. Si el ajuste no se puede calcular, lo dice, y distingue si falló esta sesión o una anterior, que va antes por el orden del historial. **Pendiente:** la barra «Objetivo 85 %» y «Ver detalle», que no están. El par «RSVP sin ORP · con ORP» llegó con la fase 6, en el resumen de una sesión con plan (abajo).

**El resumen de una sesión con plan** (fase 6; `planReadyStateOf`). El de una lectura de un texto no cambia; el de una completa, una corta o la línea base lee además sus pasos, sus ejercicios (`DrillRepository.ofSession`) y sus respuestas, y enseña, de arriba abajo:

- **La cabecera**: la clase de sesión y el nivel —«Sesión completa · Nivel 3»—, y si algún paso quedó a medias, que la sesión cuenta como incompleta y que lo medido cuenta igual, cada paso con lo suyo.
- **El texto del nivel** con los tres números de doc. 10 §123 (la efectiva destacada), que son los que lleva la fila de la sesión. Solo si se midió con ítems bastantes para un porcentaje (cuatro o más, G51); si no, no hay cifras grandes.
- **Los pasos**, en su orden. Cada **lectura**, con su modo y su WPM real **y** su comprensión (regla 2 de `CLAUDE.md`); si no se midió, **dice por qué** y su WPM no sale, porque sin comprensión no es un resultado. Los motivos son cinco y cada uno se arregla de otra manera: las preguntas quedaron **sin responder** (la sesión se cerró antes de llegar a ellas), se **saltaron**, el texto **no tiene variante curada de calidad A sin usar** —que es lo que pasa hoy con el corpus sin firmar, y lo que pasará cuando las dos variantes se hayan respondido—, el trozo **no dio preguntas preparables**, o **ninguna puntuó**. No se dice «ya se usaron todas las variantes» cuando el texto nunca tuvo corpus: imputar un gasto que no hubo es exactamente lo que P1 vigila, y fue uno de los defectos que encontró la prueba en el emulador (doc. 09 §13). La comprensión va en porcentaje si sus ítems miden por sí solos y en recuento si no: «350 WPM · 2 de 3». Una lectura medida pero fuera del análisis lo dice. Cada **ejercicio**, con su nivel (A–G en el campo visual) y su umbral en su unidad —«217 ms por salto» en las columnas, nunca en WPM; «≥ 5,5°» o «≤ 17 ms» si tocó un extremo de la rejilla (doc. 04 §8.1)—, o que no cuenta porque la pantalla no presentó lo pedido; si se hizo con el ahorro de batería, que quedó fuera del análisis, como una lectura (doc. 10 §106d). `drill_result` no guarda el ahorro de batería, así que la regla de niveles y el apartado «Ejercicios» de las estadísticas cuentan esa pasada igual: solo lo sabe el paso. El **calentamiento**, hecho o saltado. Las preguntas no salen como paso: su resultado es la comprensión de la lectura por la que preguntan.
- **El par**, en la completa: «RSVP sin ORP 2 de 3 · con ORP 3 de 3 · los dos a 350 WPM», en **recuentos** y no porcentajes, porque con tres ítems un porcentaje finge una resolución que no hay (doc. 06 §7). Debajo, que con tres preguntas por bloque una diferencia entre los dos no dice nada por sí sola, y, si alguno de sus textos es propio, que el par no cuenta para el experimento C (§7.1). Un lado sin medir lo dice, y uno que no se leyó dice «no se hizo», como la lista de pasos. «Los dos a 350 WPM» sale solo si los dos se leyeron enteros —de un bloque que no se leyó no se dice a qué velocidad se leyó—, el aviso de los tres ítems solo si hay dos recuentos que comparar, y si no se leyó ninguno no hay línea del par.
- **La retención** a los diez minutos: «Retención (RSVP): 2 de 3, a los 11 min», con el retraso real —del final de la lectura a la última respuesta— y no el nominal (doc. 06 §7); si no se hizo, por qué (el conjunto no daba, no hubo preguntas, la lectura no se terminó).
- **La fatiga** declarada, con las escalas que se preguntaron.
- **«Qué cambia», un apartado por bucket** que tocó la sesión (modo × género, «Palabra a palabra · textos informativos»), cada uno con su objetivo antes → después, su motivo y sus números, la velocidad sostenible y el «llevas n» de su fila, como la fase 5 hacía con uno solo. El par es una sola observación de su bucket (doc. 04 §6.6). Si ninguna lectura tiene ajuste, se dice. Y una sesión que **no alimenta la curva a propósito** —la línea base, una lectura en columnas, la transferencia, un experimento— lo dice así, en vez de decir que no se midió nada: no es lo mismo no tener medida que tenerla y dejarla fuera a propósito.
- **El nivel**, con el paso `forLevel`, como en la fase 5.

Desde la **fase 2** lo que se termina es un trozo, y el título lo dice: «Trozo terminado», no «Texto terminado», que sería decir de más. El resumen ofrece además **Siguiente trozo** y **Repetir este trozo** (doc. 05 §5.3), cada uno en una sesión nueva. Cuál es el siguiente se consulta **después** de pintar el resumen, para que lo leído no espere a una consulta, y su botón ocupa su sitio desde el principio, vacío mientras no se sepa: si apareciera después, empujaría hacia abajo a «Repetir este trozo» y a «Terminar» con el dedo ya en camino. El hueco vacío ni se ve, ni se toca, ni lo lee TalkBack.

**El resumen de la tanda** (fase 9, `SittingSummaryScreen`). Leyendo de corrido **no hay resumen por trozo** (§2.8): entre dos trozos solo está la cuenta atrás, y este resumen sale **al parar** o **al llegar al final del libro**, sin salir del lector. De arriba abajo:

- **El título**: «Has parado aquí», o «Has llegado al final del libro».
- **Dónde ha quedado la lectura en el libro**, con la línea del lugar de §2.8: la palabra siguiente a la última vista si se paró, y el final del último trozo si se llegó al final. **«Terminado» y el 100 % solo con el libro leído entero.** El lugar del final del último trozo diría «Terminado» aunque faltara algún trozo anterior, porque solo mira la palabra, y eso sería falso: sin terminar, el porcentaje no pasa de 99 y no se dice «Terminado». Con huecos, además, cuántos faltan: «Te faltan 3 trozos por leer: el libro no está terminado».
- **El WPM real de la tanda** —las palabras de todas sus sesiones entre su tiempo activo, no la media de los WPM de cada trozo— y **justo debajo, «Comprensión: sin medir»** (regla 2), con las palabras, el tiempo activo y los trozos terminados, que son los completos y los que terminó una continuación. Entran todas las sesiones que cerró la tanda: la parada, y las que un ajuste reabrió a mitad (G12).
- **La nota**: «Leyendo de corrido no hay preguntas, así que esta velocidad va sin comprensión medida. Para medirla, abre un trozo desde la ficha del texto».
- **Los botones.** Si se paró, o se llegó al final con huecos: **«Seguir leyendo»**, que abre otra tanda sin salir del lector —por la palabra del marcador, volviendo a pedir la velocidad y con su propio `sittingId`—, y «Terminar». Con el libro terminado: **«Responder las preguntas del libro»** y «Terminar».

**El cuestionario del libro al terminarlo** se ofrece con **la misma regla que la tarjeta de la ficha** (§8.5): el botón, si la ficha la enseñaría, con la nota «Las escribe un modelo de lenguaje en tu PC a partir de lo que has leído. No son una medida: no cambian tu entrenamiento ni tus estadísticas»; si no, en un texto que podría ir al PC y con la función apagada, una línea que lo dice y dice dónde se enciende —«… están apagadas. Se encienden en Ajustes, en la sección Avanzado / experimental»—; y en un texto que no va al PC, curado o reservado, nada, porque encenderla no cambiaría nada. Ofrecer el botón con la función apagada y ninguna pregunta llevaría a un cuestionario que no puede existir (P1). Con preguntas todavía por llegar el botón sí sale, y el cuestionario espera o dice por qué no hay (§8.5). La oferta se consulta **después** de pintar el resumen, como el trozo siguiente de arriba: su hueco está reservado desde el principio —ni se ve, ni se toca, ni lo lee TalkBack—, «Terminar» no cambia de aspecto al llegar, y la nota o la línea de apagado, que llegan tarde, van debajo de los botones. **Con huecos no se ofrece**, porque el libro no está terminado; la ficha sí enseña su tarjeta, sobre lo leído. El botón **sustituye al lector** por el cuestionario, y se pide a la navegación una sola vez aunque se toque dos: sin eso se apilaba un segundo cuestionario del mismo alcance. Si la ficha del texto no se puede leer al llegar al final, el resumen sale como si se hubiera parado. Con la letra grande, el resumen rueda en vez de cortarse.

---

## 8. Inicio y dashboard

En la fase 1 el inicio hacía de biblioteca: tres entradas y, debajo, los textos guardados. Desde la **fase 2** el inicio deja de hacer de biblioteca y lleva a ella; el dashboard de §8.1–8.3 llega en la fase 7 (doc. 08 §8). De arriba abajo:

- **Entrenar** (fase 5): la primera tarjeta, con «Nivel N · palanca», que lleva a elegir entre la sesión completa y la corta y a su plan (§6, §7.1–7.2).
- **Retomar**: si hay una sesión abierta con actividad guardada en los últimos 30 minutos —su comienzo, el cierre de un fragmento o el final de un paso (§7)—, una tarjeta que lo dice así, «mientras no pasen 30 minutos sin actividad», con el botón para seguir (doc. 10 §103d). La de una lectura de un texto dice su título y las palabras leídas y vuelve al lector. La de una sesión con plan (fase 6) dice qué es y por dónde va —«Sesión completa · paso 5 de 11», o que solo faltan la fatiga y el resumen— y lleva a su anfitrión, que sigue por el primer paso pendiente. **Desde la fase 9**, la de una lectura libre, sin nivel, de un texto propio vuelve al lector **de corrido**, y retomada sigue encadenando trozos (§2.8); la de una sesión del programa o de un texto curado, trozo a trozo, como siempre, y también la de un texto que ya no está en la biblioteca, porque no se sabe si era curado. Lo que la tarjeta dice no cambia: solo adónde lleva.
- **Seguir leyendo**: el trozo que toca del texto leído más recientemente que no esté terminado, con su capítulo y su posición —«Capítulo 3 · trozo 2 de 5»— y el criterio de doc. 10 §70d. Empieza una **sesión nueva**, que no es lo mismo que retomar la que quedó abierta: si el texto es el mismo, pueden salir las dos tarjetas, y dicen cosas distintas. **En un texto propio, desde la fase 9, va de corrido** (§2.8): la tarjeta dice **dónde está la lectura en el libro** —«La memoria · página 132 de 300 · 44 %», con la palabra del marcador— en lugar del trozo, porque «Seguir» no abre ese trozo desde el principio sino desde esa palabra. Nunca dice «Terminado»: si hay tarjeta, queda algún trozo sin leer. Si el trozo del marcador tiene su sesión abierta dentro de la ventana de 30 minutos, «Seguir» retoma esa en vez de empezar otra. En un texto curado, como antes.
- **Biblioteca** (doc. 05 §6), **Ejercicios** (fase 6: los de campo visual y de velocidad de procesamiento de §4–§5 y el calentamiento, sueltos), **Experimentos** (fase 8: §8.4), **Importar un archivo** («PDF, TXT o Markdown») y **Pegar un texto**: título, texto y género, que elige el usuario al pegar porque separa las estadísticas (G6). Desde la fase 9 los dos terminan en el lector **de corrido** (§2.8, doc. 05 §4.1).
- **Textos recientes**: los tres últimos con su autor, si lo tienen, su género, sus palabras y su dificultad. Tocar uno abre su **ficha**, no el lector, porque desde la fase 2 es la ficha la que dice por qué trozo se lee.
- **Ajustes** (§9), desde la fase 5 **Perfil y niveles**, y desde la fase 7 **Estadísticas** —el dashboard de §8.1–8.3—, las tres en la barra superior. La de Estadísticas se decidió el 26-09-2026 y se añadió porque faltaba: el dashboard tenía una sola entrada, el «Ver detalle» del resumen de §7.4, que solo existe justo después de cerrar una sesión y guardar la fatiga, así que para mirar los propios datos había que **terminar una sesión entera** y recién instalada la app no había forma de abrirlo. Va en la barra y no en una tarjeta porque es donde uno busca «mis datos», está siempre a un toque y no compite con las tarjetas de acción, que son para empezar a leer. **Cuando las tres no caben junto al nombre, se recogen en un menú «⋮»**, que las ofrece en el mismo orden; con la letra normal en el ancho de un teléfono caben a la vista y no cambia nada. Con la letra al 200 % no caben, y antes la barra cortaba el nombre de la app hasta dejarlo en nada, partía «Ajustes» sílaba a sílaba y crecía hasta meterse en la barra de estado. Lo decide una medida, no un umbral de escala: se mide el nombre y las tres etiquetas con la misma letra con que se dibuja la barra y con la escala vigente, más el relleno de cada botón y los márgenes, y se compara con el ancho disponible. Ninguna etiqueta se parte —todas de una línea, sin ajuste—, el nombre se ve y **las tres entradas siguen alcanzables siempre**: el menú no esconde ninguna, solo las agrupa. El glifo «⋮» no se lee en voz alta: el botón lleva su descripción, «Más opciones».

Recién instalada, la app dice: «Pega un texto o importa un archivo para empezar». El inicio no enseña ningún WPM.

«Seguir leyendo» solo propone **textos troceados**. Los de la fase 1, guardados sin trocear, no salen ahí porque no hay trozo que proponer: se abren desde su ficha o desde los textos recientes, y es el lector quien los trocea al entrar.

**La biblioteca y la ficha de cada texto** están en doc. 05 §6, con la ingesta que las llena, y no se repiten aquí. Lo que es de esta sección: la búsqueda va bajo la barra superior y no dentro de su título —un campo de texto en una barra de 64 dp queda apretado—, y los filtros se despliegan desde una acción de la barra. Cada acción de la ficha que puede fallar —trocear un texto de la fase 1, quitarlo, guardar el género, abrir las notas— dice qué pasó en un aviso cerrable, y ninguna deja un control desactivado; si la ficha entera no se puede leer, se dice en lugar de quedarse cargando. El motivo es concreto: una excepción en un hijo de `viewModelScope` no la absorbe su `SupervisorJob` y se llevaría el proceso.

Desde la fase 6 la ficha enseña también las **lecturas** del texto: cada paso que lo leyó, de una lectura de un texto o de una sesión con plan —una sesión con plan no nombra texto en su fila, lo nombran sus pasos—, con el día, el trozo, la sesión y su paso, el modo y su comprensión: el porcentaje bruto, «2 de 3» con los tres ítems de un paso del par (doc. 06 §7) o «sin medir». Ningún WPM, como en el resto de la ficha. Si las lecturas no se pueden leer, la sección no sale y el resto de la ficha sigue. Desde la fase 9 una continuación que llegó al final sale como trozo terminado, y en un texto propio la ficha lleva «Seguir leyendo» de corrido con el lugar en el libro (doc. 05 §6) y la tarjeta «Preguntas del libro» (§8.5).

**Las estadísticas básicas** (`:feature:stats`, fase 3; por modo desde la fase 4 y por pasos desde la 6) son lo que hay mientras llega el dashboard de §8.1–8.3, y siguen sus reglas. Arriba, las medias de **velocidad efectiva, WPM real y comprensión por modo**, cada una con sobre cuántas lecturas va, solo sobre las **medidas y dentro del análisis**; las demás se cuentan aparte («quedan fuera 2 sin medir y 0 excluidas»). **La velocidad efectiva media sale de una sola fórmula**, como la tarjeta «Comparación de modos» del panel (G331, doc. 10 §122d): las dos elegibles en Ajustes dan números distintos de la misma velocidad y la misma comprensión, y una media que las mezclara subiría o bajaría por un ajuste y no por el lector. Se elige la conocida con más lecturas medidas y, a igualdad, la primera vista; las demás **quedan fuera y se dicen** —cuántas se midieron con otra y cuántas no dicen la suya—, y si a una condición le toca quedarse sin ninguna, su efectiva media sale vacía. El aviso solo sale cuando hay algo fuera. El WPM y la comprensión medios no dependen de la fórmula y van sobre todas las medidas. **Una lectura de un texto que no presentó ninguna palabra no es una lectura**: se abrió y se salió, o se cerró por caducidad sin leer, y su «WPM real 0» es dividir cero entre cero y no una velocidad (doc. 00 P1, regla 2), así que no cuenta aquí ni en los recuentos; su fila sigue en la base, que no se toca. Desde la fase 6 las medias salen de las **lecturas** —los pasos que leen un texto y empezaron—, no de las filas de sesión: una completa lee en cuatro modos y cada lectura cuenta en el suyo, con su propia comprensión y su propia exclusión (doc. 04 §6.6), y la fila `ADAPTIVE` de la sesión no es una lectura de ningún modo. Una lectura de un texto aporta su paso 0, espejo de la sesión, así que da lo mismo que antes; sus pasos no se leen de la base, y los de una sesión con plan cerrada, una vez. Un paso de lectura sin preguntas (las fijaciones y los grupos de la completa) cuenta como «sin medir». **Las lecturas del par no entran en las medias**: con tres ítems su comprensión no es una medida por sí sola (G51, doc. 06 §7), y lo que se enseña en porcentaje tiene que llegar al suelo de cuatro. Van aparte, en **recuento** por modo —«En recuento: RSVP, 5 de 9 · RSVP con ORP, 7 de 9»—, como en el resumen de la sesión (§7.4), sin WPM, y no se cuentan como «sin medir». Los ítems de cada lectura son el `questionCount` de su paso de preguntas inmediatas; una sesión de un texto no los guarda, y su comprensión solo existe con cuatro o más (el generador y Ajustes no bajan de ahí), así que cuenta como medida. Juntar los ítems del par entre sesiones hasta llegar al suelo y enseñarlo en porcentaje mezclaría en una media del modo lecturas pesadas por ítems con lecturas pesadas por lectura: no se hace.

**«Texto en dos columnas» es una fila propia, separada de «Lectura convencional»**, en las medias y en el recuento. Las dos comparten `mode` —la variante de §2.4 es el modo 1 con `columnCount = 2`— y sin el filtro (`readsInColumns`) una séptima condición de lectura se promediaría con la condición de control, que es justo lo que G90 vino a arreglar. Una fila de sesión de línea base tampoco dice «se cerró antes del texto del nivel», que de una línea base es falso: sus dos lecturas ocurrieron y cuentan en las medias de su modo, y lo que no hay es un texto del nivel del que sacar los números de la fila (§6.2).

Debajo, **«Ejercicios»**: de cada uno con alguna pasada, cuántas lleva y su **último umbral que cuenta**, con su nivel y en su unidad —las columnas en ms por salto, nunca en WPM; un umbral contra el extremo de la rejilla como «≥ tope» o «≤ suelo»—. La tendencia es una recta ajustada solo con **cinco umbrales o más** del mismo nivel, que cuenten y que sean una medida (un límite censurado no lo es); con menos, «aún no hay datos suficientes para una tendencia», como §8.3. No se cruza con la lectura: esa correlación es de la tarjeta «Ejercicios» del dashboard (§8.2, fase 7), y la pantalla lleva el aviso de doc. 01 §2.6 como evidencia: lo habitual es mejorar en la tarea entrenada y no en otras.

Debajo, **las sesiones**, cada una con su WPM real, su comprensión o «sin medir» y su velocidad efectiva; ninguna columna de WPM que ordenar. La de una sesión con plan dice su clase y enseña los números de su texto del nivel, con su modo, su título y su exclusión, y que sus demás lecturas **medidas** cuentan en las medias de su modo; si se cerró antes de leerlo, no enseña números —un «0 WPM» se leería como una medida— y lo dice, sin prometer que lo leído antes cuente en alguna media: en una corta lo único anterior son las fijaciones, sin preguntas, y en una completa, además, el par, que va en recuento. **Cada clase dice su propio motivo cuando no hay números**, porque no es el mismo: la **línea base** y la **ronda de transferencia** no los tienen nunca —ninguna de sus lecturas resume la sesión, y cada una cuenta en las medias de su modo (§6.2, doc. 08 §4.1)—, y la frase de la ronda vale también para una **parcial de una sola prueba**, que existe porque una prueba sin texto no impide las otras, y **no dice qué prueba es cada una** (doc. 10 §134c); una completa o una corta se cerraron antes de su texto del nivel; una lectura de un texto o un **experimento**, antes de presentar su texto. Un **experimento** sí se resume en una fila, con su título, su modo y sus números: no tiene paso del nivel —no cuenta para ninguno— pero lee **un solo** texto por construcción (doc. 08 §3), y esa lectura es la sesión; por eso tampoco lleva la nota de «las demás lecturas», que es de la completa y de la corta. Antes, cualquier sesión con plan sin números decía «se cerró antes del texto del nivel», y de un experimento y de una ronda de transferencia eso era falso: ninguna de las dos tiene texto del nivel. Si las sesiones o sus pasos no se pueden leer, la pantalla lo dice en vez de quedarse cargando. **Leyendo de corrido** (fase 9, §2.8) cada trozo es una sesión «sin medir», y cada una sale aquí como una fila más: un libro deja cientos. Las medias no las cuentan, porque solo promedian lo medido. Agruparlas por tanda está sin hacer.

### 8.1 Gráfico principal: WPM × comprensión

```
Bucket: palabra a palabra · informativo ▾        (32 observaciones)
Comprensión (corregida)
100% ┤
     │  ● = con ORP      ○ = sin ORP
 95% ┤     (los dos modos de este bucket)
     │    ○
 90% ┤  ● ○        ╌╌ curva ajustada
     │   ●  ○      ▁▁ banda de confianza
 85% ┤      ●  ╌╌●
     │        ○╌╌
 80% ┼┄┄┄┄┄┄┄┄┄┄┄┄╌●╌┄┄┄┄┄┄┄┄┄┄┄┄  ← objetivo (85 % bruto = 80 % corregido)
     │                ╌╌○
 75% ┤                    ╌╌●
     │                        ╌╌
 70% ┤                            ╌╌
     └──┬─────┬─────┬─────┬─────┬─────┬──
       250   350   450   550   650   750  WPM
                   ↑
              435 sostenible (de este bucket)
```

**El eje y la línea de objetivo no están en la misma escala, y el dibujo lo dice.** El eje es la comprensión **corregida por azar**, que es sobre la que se ajusta la curva, y el objetivo se configura y se enseña en **bruta** (doc. 10 §175a, doc. 04 §6.2): con `k = 4`, el 85 % bruto es el 80 % corregido, y la línea va donde manda la conversión, no en el 85 % del eje. La versión anterior de este dibujo ponía la línea en el 85 % de un eje corregido, que es un objetivo distinto —más exigente— del que el usuario cree tener puesto. La etiqueta lleva los dos números por eso, y la sostenible sale de donde la curva cruza **esa** línea.

Es el gráfico que responde a la pregunta del proyecto. El objetivo no es empujar los puntos a la derecha: **es empujar la curva entera hacia arriba y a la derecha.** Un selector permite superponer la curva de hace 20 sesiones para ver el desplazamiento, siempre del mismo bucket: dos buckets no son dos momentos de lo mismo.

**Selector de bucket** (decidido el 25-09-2026). Arriba del gráfico va un selector de bucket —familia de modo × familia de género, las dieciséis de doc. 10 §92b— y la nube se filtra al elegido: se dibujan **su** curva, **su** banda y **su** velocidad sostenible. La versión anterior de este dibujo ponía tres familias de modo en la misma nube con una sola curva ajustada, y eso no se puede ajustar: la curva es por bucket (§92b, doc. 04 §6.2), un ajuste sobre modos mezclados no describe ninguno, y el «435 sostenible» del eje no sería de nada en concreto, porque la sostenible se define como el WPM en que la curva **de un bucket** cruza el objetivo de comprensión. Con el selector, cada número del gráfico tiene dueño.

Cómo convive con que «las estadísticas siguen separando por modo» (§92b, su última frase): el bucket agrupa **familias**, y dentro de una hay más de un modo —palabra a palabra lleva RSVP y RSVP con ORP; página con ritmo, fijaciones guiadas y marcapasos—. El selector elige lo que se ajusta; el símbolo de cada punto sigue diciendo **qué modo** lo produjo, que es lo que §92b pide y lo que permite ver el par con y sin ORP en el mismo gráfico. Lo que **no** se hace es ajustar una curva por modo dentro del bucket: el adaptativo no la tiene, y dibujar una que el sistema no usa para decidir nada sería enseñar un modelo inventado.

Un bucket flaco no se disimula: por debajo de las observaciones que la curva necesita (ocho, doc. 04 §6.2) se enseñan los puntos y se dice cuántos hay, sin curva, sin banda y **sin sostenible** —es la regla de §8.3 sobre tendencias, con el umbral que pone la curva en vez de los cinco puntos—. El selector nombra cuántas observaciones tiene cada bucket, para que elegirlo no sea a ciegas, y **abre por defecto el que más tiene**: es el único cuya curva dice algo, y el criterio es determinista, así que dos aperturas seguidas no cambian el gráfico; un empate lo rompe el orden de las familias de §92b.

**Implementado con un `Canvas` de Compose, sin Vico** (decidido el 26-09-2026). Las versiones anteriores de esta línea decían «con Vico y una capa a medida», y eso ya no describe lo que hay: conviene saber por qué, para que nadie lo lea como un descuido y lo «arregle».

El gráfico pide cinco capas y Vico 3 trae hecha **una**:

| Capa | Vico 3 |
|---|---|
| Nube de puntos con **un símbolo por modo** (● con ORP, ○ sin ORP) dentro del mismo bucket | No: sus capas de puntos no distinguen la serie por forma dentro de una nube |
| **Curva ajustada** del bucket (la logística de doc. 04 §6.2, evaluada punto a punto) | Sí, como línea; es la única |
| **Banda de confianza** alrededor de la curva (`predictError`) | No |
| **Línea de objetivo** en su propia escala —el objetivo va en bruta y el eje en corregida— | No |
| **Marca bajo el eje** con la velocidad sostenible del bucket | No |

Es decir: cuatro quintas partes del gráfico eran la «capa a medida» que esta misma sección ya admitía, y la quinta es una polilínea sobre un `Canvas`. Traer Vico para eso habría añadido una biblioteca, su modelo de datos y su ciclo de vida de ejes para ahorrar unas líneas de `drawPath`, y habría dejado el dibujo repartido entre dos sistemas de coordenadas —el suyo y el de las cuatro capas propias— justo donde la escala del eje y la de la línea de objetivo **no coinciden a propósito**, que es el error que esta sección más cuida.

**Vico sigue en `gradle/libs.versions.toml`, sin usar y dicho que lo está**, por si el gráfico crece hasta necesitar lo que sí trae hecho (ejes con zoom, desplazamiento, marcadores).

### 8.2 Las demás tarjetas

| Tarjeta | Contenido |
|---|---|
| **Velocidad sostenible** | Serie temporal con su banda de confianza y el objetivo de comprensión al lado, del bucket que diga el selector de §8.1. La métrica principal del progreso, no el WPM máximo, y **no es un WPM de resultado**: es la abscisa donde la curva del bucket cruza el objetivo (doc. 04 §6.2), así que lleva su comprensión en la definición |
| **Comparación de modos** | Barras de **velocidad efectiva** por modo —`wpm × comprensión` (doc. 04 §7.2), que no existe sin comprensión medida (doc. 03 §5), así que la tarjeta no puede saltarse la regla 2, y con el aviso de §7.2 en la pantalla donde sale—, solo con textos equiparados por la dificultad congelada del trozo que leyó cada paso (doc. 03 §6). Agrega **pasos** y no filas de sesión, desde la fase 6, y «texto en dos columnas» es una barra propia, aparte de «lectura convencional» (G90, el filtro `readsInColumns` de §8). Debajo, en letra pequeña, cuántas lecturas lleva cada una: cuatro no deciden nada |
| **Por género** | Mapa de calor de los dieciséis buckets de doc. 10 §92b —familia de modo × familia de género—, con la velocidad sostenible de cada uno como color. No es «género × velocidad sostenible» a secas: sin la familia de modo en el otro eje, cada celda mezclaría buckets con curvas distintas. Una celda sin las observaciones que la curva pide se dibuja vacía y lo dice, y no se rellena con la de otro bucket ni con una media global |
| **Fatiga vs. velocidad** | Dispersión que responde a *«¿a qué velocidad mantengo comprensión sin disparar la fatiga?»*. Un punto es una **lectura medida**, con su fatiga declarada, su WPM y su comprensión en el punto: sin la comprensión la pregunta de la tarjeta no se puede contestar, y el gráfico sería un WPM de resultado suelto (§8.3). Las lecturas sin comprensión medida no se dibujan y se cuentan aparte, como en las medias de §8 |
| **Transferencia** | **Velocidad efectiva** en texto convencional no entrenado —modo 1, corpus curado, regla 8—, en la serie contra sesiones de entrenamiento de doc. 08 §4.3, con su línea base marcada y la nota obligatoria de esa sección. No son barras pre/post: con seis pruebas, dos barras esconden justo lo de en medio. **Filtra por el modo y no solo por el origen**: de las sesiones de transferencia y de línea base entran las lecturas **del modo 1 a una columna**, que es la condición de control y lo que la tarjeta dice medir. Queda fuera la **prueba 1, que se lee en RSVP** (doc. 08 §4.1), porque mide la mejora dentro del formato entrenado y no la transferencia a texto convencional; y el modo 1 **en dos columnas**, que es otra maquetación (§8, G90). Las pruebas 2, 3 y 4 entran las tres en la misma serie, y la línea base entera, marcada. Lo que la tarjeta cuenta como dejado fuera es solo lo que descarta **de entre sus lecturas**: la prueba en RSVP no es una omisión de esta serie, es de otra medida, y sigue contando en las medias por modo de §8. La tarjeta más importante y la que más tarda en tener datos |
| **Retención** | Curva de olvido: inmediata / 10 min / 24 h / 7 días. Las dos diferidas —24 h y 7 días— **solo en textos propios**, no solo la de 7 días: en la fase 7 ninguna se mide sobre texto curado, porque les tocaría la variante C y la C no está escrita (doc. 06 §7 y §2.4); la inmediata y la de 10 minutos sí se miden en los dos. El eje del retraso es el tiempo **desde el fin de la lectura hasta que se respondió**, nunca la etiqueta de la ventana, y se obtiene de dos sitios distintos porque los puntos vienen de dos tablas: en la inmediata y los 10 minutos, `answer.answeredAt` menos el `completedAt` del paso de lectura (doc. 03 §5); en las diferidas, `RetentionWindows.effectiveDelay` (`:engine:metrics`), que es `(completedAt − scheduledFor) + nominal(delayBucket)` —`retention_probe` **no tiene `answeredAt`** (doc. 03 §2.5), y la resta sola daría otra cosa—. Una sonda respondida fuera de plazo va en un grupo aparte, nunca descartada (doc. 10 §95b), con su retraso real y no el nominal. Una sonda sin responder no es un cero: no entra en la curva y se cuenta aparte, porque dibujar la curva sin ella la deja mejor de lo que fue |
| **Retrocesos** | Retrocesos por cada 100 palabras frente al WPM **pedido** —un control, no un resultado (doc. 10 §179a)—, con la comprensión de cada lectura en el punto. Solo de los modos del lector RSVP: el modo 1 no los mide y sus marcas de relectura no son retrocesos (§3, §7.4). Si suben con la velocidad, la velocidad es prestada; y eso es una frase sobre la comprensión, así que la comprensión tiene que estar en el gráfico para poder decirla |
| **Ejercicios** | **Dos series sobre el mismo eje de tiempo y ningún coeficiente**: los umbrales de cada ejercicio con su unidad (`drill_result.thresholdEstimate` y su `thresholdUnit`: milisegundos, grados o elementos según el ejercicio, doc. 03 §2.8) y la **velocidad efectiva** de las lecturas del mismo periodo (`wpm × comprensión`, doc. 04 §7.2), que es la medida de lectura que lleva su comprensión dentro y por eso puede ir en esta tarjeta sin saltarse la regla 2. **No hay coeficiente de correlación ni valor p**: con el suelo de cinco puntos de §8.3 un coeficiente sería ruido con tres decimales, y doc. 10 §131 recomienda no mostrar p con N=1. La tarjeta **no afirma que una serie explique la otra** —la mejora en una tarea entrenada suele no transferirse (doc. 01 §2.6)—: enseña si se mueven juntas y deja la conclusión al usuario, como el resto del dashboard. Un umbral que toca un extremo de la rejilla se dibuja como límite y no como medida (doc. 01 §2.13) |
| **Volumen** | Sesiones, tiempo entrenado y palabras procesadas — deliberadamente en último lugar. **Sin racha de días** (doc. 10 §127d): una racha empuja a sesiones vacías solo por mantenerla, y una sesión vacía es un dato malo en la serie |

**Los tres retrasos de una sonda, con su nombre en el código, porque los documentos usan dos veces la palabra «real».** Quien implemente la curva de olvido tiene que elegir uno, y los tres existen:

1. El **nominal** de la ventana (`RetentionWindows.nominalOf`): 24 h o 7 días. Es lo que se pidió, no lo que pasó: `delayBucket` es una etiqueta de plan (doc. 03 §5). **No va nunca en el eje**; es lo que agrupa los puntos y lo que nombra la serie.
2. El **retraso efectivo** (`RetentionWindows.effectiveDelay`, doc. 06 §7: «el retraso efectivo se guarda siempre, no el nominal»): del fin de la lectura a la respuesta. **Este es el eje.** Una sonda de 24 h respondida a las 40 h vale 40 h, y una de 7 días respondida puntual vale 7 días. Es la magnitud que doc. 03 §5 llama «retraso real» al hablar de la inmediata y de los 10 minutos, donde se mide con `answeredAt` porque esas respuestas no tienen cita.
3. Lo que se tardó **de más sobre la cita** (`completedAt − scheduledFor`; `overshoot`, en `RetentionTiming`). Es lo que doc. 10 §95b llama «retraso real» —la misma palabra para otra magnitud—, y **no es lo mismo que el 2**: le falta el nominal. Sirve para una sola cosa, decidir si la respuesta entró en la ventana de gracia (`RetentionWindows.graceLimit`, el 25 % del nominal 🟦, doc. 01 §2.14), y es lo que agrupa aparte a las de fuera de plazo. Solo existe en las diferidas: la inmediata y los 10 minutos no tienen `scheduledFor`.

Confundir el 3 con el 2 es el error concreto que hay que evitar, y tiene una forma reconocible: **una sonda de 7 días respondida puntual daría 0**, y todos los puntos diferidos se apilarían en el origen de la curva. La versión anterior de la fila «Retención» invitaba a ese error por otro camino —nombraba `answeredAt` menos el `completedAt` de la lectura, que es la fórmula de la inmediata y de los 10 minutos, para una fila que **no tiene `answeredAt`**—, y quien no encontrara el campo usaría lo que hay. En el código el contrato canónico está en el KDoc de `RetentionProbeEntity.scheduledFor` y la aritmética, en `RetentionWindows`: la curva no vuelve a derivar ninguna de las tres.

**Qué se corrigió de esta tabla en la fase 7**, porque una tabla de tarjetas es de donde alguien copia al implementar y siete filas describían algo que otro documento ya había cerrado de otra manera: la **racha** de Volumen, que §127d quitó al abrir la fase; el WPM de resultado sin su comprensión en **Retrocesos** y en **Fatiga vs. velocidad**, que §8.3 prohíbe «ni en tarjetas, ni en gráficos, ni en resúmenes» y que en la segunda además dejaba su propia pregunta sin poder contestar; el mapa de calor de **Por género**, que sin la familia de modo en un eje mezclaba buckets con curvas distintas (§92b); y las «barras pre/post» de **Transferencia**, donde doc. 08 §4.3 dibuja una serie y nombra la medida —manda doc. 08, que es donde vive el experimento—. **Velocidad sostenible** no estaba mal, pero decía «serie temporal» de un número que es un WPM: se explicita que su comprensión va en la definición, para que nadie la pinte sola creyendo que cumple la regla 2.

Y dos más al escribir el cimiento de la retención, que son las filas 6 y 7: en **Retención**, la fórmula del eje —la de arriba— y la restricción a texto propio, que se ponía solo en la ventana de 7 días cuando en la fase 7 **ninguna** de las dos diferidas se mide sobre texto curado (`ScheduleRetention` devuelve `CuratedWithoutVariant` y `QuestionResolver.forRetention` devuelve `null`, los dos en `:domain`); y en **Ejercicios**, la única fila que se había quedado sin nombrar su medida —«con su correlación con la lectura»—, que es por donde se colaba un WPM de resultado sin comprensión. Se cierra con **dos series y ningún coeficiente**: qué se dibuja y qué no está en la fila.

### 8.3 Lo que el dashboard no hace

- **No enseña un WPM de resultado sin su comprensión.** Ni en tarjetas, ni en gráficos, ni en resúmenes: si la comprensión no se midió, lo dice, «sin medir» (doc. 00 P1). La regla es para resultados; el WPM objetivo o en curso del lector, los controles y los ajustes sí pueden ir solos (doc. 10 §179a).
- **No felicita por subir el WPM.** Felicita por subir la velocidad **efectiva** o por desplazar la curva.
- **No muestra tendencias con menos de 5 puntos.** Muestra los puntos y dice "aún no hay datos suficientes para una tendencia".
- **No compara al usuario con nadie.** No hay medias de otros usuarios, no hay percentiles, no hay tabla de clasificación. Este es un instrumento N=1.
- **No oculta los resultados incómodos.** Si RSVP sale peor que la lectura convencional, la tarjeta lo muestra con la misma prominencia que si saliera mejor.

### 8.4 Experimentos y pruebas de transferencia (fase 8)

Tres pantallas en `:feature:experiments`, el módulo 42 (doc. 02 §3 y §4; lo que miden, en doc. 08 §2–§4). Es **todo lo que se ve de un experimento**: las tres capas de debajo —las tablas, el motor y la persistencia— no traen ni una cadena, salvo los dos avisos que la restauración añadió a Ajustes (doc. 03 §5). Y es donde se **redacta** lo que el proyecto no guarda escrito: el nombre de cada experimento, y sobre todo **la predicción, que se guarda estructurada y se vuelve a redactar en prosa desde esa estructura cada vez que se lee** (doc. 09 G334). No hay una prosa guardada que pueda acabar diciendo otra cosa que la estructura que el informe juzga.

**Se llega desde el inicio**, con una tarjeta entre «Ejercicios» e «Importar un archivo», y no desde la barra superior: con tres acciones y la letra al 200 % la barra ya se queda sin sitio (§8). Su subtítulo **describe la pantalla** y no dice si hoy se puede preregistrar alguno: eso depende del corpus, lo cuenta la lista y decirlo en dos sitios es como acaban contradiciéndose (doc. 09 G309). Es la **única** entrada, y es de primer nivel a propósito: la lección de G293 y G326 es que declarado no es registrado, registrado no es enlazado y **enlazado no es usable**.

**La lista** (`Experiments`). Arriba, qué es un experimento y que la hipótesis y la predicción quedan bloqueadas. Debajo, **los cinco del catálogo** en el orden de doc. 08 §3, cada uno con su nombre, **qué compara dicho en palabras** —«Compara RSVP palabra a palabra (modo 2) con lectura convencional (modo 1)»— y qué se puede hacer con él hoy:

- **Los cuatro que comparan dos condiciones** dicen lo que pide su reparto: «24 trozos de texto curado de calidad A, nunca leídos y del mismo género: 12 sesiones por condición, dos condiciones». Lo dicen también los que hoy no se pueden empezar, porque es lo que explica qué haría falta.
- **A**, la línea base: no se preregistra, se mide, y se dice desde dónde (el Perfil, antes de entrenar). Es el único sin reparto que contar.
- **C**, retirado de la v1 (doc. 08 §8, decisión 7), y **E**, al que le faltan los trozos que pide: los dos quedan **descritos y sin botón**. Un experimento que no se puede empezar sigue explicando qué compararía y por qué no.
- **«Preregistrar» sale solo en B y D**, que son los de la v1 (doc. 10 §176d).
- **Con un experimento en curso**, en lugar de «Preregistrar» sale el motivo **con el nombre del que está abierto**: un botón que va a decir que no es peor que no tener botón, y «hay otro» sin decir cuál no se puede arreglar.

**Por qué hoy no se puede preregistrar ninguno, y dónde se dice.** El corpus viaja como calidad B hasta que el usuario firme sus ítems (A5, doc. 06 §2.4), así que no hay 24 trozos de calidad A. La lista dice **qué pide** y **qué sube un conjunto a calidad A** —«cuando lo revisas y lo firmas tú»—, y los números concretos los da la negativa del preregistro, que es quien puede contarlos: cuántos hacen falta y cuántos hay **depende del género elegido**, y el género es un campo del formulario. No se dice que el corpus «no exista» ni se enseña un error genérico.

Debajo, **los experimentos ya preregistrados**, si los hay: su nombre, qué compara, cuántas plazas lleva cumplidas de las repartidas y si sigue en curso o está cerrado. **Ninguna medida**: un WPM de resultado no viaja sin su comprensión (regla 2), y eso es la tercera pantalla. Al final, **la tarjeta de la ronda de transferencia**: qué es una ronda, y si toca —cuántas lecturas trae y cuántas se quedan fuera, separando lo que falta por su causa: los conjuntos sin firmar y los textos que no existen— o cuántas sesiones de entrenamiento faltan para la siguiente. Desde la fase 9 **una tanda de lectura de corrido cuenta como una sola sesión** (§2.8): el recuento es el de `trainingSessionsIn`, la única casa del eje de doc. 08 §4.3, y el panel lee de ella.

**El preregistro** (`ExperimentSetup`, doc. 08 §2). El formulario, con el **nombre** prellenado y editable, la **hipótesis** en prosa libre, la **predicción por sus partes** —medida, dirección, condición y diferencia mínima—, el **diseño**, que no se elige (contrapeso ABBA), las **sesiones por condición** (12 de partida, que se mueven de dos en dos porque el contrapeso pide un número par), el **género**, el **WPM objetivo** y, solo en el que agrupa, las **palabras por fijación**, que nunca bajan de dos: con una no hay grupo y el experimento se compararía consigo mismo.

Tres cosas que son el motivo de que esta pantalla exista:

- **La predicción no tiene campo de texto.** Se arma con controles y **se redacta debajo**, en una tarjeta aparte, y esa frase es la que se lee antes de decidir: «Predigo que … dará al menos 20 WPM efectivos más que …». La frase empieza siempre por «Predigo que» para que una etiqueta de modo en minúscula no abra frase, y la diferencia lleva su unidad dentro.
- **El aviso de doc. 08 §2 va con sus palabras** —«Una vez empieces no podrás cambiar la hipótesis ni la predicción»— y es verdad, no una advertencia: la fila nace bloqueada y ninguna consulta la reescribe (doc. 09 G337).
- **Cada negativa dice qué falta**, con el dato que hace falta para arreglarlo, y **ninguna dice «error»**: no hay textos de calidad A de ese género y son tantos de tantos; ya hay otro en curso, y se llama así; falta la hipótesis; la predicción no se podría comprobar; el WPM objetivo no cabe en la condición agrupada, con el tope y de dónde sale. Ninguna escribió nada, así que el formulario sigue en pie y se arregla y se vuelve a intentar. Cualquier cambio retira la negativa anterior, que describía lo de antes del cambio.

**El experimento y su informe** (`ExperimentRun`, doc. 08 §3.2). Es la misma pantalla antes y después de cerrar. Enseña, de arriba abajo: la **cabecera** (el nombre, de cuál de los cinco salió, qué compara, «12 + 12 sesiones», cuántas van y si sigue abierto); **lo que el preregistro congeló** (la hipótesis, el género, el WPM objetivo, las palabras por fijación y el móvil, con la nota de que un experimento vale en uno solo); **la tabla** de las cinco medidas de doc. 08 §3.2 —WPM real, comprensión, velocidad efectiva, retrocesos por 100 palabras y fatiga visual— cada una con su valor por condición y **sobre cuántas sesiones va**, que es su denominador; **la diferencia y la dispersión propia** de la medida que la predicción nombra; **la predicción redactada y su veredicto**; **lo que el informe no puede prometer**; **la plaza que toca**; la **conclusión**; y **cerrar el experimento**. Lo que no es evidente:

- **Las cinco filas van siempre juntas y en su orden.** Es lo que hace que el WPM real no se pueda pintar sin la comprensión de esas mismas lecturas (regla 2).
- **Una fila que no compara entre esas dos condiciones se enseña igual**, sin números y con su motivo: los retrocesos contra un modo de página, que no los cuenta —guarda marcas de relectura—. Si faltara se leería como «esa medida no se midió», que es otra cosa.
- **Sin ninguna lectura medida no se finge una tabla**: se dice que no hay datos todavía, y eso no es un cero. Y **con sesiones en una sola condición** se dice que lo que falta es la otra, que es otra frase: decir «no hay datos» de unas lecturas que sí se midieron sería el error simétrico de P1 (doc. 09 G315).
- **La diferencia y el «estos datos no distinguen las dos condiciones» son dos frases distintas del veredicto**, y se dicen las dos: una predicción puede cumplirse con una diferencia más pequeña que la variación normal entre las sesiones del propio lector. Con **dispersión cero** se dice lo que eso significa: cualquier diferencia, incluso ninguna, la alcanza.
- **Lo que el informe no puede prometer** son cuentas, no disculpas: cuántas lecturas quedaron fuera de las medias y por qué cada una, con qué fórmula de velocidad efectiva están hechas y cuántas dejó fuera por no compartirla, cuántas se presentaron con otra configuración que la primera de su condición, qué se sabe del periodo de fotograma —sin filtrar y sin inventar umbral— y, cuando aplica, que no filtra por la precondición de duración de la condición agrupada. Con cero divergencias **no se dice que todo fuera igual**: la sesión congela 56 columnas, y el tamaño de la pantalla o el brillo no están entre ellas.
- **La conclusión la escribe el usuario**, y es lo único de la fila que se puede reescribir (doc. 10 §132b). **Cerrar** pide confirmación y dice **cuántas sesiones quedan sin leer**, porque cerrar antes de tiempo compara menos de las que el preregistro planificó.
- **La plaza que toca se enseña y se puede empezar desde aquí** (el cierre de la fase 8), con su número y su condición, y con el aviso de si algún ajuste que la fila no congela se movió desde la sesión anterior de esa condición. Empezar escribe la sesión y lleva al anfitrión de una sesión con plan; si otro toque acaba de reclamar esa plaza, se dice y la pantalla se recarga, porque la siguiente puede ser del otro brazo. Lo mismo en la tarjeta de la ronda de transferencia, que ofrece empezar **cuando vence**: mientras no venza dice cuántas sesiones faltan, y no un botón que no haría nada.

**El lector durante un bloque de un experimento** (doc. 10 §179c, decidido al abrir la fase 8). El **WPM no se ve**: ver la velocidad mientras se mide es una fuente de expectativa (doc. 08 §1). Y **tampoco se cambia**, que no es un extra sino lo que hace que ocultarla tenga sentido: la fijó el preregistro y **es** la condición que se compara, igual que el par lo es un piso más abajo (§7.1). Unos botones que mueven un número invisible no son un control. Por eso el panel no tiene fila de velocidad (§2.7) y la línea de abajo se queda **con la palanca sola** —«3 palabras/fijación» en el modo 4, «3 fijaciones/renglón» en el 5—, que no es un WPM sino un control y por §179a se puede ver. En los modos que no tienen palanca, RSVP con y sin ORP, ese lado de la línea se queda **vacío**; el otro sigue enseñando el tiempo que falta, que tampoco es un WPM. Fuera de un experimento no cambia nada: el WPM objetivo o en curso, los controles y los ajustes siguen a la vista.

**Lo que estas pantallas no dicen**, que es tan de diseño como lo que dicen:

- **No declaran ganador** (doc. 10 §132b). Ninguna cadena, ningún nombre de función y ningún color dicen cuál de las dos condiciones es mejor. La predicción habla de la condición que dará el **valor más alto** de la medida, que es literalmente lo que el informe comprueba, y con los retrocesos o la fatiga el valor más alto es el **peor**: se dice en el texto de ayuda. Los números, el veredicto de la predicción que escribió el usuario y su propia variación; la conclusión, él.
- **No dicen cuál de las pruebas de transferencia es la clave** (doc. 10 §134c). La tarjeta cuenta cuántas lecturas trae la ronda y **no cuáles**, y dice que la aplicación no dice qué mide cada una, porque saberlo cambiaría cómo se lee.
- **No dan un valor p ni un intervalo de confianza** (doc. 10 §131b). La comparación es contra la dispersión propia entre sesiones, y esa dispersión lleva su etiqueta 🟦: es una elección de esta aplicación (doc. 01 §2.15).
- **No prometen en presente lo que la aplicación no hace.** Ni al revés: desde el cierre de la fase 8 la plaza que toca y la ronda que vence **se pueden empezar**, y lo que no se puede es alcanzarlas hoy —un experimento pide 24 trozos de calidad A y la primera ronda diez sesiones—, que es distinto de que falte el botón y se dice distinto.

### 8.5 El cuestionario del libro (fase 9)

Hasta unas quince preguntas de opción múltiple sobre lo leído de un libro propio, que escribe un modelo en el PC del usuario (doc. 06 §4; qué preguntas entran, en su §4.8). **No es una medida, y lo dice en todos sus estados**: sus respuestas no van a ninguna sesión ni a `answer`, así que no cuentan en ninguna media ni mueven el adaptativo, y el resultado va en **aciertos**, nunca en porcentaje ni junto a un WPM (regla 2). La pantalla vive en `:feature:comprehension` (`BookQuiz*`), sin módulo nuevo, porque comparte las piezas del cuestionario de siempre —la tarjeta de la pregunta, la lista de la corrección y el recorte de la evidencia sobre el cuerpo del trozo—; y tiene su destino, `BookQuiz(textId)`, y no el cuestionario de siempre con otro propósito.

**Se llega** desde la **ficha** del texto, **cuando quieras**, encima de ella —es la entrada que `ReachableDestinationsTest` ata por su nombre—, y desde el **resumen de la tanda** al terminar el libro, sustituyendo al lector (§7.4). Las dos entradas piden un solo cuestionario aunque se toquen dos veces: empezar uno no tiene cerrojo.

**La tarjeta de la ficha, «Preguntas del libro».** Sale solo en un texto que puede ir al modelo del PC —propio, no reservado y en la biblioteca— y, en él, con la función encendida o con algo que enseñar: preguntas, uno empezado o uno entregado. Un texto del corpus no la tiene nunca, porque diría «todavía ninguna» para siempre; y con la función apagada y nada que enseñar, una tarjeta que dijera «apagado» en cada texto sería ruido. Lo que dice sale de una sola casa, la oferta (`BookQuizOffer`), la misma que mira el cuestionario, para que la ficha no diga «esperan a tu PC» con un dato y el cuestionario «falta confirmar el aviso» con otro. De arriba abajo:

- qué es: «Las escribe un modelo en tu PC. No son una medida de comprensión: no cuentan en tus estadísticas ni cambian tu entrenamiento»;
- cuántas hay listas —«18 preguntas listas», o «Todavía no hay ninguna pregunta lista»— y, si un cuestionario empezado ahora tendría menos, **por qué**: «Un cuestionario empezado ahora tendría 15: cada uno elige como mucho 15, y entre ellas no más de 2 sobre un mismo capítulo entero ni más de 2 sobre el libro entero». Sin esa nota, «Empezar con 15» después de «40 listas» parecería un error. No sale cuando el botón retoma uno empezado, que tiene las preguntas que se congelaron al crearlo;
- **lo que falta, solo si espera a tu PC**: los trozos por procesar, los capítulos por resumir y las preguntas del libro entero, y cómo acabó el último intento —«La última vez no se pudo conectar con tu PC», o «La última vez tu PC contestó con un error; se vuelve a intentar solo»—. Con los ajustes sin dejar enviar, «faltan 3 trozos por procesar en tu PC» sería falso: no esperan al PC sino a Ajustes, y lo que se dice es qué falta allí —la dirección, una dirección de la red local o confirmar el aviso de envío—;
- lo que la cola **no arregla sola**, aunque haya preguntas listas: una dirección que no responde como un Ollama que entienda la petición —«Revisa la dirección, o actualiza Ollama: hace falta la 0.5 o posterior»—, un modelo que tu PC no tiene —«En el PC: ollama pull qwen3.5:9b, o cambia el modelo en Ajustes»— y el texto del libro que falta en el móvil, porque una restauración no lo trae —«vuelve a importar el original»—;
- con la función apagada, que mientras siga así no se envía nada de lo que se lea;
- sin nada que responder, **por qué**, cuando ninguna otra línea lo dice: nada leído entero todavía; nada enviado de este libro —«se envía lo que leas con la función encendida»—; lo leído **retenido** —lo que se leyó antes de confirmar el aviso no se envía hasta volver a leer el libro, y entonces va junto con lo nuevo (doc. 06 §4.3)—; lo último no se envió —no cabía en el modelo o el texto cambió—; o «Tu PC procesó lo leído y no quedó ninguna pregunta utilizable», que se dice **solo** cuando el último intento llegó al PC y se procesó;
- el último resultado: «Último cuestionario: 11 de 15»;
- el botón: «Responder las preguntas del libro» con el libro terminado, «Responder las preguntas de lo leído» si no, o «Seguir con el cuestionario empezado». Sin preguntas ni uno empezado, desactivado: no habría nada que responder.

**La pantalla**, con el título y la línea «Preguntas generadas por un modelo en tu PC. No son una medida…» en todos sus estados:

- **Al entrar**: retoma uno empezado con el mismo alcance; con preguntas listas y nada que espere a tu PC, **empieza sin pedir otro toque**; con algo que espera a tu PC, espera; y si no, dice por qué no se puede.
- **Esperando.** Sobre qué se preguntaría —«Sobre el libro entero», o «Sobre lo leído hasta ahora: 7 de 12 trozos»—, cuántas hay listas y lo que falta, al día. **Se pone al día sola y no empieza nunca sola**, ni despierta la cola del modelo, que tiene una sola dueña (doc. 06 §4.3): ofrece «Empezar con N preguntas» —N es lo que tendría el cuestionario con los topes, no las que hay listas— o esperar, y las que lleguen después entran en el cuestionario siguiente, porque empezar congela la selección. Si lo pendiente no espera a tu PC sino a Ajustes, o a que se arregle el PC (la dirección, el modelo), lo dice y ofrece **«Abrir Ajustes»**, encima: atrás vuelve al cuestionario, que se pone al día solo. Si mientras se espera ya no queda nada pendiente, lo dice —«Ya no queda nada de este libro esperando a tu PC»— y sigue esperando a que se toque «Empezar».
- **No disponible**: «No hay preguntas que responder» y el motivo, cada uno con su frase, porque cada uno se arregla en un sitio distinto: el texto ya no está en la app; el texto no va al PC —es del corpus, está reservado o se quitó de la biblioteca—; nada leído entero; la función apagada; falta la dirección o no se entiende, está fuera de la red local sin cifrar, o falta confirmar el aviso; lo que contesta no es un Ollama que entienda la petición; al PC le falta el modelo; falta el texto del libro en el móvil; hay lo leído **retenido** hasta que se vuelva a leer el libro (doc. 06 §4.3); lo último no se envió; no se ha enviado nada todavía; o el PC lo procesó y no quedó ninguna. Se comprueban **en ese orden de lo que hay que arreglar primero**. Lo retenido va **antes** de los dos últimos porque con él dentro los dos serían falsos: lo retenido se leyó y nunca se envió, así que el PC no lo procesó, y puede que otra parte del libro sí se enviara. Los que se arreglan en Ajustes o en el PC —la función apagada, los ajustes, la dirección y el modelo— ofrecen «Abrir Ajustes».
- **Respondiendo**: una pregunta cada vez, con «Sobre: <capítulo>» encima. El capítulo se nombra con su **título tal como vino** —«Antes del primer título» si no lo tiene, «Todo el texto» si el texto no tiene capítulos, «El libro entero» para las del libro— y no con un número: el capítulo sin título de un prólogo desplazaría la numeración y contradiría la del lector. Se puede pasar sin responder, y volver. **No pide la seguridad 1–4** de doc. 10 §79b, a propósito: esa escala separa el azar **dentro de una medida**, y aquí no hay medida que filtrar. El tiempo de cada respuesta se mide con `nanoTime`, acumulado por pregunta **en memoria**, y se guarda al entregar: lo que se guarda es el de la última vez que se abrió el cuestionario (abajo). Una pregunta que no llegue en la entrega se guarda en blanco con **0 ms**, que no es un tiempo medido; desde esta pantalla no pasa, porque solo se entrega desde la última pregunta y a ella se llega pasando por todas (doc. 03 §2.11).
- **Corregido**: el total en recuento («En total», 11 de 15) y, **por capítulo** en el orden del libro y el libro entero al final, su recuento y sus preguntas con la evidencia del trozo delante, como el cuestionario de siempre. Debajo del total, por qué no hay porcentaje: son pocas preguntas por capítulo, y no son una medida de la comprensión. Las preguntas de capítulo y de libro no señalan ningún pasaje —se escribieron con resúmenes, no con el texto— y una nota lo dice una vez.
- **Si falla** preparar las preguntas o guardar las respuestas, se dice cuál de las dos: al preparar, que no se ha guardado nada; al guardar, que el cuestionario sigue sin entregar y que, volviendo sin haber leído más, se verán las mismas preguntas.

Salir sin entregar deja el cuestionario empezado, y volver con el mismo alcance lo retoma: las mismas preguntas, **desde la primera y sin nada marcado**, porque nada se escribe hasta entregar y lo elegido y el tiempo acumulado antes de salir viven en memoria y se pierden. Si se ha leído más, se crea otro y el viejo queda sin entregar, que es un hecho y no un borrador (doc. 06 §4.8); sus preguntas cuentan como ya preguntadas al elegir las del siguiente, aunque no se llegaran a enseñar.

---

## 9. Ajustes

Ocho secciones, todas plegadas al entrar, con valores por defecto sensatos para que nadie tenga que entrar nunca. Cada una llega con la fase que la usa (doc. 08 §8); en la fase 1 están la 1, la 2, la 3 y la 5:

1. **Velocidad y controles** — WPM mín./máx./inicial, paso, teclas de volumen (doc. 10 §100b) y vibración (§101b). *Fase 1.*
2. **Temporización** — constante/natural, duración mínima, tope relativo a la duración base, peso de la longitud y de las sílabas, pausas por coma/punto y coma/punto/párrafo, extra por palabra rara y extra por cifra (`numberExtraMillis`, §46d). *Fase 1.*
3. **ORP** — activar, estrategia (una de las cuatro, o el par A/B, que alterna por frase), proporción, desplazamiento e índice máximo de la personalizada, las dos estrategias del par, guía central. *Fase 1.*
4. **Agrupación** — palabras por fijación, estrategia, fijaciones por línea, nivel de guía. *Fase 4.*
5. **Apariencia** — tema del lector, fuente, tamaño, espaciado entre letras, márgenes y tema fuera del lector (el del sistema, claro, oscuro o alto contraste, que fuera del lector es el oscuro sin colores dinámicos). La fila de fuente solo ofrece las empaquetadas (§1.2). *Fase 1.*
6. **Entrenamiento** — tamaño del trozo de lectura, mínimo y máximo de palabras (doc. 10 §68d). *Fase 2.* Fórmula de velocidad efectiva, preguntas por bloque y preguntar por la seguridad. *Fase 3.* La sesión que «Entrenar» ofrece primero, completa o corta, y la distancia a la pantalla. *Fase 6.* El objetivo de comprensión y los umbrales del adaptativo no están todavía en Ajustes.
7. **Datos** — exportar, importar, borrar, tasa de muestreo del timing, informe de diagnóstico. *Fase 7.*
8. **Avanzado / experimental** — el modelo de tu PC que escribe las preguntas del libro, con su aviso. *Fase 9.* Y nada más: el LLM en el dispositivo no se hace (doc. 10 §149c) y el seguimiento de la mirada es de la fase 10, y una fila que no cambia nada sería peor que no tenerla. La lista anterior decía «LLM remoto (con su aviso), LLM en dispositivo, eye tracking».

No hay colores personalizados ni color de ancla propio: los colores salen del tema, con un ancla por tema ajustada a su fondo (§1.1), y la sesión congela los cuatro colores del tema en que se leyó.

Cada ajuste con una línea de explicación. Los que afectan a la comparabilidad entre sesiones —temporización, ORP y los de Apariencia que se ven dentro del lector— llevan un aviso: *«Cambiar esto hace que tus sesiones anteriores no sean directamente comparables con las nuevas.»* Una nota encima de las secciones lo resume. El tope de WPM, el paso y la vibración también los congela el snapshot (regla 6), aunque la pantalla no les pone el aviso, y cambiarlos a mitad de lectura pasa igual por G12 (§2.7).

**El tamaño del trozo no lleva ese aviso**, y no por descuido: no cambia la presentación y no va al snapshot, porque cada segmento guarda sus propias palabras y es eso lo que el análisis compara (doc. 03 §3). Lo que sí dice la pantalla es a qué textos se aplica: *«Se aplica a los textos que importes a partir de ahora; los que ya tienes conservan sus trozos»*, que es la consecuencia de no volver a trocear un texto con trozos leídos (doc. 03 §2.1). Las dos filas avanzan de 50 en 50 palabras y se acotan entre sí con los límites de doc. 03 §3. La del máximo dice además, **sin cifra exacta**, lo que un trozo largo le hace al modelo del PC: «si usas el modelo de tu PC, un trozo de más de unas mil palabras no cabe en él y no se le envía» (doc. 06 §4.4). Sin esa línea, Ajustes dejaba pedir trozos de hasta 4.000 palabras y la cola los cerraba fallidos a la primera sin que nada lo hubiera advertido. «Restaurar» de una sección restaura los ajustes que esa sección tiene en pantalla, todos y solo esos: en Entrenamiento, el tamaño del trozo, los tres de la comprensión, la sesión y la distancia. Hasta la fase 6 solo restauraba el tamaño del trozo, aunque la sección enseñaba ya la comprensión.

**La sesión de entrenamiento y la distancia a la pantalla** (fase 6) tampoco llevan el aviso de comparabilidad: **no van a `SessionConfigSnapshot`** (doc. 03 §3), porque no cambian cómo se presenta un texto. La sesión guarda su propio `planKind`, y la distancia no cambia cómo se presenta un texto: cada resultado de campo visual guarda la suya. La sesión es la que «Entrenar» ofrece primero (§6); con la racha de fatiga visual, ofrece la corta aunque aquí diga la completa. La distancia se introduce **a mano** (doc. 10 §115; la cámara frontal, en la fase 10), de 20 a 80 cm, y hasta entonces dice «sin introducir»: una distancia por defecto sería inventada. «+» lleva desde ahí a 20 y sube de centímetro en centímetro; «−» en 20 la deja otra vez sin introducir. La usan los ejercicios de campo visual para pasar de grados a milímetros (§4), y si falta la piden antes de empezar y la guardan aquí.

**«Avanzado / experimental»** (fase 9; lo que hace el modelo, en doc. 06 §4; las decisiones, en doc. 10 §145–§147). De arriba abajo: qué hace y qué no es —«Un modelo que corre en tu PC con Ollama escribe preguntas sobre lo que terminas de leer de tus propios textos… Son preguntas generadas por un modelo: no son una medida y no cambian tu velocidad, tu nivel ni tus estadísticas»—; el interruptor, «Preguntas del libro con el modelo de mi PC», con lo que se envía: «Se envía cada trozo que terminas de leer, si cabe en el modelo, con un resumen de lo anterior de su capítulo; de un libro que ya habías empezado, también los trozos que leíste antes. Nunca el libro entero, nunca mientras lees y nunca los textos del corpus»; la **dirección del servidor**, **vacía de fábrica** —la IP del PC de cada cual la app no la sabe, y `10.0.2.2` solo sirve en el emulador; la explicación da los dos ejemplos—, y el **modelo**, `qwen3.5:9b` de fábrica, con «Guardar»; la **línea de estado**; y «Probar conexión». Cómo funciona, que es lo que no se ve en una captura:

- **Los campos son borradores hasta «Guardar»**, o hasta la tecla de terminar del teclado: normalizar la dirección a cada tecla la reescribiría mientras se escribe. Al guardar, el campo enseña lo que quedó —`192.168.1.20` pasa a `http://192.168.1.20:11434`—; una dirección que no sirve se guarda igual, y se dice por qué: no se entiende, o es `http` fuera de la red local. Vacía no es un problema al guardar: es como sale de fábrica. Con la función encendida, guardar **otra** dirección la deja sin confirmar y abre el aviso para ella.
- **Encender no enciende: abre el aviso** de doc. 10 §147b para la dirección del campo, si sirve; si no, dice por qué y no abre nada. El aviso nombra el servidor, `host:puerto`, y dice lo que se le envía, **relleno incluido**: «Los trozos que termines de leer de tus textos se enviarán a 192.168.1.20:11434 para que un modelo escriba preguntas sobre ellos; de un libro que sigas leyendo, también los trozos que ya habías leído. No lo actives con documentos confidenciales». Con `http` añade que el texto viaja sin cifrar dentro de la red local. Rueda con la letra grande: cortarlo sería pedir que se confirme algo que no se ha podido leer entero.
- **«Enviar a 192.168.1.20:11434»** enciende la función y guarda la dirección, el servidor aceptado, el modelo del campo —para que la pantalla no enseñe un modelo mientras la cola usa otro— y, si estaba apagada, **desde cuándo** (`remoteLlmAcceptedAt`, doc. 03 §3): solo se envía lo que se lea desde entonces, con su relleno (doc. 06 §4.3). Lo que se confirma es el servidor que el aviso nombró al abrirse: nada de lo que se escriba con él abierto lo cambia. «No enviar», o tocar fuera, no escribe nada. Es el único camino que enciende la función.
- **El consentimiento vale para un `host:puerto`**, no para cualquiera: cambiar de dirección, o solo de puerto, lo vuelve a pedir. Encendida y sin confirmar, un botón **«Confirmar»** vuelve a abrir el aviso para la dirección guardada. **Apagar** borra el servidor aceptado y el instante, así que volver a encender vuelve a pedir el aviso aunque la dirección sea la misma («al activar», dice §147b).
- **La línea de estado habla de lo guardado, no de los campos**, porque es lo único que decide si se envía algo: «Activado y confirmado para 192.168.1.20:11434», o, en los tres estados que no envían —sin una dirección que se entienda, con una `http` fuera de la red local o sin confirmar—, que **no se envía nada**, con esas palabras. Apagada no dice nada: ya lo dice el interruptor.
- **«Probar conexión»** prueba lo escrito, aunque no esté guardado, y **no envía texto**: pregunta al servidor su versión y sus modelos, así que no pasa por el aviso, pero sí por la regla de la red, antes de abrir nada. Dice que está conectado a Ollama, con su versión y el modelo; que el servidor responde y no tiene el modelo, con «ollama pull» y la lista de los que tiene; que responde, pero no como un Ollama; o que **no responde**, con la pista que le falta a cualquiera que lo pruebe desde el móvil la primera vez: Ollama escucha de fábrica solo en el propio PC, y hay que abrirlo a la red (`OLLAMA_HOST=0.0.0.0`). Editar un campo cancela la prueba y quita su resultado, que ya no hablaría de lo escrito.
- **«Restaurar»** apaga la función, vacía la dirección, devuelve el modelo a `qwen3.5:9b` y olvida el servidor aceptado y el instante; también los borradores, el aviso y la prueba que hubiera en pantalla.
- **Sin aviso de comparabilidad**, y no por descuido: estos ajustes no van a `SessionConfigSnapshot` (regla 6), porque no cambian cómo se presenta ninguna sesión, solo quién escribe las preguntas del libro. La procedencia queda donde se usa: el modelo y la versión de los prompts en cada resumen y en cada conjunto (doc. 06 §4.4).

Los ajustes se guardan y se leen siempre coherentes (`UserPreferences.coherent()`): WPM mínimo por debajo del máximo, el inicial entre los dos, y `minWordMillis < 60 000 / maxWpm`, que es la condición para que la renormalización tenga solución (doc. 04 §2.2). En pantalla, cada límite se acota con sus vecinos. Los ajustes decimales avanzan por pasos y se cuantizan a dos decimales: sumar 0,05 diez veces en coma flotante no da 0,5, y ese valor iría al snapshot (G22, fase 1).

Botón **«Restaurar»** por sección, que vuelve a los valores por defecto de esa sección y deja el resto como está. El **perfil de ajustes** que se puede guardar con nombre (útil para experimentos: "config A", "config B") no está en la fase 1.

**Diagnóstico**, al final y sin «Restaurar» porque no es un ajuste: abre el bloque de calibración de doc. 08 §7, 200 palabras a 400 WPM con una marca de alto contraste que alterna en cada ítem. No deja sesión, y su informe va a logcat con la etiqueta `LectioTiming`. También se abre por `adb` con `lectio://calibration`, nombrando la actividad y con `--activity-clear-task` (G24, doc. 08 §7): el manifiesto no declara el esquema. Ocupa el sitio del «modo depuración de timing» que la versión anterior ponía en la sección 8. La comparación con una grabación a 240 fps queda para quien quiera hacerla: la fase 1 se verificó con el registro interno (decidido el 19-09-2026, doc. 08 §7).

Y, debajo, el **registro de fallos**. Es un fichero local, en el almacenamiento privado de la app y **fuera de la copia de seguridad** —el registro de otro móvil no dice nada de este (doc. 10 §30b)—, donde se apuntan los fallos que cierran la aplicación y los de las tareas en segundo plano. **Solo el instante, la etiqueta, el tipo de la excepción y de cada causa, y los marcos de pila**: nunca el mensaje de la excepción, porque el de un analizador de JSON puede llevar un trozo de la respuesta del modelo, y esa respuesta habla del texto que se está leyendo (doc. 06 §4.2). Tiene un tope de 128 KiB y, al pasarlo, conserva la mitad más reciente. Una línea encima del botón dice exactamente eso antes de abrirlo —con su tipo y el punto del código, nunca con texto de tus libros, y que no sale del móvil salvo que se comparta—, y aclara que los errores que ya se avisan en una pantalla no se apuntan aquí. El botón abre una ventana que rueda con lo registrado y **«Compartir»**, que lo manda como texto por el selector del sistema; **«Compartir» solo sale con algo que compartir**, porque compartir un registro vacío mandaría un mensaje en blanco. Si no hay fichero, o no se pudo leer, la ventana lo dice con una sola frase: distinguir los dos casos pediría cambiar el puerto que lo lee, y para quien lo mira el remedio es el mismo.

---

## 10. Accesibilidad e internacionalización

- Todos los controles con `contentDescription`; el lector es navegable con TalkBack fuera de los bloques de presentación (durante un bloque, TalkBack y RSVP son incompatibles por naturaleza, y la app lo dice al detectarlo).
- **El aviso está hecho, en el lector y en los ejercicios.** En el lector va con los demás avisos previos al bloque, junto al del ahorro de batería y al de las animaciones desactivadas; en los ejercicios, en la introducción, justo antes de «Empezar». **Avisa y no bloquea**: dice que durante la presentación las palabras o los estímulos cambian en una fracción de segundo y un lector de pantalla no puede decirlos, y que fuera de la presentación la app sí se puede usar con él. Lo que se detecta es la **exploración táctil** (`isTouchExplorationEnabled`) y no «hay accesibilidad activa»: `isEnabled` es cierto también con servicios que no leen nada —un teclado, un gestor de contraseñas, la accesibilidad por interruptores—, y avisar con cualquiera de ellos sería decir algo que no pasa. La exploración táctil es justo lo que choca con la presentación, porque el toque deja de llegar como un toque y la pantalla se lee en voz alta. No se puede distinguir TalkBack de otro lector que la encienda, así que el aviso habla de «un lector de pantalla». Se lee una vez, al preparar la lectura o al pintar la introducción: no es una medida.
- Tamaño de fuente independiente del sistema **dentro del lector** (donde el tamaño es una variable experimental), pero respetando el del sistema en el resto de la app.
- Respeto a `prefers reduced motion`: sin animaciones de transición. Dentro del lector nunca hay animaciones, con o sin esa preferencia.
- Objetivos táctiles de 48 dp mínimo fuera del lector.
- **Cadenas en ES y EN desde el primer día.** `values/strings.xml` (es) y `values-en/strings.xml`, en `:core:i18n`, con pluralización correcta. Las claves llevan prefijo de pantalla (`reader_panel_speed`) y hay un test que verifica que ninguna clave esté sin traducir en ninguno de los dos idiomas.
- **Texto grande.** Cada pantalla que no sea el lector lleva al menos una captura con el tamaño de letra del sistema al 200 % (doc. 10 §156b), donde se comprueba que los controles siguen alcanzables y que lo que no cabe rueda en lugar de cortarse: por eso la búsqueda, el panel de filtros y la lista de la biblioteca son una sola lista que rueda, y por eso los títulos de las barras van a una línea con puntos suspensivos. Se emula en el test con la densidad, porque la escala de fuente no es un cualificador de recursos de Android y no se puede pedir con un `@Config`.
- **Lo que cambia sin tocar nada se anuncia.** Lo que la pantalla escribe por su cuenta —«Recalculando…» mientras la revisión se vuelve a evaluar (doc. 05 §4)— va como región activa cortés, para que TalkBack lo lea al aparecer. Una barra de progreso muda no dice nada a quien no la ve.
- **Pluralización.** Los recuentos que acompañan a un número van en `<plurals>` y no en una cadena con `%d`: «0 de 1 trozos» no es español. Y los números llevan separador de miles, que en español y en inglés no es el mismo: «2.816 palabras», «2,816 words». Los dos tests de las cadenas —el de traducción y el de las frases prohibidas— **entran en los plurales** desde el 20-09-2026, con la clave `nombre#quantity`: la fase 2 estrenó dieciséis, y hasta entonces una frase prohibida o una forma sin traducir pasaban el CI si estaban dentro de un `<item>`. Comprobado con mutación: una de las ocho frases de doc. 00 §4 metida en un plural rompe el build. Los dos tests leen además los `strings.xml` de **todos** los módulos, declarados como entradas de su tarea, porque si no un cambio de cadenas en otro módulo salía de la caché sin comprobarse.
- **Sin biblioteca de iconos.** Los glifos que hacen de icono (la «×» de borrar la búsqueda, el «✓» de un trozo leído, los chevrones) son cadenas traducibles con su descripción aparte, no imágenes: es lo que ya hacía la fase 1 y evita meter una dependencia de iconos por cuatro glifos.
- El motor lingüístico (sílabas, léxico, palabras funcionales) está tras una interfaz `LanguageProfile` con implementación `SpanishProfile` y hueco para `EnglishProfile`. La interfaz ES/EN no significa que el entrenamiento en inglés esté afinado: al añadirlo, habrá que traer una lista de frecuencias y un contador de sílabas propios del inglés, y la app avisará de que el perfil inglés es preliminar.

## 11. La fuerza (fase 12)

Escrito con la capa B de la fase 12 (17-10-2026), la que trae las primeras pantallas. Las que faltan llegan con sus capas: el recuento en vivo, los pitidos, la pantalla grande del descanso y lo dudoso con la D; el registro de cada sesión, el panel, el peso corporal y los discos con sus colores con la E —y, desde la C2a, los discos con sus medidas y sin colores (§11.10)—. Todas siguen las maquetas que eligió el usuario el 16-10-2026 (doc. 10 §216; lienzo «Lectio · fuerza»), en vertical, que es como cabe un rack con las dominadas encima.

**Dónde se entra.** Hasta la capa G, solo en **Lectio dev**: por el enlace `lectio://strength` y por un acceso directo «Fuerza» que sale al mantener pulsado su icono, los dos solo si la app es depurable (doc. 09 G704). La entrada «Fuerza» del inicio, con la maqueta A, es de la capa G.

### 11.1 Las pantallas de la capa B

- **Fuerza.** El **encuadre** de la cámara frontal, lo que se grabará; la tarjeta del **PC** —«El PC responde», «El PC no responde: se grabará y se subirá cuando responda», «Sin emparejar», «Token incorrecto»… uno por cada estado de `PcStatus`—; la de la **batería**, con el aviso por debajo del 40 % 🟦 y el de poco espacio (menos de 4 GB 🟦), que avisan y no impiden nada; el botón **Grabar** —«Grabar sin PC» si no hay enlace—; las **últimas sesiones**, cada una con su fecha, su duración, «sin analizar» y cómo está su grabación («Recibida por el PC», «Pendiente de subir · 2,1 GB», «Subiendo · 1,2 GB de 3,4 GB», «Grabación perdida», y «Interrumpida» delante si no se paró a mano); y la entrada a **El PC**. Al entrar pide el permiso de la cámara; sin él, lo dice y «Grabar» no se puede pulsar. Al abrirse cierra las sesiones que dejó abiertas un proceso muerto y, con el PC respondiendo, sube las pendientes.
- **Grabando**, en oscuro: «Grabando», el **tiempo** corriendo —contado con el reloj monótono desde el primer fotograma, no desde la hora de pared—, el estado del enlace («Enviando al PC», «Sin enlace con el PC: se graba igual», los cortes que lleva) y **«Mantén pulsado para parar»**: un segundo 🟦, para que un roce no pare una sesión; la acción de TalkBack también para. El botón de atrás **no para**: dice cómo parar. La pantalla no se apaga mientras graba. **No hay recuento** en esta capa, y la pantalla lo dice: «Todavía no hay recuento en vivo: el PC solo guarda la grabación».
- **Sesión terminada**, en oscuro: la duración con «sin analizar», cómo acabó, si el PC la tiene entera o falta subirla —y por qué: sin enlace, con cortes, cerrada a destiempo—, la barra de la subida si se está subiendo, que **todavía no se analiza**, y que la grabación se queda en la tableta, porque esta versión no borra ninguna (hasta la E, §11.6). «Volver a Fuerza».
- **El PC**: la dirección (con el puerto; si falta, el 11435), el token, «Probar conexión» con su resultado —«El PC responde», «Token incorrecto», «No es el servicio de Lectio», «Es de otra versión», «El PC no responde», «Esa dirección no es de tu red local»— y «Guardar»; y dónde se ven la IP y el token en el PC. Dice que el token se guarda cifrado y no viaja en la copia de seguridad, así que tras restaurar en otra tableta hay que volver a emparejar (doc. 09 G748).

### 11.2 Lo que dicen y lo que no

- **Ningún número de la fuerza se enseña como resultado en esta capa**, porque no hay ninguno: no se ha analizado nada. Cada sesión dice «sin analizar», que es la regla 2 en la fuerza: ni una duración se enseña como si fuera un registro.
- Lo que no se ha medido se dice: «lo que gasta una sesión está sin medir» en la tarjeta de la batería, «duración sin medir» en una sesión que no grabó ningún fotograma.
- Ninguna frase promete nada (doc. 00 §4): las seis frases prohibidas de la fuerza las vigila `ForbiddenClaimsTest` también sobre estas cadenas.

### 11.3 Capturas

Las 33 de la capa B en `feature/strength/src/test/screenshots/` (53 con las de la D, §11.4, y 80 con las de la E, §11.6), a 900 × 1.440 dp, el tamaño de las maquetas y no uno medido en la tableta: cada pantalla en sus estados, una de Fuerza en el tamaño de un móvil, y las cuatro con la letra del sistema al 200 % (§10).

### 11.4 Las pantallas de la capa D (17-10-2026)

Con la sesión en vivo (doc. 02 §8.8, G760), según las maquetas elegidas: **en serie, la B**; **entre series, la A**; **la duda**; y **al parar**. Todas viven en «Grabando» y en «Sesión terminada»: no hay destinos de navegación nuevos.

- **Grabando, sin análisis**: sin PC, «Sin PC no hay recuento en vivo…» y que, si el PC vuelve a responder, el recuento sigue desde ahí —desde la D es verdad: una sesión empezada sin PC reintenta—; con un PC que no analiza (el de la capa B), que guarda la grabación pero todavía no cuenta.
- **Esperando la primera serie**, cuando el PC ya analiza y no ha llegado ninguna rep.
- **En serie** (maqueta B): el **recuento enorme**, el ejercicio y la carga, cada una con su origen debajo: «leído en los discos antes de empezar», «carga por confirmar» —nunca «leído en los discos» si es dudosa—, «confirmado por ti» o «corregido por ti», y en dominadas «con tu peso, X kg» o «peso corporal sin introducir». Lo provisional, en gris.
- **En el descanso** (maqueta A): arriba el resultado de la serie —ejercicio, reps, «N completas» solo si todas sus reps tienen las dos marcas medidas y el número no está sin confirmar, y la carga con su origen—; el **descanso corriendo**, contado con el reloj monótono desde el final de su última rep hasta que empieza la siguiente; «la serie se cerró tras N s sin repeticiones», con la pausa **congelada** de esa sesión y sin decir cuándo sonó el pitido; y «Corregir esta serie».
- **La duda**, dentro del descanso: la pregunta, lo que detectó el PC con el porqué si es de la carga, **cuatro botones grandes** —reps: lo contado, uno menos, uno más y «Otra»; carga: lo leído, la carga posible justo por debajo y justo por encima con el inventario congelado (±10 kg con los discos del usuario) y «Otra / sin medir»; ejercicio: los tres y «Ninguno: no era una serie»—, «Si no contestas antes de la serie siguiente, se vuelve a preguntar al terminar», «Pregunta k de N en esta sesión» y «poco fiable» si lo es.
- **Sesión terminada**: la duración, las series y sus ejercicios; si el registro es **definitivo** o **provisional, y por qué** (falta subirla; el PC la tiene entera pero esta versión todavía no la analiza después; lo contó el modo de prueba, que no es una medida; o algo de lo que mandó el PC no se pudo usar); las preguntas que quedan, una a una con los mismos botones, y que lo que no se conteste queda «sin confirmar». Salir de la pantalla las cierra.
- **Los pitidos** (G760): uno corto por cada rep (150 ms) y otro doble y más largo al cerrarse una serie (400 ms), con el volumen de los medios. Los toca el anfitrión del proceso, no una pantalla, y **no suena nada que llegue más de 3 s 🟦 tarde** respecto al vídeo: una reconexión o el vaciado del final traen varias reps de golpe.
- **El PC**: el token sale **oculto de fábrica**, con «Mostrar» para copiarlo sin errores (G764).

### 11.5 Lo que dicen las pantallas de la capa D, y lo que no

- **El recuento en curso no es un resultado** (como el WPM del lector, G726): es lo que lleva la serie abierta, y lo que queda es la serie cerrada, con sus orígenes.
- **Lo dudoso que nadie contestó es «sin confirmar»**, y una carga sin valor, «sin medir»; ninguna de las dos se enseña como si fuera un número medido.
- **Una sesión sin análisis dice «sin analizar»** y por qué: no hubo análisis en vivo y esta versión todavía no analiza la grabación después (la pasada del fichero es de las capas C y E), así que no promete que nada lo vaya a sustituir.
- `ForbiddenClaimsTest` y `TranslationsTest` pasan sobre las cadenas nuevas, en español y en inglés.

### 11.6 Las pantallas de la capa E (17-10-2026)

Con lo que queda de una sesión (doc. 02 §8.10, doc. 04 §9.8, G768), según las maquetas elegidas: **Registro**, **Panel A** y **Discos**. Son cuatro destinos nuevos que cuelgan de Fuerza y, como ella, solo existen en Lectio dev hasta la capa G.

- **Fuerza** gana «Panel» en su barra, «Ver todas» en «Últimas sesiones», la tarjeta «Discos y peso corporal» y, en la fila de una sesión, el estado «Grabación borrada de la tableta · los clips, en el PC». Tocar una fila abre su registro.
- **Todas las sesiones**: la lista entera, de la más nueva a la más vieja, con las mismas filas.
- **El registro de una sesión** (maqueta «Registro»): la fecha, la duración, las series, si el registro es definitivo o provisional («todavía puede cambiar») y las dudas del PC con cuántas quedaron sin contestar o por contestar; «poco fiable» si lo fue, y que lo contó el modo de prueba si lo hizo. Las series, **agrupadas por ejercicio** con su nota —«barra de 20 kg», o en dominadas «con tu peso, 72,5 kg (apuntado el 12 oct)»—, y cada una con su resultado; el tempo de bajada y subida y la velocidad o «N completas» cuando sus reps son la serie; **de dónde sale** —«Leído por el PC», «Reps corregidas en el descanso: 6 → 5», «Reps sin confirmar: no entra en ninguna cifra del panel», con la fila atenuada, o «Carga sin medir: sus reps cuentan», con lo que se leyó de los discos—; el descanso que la sigue; **«Ver clip»**; y **«Corregir esta serie»**, con la misma pregunta y los mismos botones que en el descanso. Debajo, que el descanso es el que sigue a cada serie, que la profundidad de la sentadilla y la barra al pecho no se miden de frente, y dónde están los clips.
- **«Ver clip»** pide el clip al PC, uno a la vez, y lo enseña dentro del registro. Cada resultado se dice por lo que es: «El PC no responde: los clips están en el PC, y sin él no se pueden ver», «El PC no tiene ese clip», «El clip llegó dañado», «Sin un PC emparejado…». Al cerrarlo se borra de la tableta.
- **El panel** (maqueta «Panel A»): una pestaña por ejercicio y las últimas 8 semanas; la **mejor serie de cada día**, en una línea y solo de sesiones definitivas; el **tonelaje por sesión**, en barras, con la incompleta **rayada y sin número**; y tres cifras: el descanso medio, la duración media y el **1RM**, en los colores de la hipótesis y titulado «Hipótesis · 1RM estimado», con su fórmula, la serie de la que sale y «es una estimación, no una medida». Sin ninguna sesión definitiva en el periodo —hoy no hay ninguna, porque no hay detector— lo dice, y dice qué sale solo de ellas.
- **Discos y peso corporal** (maqueta «Discos»): cada disco con su color, su nombre, cuántos hay, su diámetro y su grosor —con «Editar»— y si su color se distingue de los otros fotografiados, también con poca luz. **«Fotografiar»** abre la cámara frontal con el recuadro donde se lee el color; «Leer el color» lo guarda, o dice que la cámara no dio imagen. Luego, la barra. **La tarjeta de referencia, en condicional**: el detector la usaría, y «ese detector todavía no existe: hoy el PC no lee los discos». Y **el peso corporal**: el vigente con su fecha y para qué sesiones vale (7 días antes o después), «Apuntar», con el rechazo dicho si está fuera de 30–250 kg, y que apuntar uno nuevo no borra el anterior. *(La C2a quitó de esta pantalla la foto, los colores y la tarjeta de referencia: ahora pide el diámetro y el grosor de cada disco, §11.10.)*
- **Sesión terminada** ya no dice que la grabación nunca se borra. Dice que se queda en la tableta hasta que el registro sea definitivo y el PC tenga el clip de cada serie (en el modo de prueba, que se queda, porque nunca es definitiva), y lo dice cuando ya se borró.

### 11.7 Lo que dicen las pantallas de la capa E, y lo que no

- **Ninguna cifra del panel sale de lo dudoso**: lo «sin confirmar» no entra, y el registro lo dice en la fila, atenuada. Un tonelaje con algo sin medir o de un registro provisional es «incompleto», sin número y sin un alto que leer como cifra.
- **El 1RM es siempre una estimación**, con su fórmula y la serie de la que sale. Con una fórmula que esta versión no conoce, o con más de 12 reps, no se da ningún número.
- **Del modo de prueba no sale nada**: ni en el panel ni como una medida en el registro, que dice que lo contó un guion.
- **Lo que no existe se dice en condicional**: la tarjeta de referencia y la comparación de colores son ayudas para elegir, no la garantía de que el detector distinga los discos. **La capa C tiene que cambiar esa frase** cuando el PC lea los discos. *(Lo hizo la C2a quitando la tarjeta y los colores: §11.10.)*
- **Lo que no se guardó no se inventa**: de una carga sin medir, solo lo que dicen los discos leídos; de una duda, qué se contestó y cuándo, no por qué se preguntó; y una sesión cerrada al descubrir que el proceso murió no tiene hora de fin.
- **Los clips no se prometen**: sin clips, el registro dice cuándo se pedirán, o que no se pedirán nunca —el modo de prueba, y una definitiva cuya grabación ya no está en ningún sitio (G775)—.
- `ForbiddenClaimsTest` y `TranslationsTest` pasan sobre las cadenas nuevas.

### 11.8 Lo que cambió con la revisión de la fase 12 (21-10-2026)

- **«Mantén pulsado para parar» va siempre en la mitad derecha** de la barra de abajo, en serie y en el descanso, con «Corregir esta serie» a su izquierda cuando toca (G787): un cambio de panel mientras se mantiene ya no lo quita de debajo del dedo.
- **Las preguntas no aceptan toques hasta 400 ms 🟦 después de aparecer**, sin atenuarse para no parpadear, y se desactivan mientras se guarda (G785). «Contestarlas ahora» también.
- **La tarjeta del PC tiene dos estados más**: «El PC responde en modo de prueba» —cuenta lo que dice un guion, no mide nada, y con él no se sube ni se ordena ninguna sesión—, destacada como aviso; y «El PC no admite la red de la tableta», que se arregla en el PC con `LECTIO_FUERZA_ALLOW` (G778, G779). «Probar conexión» los dice igual.
- **El acceso «Fuerza» abre Fuerza** aunque Lectio dev siga viva, y el icono de la app no tapa una grabación en marcha (G786).
- **El permiso de la cámara**: cerrar el diálogo sin elegir deja «Permitir la cámara», no «Android ya no vuelve a preguntar».
- **El peso corporal** dice los dos instantes entre los que vale («entre el 5 oct a las 8:00 y el 19 oct a las 8:00»).
- **Una sesión sin ningún fotograma** dice «No se grabó nada», en la lista y en «Sesión terminada»; una definitiva sin series, que su grabación se queda porque no hay clips que guardar.

### 11.9 Lo que cambió con el detector sin calibrar (capa C1, 21-10-2026)

- **«Sin analizar» ya no dice que esta versión no analiza la grabación después**: dice que el PC la analiza entera cuando la recibe, y que mientras tanto el registro es provisional.
- **El motivo de un registro provisional por un detector sin calibrar**, en «Sesión terminada» y en el registro: «Lo analizó un detector todavía sin calibrar: el registro se queda provisional y la grabación no se borra» (G792).
- **El registro deja contestar las preguntas pendientes** («N preguntas por contestar · Contestarlas ahora»), con el mismo panel que «Sesión terminada» (G795).
- **La tarjeta de referencia sigue diciendo que el PC no lee los discos**: con la C1 sigue siendo verdad. *(La C2a la quitó, con los colores: §11.10.)*

### 11.10 Lo que cambió con la carga por el grosor (capa C2a, 21-10-2026)

El PC lee la carga **por el ancho de los discos** de cada lado, con el diámetro común como regla, y no por su color; lo que no puede leer con seguridad, o lo arrastra de la serie anterior si los discos no cambiaron, o lo pregunta (doc. 04 §9). Las pantallas, una por una:

- **Discos y peso corporal**: fuera el papel de color, «Fotografiar», la comprobación de colores y la tarjeta de referencia; la pantalla ya no pide la cámara. Arriba, qué mide el PC y qué necesita —el diámetro y el grosor de cada disco, en cm con un decimal, medidos una vez—. Cada disco con cuántos hay, su diámetro y su grosor y «Editar»; en el editor, **«El mismo en todos»**, que escribe el diámetro en todos los discos (un `UpdateDiscs` por disco, y ninguno si se sale del rango), y dónde se mide el grosor, en el canto. Debajo, **«Lo que el ancho no separa»** (`DiscWidths.check`): lo que falta para que el PC lea la carga —el diámetro, el grosor de algún peso, un mismo diámetro para todos—, o las parejas de cargas que ocupan casi lo mismo en la barra («50 kg y 60 kg: un lado ocupa 6,25 y 6,1 cm»), o que no hay ninguna; y que es una cuenta con las medidas, no una garantía de lo que lea el PC. El nombre y el color guardados de cada disco se quedan como estaban, sin pantalla.
- **Fuerza**: si a los discos les falta alguna de esas medidas, un aviso debajo de «Grabar» —sin ellas, el PC no lee la carga y la preguntará cada vez que cambien los discos—, que no impide grabar. Con todas puestas y diámetros que no son iguales, otro: «Los diámetros de los discos no son iguales» (doc. 09 G827), porque entonces no falta ningún campo.
- **La carga arrastrada** (`CARRIED`): en serie, en el descanso, en el registro y en «Las cargas de hoy», con su cifra y «los mismos discos que en la serie 2»; sin cifra, «carga por confirmar: los mismos discos que en la serie 2» si esa serie tiene su pregunta pendiente, y «carga sin medir: …, que quedó sin medir» si no. Lo decide la duda de esa serie, no la pantalla. **Mientras se graba no se dice el número**, porque la vista en vivo no trae las demás series: «los mismos discos que antes».
- **La pregunta de la carga**, con las pistas del PC: hasta tres cargas y «Otra» —lo que vio («lo que vio el PC»), su primera alternativa («también posible»), la de la serie anterior («como en la serie N»), la segunda alternativa y las vecinas, por ese orden de preferencia, y las que entran, por kg—; sin pistas (tras la pasada del fichero, o con la sesión leída de la base), los botones de antes. «No estaba seguro entre 60 kg y 50 kg» cuando duda entre dos; «Le pareció que los discos no habían cambiado desde la serie anterior, pero leyó otra carga»; y la asimetría, por las sumas: «Los dos lados no sumaban lo mismo». Una pregunta que vale para las series que arrastran sus discos lo dice en la cabecera: «Series 2 y 3 · Banca». La de una raíz que se vuelve a enseñar en el descanso de una arrastrada lleva también su número —«Series 1 y 2 · Banca»—, porque lo que hay debajo es suyo (G825).
- **Al corregir la carga** de una serie de la que cuelgan otras con los mismos discos, antes de elegir: «Afecta también a la serie 2, que llevaba los mismos discos». No «también cambia»: elegir la misma carga no cambia nada (G828).
- **«Las cargas de hoy»**, en «Sesión terminada» debajo de las preguntas que queden, y **«Las cargas de esta sesión»**, la misma tarjeta, en el registro: una fila por serie de barra con su número, su ejercicio, su carga y de dónde sale, «Corregir» —o «Poner la carga» sin número—, que abre el selector de cargas de «Corregir esta serie», y **«Están bien»**, que confirma de un toque las leídas y las arrastradas sin pregunta pendiente. Una arrastrada confirmada sigue arrastrada, y dice «confirmado por ti» mientras lleve la carga que se confirmó. Pide revisarlas siempre en las diez primeras sesiones, que son con las que se comprueba el detector. En el registro, encima, la cuenta de la sesión: «Cargas que el detector dio por seguras: N. Revisadas por ti: M. No eran la que dio: K.», y nada si no dio ninguna por segura. **En una sesión del modo de prueba**, la tarjeta dice que la contó un guion y que revisarla no comprueba el detector, y el registro no enseña la cuenta (G826). **Atrás**, con el selector de cargas abierto, lo cierra como su «Volver» y no sale de «Sesión terminada» (G824).
- **Se revisa una decisión de la capa D**: al terminar sí se corrige una serie —su carga—, porque es lo que hace medible el criterio 1 de la fase (G804).
- `ForbiddenClaimsTest` y `TranslationsTest` pasan sobre las cadenas nuevas, y las de la lectura por color que ya no usa nadie se borran en los dos idiomas.
