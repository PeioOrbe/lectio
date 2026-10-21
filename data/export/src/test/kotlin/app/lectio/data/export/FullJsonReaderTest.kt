package app.lectio.data.export

import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TextSource
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * Leer un `lectio-full.json` (docs/03 §5): el otro sentido del volcado.
 *
 * Lo que se vigila es **que un fichero que no se entiende se rechace diciendo por qué**, en vez de
 * restaurarse a medias. Restaurar mal una copia de seguridad es peor que no restaurarla: los campos
 * que no encajaran se quedarían a su valor por defecto, y un valor por defecto en una medida es
 * indistinguible de una medida.
 */
class FullJsonReaderTest : StringSpec({

    val context = ExportContext(
        exportedAt = "2026-09-24T18:00:00Z",
        exportedAtMillis = 1_790_000_000_000L,
        lectioSchemaVersion = 8,
        timingSchemaVersion = 1,
        appVersionCode = 42,
        strengthSchemaVersion = 1,
    )

    val sonda = RetentionProbeRecord(
        id = "p1",
        originSessionId = "s1",
        originBlockId = null,
        scheduledFor = Instant.parse("2026-09-25T18:00:00.123456789Z"),
        completedAt = null,
        delayBucket = DelayBucket.HOURS_24,
        score = 0.8333333333333334,
        questionSetId = "qs1",
        notifiedAt = null,
    )

    "lo que se escribe se vuelve a leer igual, con sus decimales y sus nanosegundos" {
        // Es la propiedad de la que depende todo lo demás: si el viaje de ida y vuelta pierde algo,
        // la copia de seguridad no sirve para lo único que existe.
        val fichero = FullJson.dump(ExportData(probes = listOf(sonda)), context)

        val leido = FullJsonReader.parse(fichero, expectedLectioSchema = 8, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        leido.backup.data.probes shouldBe listOf(sonda)
        withClue("y las cabeceras del fichero") {
            leido.backup.lectioSchemaVersion shouldBe 8
            leido.backup.timingSchemaVersion shouldBe 1
            leido.backup.appVersionCode shouldBe 42
            leido.backup.exportedAt shouldBe "2026-09-24T18:00:00Z"
        }
    }

    "un volcado de otra versión del esquema se RECHAZA, no se intenta" {
        // Las columnas cambian entre versiones: leer un volcado de la v7 con el código de la v8
        // dejaría campos a su valor por defecto sin avisar. Migrar un fichero de copia es un trabajo
        // aparte, y hasta que exista es más honesto no restaurar que restaurar mal.
        val fichero = FullJson.dump(ExportData(), context.copy(lectioSchemaVersion = 7))

        val leido = FullJsonReader.parse(fichero, expectedLectioSchema = 8, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Failed>()
        leido.refusal shouldBe BackupRefusal.WrongSchema(fileVersion = 7, appVersion = 8)
    }

    "y lo que no es un volcado de Lectio se dice aparte" {
        // «No se pudo restaurar» a secas deja sin saber si el fichero está roto, si es de otra app o
        // si es tuyo pero de una versión que esta no entiende. Son tres arreglos distintos.
        listOf("", "no soy json", "{}", """{"tables": {}}""").forEach { basura ->
            withClue("con «${basura.take(20)}»") {
                val leido = FullJsonReader.parse(basura, expectedLectioSchema = 8, expectedStrengthSchema = 1)
                leido shouldBe BackupParse.Failed(BackupRefusal.NotABackup)
            }
        }
    }

    "una tabla que no encaja falla diciendo cuál, y no se lee a medias" {
        val roto = """
            |{
            |  "exportedAt": "2026-09-24T18:00:00Z",
            |  "appVersionCode": 42,
            |  "lectioSchemaVersion": 8,
            |  "timingSchemaVersion": 1,
            |  "tables": { "probes": [ { "id": "p1" } ] }
            |}
        """.trimMargin()

        val leido = FullJsonReader.parse(roto, expectedLectioSchema = 8, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Failed>()
        leido.refusal.shouldBeInstanceOf<BackupRefusal.BrokenTable>()
        leido.refusal.table shouldBe "probes"
    }

    "una tabla que no está se lee vacía: es un volcado de una versión que aún no la tenía" {
        // Distinto de la anterior a propósito: que falte una tabla entera es lo que pasa con un
        // fichero viejo, y que una fila no encaje es que el fichero está roto.
        val sinTablas = """
            |{
            |  "exportedAt": "2026-09-24T18:00:00Z",
            |  "appVersionCode": 42,
            |  "lectioSchemaVersion": 8,
            |  "timingSchemaVersion": 1,
            |  "tables": { "sessions": [] }
            |}
        """.trimMargin()

        val leido = FullJsonReader.parse(sinTablas, expectedLectioSchema = 8, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        leido.backup.data.probes.shouldBeEmpty()
        leido.backup.data.texts.shouldBeEmpty()
        withClue("y las marcas de cambio de dispositivo también: es «no se registró ninguna», no «no hubo»") {
            // La tabla nació con la v9 y hubo volcados sin ella. Leerla vacía dice lo mismo que dice la
            // tabla vacía en la base, y ninguna de las dos autoriza a concluir que la serie es continua
            // (docs/00 P1; KDoc de `DeviceDiscontinuityEntity`).
            leido.backup.data.discontinuities.shouldBeEmpty()
        }
        withClue("y las tres de la v10, que aquí NO es el hueco de una versión anterior") {
            // Un volcado de antes de la v10 **no se llega a leer**: su `lectioSchemaVersion` no es el
            // de esta app y sale por `WrongSchema`. O sea que para estas tres no hay «versión que aún
            // no la tenía», y lo que este caso prueba es que un fichero recortado a mano no reviente
            // la lectura entera. Leerlas vacías es lo mismo que dicen las tablas vacías en la base:
            // «no se ha preregistrado ningún experimento», no «no se ha experimentado».
            leido.backup.data.experiments.shouldBeEmpty()
            leido.backup.data.experimentSlots.shouldBeEmpty()
            leido.backup.data.transfers.shouldBeEmpty()
        }
        withClue("y las tres de la v11 también, con su lista vacía y no con un error") {
            // Un volcado de la v10 no las trae y no pasa por aquí: lo sube la subida explícita, que las
            // vacía a propósito (ver el test de la v10). Este es el fichero recortado a mano.
            leido.backup.data.summaries.shouldBeEmpty()
            leido.backup.data.bookQuizzes.shouldBeEmpty()
            leido.backup.data.bookQuizItems.shouldBeEmpty()
        }
        withClue("y las dos de la v12, por lo mismo") {
            leido.backup.data.bookmarks.shouldBeEmpty()
            leido.backup.data.highlights.shouldBeEmpty()
        }
    }

    "la cola del modelo va y vuelve igual, y sus nulos siguen siendo nulos" {
        // Una fila PENDING no tiene resumen, ni modelo, ni fecha de fin: «todavía no ha terminado». Un
        // `""` o un instante por defecto por el camino diría «hubo uno vacío», y la cola, al restaurarse,
        // daría por hecha una fila que no lo está.
        val pendiente = FullExport.pendingSummary()
        val hecha = FullExport.doneSummary()
        val fichero = FullJson.dump(ExportData(summaries = listOf(pendiente, hecha)), context)

        val leido = FullJsonReader.parse(fichero, expectedLectioSchema = 8, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        leido.backup.data.summaries shouldBe listOf(pendiente, hecha)
        withClue("los cuatro nulos de la pendiente, uno a uno") {
            val vuelta = leido.backup.data.summaries.first()
            vuelta.summary shouldBe null
            vuelta.model shouldBe null
            vuelta.promptVersion shouldBe null
            vuelta.completedAt shouldBe null
        }
    }

    "un volcado de hoy con el cuestionario del libro se lee entero, con el alcance de la v12" {
        // Las dos tablas, con los tres estados de una respuesta que no son un cero: respondida, en blanco
        // y —en otro cuestionario— sin corregir. Y los dos alcances de la v12: del libro y de un capítulo.
        val sinEntregar = FullExport.chapterQuiz()
        val sinCorregir = FullExport.answeredItem().copy(
            quizId = "bq2",
            selectedIndex = null,
            isCorrect = null,
            responseMillis = null,
            answeredAt = null,
        )
        val datos = ExportData(
            bookQuizzes = listOf(FullExport.bookQuiz(), sinEntregar),
            bookQuizItems = listOf(FullExport.answeredItem(), FullExport.blankItem(), sinCorregir),
        )

        val leido = FullJsonReader.parse(FullJson.dump(datos, context.copy(lectioSchemaVersion = 13)), 13, 1)

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        leido.backup.data.bookQuizzes shouldBe datos.bookQuizzes
        leido.backup.data.bookQuizItems shouldBe datos.bookQuizItems
        withClue("en blanco es false y sin corregir es null: no son lo mismo") {
            leido.backup.data.bookQuizItems[1].isCorrect shouldBe false
            leido.backup.data.bookQuizItems[2].isCorrect shouldBe null
        }
        withClue("y el de capítulo vuelve de capítulo, con el suyo") {
            leido.backup.data.bookQuizzes.map { it.scope to it.chapterSegmentId } shouldBe
                listOf(BookQuizScope.BOOK to null, BookQuizScope.CHAPTER to "t1-c0")
        }
    }

    "un volcado de la v11 se acepta y se sube con lo mismo que escriben MIGRATION_11_12 y MIGRATION_12_13" {
        // Sin esto, cada copia escrita antes de actualizar a la v12 —la diaria incluida— dejaría de
        // restaurarse el día de la actualización. La subida es la de la migración, columna a columna.
        val v12 = FullExport.data()
        val fichero = comoV11(FullJson.dump(v12, context))

        val leido = FullJsonReader.parse(fichero, expectedLectioSchema = 13, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        val datos = leido.backup.data
        withClue("sin serie conocida: nulo, que es el hecho y no un centinela") {
            datos.texts.map { it.series to it.seriesIndex } shouldBe listOf(null to null)
        }
        withClue("todos los cuestionarios de antes de la v12 eran del libro") {
            datos.bookQuizzes.map { it.scope to it.chapterSegmentId } shouldBe
                List(v12.bookQuizzes.size) { BookQuizScope.BOOK to null }
        }
        withClue("la página congelada de cada sesión y de cada paso, con el centinela de «no se registró»") {
            (datos.sessions.map { it.config } + datos.steps.map { it.config }).forEach { config ->
                config.lineHeightEm shouldBe SessionConfigSnapshot.LINE_HEIGHT_NOT_RECORDED
                listOf(config.justified, config.hyphenated, config.pageTurnAnimated) shouldBe listOf(null, null, null)
                withClue("y, por la subida siguiente, el desplazamiento continuo tampoco") {
                    config.continuousScroll shouldBe null
                }
            }
            withClue("y el resto de la configuración, tal cual") {
                datos.sessions.single().config shouldBe v12.sessions.single().config.sinRegistrarLaPagina()
                datos.steps.single().config shouldBe v12.steps.single().config.sinRegistrarLaPagina()
            }
        }
        withClue("las dos tablas nuevas, vacías: antes de la v12 no se podía marcar ni subrayar") {
            datos.bookmarks.shouldBeEmpty()
            datos.highlights.shouldBeEmpty()
        }
        withClue("lo demás llega tal cual") {
            datos.probes shouldBe v12.probes
            datos.bookQuizItems shouldBe v12.bookQuizItems
            datos.summaries shouldBe v12.summaries
            datos.questions shouldBe v12.questions
        }
        withClue("y la cabecera dice lo que el fichero es, no en qué se ha convertido") {
            leido.backup.lectioSchemaVersion shouldBe 11
        }
    }

    "un volcado que dice ser de la v11 y trae algo de la v12 no es de la v11: se rechaza" {
        // Es lo que habría hecho el lector estricto de la v11. Y también por las cuatro claves de **dentro**
        // de la configuración congelada: mirando solo las de primer nivel, una sesión que trae su
        // interlineado pasaría, y la subida lo pisaría con el centinela, que sería adivinar.
        val completo = FullJson.dump(FullExport.data(), context)

        val conColumnas = leerHoy(comoV11(completo, quitarColumnas = false))
        conColumnas.rotaPor() shouldBe "texts"

        withClue("una tabla de la v12 dentro de un volcado de la v11, por esa tabla") {
            val conTabla = comoV11(FullJson.dump(ExportData(), context), quitarTablas = false)
            leerHoy(conTabla).rotaPor() shouldBe "bookmarks"
        }
        (CONFIG_V12 + CONFIG_V13).forEach { clave ->
            listOf("sessions", "steps").forEach { tabla ->
                withClue("$tabla con $clave en su configuración congelada") {
                    val conClave = comoVersion(
                        completo,
                        version = 11,
                        columnas = COLUMNAS_V12,
                        tablas = TABLAS_V12,
                        config = TODA_LA_CONFIG_V12_Y_V13 + (tabla to CONFIG_V12 + CONFIG_V13 - clave),
                    )
                    leerHoy(conClave).rotaPor() shouldBe tabla
                }
            }
        }
    }

    "un volcado de la v12 se acepta y se sube con lo mismo que escribe MIGRATION_12_13" {
        // La subida más pequeña: un campo dentro de la configuración congelada de cada sesión y de cada paso,
        // nulo —«no se registró» si se desplazó el texto—, y nada más. Lo que la v12 sí registraba, la página
        // del lector cómodo, llega tal cual: es justo lo que una subida mal hecha pisaría.
        val hoy = FullExport.data()
        val conPagina = hoy.copy(
            sessions = hoy.sessions.map { it.copy(config = it.config.copy(justified = true, lineHeightEm = 1.8f)) },
        )
        val fichero = comoV12(FullJson.dump(conPagina, context))

        val leido = FullJsonReader.parse(fichero, expectedLectioSchema = 13, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        val datos = leido.backup.data
        withClue("el desplazamiento continuo, nulo en cada sesión y en cada paso") {
            datos.sessions.map { it.config.continuousScroll } shouldBe List(conPagina.sessions.size) { null }
            datos.steps.map { it.config.continuousScroll } shouldBe List(conPagina.steps.size) { null }
        }
        withClue("y el resto de la configuración, también lo que registró la v12, tal cual") {
            datos.sessions.map { it.config } shouldBe conPagina.sessions.map { it.config.copy(continuousScroll = null) }
            datos.steps.map { it.config } shouldBe conPagina.steps.map { it.config.copy(continuousScroll = null) }
            datos.sessions.single().config.justified shouldBe true
        }
        withClue("lo demás llega tal cual: la v13 no añadió nada más") {
            datos.texts shouldBe conPagina.texts
            datos.bookQuizzes shouldBe conPagina.bookQuizzes
            datos.bookmarks shouldBe conPagina.bookmarks
            datos.highlights shouldBe conPagina.highlights
            datos.probes shouldBe conPagina.probes
        }
        withClue("y la cabecera dice lo que el fichero es") {
            leido.backup.lectioSchemaVersion shouldBe 12
        }
    }

    "un volcado que dice ser de la v12 y trae el desplazamiento continuo no es de la v12: se rechaza" {
        // Por la tabla que lo trae, como los de la v11: subirlo pisaría lo que trae con el nulo de la subida.
        val completo = FullJson.dump(FullExport.data(), context)
        listOf("sessions", "steps").forEach { tabla ->
            withClue("$tabla con continuousScroll en su configuración congelada") {
                val conClave = comoVersion(completo, version = 12, config = TODA_LA_CONFIG_V13 - tabla)
                leerHoy(conClave).rotaPor() shouldBe tabla
            }
        }
    }

    "un volcado de la v10 se acepta y se sube, por la v11 y la v12, hasta la v13" {
        // Decidido al integrar la oleada 1 (H14): sin esto, cada copia escrita antes de actualizar —la
        // diaria incluida— habría dejado de restaurarse el día de la actualización. Las subidas son las de
        // MIGRATION_10_11, MIGRATION_11_12 y MIGRATION_12_13, encadenadas, y no se deduce nada que no
        // escriban ellas.
        val v11 = FullExport.data()
        val pegado = v11.texts.single().copy(id = "t2", contentHash = "h-t2", source = TextSource.PASTED)
        val fichero = comoV10(FullJson.dump(v11.copy(texts = v11.texts + pegado), context))

        val leido = FullJsonReader.parse(fichero, expectedLectioSchema = 13, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        val datos = leido.backup.data
        withClue("el PDF de la v10 tenía páginas y su mapa no se calculó: «UNKNOWN»") {
            datos.texts.single { it.source == TextSource.PDF }.pageMap shouldBe ImportProvenance.UNKNOWN
        }
        withClue("y el texto pegado no tiene páginas: nulo, que es un hecho y no un «no se sabe»") {
            datos.texts.single { it.source == TextSource.PASTED }.pageMap shouldBe null
        }
        withClue("ninguna continuación terminada ni ninguna tanda: la v10 no las tenía") {
            datos.sessions.map { it.continuedToEnd to it.sittingId } shouldBe listOf(false to null)
            datos.steps.map { it.continuedToEnd to it.sittingId } shouldBe listOf(false to null)
        }
        withClue("las tres tablas nuevas de la v11 y las dos de la v12, vacías") {
            datos.summaries.shouldBeEmpty()
            datos.bookQuizzes.shouldBeEmpty()
            datos.bookQuizItems.shouldBeEmpty()
            datos.bookmarks.shouldBeEmpty()
            datos.highlights.shouldBeEmpty()
        }
        withClue("y por la segunda subida, sin serie y con la página congelada sin registrar") {
            datos.texts.map { it.series } shouldBe listOf(null, null)
            datos.sessions.single().config.lineHeightEm shouldBe SessionConfigSnapshot.LINE_HEIGHT_NOT_RECORDED
            datos.steps.single().config.pageTurnAnimated shouldBe null
        }
        withClue("y por la tercera, sin desplazamiento continuo registrado") {
            datos.sessions.single().config.continuousScroll shouldBe null
            datos.steps.single().config.continuousScroll shouldBe null
        }
        withClue("lo demás llega tal cual") {
            datos.probes shouldBe v11.probes
            datos.experiments shouldBe v11.experiments
            datos.questions shouldBe v11.questions
        }
        withClue("y la cabecera dice lo que el fichero es, no en qué se ha convertido") {
            leido.backup.lectioSchemaVersion shouldBe 10
        }
    }

    "un volcado que dice ser de la v10 y trae algo de la v11 no es de la v10: se rechaza" {
        // Es lo que habría hecho el lector estricto de la v10, que no conocía esas claves. Aceptarlo y
        // pisar lo que trae con los valores de la subida sería adivinar cuál de las dos cosas miente.
        val conColumnas = comoV10(FullJson.dump(FullExport.data(), context), quitarColumnas = false)

        val leido = FullJsonReader.parse(conColumnas, expectedLectioSchema = 13, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Failed>()
        leido.refusal.shouldBeInstanceOf<BackupRefusal.BrokenTable>()
        leido.refusal.table shouldBe "texts"
        withClue("y una tabla de la v11 dentro de un volcado de la v10, lo mismo, por esa tabla") {
            val conTabla = comoV10(FullJson.dump(ExportData(), context), quitarTablas = false)
            val otro = FullJsonReader.parse(conTabla, expectedLectioSchema = 13, expectedStrengthSchema = 1)
            otro.shouldBeInstanceOf<BackupParse.Failed>()
            otro.refusal.shouldBeInstanceOf<BackupRefusal.BrokenTable>()
            otro.refusal.table shouldBe "summaries"
        }
        withClue("y uno de la v10 con una clave de la v12 dentro de la configuración congelada, por su tabla") {
            val conClave = comoVersion(
                comoV10(FullJson.dump(FullExport.data(), context)),
                version = 10,
                // `comoV10` ya quitó las cinco; se devuelve una sola a los pasos.
                ponerEnConfig = mapOf("steps" to mapOf("justified" to JsonPrimitive(false))),
            )
            leerHoy(conClave).rotaPor() shouldBe "steps"
        }
    }

    "un volcado que hay que subir desde la v10 y trae la sección de la fuerza no es de la v10: se rechaza" {
        // La fuerza llegó con la v11 todavía en lectio.db: ninguna app de la v10 pudo escribir la sección. Es la misma
        // regla que la de las columnas y las tablas de la v11 de arriba, aplicada a la sección (docs/09 G767).
        val conFuerza = comoV10(FullJson.dump(FullExport.data(), context), quitarFuerza = false)

        val leido = FullJsonReader.parse(conFuerza, expectedLectioSchema = 11, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Failed>()
        leido.refusal.shouldBeInstanceOf<BackupRefusal.BrokenTable>()
        leido.refusal.table shouldBe "strength"
    }

    "cualquier otra versión sigue sin subida: se rechaza" {
        // Las subidas existen para la v10, la v11 y la v12, y solo hacia arriba. Una v9, o una versión
        // posterior a la de la app, salen por WrongSchema, como antes.
        val v9 = FullJson.dump(ExportData(), context.copy(lectioSchemaVersion = 9))
        val v14 = FullJson.dump(ExportData(), context.copy(lectioSchemaVersion = 14))
        val v13 = FullJson.dump(ExportData(), context.copy(lectioSchemaVersion = 13))

        FullJsonReader.parse(v9, expectedLectioSchema = 13, expectedStrengthSchema = 1) shouldBe
            BackupParse.Failed(BackupRefusal.WrongSchema(fileVersion = 9, appVersion = 13))
        FullJsonReader.parse(v14, expectedLectioSchema = 13, expectedStrengthSchema = 1) shouldBe
            BackupParse.Failed(BackupRefusal.WrongSchema(fileVersion = 14, appVersion = 13))
        withClue("y una app de la v12 no baja un volcado de la v13") {
            FullJsonReader.parse(v13, expectedLectioSchema = 12, expectedStrengthSchema = 1) shouldBe
                BackupParse.Failed(BackupRefusal.WrongSchema(fileVersion = 13, appVersion = 12))
        }
    }

    "un experimento al que le falta la predicción rompe su tabla, y se dice qué tabla" {
        // Es el sitio por donde se rompe: la predicción va `@Embedded` en cuatro columnas, y un
        // fichero editado a mano o de otra versión se queda sin ellas. Leerlo «como se pueda» las
        // dejaría a su valor por defecto, y una predicción por defecto es indistinguible de una
        // predicción escrita antes de ver los números, que es lo único que el preregistro compra.
        val roto = """
            |{
            |  "exportedAt": "2026-09-24T18:00:00Z",
            |  "appVersionCode": 42,
            |  "lectioSchemaVersion": 8,
            |  "timingSchemaVersion": 1,
            |  "tables": { "experiments": [ { "id": "e1", "name": "¿Me sirve el RSVP?" } ] }
            |}
        """.trimMargin()

        val leido = FullJsonReader.parse(roto, expectedLectioSchema = 8, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Failed>()
        leido.refusal.shouldBeInstanceOf<BackupRefusal.BrokenTable>()
        leido.refusal.table shouldBe "experiments"
    }
})

/** Las columnas que la v11 añadió a tablas que ya había, por tabla del volcado. */
private val COLUMNAS_V11 = mapOf(
    "texts" to setOf("pageMap"),
    "sessions" to setOf("continuedToEnd", "sittingId"),
    "steps" to setOf("continuedToEnd", "sittingId"),
)

/** Las tablas que nacieron con la v11. */
private val TABLAS_V11 = setOf("summaries", "bookQuizzes", "bookQuizItems")

/** Las columnas que la v12 añadió a tablas que ya había, por tabla del volcado. */
private val COLUMNAS_V12 = mapOf(
    "texts" to setOf("series", "seriesIndex"),
    "bookQuizzes" to setOf("scope", "chapterSegmentId"),
)

/** Las que la v12 añadió **dentro** de la configuración congelada (`config`) de cada sesión y de cada paso. */
private val CONFIG_V12 = setOf("lineHeightEm", "justified", "hyphenated", "pageTurnAnimated")

/** [CONFIG_V12] en las dos tablas que la llevan. */
private val TODA_LA_CONFIG_V12 = mapOf("sessions" to CONFIG_V12, "steps" to CONFIG_V12)

/** La que la v13 añadió dentro de la configuración congelada: si se desplazó el texto. */
private val CONFIG_V13 = setOf("continuousScroll")

/** [CONFIG_V13] en las dos tablas que la llevan. */
private val TODA_LA_CONFIG_V13 = mapOf("sessions" to CONFIG_V13, "steps" to CONFIG_V13)

/** [CONFIG_V12] y [CONFIG_V13] en las dos tablas que las llevan: lo que no tenía un volcado de la v11. */
private val TODA_LA_CONFIG_V12_Y_V13 = mapOf("sessions" to CONFIG_V12 + CONFIG_V13, "steps" to CONFIG_V12 + CONFIG_V13)

/** Las tablas que nacieron con la v12. */
private val TABLAS_V12 = setOf("bookmarks", "highlights")

/**
 * La tabla por la que se rechazó el fichero, o null si no se rechazó por una tabla. Se compara solo la
 * tabla: el detalle es un mensaje y no un contrato.
 */
private fun BackupParse.rotaPor(): String? =
    ((this as? BackupParse.Failed)?.refusal as? BackupRefusal.BrokenTable)?.table

/** La configuración congelada sin la página registrada: lo que dejan las subidas desde la v11 en una fila. */
private fun SessionConfigSnapshot.sinRegistrarLaPagina() = copy(
    lineHeightEm = SessionConfigSnapshot.LINE_HEIGHT_NOT_RECORDED,
    justified = null,
    hyphenated = null,
    pageTurnAnimated = null,
    continuousScroll = null,
)

/**
 * Un volcado convertido en el que habría escrito la versión [version]: sin las [columnas] y las [tablas] que
 * ella no tenía, sin las claves de [config] dentro del `config` de cada fila de su tabla, y con su versión.
 * Es la forma fiel de fabricarlo, porque los registros de una versión anterior son los de hoy menos eso, y
 * el escritor escribe siempre todos los campos (`encodeDefaults`).
 *
 * [ponerEnConfig] hace lo contrario, para fabricar un fichero que miente sobre su versión: escribe esas
 * claves dentro del `config` de cada fila de su tabla.
 */
@Suppress("LongParameterList") // las cuatro piezas de una versión del volcado, cada una por su nombre
private fun comoVersion(
    json: String,
    version: Int,
    columnas: Map<String, Set<String>> = emptyMap(),
    tablas: Set<String> = emptySet(),
    config: Map<String, Set<String>> = emptyMap(),
    ponerEnConfig: Map<String, Map<String, JsonPrimitive>> = emptyMap(),
): String {
    val raiz = Json.parseToJsonElement(json).jsonObject
    val nuevas = raiz.getValue("tables").jsonObject
        .filterKeys { it !in tablas }
        .mapValues { (tabla, filas) ->
            val fuera = columnas[tabla].orEmpty()
            val fueraDeConfig = config[tabla].orEmpty()
            val dentroDeConfig = ponerEnConfig[tabla].orEmpty()
            JsonArray(
                filas.jsonArray.map { fila ->
                    val sin = fila.jsonObject.filterKeys { it !in fuera }
                    val cfg = sin["config"] as? JsonObject ?: return@map JsonObject(sin)
                    val nuevaCfg = JsonObject(cfg.filterKeys { it !in fueraDeConfig } + dentroDeConfig)
                    JsonObject(sin + ("config" to nuevaCfg))
                },
            )
        }
    return Json.encodeToString(
        JsonObject.serializer(),
        JsonObject(raiz + ("tables" to JsonObject(nuevas)) + ("lectioSchemaVersion" to JsonPrimitive(version))),
    )
}

/** Un volcado de hoy convertido en el que habría escrito la v12: sin el desplazamiento continuo en `config`. */
private fun comoV12(json: String): String = comoVersion(json, version = 12, config = TODA_LA_CONFIG_V13)

/**
 * Un volcado de hoy convertido en el que habría escrito la v11: primero en el de la v12, y después sin lo
 * que la v11 no tenía. Con [quitarColumnas] o [quitarTablas] a false deja dentro lo de la v12: un fichero
 * que miente sobre su versión.
 */
private fun comoV11(
    json: String,
    quitarColumnas: Boolean = true,
    quitarTablas: Boolean = true,
): String = comoVersion(
    comoV12(json),
    version = 11,
    columnas = if (quitarColumnas) COLUMNAS_V12 else emptyMap(),
    tablas = if (quitarTablas) TABLAS_V12 else emptySet(),
    config = TODA_LA_CONFIG_V12,
)

/**
 * Un volcado de hoy convertido en el que habría escrito la v10: primero en el de la v11, y después sin lo
 * que la v10 no tenía. Con [quitarColumnas] o [quitarTablas] a false deja dentro lo de la v11.
 */
private fun comoV10(
    json: String,
    quitarColumnas: Boolean = true,
    quitarTablas: Boolean = true,
    // Un volcado de la v10 no podía traer la sección de la fuerza (fase 12): el `FullJson.dump` de hoy la escribe
    // siempre, así que para fabricar uno de la v10 hay que quitársela, como le faltaría a uno de verdad. Uno de la v11
    // sí puede traerla: la fuerza llegó con la v11 todavía en la base de la lectura.
    quitarFuerza: Boolean = true,
): String = comoVersion(
    comoV11(json).let { if (quitarFuerza) sinFuerza(it) else it },
    version = 10,
    columnas = if (quitarColumnas) COLUMNAS_V11 else emptyMap(),
    tablas = if (quitarTablas) TABLAS_V11 else emptySet(),
)

private fun sinFuerza(json: String): String =
    Json.encodeToString(JsonObject.serializer(), JsonObject(Json.parseToJsonElement(json).jsonObject - "strength"))

/** [json] leído por una app de hoy: la v13, con la fuerza en su v1. */
private fun leerHoy(json: String) = FullJsonReader.parse(json, expectedLectioSchema = 13, expectedStrengthSchema = 1)
