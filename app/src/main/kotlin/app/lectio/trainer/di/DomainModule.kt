package app.lectio.trainer.di

import android.content.Context
import app.lectio.core.ui.presentation.installedVersionCode
import app.lectio.domain.IdSource
import app.lectio.domain.ImportPastedText
import app.lectio.domain.NanoTimeSeedSource
import app.lectio.domain.PrepareReading
import app.lectio.domain.RecordBlock
import app.lectio.domain.RecordConventionalBlock
import app.lectio.domain.SeedSource
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextRepository
import app.lectio.domain.UuidIdSource
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.SpanishFrequencyList
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.tracking.api.GazeSource
import app.lectio.tracking.api.NoOpGazeSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

/**
 * Los casos de uso del dominio, que es Kotlin puro y no lleva anotaciones de inyección: se
 * construyen aquí, con sus puertos ya resueltos por los módulos de data/.
 */
@Module
@InstallIn(SingletonComponent::class)
object DomainModule {
    @Provides
    @Singleton
    fun clock(): Clock = Clock.systemUTC()

    @Provides
    fun ids(): IdSource = UuidIdSource

    @Provides
    fun seeds(): SeedSource = NanoTimeSeedSource

    /** Solo español en la v1 (docs/07 §10), con la lista de frecuencias de P7 (`THIRD_PARTY.md`). */
    @Provides
    @Singleton
    fun languageProfile(): LanguageProfile = SpanishProfile(SpanishFrequencyList.load())

    /** La fuente de mirada de docs/08 §5.1: hasta la fase 10, ninguna. */
    @Provides
    fun gazeSource(): GazeSource = NoOpGazeSource

    @Provides
    fun importPastedText(
        texts: TextRepository,
        settings: SettingsRepository,
        profile: LanguageProfile,
        clock: Clock,
        ids: IdSource,
    ): ImportPastedText = ImportPastedText(texts, settings, profile, clock, ids)

    @Provides
    fun prepareReading(
        texts: TextRepository,
        settings: SettingsRepository,
        profile: LanguageProfile,
        seeds: SeedSource,
    ): PrepareReading = PrepareReading(texts, settings, profile, seeds)

    @Provides
    fun recordBlock(
        sessions: SessionRepository,
        ids: IdSource,
        clock: Clock,
    ): RecordBlock = RecordBlock(sessions, ids, clock)

    @Provides
    fun recordConventionalBlock(
        sessions: SessionRepository,
        ids: IdSource,
        clock: Clock,
    ): RecordConventionalBlock = RecordConventionalBlock(sessions, ids, clock)

    /** Con la versión instalada, que cierra al retomar las sesiones abiertas con otra (docs/02 §7.2). */
    @Provides
    fun sessionLifecycle(
        sessions: SessionRepository,
        clock: Clock,
        ids: IdSource,
        @ApplicationContext context: Context,
    ): SessionLifecycle = SessionLifecycle(sessions, clock, ids, installedVersionCode(context))
}
