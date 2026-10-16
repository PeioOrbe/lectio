# Encargo — fase 11: lector cómodo, EPUB y tableta

> Para pegar en una sesión nueva de Claude Code abierta en la raíz del repositorio. Lo escribió una sesión de
> preguntas el 16-10-2026; las decisiones de §2 son del usuario y no se vuelven a preguntar.
>
> **El encargo de partida**, tal como lo dijo el usuario: «Quizás cambiaría un poco el diseño y lo haría un poco
> más al estilo de la app ReadEra. Quiero también usar la app para leer novelas cómodamente. Y también poder
> usarlo en mi Galaxy Tab S10 FE+».

---

## 0. Antes de escribir una línea

1. **Lee**, y solo esto: `CLAUDE.md`; `docs/07` §1 y §2 (sobre todo §2.4 y §2.8); `docs/05` §2.2 y §5.3; `docs/10`
   §8–§11, §57, §66, §108 y §172; `docs/02` §3 y §7; `docs/03` §2.3 y §5; y la memoria del proyecto.
2. **Fusiona en `main` lo que está fuera.** `movil-instalacion` contiene `fix-auditoria`, que contiene
   `fase-9-llm-aplicado`: un solo PR de `movil-instalacion` a `main`, con el CI en verde. Antes,
   `git push origin HEAD movil-v2`, que sigue solo en local. **El PR lo abres tú y lo fusiona el usuario.**
   Pregunta qué hacer con lo que no tiene seguimiento (`.claude/agents/corpus-lector.md` y `scripts/corpus/`)
   antes de hacer nada con ello.
3. **La rama de la fase**, `fase-11-lector-comodo`, sale de `main` con eso ya dentro. Se numera 11 porque la 10
   es la del seguimiento ocular (`docs/08` §8), que sigue sin empezar.
4. **Maquetas antes que pantallas.** Antes de la capa E, dibuja en un artifact la biblioteca, la ficha, el lector
   cómodo y su panel «Aa», en el móvil (411 dp) y en la tableta en vertical (unos 900 dp; la cifra se mide con
   `adb`, §6). Si el usuario ha dejado capturas de ReadEra en `docs/referencias/readera/`, parte de ellas. **No
   se escribe ninguna pantalla hasta que el usuario elija.**

---

## 1. Qué es la fase y qué no

Lectio sigue siendo un instrumento de medida (`docs/00` §1). La fase le añade un **lector cómodo**: páginas con
aspecto de libro, para leer **los libros propios que entrenas** alternando con el RSVP dentro del mismo libro y en
la misma palabra. **No sustituye a ReadEra**: las novelas que solo quieras leer, sin entrenar, siguen allí. Y
**Lectio se muda a la tableta**: ahí se entrena y ahí se lee.

La pantalla de entrenamiento no cambia: sigue siendo «texto sobre fondo y nada más» (`docs/07` §1). El lector
cómodo cumple esa misma regla mientras lees, porque las barras solo salen al tocar el centro.

---

## 2. Decidido por el usuario (16-10-2026)

Cada línea va a su sitio de `docs/10` con su ✅ y su fecha, y a `docs/08` §8 en la ficha de la fase.

