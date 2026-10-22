# 05 — Ingesta de texto: PDF, EPUB, TXT y Markdown

> Esta es la parte del proyecto que más determina la experiencia diaria y la que más fácilmente se subestima. Un PDF mal limpiado convierte una sesión de entrenamiento en un desfile de `12`, `Capítulo 3`, `concen-` y `tración`. Y como cada uno de esos fragmentos cuenta como palabra, **también corrompe el WPM**.

Implementado en la fase 2 (19 y 20-09-2026). Los limpiadores y el análisis viven en `:engine:ingest`
(Kotlin puro, sin Android); los extractores, en `:data:ingest-pdf` y `:data:ingest-text`; los casos de
uso (revisión, importación, biblioteca) en `:domain`; las pantallas, en `:feature:import` y
`:feature:library`.

**La fase 9 (30-09-2026)** añade a la ingesta dos cosas y le quita una. Añade el **mapa de páginas** de un
PDF, que se calcula al importar y es lo que deja decir «página 132 de 300» mientras se lee (§5.4), y que lo
importado y lo pegado **se abrieran de corrido** (§4.1, doc. 07 §2.8), hasta que el 22-10-2026 pasaron a llevar
a la **ficha del texto** (doc. 09 G902). Le quita el **EPUB**, que el plan le asignaba y que salió de él al
abrirla, por decisión del usuario (§2.2, doc. 10 §66).

**La fase 11 (16 a 21-10-2026)**, la del lector cómodo, le devuelve el **EPUB**, en su propio módulo,
`:data:ingest-epub` (§2.2), y le añade tres cosas. Los **estilos** del texto —la cursiva, la negrita, las
citas, los cambios de escena y los títulos de todos los niveles—, que los extractores marcan, los
limpiadores conservan y la composición entrega aparte del cuerpo, sin tocarlo (§1.1, §1.4), para que el
lector en páginas los pinte. La **portada** y la **serie** de un EPUB (§2). Y una tercera vía de
importar, la **carpeta vigilada** (§2.4). La biblioteca y la ficha se rehicieron (§6).

---

## 1. Arquitectura del pipeline

```
Fuente ──► Extractor ──► DocumentModel ──► Limpiadores (cadena) ──► Composición ──► Revisión ──► Texto final
              │              │                    │                     │              │         + segmentos
         :data:ingest-*   líneas con          nueve, en orden,      cuerpo, títulos,  el usuario  + estilos
         (PdfBox,         coordenadas,        cada uno con lo       notas,             ve el antes + portada
          Jsoup,          página, fuente      que quitó y cambió    bibliografía       y el después
          commonmark)     y estilo                                  y estilos
```

La cadena es **inspeccionable y reversible**: cada limpiador puede desactivarse en la pantalla de
revisión y el texto se recompone al instante, porque cada ejecución parte del documento tal como salió
del extractor y no de lo que dejó la vez anterior.

### 1.1 El modelo intermedio

La unidad no es un bloque suelto de texto sino la **línea**, hecha de **trozos** con su fuente. Casi
todos los limpiadores razonan por líneas —una cabecera, un número de página, un final de línea con
guion—, y los trozos conservan lo que solo se ve dentro de la línea, como una llamada de nota volada
compuesta en cuerpo menor.

```kotlin
/** Modelo intermedio común a todos los formatos. La clave es conservar la geometría:
 *  sin coordenadas no se pueden detectar encabezados ni pies de forma fiable. */
data class DocumentModel(val pages: List<Page>, val meta: DocMeta = DocMeta())

data class DocMeta(
    val title: String? = null,
    val author: String? = null,
    val language: String? = null,        // etiqueta BCP 47, si el formato la declara
    val hasGeometry: Boolean = true,     // false en TXT, Markdown y EPUB
    val structured: Boolean = false,     // el formato marca él mismo sus títulos: true en el EPUB (fase 11)
)

data class Page(
    val index: Int,                      // número en el original, desde 0: con un rango se conserva
    val widthPt: Float, val heightPt: Float,
    val lines: List<TextLine>,           // en el orden del extractor; §3.6 las reordena
)

data class TextLine(
    val runs: List<TextRun>,             // de izquierda a derecha; text es su concatenación
    val role: LineRole = LineRole.BODY,
    val breakAfter: LineBreak = LineBreak.UNDECIDED,
    val headingLevel: Int = 0,           // solo en HEADING; 1 es el nivel más alto
    val block: LineBlock = LineBlock.NONE,   // la cita en bloque de la línea (fase 11)
    val sceneBreakBefore: Boolean = false,   // hay un cambio de escena justo antes, sin texto (fase 11)
)

data class TextRun(
    val text: String,
    val x: Float = 0f, val y: Float = 0f,   // borde izquierdo y línea base
    val width: Float = 0f, val height: Float = 0f,
    val fontSize: Float = 0f,
    val fontName: String? = null,
    val isBold: Boolean = false,
    val isItalic: Boolean = false,          // fase 11
)

enum class LineRole { BODY, HEADING, FOOTNOTE, BIBLIOGRAPHY }
enum class LineBlock { NONE, QUOTE }
enum class LineBreak { UNDECIDED, PARAGRAPH, SPACE, NONE }
```

Tres decisiones que el esbozo anterior no tenía y que la implementación necesitaba:

- **Coordenadas en puntos, origen arriba a la izquierda y la `y` creciendo hacia abajo**, como
  `xDirAdj` y `yDirAdj` de PdfBox. En los formatos sin geometría todo vale 0.
- **Cada línea lleva su papel y cómo se une con la siguiente.** Los limpiadores no borran lo que no es
  cuerpo: lo **marcan**. Así la revisión puede enseñarlo y la composición sabe qué va al texto que se
  lee y qué se aparta. `UNDECIDED` se compone como fin de párrafo, que es lo que no inventa texto.
- **Los formatos sin geometría entran por la misma puerta**, con `hasGeometry = false`: los
  limpiadores que se guían por coordenadas o por cuerpos de letra (§3.2, §3.3, §3.6 y las notas de
  §3.8) devuelven el documento tal cual, y los demás siguen actuando.
- Las medidas de una línea son las de su trozo **dominante**, el que más letras y cifras tiene: una
  llamada volada o una palabra en cursiva no cambian su línea base ni su tamaño. Una línea es negrita
  solo si lo son todos sus trozos con letras.

Lo que añadió la fase 11 (G598), para que el lector en páginas pinte el libro como venía:

- **La cursiva es una bandera del trozo** (`isItalic`), como la negrita: la pone el extractor que la sabe
  —el EPUB, por sus `<em>`, `<i>` y `<cite>`— y **los limpiadores la conservan** al reescribir un trozo.
  No cambia el texto ni la huella.
- **La cita en bloque es una bandera de la línea** (`block = QUOTE`), y no de unas palabras: el EPUB la
  pone en cada línea de un `<blockquote>` o de un epígrafe. Los formatos que no la distinguen dejan `NONE`.
- **El cambio de escena es una marca de la línea siguiente** (`sceneBreakBefore`) y **no lleva texto**:
  el separador del original —«* * *», un adorno, un `<hr>`— no se escribe en ninguna línea. Es del
  principio de un párrafo: quien la pone acaba la línea anterior en fin de párrafo, y si una línea con la
  marca se quita o se aparta, la marca pasa a la siguiente que se lee (§3.2, §3.3).
- **`structured`** dice que el formato marca él mismo sus títulos, como el EPUB con sus `<h1>`–`<h6>` y su
  índice: entonces la cadena no adivina títulos en el cuerpo (§3.7). Es false en PDF, TXT y Markdown.

### 1.2 El contrato de los limpiadores

```kotlin
interface TextCleaner {
    val id: String                       // uno de CleanerIds: estable, la revisión recuerda por él
    fun clean(doc: DocumentModel): CleanResult
}

data class CleanResult(
    val doc: DocumentModel,
    val removed: List<RemovedSpan> = emptyList(),   // para poder mostrar y deshacer
    val changed: List<ChangedSpan> = emptyList(),
    val confidence: Double = 1.0,                   // < LOW_CONFIDENCE → se pide confirmación
    val affected: Int = removed.size + changed.count { it.applied },  // la cifra de la revisión
) { companion object { const val LOW_CONFIDENCE = 0.7 } }

data class RemovedSpan(val cleanerId: String, val pageIndex: Int, val text: String)

data class ChangedSpan(
    val cleanerId: String,
    val key: String,          // identifica el cambio entre dos ejecuciones sobre el mismo documento
    val pageIndex: Int,
    val before: String, val after: String,
    val confidence: Double,
    val applied: Boolean,     // false = propuesta que el usuario confirma (doc. 10 §62b)
)
```

Dos precisiones frente al esbozo anterior:

- **No hay `label`.** El motor no tiene cadenas de interfaz: la pantalla traduce el `id` con sus
  recursos en español e inglés. Un motor que llevara texto de interfaz no podría estar en
  `:engine:**` sin arrastrar recursos de Android, y las cadenas tienen que pasar por
  `ForbiddenClaimsTest` y `TranslationsTest`, que viven en `:core:i18n`.
- **`affected` es la cifra que ve el usuario** («12 eliminados», «23 unidas», «41 saltos») y no siempre
  es el tamaño de `removed`: el limpiador de columnas no quita nada y cuenta páginas reordenadas, y el
  de normalización cuenta líneas cuyo texto cambió sin devolver ningún `ChangedSpan`, porque son
  cambios triviales y muchos y no hay nada que confirmar en ellos.

Un limpiador no lee ajustes ni decisiones del usuario por su cuenta: los recibe al construirse, y la
cadena se vuelve a ejecutar entera cuando cambian. `CleaningPipeline.run(extracted, disabled)` devuelve
un `CleanStep` por limpiador, también por los apagados (con `result = null`), y `pendingChanges` reúne
los cambios de todos los limpiadores que esperan confirmación.

### 1.3 El orden, que importa, y no es el de los apartados

`CleanerIds.ORDER` fija el orden de aplicación. **No** coincide con la numeración de §3, aunque la
versión anterior de este documento dijera que los limpiadores se aplican «en este orden»; corregido al
abrir la fase 2 (19-09-2026).

| # | Limpiador | `id` | Apartado |
|---|---|---|---|
| 1 | Normalización de caracteres | `normalize` | §3.1 |
| 2 | Encabezados y pies repetidos | `headers-footers` | §3.2 |
| 3 | Números de página | `page-numbers` | §3.3 |
| 4 | Columnas | `columns` | §3.6 |
| 5 | Notas al pie y llamadas | `footnotes` | §3.8 |
| 6 | Títulos de sección | `headings` | §3.7 |
| 7 | Bibliografía | `bibliography` | §3.8 |
| 8 | Palabras cortadas por guion | `hyphenation` | §3.4 |
| 9 | Reconstrucción de párrafos | `paragraphs` | §3.5 |

Por qué ese orden:

- **Las columnas antes de unir líneas.** Reordenar las líneas de una página a dos columnas después de
  haber decidido qué línea sigue a cuál dejaría las uniones apuntando al sitio equivocado.
- **Las notas al pie antes de unir páginas.** Las notas están al final de la página: si no se apartan
  primero, la última línea del cuerpo de una página se uniría con la primera nota y no con el cuerpo
  de la siguiente.
- **Los títulos antes de la bibliografía**, que se detecta por su título (§3.8), **y antes de las
  uniones**, para que un título no se pegue al párrafo de al lado.
- **Las uniones de palabras antes de la reconstrucción de párrafos**, que solo decide los saltos que
  nadie decidió.

`StandardCleaning.pipeline(lexicon, hyphenDecisions)` construye la cadena de la app con los nueve
limpiadores y comprueba con un `check` que sus ids son exactamente `CleanerIds.ORDER`: si alguien añade
uno y no lo coloca, el fallo salta al construir la cadena y no al leer un texto raro.

### 1.4 El texto final

`DocumentComposer.compose` recorre las líneas en orden y devuelve:

```kotlin
data class ComposedText(
    val body: String,                            // párrafos separados por '\n', sin títulos ni notas
    val headings: List<Heading> = emptyList(),
    val footnotes: List<String> = emptyList(),   // apartadas (doc. 10 §63b), una por elemento
    val bibliography: List<String> = emptyList(),// apartada (doc. 10 §64b), una entrada por elemento
    val styles: TextStyles = TextStyles.EMPTY,   // fase 11: cursiva, negrita, citas, escenas y títulos
)

data class Heading(val text: String, val level: Int, val bodyOffset: Int)
```

- Las líneas de cuerpo se unen según el `LineBreak` de la anterior: fin de párrafo (también si nadie lo
  decidió), espacio o nada.
- Cada título sale del cuerpo y queda como `Heading` con el punto del cuerpo donde empieza su sección
  (doc. 10 §65b): un título no se lee al mismo ritmo que la prosa y no cuenta como palabra del cuerpo.
  Fuerza un fin de párrafo antes de lo que le sigue.
- **Dos títulos seguidos del mismo nivel sin cuerpo entre ellos se unen en uno solo solo en un
  documento con geometría**: son las dos líneas de un mismo título de PDF («CAPÍTULO 3» y «La
  memoria»). Sin geometría no se unen, porque cada `## ` de un Markdown es un título aparte: «## A»
  seguido de «## B» son dos `Heading` en el mismo punto del cuerpo, y el editor de la revisión los
  vuelve a escribir como dos líneas (revisión de la fase 2, 19-09-2026). El **capítulo** de la
  biblioteca lo compone `SegmentPlanner` (§5), que une con « · » las etiquetas de los títulos seguidos
  del mismo nivel y no guarda un capítulo sin palabras: en la biblioteca serán un capítulo «A · B».
- Las notas y la bibliografía se apartan con sus propias uniones, y las líneas que no son cuerpo no
  cortan el flujo: una nota entre el final de una página y el principio de la siguiente no impide unir
  las dos líneas de cuerpo que la rodean.
- De cada línea se quitan los espacios de los extremos y se deja uno solo donde había varios; las
  líneas vacías se descartan y cuentan como fin de párrafo.
- **El guion blando (U+00AD) no llega al texto final.** El que acaba una línea se escribe como un guion
  visible «-» y los demás se quitan.

**Los estilos (fase 11, G599)** salen de la composición junto al cuerpo, con offsets exactos sobre él, y
son lo que se guarda en `texts/{id}.styles` (doc. 03 §2.1). El cuerpo se sigue escribiendo igual: los
tramos solo se añaden cuando el texto que describen coincide con el cuerpo, así que **ni el cuerpo ni su
huella cambian** por los estilos. Cómo se calculan:

- **Cursiva y negrita**: un tramo por trozo marcado, sin los espacios de los extremos; dos tramos del mismo
  tipo se juntan si los separa nada o un solo espacio, y un salto de párrafo los separa siempre. **Solo en un
  documento sin geometría**, cuyo extractor **declara** el estilo de cada trozo. En un PDF la negrita es una
  conjetura sacada del nombre y del peso de la fuente, que vale para buscar títulos (§3.7) pero no para
  pintar —una fuente matemática en negrita no es un énfasis—, así que un PDF no guarda ni cursivas ni
  negritas: sus estilos son sus títulos. Hoy solo el EPUB las marca: los extractores de TXT y Markdown no
  ponen ninguna bandera.
- **Cita** (`QUOTE`): un tramo por párrafo cuyas líneas de cuerpo son todas de cita, de principio a fin
  del párrafo. Un párrafo con una línea de cita y otra que no lo es no se da por cita: lo que no se sabe no
  se pinta.
- **Cambio de escena** (`SCENE_BREAK`): un tramo **vacío** al principio de la primera línea de cuerpo que
  sigue a la marca, venga la marca de una línea de cuerpo, de una en blanco, de un título o de una nota.
  Varias seguidas dan una; una sin cuerpo detrás no da nada.
- **Los títulos**, de todos los niveles, con los mismos offsets que `headings`.

Si la revisión **edita** el cuerpo (§4), los estilos se recolocan **por párrafos** (`StyleRemap`): los
párrafos idénticos en los dos cuerpos, en el mismo orden, conservan sus tramos desplazados a donde están
ahora, y los de un párrafo que cambió —aunque sea una letra— se pierden, porque dentro de un párrafo
editado no se sabe qué palabras siguen siendo las de la cursiva. Qué párrafo es cuál lo decide la
subsecuencia común más larga, tras quitar lo que coincide al principio y al final, que en una corrección es
casi todo; si lo que queda en medio pasa del tope de un millón de combinaciones (🟦), no se empareja y sus
tramos se pierden. El tope se alcanza de verdad: en un poemario con un párrafo por verso basta con tocar el
primero y el último. La revisión
dice las dos pérdidas por separado, con su causa (`RemapResult.lostSpans` y `lostByCap`): las marcas de
formato «de los párrafos que editaste» y las que «no se pudieron recolocar» porque entre el primer cambio
y el último hay demasiados párrafos. Los títulos de un texto editado son los que escribió el editor, y no
cuentan como pérdida.

El mismo texto se puede escribir para editarlo a mano y volver a leerlo (`EditableText`): un párrafo por
línea y los títulos en su propia línea empezando por `#`, uno por nivel (`# Capítulo 3`, `## La
memoria`), como en Markdown. Es el formato del editor de la revisión (§4) y el de los `.expected.txt`
de los fixtures (§7). `EditableText.parse` reconstruye el cuerpo y los títulos; las notas y la
bibliografía no pasan por el editor y se conservan tal como las dejó la cadena.

**El guion blando, arreglado en la composición** (auditoría del 02-10-2026). El guion blando (U+00AD)
que §3.1 conserva al final de una línea es el corte seguro de §3.4, y con el limpiador de uniones
**apagado** nadie lo quitaba: llegaba al fichero del texto, donde el tokenizador lo metía en la
puntuación de la palabra, invisible. Ahora lo trata la composición, que es quien escribe el texto final
y corre siempre: el que acaba una línea se escribe como un guion normal «-», que es la convención que ya
seguía el limpiador cuando el usuario decide **no** unir un guion blando —el corte se ve igual que uno
duro, «pala-»—, y cualquier otro se quita, porque es invisible y partiría una palabra en dos para el
tokenizador sin que se viera. Deja de ser un límite conocido.

---

## 2. Extractores

