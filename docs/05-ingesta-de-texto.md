# 05 — Ingesta de texto: PDF, EPUB, TXT, Markdown

> Esta es la parte del proyecto que más determina la experiencia diaria y la que más fácilmente se subestima. Un PDF mal limpiado convierte una sesión de entrenamiento en un desfile de `12`, `Capítulo 3`, `concen-` y `tración`. Y como cada uno de esos fragmentos cuenta como palabra, **también corrompe el WPM**.

---

## 1. Arquitectura del pipeline

```
Fuente ──► Extractor ──► DocumentModel ──► Limpiadores (cadena) ──► Revisión ──► Texto final
                            │                     │                    │
                       bloques con           se aplican en          el usuario
                       coordenadas,          orden, cada uno        ve el antes
                       página, fuente        reversible             y el después
```

```kotlin
/** Modelo intermedio común a todos los formatos. La clave es conservar la geometría:
 *  sin coordenadas no se pueden detectar encabezados ni pies de forma fiable. */
data class DocumentModel(
    val pages: List<Page>,
    val meta: DocMeta,
)

data class Page(
    val index: Int,
    val widthPt: Float, val heightPt: Float,
    val blocks: List<TextBlock>,
)

data class TextBlock(
    val text: String,
    val x: Float, val y: Float, val width: Float, val height: Float,
    val fontSize: Float,
    val fontName: String?,
    val isBold: Boolean,
    val lineIndex: Int,
)
```

Cada limpiador implementa:

```kotlin
interface TextCleaner {
    val id: String
    val label: String                        // lo que ve el usuario en la pantalla de revisión
    fun clean(doc: DocumentModel): CleanResult
}

data class CleanResult(
    val doc: DocumentModel,
    val removed: List<RemovedSpan>,          // para poder mostrar y deshacer
    val changed: List<ChangedSpan>,
    val confidence: Double,                  // baja → se pide confirmación al usuario
)
```

La cadena es **inspeccionable y reversible**: cada limpiador puede desactivarse desde la pantalla de revisión y el texto se recompone al instante.

---

## 2. Extractores

### 2.1 PDF

`PdfBox-Android` con un `PDFTextStripper` extendido que captura posiciones:

```kotlin
class PositionalStripper : PDFTextStripper() {
    val blocks = mutableListOf<TextBlock>()
    override fun writeString(text: String, positions: List<TextPosition>) {
        val first = positions.first()
        blocks += TextBlock(
            text = text,
            x = first.xDirAdj, y = first.yDirAdj,
            width = positions.sumOf { it.widthDirAdj.toDouble() }.toFloat(),
            height = first.heightDir,
            fontSize = first.fontSizeInPt,
            fontName = first.font?.name,
            isBold = first.font?.name?.contains("Bold", true) == true,
            lineIndex = currentLineIndex,
        )
    }
}
```

Consideraciones prácticas:

| Situación | Tratamiento |
|---|---|
| PDF escaneado (sin capa de texto) | Se detecta: < 50 caracteres por página en 3 páginas → se avisa **"este PDF parece escaneado"** y se ofrece OCR |
| OCR | ML Kit Text Recognition v2, en el dispositivo, sobre las páginas rasterizadas con `PdfRenderer`. Se marca `ocrUsed = true` y el texto queda etiquetado como de calidad reducida |
| PDF protegido con contraseña | Se pide la contraseña; no se guarda |
| PDF a dos columnas | Detección por histograma de posiciones x (§3.6) |
| PDF muy grande | Extracción por páginas en `Dispatchers.IO` con progreso; `PdfBox-Android` requiere `PDFBoxResourceLoader.init()` una vez en `Application` |
| Tamaño de la app | PdfBox-Android añade varios MB. Se aísla en `:data:ingest-pdf` y se plantea como módulo de entrega diferida si el peso molesta |

### 2.2 EPUB

Un EPUB es un ZIP. No hace falta un toolkit de lectura completo:

