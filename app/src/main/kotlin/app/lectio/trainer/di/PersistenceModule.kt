package app.lectio.trainer.di

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.dataStoreFile
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.TimingDatabase
import app.lectio.core.database.dao.AdaptiveDao
import app.lectio.core.database.dao.AnswerDao
import app.lectio.core.database.dao.BlockDao
import app.lectio.core.database.dao.BookQuizDao
import app.lectio.core.database.dao.BookmarkDao
import app.lectio.core.database.dao.DrillDao
import app.lectio.core.database.dao.FatigueDao
import app.lectio.core.database.dao.HighlightDao
import app.lectio.core.database.dao.LevelDao
import app.lectio.core.database.dao.ProfileDao
import app.lectio.core.database.dao.QuestionDao
import app.lectio.core.database.dao.RetentionDao
import app.lectio.core.database.dao.SessionDao
import app.lectio.core.database.dao.SummaryDao
import app.lectio.core.database.dao.TextDao
import app.lectio.core.database.dao.TimingDao
import app.lectio.core.datastore.CorruptionSetAside
import app.lectio.core.datastore.DataStoreSettingsRepository
import app.lectio.core.datastore.UserSettings
import app.lectio.core.datastore.UserSettingsSerializer
import app.lectio.domain.SettingsRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

/**
 * La raíz de la persistencia (docs/02 §1.2), una instancia de cada por proceso: `lectio.db` con el
 * histórico, `timing.db` con las muestras de timing, fuera del respaldo en la nube (docs/03 §5.1),
 * y el DataStore de ajustes.
 */
@Suppress("TooManyFunctions") // un @Provides por DAO: la raíz de la persistencia se lee entera en un sitio
@Module
@InstallIn(SingletonComponent::class)
object PersistenceModule {
    /** Con el reloj de la app: la v5 → v6 y una base nueva escriben instantes (`LectioDatabase.seed`). */
    @Provides
    @Singleton
    fun database(
        @ApplicationContext context: Context,
        clock: Clock,
    ): LectioDatabase = LectioDatabase.build(context, clock)

    @Provides
    fun textDao(db: LectioDatabase): TextDao = db.textDao()

    @Provides
    fun sessionDao(db: LectioDatabase): SessionDao = db.sessionDao()

    @Provides
    fun blockDao(db: LectioDatabase): BlockDao = db.blockDao()

    @Provides
    fun questionDao(db: LectioDatabase): QuestionDao = db.questionDao()

    @Provides
    fun answerDao(db: LectioDatabase): AnswerDao = db.answerDao()

    @Provides
    fun fatigueDao(db: LectioDatabase): FatigueDao = db.fatigueDao()

    @Provides
    fun adaptiveDao(db: LectioDatabase): AdaptiveDao = db.adaptiveDao()

    @Provides
    fun levelDao(db: LectioDatabase): LevelDao = db.levelDao()

    @Provides
    fun profileDao(db: LectioDatabase): ProfileDao = db.profileDao()

    @Provides
    fun drillDao(db: LectioDatabase): DrillDao = db.drillDao()

    @Provides
    fun retentionDao(db: LectioDatabase): RetentionDao = db.retentionDao()

    /**
     * La cola de resúmenes del modelo del PC (`text_summary`, v11). La recibe `RoomSummaryRepository`, que
     * se monta en `:data:sessions` junto a la cola; aquí solo se abre desde la base.
     */
    @Provides
    fun summaryDao(db: LectioDatabase): SummaryDao = db.summaryDao()

    /**
     * El cuestionario del libro (`book_quiz` y `book_quiz_item`, v11). Lo recibe `RoomBookQuizRepository`,
     * también en `:data:sessions`.
     */
    @Provides
    fun bookQuizDao(db: LectioDatabase): BookQuizDao = db.bookQuizDao()

    /**
     * Las marcas del lector cómodo (`bookmark` y `highlight`, v12). Las reciben `RoomBookmarkRepository` y
     * `RoomHighlightRepository`, en `:data:sessions`.
     */
    @Provides
    fun bookmarkDao(db: LectioDatabase): BookmarkDao = db.bookmarkDao()

    @Provides
    fun highlightDao(db: LectioDatabase): HighlightDao = db.highlightDao()

    @Provides
    @Singleton
    fun timingDatabase(@ApplicationContext context: Context): TimingDatabase = TimingDatabase.build(context)

    @Provides
    fun timingDao(db: TimingDatabase): TimingDao = db.timingDao()

    /**
     * Los ajustes, con su manejador de fichero roto: un `user_settings.pb` ilegible se aparta a
     * `user_settings.pb.corrupt` y se sigue con los valores de fábrica, en lugar de tumbar la app en cada
     * arranque (`CorruptionSetAside`). Los valores de fábrica son seguros: el modelo del PC se queda sin
     * dirección y su aviso sin confirmar, y lo medido no cambia, porque cada sesión guarda su configuración
     * congelada. El aviso va a logcat y nunca a la pantalla.
     */
    @Provides
    @Singleton
    fun userSettingsStore(@ApplicationContext context: Context): DataStore<UserSettings> {
        val file = context.dataStoreFile(DataStoreSettingsRepository.FILE_NAME)
        return DataStoreFactory.create(
            serializer = UserSettingsSerializer,
            corruptionHandler = CorruptionSetAside.userSettings(file = file, warn = { Log.w(TAG, it) }),
            produceFile = { file },
        )
    }

    @Provides
    @Singleton
    fun settingsRepository(store: DataStore<UserSettings>): SettingsRepository = DataStoreSettingsRepository(store)

    private const val TAG = "LectioSettings"
}