Todos implementan el mismo puerto, en `:domain`, y se registran en un `Set<DocumentExtractor>` con
Hilt; quien importa elige el que dice saber leer el fichero. Así la app no sabe qué biblioteca hay
detrás (doc. 10 §59d): cambiar PdfBox por otra cosa solo toca `:data:ingest-pdf`.

```kotlin
interface DocumentExtractor {
    fun canRead(ref: DocumentRef): Boolean
    suspend fun open(ref: DocumentRef, password: String? = null): OpenResult
    suspend fun extract(
        ref: DocumentRef,
        password: String? = null,
        pages: Set<Int>? = null,                         // null = todas; índices desde 0
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): ExtractResult
}

sealed interface OpenResult { Opened(info: DocumentInfo); PasswordRequired; WrongPassword; Unreadable(reason) }
sealed interface ExtractResult { Extracted(doc: DocumentModel, cover: CoverImage? = null); PasswordRequired; WrongPassword; Unreadable(reason) }
data class DocumentInfo(
    val source: TextSource, val pageCount: Int, val title: String?, val author: String?,
    val series: String? = null, val seriesIndex: Double? = null,   // fase 11; un índice no finito no se admite
)
class CoverImage(val bytes: ByteArray, val mimeType: String?)       // la portada tal como viene (fase 11)
object UnreadableReasons { const val DRM = "el libro está protegido con DRM" }
```

`open` y `extract` no comparten documento abierto: la contraseña llega en cada llamada, se pasa a la
biblioteca y se olvida.

**Lo que añadió la fase 11** al puerto (G592, G593, G598): la **serie** y su número en `DocumentInfo`
—hoy solo los da el EPUB—, la **portada** en `Extracted`, tal como la trae el fichero —quien importa la
reduce y la guarda (doc. 03 §2.1); una que no se deja leer no tumba la importación—, y el motivo
**`UnreadableReasons.DRM`**, que la pantalla de importar reconoce por igualdad y dice con sus palabras:
«Este EPUB está protegido con DRM, y Lectio no lo abre».

### 2.1 PDF

`PdfBox-Android` 2.0.27.0 con un `PDFTextStripper` extendido que captura posiciones. `sortByPosition`
es lo único que se toca de su configuración: ordenar por posición, agrupar por línea base, fundir los
diacríticos y descartar el texto duplicado de las falsas negritas ya lo hace PdfBox, y hacerlo otra vez
sería peor.

```kotlin
// PositionalStripper: de glifos a líneas y trozos (resumen del real)
override fun writeString(text: String, textPositions: List<TextPosition>) {
    for (p in textPositions) if (p.unicode != null) pending += RawItem.Char(glyphOf(p))
}
override fun writeWordSeparator() { pending += RawItem.WordSeparator }   // espacio deducido
override fun writeLineSeparator() { flushLine() }                        // → LineAssembler

// El cuerpo de letra sale de la escala vertical de la matriz del glifo, no de fontSizeInPt,
// que en PdfBox 2.0 es un entero truncado (10,5 pt daba 10) y además ignora la matriz de la página.
val scale = abs(position.yScale)
fontSize = if (scale > 0f) scale else position.fontSizeInPt

// Corte de línea: un hueco horizontal de 1,5 cuerpos o más es el corredor entre columnas.
fun isColumnGap(left: Glyph, right: Glyph) =
    right.x - (left.x + left.width) >= config.lineGapFactor * max(left.fontSize, right.fontSize)

// Corte de trozo: cambia la fuente, la negrita, el tamaño (> 0,1 pt) o la línea base
// (> 0,15 cuerpos), de modo que una llamada volada queda en su propio trozo.
fun accepts(glyph: Glyph) = glyph.fontName == first.fontName && glyph.isBold == first.isBold &&
    abs(glyph.fontSize - first.fontSize) <= config.fontSizeTolerancePt &&
    abs(glyph.y - first.y) <= config.baselineShiftFactor * max(glyph.fontSize, first.fontSize)
```

Los umbrales están en `PdfExtractorConfig`: `lineGapFactor = 1,5` (el espacio entre palabras de un
texto justificado rara vez pasa de 0,6 cuerpos; un corredor mide 1,5 o más), `fontSizeTolerancePt =
0,1`, `baselineShiftFactor = 0,15` (una llamada volada sube alrededor de un tercio del cuerpo),
`boldFontWeight = 600` y `mainMemoryBytes = 16 MiB`.

**Negrita.** Por el nombre de la fuente, sin el prefijo de subconjunto `ABCDEF+`: `Bold`, `Black`,
`Heavy` o `Demi` (pero no `DemiLight`), las negritas de TeX (`CMBX12`, `CMB10`, `CMMIB10`, `SFBX1000`,
`ecbx1000`…) y el sufijo `-Medi` de las URW que LaTeX usa para Times. También si el descriptor declara
`/FontWeight` ≥ 600 o `ForceBold`. Con solo «Bold» en el nombre, un artículo compuesto en LaTeX no
tenía ni un título en negrita.

**Espacios.** Van dentro del trozo anterior y nunca abren uno; una línea no empieza ni acaba en blanco.
El espacio que PdfBox deduce de un hueco (`writeWordSeparator`, frecuente en los PDF de LaTeX, que
colocan palabra a palabra) se escribe como un espacio normal, pero si detrás llega un glifo de espacio
real lo sustituye, para que no queden dos. El deducido en el corredor entre columnas se descarta y no se
queda pegado a la línea de la izquierda.

| Situación | Tratamiento |
|---|---|
| PDF escaneado (sin capa de texto) | Se detecta y se dice, **sin OCR** (doc. 10 §60). El extractor no lo trata como error: sus páginas salen sin líneas. El veredicto lo da `ScannedDetector` sobre tres páginas de muestra (§5) |
| OCR | Fuera de la v1 (doc. 10 §60). Si algún día entra, el texto se marca con `ocrUsed = true` y queda etiquetado como de calidad reducida; hasta entonces `ocrUsed` es siempre falso |
| PDF protegido con contraseña | Sin contraseña (o con una vacía) → `PasswordRequired`; con una mala → `WrongPassword`. Se descifran RC4 de 128, AES de 128 y AES de 256, que son los que se encuentran en la práctica, con `javax.crypto` y `java.security` de la plataforma. La contraseña no se guarda |
| PDF a dos columnas | Detección por histograma de posiciones x (§3.6); el extractor ya entrega dos líneas por renglón |
| PDF muy grande | Extracción en `Dispatchers.IO`, en **una sola pasada** de PdfBox por el documento, con progreso por página y atenta a la cancelación entre páginas. Llamar a `writeText` página a página es cuadrático: recorre el árbol de páginas entero cada vez, y un libro de 1.000 páginas daría un millón de páginas recorridas |
| Memoria | PdfBox guarda hasta 16 MiB en memoria y el resto en un `PDFBox*.tmp` de la caché, que borra al cerrar, también si la carga o la contraseña fallan. `PDFBoxResourceLoader.init()` lo llama el propio extractor la primera vez, no `Application`: así la app no sabe que hay PdfBox |
| Página dañada | PdfBox tolera casi todo al cargar, pero al procesar una página puede lanzar (una fuente Type0 sin `DescendantFonts`, un programa CFF roto). Esa página sale vacía, con sus medidas, y el resto se extrae. El documento es ilegible solo si fallan **todas** las páginas pedidas, y entonces el motivo las nombra |
| Página girada | Las coordenadas se miden en el marco de la dirección del texto, sobre el `cropBox` sin girar; `/Rotate` solo lo aplica el visor. Ancho y alto se intercambian si la mayoría de los glifos van a 90° o 270°; sin glifos manda `/Rotate` |
| Páginas que no existen | Un rango hasta la página 40 en un PDF de 8 no es un error: los índices que no existen se ignoran. Un conjunto vacío da un documento sin páginas |
| Tamaño de la app | Se aísla en `:data:ingest-pdf`. BouncyCastle, que PdfBox arrastra solo para el cifrado de clave pública y las firmas, se excluye: ahorra unos 10,6 MB (bcprov 8,9, bcpkix 1,0, bcutil 0,7) y lo respalda `EncryptedPdfTest`, que abre los tres cifrados de contraseña sin él |

Título y autor salen de `PDDocumentInformation` (los vacíos, como nulos) y el idioma de `/Lang` del
catálogo. `DocMeta.hasGeometry` es siempre true.

**Límite conocido.** Cuando fallan **algunas** páginas y otras no, el puerto no tiene dónde decir
cuáles: los motivos se quedan en el registro del sistema (`Log.w("LectioIngest", …)`). La revisión no
puede avisar «no se pudo leer la página 47» ni proponer excluirla con el selector de §5. Se arreglaría
añadiendo `failedPages` a `ExtractResult.Extracted`.

### 2.2 EPUB (fase 11)

**Hecho en la fase 11** (G598), en el módulo **44**, `:data:ingest-epub`: `EpubDocumentExtractor`, detrás del
mismo puerto que los demás. Estuvo fuera del plan desde el 30-09-2026 —salió de la fase 9 con el LLM en el
dispositivo (doc. 10 §66)— y volvió con el lector cómodo. Lee **EPUB 2 y EPUB 3 sin DRM**, con el
analizador propio y mínimo que decidió doc. 10 §66d, sin toolkit de lectura: ZIP, el `XmlPullParser` de
Android para el contenedor, el paquete, el índice NCX y `encryption.xml`, y **Jsoup** para el XHTML de los
capítulos y el `nav.xhtml`. Jsoup solo analiza bytes que ya están en el ZIP y **no abre ninguna conexión**
(regla 7; la guarda, en doc. 02 §1.3).

Un EPUB es un ZIP. Lo que hace el extractor, en orden:

1. **El fichero.** Se lee por su URI y se copia a la caché, porque `ZipFile` necesita un fichero; la copia
   se borra al acabar, también si algo falla o se cancela, y las que deja un proceso que murió a medias se
   borran la siguiente vez que se lee un EPUB, pasada una hora. El EPUB no se guarda (doc. 10 §28a).
   `canRead` lo reconoce por el tipo `application/epub+zip` o por la extensión `.epub`: basta una de las dos.
2. `META-INF/container.xml` → la ruta del **OPF**.
3. **El OPF.** El `<spine>` es el orden de lectura, sin los documentos `linear="no"` y con cada uno una sola
   vez aunque se repita con otras mayúsculas. El `<metadata>` da:
   - el **título**, `dc:title`; sin él, el nombre del fichero sin la extensión, como en un TXT;
   - los **autores**: los `dc:creator` con papel de autor o sin papel, juntados como «A», «A y B» o «A, B y
     C». Un editor o un traductor no entran, y con más de 20 autores no entra ninguno;
   - el **idioma**;
   - la **serie** y su número: los de calibre (`calibre:series`, `calibre:series_index`) o, si no, los de
     EPUB 3 (`belongs-to-collection` con su `group-position`, mejor si es de tipo `series`). Un número que
     no es finito se descarta;
   - y la **portada**: la imagen `cover-image` del manifiesto; si no hay, la que nombra
     `<meta name="cover">`; si tampoco, la primera imagen con «cover» en su id o en su ruta.

   Un título de más de 500 caracteres, un nombre o una serie de más de 200 y un idioma de más de 35 se
   **descartan**, no se recortan.
4. **El índice**: el `nav.xhtml` de EPUB 3 —el `<nav>` del índice, no el de `landmarks`— o, si no lo hay o
   ninguna de sus entradas lleva a un documento del spine, el `toc.ncx` de EPUB 2. Uno roto es como si no
   estuviera.
5. **Cada XHTML del spine → Jsoup → líneas**, recorrido sin recursión, para que un capítulo con miles de
   elementos anidados no desborde la pila:
   - Un `<p>`, un `<li>` o el texto de un `<div>` son un párrafo cada uno, que va como **una línea** que
     acaba en fin de párrafo, con un trozo por estilo. `<br>` parte el párrafo: un poema conserva sus
     versos. Dentro de un título, `<br>` es un espacio.
   - `<h1>`–`<h6>` son títulos. `<em>`, `<i>` y `<cite>` son cursiva, y `<strong>` y `<b>`, negrita, también
     por su `style` en línea.
   - Un `<blockquote>` o un epígrafe —por su `epub:type`, su `role` o su clase `epigraph` o `epigrafe`—
     marcan como cita sus párrafos.
   - Un `<hr>` o un párrafo que solo es un adorno, como «* * *», son un cambio de escena, **sin texto**.
   - No se lee lo que no es prosa: la navegación, los apartes, las figuras, las imágenes, los scripts, lo
     oculto (`hidden`, `display:none`) y las notas (abajo). De una imagen solo entra, por su texto
     alternativo, la letra capital de un párrafo y el título que no tiene otro texto. Un `<sup>` de cifras
     que no es una llamada se escribe en volados («10⁶», «m²»). El guion blando se quita y el espacio de no
     separación se queda.
6. **El libro sale en una sola página** (`pageCount = 1`), sin geometría y con `structured = true` (§1.1):
   la revisión lo trata como un TXT o un Markdown, sin selector de páginas, y el progreso de la extracción
   cuenta **partes**, una por documento del spine, y no páginas (§4).

**La estructura ya está marcada**, y es la ventaja sobre el PDF: los capítulos, los títulos y los párrafos
vienen dados y no hay que adivinarlos, así que la cadena no busca títulos en el cuerpo (§3.7). Lo que hay
que decidir es cómo se cruza el índice con los títulos del libro:

- **El nivel de un título es el de la entrada del índice que apunta a él**, y el título conserva su propio
  texto, no la etiqueta del índice. Una entrada busca su título en el **bloque de título** del principio de
  lo que señala —hasta 3 títulos o párrafos con forma de título, mirando 6 bloques—, o en cualquier sitio del
  documento si su texto es igual a la etiqueta. Un párrafo con forma de título —12 palabras como mucho, con
  alguna letra o cifra, sin acabar en puntuación y sin empezar por raya o comillas— que el índice reclama
  se vuelve título, y los párrafos de delante del título reclamado, también: `<p>2</p><h1>La partida</h1>`
  da el capítulo «2 · La partida».
- **Una entrada sin título en el libro** pone su etiqueta como título, salvo que no la siga ningún párrafo
  antes de un título de su nivel o más alto: es la entrada de una portada, de una página de imagen o de unas
  notas que no se leen, y junto al título siguiente daría un capítulo «Portada · Capítulo 1».
- **Los títulos que el índice no nombra** quedan por debajo del más profundo que nombra. Si el índice no
  decide —si los títulos que dejaría en el suelo son más que los sitios con texto a los que llega, como un
  índice que solo trae «Portada»—, cada título conserva el nivel de su `<h…>`.
- **Un subtítulo** —en un `<hgroup>`, o en un `<header>` con un solo título y como mucho 4 bloques cortos—
  va al nivel de su título, y los dos son el título del capítulo («I · The Beginning»).
- **La portadilla**: antes del primer texto del libro, el título de un documento sin cuerpo que no va
  seguido de texto —el título y el autor del libro— baja por debajo del índice, para no juntarse con el
  primer capítulo.
- **Un cambio de escena** solo marca la línea siguiente si lo de antes es cuerpo: uno junto a un título no
  separa nada, y varios seguidos son uno, también de un documento al siguiente.

**Las notas se quitan, no se apartan.** Al revés que en un PDF (§3.8), las notas de un EPUB no llegan a la
hoja de notas de la ficha. Se quitan las **llamadas** —las `noteref` de EPUB 3; un enlace a un fragmento
cuyo texto va entre corchetes o es un símbolo; un enlace numérico pegado a una palabra o dentro de un
`<sup>`, o con clase `fnanchor` o `_idFootnoteAnchor`; y un `<sup>` de cifras o símbolos pegado a una
palabra, salvo el exponente de una unidad (m², km³)—, y los **cuerpos** de las notas a las que esas
llamadas apuntan, de como mucho 10 párrafos y sin ninguna llamada dentro. Un documento hecho solo de notas
no se lee, título incluido.

**El DRM.** Lectio no descifra nada ni lo intenta: un libro con DRM es ilegible con el motivo
`UnreadableReasons.DRM` (§2). Es DRM si `META-INF/encryption.xml` declara un algoritmo que no es el de
ofuscar fuentes, o si cifra —con lo que sea, o sin decir con qué— algo que se lee como texto: un documento
del spine, el índice o el OPF. La ofuscación de fuentes sola no lo es, ni un `rights.xml` con el texto en
claro, que es una licencia. Como hay DRM que no se declara ahí —el de Kobo—, se miran además los 3
primeros documentos del spine con contenido: si más de la mitad no parecen texto —no empiezan por `<`, o
más del 1 % son caracteres de control—, es DRM si el libro trae `META-INF/rights.xml`, `license.lcpl` o
`sinf.xml`, y si no trae ninguno, es ilegible con otro motivo, «los documentos del libro no son texto», que
no culpa al DRM.

**Los topes** (`EpubLimits`, todos 🟦, sin medir contra libros reales). La copia, 256 MiB; el ZIP, 10.000
entradas; cada entrada que se lee —un capítulo, el OPF, el índice o la portada—, 8 MiB descomprimida; todo
lo que se lee del libro, 64 MiB; y una entrada que pasa de 1 MiB no puede crecer más de 100 veces al
descomprimirse. Se miran **por los bytes que de verdad salen** al descomprimir, no por lo que declara el
ZIP, y solo en lo que se lee: un audio o un vídeo dentro del libro no cuentan, y una portada que pasa del
tope deja el libro sin portada. Pasar cualquier otro es un libro ilegible, con el motivo dicho. Un
documento del spine que no está en el ZIP se salta —se busca también sin distinguir mayúsculas y en NFC y
en NFD, porque un EPUB comprimido en macOS guarda las tildes aparte—, y si no está ninguno, el libro es
ilegible. El DTD de un documento no se descarga ni se expande, y el subconjunto interno de uno se quita
antes de pasárselo a Jsoup, mirando los primeros 64 KiB.

Al importarlo se guardan la serie, los estilos y la portada (doc. 03 §2.1). El editor de la revisión tiene
un tope de 60.000 caracteres (§4.1), así que un libro entero no se puede editar a mano. Y desde que el EPUB
entró, el mensaje del PDF escaneado propone el EPUB sin DRM como alternativa (§4).

**Límites conocidos** (revisión de la capa B):