1. `META-INF/container.xml` → ruta del OPF.
2. OPF → `<manifest>` (recursos) + `<spine>` (orden de lectura) + `<metadata>` (título, autor, idioma).
3. `toc.ncx` o `nav.xhtml` → capítulos, que se convierten directamente en `TextSegment`.
4. Cada XHTML del *spine* → Jsoup → texto, respetando `<p>`, `<h1..h6>`, `<blockquote>`, y descartando `<nav>`, `<aside>`, `<figure>`, notas al pie.

Ventaja enorme sobre el PDF: **la estructura ya está marcada**. Los capítulos, los títulos y los párrafos vienen dados y no hay que adivinarlos. Si el usuario puede elegir entre el EPUB y el PDF de un libro, la app le recomienda el EPUB.

### 2.3 TXT y Markdown

- TXT: detección de codificación (UTF-8, ISO-8859-1, Windows-1252 — un `.txt` español antiguo suele ser latin-1 y da `Ã±` si se lee mal), normalización de saltos de línea, detección de párrafos por línea en blanco o por sangría.
- Markdown: se parsea y se descarta lo que no es prosa (bloques de código, tablas, YAML *frontmatter*), conservando encabezados como títulos de segmento.

### 2.4 Portapapeles y "compartir con"

`ACTION_SEND` / `ACTION_PROCESS_TEXT` en el manifiesto: se puede seleccionar texto en cualquier app, compartirlo con Lectio y entrenar con él. Es la vía de entrada más usada en el día a día y cuesta veinte líneas.

---

## 3. Limpiadores

Se aplican en este orden, que importa.

### 3.1 Normalización de caracteres

Comillas tipográficas, guiones (`‐ ‑ ‒ – —`), espacios sin ruptura, ligaduras (`ﬁ` → `fi`, frecuentes en PDFs de LaTeX), caracteres de control, normalización Unicode NFC (para que `ñ` sea un carácter y no `n` + tilde combinante — si no, el conteo de caracteres y el anclaje ORP fallan).

### 3.2 Encabezados y pies repetidos

El método fiable no es buscar patrones de texto, sino **posición geométrica más repetición**:

```kotlin
class RepeatedHeaderFooterCleaner(
    private val minRepetitionRatio: Double = 0.6,   // aparece en ≥60 % de las páginas
    private val bandRatio: Float = 0.08,            // 8 % superior/inferior de la página
) : TextCleaner {
    override fun clean(doc: DocumentModel): CleanResult {
        val candidates = doc.pages.flatMap { page ->
            page.blocks.filter { b ->
                b.y < page.heightPt * bandRatio || b.y > page.heightPt * (1 - bandRatio)
            }.map { normalizeForComparison(it.text) to it }
        }
        val counts = candidates.groupingBy { it.first }.eachCount()
        val threshold = doc.pages.size * minRepetitionRatio
        val toRemove = counts.filterValues { it >= threshold }.keys
        // ...
    }
}
```

`normalizeForComparison` sustituye los dígitos por `#`, de modo que *"Capítulo 3 — 47"* y *"Capítulo 3 — 48"* se reconocen como el mismo encabezado.

### 3.3 Números de página

Bloque en la banda superior o inferior, corto (≤ 6 caracteres), compuesto solo por dígitos o por numeración romana, y **que forma una secuencia creciente entre páginas consecutivas**. Esa última condición es la que evita borrar una cifra legítima que quedó suelta al final de una página.

### 3.4 Palabras cortadas por guion

El caso del encargo:
```
"concen-
tración"   →   "concentración"
```

No es tan simple como pegar. Hay que distinguir el **guion de corte de línea** (se elimina) del **guion de unión legítimo** (se conserva: `teórico-práctico`, `Castilla-La Mancha`, `ex-marido`).