| Qué | Decisión | Dónde queda escrito |
|---|---|---|
| Para qué es el lector cómodo | Solo para los libros que entrenas; no sustituye a ReadEra | `docs/07` §2.9 (nueva), `docs/08` §8 |
| Qué guarda una lectura cómoda | **Una sesión propia, fuera de la medida**: con sus fragmentos, para que el marcador del libro avance y el RSVP siga en tu palabra | `docs/10` §172 → **c**, `docs/03` §2.3 |
| Formatos | **EPUB sin DRM y PDF.** Vuelve el EPUB con el analizador propio de `docs/05` §2.2 (ZIP + XmlPullParser + Jsoup); el PDF sigue como está | `docs/10` §66 (vuelve **d**), `docs/05` §2.2, `docs/02` §3 |
| Formato rico | **Cursiva, negrita, separadores de escena, citas y epígrafes, y la portada.** Se ven **solo en el lector cómodo**; el RSVP y los modos 1 y 5 siguen en texto plano y sus condiciones congeladas no cambian | `docs/05` §2.2, `docs/03` |
| Alcance del rediseño | **La biblioteca y el lector cómodo**, al estilo ReadEra. El inicio, el panel y Ajustes toman su lenguaje visual sin rehacerse; el lector de entrenamiento no se toca | `docs/07` §1 y §8 |
| Lo que gusta de ReadEra | La biblioteca (portadas, estados, autores y series), el lector limpio, el panel «Aa» y los subrayados con marcadores | `docs/07` §2.9 |
| Lector cómodo, v1 | Temas, letra, tamaño, interlineado, márgenes, pasar página con toques o con el volumen, barra de progreso con «quedan N páginas del capítulo», **más** el índice, los marcadores, la búsqueda, los **subrayados con notas**, el **diccionario al seleccionar** y el **justificado con guiones** | `docs/07` §2.9 |
| Del cómodo al RSVP | **«Entrenar desde aquí»** en la barra de arriba abre el RSVP de corrido (`docs/07` §2.8) en la primera palabra de la página; al parar vuelves a la página cómoda en la palabra a la que llegaste. **Un solo marcador** | `docs/07` §2.8 y §2.9 |
| Añadidos | **La carpeta de libros vigilada**, **«Quedan ~N min de capítulo»** y el **cuestionario del capítulo** con el modelo de tu PC. Fuera: el gesto de brillo | `docs/07` §2.9, `docs/06` §4 |
| Dispositivos | **Todo en la tableta**: ahí se entrena y se lee. El Pixel 7 se queda como está, **sin abrir** desde el 09-10, y no se entrena más en él. No hay nada que sincronizar ni que restaurar | `docs/02` §7, `docs/10` §25 |
| Orientación | **Solo vertical, también en la tableta.** El manifiesto no cambia y `targetSdk` sigue en 36 | `docs/10` §8a (sin cambios) |
| Interfaz en la tableta | **Adaptada solo en la biblioteca y el lector cómodo** (rejilla de portadas, la ficha junto a la lista, unos 65 caracteres por renglón); el resto, escalado | `docs/10` §10: de **b** a **c** solo ahí |
| Tema del lector cómodo | **Sepia** por defecto (`#EDE4D3` / `#3A3226`). El de entrenamiento sigue en oscuro (§108c) | `docs/07` §1.1, `docs/10` §108 |
| Rama | Fusionar antes en `main` (§0) | `docs/08` §8 |

---

## 3. Lo que se sigue de ahí y decides tú (aplícalo y dilo)

Estas no se preguntan: o las fuerza una regla dura, o tienen una recomendación clara (`docs/10` §180c). Cada una
va a `docs/09` §19 (nueva) como G576 en adelante.

- **El modo nuevo** es `ReadingMode.COMFORT`, **al final del enum**, porque los nombres se guardan tal cual (G433).
  No es `CONVENTIONAL`: el modo 1 es la condición de control y el cómodo no mide nada.
- **Una sesión cómoda queda fuera de todo.** `excludedFromAnalysis`, ninguna comprensión, ninguna sonda de
  retención, ningún paso por el adaptativo y **fuera del calendario de las pruebas de transferencia**: no es una
  sesión de entrenamiento. Cada puerta, con su test.
- **Pero cuenta como lectura del libro.** Sus fragmentos mueven el marcador (`lastWordReadIn`), y un trozo leído
  entero en cómodo queda leído (`completed`/`continuedToEnd`) para «Seguir», para la biblioteca y para la cola del
  modelo del PC. Así el cuestionario del capítulo o del libro puede salir de lo leído en cómodo.
- **Un texto curado no se abre nunca en cómodo** (regla 8: su primera lectura gasta variantes que solo sirven como
  medida), y tampoco uno reservado para la línea base. Lo decide el lector con el texto delante, como
  `ContinuousReading.applies`, y no la navegación. En la biblioteca, el corpus va en su propia sección, sin «Leer».