- **Un poemario, o un EPUB convertido de un PDF con un `<br>` por renglón**, da un párrafo por verso o por
  renglón, y los versos sin puntuación de cierre cuentan como párrafos abiertos en la calidad de la
  extracción (§7), que puede bajar del umbral.
- **Una línea corta de fecha o de lugar sin punto** al principio de un capítulo, en un EPUB cuyo índice solo
  trae etiquetas, se toma por título; delante de un `<h1>`, da un capítulo como «Madrid, 1936 · Capítulo 1».
- **Una «Primera parte» en su propia página**, al mismo nivel que sus capítulos en el índice, baja como una
  portadilla, mientras las partes siguientes se juntan con su primer capítulo («Segunda parte · Capítulo
  10»).
- **Una nota marcada con una letra sin corchetes** (`<sup>a</sup>`) no se distingue de un ordinal y se queda
  en el texto; y de una nota de Gutenberg nombrada por un ancla vacía solo se quita el primer párrafo.
- **El puerto no dice qué documentos del spine faltaban**, y la revisión no lo avisa, como con las páginas
  que fallan de un PDF (§2.1).
- **Un capítulo en UTF-16 con subconjunto interno de DTD** no se arregla.
- **El árbol de Jsoup de un capítulo no tiene tope de nodos**: un XHTML de 8 MiB de elementos pequeños y
  distintos pasa los topes de bytes y de compresión.
- **Un `Error` de memoria al reducir la portada** no se absorbe como «sin portada»: se propaga. Las imágenes
  que lo harían probable se rechazan antes de descodificarlas.
- **Una «Bibliografía» escrita en un `<p>`** ya no se aparta sola: en un documento estructurado no se
  promueven títulos por su nombre (§3.7), y la bibliografía se busca bajo un título (§3.8).

### 2.3 TXT y Markdown

`:data:ingest-text`. Todo llega al mismo `DocumentModel` sin geometría: `hasGeometry = false`, una sola
`Page(0, 0f, 0f)` y trozos sin medidas.

**Qué formato es.** Decide el tipo MIME o la extensión, y basta con que uno de los dos lo diga; se
rechaza el fichero solo si ninguno lo dice. El tipo específico de Markdown (`text/markdown`,
`text/x-markdown`) manda sobre la extensión; si no, manda la extensión (`.md`, `.markdown` →
Markdown; `.txt` → texto plano), y solo cuando la extensión no dice nada decide el tipo. El MIME se
recorta en el `;` (`text/plain; charset=ISO-8859-1` vale). **Un `.epub` no es nunca de este módulo**,
diga lo que diga el tipo (fase 11): algunos gestores de ficheros le dan `text/plain`, y es un ZIP que lee
`:data:ingest-epub` (§2.2). No hay olfateo de contenido para elegir el
formato: lo que no es texto lo para la comprobación de bytes nulos, no el nombre. Un fichero de más de
16 MiB no se importa (un libro entero en texto plano pesa 1 o 2 MB), y tampoco uno con bytes nulos en
los primeros 8 KiB, que es un binario renombrado. Sin nombre visible, el título sale del último tramo
de la URI, que en un `content://` suele ser un identificador como `primary:Download/notas.md`.

**Codificación** (TXT y Markdown). Se deduce en este orden:

1. **BOM**: UTF-8, UTF-16 LE o UTF-16 BE. Gana siempre, y el BOM no llega al texto. UTF-32 no se
   reconoce a propósito: su BOM empieza como el de UTF-16 LE.
2. **UTF-8 estricto**, con el descodificador en modo de error: si todo el fichero es UTF-8 válido, es
   UTF-8.
3. **UTF-8 con un byte roto**: se cuentan las secuencias multibyte completas frente a las que no lo
   son, y si al menos tres cuartas partes son válidas se lee como UTF-8, con su carácter de
   reemplazo en el byte malo. Un fichero UTF-8 con una errata no se lee como latin-1 entero.
4. **Windows-1252** siempre al final, y no ISO-8859-1. Es un superconjunto de latin-1 en los
   caracteres imprimibles, y donde latin-1 pone controles C1 (0x80–0x9F) Windows-1252 pone las
   comillas tipográficas, la raya y los puntos suspensivos. Leyéndolo como latin-1, esos caracteres
   llegarían como controles y la normalización (§3.1) los quitaría, dejando palabras pegadas. Un
   `.txt` español antiguo suele ser latin-1 y da `Ã±` si se lee mal (decidido el 20-09-2026).

Los saltos (`\r\n`, `\r`, el NEL U+0085 y el separador de línea U+2028) pasan a `\n`, y el separador de
párrafo U+2029 a una línea en blanco, que es como un TXT marca un párrafo.

**TXT: los párrafos.** Tres marcas acaban párrafo siempre, en cualquier disposición: una línea en
blanco, una sangría de dos columnas o más respecto de la base del texto (el tabulador cuenta cuatro), y
una raya de diálogo detrás de una línea que cierra frase. Una palabra cortada con guion no lo acaba
nunca. El resto depende del texto entero, que se clasifica una vez en una de tres disposiciones:

| Disposición | Cuándo | Qué hace |
|---|---|---|
| **Una línea, un párrafo** | Las líneas pasan de 120 columnas, o más del 40 % de las líneas que se unirían y llegan al margen acaban en punto, o no encaja ninguna de las otras dos | Cada línea es un párrafo, salvo si la siguiente empieza en minúscula |
| **Párrafos marcados** | Las líneas en blanco o la sangría explican al menos la mitad de las líneas cortas que acaban en punto | El texto marca sus propios párrafos; solo se añade el corte de una línea muy corta si además el texto está cortado a ancho fijo |
| **Cortado a ancho fijo** | El ancho está entre 30 y 120 columnas y al menos la mitad de las líneas que se unirían llegan al margen | El párrafo acaba en una línea corta con punto, o muy corta (menos de la mitad del ancho: un título sin línea en blanco detrás) |

Las marcas del texto mandan sobre cualquier cuenta: si el fichero separa sus párrafos, se le cree. La
regla literal «bloques entre líneas en blanco» no basta: un TXT exportado con un párrafo por línea y
líneas en blanco solo alrededor de los títulos fundiría capítulos enteros en un párrafo, y un texto
cortado a ancho fijo con líneas en blanco solo entre capítulos, lo mismo.

**Nunca se parte una frase.** En las tres disposiciones el corte se anula si la línea siguiente empieza
en minúscula: en español una minúscula a principio de línea es casi siempre una continuación (§3.5). Y
antes que todo lo demás: si la línea acaba en letra más guion y la siguiente empieza en minúscula, no
hay fin de párrafo.

**La sangría** se mide en columnas contra la base del texto, que es la sangría más pequeña de las
líneas que **continúan** una frase (no la más frecuente: en una escena de diálogo casi todos los
párrafos caben en una línea y la moda caería en la sangría). Volver al margen no abre párrafo. Dentro de
un pasaje entero sangrado —una cita, una carta— solo abre párrafo si la línea anterior cierra frase y
esta no empieza en minúscula, así que la cita se queda en un párrafo.

**El diálogo.** Una línea que empieza por raya, barra horizontal, semirraya, guion o viñeta, detrás de
una línea que cierra frase y sin empezar en minúscula, abre párrafo. En español cada intervención es su
propio párrafo y los TXT las apilan sin líneas en blanco. Las tres condiciones juntas dejan fuera
`«¿Vienes? —preguntó García»`, que es una sola frase (doc. 04 §1, G11). Las viñetas de una lista entran
por la misma regla.

Los guiones de final de línea se dejan como están, con el salto como espacio: unirlos es de §3.4, que
tiene el léxico.

**Markdown.** `commonmark-java` 0.30.0 con dos extensiones, las tablas de GFM y el *frontmatter* YAML.

- Los **títulos** (ATX `#`…`######` y subrayados) son líneas de título con su nivel (doc. 10 §65b).
- Los **párrafos** son cuerpo, también los de las citas y las listas, de los que se pierden la marca y
  el nivel de anidamiento: lo que queda es prosa.
- El énfasis pierde sus marcas, el enlace conserva su texto y el código en línea el suyo. Fuera:
  imágenes (sin texto alternativo), HTML de bloque y en línea —salvo `<br>`, que es un salto—, bloques
  de código con valla o sangrados, tablas enteras, separadores, el *frontmatter* y las definiciones de
  enlaces.
- Un párrafo **no** es una línea: se parte donde el fichero tenía un salto (blando, duro o `<br>`). Así
  §3.4 ve los guiones de final de línea de un Markdown cortado a mano, igual que en un TXT. El texto
  compuesto sale idéntico.
- **Notas** `[^1]`: las llamadas se quitan del texto (con el espacio que llevan delante, para no dejar
  `final .`) salvo dentro de código en línea, y cada definición `[^1]: …` pasa a nota al pie, accesible
  y fuera de la sesión (doc. 10 §63b), escrita como «1 texto». Las definiciones se protegen con una
  barra invertida antes de parsear: sin extensión de notas, commonmark lee `[^2]: Ibídem.` como la
  definición de un enlace, la borra del árbol y convierte cada `[^2]` en un enlace.
- Del *frontmatter* salen `title`, `author` (o `authors`, con la lista unida por comas) y `lang` (o
  `language`), sin distinguir mayúsculas en las claves y sin las comillas que los rodeen. Sin
  *frontmatter*, el título es el nombre del fichero sin extensión.

Para abrir el fichero y enseñar su título no se parsea el cuerpo: solo el *frontmatter*. Parsear un
libro de 16 MiB para leer dos campos duplicaba el trabajo de importarlo.

Los extractores de TXT y Markdown **deciden todos los saltos** (`PARAGRAPH` o `SPACE`) y nunca dejan
`UNDECIDED`. Los limpiadores sin geometría —los títulos por patrón (§3.7), las entradas de bibliografía
(§3.8)— se fían de esos saltos para saber si una línea es un párrafo propio.

### 2.4 Portapapeles, "compartir con" y la carpeta vigilada

Dos filtros en el manifiesto, y cuestan veinte líneas:

- `ACTION_SEND` con `text/plain`, `text/markdown`, `text/x-markdown`, `application/pdf` y, desde la fase
  11, `application/epub+zip`: se comparte con Lectio desde cualquier app. Si llega texto, va a la pantalla
  de pegar, ya escrito y avisando de dónde viene («Texto recibido de otra app: revísalo y ponle título antes de guardar»); si llega un
  fichero, a la de importar, que empieza directamente por la extracción.
- `ACTION_PROCESS_TEXT` con `text/plain`: el menú de selección de texto del sistema. Se selecciona
  texto en cualquier app y se entrena con él.

Es la vía de entrada más usada en el día a día (doc. 10 §67b). El texto compartido no viaja en la ruta
de navegación, y el PDF compartido **no se copia**: se extrae mientras dure el permiso de lectura que
concede el sistema (doc. 10 §28a). No hay filtro de `VIEW`: por ahora no se abre un fichero «con Lectio»
desde el gestor de archivos, se elige desde la propia pantalla de importar o llega por la carpeta vigilada
(abajo). El selector de la pantalla de importar pide los mismos cinco tipos que el filtro de `SEND`.

El texto pegado y el que se escribe en el editor de la revisión se parten en líneas con el mismo
reparto (`\r\n`, `\r`, `\n`, el NEL U+0085 y los separadores U+2028 y U+2029) y cada línea pasa por la
normalización de §3.1. Hace falta partir por esos tres últimos porque la normalización los convierte en
espacios: sin partir, dos párrafos copiados de un procesador de textos se fundirían en uno y cambiarían
el troceado y el recuento de párrafos. Del texto pegado no se conserva el guion blando final: una línea
pegada es un párrafo, no un renglón cortado. **Aviso:** un texto pegado en la fase 1 que llevara
tabuladores o esos separadores da otro `contentHash` con esta normalización, así que al volver a
pegarlo se guardaría como texto nuevo; la v1 de la base de datos no se publicó y se acepta.

**La carpeta vigilada (fase 11, G615 y G648–G651, G673)** es la tercera vía de importar: el usuario elige
una carpeta del móvil y la biblioteca le avisa de lo nuevo que aparece en ella, sin tener que buscarlo cada
vez. Se elige desde la biblioteca, en «Añadir» → «Vigilar una carpeta…».

- **Con el selector del sistema y sin permiso de almacenamiento.** Es el Storage Access Framework
  (`ACTION_OPEN_DOCUMENT_TREE`): la app toma un **permiso persistente de lectura** sobre ese árbol, y nada
  más. El manifiesto no cambia y no hay red (regla 7). El URI del árbol y lo ya visto se guardan en los
  ajustes (`watched_folder_uri`, `watched_folder_seen`, doc. 03 §3); el permiso lo guarda el sistema, y
  **no viaja** en ningún respaldo (doc. 03 §5.1).
- **Qué se mira.** El árbol por niveles, lo de arriba primero y por nombre dentro de cada carpeta, **hasta
  3 niveles** —lo de la carpeta elegida es el primero; con tres cabe una biblioteca de Calibre,
  `Autor/Título/fichero`— y **hasta 2.000 entradas**, carpetas incluidas (cifras 🟦). Lo oculto, lo que
  empieza por punto, ni sale, ni se recorre, ni cuenta. Si el recorrido se corta en el tope, el aviso lo
  dice («Se miraron las primeras 2.000 entradas de tu carpeta»), y solo si de verdad quedaba algo detrás.
  Una subcarpeta que falla a mitad se da por vacía; solo la raíz da la carpeta por perdida.
- **Qué es nuevo**: un fichero que la importación sabe leer —lo decide `ImportDocument.canRead`, la misma
  regla que la importación y no una copia: PDF, EPUB, TXT o Markdown— cuyo `documentId` no está entre los
  vistos.
- **Cuándo se revisa.** Al entrar en la biblioteca, al elegir o dejar una carpeta y, al volver a ella, solo
  si han pasado **5 minutos** 🟦 desde la última revisión: el SAF no tiene consulta recursiva, una
  biblioteca de Calibre son cientos de consultas, y la biblioteca vuelve a primer plano cada vez que se
  vuelve de una ficha. Fuera del hilo principal, sin trabajo periódico, y una revisión que falla se
  registra y deja la anterior. Lo que se importa o se descarta sale del aviso sin recorrer otra vez.
- **Un documento se da por visto al guardar su importación** —también si ya estaba en la biblioteca—,
  **solo si el fichero guardado es el de la carpeta**, o al descartarlo. Cancelar la revisión, o elegir
  otro fichero en la pantalla de importar y guardar ese, lo deja como nuevo. Lo que no se puede leer —un PDF
  escaneado, uno con contraseña— sigue saliendo hasta que se descarte. «Descartar todos» los da por vistos
  en una sola escritura.
- **Importar uno es la importación de siempre**, con su revisión, y acaba como cualquier importación:
  en la ficha del texto (§4.1, doc. 09 G902).
- **Elegir otra carpeta** vacía lo visto y suelta el permiso de la anterior, después de guardar la nueva;
  volver a elegir la misma lo conserva. «Dejar de vigilar» vacía las dos cosas y suelta el permiso.
  **Permiso perdido o carpeta borrada son una sola señal**: «Lectio ya no puede leer tu carpeta vigilada»,
  con «Elegir».

La pieza que habla con el sistema, `SafWatchedFolderSource` (`:data:library`), **no tiene test**:
Robolectric no emula un proveedor de documentos. Lo que sí lo tiene es el recorrido (`FolderWalkTest`) y la
regla de qué es nuevo (`WatchedFolderTest`). Dos riesgos quedan sin tratar: si un proveedor devolviera el
URI del árbol escrito de otra forma que el del permiso, la carpeta saldría como perdida aunque se pudiera
leer; y una carpeta de una nube que todavía está cargando daría en esa revisión una lista incompleta.

---

## 3. Limpiadores

Se aplican en el orden de §1.3, que no es el de estos apartados.

### 3.1 Normalización de caracteres

Sobre cada trozo de cada línea, en todas las páginas y con cualquier papel; no depende de la geometría,
así que también actúa sobre el TXT y el Markdown. Deja en el texto solo caracteres que el tokenizador
conoce, para que una palabra sacada de un PDF cuente y se ancle igual que la misma palabra pegada.

- **Ligaduras** de un solo carácter (U+FB00–U+FB06: ff, fi, fl, ffi, ffl, ſt, st), frecuentes en los
  PDF de LaTeX, a sus letras. No se usa NFKC, que también las separa, porque NFKC convierte `º` en `o`
  y rompería `3.º`.
- **Espacios**: los sin ruptura (U+00A0, U+2007), los anchos (U+2000–U+2008, U+200A, U+205F, U+3000),
  el tabulador y todo lo que sea un salto (`\n`, `\r`, U+0085, U+2028, U+2029) pasan a espacio normal:
  separan palabras, y quitarlos las pegaría. Se conservan el espacio fino (U+2009) y el estrecho sin
  ruptura (U+202F), con los que el tokenizador hace de `EE. UU.` un solo token (doc. 04 §1).
- **Invisibles**: el resto de caracteres de control y los de formato (espacios de anchura cero, U+FEFF,
  marcas de dirección) se quitan. No se ven, y dentro de una palabra la partirían o cambiarían su
  recuento de letras.
- **Guiones**: U+2010, U+2011, el guion de cifras U+2012 y el signo menos U+2212 pasan al guion ASCII,
  que para el tokenizador une (`teórico-práctico`, `555-1234`). La barra horizontal U+2015, que algunas
  tipografías usan como raya de diálogo, y las rayas doble y triple pasan a la raya. El guion de cifras
  va al guion y no a la semirraya porque con la semirraya el tokenizador partiría el teléfono en dos
  palabras.
- **Comillas** que el tokenizador no conoce (las bajas y las invertidas, U+201A, U+201B, U+201E,
  U+201F, y las de anchura completa) pasan a la forma que sí conoce y que abre o cierra igual. Las que
  ya conoce (`« » “ ” ‘ ’ " '`), la raya y la semirraya no se tocan: la raya de diálogo abre unidad para
  el tokenizador.
- **Guion blando** (U+00AD): al final de la línea se conserva, porque dice que ahí se partió una
  palabra y §3.4 lo toma como corte seguro; en cualquier otro sitio es invisible y se quita.
- **NFC**, lo último, para que `ñ` sea un carácter y no `n` más una tilde combinante: si no, el recuento
  de caracteres y el anclaje ORP fallan. Va al final porque quitar un invisible entre una letra y su
  tilde deja la pareja lista para componerse.

