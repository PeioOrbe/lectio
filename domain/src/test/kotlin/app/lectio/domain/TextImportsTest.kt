package app.lectio.domain

import app.lectio.core.model.StyleKind
import app.lectio.core.model.StyleSpan
import app.lectio.core.model.StyledHeading
import app.lectio.core.model.TextStyles
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * Reimportar un documento que ya estaba (docs/05 §6) repone, desde la fase 11, lo que acompaña al cuerpo:
 * los estilos (G591) y la portada (G593), cada uno solo si falta. Lo de antes —el cuerpo, las notas, la
 * vuelta a la biblioteca— lo prueban los tests de las dos importaciones; aquí, que los parámetros nuevos
 * hacen lo suyo y nada más.
 *
 * La portada llega **tal como viene en el libro** y la reduce `saveCoverImage`, que con una imagen que no se
 * puede leer dice false sin lanzar: una portada rota no tumba el reimportar.
 */
class TextImportsTest : StringSpec({

    "sin repositorio de estilos y portadas, reimportar hace lo de antes" {
        val texts = FakeTextRepository().apply { save(TestRecords.text("t1"), CONTENT) }
        val outcome = TextImports.reimported(texts, TestRecords.text("t1"), CONTENT)
        outcome.alreadyExisted.shouldBeTrue()
        outcome.contentRestored.shouldBeFalse()
    }

    "con el repositorio pero sin estilos ni portada que traer, no escribe nada" {
        val texts = FakeTextRepository().apply { save(TestRecords.text("t1"), CONTENT) }
        val assets = FakeTextAssets()
        TextImports.reimported(texts, TestRecords.text("t1"), CONTENT, assets = assets)
        assets.styles.shouldBeEmpty()
        assets.covers.shouldBeEmpty()
        assets.writes.shouldBeEmpty()
        assets.coverImages.shouldBeEmpty()
    }

    "repone los estilos que faltan aunque el cuerpo ya esté: un texto de antes de la v12 no los tenía" {
        val texts = FakeTextRepository().apply { save(TestRecords.text("t1"), CONTENT) }
        val assets = FakeTextAssets()
        val outcome = TextImports.reimported(texts, TestRecords.text("t1"), CONTENT, assets = assets, styles = STYLES)
        // el cuerpo estaba, así que no se repuso; los estilos sí
        outcome.contentRestored.shouldBeFalse()
        assets.styles["t1"] shouldBe STYLES
    }

    "tras restaurar desde la nube faltan el cuerpo y los estilos, y reimportar repone los dos" {
        val texts = FakeTextRepository().apply { save(TestRecords.text("t1"), CONTENT) }
        texts.contents.remove("t1")
        val assets = FakeTextAssets()
        val outcome = TextImports.reimported(texts, TestRecords.text("t1"), CONTENT, assets = assets, styles = STYLES)
        outcome.contentRestored.shouldBeTrue()
        texts.content("t1") shouldBe CONTENT
        assets.styles["t1"] shouldBe STYLES
    }

    "no sobrescribe unos estilos que ya están" {
        val texts = FakeTextRepository().apply { save(TestRecords.text("t1"), CONTENT) }
        val assets = FakeTextAssets().apply { styles["t1"] = STYLES }
        TextImports.reimported(texts, TestRecords.text("t1"), CONTENT, assets = assets, styles = TextStyles.EMPTY)
        assets.styles["t1"] shouldBe STYLES
    }

    "repone la portada que falta por el contentHash del texto encontrado, y una que está no se toca" {
        val found = TestRecords.text("t1")
        val texts = FakeTextRepository().apply { save(found, CONTENT) }
        val assets = FakeTextAssets()
        TextImports.reimported(texts, found, CONTENT, assets = assets, coverImage = COVER)
        assets.covers[found.contentHash] shouldBe COVER.toList()

        TextImports.reimported(texts, found, CONTENT, assets = assets, coverImage = byteArrayOf(7, 7, 7))
        assets.covers[found.contentHash] shouldBe COVER.toList()
        assets.writes shouldBe listOf("cover:${found.contentHash}")
    }

    /**
     * La imagen del libro va a `saveCoverImage`, que es quien la reduce a miniatura, y no a `saveCover`, que
     * pide una miniatura ya hecha y lanza con cualquier otra cosa: pasarle la imagen tal cual tumbaba el
     * reimportar de un EPUB con la portada en PNG o en un JPEG de más de 40 KB.
     */
    "la portada llega tal cual a saveCoverImage y nunca a saveCover" {
        val found = TestRecords.text("t1")
        val texts = FakeTextRepository().apply { save(found, CONTENT) }
        val assets = FakeTextAssets(rows = texts)
        TextImports.reimported(texts, found, CONTENT, assets = assets, coverImage = COVER)
        assets.coverImages shouldContainExactly listOf(COVER.toList())
        assets.rawCoverSaves shouldBe 0
    }

    "una portada que no se puede leer no tumba el reimportar: el texto vuelve sin ella y con sus estilos" {
        val removed = TestRecords.text("t1", removedAt = Instant.ofEpochMilli(5_000))
        val texts = FakeTextRepository().apply { save(removed, CONTENT) }
        val assets = FakeTextAssets(rows = texts, readable = { false })
        val outcome = TextImports.reimported(
            texts,
            removed,
            CONTENT,
            assets = assets,
            styles = STYLES,
            coverImage = COVER,
        )
        outcome.restored.shouldBeTrue()
        outcome.text.removedAt.shouldBeNull()
        assets.styles["t1"] shouldBe STYLES
        assets.covers.shouldBeEmpty()
        assets.coverImages shouldContainExactly listOf(COVER.toList())
    }

    "una portada vacía no es una portada" {
        val texts = FakeTextRepository().apply { save(TestRecords.text("t1"), CONTENT) }
        val assets = FakeTextAssets()
        TextImports.reimported(texts, TestRecords.text("t1"), CONTENT, assets = assets, coverImage = ByteArray(0))
        assets.covers.shouldBeEmpty()
        assets.coverPath(TestRecords.text("t1").contentHash).shouldBeNull()
    }

    "un texto quitado vuelve a la biblioteca con sus estilos y su portada" {
        val removed = TestRecords.text("t1", removedAt = Instant.ofEpochMilli(5_000))
        val texts = FakeTextRepository().apply { save(removed, CONTENT) }
        val assets = FakeTextAssets(rows = texts)
        val outcome = TextImports.reimported(
            texts,
            removed,
            CONTENT,
            assets = assets,
            styles = STYLES,
            coverImage = COVER,
        )
        outcome.restored.shouldBeTrue()
        outcome.text.removedAt.shouldBeNull()
        assets.styles["t1"] shouldBe STYLES
        assets.covers[removed.contentHash] shouldBe COVER.toList()
    }
})

private const val CONTENT = "Capítulo 1. Era una «noche» oscura y ñoña."

private val STYLES = TextStyles(
    spans = listOf(StyleSpan(StyleKind.ITALIC, 20, 27)),
    headings = listOf(StyledHeading("Capítulo 1", level = 1, bodyOffset = 0)),
)

private val COVER = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3)