```kotlin
fun rejoinHyphenated(prev: String, next: String, lexicon: SpanishLexicon): Rejoin {
    if (!prev.endsWith("-")) return Rejoin.NoChange
    val left = prev.dropLast(1)
    val joined = left + next          // "concentración"
    val hyphenated = "$left-$next"    // "concen-tración"

    return when {
        // 1) la unión existe en el léxico y la forma con guion no → unir
        lexicon.contains(joined) && !lexicon.contains(hyphenated) -> Rejoin.Join(joined)
        // 2) la segunda parte empieza por mayúscula → probable nombre compuesto, conservar
        next.firstOrNull()?.isUpperCase() == true -> Rejoin.Keep(hyphenated)
        // 3) ambas partes son palabras completas del léxico → probable compuesto
        lexicon.contains(left) && lexicon.contains(next) -> Rejoin.Keep(hyphenated)
        // 4) la unión no está en el léxico pero produce sílabas válidas → unir con baja confianza
        SpanishSyllables.isPlausible(joined) -> Rejoin.Join(joined, confidence = 0.6)
        else -> Rejoin.Keep(hyphenated, confidence = 0.4)
    }
}
```

El `SpanishLexicon` es la misma lista de frecuencias que usa el cálculo de dificultad (doc. 04 §5.2): desde P7 (fase 1), FrequencyWords 2018 recortada a 5.000 formas (`SpanishFrequencyList`); una sola carga sirve para dos cosas. Para reunir palabras cortadas a final de línea, 5.000 formas pueden quedarse cortas: se decide en la fase 2. Las uniones con confianza < 0,7 se muestran resaltadas en la pantalla de revisión para que el usuario las confirme de un vistazo.

### 3.5 Reconstrucción de párrafos

El problema clásico del PDF: cada línea es un bloque y hay que decidir si el salto de línea es **dentro** de un párrafo (se sustituye por espacio) o **entre** párrafos (se conserva).

Señales que se combinan:
- La línea anterior termina en `.`, `?`, `!`, `:`, `»`, `"` → probable fin de párrafo.
- La línea anterior es notablemente más corta que el ancho de columna (< 80 %) → probable fin de párrafo.
- La línea siguiente empieza con sangría (x mayor que la moda de la columna) → nuevo párrafo.
- La línea siguiente empieza en minúscula → probable continuación (fuerte en español).
- Salto vertical mayor que el interlineado modal → nuevo párrafo.
- Cambio de tamaño o de familia de fuente → probable encabezado, no párrafo.

Se ponderan y se decide con umbral. Ninguna señal aislada es suficiente; juntas aciertan la gran mayoría de las veces.

### 3.6 Detección de columnas

Histograma de las coordenadas x de inicio de bloque. Dos modas bien separadas con un valle claro entre ellas → dos columnas. Entonces el orden de lectura se reordena: toda la columna izquierda de la página, después la derecha. Sin esto, un PDF académico a dos columnas produce frases alternadas sin sentido, y el usuario echa la culpa al entrenamiento.

### 3.7 Encabezados de sección

Bloques con fuente mayor que la modal, o en negrita, o que encajan con `^(CAPÍTULO|Capítulo|\d+\.\d*|[IVXLC]+\.)\s` → se marcan como títulos, generan `TextSegment` y **se excluyen del recuento de palabras del cuerpo**. Un título no se lee al mismo ritmo que la prosa.

### 3.8 Notas al pie y referencias

- Bloques del tercio inferior con fuente menor que la modal y que empiezan por dígito o símbolo → nota al pie. Por defecto **se separan** del flujo principal (quedan accesibles, no se leen en la sesión).
- Llamadas voladas en el texto (`palabra12`) → se eliminan; si no, aparecen como parte de la palabra y estropean el ORP.
- Secciones de bibliografía (detectadas por encabezado + densidad alta de años y de puntuación) → se ofrecen para excluir.

---

## 4. Pantalla de revisión

Obligatoria antes de empezar a leer. Es lo que separa esta app de un extractor cualquiera.

```
┌─────────────────────────────────────────────────────┐
│  Revisar texto                        [Empezar →]   │
├─────────────────────────────────────────────────────┤
│  1.847 palabras · 14 párrafos · Divulgación         │
│  Dificultad ▓▓▓▓▓▓░░░░ 0,58  ·  INFLESZ 52 (algo    │
│  difícil)  ·  Velocidad sugerida: 380 WPM           │
├─────────────────────────────────────────────────────┤
│  Limpiezas aplicadas                                │
│  ✓ Encabezados repetidos      12 eliminados   [ver] │
│  ✓ Números de página          18 eliminados   [ver] │
│  ✓ Palabras cortadas          23 unidas       [ver] │
│  ⚠ 3 uniones dudosas                        [revisar]│
│  ✓ Párrafos reconstruidos     41 saltos             │
│  ✓ Notas al pie               7 separadas     [ver] │
│  ○ Bibliografía               no detectada          │
├─────────────────────────────────────────────────────┤
│  El cerebro humano puede procesar información       │
│  visual con enorme rapidez cuando la atención       │
│  está correctamente dirigida. La concentración··    │
│                                        ↑ unida      │
│  [editar texto]                                     │
└─────────────────────────────────────────────────────┘
```

