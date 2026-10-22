package app.lectio.feature.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.UserPreferences
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.RemoteModelAccess
import app.lectio.domain.RestoreNotice
import app.lectio.domain.RestoreReport
import app.lectio.qgen.api.ConnectionProbe
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Captura de los ajustes con los valores por defecto (docs/10 §156b, docs/07 §9), con Velocidad y
 * Temporización desplegadas: se ven las explicaciones y el aviso de comparabilidad en los ajustes
 * congelados. Roborazzi la compara con `src/test/screenshots/settings.png`; si un valor por
 * defecto cambia, cambia la captura, y eso es lo que se quiere ver en la revisión.
 *
 * Desde la fase 9, la sección 8 «Avanzado / experimental» —encendida y lista, sin confirmar y sin
 * respuesta, con la letra al 200 %— y el aviso de docs/10 §147b, también al 200 %. Su cabecera plegada
 * entra además en las capturas que llegan al final de la lista. Y el diálogo del registro de fallos de
 * Diagnóstico (docs/10 §30b), cuyo botón sale también en las capturas que llegan al final de la lista.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun ajustesConLosValoresPorDefecto() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                SettingsScreen(
                    SettingsUiState(loading = false, expanded = setOf(SettingsSection.SPEED, SettingsSection.TIMING)),
                    notifications = NotificationAccess.NOT_NEEDED,
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/settings.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET)
    fun ajustesConLosValoresPorDefectoEnLaTableta() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                SettingsScreen(
                    SettingsUiState(loading = false, expanded = setOf(SettingsSection.SPEED, SettingsSection.TIMING)),
                    notifications = NotificationAccess.NOT_NEEDED,
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/settings_tablet.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /**
     * La sección de Entrenamiento entera, en una pantalla alta para que se vea todo lo que tiene: el
     * tamaño del trozo (docs/10 §68d), sin el aviso de comparabilidad —no cambia la presentación— y con
     * la línea de a qué textos se aplica; la comprensión; de la fase 6, la sesión que «Entrenar» ofrece
     * primero y la distancia a la pantalla «sin introducir», sin aviso tampoco (no van al snapshot); y de
     * la fase 7, las pruebas de retención diferidas —encendidas al instalar—, el aviso de lo que **todavía
     * no ocurre** (nada cuenta las omisiones, así que no se apagan solas: P1, docs/00) y su hora de aviso,
     * que de fábrica es «sin aviso» (docs/10 §94b). La pantalla es 300 dp más alta que en la fase 6 por
     * esas dos filas: si no cupieran, la captura las dejaría fuera en vez de fallar. El aviso son unas
     * líneas más, y por eso se mira en la captura y no solo en el test de la pantalla: lo que se quiere ver
     * es que se lee **al lado del interruptor encendido**, no al final de la sección.
     *
     * Con `NOT_NEEDED` no sale nada del permiso de avisar, que es lo que se ve por debajo de la API 33; lo
     * que se pinta con el permiso denegado se revisa en el test de la pantalla, no aquí.
     */
    @Test
    @Config(qualifiers = "es-rES-w411dp-h1900dp-normal-long-notround-any-420dpi-keyshidden-nonav")
    fun trozosDeLecturaDesplegados() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                SettingsScreen(
                    SettingsUiState(loading = false, expanded = setOf(SettingsSection.TRAINING)),
                    notifications = NotificationAccess.NOT_NEEDED,
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/settings_training.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /**
     * Entrenamiento con la letra del sistema al 200 % (docs/07 §10), con la corta elegida y una distancia
     * introducida, rodada hasta la distancia: las filas crecen y la pantalla rueda, sin cortar ni el valor
     * ni los botones. Con las filas de la fase 7 debajo, lo que se ve al llegar a la distancia cambia; el
     * ajuste que se rueda hasta ver sigue siendo el mismo.
     */
    @Test
    fun entrenamientoConLetraGrande() {
        compose.setContent {
            val base = LocalDensity.current
            // la escala de fuente no es un cualificador de recursos: se emula con la densidad
            CompositionLocalProvider(LocalDensity provides Density(base.density, LARGE_FONT_SCALE * base.fontScale)) {
                LectioTheme(dynamicColor = false) {
                    SettingsScreen(
                        SettingsUiState(
                            loading = false,
                            preferences = UserPreferences(
                                defaultSessionKind = SessionPlanKind.SHORT,
                                eyeDistanceCm = 38,
                            ),
                            expanded = setOf(SettingsSection.TRAINING),
                        ),
                        notifications = NotificationAccess.NOT_NEEDED,
                        onIntent = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("38 cm").performScrollTo()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/settings_training_large_font.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /**
     * La sección de Agrupación de la fase 4 (docs/07 §9, sección 4): los cuatro ajustes con su
     * aviso de comparabilidad —los congela el snapshot— y, encima, la etiqueta de P2 que dice que
     * agrupar por fijaciones es una propuesta del método y no un resultado (docs/01 §2.1).
     */
    /**
     * La sección 7 «Datos» de la fase 7 (docs/07 §9, docs/03 §5) con el informe de una restauración
     * delante: los tres formatos con su línea, la restauración, la copia diaria con su carpeta, y **qué
     * entró, qué ya estaba y qué se dejó fuera con su motivo**. Se mira en la captura y no solo en el test
     * de la pantalla porque lo que hay que ver es que el informe **cabe y se lee**: un «listo» corto sería
     * lo fácil de dibujar y lo que la regla 3 no permite.
     *
     * Pantalla alta por lo mismo: con los cuatro botones y el informe, en 891 dp la captura dejaría fuera
     * justo lo que se quiere revisar. Y 300 dp más alta que antes, porque los avisos ya no son las dos
     * frases cortas que escribía la capa de datos: son los casos de `RestoreNotice` pintados aquí, con lo
     * que cada uno tiene que decir. Lo que se quiere ver en la revisión es justo eso —que el cambio de móvil
     * se lee entero, con la fecha de la marca y con que no se ha excluido nada—, y una captura corta no lo
     * enseñaría: dejaría el informe por debajo del borde en vez de fallar.
     */
    @Test
    @Config(qualifiers = "es-rES-w411dp-h2200dp-normal-long-notround-any-420dpi-keyshidden-nonav")
    fun datosConElInformeDeUnaRestauracion() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                SettingsScreen(
                    SettingsUiState(
                        loading = false,
                        expanded = setOf(SettingsSection.DATA),
                        data = DataUiState(
                            dailyBackup = DailyBackupStatus.Known(
                                folder = "Documents/Lectio",
                                writable = true,
                                lastAt = Instant.parse("2026-09-25T04:10:00Z"),
                            ),
                            lastResult = DataResult.Restored(
                                RestoreReport(
                                    written = mapOf("sessions" to 412, "steps" to 1_308, "answers" to 2_016),
                                    skipped = mapOf("texts" to 12),
                                    // El cambio de móvil con sus dos avisos —el del fichero y el de la
                                    // marca— es el caso largo: si cupiera solo el corto, la captura no
                                    // enseñaría lo que hay que revisar.
                                    notices = listOf(
                                        RestoreNotice.DuplicateTexts(1),
                                        RestoreNotice.DifferentDevice(
                                            inBackup = listOf("Pixel 7"),
                                            current = "Pixel 9",
                                        ),
                                        RestoreNotice.DiscontinuityMarked(
                                            Instant.parse("2026-09-26T09:12:00Z"),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                    notifications = NotificationAccess.NOT_NEEDED,
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/settings_data.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @Test
    fun agrupacionDesplegada() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                SettingsScreen(
                    SettingsUiState(loading = false, expanded = setOf(SettingsSection.GROUPING)),
                    notifications = NotificationAccess.NOT_NEEDED,
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/settings_grouping.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    // --- «Avanzado / experimental» (fase 9): el modelo del PC, docs/07 §9 sección 8 ---

    /**
     * La sección 8 desplegada con la función encendida, confirmada para el PC de casa y con una prueba que
     * salió bien: la nota de que las preguntas no son una medida, el interruptor con lo que se envía —relleno
     * incluido—, los dos campos, el estado dicho con lo guardado y el resultado de «Probar conexión». Pantalla
     * alta para que se vea la sección entera debajo de las siete cabeceras plegadas.
     */
    @Test
    @Config(qualifiers = "es-rES-w411dp-h1700dp-normal-long-notround-any-420dpi-keyshidden-nonav")
    fun avanzadoEncendidoConLaPruebaHecha() {
        shoot("settings_advanced", READY_WITH_PROBE)
    }

    /**
     * Lo que se ve cuando **no se envía nada** aunque el interruptor esté encendido: la dirección cambió y el
     * envío está sin confirmar, con su «Confirmar», y el servidor no responde, con la pista de
     * `OLLAMA_HOST=0.0.0.0`. Son las dos líneas que más fácil se pierden y las que más cuesta no leer.
     */
    @Test
    @Config(qualifiers = "es-rES-w411dp-h1700dp-normal-long-notround-any-420dpi-keyshidden-nonav")
    fun avanzadoSinConfirmarYSinRespuesta() {
        shoot(
            "settings_advanced_not_confirmed",
            AdvancedUiState(
                urlDraft = "http://192.168.1.30:11434",
                modelDraft = MODEL,
                access = RemoteModelAccess.NOT_CONFIRMED,
                savedHost = "192.168.1.30:11434",
                probe = ProbeUiState.Done(ConnectionProbe.Unreachable("connect timed out")),
            ),
        )
    }

    /**
     * La sección con la letra al 200 % (docs/07 §10), rodada hasta el resultado de la prueba: los campos, el
     * botón y el resultado crecen y la pantalla rueda, sin cortar nada.
     */
    @Test
    fun avanzadoConLetraGrande() {
        shoot(
            "settings_advanced_large_font",
            READY_WITH_PROBE,
            fontScale = LARGE_FONT_SCALE,
            scrollTo = "Conectado a Ollama",
        )
    }

    /**
     * El aviso de docs/10 §147b, en su ventana: nombra `host:puerto`, dice que de un libro que se sigue
     * leyendo se envían también los trozos ya leídos y, por ser `http`, que el texto viaja sin cifrar.
     */
    @Test
    fun elAvisoDeEnviarTexto() {
        shootWholeScreen("settings_advanced_dialog", fontScale = 1f)
    }

    /** El aviso con la letra al 200 %: el texto rueda dentro del diálogo en vez de cortarse. */
    @Test
    fun elAvisoDeEnviarTextoConLetraGrande() {
        shootWholeScreen("settings_advanced_dialog_large_font", fontScale = LARGE_FONT_SCALE)
    }

    // --- Diagnóstico: el registro local de fallos (docs/10 §30b) ---

    /**
     * El diálogo del registro de fallos con dos entradas: lo que se ve son instantes, etiquetas, tipos de
     * excepción y marcos de pila —nunca un mensaje—, en un área que rueda, con «Compartir» y «Cerrar».
     * Va en su propia ventana, así que se captura la pantalla entera.
     */
    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    fun elRegistroDeFallos() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                SettingsScreen(
                    SettingsUiState(loading = false, failureLog = FailureLogView.Recorded(SAMPLE_FAILURE_LOG)),
                    notifications = NotificationAccess.NOT_NEEDED,
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage(
            "src/test/screenshots/settings_failure_log.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /** Ajustes con «Avanzado» desplegado y [advanced] dentro, a la escala de letra [fontScale]. */
    private fun shoot(
        name: String,
        advanced: AdvancedUiState,
        fontScale: Float = 1f,
        scrollTo: String? = null,
    ) {
        setAdvanced(advanced, fontScale)
        scrollTo?.let { compose.onNodeWithText(it, substring = true).performScrollTo() }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /**
     * El aviso vive en su propia ventana, así que se captura con `captureScreenRoboImage`, que compone todas
     * las ventanas de la pantalla (como el diálogo de quitar de la ficha).
     */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun shootWholeScreen(
        name: String,
        fontScale: Float,
    ) {
        setAdvanced(
            AdvancedUiState(
                urlDraft = "192.168.1.20",
                modelDraft = MODEL,
                confirmation = RemoteConfirmation(
                    serverUrl = "http://192.168.1.20:11434",
                    model = MODEL,
                    host = "192.168.1.20:11434",
                    cleartext = true,
                ),
            ),
            fontScale,
        )
        captureScreenRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private fun setAdvanced(
        advanced: AdvancedUiState,
        fontScale: Float,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            // la escala de fuente no es un cualificador de recursos: se emula con la densidad
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) {
                LectioTheme(dynamicColor = false) {
                    SettingsScreen(
                        SettingsUiState(
                            loading = false,
                            expanded = setOf(SettingsSection.ADVANCED),
                            advanced = advanced,
                        ),
                        notifications = NotificationAccess.NOT_NEEDED,
                        onIntent = {},
                    )
                }
            }
        }
        compose.waitForIdle()
    }
}

/** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
private const val LARGE_FONT_SCALE = 2f

/**
 * Un registro de fallos con la forma que escribe `FailureLogFile`: instante, etiqueta y tipo, y debajo los
 * marcos; nada de mensajes.
 */
private val SAMPLE_FAILURE_LOG =
    """
    2026-10-01T09:12:03.412Z · uncaught · java.lang.IllegalStateException
      at app.lectio.feature.reader.ReaderViewModel.finish:412
      at kotlinx.coroutines.DispatchedTask.run:108

    2026-10-01T18:40:51.007Z · summary-queue · java.net.SocketTimeoutException
    causa: java.io.InterruptedIOException
    """.trimIndent()

/** El modelo de partida de docs/10 §146. */
private const val MODEL = "qwen3.5:9b"

/** Encendida, confirmada para el PC de casa y con una prueba que salió bien. */
private val READY_WITH_PROBE = AdvancedUiState(
    urlDraft = "http://192.168.1.20:11434",
    modelDraft = MODEL,
    access = RemoteModelAccess.READY,
    savedHost = "192.168.1.20:11434",
    probe = ProbeUiState.Done(ConnectionProbe.Ready(serverVersion = "0.12.3", model = MODEL)),
)

/** La tableta en vertical: la de las capturas de la biblioteca. */
private const val TABLET = "es-rES-w900dp-h1440dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