Es idempotente, nunca deja un salto de línea y, en un texto sin caracteres raros, solo hace NFC. Se
trabaja trozo a trozo y no sobre el texto de la línea para no perder las medidas ni la fuente de cada
trozo, que usan los limpiadores siguientes, pero el resultado de la línea entera es el mismo: el guion
blando solo sobrevive en el trozo que la acaba, y una tilde combinante que abre un trozo pasa al
anterior para que NFC la componga.

### 3.2 Encabezados y pies repetidos

El método fiable no es buscar patrones de texto, sino **posición geométrica más repetición**: una línea
de la banda superior o inferior (el 8 % de la altura, `bandRatio = 0,08`) que se repite, comparada por
su clave. Se cuentan páginas distintas, no apariciones, y basta con cumplir una de estas cuatro reglas:

1. **Repetición global**: está en al menos el 60 % de las páginas (`minRepetitionRatio = 0,6`).
2. **Paridad**: está en esa fracción de las páginas pares, o de las impares, por `Page.index`. En un
   libro el encabezado alterna —el título del libro en unas páginas y el autor o el capítulo en las
   otras— y cada uno queda en la mitad o menos, por debajo del 60 % global. No se pide un mínimo de
   páginas: mientras una paridad tenga tres páginas o menos basta con estar en dos, y así un artículo de
   cuatro a siete páginas pierde también su encabezado alterno.
3. **Racha**: está en tres páginas seguidas (`minRunPages = 3`), cada una a dos como mucho de la
   anterior. Cubre lo que las cuentas globales no ven: el título del capítulo en las impares, que cambia
   con cada capítulo y en un libro de doce está en el 8 % de las páginas, y el encabezado fijo de un PDF
   que omite una página en blanco entre capítulos, que desplaza la paridad y lo reparte a medias.
4. **Tramo de una paridad**: está en al menos tres páginas de la misma paridad (`minSpanPages = 3`) y en
   al menos el 60 % de las páginas de esa paridad que hay entre su primera y su última aparición. Es la
   racha con huecos: el título del capítulo en las impares falta en una página de figura y la racha se
   corta en un salto de cuatro. Una línea repetida en dos páginas no llega; tres apariciones repartidas
   por un documento largo, tampoco (revisión de la fase 2, 19-09-2026).

Nada se repite en una sola página: una línea tiene que aparecer al menos en dos. Sin ese mínimo, la
regla 1 vaciaría toda la banda de un documento de una página (1 ≥ 0,6 × 1).

```kotlin
// La clave de comparación: cada número, no cada cifra, pasa a un solo '#'.
fun normalizeForComparison(text: String): String   // minúsculas, espacios colapsados, números → #

// Salvo si la línea tiene forma de número de página, que entonces se compara por su texto.
fun comparisonKey(text: String): String =
    if (PageNumberCleaner.pageNumberValue(text) != null) normalizado_sin_igualar_cifras
    else normalizeForComparison(text)
```

Un número, y no una cifra: *«Capítulo 3 — 47»* y *«Capítulo 3 — 48»* son el mismo encabezado, y también
lo son al pasar de la página 9 a la 10, que con un `#` por cifra darían claves distintas y partirían el
grupo en la página 10, la 100 y la 1000, sin que ninguno llegue al 60 %.

Las líneas con **forma de número de página** (`12`, `— 12 —`, `xiv`) se comparan por su texto, sin
igualar las cifras: `12` y `13` no son la misma línea y quedan para §3.3, con su condición de secuencia;
un `2024` fijo en todas las páginas sí se repite y se va por aquí. Las demás líneas sin letras compiten
como las otras: el pie `1/12` … `12/12` que añade el navegador al guardar una web como PDF, o la fecha y
la hora de su cabecera, no tienen forma de número de página y solo este limpiador puede quitarlos.

Lo que se paga: en un documento de pocas páginas, dos aperturas de capítulo iguales en lo alto de la
página y en la misma paridad (o una misma frase en lo alto de tres de cuatro impares seguidas) se toman
por encabezado. La regla 1 ya lo hacía con tres páginas, la revisión enseña lo quitado (§4), y dejar un
encabezado mete su texto en cada página que se lee y en el WPM.

Se descartó una quinta regla, «por tramo» sin mínimo de páginas seguidas: se llevaba las aperturas
«Capítulo #» de los capítulos de cuatro páginas (3 de 5 impares = 60 %) y no veía el desplazamiento de
la paridad (19-09-2026).

**Quitar una línea no se lleva su cambio de escena** (fase 11): si la línea quitada lleva la marca de §1.1,
la marca pasa a la siguiente línea que se queda, también de una página a la siguiente (`withoutLines`). En la
app no se ejercita todavía: solo el EPUB pone la marca, y sin geometría este limpiador devuelve el
documento tal cual. La prueban los tests de la cadena con documentos marcados a mano (`StyleFlagsTest`).

### 3.3 Números de página

Una línea es número de página si cumple las cuatro condiciones:

1. está en la banda superior o inferior (el mismo 8 % de §3.2);
2. es corta: seis caracteres como mucho tras quitar los espacios y los adornos de alrededor (`— 12 —`,
   `- 12 -`, `[12]`, `· 12 ·`);
3. son solo cifras o numeración romana, sin distinguir mayúsculas;
4. y **forma secuencia** con una página vecina: el candidato de valor *v* de la página *p* se confirma
   si en una de las dos páginas extraídas a cada lado (`neighborPages = 2`), la *p* ± *k*, hay otro
   candidato de valor *v* ± *k*. Se mide con `Page.index`, que conserva el número del original: con un
   rango `12-18, 25`, la 25 se confirma con la 18 si sus números distan 7. Dos páginas a cada lado, y
   no una, para que una página cuya vecina inmediata no lleva número —la apertura de un capítulo, una
   lámina— aún se confirme con la siguiente.

Esa última condición es la que evita borrar una cifra legítima que quedó suelta al final de una página:
sin vecina que la confirme, se conserva, y por eso un documento de una sola página nunca pierde nada.
Los romanos se convierten a su valor y solo cuentan los que están **bien escritos** (`iv`, no `iiii`),
hasta 3999: así «mil», «vid» o «civil», que solo tienen letras romanas, no pasan por números.

**Límite conocido.** Con el tope de seis caracteres quedan fuera los romanos largos de los preliminares
de una edición crítica (`xxxviii` = 38, `clxxxviii` = 188), que no se quitan. Y los pies del tipo
`12/240`, que no tienen letras ni forma de número, solo los quita §3.2 si se repiten.

Como en §3.2, un número de página que se quita **pasa su cambio de escena** a la línea siguiente que se
queda (fase 11). Y si no quita nada, devuelve el mismo documento.

### 3.4 Palabras cortadas por guion

El caso del encargo:

```
"concen-
tración"   →   "concentración"
```

No es tan simple como pegar. Hay que distinguir el **guion de corte de línea** (se elimina) del **guion
de unión legítimo** (se conserva: `teórico-práctico`, `Castilla-La Mancha`, `ex-marido`).

```kotlin
fun rejoinHyphenated(prev: String, next: String, lexicon: HyphenLexicon,
                     plausibility: SyllablePlausibility, minCompoundPart: Int = 3): Rejoin {
    if (!prev.endsWith("-")) return Rejoin.NoChange
    val left = prev.dropLast(1)
    val joined = left + next          // "concentración"
    val hyphenated = "$left-$next"    // "concen-tración"
    fun known(word: String) = lexicon.contains(word.lowercase())

    return when {
        // 1) la unión existe en el léxico y la forma con guion no → unir
        known(joined) && !known(hyphenated) -> Rejoin.Join(joined)
        // 2) la segunda parte empieza por mayúscula → probable nombre compuesto, conservar
        next.firstOrNull()?.isUpperCase() == true -> Rejoin.Keep(hyphenated)
        // 3) las dos partes son palabras del léxico, y ninguna tan corta que sea un prefijo → compuesto
        left.length >= minCompoundPart && next.length >= minCompoundPart &&
            known(left) && known(next) -> Rejoin.Keep(hyphenated)
        // 4) la unión no está en el léxico pero produce sílabas válidas → unir con baja confianza
        plausibility.isPlausible(joined.lowercase()) -> Rejoin.Join(joined, confidence = 0.6)
        else -> Rejoin.Keep(hyphenated, confidence = 0.4)
    }
}
```

**El léxico.** Es la lista de frecuencias de la dificultad, pero **entera**: las 50.000 formas de
FrequencyWords 2018 y no las 5.000 que deciden la rareza, que dejarían fuera muchas palabras cortadas
de verdad (decidido al abrir la fase 2; doc. 04 §5.2). `Lexicon.contains` mira la lista entera, con
cualquier rango; `isRare` sigue mirando las 5.000 primeras, así que `lexiconId` no cambia. Sin lista
(`NoLexicon`), `contains` es siempre falso y solo cuenta la plausibilidad. La **plausibilidad** es
`SpanishSyllables.isPlausible` (doc. 04 §1.1, hueco H6, cerrado en la fase 2).

**Cómo llegan las palabras.** El léxico y la plausibilidad se consultan en minúsculas, porque la lista
lo está y porque «Concen-» a principio de frase tiene que unirse igual que «concen-»; la regla 2 sí mira
la mayúscula original de la segunda parte, que es de lo que trata. Las partes unidas conservan su forma.
Antes de consultar, la primera parte pierde los signos de apertura (`«concen-`) y la segunda los de
cierre (`tración»,`): `prev` es el tramo de letras, cifras y guiones pegado al guion final, y `next` se
corta en el primer carácter que no es letra, cifra ni guion, para que `tración—dijo` dé `tración`. Si la
segunda parte no empieza por letra o cifra no hay candidato. Los signos vuelven al texto unido.

**La regla 3 pide tres letras en cada parte** (`MIN_COMPOUND_PART = 3`). Salió del fixture
`notas-al-pie` (20-09-2026): con la lista de 50.000 formas, `co` y `pistas` están las dos, y
«co-/pistas» se quedaba como compuesto con confianza 1. Una primera parte de una o dos letras casi
nunca es un compuesto: es el final de un renglón. Con la guarda, esos cortes caen en la regla 4 y se
proponen para confirmar. La contrapartida es que un compuesto real de parte corta, como `ex-libris`, se
propone unir y el usuario lo rechaza; `ex-marido` no se ve afectado, porque `exmarido` está en la lista
y lo une la regla 1.

**Qué se aplica solo y qué se propone.** Una unión con confianza de al menos 0,7 (`autoJoinThreshold`,
el mismo `LOW_CONFIDENCE`) quita el guion y une sin espacio. Una **unión dudosa** —la regla 4, 0,6— no
se aplica del todo: la línea conserva el guion y se une sin espacio, «concen-tración», que el
tokenizador lee como una palabra y no como dos, y el cambio llega con `applied = false`. Es la propuesta
que la revisión resalta y el usuario confirma en bloque (doc. 10 §62b). Un **conservar** deja el guion y
une sin espacio. Un **guion blando** a final de línea es corte seguro: se quita y se une con
confianza 1, sin preguntar al léxico.

**Dónde se busca la palabra siguiente.** Se recorre el flujo del cuerpo: una línea cuyo texto acaba en
un guion pegado a una letra y que no acaba párrafo se decide con la primera palabra de la siguiente
línea de cuerpo, esté donde esté, aunque sea en otra página y aunque haya notas al pie en medio. No se
une por encima de un título. Después se recorren, cada uno por su lado, el flujo de las notas al pie y
el de la bibliografía, con las mismas reglas: una nota no debe quedar «concen- tración». Los flujos no
se mezclan nunca entre sí ni con el cuerpo.

**El salto entre páginas que no son seguidas.** Con un rango con huecos (`12-18, 25`, §5), la última
línea de la 18 y la primera de la 25 no tienen nada que ver: ni «concen-» se une con lo que abre la 25,
ni las dos líneas forman párrafo. Lo dice `BodyFlow.pageGapAfter`, que compara los números de página del
original —los que conserva `Page.index`— y es el único sitio desde el que lo ven a la vez §3.4 y §3.5.
Se implementó el 20-09-2026, al encontrar que las versiones anteriores de este documento lo prometían y
no lo hacía nadie.

Cinco casos que las cinco reglas no ven:

- **Compuesto cortado por una sílaba** (`franco-ale-` / `mán`, `teó-` / `rico-práctico`): las reglas
  deciden solo sobre **los dos tramos pegados al corte**, y los guiones del compuesto se quedan donde
  estaban, a un lado, al otro o a los dos: la primera palabra se parte por su último guion y la segunda
  por el primero, así que se juzga `ale-`/`mán` y `teó-`/`rico`, y salen «franco-alemán» y
  «teórico-práctico». La lista de frecuencias no trae formas con guion, así que con el compuesto entero
  ninguna regla reconocería la unión. De la propuesta se leen solo el tipo —unir o conservar— y la
  confianza: las palabras unidas se arman desde el corte entero, quitando o conservando únicamente el
  guion del corte, así que nadie tiene que volver a pegar los del compuesto. **Recortar por la derecha
  dejó de ser un límite conocido en la auditoría del 02-10-2026**: hasta entonces solo se recortaba el
  lado izquierdo, `teó-` / `rico-práctico` se juzgaba con `rico-práctico` entero —la regla 1 no lo
  encuentra en la lista, la 3 no encuentra las dos partes y la 4 descarta cualquier cadena con un
  guion—, se conservaba con confianza 0,4 y llegaba a la lectura como «teó-rico-práctico», una palabra
  rota (comprobado el 20-09-2026).
- **Guion que cierra un inciso**, en los textos que escriben la raya como guion (`—Ven aquí -dijo él-` /
  `y no tardes`): no corta ninguna palabra, y el salto queda para §3.5. Solo se toma por corte si la
  unión se aplicaría sola. Los incisos se cuentan sobre el **párrafo** y no sobre la línea, porque el
  « -» que lo abre puede estar varias líneas más arriba; el recuento vuelve a cero al acabar un párrafo,
  en un título, en una línea en blanco y en una línea que cierra frase, para que un guion de lista
  («- primero») no arrastre el resto del flujo.
- **Intervalo entre cifras** (`entre 1990-` / `1995`, `pp. 45-` / `67`): el guion es del texto; se
  conserva y las dos partes se unen sin espacio.
- **Guion repetido** de la RAE (*Ortografía*, 2010): cuando la línea se parte justo por el guion de un
  compuesto, el guion se escribe al final de una línea y otra vez al principio de la siguiente
  (`teórico-` / `-práctico`). Se conserva un guion y se quita el repetido, con dos guardas, o el guion
  de un diálogo se perdería (20-09-2026): no puede haber un inciso abierto con « -» en el párrafo, y el
  par tiene que ser creíble como compuesto (segunda parte en minúscula, o las dos en mayúscula,
  `Castilla-` / `-La`).
- **Guion suspendido** (`pre-` / `y postguerra`): si `prey` es plausible se propone una unión dudosa, y
  conservar el guion deja `pre-y` sin espacio. Ninguna decisión del usuario devuelve el espacio. Es
  raro y queda sin arreglo.

**Las decisiones del usuario** llegan por la clave del cambio: true une y false conserva el guion, sea
cual sea la propuesta, así que el usuario confirma una unión dudosa y también deshace una automática. Un
guion blando conservado se escribe como guion visible. En un guion repetido, false dice que el par no
era un compuesto: se conservan los dos guiones y las dos líneas se quedan como estaban, que es la única
forma de deshacer el falso positivo de un diálogo que las dos guardas no vean.

**La clave** se hace con el `Page.index` de la línea, las dos palabras en NFC y el número de veces que
el mismo par ha salido antes en esa página, no con posiciones de línea: así no la mueven las líneas que
aparezcan o desaparezcan delante al apagar un limpiador anterior. Las del cuerpo son las de siempre; las
de las notas llevan delante `nota:` y las de la bibliografía, `bib:`. Lo que sí cambia una clave es
apagar un limpiador que decide el papel de una línea: con las notas o la bibliografía apagadas esas
líneas vuelven al cuerpo, su corte pierde el prefijo y la decisión que el usuario había tomado se queda
sin dueño, así que el cambio vuelve a aparecer como propuesta.

`affected` cuenta las uniones aplicadas; `confidence` es la más baja de las que esperan confirmación, o
1 si no hay ninguna.

**Ninguna unión cruza un cambio de escena ni el paso a una cita o desde ella** (fase 11), igual que no
cruza un título: las tres son una frontera del flujo (`BodyFlow.boundaryAfter`). Unir ahí pegaría la última
palabra de una escena a la primera de la siguiente.

### 3.5 Reconstrucción de párrafos

El problema clásico del PDF: cada renglón es una línea y hay que decidir si el salto es **dentro** de un
párrafo (se sustituye por espacio) o **entre** párrafos (se conserva). Solo se deciden los saltos que
nadie decidió: los que ya fijaron el extractor de TXT o la unión de palabras se quedan como están.

Señales que se combinan, con sus pesos (🟦 **hipótesis de la app**, doc. 01 §2.11; en `ParagraphConfig`):

| Señal | Peso | Cómo se mide |
|---|---|---|
| Sangría de la línea siguiente | 1,5 | Empieza a media eme o más del margen de su columna, con su mismo cuerpo de letra; cuenta hacia los dos lados, así que una sangría francesa también marca párrafo |
| Salto vertical | 1,5 | Más de 1,2 veces el interlineado modal de la columna, en la misma página y columna |
| Cambio de fuente | 1,5 | Otra familia, o más de 0,5 pt de diferencia de cuerpo |
| La línea anterior acaba en puntuación de cierre | 1 | `.` `?` `!` `:` `…` `»` `"` `”`, o uno de los cinco primeros seguido de cierres |
| Línea anterior corta | 1 justificada / 0,5 en bandera | Acaba antes del 80 % del ancho de su columna |
| La siguiente empieza en minúscula | −2 | Señal fuerte en español; las enumeraciones `a)`, `(iv)` no cuentan |

Umbral **2**: ninguna señal basta por sí sola, y una minúscula al principio de la línea siguiente anula
casi cualquier combinación. Una columna se considera justificada si al menos la mitad de sus líneas de
dentro de párrafo llegan al borde derecho con media eme de margen; solo esas cuentan, porque las últimas
de párrafo no dicen nada. Con un peso único de 1 para la línea corta, «punto + línea corta» partía
párrafos en texto en bandera: 40 de 200 casos de la propiedad fallaban.

