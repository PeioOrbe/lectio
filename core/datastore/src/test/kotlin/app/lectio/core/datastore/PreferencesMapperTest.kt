package app.lectio.core.datastore

import app.lectio.core.model.AppThemeMode
import app.lectio.core.model.EyeDistanceLimits
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.TimingModeId
import app.lectio.core.model.UserPreferences
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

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

    // Fase 6 (docs/fase-6-diseno.md §8): el grupo 90
    "la distancia ojo-pantalla y la sesión por defecto van y vuelven tal cual, también las incoherentes" {
        checkAll(seeded, Arb.int(), Arb.enum<SessionPlanKind>()) { cm, kind ->
            val prefs = UserPreferences(eyeDistanceCm = cm, defaultSessionKind = kind)
            PreferencesMapper.toPreferences(PreferencesMapper.toProto(prefs)) shouldBe prefs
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
        SessionPlanKind.entries.forEach { kind ->
            PreferencesMapper.toProto(UserPreferences(defaultSessionKind = kind)).defaultSessionKindValue shouldBe
                kind.ordinal + 1
        }
        PreferencesMapper.toPreferences(userSettings { defaultSessionKindValue = 99 }).defaultSessionKind shouldBe
            SessionPlanKind.FULL
        PreferencesMapper.toPreferences(userSettings { defaultSessionKind = SessionKindProto.SESSION_KIND_UNSPECIFIED })
            .defaultSessionKind shouldBe SessionPlanKind.FULL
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
