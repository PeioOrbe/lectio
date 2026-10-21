package app.lectio.trainer.navigation

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.net.toUri
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.createGraph
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.feature.strength.R as StrengthR
import app.lectio.trainer.MainActivity
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * **El camino provisional a la fuerza depende de que la app sea depurable** (fase 12, G704; contrato de la capa B
 * §6.3): en Lectio dev, la sección se abre por `lectio://strength` y por el acceso directo «Fuerza»; en la de
 * publicación, por ninguno de los dos. La entrada del inicio es de la capa G (G707), y hasta entonces lo único que
 * separa las dos compilaciones es `ApplicationInfo.FLAG_DEBUGGABLE`, sin `src/debug` (docs/02 §7.8).
 *
 * Dos mitades, las dos probadas con y sin la bandera:
 * - **El enlace**: el grafo de verdad ([lectioGraph], el que arma `LectioNavHost`) con `debuggable = false` no tiene
 *   ningún destino que case con la URI, y navegar a ella falla; con `true`, abre Fuerza. La URI se escribe **entera y a
 *   mano**, como la de la sonda en `LectioNavGraphTest`: es la que escriben el acceso directo y `adb`, y si la forma de
 *   la ruta cambiara, esto es lo que lo notaría.
 * - **El acceso directo** ([StrengthShortcut.sync]): con la bandera se publica una vez, apuntando a la propia actividad
 *   con ese enlace; sin ella no se publica, y el que hubiera se quita. Robolectric tiene el `ShortcutManager` del
 *   sistema, así que se mira lo que de verdad quedó publicado.
 *
 * **Lo que no cubre**: que el lanzador de la tableta enseñe el acceso al mantener pulsado el icono, ni que la actividad
 * resuelva el enlace al recrearse; eso se ve en la tableta.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class StrengthEntryTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private var originalFlags = 0

    @Before
    fun setUp() {
        originalFlags = app.applicationInfo.flags
        ShortcutManagerCompat.removeAllDynamicShortcuts(app)
    }

    @After
    fun tearDown() {
        app.applicationInfo.flags = originalFlags
        ShortcutManagerCompat.removeAllDynamicShortcuts(app)
    }

    @Test
    fun sinLaBanderaElEnlaceDeLaFuerzaNoAbreNada() {
        val nav = navigation(debuggable = false)
        withClue("en la de publicación ningún destino del grafo casa con $STRENGTH_URI (G704)") {
            nav.graph.hasDeepLink(STRENGTH_URI.toUri()) shouldBe false
        }
        shouldThrow<IllegalArgumentException> { nav.navigate(STRENGTH_URI.toUri()) }
        topRoute(nav) shouldBe NavigationClasspath.serialName(Home::class.java)
    }

    @Test
    fun conLaBanderaElEnlaceAbreLaSeccionDeLaFuerza() {
        val nav = navigation(debuggable = true)
        nav.navigate(STRENGTH_URI.toUri())
        withClue("en Lectio dev el enlace abre Fuerza, la raíz de la sección") {
            topRoute(nav) shouldBe NavigationClasspath.serialName(Strength::class.java)
        }
    }

    /** La constante del enlace es la URI que se escribe a mano en el acceso directo, en `adb` y en este test. */
    @Test
    fun elEnlaceEsElQueEscribenElAccesoDirectoYAdb() {
        STRENGTH_DEEP_LINK shouldBe STRENGTH_URI
    }

    @Test
    fun conLaBanderaElAccesoDirectoSePublicaUnaVezYApuntaALaActividadConElEnlace() {
        debuggable(true)
        StrengthShortcut.sync(app)
        StrengthShortcut.sync(app)

        val shortcuts = ShortcutManagerCompat.getDynamicShortcuts(app)
        withClue("publicar dos veces no deja dos accesos: se publica solo si no está") {
            shortcuts.map { it.id } shouldBe listOf(StrengthShortcut.ID)
        }
        val shortcut = shortcuts.single()
        shortcut.shortLabel.toString() shouldBe app.getString(StrengthR.string.strength_shortcut_short)
        withClue("a la propia actividad, con el enlace: así el manifiesto no gana ningún filtro") {
            shortcut.intent.action shouldBe Intent.ACTION_VIEW
            shortcut.intent.data shouldBe STRENGTH_URI.toUri()
            shortcut.intent.component?.className shouldBe MainActivity::class.java.name
        }
        withClue("con la tarea viva, sin SINGLE_TOP Android solo la trae al frente y no entrega el enlace (L6-2)") {
            (shortcut.intent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP) shouldNotBe 0
        }
    }

    /**
     * El acceso que publicó una Lectio dev de antes de L6-2 no lleva `FLAG_ACTIVITY_SINGLE_TOP`, y los accesos
     * dinámicos sobreviven a `adb install -r`: el arranque lo pone al día una vez, y después ya no lo toca.
     */
    @Test
    fun unAccesoDeAntesSinSingleTopSePoneAlDia() {
        val old = ShortcutInfoCompat.Builder(app, StrengthShortcut.ID)
            .setShortLabel("Fuerza")
            .setIntent(Intent(Intent.ACTION_VIEW, STRENGTH_URI.toUri(), app, MainActivity::class.java))
            .build()
        ShortcutManagerCompat.addDynamicShortcuts(app, listOf(old))

        StrengthShortcut.sync(app, debuggable = true)

        val shortcut = ShortcutManagerCompat.getDynamicShortcuts(app).single()
        withClue("el mismo acceso, ya con la bandera que hace llegar el enlace a la actividad viva") {
            shortcut.id shouldBe StrengthShortcut.ID
            (shortcut.intent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP) shouldNotBe 0
        }
    }

    @Test
    fun sinLaBanderaElAccesoDirectoNoSePublicaYElQueHubieraSeQuita() {
        debuggable(false)
        StrengthShortcut.sync(app)
        withClue("en la de publicación no hay acceso directo a la fuerza") {
            ShortcutManagerCompat.getDynamicShortcuts(app).shouldBeEmpty()
        }

        // Uno que dejó una Lectio dev —la de publicación instalada encima, por ejemplo— se quita en el arranque.
        StrengthShortcut.sync(app, debuggable = true)
        ShortcutManagerCompat.getDynamicShortcuts(app).map { it.id } shouldBe listOf(StrengthShortcut.ID)
        StrengthShortcut.sync(app)
        ShortcutManagerCompat.getDynamicShortcuts(app).shouldBeEmpty()
    }

    /** La bandera que leen la navegación y el acceso directo es la de la app, y no otra cosa. */
    @Test
    fun laBanderaEsLaDeDepurableDeLaApp() {
        debuggable(true)
        app.isDebuggable shouldBe true
        debuggable(false)
        app.isDebuggable shouldBe false
    }

    private fun navigation(debuggable: Boolean): NavHostController {
        val nav = NavHostController(app)
        nav.navigatorProvider.addNavigator(ComposeNavigator())
        nav.graph = nav.createGraph(startDestination = Home) { lectioGraph(nav, debuggable = debuggable) }
        return nav
    }

    /** El nombre del destino de arriba sin sus argumentos, como en `LectioNavGraphTest`. */
    private fun topRoute(nav: NavHostController): String =
        checkNotNull(nav.currentBackStackEntry?.destination?.route).substringBefore('/').substringBefore('?')

    private fun debuggable(on: Boolean) {
        val flags = app.applicationInfo.flags
        app.applicationInfo.flags = if (on) {
            flags or ApplicationInfo.FLAG_DEBUGGABLE
        } else {
            flags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
        }
    }

    private companion object {
        /** Escrita a mano, no leída de la constante: ver el KDoc de la clase. */
        const val STRENGTH_URI = "lectio://strength"
    }
}