«Corta» se mide por **dónde acaba** la línea respecto a su columna, no por su ancho: así una primera
línea sangrada que llega al margen derecho no cuenta como corta.

**Las medidas son las de cada columna de cada página.** Las columnas se separan por el medianil (§3.6):
el corte vertical que deja a los dos lados más líneas enteras que líneas que lo cruzan. Las que lo
cruzan —un resumen a todo el ancho, un autor centrado, el pie de una figura— se miden aparte y no funden
las dos columnas. Las páginas pares e impares de un libro, con márgenes distintos, se miden por
separado. El margen de una columna es la moda de las x de sus **líneas de continuación** (las que siguen
a una del mismo párrafo), no de todas: en una página de diálogo la mayoría de las líneas están sangradas
y la moda de todas caería en la sangría. Una columna con menos de 6 líneas o menos de 3 continuaciones se
mide junto con las columnas de las páginas cercanas que la contienen, primero las de su misma paridad y
hasta 12 páginas de distancia. La cursiva y la negrita de la misma letra, incluidas las de TeX
(`CMR10`/`CMTI10`), no cuentan como cambio de familia.

Siempre es fin de párrafo la última línea del flujo, la que va antes o después de una línea en blanco,
la que va antes de un título y, desde la fase 11, la que va antes de un cambio de escena o de un cambio de
bloque —entrar en una cita o salir de ella—, aunque su extractor la hubiera dejado sin decidir: una escena
o una cita no empiezan a mitad de párrafo. Entre dos páginas no hay salto vertical que medir y se decide con el resto
de señales, salvo cuando las dos páginas no son seguidas —un rango con huecos—, que es fin de párrafo
(§3.4, `BodyFlow.pageGapAfter`).

**Sin geometría** (TXT, Markdown) o si alguna de las dos líneas no tiene ancho, la línea corta se mide
en caracteres y pesa como en una columna justificada. La longitud de referencia es el percentil 90 de
las longitudes de línea y no la máxima, para que una URL o una línea que el autor no cortó no cambien la
medida. **El umbral no cambia, sigue siendo 2**: una puntuación final no basta sola, porque en un TXT de
Gutenberg una de cada seis u ocho líneas acaba en fin de frase y la siguiente empieza en mayúscula, y
con una sola señal el texto quedaría partido en párrafos de dos renglones. Es el mismo «ninguna señal
aislada» de la prosa con coordenadas. La rama sin medidas se pisa menos de lo que parece: los
extractores de TXT y Markdown deciden ya todos sus saltos (§2.3), y lo que llega aquí es sobre todo una
línea suelta de un PDF que el extractor no pudo situar en ninguna columna.

**Límites conocidos.** Una página aislada de solo réplicas de una línea —al importar una o dos páginas
de diálogo, sin líneas de continuación a menos de 12 páginas— no tiene margen que medir, y sus réplicas
se unen en un solo párrafo. No se usa la raya a principio de línea tras un punto como señal, porque en
español también aparece dentro del párrafo (`—No lo sé. —Se encogió de hombros—.`) y en bandera
partiría párrafos; el extractor de TXT sí la usa, con su propia regla y sus tres condiciones (§2.3).

### 3.6 Detección de columnas

Histograma de las coordenadas x de inicio de línea, por página, con una ventana deslizante de 4 pt. Dos
modas bien separadas con un valle claro entre ellas son dos columnas, y entonces el orden de lectura pasa
a ser toda la columna izquierda, de arriba abajo, y después toda la derecha. Sin esto, un PDF académico
a dos columnas produce frases alternadas sin sentido, y el usuario echa la culpa al entrenamiento.

Para no dispararse en una página de una columna con sangrías, además de las dos modas se exige:

| Condición | Valor | Por qué |
|---|---|---|
| Separación entre modas | ≥ 25 % del ancho | La sangría de párrafo da una segunda moda a 1 em del margen, y una cita a 2 o 3 em: nada de eso llega a un cuarto de página |
| Dónde empieza la moda derecha | ≥ 47 % del ancho | «Pasado el centro», con margen: con los márgenes de encuadernación una columna derecha puede empezar un poco antes de la mitad |
| Líneas por columna | ≥ 4 | Con menos no hay columna, sino unas líneas sueltas |
| Líneas de la moda izquierda que acaban antes de la derecha | ≥ 60 % | En una página de una columna solo acaban antes las últimas de párrafo |
| Ancho mediano de cada columna | ≥ 20 % de la página | Descarta un índice con los números de página alineados a la derecha, que también da dos modas separadas |
| Valle | ≤ 50 % de la moda menor | Por encima no hay valle claro y la página se deja como está |
| Sangría tolerada dentro de la columna | 3 cuerpos de letra | Esas líneas no cuentan en el valle: un título centrado o una cita ya están explicados y no deben bajar la confianza |

El **hueco entre columnas** no sale de las modas: queda a mitad entre el borde derecho de la columna
izquierda —el de su renglón más largo, porque con texto sin justificar los bordes se reparten en decenas
de puntos y el más frecuente puede quedar muy dentro— y el inicio de la derecha.

Una línea que empieza a la izquierda del hueco y entra en la columna derecha más de un cuerpo de letra
(un título a todo el ancho) no es de ninguna: **parte la página en tramos**, y lo que está encima se
queda arriba y lo que está debajo, abajo, leyéndose cada tramo columna a columna. Así un título arriba
se queda arriba, un pie de figura abajo se queda abajo y un título a media página separa dos tramos. La
que cruza el hueco sin llegar a entrar en la derecha se lee con la izquierda, donde empieza, y cuenta en
el valle, así que baja la confianza.

No quita nada: solo reordena. `affected` son las páginas cuyo orden cambió de verdad —una página a dos
columnas que el extractor ya entregó en orden de lectura no cuenta— y `confidence` es `1 − valle / moda
menor` de la página más dudosa.

### 3.7 Encabezados de sección

Una línea de cuerpo es título si es **corta** (12 palabras como mucho, contando todas las líneas del
bloque), **no acaba en coma ni en guion** y está **aislada** (el hueco que tiene encima pasa de 1,25
interlineados, o está arriba de la página o de la columna), y además una de estas cuatro:

- su fuente es mayor que la del cuerpo, al menos × 1,15 (12,65 pt con un cuerpo de 11);
- está toda en negrita;
- encaja con el patrón `^\s*(CAPÍTULO|CAPITULO|Capítulo|Capitulo|(\d{1,2}\.)+\d{0,2}|[IVXLC]+\.)\s`. Con
  la letra del cuerpo eso solo no la distingue de un punto de una lista: además tiene que tener hueco
  debajo y no tener al lado otra línea con la misma numeración. Una lista numerada dentro de un párrafo
  no es título;
- o su texto es el nombre de una sección de bibliografía y nada más («Bibliografía», «Referencias»,
  «Referencias bibliográficas», «Obras citadas», «Bibliography», «References», «Works cited»), con la
  numeración del apartado delante o sin ella, con un punto o dos puntos al final o sin nada, y sin
  distinguir mayúsculas. Muchos libros y artículos lo escriben con la letra del cuerpo, y sin título la
  bibliografía no se detecta: §3.8 la busca por él. La expresión es **la misma** en los dos sitios, una
  sola constante compartida, porque si discreparan habría secciones sin título: pasaba con
  «Referencias:» y con «7. Bibliografía», que §3.8 admitía y §3.7 no (20-09-2026).

El patrón de la versión anterior, `\d+\.\d*`, no reconocía «1.2. Método» ni «1.2.3 Método», así que la
numeración admite varias partes y un punto final; y cada parte tiene una o dos cifras, porque con `\d+`
el punto de los miles («1.500 personas», «20.000») pasaba por la numeración de un apartado. Vale
`CAPITULO` sin tilde, como sale en los PDF antiguos en mayúsculas.

Un título con fuente o negrita propia puede ocupar **varias líneas seguidas** con el mismo estilo:
todas juntas son un título si no pasan de 12 palabras, y si pasan son un párrafo en negrita o un
epígrafe, y ninguna de sus líneas se vuelve a mirar sola. Las líneas de un título en letra grande llevan
un interlineado a su medida, así que el umbral de aislamiento se escala por su tamaño (el de un título de
18 pt sobre un cuerpo de 11 es 18/11 veces el del cuerpo); con el del cuerpo, el título se partía.

El **nivel** sale del rango del tamaño (el mayor de los títulos del documento es el 1; los que tienen el
tamaño del cuerpo van detrás de todos) y del patrón (`CAPÍTULO` y los romanos, 1; `1.2`, 2, por el número
de partes): se queda el más profundo de los dos.

Sin geometría (TXT, Markdown) solo valen el patrón y el nombre de la bibliografía, y solo si la línea es
un párrafo propio y corto. Las líneas que ya llegan como título —los encabezados de Markdown— se
respetan tal cual.

**En un documento estructurado no se adivina ningún título** (fase 11, `DocMeta.structured`): el limpiador
devuelve el documento tal cual. El EPUB marca sus títulos con `<h1>`–`<h6>` y su índice (§2.2), así que un
«1. El problema», un «IV.» o un «Capítulo 1» escritos en un `<p>` son párrafos, y los capítulos son los que
el libro marca. Sin esto, un `<p>` «Capítulo 1» detrás del título del índice daba un capítulo «X · X». La
contrapartida: una «Bibliografía» escrita en un `<p>` tampoco se toma por título, y §3.8 ya no la aparta
sola.

Los títulos pasan a `HEADING`: dan nombre al segmento y **no cuentan como palabras del cuerpo** (doc. 10
§65b). Un título no se lee al mismo ritmo que la prosa. Devuelve un `RemovedSpan` por título, que la
revisión enseña como apartados.

### 3.8 Notas al pie y referencias

**Notas.** Un bloque de líneas seguidas con fuente menor que la del cuerpo (por debajo de 0,93 veces: una
nota va a 8 o 9 pt con un cuerpo de 11) es de notas si llega al **tercio inferior** de la página y
**cierra la página o la columna**: lo que viene después es otra columna, nada, o algo que no es prosa. Una
cita en bloque en letra menor, con cuerpo debajo, no es una nota aunque esté en el tercio inferior. El
tercio es el ancla, no el límite: desde él el bloque sube por las líneas pequeñas contiguas —sin un hueco
mayor que 2,5 veces su letra—, porque una nota larga puede empezar a media página; si la letra pequeña
sigue por encima del 60 % de la página, es una página en letra pequeña (un apéndice, una cita larga) y no
se toca.

Dentro del bloque, una nota empieza en una línea con marca: `*`, `†`, `‡`, `§`, `¶`, un volado (`¹²³` o un
trozo de cifras elevado y pequeño) o de una a tres cifras seguidas de espacio, punto o paréntesis. Con una
nota abierta, una marca de cifras solo abre otra si es el número siguiente o un 1, que es el principio de
un capítulo: «1930, p. 45.» o «23 y siguientes» siguen la nota anterior. Las líneas siguientes sin marca
son su continuación, y las del bloque anteriores a la primera marca (un pie de figura) se quedan en el
cuerpo. Si la última nota de una página no acaba en punto, el primer bloque de la página siguiente empieza
por su continuación: las notas largas saltan de página.

Las notas pasan a `FOOTNOTE`: **se separan** del flujo principal y quedan accesibles, no se leen en la
sesión (doc. 10 §63b). Dentro de una nota las líneas se unen con espacio y cada nota acaba en fin de
párrafo, así que la composición da una nota por elemento.

**Llamadas.** En las líneas de cuerpo, un trozo de cifras o símbolos con fuente menor que 0,8 veces la del
dominante y con la línea base elevada, pegado a una palabra o a su signo de cierre, es una llamada: se
quita, porque si no `palabra12` llega al RSVP como una palabra y estropea el anclaje. También los dígitos
volados de Unicode pegados a una palabra. Lo que va pegado a una cifra (`10⁶`) o es el `²` o `³` de una
unidad de una o dos letras (`m²`, `km³`) es un **exponente**: se queda, y si llega como trozo elevado de
cifras normales se reescribe con volados de Unicode, porque este limpiador es el último que ve la
geometría y, pegado, «10» y «11» darían «1011», un número que no está en el texto. La contrapartida: una
llamada 2 o 3 detrás de «de» o «la» se queda. Sin geometría solo se quitan los volados de Unicode.

**Bibliografía.** Solo actúa bajo un título de los de §3.7 y si las líneas de cuerpo de la sección tienen
densidad de referencias: al menos 0,04 **años** (1500–2099) y 0,3 signos de **puntuación** por palabra.
Una referencia de 8 a 15 palabras lleva un año (0,07 a 0,12) y la prosa de historia, con muchas fechas, no
pasa de 0,02; una referencia en APA no baja de 0,57 signos por palabra ni con un título largo, y una en
Chicago o MLA baja a 0,33–0,45. La prosa narrativa queda entre 0,1 y 0,2, pero la de diálogo, con rayas,
incisos y comillas, se acerca a 0,4: el umbral de puntuación solo descarta la prosa corriente, y lo que
separa una bibliografía de un diálogo es la densidad de años. Sin título no se marca nada, por densa que
sea una página: una cronología o una tabla de datos no son bibliografía.

La sección llega hasta el siguiente título de su nivel o superior, o hasta el final; las notas al pie de
dentro siguen siendo notas. Las entradas se separan por la **sangría** —francesa o de primera línea, la
que diga la primera línea de la sección—, por las uniones del extractor o, si no, porque la línea anterior
acaba en punto y la siguiente empieza en mayúscula. La sangría se mide contra el margen de su página y de
su columna: las líneas se agrupan por página y por saltos de x mayores que un cuarto del ancho, y el
margen es la x más pequeña que comparten dos líneas o más, así que una línea que sobresale no lo mueve.

El título y las entradas pasan a `BIBLIOGRAPHY`: se detecta y **se ofrece excluirla** (doc. 10 §64b).
Devuelve un `RemovedSpan` por el título y otro por cada entrada.

---

## 4. Importar y revisar

La importación es una sola pantalla con seis pasos: **elegir** el fichero (el selector del sistema, con
los cinco tipos de §2.4), **abrir**lo, pedir la **contraseña** si hace falta, elegir las **páginas** si
es un PDF de más de una, **extraer** con su progreso, y **revisar**. Cualquier paso puede acabar en un
fallo con su mensaje y dos salidas, elegir otro fichero o volver atrás: escaneado, formato no admitido,
documento sin texto o ilegible y, desde la fase 11, un EPUB con DRM, que tiene su propio mensaje. El paso
de extraer tiene dos fases con dos barras distintas, una determinada —por páginas en un PDF («%d de %d
páginas») y, desde la fase 11, por **partes** en todo lo demás («12 de 27 partes»: una por documento del
spine en un EPUB, y una sola en un TXT o un Markdown)— y una indeterminada mientras se limpia y se mide, porque son dos trabajos de
duración muy distinta y el usuario merece saber en cuál está. Un EPUB no tiene selector de páginas ni dice
de qué página salió lo quitado. Al PDF escaneado se le propone, desde que el EPUB entró, buscar el libro en
EPUB sin DRM o en texto.

La **contraseña** se pide en un diálogo con el campo oculto, que no se cierra tocando fuera: «Este PDF
pide contraseña. Solo sirve para abrirlo ahora: no se guarda en ningún sitio». Y así es: vive en el campo
mientras se escribe y en el modelo de la pantalla mientras hace falta para abrir y extraer, nunca en el
estado de la interfaz, y se olvida al salir. Cada intento vacía el campo; al fallar se dice «Contraseña
incorrecta».

### 4.1 La pantalla de revisión

Obligatoria antes de empezar a leer. Es lo que separa esta app de un extractor cualquiera.

```
┌─────────────────────────────────────────────────────┐
│  Revisar texto                        [Empezar →]   │
├─────────────────────────────────────────────────────┤
│  1.847 palabras · 14 párrafos · 4 trozos · 3 cap.   │
│  Género propuesto: Divulgación                      │
│  Dificultad ▓▓▓▓▓▓░░░░ 0,58  ·  INFLESZ 52          │
│  (algo difícil)  ·  Calidad de la extracción: 0,91  │
├─────────────────────────────────────────────────────┤
│  Título  [La memoria de trabajo             ]       │
│  Autor   [Irene Salvatierra                 ]       │
│  Género  [Divulgación (propuesto)          ▾]       │
├─────────────────────────────────────────────────────┤
│  Limpiezas aplicadas                                │
│  ✓ Encabezados y pies repetidos  12 eliminados [Ver]│
│  ✓ Números de página             18 eliminados [Ver]│
│  ✓ Palabras cortadas             23 unidas     [Ver]│
│  ⚠ 3 uniones dudosas                      [Revisar] │
│  ✓ Párrafos                      41 saltos unidos   │
│  ✓ Notas al pie                  7 separadas   [Ver]│
│  ○ Bibliografía                  no detectada       │
├─────────────────────────────────────────────────────┤
│  El cerebro humano puede procesar información       │
│  visual con enorme rapidez cuando la atención       │
│  está correctamente dirigida. La concentración··    │
│                                        ↑ unida      │
│  [editar texto]                                     │
└─────────────────────────────────────────────────────┘
```

- **Una fila por limpiador**, las nueve, en el orden de la cadena (§1.3), con su interruptor, su cifra
  (`affected`) y `[Ver]` hacia la hoja de lo que quitó, tachado y en gris con el número de su página: no
  desaparece sin más. Cuando la cifra es 0 la fila dice «sin cambios» —«no detectada» en la
  bibliografía—, y cuando el interruptor está apagado, «apagado». La hoja de las notas, de los títulos y
  de la bibliografía explica además qué pasa con lo apartado: las notas se consultan y no se leen en la
  sesión, los títulos dan nombre a los capítulos y no cuentan como palabras, y la bibliografía sale del
  texto que se lee salvo que se apague su limpiador.
- **Sin «velocidad sugerida» hasta la fase 5.** La versión anterior de este documento la ponía junto a la
  dificultad. Sin comprensión medida sería un número inventado y contradiría P1 (doc. 00): la app no dice
  a qué velocidad leer hasta que el adaptativo tenga datos de este usuario.