- **Regla 6 sin excepción.** La sesión cómoda congela su configuración: tema, letra, tamaño, interlineado,
  márgenes, justificado, guiones y animación. Cambiar algo en el panel «Aa» cierra el fragmento y abre otra sesión
  en la misma palabra, **sin avisar**: es G12 sin su diálogo, porque fuera de la medida no hay nada que perder. Los
  ajustes nuevos van a `UserSettings` **y** a `SessionConfigSnapshot`, con centinela para las filas antiguas.
- **Una sesión por trozo, como de corrido** (`docs/07` §2.8). La página cómoda cruza de un trozo a otro sin que se
  note, y cada trozo cierra su sesión y abre la siguiente. La sesión es la unidad de medida y el trozo la del libro,
  también aquí.
- **Las sesiones cómodas no salen en la lista de las estadísticas**, que es de lo medido: sin esto, la llenarían
  de «sin medir», una por trozo. Salen en la ficha del libro como tiempo leído, y en la exportación enteras (P4).
- **El formato rico no entra en la huella.** Los estilos se guardan como tramos aparte, sobre offsets del cuerpo
  del **texto** entero, y no del trozo: la fase 6 ya pagó confundir los dos. Así `contentHash` no cambia y el
  reenlace de curados de la auditoría sigue valiendo. El tokenizador no los ve.
- **Marcadores y subrayados** se anclan al texto (`textId` + offsets del cuerpo + el fragmento de texto citado),
  no al trozo: así sobreviven a un cambio del tamaño de trozo. Viajan en el volcado completo, en la restauración
  (con su cascada por texto en `RestorePlan`), en el paquete de investigación con su sección del diccionario y en
  `schema.json`. **Ninguna tabla nueva sin esas cuatro cosas**: es donde la auditoría encontró casi todo.
- **La portada** se guarda como miniatura pequeña (unos 30 KB) dentro de lo que respalda Auto Backup. El fichero
  del libro no se copia (`docs/10` §28a), así que si la miniatura no viaja, tras restaurar no hay portada.
- **Pasar página** con un deslizamiento corto y la opción «sin animación». El modo 1 no anima (§57b) porque mide;
  el cómodo no mide. Es animación de Compose, no temporización de presentación: la regla 4 no aplica, pero el
  tiempo activo de la sesión se cuenta con `nanoTime` y descuenta el segundo plano y la ventana sin foco, como el
  modo 1 (`docs/07` §2.7).
- **«Quedan ~N min de capítulo»** sale del ritmo de **este libro en cómodo** (las últimas páginas leídas, con un
  mínimo antes de enseñar nada). Va con «aprox.» y **nunca enseña un WPM**. Si no hay datos, no sale. Pásale el
  barrido de `honestidad`: una estimación no puede sonar a logro (P1).
- **El cuestionario del capítulo** es el del libro de la fase 9 a otra escala: preguntas A–D de Ollama, **fuera de
  `answer`**, que no mueven el adaptativo. Se ofrece al terminar un capítulo, en cómodo o de corrido. Decide si
  `book_quiz` gana un alcance (libro o capítulo) o si va en una tabla propia; recomiendo el alcance.
- **El diccionario** manda la palabra con `ACTION_PROCESS_TEXT` a las apps instaladas, **excluyendo a Lectio**,
  que también recibe ese intent. Pide `<queries>` en el manifiesto por la visibilidad de paquetes. No abre red.
- **Los guiones.** Primero `Hyphens.Auto` del sistema con el idioma del texto, porque la paginación la hace
  `TextMeasurer` y tiene que cortar igual que el dibujo. Si en español corta mal, guiones blandos (U+00AD)
  sacados de las sílabas de `:engine:tokenizer`. Compruébalo con un fixture antes de elegir.
- **La carpeta vigilada** se elige una vez con `ACTION_OPEN_DOCUMENT_TREE` y permiso persistente, sin permiso de
  almacenamiento. Se revisa al abrir la biblioteca, no con un trabajo periódico. Lo nuevo sale como «por
  importar»: importar sigue pasando por la revisión.
