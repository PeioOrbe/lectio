package app.lectio.feature.bookreader.tools

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Qué apps ofrece el diccionario (G610), con el `PackageManager` de Robolectric: las que aceptan
 * `ACTION_PROCESS_TEXT` sobre texto, **sin las dos Lectio ni el propio paquete**, ordenadas por su nombre; y cómo se
 * les manda el texto. Las apps se dan de alta en el `ShadowPackageManager` con la misma intención que pregunta el
 * código ([ProcessTextApps.queryIntent]); los paquetes de ejemplo son inventados.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ProcessTextAppsTest {
    private val application: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun quitaLasDosLectioYElPropioPaquete() {
        offer("app.lectio.trainer", "Lectio")
        offer("app.lectio.trainer.debug", "Lectio dev")
        offer(application.packageName, "Este mismo paquete")
        offer(DICTIONARY, "Diccionario")
        offer(TRANSLATOR, "Traductor")

        ProcessTextApps.query(application).map { it.packageName } shouldContainExactly listOf(DICTIONARY, TRANSLATOR)
    }

    @Test
    fun sinNingunaAppLaListaEstaVaciaYNoFalla() {
        ProcessTextApps.query(application).shouldBeEmpty()
    }

    @Test
    fun conSoloLasLectioLaListaTambienEstaVacia() {
        offer("app.lectio.trainer", "Lectio")
        offer("app.lectio.trainer.debug", "Lectio dev")

        ProcessTextApps.query(application).shouldBeEmpty()
    }

    @Test
    fun seOrdenanPorSuNombreYNoPorSuPaquete() {
        offer("org.example.zeta", "Atlas")
        offer("org.example.alfa", "Wikcionario")
        offer("org.example.medio", "diccionario de bolsillo")

        ProcessTextApps.query(application).map { it.label } shouldContainExactly
            listOf("Atlas", "diccionario de bolsillo", "Wikcionario")
    }

    @Test
    fun cadaAppLlevaSuComponenteYSuNombre() {
        // el icono puede faltar (la hoja deja el hueco): lo que no puede es tumbar la consulta
        offer(DICTIONARY, "Diccionario", activity = "$DICTIONARY.LookUp")

        val app = ProcessTextApps.query(application).single()

        app.packageName shouldBe DICTIONARY
        app.activityName shouldBe "$DICTIONARY.LookUp"
        app.label shouldBe "Diccionario"
    }

    @Test
    fun laMismaActividadDosVecesSaleUnaSola() {
        offer(DICTIONARY, "Diccionario")
        offer(DICTIONARY, "Diccionario")

        ProcessTextApps.query(application).map { it.packageName } shouldContainExactly listOf(DICTIONARY)
    }

    @Test
    fun laIntencionMandaElTextoDeSoloLecturaASuComponente() {
        val app = ProcessTextApp(DICTIONARY, "$DICTIONARY.LookUp", "Diccionario", icon = null)

        val intent = ProcessTextApps.intentFor(app, "vellorí")

        intent.action shouldBe Intent.ACTION_PROCESS_TEXT
        intent.type shouldBe "text/plain"
        intent.component?.packageName shouldBe DICTIONARY
        intent.component?.className shouldBe "$DICTIONARY.LookUp"
        intent.getStringExtra(Intent.EXTRA_PROCESS_TEXT) shouldBe "vellorí"
        intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false) shouldBe true
    }

    @Test
    fun lanzarDesdeLaAplicacionAbreUnaTareaNueva() {
        val app = ProcessTextApp(DICTIONARY, "$DICTIONARY.LookUp", "Diccionario", icon = null)

        ProcessTextApps.launch(application, app, "adarga") shouldBe true

        val started = shadowOf(application).nextStartedActivity.shouldNotBeNull()
        started.component?.className shouldBe "$DICTIONARY.LookUp"
        started.getStringExtra(Intent.EXTRA_PROCESS_TEXT) shouldBe "adarga"
        (started.flags and Intent.FLAG_ACTIVITY_NEW_TASK) shouldBe Intent.FLAG_ACTIVITY_NEW_TASK
    }

    /** Da de alta una app de [packageName] que acepta un texto, con el nombre [label]. */
    private fun offer(
        packageName: String,
        label: String,
        activity: String = "$packageName.ProcessText",
    ) {
        val info = ResolveInfo().apply {
            nonLocalizedLabel = label
            icon = 0
            activityInfo = ActivityInfo().apply {
                this.packageName = packageName
                name = activity
                exported = true
                applicationInfo = ApplicationInfo().apply { this.packageName = packageName }
                icon = 0
            }
        }
        shadowOf(application.packageManager).addResolveInfoForIntent(ProcessTextApps.queryIntent(), info)
    }

    private companion object {
        const val DICTIONARY = "org.example.dictionary"
        const val TRANSLATOR = "org.example.translator"
    }
}