- La cabecera da palabras, párrafos, trozos y capítulos, el género que propone la heurística, escrito
  («Género propuesto: Divulgación») y no en un selector —el que sirve para cambiarlo está debajo, en el
  bloque de título y autor—, la dificultad 0..1 con su cifra y el INFLESZ con la etiqueta de su tramo de
  doc. 04 §5.1 (menos de 40, muy difícil; 40–55, algo difícil; 55–65, normal; 65–80, bastante fácil; más
  de 80, muy fácil). La etiqueta se decide sobre la **cifra redondeada que se enseña**, para que nunca se
  lea «55 (algo difícil)»; los extremos van al tramo de arriba salvo el 80, que por el «> 80» se queda en
  bastante fácil.
- **Título, autor y género** se pueden corregir antes de guardar. El título es obligatorio («Ponle un
  título»): con el del PDF en blanco se propone la primera línea del cuerpo, pero un libro sin título en
  la biblioteca no se vuelve a encontrar. El género es el que propone la heurística (§6), marcado
  «(propuesto)» y con su línea de explicación: si el usuario no lo toca se guarda como `HEURISTIC`; si
  elige uno, aunque sea el mismo, como `USER` (doc. 10 §71b).
- **Calidad**: la puntuación de §7 se enseña **siempre**, con dos decimales, y además, cuando baja del
  umbral, un aviso destacado con el texto de §7. La cifra sola no alarma y deja ver la diferencia entre
  0,95 y 0,82; el aviso es el que dice qué significa. Se mide sobre el texto que se va a leer, también si
  está editado a mano.
- La **dificultad** va como barra con su cifra y sin etiqueta de palabras: es una escala sin calibrar.
  Quien usa TalkBack oye «Dificultad 0,58 sobre 1», porque una barra sola no dice nada.
- Las **uniones dudosas** van resaltadas con un punto y se confirman en bloque desde `[revisar]`, en una
  hoja de antes → después. «Confirmar todas» une todas las de la hoja, sea cual sea su interruptor
  individual; «Aplicar lo marcado» respeta los interruptores. En los dos casos las decisiones, unir o no
  unir, se guardan por la clave del cambio, así que una unión rechazada queda rechazada y no se vuelve a
  proponer (doc. 10 §62b).
- La **vista previa** enseña los primeros párrafos hasta 160 palabras u 8 bloques, y el tope de bloques
  cuenta también los títulos. Hace falta porque el índice de un libro son cien renglones cortos que §3.7
  marca como títulos, todos antes del primer párrafo: sin el tope, la vista previa sería el índice entero.
  Cuando el tope se llena de títulos no se enseña ningún párrafo, y por eso el aviso de que el texto se ha
  quedado sin palabras depende del recuento de palabras y no de que la vista previa traiga párrafos: con
  palabras no se dice que no las haya (P1).
- Hay un **editor de texto plano** a pantalla completa para arreglos finales a mano, sobre el formato
  `EditableText` de §1.4: un párrafo por línea y los títulos en su propia línea empezando por `#`, con una
  línea de ayuda que lo explica dentro del editor. El borrador vive en el propio editor y solo vuelve al
  modelo al guardar; hay «Volver al texto limpio» para deshacerlo. Es también la vía de la **selección
  libre** (§5): se borra lo que no se quiera leer. El editor no conoce la cursiva: desde la fase 11, al
  volver de él los estilos se recolocan por párrafos (§1.4), y la revisión dice cuántas marcas de formato
  se perdieron, en dos avisos con su causa —las de los párrafos editados y las que no se pudieron
  recolocar—. Volver al texto limpio las devuelve.
- **Empezar** está disponible solo si hay título y queda algo que guardar (palabras > 0), y no mientras
  se recalcula o se guarda: con el editor vaciado, o con un documento cuyo cuerpo entero acabe siendo
  título, nota o bibliografía, el botón queda deshabilitado en lugar de fallar al aceptar. Al guardar, si
  el contenido ya estaba en la biblioteca se dice («Ya estaba en tu biblioteca», «Ha vuelto a tu
  biblioteca») y se abre la **ficha del texto**, que sustituye a la pantalla de importar: atrás desde ella
  vuelve a donde se empezó a importar, el inicio o la biblioteca (doc. 09 G902, 22-10-2026). Desde la ficha
  se elige leer en páginas o en RSVP de corrido, y nada se abre ni mueve el marcador sin tocar un botón. De
  la fase 9 al 22-10-2026 se abría el lector de corrido (doc. 07 §2.8), con el trozo y la palabra que
  eligiera el marcador del libro (§5.3), y antes de la fase 9, el primer trozo suelto, con su resumen y sus
  preguntas al acabarlo; el recorrido del criterio de la fase 9 —importar un PDF y leerlo sin decidir a mano
  cuánto (doc. 08 §8)— sigue a un toque de la ficha. **Lo mismo al pegar un texto** (§2.4): la ficha
  sustituye a la pantalla de pegar, y atrás vuelve a donde se empezó. **Guardar va entero** desde la fase 11: la fila, los estilos y la portada se
  escriben aunque se salga de la pantalla en ese momento, y si los estilos o la portada fallan, el texto
  queda guardado igual y un aviso lo dice —«no se pudo guardar todo lo que lo acompaña (el formato o la
  portada)»—; importar otra vez el mismo fichero lo vuelve a intentar (doc. 03 §2.1). Una portada que no se
  deja leer no cuenta como fallo: el libro se queda sin portada.

**Volver a evaluar.** Encender o apagar un limpiador, o aplicar uniones, vuelve a componer el texto desde
el documento extraído y a evaluar la revisión entera fuera del hilo principal, cancelando la evaluación
anterior: en un libro tarda y solo vale la última. Los interruptores se mueven al tocarlos, sin esperar al
resultado, y si la evaluación falla vuelven a lo que dice la última instantánea buena, con su aviso. Si
hay texto editado a mano, recomponer lo descartaría: antes se pregunta, y el usuario puede cancelar el
cambio o descartar la edición. Editar a mano no vuelve a limpiar: la cadena se reutiliza y solo se
recompone y se vuelve a medir.

La evaluación corre **de una en una** en toda la app. Es CPU pura, así que cancelar su corrutina descarta
el resultado pero no para el cálculo: con un dispatcher de varios hilos, apagar cuatro limpiadores seguidos
en un libro dejaría cuatro cadenas completas corriendo para quedarse con una, con el pico de memoria
multiplicado por cuatro. Aun así es cancelable en sus fronteras (tras la cadena, tras componer, tras medir
y segmento a segmento al trocear); la etapa que no se interrumpe es la cadena de limpiadores.

**El editor de un libro entero, resuelto con un tope** (auditoría del 02-10-2026). El editor abría el
texto completo en un solo campo. Con el capítulo de un libro (unos 50 KB) ya se notaba la maquetación, y
con un libro de 300 páginas (unos 600 KB) la pantalla se quedaba colgada al abrirlo, porque el campo de
texto maqueta todo el contenido y no solo lo visible. De las dos salidas que esta sección dejaba
abiertas se tomó la segunda, en su forma mínima: un tope de **60.000 caracteres** (🟦 conjetura de la
app, sin medir con un PDF real; son aproximadamente un capítulo largo, el tamaño en el que esta sección
ya decía que «se nota»). Por encima del tope el editor **no abre nada** —se comprueba antes de abrirlo—,
el botón sale **desactivado** y debajo se dice por qué, con el número de caracteres formateado según el
idioma: el texto es demasiado largo para editarlo aquí, y la salida es editarlo fuera antes de
importarlo o, si es un PDF, elegir menos páginas (un TXT no tiene páginas que elegir). La otra salida
—editar por capítulo o por trozo, la unidad que ya se usa para leer— sigue sin elegirse, y el tope se
retira quitando la constante. Conviene medirlo con el PDF real del criterio de aceptación antes de dar
la pantalla por buena.

---

## 5. Selección de alcance

Como pide el punto 17 del encargo:

| Selección | Cómo |
|---|---|
| Todo el documento | Por defecto |
| Páginas concretas | Campo de rangos (`12-18, 25, 40-`) y miniaturas de `PdfRenderer`, dos vistas de la misma selección |
| Un capítulo | Lista de capítulos detectados, en la ficha del texto: en PDF salen de los títulos de §3.7 (en EPUB vendrían del índice, si algún día entra: §2.2) |
| Una selección libre | El editor de la pantalla de revisión (§4): se borra lo que no se vaya a leer |
| Trozo de entrenamiento | La app propone cortes de 400–600 palabras (unos 90 s a 400 WPM) en frontera de párrafo — es la unidad natural de un bloque de lectura |

Ese último punto es más importante de lo que parece: una sesión de entrenamiento no se hace con un libro
entero, se hace con trozos de tamaño comparable. La comparabilidad entre bloques es lo que permite
comparar sesiones.

### 5.1 El selector de páginas

Los números van **desde 1**, como los ve el usuario en su lector de PDF; los índices que salen, desde 0.
`40-` llega hasta la última y `-5` empieza en la primera; un guion solo no es nada. Separan la coma y el
punto y coma, los espacios alrededor dan igual y un elemento vacío («12, , 25», o la coma final mientras
se escribe) se ignora. Además del guion vale la semirraya que escribe la forma canónica —y que el teclado
del móvil pone a veces por su cuenta—, la raya y el signo menos. Los rangos que se solapan se unen
(`1-5, 3-7` son las páginas 1 a 7). La forma canónica es `12–18, 25, 40–52`, y volver a leerla da la
misma selección. El error se da al primer elemento que falla y lo nombra tal como se escribió, para que la
pantalla lo señale: no es un número ni un rango, va hacia atrás, la página no existe, o las páginas se
cuentan desde 1.

**Las miniaturas y el campo son dos vistas de una misma selección.** Lo escrito se valida al teclear, y
mientras no vale las miniaturas siguen enseñando lo último que valía. Tocar una miniatura marca o desmarca
esa página sobre lo que se ve y reescribe el campo con la forma canónica, así que nunca se contradicen.
Se dibujan con el `PdfRenderer` del sistema a 160 px de ancho, de una en una —no admite dos páginas
abiertas a la vez—, solo al aparecer en la rejilla, y se guardan las 40 últimas.

**Las miniaturas son un extra y pueden no estar.** Un PDF cifrado no se deja dibujar (`PdfRenderer` no
admite contraseña hasta la API 35 y `minSdk` es 26), y el caso más común es el PDF de Drive, Dropbox o
OneDrive que no está descargado: el proveedor lo sirve por una tubería y `PdfRenderer` solo lee
descriptores sobre los que puede buscar. Entonces se dice y basta el campo de texto; ningún fallo del
proveedor llega a la pantalla como error.

**Con un rango con huecos**, cada página conserva su número del original, y §3.3 mide con esos números la
secuencia de los folios. El extractor entrega **todas** las páginas del rango, también las que no tienen
texto, para que una lámina en medio de un capítulo no parezca un hueco; las de fuera del rango no llegan
al modelo, así que nada marca el salto y los limpiadores leen las dos páginas de sus bordes como
seguidas (§3.4, límite conocido).

**El PDF escaneado se juzga antes del selector.** El veredicto se calcula sobre tres páginas de muestra
del documento **entero** —las que caen en el 25, el 50 y el 75 %— y no sobre el rango elegido: la pantalla
lo pide justo después de abrir, y ese veredicto extrae solo esas tres páginas. Un escaneado de 300 páginas
se descarta en lo que tarda extraer tres. Se da por escaneado si **todas** las muestras tienen menos de 50
caracteres visibles. No se miran las primeras páginas a propósito: la cubierta de un libro es una imagen,
la portadilla lleva solo el título y detrás suele haber una página en blanco, y un libro digital normal no
llega a 50 caracteres en ninguna de las tres. Con tantas páginas como muestras o menos se juzga con lo ya
extraído, y si el rango dejó las muestras fuera se piden aparte. Sin geometría (TXT, Markdown) no se
afirma nada. Un documento sin ninguna línea de cuerpo con letras se rechaza como vacío.

**Pero el veredicto de las muestras ya no rechaza un rango elegido** (auditoría del 02-10-2026). El
corte temprano —descartar el documento con solo las tres muestras extraídas— vale únicamente cuando no
se eligió rango. Con un rango, el rango se extrae y se da por escaneado solo si **además** ninguna de
sus líneas de cuerpo tiene una letra; si tiene texto, pasa a la revisión como cualquier otro. El caso
es el **PDF mixto**: texto digital en las páginas 1-8 y un anexo escaneado en 9-48. Las tres muestras
caen en el anexo, así que el veredicto del documento entero se imponía al rango y ese documento **no se
podía importar de ninguna forma**, ni eligiendo las páginas con texto, que es justo lo que esta decisión
no contemplaba. El falso positivo de «1-3» que el juicio sobre el documento entero evita no vuelve,
porque en un libro digital las muestras no salen escaneadas. Lo que cuesta, dicho en voz alta: un
escaneado entero con un rango elegido se extrae antes de poder decirlo, y se acepta. Y la salida que el
caso mixto necesita está en la pantalla: un fallo por escaneado de un PDF de varias páginas ofrece
volver al selector («Elegir páginas con texto»), con una frase que habla de las páginas que se miraron y
no del documento entero, porque lo que se miró fueron tres páginas de muestra.

### 5.2 Capítulos y trozos

`SegmentPlanner` convierte el texto compuesto en los segmentos que se guardan (doc. 03 §2.1): los
capítulos (`CHAPTER`) y los trozos de entrenamiento (`CHUNK`), que se solapan y se numeran por separado.

**Capítulos.** Cada título del **nivel más alto presente** abre un capítulo. Tres precisiones, para que
los trozos cubran el cuerpo sin huecos:

1. «sin cuerpo entre dos títulos seguidos» significa **sin palabras**, así que dos títulos separados solo
   por un adorno (`* * *`) se unen en un capítulo con las etiquetas juntadas por « · »;
2. lo que haya antes del primer título, si no tiene palabras, no es capítulo: sus caracteres pasan al
   principio del primero. Si tiene palabras —un prólogo, una dedicatoria— es un capítulo **sin etiqueta**;
3. un título al final sin palabras detrás no abre capítulo: lo que haya desde él pasa al anterior.

Un capítulo sin palabras no se guarda, y un texto con títulos pero sin ninguna palabra no tiene capítulos
ni trozos. La etiqueta está vacía en el capítulo anterior al primer título y en un texto sin títulos.

**Trozos.** Se cortan dentro de cada capítulo y nunca lo cruzan: su título es la etiqueta de sus trozos
(doc. 10 §65b). El corte va en **fin de párrafo**; un párrafo de más del máximo se puede partir además en
**fin de frase**, y una frase más larga que el máximo queda entera, porque cortarla dejaría una frase a
medias al principio de la sesión siguiente.

No se corta a ciegas cada 600 palabras: con párrafos de 100, una sección de 1.250 daría 600 + 600 + 50 y
el resto no tendría arreglo. Se busca, por programación dinámica sobre los cortes posibles, la partición
que minimiza, por este orden:

1. las palabras que quedan fuera de `[mínimo, máximo]`, sumadas trozo a trozo;
2. los trozos fuera del rango;
3. los cortes dentro de un párrafo;
4. la distancia al centro del rango, al cuadrado: trozos parecidos entre sí.

De ahí salen las reglas y sus únicas excepciones. Si existe una partición con todos los trozos dentro del
rango, se encuentra (1.250 palabras en párrafos de 100 dan 400 + 400 + 450). Una sección de menos del
mínimo es un solo trozo. Ningún trozo baja de la mitad del mínimo salvo que la sección entera lo haga: un
resto así se suma al trozo de al lado, que es el anterior cuando el resto es el final. Un trozo pasa del
máximo solo por una frase más larga que el máximo, o cuando ninguna partición cabe en el rango (650
palabras dan un trozo de 650; párrafos de 150, 600 y 150 dan uno de 900).

El **punto de corte** es el principio de lo que sigue: tras el salto de párrafo, o tras los signos de
cierre de la frase y el espacio. El salto y el espacio quedan al final del trozo anterior, y los signos de
apertura (`¿`, `«`, la raya) con su palabra al principio del siguiente, así que cada trozo, tokenizado
aparte, presenta las mismas palabras con los mismos signos que dentro del texto.

Cada segmento lleva sus propias medidas —palabras, sílabas y dificultad, con el léxico en uso— y su
`contentHash`, el SHA-256 del texto recortado de su rango, que es exactamente lo que el lector presenta.
El tamaño del trozo sale de los ajustes (doc. 03 §3): 400 y 600 por defecto, con el mínimo entre 100 y
2.000 y el máximo entre mínimo + 100 y 4.000. No va al snapshot de la sesión, porque no cambia la
presentación y cada segmento guarda ya sus palabras.

Los textos de la fase 1, guardados sin trocear, se trocean al abrirlos desde su ficha o desde el lector,
si ninguna sesión leyó todavía un trozo.

### 5.3 Leer por trozos

Cada lectura es un trozo, con su `segmentId` (doc. 10 §68d, §69b). Antes de empezar, sobre la cuenta atrás,
una línea dice qué se va a leer: «Capítulo 3 · trozo 2 de 5», o «Trozo 2 de 12» si el texto no tiene
títulos. Solo en la primera cuenta atrás de cada lectura (doc. 07 §2.1). Leyendo de corrido (fase 9) esa
línea dice en cambio dónde va la lectura en el libro —capítulo, página y porcentaje—, porque el trozo deja
de ser la unidad que importa a quien lee (doc. 07 §2.8).

**Leer de corrido no cambia la unidad** (fase 9). Sigue habiendo **una sesión por trozo**: encadenar es
cerrar la del trozo y abrir la del siguiente dentro del mismo lector, sin resumen y sin preguntas. La sesión
es la unidad de medida y el trozo la del libro (doc. 03 §2.3); meter varios trozos en una sesión rompería su
`segmentId` y su `completed`. Lo que añade la fase es cómo se sabe por dónde seguir —el **marcador**, abajo— y
cuándo queda leído un trozo que se terminó otro día.