- **Módulos:** `:data:ingest-epub` (el **44**, ya previsto en `docs/02` §3) y `:feature:bookreader` (el **45**).
  Jsoup entra en `libs.versions.toml` con su licencia en `THIRD_PARTY.md`. El EPUB se analiza en `data/`, y el
  modelo de tramos, en `:core:model` (regla 1).
- **Jsoup sabe abrir conexiones** (`Jsoup.connect`), y la regla 7 dice que ningún `src/main` fuera de
  `:qgen:remote` las abre: solo `Jsoup.parse`. Comprueba que la guarda de fuentes de `NetworkPermissionOriginTest`
  lo detectaría, y si no, amplíala.
- **El mensaje del PDF escaneado vuelve a nombrar el EPUB**, como dejó escrito `docs/09` (fase 2, punto 1).

---

## 4. Las capas, en este orden

Una capa por commit o por grupo de commits, con el CI entero en verde antes de abrir la siguiente.

- **A. Datos (`lectio.db` v12).** Los tramos de estilo; `bookmark` y `highlight`; el alcance del cuestionario; la
  portada; los ajustes del cómodo en Proto y en el snapshot; la carpeta vigilada en Proto. La migración 11 → 12 con
  su test, el `12.json` **en git**, y para cada tabla, el volcado, la restauración, el paquete y las reglas de
  respaldo. Usa la habilidad `entidad`.
- **B. EPUB.** `:data:ingest-epub` con `docs/05` §2.2: `container.xml` → OPF → spine; el índice (`nav.xhtml` o
  `toc.ncx`) da los segmentos `CHAPTER`; título, autor y serie (`calibre:series`) de los metadatos; la portada; y
  los estilos. Pasa por la misma revisión que el PDF, aunque casi todos los limpiadores no hagan nada. Fixtures
  contra `.expected.txt` (`docs/05` §7), y **solo con textos de dominio público** (por ejemplo, de Project
  Gutenberg): una novela del usuario no entra nunca en el repositorio. Añade `application/epub+zip` a la
  importación y a «compartir con Lectio» (§67b).
- **C. La página rica.** La paginación con estilos, justificado y guiones. Decide si reutiliza la del modo 1 o va
  aparte; **el modo 1 no puede cambiar de aspecto**, porque es la condición de control.
- **D. El lector cómodo** (`:feature:bookreader`, con la habilidad `pantalla`). Toques laterales para pasar página,
  centro para las barras, volumen opcional; arriba, el título y los iconos (índice, marcadores, buscar, «Aa»,
  «Entrenar desde aquí»); abajo, el deslizador de página, «quedan N páginas del capítulo» y «~N min». Los
  subrayados, las notas, la búsqueda y el diccionario. «Sobre el libro», con todos los marcadores y subrayados
  juntos. Y el puente con el RSVP de corrido, en los dos sentidos.
- **E. La biblioteca** al estilo ReadEra, según la maqueta elegida: «Leyendo», «Por leer» y «Leídos», autores y
  series, portadas con progreso y formato, el corpus aparte y la carpeta vigilada. En la tableta, la rejilla y la
  ficha junto a la lista (`WindowSizeClass`).
- **F. La tableta.** Las capturas de Roborazzi de la biblioteca y del lector cómodo también a ancho de tableta
  (con `LectioScreenshots.options`); un AVD de tableta para el recorrido (§5); y la instalación y la verificación de
  timing en la Galaxy Tab (§6).
- **G. Cierre.** El barrido de `honestidad`; el `auditor-datos`; una revisión adversarial con lentes y refutadores,
  como en las fases anteriores; los documentos al día **después** de la capa que describen, nunca en paralelo
  (G405); el `CHANGELOG`; y el estado de `CLAUDE.md`.

---

## 5. Criterio de aceptación (propuesto, va a `docs/08` §8)

1. Los fixtures EPUB contra su `.expected.txt` en el CI, con capítulos, cursivas, separadores y portada.
2. Leer en cómodo → «Entrenar desde aquí» → RSVP de corrido → parar → vuelves a la página cómoda en la misma
   palabra, y la ficha y el inicio dicen lo mismo. Con test, y visto en el emulador.
