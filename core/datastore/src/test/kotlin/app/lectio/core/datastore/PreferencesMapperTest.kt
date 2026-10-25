package app.lectio.core.datastore

import app.lectio.core.model.AppThemeMode
import app.lectio.core.model.ComfortLimits
import app.lectio.core.model.ComfortMargins
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.EyeDistanceLimits
import app.lectio.core.model.FontFamilyId
import app.lectio.core.model.PageTurnMode
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.TimingModeId
import app.lectio.core.model.UserPreferences
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.float
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.of
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.set
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant

/**
 * Las pruebas de propiedad llevan su semilla explícita: en los módulos de Android no la fija el
 * build, como en los de JVM (CLAUDE.md: nada de aleatoriedad sin semilla).
 */
private val seeded = PropTestConfig(seed = 20_260_918)

class PreferencesMapperTest : StringSpec({
    "un Proto vacío da los valores por defecto de UserPreferences" {
        PreferencesMapper.toPreferences(UserSettings.getDefaultInstance()) shouldBe UserPreferences()
    }

    "ida y vuelta sin pérdidas, también con los valores a cero" {
        checkAll(
            seeded,
            Arb.int(0..900),
            Arb.enum<TimingModeId>(),
            Arb.double(0.0, 1.0, includeNaNs = false),
            Arb.enum<ReaderTheme>(),
            Arb.enum<AppThemeMode>(),
            Arb.boolean(),
            Arb.int(100..900).orNull(),
        ) { wpm, mode, proportion, theme, appTheme, flag, pacer ->
            val prefs = UserPreferences(
                defaultWpm = wpm,
                timingMode = mode,
                orpProportion = proportion,
                orpCustomOffset = 0,
                letterSpacingEm = 0f,
                readerTheme = theme,
                appThemeMode = appTheme,
                orpEnabled = flag,
                hapticsEnabled = !flag,
                pacerWpm = pacer,
                numberExtraMillis = wpm / 10,
                questionTypeWeights = QuestionType.entries.associateWith { proportion + it.ordinal },
                chunkMinWords = wpm,
                chunkMaxWords = wpm * 2,
            )
            PreferencesMapper.toPreferences(PreferencesMapper.toProto(prefs)) shouldBe prefs
        }
    }

    "el tamaño de trozo va y vuelve tal cual, también el incoherente: coherent() es de quien lo lee" {
        checkAll(seeded, Arb.int(), Arb.int()) { min, max ->
            val prefs = UserPreferences(chunkMinWords = min, chunkMaxWords = max)
            val back = PreferencesMapper.toPreferences(PreferencesMapper.toProto(prefs))
            back.chunkMinWords shouldBe min
            back.chunkMaxWords shouldBe max
        }
    }

    "un Proto de antes de la fase 2, sin tamaño de trozo, da 400 y 600 palabras (docs/10 §68d)" {
        val old = PreferencesMapper.toProto(UserPreferences()).toBuilder()
            .clearChunkMinWords()
            .clearChunkMaxWords()
            .build()
        old.hasChunkMinWords().shouldBeFalse()
        val prefs = PreferencesMapper.toPreferences(old)
        prefs.chunkMinWords shouldBe 400
        prefs.chunkMaxWords shouldBe 600
    }

    "un tamaño de trozo guardado a 0 se lee como 0, no como el valor por defecto" {
        val proto = userSettings {
            chunkMinWords = 0
            chunkMaxWords = 0
        }
        val prefs = PreferencesMapper.toPreferences(proto)
        prefs.chunkMinWords shouldBe 0
        prefs.chunkMaxWords shouldBe 0
    }

    // Fase 6 (docs/07 §9): el grupo 90
    "la distancia ojo-pantalla y la sesión por defecto van y vuelven tal cual, también las incoherentes" {
        // La sesión por defecto solo puede ser la completa o la corta: es lo que «Entrenar» ofrece
        // (docs/07 §7 y §9) y lo único que el proto sabe guardar. Las demás clases de sesión —las de la
        // fase 8 y la lectura de un texto— no son una preferencia posible, y se guardan como la completa:
        // la misma coerción que hace `UserPreferences.coherent()`, y no una pérdida silenciosa.
        checkAll(seeded, Arb.int(), Arb.of(SessionPlanKind.FULL, SessionPlanKind.SHORT)) { cm, kind ->
            val prefs = UserPreferences(eyeDistanceCm = cm, defaultSessionKind = kind)
            PreferencesMapper.toPreferences(PreferencesMapper.toProto(prefs)) shouldBe prefs
        }
        checkAll(seeded, Arb.enum<SessionPlanKind>()) { kind ->
            val vuelta = PreferencesMapper.toPreferences(
                PreferencesMapper.toProto(UserPreferences(defaultSessionKind = kind)),
            ).defaultSessionKind
            val esperado = if (kind == SessionPlanKind.SHORT) SessionPlanKind.SHORT else SessionPlanKind.FULL
            withClue("$kind vuelve como $esperado") { vuelta shouldBe esperado }
        }
    }

    "el corpus primero va y vuelve, y un Proto de antes del ajuste deja los propios primero" {
        listOf(true, false).forEach { on ->
            val prefs = UserPreferences(trainingCorpusFirst = on)
            PreferencesMapper.toPreferences(PreferencesMapper.toProto(prefs)) shouldBe prefs
        }
        withClue("G934: ausente es el orden de siempre") {
            PreferencesMapper.toPreferences(userSettings { }).trainingCorpusFirst.shouldBeFalse()
        }
    }

    "el libro de entrenamiento va y vuelve tal cual, y sin elegir sigue sin elegir y no se escribe" {
        checkAll(seeded, Arb.string(0..40).orNull()) { id ->
            val prefs = UserPreferences(trainingTextId = id)
            PreferencesMapper.toPreferences(PreferencesMapper.toProto(prefs)) shouldBe prefs
        }
        PreferencesMapper.toProto(UserPreferences()).hasTrainingTextId().shouldBeFalse()
        withClue("un Proto de antes del menú del libro: sin elegir") {
            PreferencesMapper.toPreferences(userSettings { }).trainingTextId shouldBe null
        }
    }

    "un Proto de antes de la fase 6 da la distancia sin introducir y la sesión completa" {
        val old = PreferencesMapper.toProto(
            UserPreferences(eyeDistanceCm = 40, defaultSessionKind = SessionPlanKind.SHORT),
        )
            .toBuilder()
            .clearEyeDistanceCm()
            .clearDefaultSessionKind()
            .build()
        old.hasEyeDistanceCm().shouldBeFalse()
        old.hasDefaultSessionKind().shouldBeFalse()
        val prefs = PreferencesMapper.toPreferences(old)
        prefs.eyeDistanceCm shouldBe EyeDistanceLimits.NOT_ENTERED
        prefs.defaultSessionKind shouldBe SessionPlanKind.FULL
    }

    "una distancia guardada a 0 se lee como 0, sin introducir, y una de 35 como 35" {
        PreferencesMapper.toPreferences(userSettings { eyeDistanceCm = 0 }).eyeDistanceCm shouldBe 0
        PreferencesMapper.toPreferences(userSettings { eyeDistanceCm = 35 }).eyeDistanceCm shouldBe 35
    }

    "la sesión por defecto se guarda por ordinal + 1, y un número que no conoce da la completa" {
        // Solo las dos que pueden serlo; las demás dan la completa, que es el número 1.
        listOf(SessionPlanKind.FULL, SessionPlanKind.SHORT).forEach { kind ->
            PreferencesMapper.toProto(UserPreferences(defaultSessionKind = kind)).defaultSessionKindValue shouldBe
                kind.ordinal + 1
        }
        withClue("una clase de sesión que no se puede elegir en Ajustes se guarda como la completa") {
            listOf(SessionPlanKind.READING, SessionPlanKind.EXPERIMENT, SessionPlanKind.TRANSFER).forEach { kind ->
                PreferencesMapper.toProto(UserPreferences(defaultSessionKind = kind))
                    .defaultSessionKindValue shouldBe SessionPlanKind.FULL.ordinal + 1
            }
        }
        PreferencesMapper.toPreferences(userSettings { defaultSessionKindValue = 99 }).defaultSessionKind shouldBe
            SessionPlanKind.FULL
        PreferencesMapper.toPreferences(userSettings { defaultSessionKind = SessionKindProto.SESSION_KIND_UNSPECIFIED })
            .defaultSessionKind shouldBe SessionPlanKind.FULL
    }

    // Fase 7 (docs/06 §7, docs/10 §94b y §96d): el grupo 100, la retención diferida
    "las sondas diferidas, la hora y las dos marcas van y vuelven tal cual, también las incoherentes" {
        // Cualquier epoch millis, también uno negativo: la ida y vuelta de un instante es exacta al
        // milisegundo en todo el rango, y una fecha anterior a 1970 no es un caso imposible de leer.
        val instants = Arb.long().map(Instant::ofEpochMilli)
        checkAll(
            seeded,
            Arb.boolean(),
            Arb.int(-5..30).orNull(), // también horas imposibles: recortarlas es de coherent(), no de aquí
            instants.orNull(),
            instants.orNull(),
        ) { enabled, hour, disabledAt, countedFrom ->
            val prefs = UserPreferences(
                deferredRetentionEnabled = enabled,
                deferredRetentionNotificationHour = hour,
                deferredRetentionAutoDisabledAt = disabledAt,
                deferredRetentionSkipsCountedFrom = countedFrom,
            )
            PreferencesMapper.toPreferences(PreferencesMapper.toProto(prefs)) shouldBe prefs
        }
    }

    "un Proto de antes de la fase 7 deja las sondas diferidas activadas, sin aviso y sin marcas" {
        val stamp = Instant.ofEpochMilli(1_700_000_000_000)
        val old = PreferencesMapper.toProto(
            UserPreferences(
                deferredRetentionEnabled = false,
                deferredRetentionNotificationHour = 9,
                deferredRetentionAutoDisabledAt = stamp,
                deferredRetentionSkipsCountedFrom = stamp,
            ),
        )
            .toBuilder()
            .clearDeferredRetentionEnabled()
            .clearDeferredRetentionNotificationHour()
            .clearDeferredRetentionAutoDisabledAtMillis()
            .clearDeferredRetentionSkipsCountedFromMillis()
            .build()
        old.hasDeferredRetentionEnabled().shouldBeFalse()
        val prefs = PreferencesMapper.toPreferences(old)
        prefs.deferredRetentionEnabled shouldBe true
        prefs.deferredRetentionNotificationHour shouldBe null
        prefs.deferredRetentionAutoDisabledAt shouldBe null
        prefs.deferredRetentionSkipsCountedFrom shouldBe null
    }

    "unas sondas apagadas se leen apagadas, y no con el «activadas» por defecto" {
        PreferencesMapper.toPreferences(userSettings { deferredRetentionEnabled = false })
            .deferredRetentionEnabled shouldBe false
    }

    // Lo que distingue «ausente» de «vale 0» en este grupo: medianoche es una hora que alguien puede
    // elegir y el 1 de enero de 1970 es una fecha. Leer cualquiera de las dos como «no hay» haría que
    // Ajustes contara que la app apagó las sondas hace medio siglo.
    "medianoche es una hora y 1970 es una fecha: ninguna se lee como «no hay»" {
        val proto = userSettings {
            deferredRetentionNotificationHour = 0
            deferredRetentionAutoDisabledAtMillis = 0L
            deferredRetentionSkipsCountedFromMillis = 0L
        }
        val prefs = PreferencesMapper.toPreferences(proto)
        prefs.deferredRetentionNotificationHour shouldBe 0
        prefs.deferredRetentionAutoDisabledAt shouldBe Instant.EPOCH
        prefs.deferredRetentionSkipsCountedFrom shouldBe Instant.EPOCH
    }

    // Fase 9 (docs/10 §145–§148): el grupo 110, el modelo del PC
    "un Proto vacío no tiene servidor, usa qwen3.5:9b y no tiene host aceptado ni fecha de confirmación" {
        val prefs = PreferencesMapper.toPreferences(UserSettings.getDefaultInstance())
        prefs.remoteLlmServerUrl shouldBe ""
        prefs.remoteLlmModel shouldBe "qwen3.5:9b"
        prefs.remoteLlmAcceptedHost shouldBe ""
        prefs.remoteLlmAcceptedAt shouldBe null
    }

    "el modelo del PC va y vuelve sin pérdidas: https, un modelo con ':' y '/', un host IPv6 entre corchetes" {
        val prefs = UserPreferences(
            remoteLlmEnabled = true,
            remoteLlmServerUrl = "https://ollama.example.com:8443",
            remoteLlmModel = "hf.co/bartowski/Qwen3-8B-GGUF:Q4_K_M",
            remoteLlmAcceptedHost = "[::1]:11434",
            remoteLlmAcceptedAt = Instant.parse("2026-09-30T18:42:07.123Z"),
        )
        val back = PreferencesMapper.toPreferences(PreferencesMapper.toProto(prefs))
        back.remoteLlmServerUrl shouldBe "https://ollama.example.com:8443"
        back.remoteLlmModel shouldBe "hf.co/bartowski/Qwen3-8B-GGUF:Q4_K_M"
        back.remoteLlmAcceptedHost shouldBe "[::1]:11434"
        back.remoteLlmAcceptedAt shouldBe Instant.parse("2026-09-30T18:42:07.123Z")
        back shouldBe prefs
    }

    "el modelo del PC va y vuelve tal cual, también lo que coherent() arreglaría" {
        // Direcciones sin normalizar, modelos en blanco y un host aceptado con el interruptor apagado:
        // arreglarlos es de coherent(), que es de quien lee (docs/10 §147b), no de la traducción.
        val texts = Arb.choice(
            Arb.of(
                "",
                "   ",
                "192.168.1.20",
                "http://10.0.2.2:11434/",
                "http://portátil-de-ñandú.local:11434",
                "qwen3.5:9b",
                "192.168.1.20:11434",
            ),
            Arb.string(0..60, "abcxyzñáéíóúü0123456789:/.-_[]@ ¿?"),
        )
        val instants = Arb.long().map(Instant::ofEpochMilli)
        checkAll(seeded, Arb.boolean(), texts, texts, texts, instants.orNull()) { enabled, url, model, host, at ->
            val prefs = UserPreferences(
                remoteLlmEnabled = enabled,
                remoteLlmServerUrl = url,
                remoteLlmModel = model,
                remoteLlmAcceptedHost = host,
                remoteLlmAcceptedAt = at,
            )
            PreferencesMapper.toPreferences(PreferencesMapper.toProto(prefs)) shouldBe prefs
        }
    }

    "un Proto de antes de la fase 9 no tiene servidor ni host aceptado, usa qwen3.5:9b y nunca se confirmó" {
        val old = PreferencesMapper.toProto(
            UserPreferences(
                remoteLlmEnabled = true,
                remoteLlmServerUrl = "http://192.168.1.20:11434",
                remoteLlmModel = "llama3.2:3b",
                remoteLlmAcceptedHost = "192.168.1.20:11434",
                remoteLlmAcceptedAt = Instant.ofEpochMilli(1_790_000_000_000),
            ),
        )
            .toBuilder()
            .clearRemoteLlmServerUrl()
            .clearRemoteLlmModel()
            .clearRemoteLlmAcceptedHost()
            .clearRemoteLlmAcceptedAtMillis()
            .build()
        old.hasRemoteLlmServerUrl().shouldBeFalse()
        old.hasRemoteLlmModel().shouldBeFalse()
        old.hasRemoteLlmAcceptedHost().shouldBeFalse()
        old.hasRemoteLlmAcceptedAtMillis().shouldBeFalse()
        val prefs = PreferencesMapper.toPreferences(old)
        prefs.remoteLlmServerUrl shouldBe ""
        prefs.remoteLlmModel shouldBe "qwen3.5:9b"
        prefs.remoteLlmAcceptedHost shouldBe ""
        prefs.remoteLlmAcceptedAt shouldBe null
    }

    "los tres textos del modelo del PC se escriben siempre, y la confirmación solo si la hubo" {
        // "" ya dice «sin servidor» o «ninguno aceptado»: no hay null que omitir. La fecha sí se omite,
        // porque en el fichero su ausencia es la única forma de decir «nunca se confirmó».
        val proto = PreferencesMapper.toProto(UserPreferences())
        proto.hasRemoteLlmServerUrl().shouldBeTrue()
        proto.hasRemoteLlmModel().shouldBeTrue()
        proto.hasRemoteLlmAcceptedHost().shouldBeTrue()
        proto.hasRemoteLlmAcceptedAtMillis().shouldBeFalse()
        PreferencesMapper.toProto(UserPreferences(remoteLlmAcceptedAt = Instant.ofEpochMilli(1_790_000_000_000)))
            .remoteLlmAcceptedAtMillis shouldBe 1_790_000_000_000
    }

    // El `since` de lo que se envía al PC: un «nunca» leído como 1970 enviaría todo lo leído antes de
    // encender la función, que es justo lo que no se envía; y un 1970 guardado es una fecha, no un «nunca».
    "una confirmación ausente es null y una guardada a 0 es 1970: ninguna se lee como la otra" {
        PreferencesMapper.toPreferences(userSettings { remoteLlmEnabled = true }).remoteLlmAcceptedAt shouldBe null
        PreferencesMapper.toPreferences(userSettings { remoteLlmAcceptedAtMillis = 0L })
            .remoteLlmAcceptedAt shouldBe Instant.EPOCH
    }

    // Fase 11 (G589 y G615): el grupo 120, el lector cómodo, y el 130, la carpeta vigilada
    "un Proto vacío da el lector cómodo de fábrica y ninguna carpeta vigilada" {
        val prefs = PreferencesMapper.toPreferences(UserSettings.getDefaultInstance())
        prefs.comfort shouldBe ComfortPreferences()
        prefs.comfort.theme shouldBe ReaderTheme.SEPIA
        prefs.comfort.font shouldBe FontFamilyId.LITERATA
        prefs.comfort.margins shouldBe ComfortMargins.MEDIUM
        prefs.watchedFolderUri shouldBe ""
        prefs.watchedFolderSeen shouldBe emptySet()
    }

    "el lector cómodo y la carpeta vigilada van y vuelven tal cual, también lo que coherent() arreglaría" {
        // Letras que no se ofrecen y tamaños o interlineados fuera de lo ofrecido: recortarlos es de
        // coherent(), que es de quien lee, no de la traducción. Sin NaN, que no es igual a sí mismo.
        val fonts = Arb.choice(
            Arb.of(ComfortLimits.FONTS + listOf(FontFamilyId.ATKINSON_HYPERLEGIBLE_MONO, "", "GEORGIA")),
            Arb.string(0..20, "abcxyzñáéíóúü0123456789:/.-_ "),
        )
        val documentIds = Arb.set(Arb.string(0..40, "abcñ0123456789:/%-_. «»—¿?"), 0..6)
        checkAll(
            seeded,
            Arb.enum<ReaderTheme>(),
            fonts,
            Arb.float(-10f..80f, includeNaNs = false),
            Arb.float(0f..4f, includeNaNs = false),
            Arb.enum<ComfortMargins>(),
            Arb.enum<PageTurnMode>(),
            Arb.boolean(),
            Arb.string(0..80, "content:/%ABCabcñ0123456789.-_"),
            documentIds,
        ) { theme, font, size, lineHeight, margins, turn, flag, uri, seen ->
            val prefs = UserPreferences(
                comfort = ComfortPreferences(
                    theme = theme,
                    font = font,
                    fontSizeSp = size,
                    lineHeightEm = lineHeight,
                    margins = margins,
                    justified = flag,
                    hyphenated = !flag,
                    pageTurn = turn,
                    pageAnimation = flag,
                    volumeKeys = !flag,
                ),
                watchedFolderUri = uri,
                watchedFolderSeen = seen,
            )
            PreferencesMapper.toPreferences(PreferencesMapper.toProto(prefs)) shouldBe prefs
        }
    }

    // La correspondencia de los márgenes está escrita a mano (G433): cada valor del enum de Kotlin tiene
    // su valor en el proto, nombrado y no deducido del orden.
    "cada margen del lector cómodo se guarda con su valor del proto y vuelve como el mismo" {
        val expected = mapOf(
            ComfortMargins.NARROW to ComfortMarginsProto.COMFORT_MARGINS_NARROW,
            ComfortMargins.MEDIUM to ComfortMarginsProto.COMFORT_MARGINS_MEDIUM,
            ComfortMargins.WIDE to ComfortMarginsProto.COMFORT_MARGINS_WIDE,
        )
        checkAll(seeded, Arb.enum<ComfortMargins>()) { margins ->
            val proto = PreferencesMapper.toProto(UserPreferences(comfort = ComfortPreferences(margins = margins)))
            withClue(margins) {
                proto.comfortMargins shouldBe expected.getValue(margins)
                PreferencesMapper.toPreferences(proto).comfort.margins shouldBe margins
            }
        }
        withClue("el sin especificar y un número que no conoce dan el de fábrica, no un margen inventado") {
            PreferencesMapper.toPreferences(
                userSettings { comfortMargins = ComfortMarginsProto.COMFORT_MARGINS_UNSPECIFIED },
            ).comfort.margins shouldBe ComfortMargins.MEDIUM
            PreferencesMapper.toPreferences(userSettings { comfortMarginsValue = 99 }).comfort.margins shouldBe
                ComfortMargins.MEDIUM
        }
    }

    // Como los márgenes (G433), y por lo mismo: cada modo de pasar página tiene su valor del proto, nombrado y
    // no deducido del orden, y lo que el proto no sabe decir se lee como pasar página, lo de fábrica (v13).
    "cada modo de pasar página del lector cómodo se guarda con su valor del proto y vuelve como el mismo" {
        val expected = mapOf(
            PageTurnMode.PAGES to (ComfortPageTurnProto.COMFORT_PAGE_TURN_PAGES to 1),
            PageTurnMode.SCROLL to (ComfortPageTurnProto.COMFORT_PAGE_TURN_SCROLL to 2),
        )
        withClue("un modo nuevo necesita su fila aquí, con el número que le dé el proto") {
            expected.keys shouldBe PageTurnMode.entries.toSet()
        }
        expected.forEach { (mode, stored) ->
            val (value, number) = stored
            withClue(mode) {
                val proto = PreferencesMapper.toProto(UserPreferences(comfort = ComfortPreferences(pageTurn = mode)))
                proto.comfortPageTurn shouldBe value
                proto.comfortPageTurnValue shouldBe number
                val back = PreferencesMapper.toPreferences(userSettings { comfortPageTurnValue = number })
                back.comfort.pageTurn shouldBe mode
            }
        }
        withClue("el sin especificar y un número que no conoce dan pasar página, no un modo inventado") {
            PreferencesMapper.toPreferences(
                userSettings { comfortPageTurn = ComfortPageTurnProto.COMFORT_PAGE_TURN_UNSPECIFIED },
            ).comfort.pageTurn shouldBe PageTurnMode.PAGES
            PreferencesMapper.toPreferences(userSettings { comfortPageTurnValue = 99 }).comfort.pageTurn shouldBe
                PageTurnMode.PAGES
        }
    }

    // Hallazgo A13 de la revisión de la capa A. El tema viaja por `ordinal + 1` en las dos direcciones, así que
    // comparar el número del cómodo con el del lector, o la ida con la vuelta, es comparar la correspondencia
    // consigo misma: si se intercalara un tema en `ReaderTheme`, las dos se moverían juntas y seguirían en verde
    // mientras un `comfort_theme = 3` ya guardado se leería como otro tema. Aquí cada tema está atado a mano a
    // su valor y a su número del proto (`user_settings.proto`), en los dos campos y en las dos direcciones.
    "cada tema se guarda con su número escrito del proto, en el lector y en el lector cómodo, y vuelve igual" {
        val expected = mapOf(
            ReaderTheme.DARK to (ReaderThemeProto.READER_DARK to 1),
            ReaderTheme.LIGHT to (ReaderThemeProto.READER_LIGHT to 2),
            ReaderTheme.SEPIA to (ReaderThemeProto.READER_SEPIA to 3),
            ReaderTheme.HIGH_CONTRAST to (ReaderThemeProto.READER_HIGH_CONTRAST to 4),
        )
        withClue("un tema nuevo necesita su fila aquí, con el número que le dé el proto") {
            expected.keys shouldBe ReaderTheme.entries.toSet()
        }
        expected.forEach { (theme, stored) ->
            val (value, number) = stored
            withClue(theme) {
                val proto = PreferencesMapper.toProto(
                    UserPreferences(readerTheme = theme, comfort = ComfortPreferences(theme = theme)),
                )
                proto.comfortTheme shouldBe value
                proto.comfortThemeValue shouldBe number
                proto.readerTheme shouldBe value
                proto.readerThemeValue shouldBe number
                PreferencesMapper.toPreferences(userSettings { comfortThemeValue = number }).comfort.theme shouldBe
                    theme
                PreferencesMapper.toPreferences(userSettings { readerThemeValue = number }).readerTheme shouldBe theme
            }
        }
    }

    "el tema del lector cómodo no toca el del lector, y un número que no conoce da el de fábrica" {
        checkAll(seeded, Arb.enum<ReaderTheme>(), Arb.enum<ReaderTheme>()) { reader, comfort ->
            val prefs = UserPreferences(readerTheme = reader, comfort = ComfortPreferences(theme = comfort))
            val back = PreferencesMapper.toPreferences(PreferencesMapper.toProto(prefs))
            withClue("$reader, $comfort") {
                back.readerTheme shouldBe reader
                back.comfort.theme shouldBe comfort
            }
        }
        PreferencesMapper.toPreferences(userSettings { comfortThemeValue = 99 }).comfort.theme shouldBe
            ReaderTheme.SEPIA
    }

    "un Proto de antes de la fase 11 da el lector cómodo de fábrica y ninguna carpeta vigilada" {
        val old = PreferencesMapper.toProto(
            UserPreferences(
                comfort = ComfortPreferences(
                    theme = ReaderTheme.DARK,
                    font = FontFamilyId.SYSTEM,
                    fontSizeSp = 28f,
                    lineHeightEm = 1.4f,
                    margins = ComfortMargins.WIDE,
                    justified = false,
                    hyphenated = false,
                    pageTurn = PageTurnMode.SCROLL,
                    pageAnimation = false,
                    volumeKeys = true,
                ),
                watchedFolderUri = "content://com.android.externalstorage.documents/tree/primary%3ALibros",
                watchedFolderSeen = setOf("primary:Libros/a.epub"),
            ),
        )
            .toBuilder()
            .clearComfortTheme()
            .clearComfortFont()
            .clearComfortFontSizeSp()
            .clearComfortLineHeightEm()
            .clearComfortMargins()
            .clearComfortJustified()
            .clearComfortHyphenated()
            .clearComfortPageTurn()
            .clearComfortPageAnimation()
            .clearComfortVolumeKeys()
            .clearWatchedFolderUri()
            .clearWatchedFolderSeen()
            .build()
        old.hasComfortTheme().shouldBeFalse()
        old.hasComfortMargins().shouldBeFalse()
        old.hasComfortPageTurn().shouldBeFalse()
        old.hasWatchedFolderUri().shouldBeFalse()
        old.watchedFolderSeenCount shouldBe 0
        val prefs = PreferencesMapper.toPreferences(old)
        prefs.comfort shouldBe ComfortPreferences()
        prefs.watchedFolderUri shouldBe ""
        prefs.watchedFolderSeen shouldBe emptySet()
        withClue("y lo de antes de la fase 11 sigue donde estaba") {
            prefs shouldBe UserPreferences()
        }
    }

    // Ausente es el de fábrica; un false o un 0 guardados son lo que se guardó, como en los grupos anteriores.
    "un interruptor cómodo apagado se lee apagado, y no con el «encendido» de fábrica" {
        val prefs = PreferencesMapper.toPreferences(
            userSettings {
                comfortJustified = false
                comfortHyphenated = false
                comfortPageAnimation = false
            },
        )
        prefs.comfort.justified shouldBe false
        prefs.comfort.hyphenated shouldBe false
        prefs.comfort.pageAnimation shouldBe false
        PreferencesMapper.toPreferences(userSettings { comfortFontSizeSp = 0f }).comfort.fontSizeSp shouldBe 0f
    }

    "lo visto de la carpeta se escribe ordenado: el mismo conjunto da siempre el mismo fichero" {
        val a = PreferencesMapper.toProto(UserPreferences(watchedFolderSeen = linkedSetOf("c", "a", "b")))
        val b = PreferencesMapper.toProto(UserPreferences(watchedFolderSeen = linkedSetOf("b", "c", "a")))
        a.watchedFolderSeenList shouldBe listOf("a", "b", "c")
        a.toByteArray().toList() shouldBe b.toByteArray().toList()
        withClue("y un identificador repetido en el fichero se lee una vez") {
            PreferencesMapper.toPreferences(
                userSettings { watchedFolderSeen.addAll(listOf("x", "x", "y")) },
            ).watchedFolderSeen shouldBe setOf("x", "y")
        }
    }

    "un peso de pregunta que falta toma el valor por defecto" {
        val proto = userSettings { questionTypeWeights.put(QuestionType.LITERAL.name, 2.0) }
        val weights = PreferencesMapper.toPreferences(proto).questionTypeWeights
        weights.getValue(QuestionType.LITERAL) shouldBe 2.0
        weights.getValue(QuestionType.MAIN_IDEA) shouldBe 1.5
    }

    "el serializador guarda y lee el mismo Proto" {
        val proto = PreferencesMapper.toProto(UserPreferences(defaultWpm = 420))
        val bytes = ByteArrayOutputStream().also { UserSettingsSerializer.writeTo(proto, it) }.toByteArray()
        UserSettingsSerializer.readFrom(ByteArrayInputStream(bytes)) shouldBe proto
    }
})