**Desde la v7, la unidad del progreso es el paso, no la sesión** (fase 6, doc. 03 §2.1 y §2.4). Una sesión
completa lee cuatro o cinco trozos, de textos distintos, en pasos distintos, y **su fila no nombra ninguno**:
`session.textId` y `session.segmentId` van nulos en toda sesión con plan. Así que todo lo de aquí abajo se lee
de `session_step` —los pasos que leen un trozo y llegaron a empezar—, no de las filas de sesión: el trozo por
el que seguir, los trozos ya leídos y la última lectura. En una lectura de un texto el paso 0 es espejo de la
sesión, así que para ellas sale exactamente lo que salía; la regla, entera, sigue viviendo en
`ReadingSuggestion` (`:domain`).

**Seguir o repetir** (doc. 10 §70d). *Seguir* sale del avance del libro, no de la última lectura: es el
trozo de la última lectura si quedó a medias **y ese trozo sigue sin leer** (la precisión de la fase 9, más
abajo); si no, el siguiente **sin leer** tras el último leído, y si detrás no queda ninguno sin leer, el
primero sin leer desde el principio; sin ninguna lectura con trozo, el primero; nada, si el texto está
terminado. «Sin leer» en lugar de «el siguiente» es lo que pide *repetir*: quien relee el trozo de ayer deja
esa relectura como última lectura completada, y proponerle el siguiente a ella lo mandaría a un trozo ya
leído. *Repetir* es el trozo de la última lectura que dejó leído el suyo. Una sesión de la fase
1, sin trozo, cuenta como si no hubiera última lectura. Para decidir por dónde seguir cuentan las lecturas
de una sesión de un texto y también las de una sesión con plan: leer un trozo en el paso 3 de una completa
avanza el libro igual.

**Qué es un trozo leído, desde la v11** (fase 9). Lo vio entero una lectura de una vez (`completed`) **o** lo
terminó una **continuación** (`continuedToEnd`, doc. 03 §2.3). Una continuación es una sesión que empieza en
la palabra N > 0 de su trozo, siguiendo otra lectura: la de «Seguir leyendo» otro día, la de un ajuste que
reabre la sesión en la misma palabra (G12) o la de un cambio de refresco (G18). Hereda como vistas las
palabras 0..N−1 sin contarlas, así que puede llegar al final del trozo, pero **nunca es completa**:
`completed` sigue significando «vio el trozo entero en esta sesión», y las dos se excluyen. Una continuación
queda fuera del análisis y no puede medir comprensión inmediata, que preguntaría por palabras leídas otro
día. Sin `continuedToEnd`, cada tanda de corrido que se para a mitad de un trozo dejaría ese trozo sin leer
para siempre, y los planes de la sesión completa lo leerían como si fuera virgen (doc. 07 §7.1). Todo lo que
cuenta trozos leídos —seguir o repetir, el progreso de la biblioteca, la cola de los planes, la cola del
modelo del PC (doc. 06 §4.3)— lee `completed OR continuedToEnd`; las filas anteriores a la v11 tienen
`continuedToEnd = 0`, que es el hecho de la v10, cuya regla no dejaba que una continuación terminara un
trozo.

**Una relectura a medias no mueve el marcador** (fase 9, precisión de doc. 10 §70d). Releer a medias un trozo
que **ya estaba leído** no es «dónde te quedaste» en el libro: si esa relectura es la última lectura,
*seguir* no la propone y se va al primer trozo sin leer tras el último leído, como si la relectura no
estuviera. Una lectura a medias de un trozo **sin leer** sí sigue siendo *seguir*. Hasta la fase 9 la
relectura a medias ganaba, y el lector de corrido y los planes la habrían vuelto a leer; doc. 07 §7.1 ya
decía que ningún paso relee. Con esto *seguir* **nunca propone un trozo leído**. La regla entera sigue en
`ReadingSuggestion` (`:domain`).

**El marcador** (fase 9) es por dónde sigue la lectura del libro: un **trozo** —el de *seguir*— y una
**palabra** dentro de él, la primera sin leer. No es una columna: la palabra sale de lo que ya se guarda, el
`endWordIndex` del fragmento más reciente de cualquier paso que leyó ese trozo (`lastWordReadIn`), más uno,
acotado a la última palabra del trozo; sin fragmentos, la 0. Así hay una sola fuente de verdad, que viaja en
la copia de seguridad con las sesiones. Lo leen el inicio, la ficha y el lector de corrido, los tres con
`ObserveBookProgress`, para decir lo mismo.

Como el trozo del marcador es el de *seguir*, **leer otro trozo del mismo libro por otro camino lo mueve**:
abrir uno a medias desde la lista de la ficha, o que un paso de un entrenamiento lea uno. Por eso el diálogo
de parar de corrido promete volver a la palabra «mientras no leas otro trozo de este libro» fuera de la
lectura de corrido (doc. 07 §2.8), y no sin condiciones.

**El trozo siguiente de corrido** lo decide `TextOverview.nextToReadAfter`: el primero **sin leer detrás**
del que se acaba de cerrar, en el orden del texto, preguntado con la sesión ya guardada para que ese trozo
cuente ya como leído. Si detrás no queda ninguno, es el final del libro **aunque queden trozos sin leer
antes**: de corrido no se vuelve al principio, y el resumen de la tanda dice cuántos faltan en lugar de
«Terminado» (doc. 07 §7.4). El trozo siguiente empieza en su propia palabra del marcador si alguien lo dejó a
medias —abierto desde la lista, o una tanda anterior parada en él—; empezarlo en la 0 haría releer lo leído
y retroceder su marcador.

Al terminar un trozo leído trozo a trozo, el resumen ofrece **Siguiente trozo** —el que propone la ficha,
salvo que sea el que se acaba de leer— y **Repetir este trozo**, cada uno en una sesión nueva. De corrido no
hay resumen de trozo: el siguiente empieza solo (doc. 07 §2.8). El título del resumen dice
«Trozo terminado», no «Texto terminado». Cuál es el siguiente se consulta **después** de pintar el
resumen, para que lo leído no espere a una consulta; el botón ocupa su sitio desde el principio, vacío e
invisible mientras no se sepa, para no empujar hacia abajo a los otros con el dedo ya en camino.

«Siguiente trozo» abre otro material y sale por la navegación, que tiene que crear una entrada nueva del
lector, porque su ViewModel solo arranca una vez. «Repetir este trozo» no navega: el propio lector vuelve
a preparar el mismo material y abre una sesión nueva. El trozo elegido al abrir el lector no se vuelve a
elegir mientras dure esa pantalla, ni siquiera cuando lo elegido fue el texto entero (un texto de la fase
1, sin trocear): volver a elegirlo trocearía el texto y la palabra guardada para retomar no existiría en
el trozo nuevo (hueco G12).

### 5.4 El mapa de páginas (fase 9)

Dónde empieza cada página del PDF original en el cuerpo que se lee. Es lo que deja al lector de corrido, a
la ficha y al inicio decir «La memoria · página 132 de 300 · 44 %» (doc. 07 §2.8).

**Solo de un PDF, y solo al importarlo.** El original no se guarda (doc. 10 §28a), y lo único que queda de
él cuando se guarda el texto es el documento limpio de la revisión (`PipelineResult.cleaned`), cuyas
páginas conservan su índice del original: el mapa se calcula entonces o no se calcula nunca. Todos los PDF
traen geometría (§2.1), y el cálculo la exige; TXT, Markdown y lo pegado no tienen páginas. Se guarda en
`text.pageMap` (doc. 03 §2.1), con cuatro formas:

| `pageMap` | Qué es |
|---|---|
| `null` | Un texto sin páginas: pegado, compartido, TXT, Markdown o curado |
| `UNKNOWN` | Un PDF importado antes de la v11, cuando el mapa no se calculaba. Lo escriben la migración 10 → 11 y la subida de un volcado de la v10 (doc. 03 §4 y §5); no se deduce nada más |
| `pm1:` | Un PDF en el que no se localizó ninguna página |
| `pm1:p,w;p,w…` | Página del original (desde 0) y primera palabra del cuerpo por la que empieza |

**Volver a importar un PDF viejo no rellena el mapa**: si el contenido ya estaba, el texto que había no se
toca (`TextImports.reimported`), y se queda en `UNKNOWN`. Quedó fuera de la fase por decisión del usuario.

**Cómo se alinea** (`PageAligner`, en `:engine:ingest`, Kotlin puro). No se pueden contar caracteres: el
cuerpo final no es la concatenación de las páginas —los limpiadores unen palabras y renglones, la
composición aparta títulos y notas, y el usuario puede haber editado el texto en la revisión—. Se buscan
**anclas**:

- **El ancla de una página** son sus primeras **40 letras o cifras** de las líneas de cuerpo
  (`LineRole.BODY`), en minúscula y sin nada más. Se busca en el cuerpo reducido igual, con el offset de
  cada letra guardado para volver al cuerpo. Así no cuentan ni los guiones unidos, ni los saltos, ni la
  puntuación, ni los espacios. No hay normalización propia: el cuerpo y las líneas ya pasaron por §3.1.
- **En el orden del documento y dentro de una ventana**: desde el final del ancla anterior, y empezando
  como mucho a **4 veces** la distancia que predice el documento limpio. Esa distancia cuenta las letras de
  cuerpo de la última página localizada **y las de todas las que se saltaron desde entonces**, más las de la
  página que se busca: sin las saltadas, una página larga perdida en una zona editada dejaría fuera de la
  ventana a la siguiente, que sí está.
- **Una página con menos de 12 letras de cuerpo no entra**: el ancla de una lámina con su pie o de un «Fin»
  aparecería en cualquier sitio. Sus letras siguen contando para la ventana de la siguiente.
- **Una página localizada empieza al principio del token** donde cae su ancla: una palabra cortada entre
  dos páginas —«concen-» / «tración», unida por §3.4— lleva la página siguiente al comienzo de
  «concentración», que es donde el lector la ve empezar. Solo se registra detrás de la anterior registrada,
  en offset y en índice: dos páginas que caen en el mismo token se quedan con la primera.
- **De offsets a palabras** (`PageMap.of`): cada offset va a la primera palabra (`Token.isWord`) que empieza
  en él o después, así que un offset delante de un «¿» o de una raya va a la palabra que abre; si dos
  páginas caen en la misma palabra se queda la posterior, que es la que el lector ve empezar ahí, y un offset
  detrás de la última palabra no entra.

**Por palabra y no por carácter**, con el índice **global** de palabra del cuerpo entero. Así el lector, la
ficha y el inicio sitúan una palabra con los segmentos y sin cargar el cuerpo: la palabra global es la suma
de las palabras de los trozos anteriores más la palabra dentro del trozo. Vale porque `SegmentPlanner`
cuenta en cada trozo las mismas palabras que el tokenizador del lector cuando lo lee aparte y los trozos
cubren el cuerpo sin huecos, y lo vigila una propiedad de `SegmentPlannerTest`. Corre una vez, al guardar
el texto, y no por fotograma.

**Qué página se dice.** La del PDF original —su índice más uno— «de» `sourcePageCount`, que es el total del
PDF entero aunque se importara un rango. **No es la numeración impresa** del libro, que puede empezar en
romanos o saltarse las portadillas. Una palabra cae en la última página que empieza en ella o antes; antes
de la primera localizada no hay página. Una página que se pasara del total no se dice («página 301 de
300»): es mejor no decir página. Sin mapa, con `UNKNOWN`, con `pm1:` vacío o sin página para esa palabra, la
línea del lugar se queda con el capítulo y el porcentaje (doc. 07 §2.8).

**Límites**, dichos para que nadie los descubra:

- **Los tres números son conjeturas 🟦** (doc. 01 §2.16): las 40 letras del ancla —unas siete palabras,
  raras de repetir tal cual fuera de un estribillo—, el mínimo de 12 y la ventana de 4. No se calibraron
  contra ningún PDF real.
- **±1 página alrededor de lo editado.** Una página cuya ancla cae en lo que se borró o se cambió en el
  editor no entra, y sus palabras quedan en la anterior. Y al revés: un ancla tocada por la edición puede
  seguir apareciendo **por casualidad** —lo que queda detrás empieza con las mismas letras—, y esa página
  entra en otro sitio, más adelante y a veces ya dentro de la siguiente: las palabras de alrededor caen una
  página antes o después. En los dos casos el error es de una página y solo en las zonas editadas. Sin
  edición y sin un arranque de página que se repita dentro de la ventana, la alineación es exacta en toda
  página de 12 letras o más: lo comprueba una propiedad de `PageAlignerTest` sobre documentos generados, y
  otra, que la monotonía aguanta cualquier cuerpo.
- **El índice de palabra depende del tokenizador**: si cambiara cómo cuenta, las páginas de los PDF ya
  importados se moverían. El prefijo del formato, `pm1`, es lo que deja reconocerlos y rehacerlos.
- **Con un rango con huecos**, las páginas de fuera no están en el documento limpio y no se buscan: ninguna
  palabra se les atribuye.

---

## 6. Biblioteca y ficha del texto

La **biblioteca** y la **ficha de cada texto** son donde acaba lo importado. Nacieron en la fase 2 y **la
fase 11 las rehizo** (capa E, G614 y G638–G675), al estilo de un lector de libros: lo que sigue es lo que
deciden con los datos, y cómo se ven, con sus maquetas, es de doc. 07 —el lector en páginas, en su §2.9—.
La biblioteca sustituye al inicio de la fase 1, que hacía de biblioteca (doc. 07 §8).

**La biblioteca** (G614, G641–G648):

- **Cuatro pestañas**: Libros · Autores · Series · Corpus. **Libros** son los textos propios; los
  **curados** van a **Corpus**, por género y título, con su estado: sin leer, empezado, o leído, con la
  comprensión de **su primera lectura** si fue ella la que dejó el trozo leído y, si no, «sin medir». No se
  abren en páginas. Un reservado lo dice («Para la línea base», «Para la transferencia» o «Reservado»)
  (G647). En el móvil es una lista y en la tableta una rejilla con la ficha al lado (doc. 02 §7.9, G659).
- **Tres estantes**, y cada libro en uno solo (G641): **Leídos**, con todos sus trozos leídos; **Leyendo**,
  sin terminar y con alguna lectura empezada —también en páginas— o leído entero antes de tener trozos; y
  **Por leer**, el resto. Salen de datos que ya existían, sin columna nueva. En el móvil son tres chips con
  su cuenta, y por defecto «Leyendo» si hay alguno; en la tableta, cuatro sin cuenta, con «Todos» por
  defecto; mientras se busca, todos (G642). Sustituyen al filtro «sin terminar», que desaparece.
- **Búsqueda por título y autor** (doc. 10 §72a), sin mayúsculas ni tildes: se normaliza a NFD y se quitan
  las marcas, así que «espana» encuentra «España». Con varias palabras, todas tienen que aparecer, en
  cualquier orden. La consulta se retrasa 150 ms mientras se escribe, y «Ningún libro coincide» se decide
  con lo que sacó la lista, no con lo que se escribió. La búsqueda en el texto completo con una tabla
  virtual de SQLite queda para cuando haya más de treinta textos.
- **Filtros** por género (varios a la vez) y por un tramo de dificultad, en la hoja «Filtrar». Los tramos
  cortan en 0,35 y 0,6, los mismos que las etiquetas de `:core:ui`, para que el filtro y la etiqueta de un
  texto no se contradigan.
- **Orden**: la última lectura o, si no hay, la fecha de importación, la más reciente primero, y a
  igualdad, por título. No hay control de ordenación.
- **Lo que dice cada fila** (G643, G644), con la misma fuente y la misma regla que la ficha y el inicio
  (`ObserveBookProgress`), para que las tres digan lo mismo. Con trozos leídos detrás del marcador, «N de M
  trozos», sin barra: un porcentaje sería la posición del marcador y no lo leído (P1). Si no, «Cap. N de M»
  —un ordinal entre los capítulos con título, no la etiqueta—, o el porcentaje si no hay capítulos con
  título; «Por leer»; y en «Leídos», «Última lectura en sept.». Leyendo, además, cuándo: «Hoy», «Ayer»,
  «Hace 4 días» o la fecha. La barra de la portada es el porcentaje de la ficha, y solo sale leyendo y sin
  trozos leídos detrás. **La lista ya no enseña la dificultad** ni, fuera de ese caso, «N de M trozos»
  (G645): la dificultad sigue en el filtro y en la ficha. «Sin serie» sale solo en un EPUB sin serie: un PDF
  o un texto pegado no tienen dónde decirla (doc. 03 §2.1).
- **Autores y series** (G646): un autor es la cadena entera normalizada, sin partir «A, B y C» —partir
  por las comas rompería «Alas, Leopoldo»—, nombrado con su grafía más frecuente; un libro sin autor no sale
  en «Autores». Una serie, igual, con sus libros por número —los que no lo tienen, al final— y luego por
  título.
- **La portada** (G640, G666): la real, la de un EPUB (doc. 03 §2.1), recortada a 2:3, o una generada con
  uno de ocho colores fijos, elegido por el título como antes —el mismo título da el mismo color en
  cualquier dispositivo—, el título en Literata negrita y, debajo, el autor corto. El texto de la portada
  es una imagen y no sigue la escala de letra del sistema. Las reales solo se buscan para un EPUB propio,
  fuera del hilo principal y una vez por `contentHash`.
- **La carpeta vigilada** avisa en «Libros» de lo nuevo que hay en ella (§2.4).
- **Deduplicación por `contentHash`**: reimportar el mismo documento no crea un duplicado, conserva las
  preguntas ya generadas (doc. 06) y repone el cuerpo, los estilos y la portada que falten (doc. 03 §2.1,
  §5.1). Si el texto estaba quitado de la biblioteca, vuelve a ella con sus trozos y sus sesiones.

**La ficha** (G652–G656, G663, G668–G670). La ficha de un texto propio con trozos lleva:

- **La cabecera**: la portada; el título; el autor y la serie, que llevan a su grupo de la biblioteca; el
  formato, las palabras y los capítulos; el género, que abre su selector, con su línea de «propuesto por la
  app» mientras lo sea, y la dificultad con su nota 🟦 (P2, G675); y el aviso de calidad de §7 si la
  puntuación es baja, con la cifra en porcentaje redondeado: «La extracción de este documento parece de
  baja calidad (61 %)». Debajo, la línea de progreso: el capítulo —o la página, en un PDF con mapa de páginas
  (§5.4)— y el porcentaje, «Terminado», o «9 de 10 trozos leídos» si hay trozos leídos detrás del marcador.
  Sin ninguna lectura, no sale.