- Cada limpieza se puede desactivar; el texto se recompone al vuelo.
- Lo eliminado se muestra tachado y en gris al pulsar *ver*, no desaparece sin más.
- Las uniones dudosas van resaltadas con un punto: se confirman en bloque desde *revisar*.
- Hay un editor de texto plano para arreglos finales a mano.
- La estimación de dificultad y la velocidad sugerida aparecen **antes** de leer, para que el usuario ajuste expectativas.

---

## 5. Selección de alcance

Como pide el punto 17 del encargo:

| Selección | Cómo |
|---|---|
| Todo el documento | Por defecto |
| Páginas concretas | Selector de rangos (`12-18, 25, 40-`) con miniaturas de `PdfRenderer` |
| Un capítulo | Lista de segmentos detectados; en EPUB viene del índice, en PDF de los encabezados |
| Una selección libre | Arrastre sobre el texto ya extraído, en la pantalla de revisión |
| Trozo de entrenamiento | La app propone cortes de ~400–600 palabras (unos 90 s a 400 WPM) con corte en frontera de párrafo — es la unidad natural de un bloque de lectura |

Ese último punto es más importante de lo que parece: una sesión de entrenamiento no se hace con un libro entero, se hace con trozos de tamaño comparable. La comparabilidad entre bloques es lo que permite comparar sesiones.

---

## 6. Biblioteca

- Lista con portada generada (color derivado del hash del título), título, autor, género, dificultad, progreso y última lectura.
- Filtros por género, por dificultad, por "tiene preguntas", por "sin terminar".
- Búsqueda en el texto completo con FTS5 de SQLite sobre una tabla virtual aparte.
- Deduplicación por `contentHash`: reimportar el mismo PDF no crea un duplicado y **conserva las preguntas ya generadas** (doc. 06).
- Etiqueta de género: heurística inicial a partir de los indicadores de dificultad y del vocabulario, siempre corregible por el usuario. Se guarda quién la asignó (`genreAssignedBy`), porque un género puesto a mano vale más que uno adivinado a la hora de agrupar resultados.

---

## 7. Tests

Carpeta `data/ingest-pdf/src/test/resources/fixtures/` con PDFs reales y el resultado esperado:

| Fixture | Qué pone a prueba |
|---|---|
| `libro-encabezado-repetido.pdf` | §3.2 |
| `academico-dos-columnas.pdf` | §3.6 |
| `justificado-con-guiones.pdf` | §3.4, incluidos `teórico-práctico` y `Castilla-La Mancha` en la misma página |
| `notas-al-pie.pdf` | §3.8 |
| `escaneado.pdf` | Detección de PDF sin capa de texto |
| `latin1.txt` | Detección de codificación |
| `libro.epub` | Spine, índice, capítulos |

Cada fixture se compara con un fichero `.expected.txt`. Cuando un limpiador cambia, el diff muestra exactamente qué se ha roto. Es un test de regresión, no de opinión.

**Métrica de calidad de la extracción** (`ExtractionQualityReport`), calculada sobre cualquier texto importado y mostrada en la revisión:

- Proporción de "palabras" que no están en el léxico → alto = extracción mala u OCR defectuoso.
- Proporción de líneas que no terminan en puntuación ni empalman con la siguiente.
- Proporción de tokens de un solo carácter.
- Longitud media de párrafo.

Si la calidad baja de un umbral, la pantalla de revisión avisa: *"La extracción de este documento parece de baja calidad. Las mediciones de velocidad pueden no ser fiables."* Y la sesión se marca con `extractionQualityLow = true` para poder excluirla de los análisis.