3. Una sesión cómoda no entra en ninguna serie, ni en el adaptativo, ni en la transferencia, ni en el análisis: un
   test por puerta. Un curado no se abre en cómodo por ningún camino.
4. Los marcadores, subrayados y notas sobreviven a exportar → restaurar en una base vacía, y salen en el paquete
   de investigación con su diccionario.
5. La migración 11 → 12 con datos dentro y el `12.json` en git.
6. El recorrido entero en un emulador de móvil **y en uno de tableta**, en vertical: importar un EPUB, leer,
   subrayar, buscar, entrenar desde la página, volver y abrir el cuestionario del capítulo. El CI en verde no prueba
   que la app se pueda usar (memoria del proyecto: la navegación no la prueba nadie).
7. El CI entero en verde (`assembleDebug testDebugUnitTest koverVerify checkPresentationTiming detekt ktlintCheck
   verifyRoborazziDebug`), con el recuento de suites y tests y no solo el color.
8. **Del usuario:** Lectio instalada en la tableta con `instalar.sh`, la verificación de timing hecha ahí y un
   capítulo de una novela suya leído en cómodo y en RSVP.

---

## 6. La tableta, paso a paso (regla 9)

- **Mide antes de suponer.** Con la tableta conectada: `adb shell getprop ro.build.version.sdk`,
  `wm size`, `wm density` y la tasa de refresco. Corrige con eso los «unos 900 dp» y los 90 Hz de este encargo.
- **Instalar**, solo con `bash scripts/movil/instalar.sh -s <serie>` (con el móvil también conectado hay que
  nombrarla). Será una primera instalación. Con código nuevo, `--nueva-version`: la etiqueta `movil-vN` es por
  número de versión y no por dispositivo, así que la tableta puede ir por la 3 con el móvil en la 2. Revisa los
  mensajes del script, que dicen «móvil», y arregla solo lo que confunda.
- **En la tableta, lo que hace el usuario:** Lectio **sin restricciones** de batería y fuera de «apps en
  suspensión» de One UI, porque si no, la suspensión se lleva las sondas y la copia diaria; la hora del aviso en
  Ajustes → Entrenamiento; y la **verificación de timing** (`docs/08` §7, habilidad `timing`), obligatoria en un
  dispositivo nuevo, con su refresco y su panel LCD.
- **Las series empiezan en la tableta.** El móvil no tiene datos, así que no hay nada que restaurar ni ningún corte
  que marcar. La línea base se hará en la tableta, cuando A5 la desbloquee.
- Las tareas que `CLAUDE.md` daba como pendientes en el móvil (batería, timing, hora del aviso) **pasan a la
  tableta**: actualiza «Lo que queda».

---

## 7. Fuera de la fase, a propósito

Sincronizar entre dispositivos; el horizontal y las dos páginas; las imágenes y las notas al pie; las cursivas en
el RSVP; MOBI, AZW3 y FB2; cualquier cosa con DRM; leer en voz alta; las colecciones de ReadEra; el gesto de brillo;
y leer en cómodo un libro que no entrenas, porque para eso está ReadEra. Si alguna hace falta a mitad de la fase,
pregunta antes.

---

## 8. Cómo trabajar

- Lo que esté sin decidir y no sea 🔴 ni 🟠, **decídelo y déjalo escrito** con su G; lo que sí lo sea, pregúntalo.
- Commits por capa (`feat(data/epub): …`, `feat(feature/bookreader): …`), con el CI en verde antes de seguir.
- Si usas oleadas de agentes: un worktree por tarea, la **crítica del diseño antes del código** (dos piezas con un
  mismo dueño, o una sin ninguno, se cazan ahí) y una revisión adversarial con refutadores que lean **el fichero
  que nombra el hallazgo**. Compila quien integra.
- Antes de integrar, comprueba la rama y el reflog: otra sesión puede haber cambiado la rama activa.
- Una frase nueva para el usuario es una frase que puede afirmar de más: P1 vale también para «quedan ~12 min».