- **Dos botones, en el marcador del libro** (§5.3): **«Seguir leyendo»** —«Empezar a leer» si nunca se
  empezó— abre las **páginas**, el lector cómodo, y **«Entrenar»**, el RSVP **de corrido** (doc. 07 §2.8).
  Ninguno nombra un trozo. Con el libro terminado queda «Leer en páginas», que abre en la página final; un
  texto sin trozos (fase 1) sigue con «Leer», que lo trocea y abre el primero.
- **Cuatro pestañas**: **Capítulos** · **Marcas** · **Preguntas** · **Medir**.
  - **Capítulos**: cada uno con «Leído» si lo están todos sus trozos, o «Estás aquí» si es el del marcador;
    lo anterior al primer título se llama «Antes del primer título», como en el índice del lector. Tocar
    uno abre las páginas en su comienzo: abrirlo no cambia dónde se sigue, y leer allí algo que no se había
    leído, sí. Al pie, el **tiempo leído en páginas** de ese texto —«Leído en páginas: 3 h 10 min»—, con la
    nota de que leer en páginas no es una medida; con cero no sale, porque cero no es «no se ha leído así»
    sino que no hay ninguna lectura en páginas cerrada. Nunca palabras ni WPM (regla 2).
  - **Marcas**: los marcadores y los subrayados del libro (doc. 03 §2.1), con la misma lista que la hoja
    del lector; tocar una abre las páginas en ella, y se puede quitar. La nota se edita en el lector.
  - **Preguntas**: la tarjeta **«Preguntas del libro»** de la fase 9 (doc. 07 §8.5), o por qué no la hay.
  - **Medir** (G669): propone el **primer trozo sin ninguna palabra leída** —ni en el RSVP ni en páginas—,
    desde el del marcador hacia delante y, si detrás no queda ninguno, desde el principio, con «Leer el
    trozo con preguntas»; y si el del marcador ya estaba empezado, lo dice («El trozo 3 ya lo empezaste:
    leído ahora no sería una primera lectura…»). El modo 1, el marcapasos y el modo 5 van sobre ese mismo
    trozo, y «Repetir el trozo N» sigue, con su nota. Debajo, las **lecturas** de ese texto, cada una con
    su comprensión o «sin medir»; las de páginas no salen.
- **En el menú ⋮**: cambiar el género, las **notas al pie** y la **bibliografía** apartadas al importar,
  cada una en su hoja —«Se apartaron al importar: se consultan aquí y no entran en la lectura ni en el
  recuento de palabras»—, y **Quitar de la biblioteca**, con su diálogo, que dice lo que va a pasar antes
  de que pase: «Sale de la biblioteca. Si tiene sesiones, su ficha se conserva para que el histórico pueda
  decir qué leíste; si no tiene ninguna, se borra entera con su texto». Después, la ficha se queda en un
  estado terminal con su mensaje y un botón para volver a la biblioteca. En los curados no aparece (doc. 03
  §2.1).
- **Se fue la lista de trozos** de la fase 2 (G652, G664): ya no se abre un trozo cualquiera; lo que se
  mide lo propone «Medir».

**Un curado no tiene pestañas** (G653): la cabecera, lo de «Medir» y sus lecturas, y se lee trozo a trozo,
porque su primera lectura gasta variantes que solo sirven como medida (doc. 06 §2.5); ni se abre en páginas
ni sale en la tarjeta de seguir del inicio (G658). **Un texto reservado no ofrece ninguna lectura** (G668):
la cabecera, una frase que dice para qué está reservado y sus lecturas, si las tiene. Leer un reservado de
la línea base una vez lo saca para siempre de esa medida.

**En ninguna de las dos pantallas aparece un WPM**: no hay comprensión medida que lo acompañe (doc. 00 P1).
El lugar en el libro es un lugar y no un resultado, y el cuestionario del libro se cuenta en aciertos, nunca
en porcentaje.

En la lista de **lecturas** de la ficha (doc. 07 §8), una continuación que llegó al final se enseña como
trozo terminado, aunque no sea `completed`; y cada trozo leído de corrido sale como una lectura más, «sin
medir», porque de corrido no hay preguntas.

**El género.** La heurística vive en `:domain` (`GenreHeuristic`, con sus umbrales en
`GenreHeuristicConfig`) y es 🟦 una **hipótesis de la app** (doc. 01 §2.11), no evidencia: se recalibra con los géneros
que el usuario corrija a mano. Reglas, en orden, contando por mil palabras y con un mínimo de apariciones
para no decidir con dos casos:

1. palabras del registro jurídico (una lista cerrada de formas del articulado y los tribunales:
   *artículo*, *ley*, *decreto*, *sentencia*, *jurisprudencia*…) ≥ 15 por mil, con 5 como mínimo →
   **jurídico**;
2. citas con año entre paréntesis (o *et al.*) ≥ 2 por mil, o años y cifras con unidad ≥ 10 por mil, con 3
   como mínimo → **científico** si las cifras con unidad llegan a 2 por mil, y **académico** si no;
3. al menos el 10 % de los párrafos empiezan por raya de diálogo y la frase media no pasa de 18 palabras →
   **narrativa sencilla** si el INFLESZ llega a 65, y **literatura** si no;
4. por defecto, **divulgación** si el INFLESZ llega a 55 y **ensayo** si no.

No propone nunca técnico, filosofía ni noticias: con estos indicadores no se distinguen bien de ensayo o
divulgación, así que esos los pone el usuario. Sin palabras propone divulgación. El género es **siempre
corregible**, y se guarda quién lo asignó (`genreAssignedBy`), porque un género puesto a mano vale más que
uno adivinado a la hora de agrupar resultados: mientras sea `HEURISTIC`, la ficha lo dice y ofrece
cambiarlo; elegir cualquiera, aunque sea el mismo, lo pasa a `USER`.

---

## 7. Fixtures y calidad de la extracción

Los fixtures de PDF están en `data/ingest-pdf/src/test/resources/fixtures/` y los de texto en
`data/ingest-text/src/test/resources/fixtures/`, cada uno con su resultado esperado; los de EPUB, abajo.

| Fixture | Qué pone a prueba |
|---|---|
| `libro-encabezado-repetido.pdf` | §3.2, §3.3 y §3.7: 8 páginas de 13 × 20 cm, encabezado alterno en cursiva con el folio en el margen exterior, título de capítulo mayor y en negrita. Los folios empiezan en 9, así que no coinciden con el índice de página |
| `academico-dos-columnas.pdf` | §3.6 y §3.7: 3 páginas A4, palabras colocadas una a una sin espacios como hace pdfTeX, título a todo el ancho y secciones numeradas en negrita |
| `justificado-con-guiones.pdf` | §3.4: 2 páginas A5 con `concen-`/`tración`, `teórico-`/`práctico` y `Castilla-`/`La Mancha` en la misma página, y una palabra partida entre las dos páginas (`ado-`/`lescencia`) |
| `notas-al-pie.pdf` | §3.8: 3 páginas, 7 llamadas voladas de 7 pt elevadas 4 pt, notas de 8,5 pt bajo un filete, una de varias líneas. Con su `.expected-notes.txt` |
| `escaneado.pdf` | 4 páginas de imagen, sin capa de texto |
| `protegido.pdf` | Contraseña de usuario `lectio` (§2.1) |
| `latin1.txt` | Codificación ISO-8859-1 (ñ, tildes, ü, ¿ ¡ « ») |
| `cp1252.txt` | Windows-1252 (comillas “ ”, raya, …, €) y CRLF |
| `utf8-bom.txt` | UTF-8 con BOM, CRLF y párrafo por sangría |
| `cortado-a-ancho-fijo.txt` | Párrafos de un TXT cortado a ancho fijo sin líneas en blanco, diálogo con raya y palabra partida |
| `ejemplo.md` | *Frontmatter*, títulos, énfasis, enlaces, lista, cita, código, tabla y nota `[^1]` |

**Son sintéticos, no libros reales.** Un PDF de un libro real no se puede subir al repositorio por sus
derechos de autor. Los escribe un generador del propio módulo de pruebas, a partir de prosa española
original en `fixtures/source/NOMBRE.src.txt`, con las fuentes estándar Type 1 (Times) y WinAnsiEncoding,
justificado, sangría y cortes por sílabas. Cada `.expected.txt` sale de ese texto fuente quitando sus
marcas (`{3}` una llamada, `[3]` una nota, `|` un fin de línea forzado, `||` un fin de página): es la
verdad del generador, no la salida de ningún limpiador, y va en el formato exacto de `EditableText`
(§1.4), sin salto final. Se regeneran con

```bash
./gradlew :data:ingest-pdf:testDebugUnitTest --tests '*FixtureGenerator*' -Plectio.regenerateFixtures
```

y la salida es determinista: identificador de documento fijo, cifrado sin sal aleatoria y la imagen del
escaneado con su semilla. Los de texto se escriben a mano, byte a byte, con un `.gitattributes` que evita
que git les cambie los saltos de línea.

Tres tests los usan, y son de regresión, no de opinión:

- **Los `.expected` describen el PDF**, letra a letra, ignorando espacios, saltos y guiones. Garantiza que
  el fichero dice lo que el PDF trae, no lo que los limpiadores dejan.
- **La cadena entera** —extraer con PdfBox, limpiar con los nueve limpiadores, componer— devuelve de cada
  fixture exactamente su `.expected.txt`, por el mismo camino que la app y con el léxico de 50.000 formas.
  Se evalúa dos veces, como haría el usuario: la primera deja las uniones dudosas propuestas y la segunda
  las confirma en bloque. También comprueba que no quedan uniones pendientes, que la calidad pasa de 0,85,
  que hay al menos un trozo y que las notas apartadas son las de `.expected-notes.txt`. **Es el criterio
  de aceptación de la fase 2.**
- **El extractor**, por su cuenta, sobre PDF pequeños montados en el propio test para lo que los fixtures
  no cubren: páginas giradas con y sin `/Rotate`, páginas sin flujo de contenido, una página que PdfBox no
  puede procesar, el temporal de la caché con 4 KiB de memoria, la cancelación entre páginas, un callback
  de progreso que lanza, y los tres cifrados de contraseña.

Cuando un limpiador cambia, el diff muestra exactamente qué se ha roto.

**Los fixtures de EPUB (fase 11)** están en `data/ingest-epub/src/test/resources/fixtures/`, cada uno con su
`.expected.txt`, en el formato de `EditableText`, y su `.expected-styles.txt`, en el de `TextStylesCodec`
(doc. 03 §2.1), con offsets del cuerpo. Su texto es de dominio público, a veces adaptado:

| Fixture | Qué pone a prueba |
|---|---|
| `epub3-capitulos.epub` | §2.2 y §1.4. EPUB 3 con el `nav.xhtml` en el spine y un `nav` de `landmarks` que no es el índice. Tres capítulos (Cervantes, Galdós, Bécquer) con `<h1>`, subtítulos en cursiva, `em`, `strong` e `i` dentro de los párrafos, un `<hr>` como cambio de escena, un epígrafe en `<blockquote>` y un `<h2>` al que se llega por fragmento; las tres formas en que una entrada del índice encuentra su título; un documento `linear="no"` que no se lee. Serie de calibre con número 2, tres autores, y una `cover-image` que no es la primera imagen y gana a un `<meta name="cover">` viejo |
| `epub2-ncx.epub` | EPUB 2 cuyo `toc.ncx` lleva el DOCTYPE de NISO, que no se descarga. Capítulos sin `<h…>`, así que los títulos salen del NCX; un nombre de fichero con `%20`; un «* * *» que es un cambio de escena sin texto; un editor que no entra entre los autores; idioma `es-ES`; y la portada por `<meta name="cover">`, que tampoco es la primera imagen |
| `epub-notas.epub` | Las notas: llamadas de tres formas, un `<aside>`, un fichero de notas al final del spine, una figura, un script y párrafos ocultos y con `display:none`. Nada de eso se lee. Sin portada |
| `epub-drm.epub` | Un capítulo cifrado con AES y el `rights.xml` de Adobe, junto a una fuente solo ofuscada: ilegible, con el motivo del DRM |

**Se escriben, no se descargan.** Los genera `FixtureGenerator` (`src/test`) desde sus fuentes, en
`fixtures/source/`, con un ZIP escrito a mano —todo almacenado, sin descriptores ni campos extra, nombres en
UTF-8 y fecha fija—, así que la salida es la misma byte a byte. Se regeneran con

```bash
./gradlew :data:ingest-epub:testDebugUnitTest --tests '*FixtureGenerator*' -Plectio.regenerateFixtures
```

Tres tests los usan, como los de PDF:

- **Los `.epub` son los del generador** (`FixturesMatchSourceTest`): cada uno tiene exactamente las
  entradas que el generador produce de su fuente, en orden y byte a byte, con `mimetype` la primera y sin
  comprimir. Tras cambiar una fuente hay que regenerar, o este test se pone en rojo.
- **Los `.expected` describen su fuente** (`FixturesMatchExpectedTest`): el cuerpo de cada `.expected.txt`
  es, letra a letra, el texto visible del XHTML de su fuente, leído con Jsoup por su cuenta y sin nada del
  extractor, **menos lo marcado con `data-fuera`**; y cada título del esperado es un título de la fuente o
  una etiqueta del índice, y están todos, en orden. Quien añada un fixture tiene que marcar con
  `data-fuera=""` lo que no se lee.
- **La cadena entera** (`EpubFixturesTest`, con Robolectric, que pone el `XmlPullParser` de Android): el
  extractor con `DocumentComposer`, y otra vez por la revisión de la app con los nueve limpiadores, dan
  exactamente los dos esperados de cada fixture; y además los capítulos de `SegmentPlanner` y las portadas.
  Si falla, deja lo que salió en `build/ingest-epub/`.

Además hay tests de cada pieza: en JVM, los de la conversión del HTML y las reglas del índice
(`XhtmlReaderTest`, `BookLinesTest`, `HtmlTextTest`, `TocBranchesTest`), los del ZIP y sus topes
(`EpubArchiveTest`, `EpubPathsTest`) y el olfateo de texto (`TextSnifferTest`); con Robolectric, los que
tocan el analizador de XML (`EpubDocumentExtractorTest`, `EpubExtractorGuardsTest`, `EpubDrmTest`,
`OpfPackageTest`, `EpubBookTest`).

### Métrica de calidad de la extracción

Se calcula sobre **el cuerpo del texto final** —el de la composición, o el que devuelve el editor de la
revisión— y no sobre el modelo intermedio: tras el editor ya no hay documento, y la cifra que enseña la
revisión tiene que ser la del texto que se va a leer. La puntuación es `1 − Σ penalizaciones`, una por
síntoma, y no baja de 0. Cada penalización es lineal: nada hasta su tolerancia, su peso entero desde su
saturación, y en línea recta entre las dos.

| Síntoma | Tolerancia → saturación | Peso | Qué detecta |
|---|---|---|---|
| Palabras fuera del léxico | 6 % → 30 % | 0,4 | Extracción mala, OCR defectuoso o texto en otra lengua. En prosa bien extraída quedan fuera algunas formas verbales, tecnicismos y erratas |
| Palabras estropeadas | 1 % → 5 % | 0,4 | Un carácter que ninguna palabra bien extraída lleva: `informaci�n`, `aÃ±o`, `informaci´on`, `informaci?n` |
| Palabras en párrafos sin puntuación de cierre | 20 % → 70 % | 0,4 | Que §3.5 haya fallado: cada renglón queda como párrafo y casi todos abiertos |
| Tokens de un solo carácter | 2 % → 10 % | 0,4 | Un OCR que parte palabras en letras, o una extracción que deja signos sueltos |
| Palabras por párrafo (al revés: lo malo es quedarse corto) | 8 → 3 | 0,15 | Una tabla o una columna estrecha con cada línea como párrafo |

Umbral: **0,8** (doc. 03 §2.3). Detalles que importan:

- Las palabras que parecen **nombres propios** (mayúscula inicial a mitad de frase) no cuentan en el
  léxico: una lista de frecuencias no los recoge y no dicen nada de la extracción. Una palabra con guion
  está si lo están todas sus partes.
- Una palabra **estropeada** cuenta siempre, y siempre como fuera del léxico, aunque empiece por
  mayúscula. Es un síntoma aparte, que §7 no pedía, porque en prosa española lleva tilde alrededor de una
  palabra de cada diez: contadas solo como palabras fuera del léxico, una codificación mal leída no llega
  al 18 % que ese síntoma necesita y la extracción rota pasaría por buena. Lo legítimo no cuenta: el punto
  y el espacio fino de `EE. UU.`, el apóstrofo de `O'Donnell`, la barra de `y/o`, el `+` de `I+D`, el `°`
  de `25°C`.
- Las **líneas abiertas** se ponderan por palabras y no por párrafos: un título, un autor o diez puntos de
  lista sin punto pesan lo poco que ocupan, mientras que cuando la reconstrucción falla la proporción sigue
  siendo alta de todos modos.
- Entre los **tokens de un solo carácter** no cuentan las palabras de una letra del español (`y`, `a`, `o`,
  `e`, `u`) ni las acentuadas de la ortografía anterior a 1952 (`á la casa ó al campo`), que traen los
  clásicos de dominio público, ni las cifras.
- Los párrafos **largos** no restan: un texto sin saltos de párrafo no tiene las palabras mal, y el corte
  en trozos lo parte por frases. Un texto sin ninguna palabra puntúa 0: un PDF escaneado importado por
  error saldría aquí.

La fórmula, los pesos y los umbrales son 🟦 una **hipótesis de la app** (doc. 01 §2.11): este documento dice qué se mide,
no cómo se combina. Están calibrados sobre prosa generada y sobre la misma prosa rota a propósito —palabras
partidas, letras sueltas, un párrafo por renglón, una codificación mal leída—, de modo que la prosa limpia
puntúa 0,9 o más y la rota por debajo de 0,8, y **no** sobre extracciones reales. Hay que recalibrarlos con
los fixtures y con los PDF del usuario antes de usar `extractionQualityLow` para excluir sesiones de los
análisis. La puntuación depende además del léxico: con 50.000 formas y sin él las cifras no son comparables.

Si la calidad baja del umbral, la revisión avisa: *«La extracción de este documento parece de baja calidad.
Las mediciones de velocidad pueden no ser fiables.»* Y la sesión se marca con `extractionQualityLow = true`
para poder excluirla de los análisis.
