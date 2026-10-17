package app.lectio.data.strength.remote.di

import android.content.Context
import app.lectio.data.strength.remote.OkHttpStrengthPcLink
import app.lectio.domain.strength.StrengthPcLink
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Qualifier
import javax.inject.Singleton

/**
 * El enlace con el PC de la fuerza en el grafo (fase 12, contrato de la capa B, §4.2; G745), y desde la capa E (G769)
 * la carpeta donde descarga los clips. Los casos de uso que lo usan, y que deciden qué se manda y cuándo, son de
 * `:domain` y se montan en `:app` (`StrengthModule`).
 *
 * `@Singleton` porque el enlace tiene **un solo cliente** de OkHttp para toda la app, con su reserva de conexiones y
 * sus hilos: uno por quien lo pida los multiplicaría. Y entrar en el grafo es lo que mete `INTERNET` en el manifiesto
 * fusionado desde este módulo (regla 7): hasta que `:app` dependa de él, el permiso no llega por aquí.
 */
@Module
@InstallIn(SingletonComponent::class)
object StrengthRemoteModule {
    @Provides
    @Singleton
    fun strengthPcLink(@StrengthClipCache clipsDirectory: File): StrengthPcLink = OkHttpStrengthPcLink(clipsDirectory)

    /**
     * `cacheDir/strength-clips/` (capa E, G769): donde se descarga un clip para verlo. **En la caché, a propósito**:
     * los clips viven en el PC (encargo §3), así que la tableta no guarda ninguno —quien lo pide lo borra al salir—, y
     * lo que quede de una app que murió viendo uno lo puede purgar el sistema; tampoco entra en Auto Backup. Se crea al
     * bajar el primero.
     */
    @Provides
    @StrengthClipCache
    fun clipCache(@ApplicationContext context: Context): File = File(context.cacheDir, CLIP_CACHE_DIRECTORY)

    private const val CLIP_CACHE_DIRECTORY = "strength-clips"
}

/** La carpeta de la caché donde el enlace descarga los clips ([StrengthRemoteModule.clipCache]). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class StrengthClipCache
