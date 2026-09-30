package app.lectio.core.datastore

import app.lectio.core.model.AppThemeMode
import app.lectio.core.model.EyeDistanceLimits
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.TimingModeId
import app.lectio.core.model.UserPreferences
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.of
import io.kotest.property.arbitrary.orNull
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
