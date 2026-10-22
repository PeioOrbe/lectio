package app.lectio.feature.settings

import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.UserPreferences
import app.lectio.domain.ExportFormat
import app.lectio.domain.RemoteModelAccess
import app.lectio.domain.RestoreNotice
import app.lectio.domain.RestoreReport
import app.lectio.qgen.api.ConnectionProbe
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La sesión que «Entrenar» ofrece primero (docs/07 §9): tocar la que está elegida pasa a la
 * otra, y lo que se guarda es esa otra. Lo que se comprueba es el cambio que emite la pantalla, aplicado a
 * los ajustes que se enseñan.
 *
 * De las sondas diferidas (fase 7): la constancia del apagado automático (docs/10 §96d), que se enseña
 * **solo** cuando fue la app quien las apagó; el aviso de lo que en esta versión todavía no ocurre —nada
 * cuenta las omisiones, así que no se apagan solas—, que se enseña **siempre** (P1, docs/00); y lo que la
 * falta del permiso de avisar cambia, que se dice solo cuando hay un aviso que perder.
 *
 * Y la sección «Datos» (docs/07 §9 sección 7, docs/03 §5): un botón por formato, la restauración, las tres
 * negativas dichas distinto, el informe entero y la copia diaria donde no se escribe.
 *
 * De la fase 7, lo que la revisión encontró aquí: los avisos de una restauración se pintan **en esta
 * pantalla** desde los casos de `RestoreNotice` —antes eran frases en español compuestas en
 * `:data:sessions`, y con la interfaz en inglés se leían en español—, y ninguna de las dos exportaciones
 * promete «todas las tablas», que era falso en las dos y volvía a falsearse con cada tabla nueva.
 *
 * De la fase 9, «Avanzado / experimental» (docs/07 §9 sección 8): el aviso de docs/10 §147b con
 * `host:puerto` y con el relleno, el estado del envío dicho con lo guardado —y «no se envía nada» cuando no
 * se envía—, la pista de `OLLAMA_HOST` cuando el servidor no responde, y que los campos dejan borradores
 * que solo «Guardar» escribe.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp")
class SettingsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun tocarLaCompletaGuardaLaCorta() {
        saved(SessionPlanKind.FULL, tap = "Completa, unos 27 min") shouldBe SessionPlanKind.SHORT
    }

    @Test
    fun tocarLaCortaGuardaLaCompleta() {
        saved(SessionPlanKind.SHORT, tap = "Corta, unos 8 min") shouldBe SessionPlanKind.FULL
    }

    /**
     * docs/10 §96d: la desactivación automática «deja constancia en Ajustes, para que no desaparezca en
     * silencio», con la fecha y diciendo que fue la aplicación.
     */
    @Test
    fun elApagadoAutomaticoDejaConstancia() {
        show(
            UserPreferences(
                deferredRetentionEnabled = false,
                deferredRetentionAutoDisabledAt = Instant.parse("2026-09-20T07:30:00Z"),
            ),
        )
        compose.onNodeWithText(AUTO_DISABLED, substring = true).assertExists()
    }

    /** Y al revés, que es lo que vigila P1: unas sondas que apagó el lector no las apagó la aplicación. */
    @Test
    fun apagadasAManoNoDicenQueLasApagoLaApp() {
        show(UserPreferences(deferredRetentionEnabled = false))
        compose.onNodeWithText(AUTO_DISABLED, substring = true).assertDoesNotExist()
    }

    /**
     * P1 (docs/00) aplicado a la mitad de la función que **sigue sin estar**: las sondas ya se piden y se
     * disparan, pero nadie cuenta las que se quedan sin responder, así que no se apagan solas tras tres
     * seguidas. Con el interruptor **encendido**, que es como sale de fábrica, es cuando el lector podría
     * estar esperando que la aplicación deje de preguntar sola.
     */
    @Test
    fun conElInterruptorEncendidoSeDiceQueNoSeApaganSolas() {
        show(UserPreferences(deferredRetentionEnabled = true))
        compose.onNodeWithText(NO_AUTO_OFF, substring = true).assertExists()
    }

    /**
     * Y apagadas también: el aviso no es un estado del lector ni una bandera de [SettingsUiState], es un
     * hecho de esta versión. Una bandera podría quedarse en `false` y devolver la promesa a la pantalla.
     */
    @Test
    fun apagadasTambienSeDiceQueNoSeApaganSolas() {
        show(UserPreferences(deferredRetentionEnabled = false))
        compose.onNodeWithText(NO_AUTO_OFF, substring = true).assertExists()
    }

    /**
     * Y ninguna cadena de la sección afirma que se apaguen solas, que es la mitad que sigue sin existir.
     * El aviso honesto dice «no se apagan solas tras tres seguidas», con el «no» delante; lo que este test
     * persigue es el otro orden —«tras tres seguidas se apagan (o apagarían) solas»—, que solo aparece si
     * alguien vuelve a prometerlo.
     */
    @Test
    fun ningunaCadenaAfirmaQueSeApaguenSolas() {
        show(UserPreferences())
        compose.onNodeWithText(AUTO_OFF_CLAIM, substring = true).assertDoesNotExist()
    }

    // --- El permiso de avisar (fase 7): se pide al encender, y si se deniega se dice qué se pierde ---

    /**
     * Denegado y con las sondas encendidas: se dice que no llegará ningún aviso y se ofrece concederlo.
     * Lo que **no** se dice es que las sondas dejen de funcionar: la cita se anota igual y se pregunta al
     * abrir la aplicación.
     */
    @Test
    fun sinPermisoSeDiceQueNoLlegaraNingunAvisoYSeOfreceConcederlo() {
        val intents = show(
            UserPreferences(deferredRetentionEnabled = true),
            notifications = NotificationAccess.DENIED,
        )
        compose.onNodeWithText(NO_NOTICE, substring = true).assertExists()
        compose.onNodeWithText(GRANT).performScrollTo().performClick()
        compose.waitForIdle()
        intents shouldBe listOf(SettingsIntent.RequestNotificationAccess)
    }

    /**
     * Con dos negativas Android ya no pregunta (docs/07 §9, decidido en la fase 7): ofrecer «permitir»
     * sería un botón que no abre nada, así que lo que se ofrece es ir a los ajustes del sistema.
     */
    @Test
    fun conElPermisoBloqueadoSeOfreceElSistemaYNoVolverAPedirlo() {
        val intents = show(
            UserPreferences(deferredRetentionEnabled = true),
            notifications = NotificationAccess.BLOCKED,
        )
        compose.onNodeWithText(GRANT).assertDoesNotExist()
        compose.onNodeWithText(OPEN_SYSTEM).performScrollTo().performClick()
        compose.waitForIdle()
        intents shouldBe listOf(SettingsIntent.OpenSystemNotificationSettings)
    }

    /** Por debajo de la API 33 el permiso no existe: no se dice nada de él, porque no hay nada que decir. */
    @Test
    fun sinPermisoQueConcederNoSeDiceNadaDelPermiso() {
        show(UserPreferences(deferredRetentionEnabled = true), notifications = NotificationAccess.NOT_NEEDED)
        compose.onNodeWithText(NO_NOTICE, substring = true).assertDoesNotExist()
        compose.onNodeWithText(GRANT).assertDoesNotExist()
    }

    /** Con las sondas apagadas no hay ningún aviso que perder, así que tampoco se habla del permiso. */
    @Test
    fun conLasSondasApagadasNoSeHablaDelPermiso() {
        show(UserPreferences(deferredRetentionEnabled = false), notifications = NotificationAccess.DENIED)
        compose.onNodeWithText(NO_NOTICE, substring = true).assertDoesNotExist()
    }

    // --- «Datos» (docs/07 §9 sección 7, docs/03 §5) ---

    /*
     * Los tres formatos tienen **tres botones**, y cada uno pide el suyo: docs/03 §5 los distingue porque
     * el volcado es la copia de seguridad y el paquete es el fichero de análisis, y confundirlos es
     * exactamente lo que un solo botón de «exportar» provocaría. Un test por botón y no un bucle: la regla
     * de Compose es una composición por test.
     */

    @Test
    fun elBotonDelPaquetePideElPaquete() {
        tapping("Exportar el paquete (.zip)") shouldBe
            listOf(SettingsIntent.ExportRequested(ExportFormat.RESEARCH_BUNDLE))
    }

    @Test
    fun elBotonDelVolcadoPideElVolcado() {
        tapping("Exportar el volcado (.json)") shouldBe listOf(SettingsIntent.ExportRequested(ExportFormat.FULL_JSON))
    }

    @Test
    fun elBotonDeLasSesionesPideElCsvDeSesiones() {
        tapping("Exportar las sesiones (.csv)") shouldBe
            listOf(SettingsIntent.ExportRequested(ExportFormat.SESSIONS_CSV))
    }

    @Test
    fun restaurarPideElFicheroAntesDeTocarNada() {
        tapping("Elegir un volcado y restaurar") shouldBe listOf(SettingsIntent.RestoreRequested)
    }

    /*
     * Las tres negativas de `BackupRefusal` se dicen **distinto** (docs/08 §8): cada una se arregla de otra
     * forma, y «no se pudo restaurar» a secas dejaría al lector sin saber cuál de las tres es. Cada test
     * comprueba que la suya dice que no se restauró nada, que dice lo suyo, y que **no** dice lo de las
     * otras dos: sin esa última parte, tres cadenas iguales pasarían los tres tests.
     */

    @Test
    fun unFicheroQueNoEsUnVolcadoSeDiceComoTal() {
        refused(RestoreRefusal.NotABackup, own = NOT_A_BACKUP, others = listOf(WRONG_SCHEMA, BROKEN_TABLE))
    }

    @Test
    fun unVolcadoDeOtroEsquemaSeDiceConLasDosVersiones() {
        refused(
            RestoreRefusal.WrongSchema(fileVersion = 7, appVersion = 9),
            own = WRONG_SCHEMA,
            others = listOf(NOT_A_BACKUP, BROKEN_TABLE),
        )
    }

    @Test
    fun unaTablaQueNoEncajaSeDiceConSuNombre() {
        refused(
            RestoreRefusal.BrokenTable(table = "sessions", detail = "columna que falta"),
            own = BROKEN_TABLE,
            others = listOf(NOT_A_BACKUP, WRONG_SCHEMA),
        )
    }

    /**
     * El informe no se resume en «listo» (regla 3): se ven las filas escritas, las que ya estaban —que no
     * es un error— y el aviso de lo que se dejó fuera, con su motivo.
     */
    @Test
    fun elInformeDiceQueEntroQueYaEstabaYQueSeDejoFuera() {
        restored(listOf(RestoreNotice.DuplicateTexts(1)))
        compose.onNodeWithText("Filas escritas: 3", substring = true).assertExists()
        compose.onNodeWithText("sessions 3", substring = true).assertExists()
        compose.onNodeWithText("texts 1", substring = true).assertExists()
        compose.onNodeWithText("1 texto(s) no entran", substring = true).assertExists()
    }

    /**
     * Cada aviso de `RestoreNotice` se pinta con **su** frase y con sus datos dentro (docs/03 §5): el
     * recuento, los nombres de tabla, los dos modelos de móvil y la fecha de la marca. Si a un caso le
     * faltara su cadena no compilaría, y si la frase no llevara los datos, aquí se vería.
     *
     * Y ninguno sale como el nombre de su clase, que es lo que se leería si alguien pintara el sellado con
     * un `toString()`.
     */
    @Test
    fun cadaAvisoSePintaConSuFraseYConSusDatos() {
        restored(
            listOf(
                RestoreNotice.DuplicateTexts(2),
                RestoreNotice.TextsRelinked(6),
                RestoreNotice.Orphans(mapOf("sessions" to 4)),
                RestoreNotice.AlreadyPresent(mapOf("answers" to 5)),
                RestoreNotice.DifferentDevice(inBackup = listOf("Pixel 7"), current = "Pixel 9"),
                RestoreNotice.MissingTextBodies(3),
                RestoreNotice.ProfileNotOverwritten,
                RestoreNotice.DiscontinuityMarked(Instant.parse("2026-09-25T04:10:00Z")),
                RestoreNotice.StrengthRowsNotApplied(sessions = 7, byTable = mapOf("strengthReps" to 8)),
            ),
        )
        listOf(
            "2 texto(s) no entran",
            "6 texto(s) ya estaban aquí con otro identificador, el mismo contenido y los mismos trozos",
            "sessions 4",
            "answers 5",
            "Pixel 7; ahora, Pixel 9",
            "3 texto(s) restaurados sin su cuerpo",
            "El perfil y los niveles de la copia NO se han restaurado",
            "Queda marcada una discontinuidad",
            "7 sesión(es) de fuerza",
            "strengthReps 8",
        ).forEach { compose.onNodeWithText(it, substring = true).assertExists() }
        compose.onNodeWithText("RestoreNotice", substring = true).assertDoesNotExist()
    }

    /**
     * De una sesión de fuerza que ya estaba, lo que la copia traía y aquí no está no se escribe (una restauración no
     * es una fusión), y se dice con su propia frase: no es «ya estaban en la base», que sería falso —no están—, y no
     * dice que la copia sea la más nueva, que puede ser al revés. Dice cuántas sesiones, qué filas y qué versión se
     * queda.
     */
    @Test
    fun loQueNoSeEscribeDeUnaSesionDeFuerzaQueYaEstabaSeDiceSinDecirQueYaEstaba() {
        restored(
            listOf(
                RestoreNotice.StrengthRowsNotApplied(
                    sessions = 2,
                    byTable = mapOf("strengthSets" to 4, "strengthDoubts" to 3),
                ),
            ),
        )
        compose.onNodeWithText("2 sesión(es) de fuerza ya estaban aquí", substring = true).assertExists()
        compose.onNodeWithText("strengthDoubts 3 · strengthSets 4", substring = true).assertExists()
        compose.onNodeWithText("No se han escrito", substring = true).assertExists()
        compose.onNodeWithText("se queda la versión de aquí", substring = true).assertExists()
        // Ni la frase de lo que ya estaba —«no es un error: es la prueba de que restaurar no pisa nada»—, ni el caso
        // vacío, que diría que no se ha dejado nada fuera.
        compose.onNodeWithText("Ya estaban en la base", substring = true).assertDoesNotExist()
        compose.onNodeWithText("No se ha dejado nada fuera", substring = true).assertDoesNotExist()
    }

    /**
     * P1 en la dirección que añade G315: que el volcado fuera de otro móvil **y no se marcara** nada
     * también se dice, porque callarlo dejaría creer que hay un corte registrado que no está.
     */
    @Test
    fun unaDiscontinuidadQueNoSeMarcoTambienSeDice() {
        restored(listOf(RestoreNotice.DiscontinuityNotMarked))
        compose.onNodeWithText("No se marca otra discontinuidad", substring = true).assertExists()
        // Desde que restaurar tras Auto Backup sí marca aunque no entre ninguna sesión, el motivo es que ya
        // hay una marca hacia este móvil, y la frase no puede decir que no haya ningún corte: lo hay.
        compose.onNodeWithText("ya hay una registrada hacia este dispositivo", substring = true).assertExists()
        compose.onNodeWithText("no hay corte que señalar", substring = true).assertDoesNotExist()
    }

    /**
     * Un texto enlazado con el de aquí (docs/03 §5) se dice con su recuento, y la frase dice también lo que
     * no se hizo: la ficha del texto es la de aquí y no se funde con la de la copia (P1 en las dos
     * direcciones).
     */
    @Test
    fun losTextosEnlazadosSeDicenConSuRecuentoYConLoQueNoSeFunde() {
        restored(listOf(RestoreNotice.TextsRelinked(2)))
        compose.onNodeWithText("2 texto(s) ya estaban aquí", substring = true).assertExists()
        compose.onNodeWithText("la biblioteca no se duplica", substring = true).assertExists()
        compose.onNodeWithText("La ficha de cada texto es la de aquí", substring = true).assertExists()
        // Y no es un duplicado que se deje fuera.
        compose.onNodeWithText("no entran", substring = true).assertDoesNotExist()
        // Ni afirma que algo entre: restaurar dos veces el mismo fichero vuelve a enlazar los mismos textos
        // sin escribir ninguna fila, y la frase tiene que seguir siendo verdad entonces (P1).
        compose.onNodeWithText("no se pierde", substring = true).assertExists()
        compose.onNodeWithText("lo que colgaba de ellos entra", substring = true).assertDoesNotExist()
    }

    /**
     * El texto que no se enlaza da **su** causa, que sus trozos no coinciden: el mismo contenido con otro
     * identificador lo tienen también los que sí se enlazan, y con los dos avisos juntos el mismo motivo
     * explicaría dos resultados opuestos (P1).
     */
    @Test
    fun unTextoQueNoSeEnlazaDiceQueEsPorSusTrozos() {
        restored(listOf(RestoreNotice.DuplicateTexts(1), RestoreNotice.TextsRelinked(11)))
        compose.onNodeWithText("1 texto(s) no entran", substring = true).assertExists()
        compose.onNodeWithText("sus trozos no coinciden con los de aquí", substring = true).assertExists()
    }

    /**
     * El defecto que esto arregla: los avisos eran frases en español compuestas en `:data:sessions`, así
     * que un móvil con el sistema en inglés los leía en español. Ahora llegan como casos de un sellado y la
     * frase sale de `values-en/`.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h891dp")
    fun losAvisosSalenEnElIdiomaDeLaInterfaz() {
        restored(listOf(RestoreNotice.ProfileNotOverwritten))
        compose.onNodeWithText("were NOT restored", substring = true).assertExists()
        compose.onNodeWithText("El perfil y los niveles", substring = true).assertDoesNotExist()
    }

    /**
     * El volcado no promete «todas las tablas»: una descripción que enumera «todas» deja de ser cierta cada
     * vez que el esquema crece, y ya lo fue —`device_discontinuity` no estaba dentro—. Lo que dice es para
     * qué sirve el fichero y qué no lleva.
     */
    @Test
    fun elVolcadoNoPrometeTodasLasTablas() {
        show(expanded = setOf(SettingsSection.DATA))
        compose.onNodeWithText(ALL_TABLES, substring = true).assertDoesNotExist()
        compose.onNodeWithText(ONLY_RESTORABLE, substring = true).assertExists()
        compose.onNodeWithText(NO_BODIES, substring = true).assertExists()
    }

    /** Y el paquete tampoco: lo que enumera sus ficheros es el `schema.json` que va dentro. */
    @Test
    fun elPaqueteNoPrometeTodasLasTablasYDiceQueNoSeRestaura() {
        show(expanded = setOf(SettingsSection.DATA))
        compose.onNodeWithText(ALL_TABLES_CSV, substring = true).assertDoesNotExist()
        compose.onNodeWithText(SCHEMA_SAYS, substring = true).assertExists()
        compose.onNodeWithText(NOT_A_BACKUP_BUNDLE, substring = true).assertExists()
    }

    /**
     * En la API 26–28 no hay copia diaria y **se dice** (docs/03 §5.2): una copia que se cree hecha es peor
     * que ninguna.
     *
     * Y no se dice nada más: ni «todavía no se ha escrito ninguna», que haría esperar que alguna llegue, ni
     * la carpeta, que afirmaría que ahí se escribe. Decir el «no» que no es es igual de falso que decir el
     * «sí» que no es.
     */
    @Test
    fun dondeNoHayCopiaDiariaSeDiceYNoSePrometeNiCarpetaNiPrimeraCopia() {
        show(
            data = DataUiState(
                dailyBackup = DailyBackupStatus.Known(folder = "Documents/Lectio", writable = false, lastAt = null),
            ),
            expanded = setOf(SettingsSection.DATA),
        )
        compose.onNodeWithText(NO_DAILY, substring = true).assertExists()
        compose.onNodeWithText(NEVER_COPIED, substring = true).assertDoesNotExist()
        compose.onNodeWithText(DAILY_FOLDER, substring = true).assertDoesNotExist()
    }

    /** Y donde sí se escribe, se dice la carpeta y que la aplicación no borra nada de ella. */
    @Test
    fun dondeSiHayCopiaDiariaSeDiceLaCarpetaYLaFechaDeLaUltima() {
        show(
            data = DataUiState(
                dailyBackup = DailyBackupStatus.Known(
                    folder = "Documents/Lectio",
                    writable = true,
                    lastAt = Instant.parse("2026-09-25T04:10:00Z"),
                ),
            ),
            expanded = setOf(SettingsSection.DATA),
        )
        compose.onNodeWithText(DAILY_FOLDER, substring = true).assertExists()
        compose.onNodeWithText(NEVER_COPIED, substring = true).assertDoesNotExist()
        compose.onNodeWithText(NO_DAILY, substring = true).assertDoesNotExist()
    }

    /** Y sin haber leído la marca no se dice ni «nunca» ni una fecha: no se sabe (docs/00 P1). */
    @Test
    fun sinLeerLaMarcaNoSeDiceNiNuncaNiUnaFecha() {
        show(data = DataUiState(dailyBackup = DailyBackupStatus.Unknown), expanded = setOf(SettingsSection.DATA))
        compose.onNodeWithText(NEVER_COPIED, substring = true).assertDoesNotExist()
        compose.onNodeWithText(NO_DAILY, substring = true).assertDoesNotExist()
    }

    // --- «Avanzado / experimental» (fase 9): el modelo del PC (docs/07 §9 sección 8, docs/10 §145–§148) ---

    /** docs/07 §9 la llama así, y el «experimental» es parte de lo que la sección dice de sí misma. */
    @Test
    fun laSeccionOchoSeTitulaAvanzadoExperimental() {
        show(expanded = emptySet())
        compose.onNodeWithText("Avanzado / experimental").assertExists()
    }

    /** Las preguntas del libro no son una medida, y la sección lo dice antes que nada (docs/10 §145). */
    @Test
    fun laSeccionDiceQueLasPreguntasNoSonUnaMedida() {
        show(expanded = setOf(SettingsSection.ADVANCED))
        compose.onNodeWithText("no son una medida", substring = true).assertExists()
    }

    /**
     * El aviso de docs/10 §147b nombra el servidor como `host:puerto` y dice lo que se envía **con el
     * relleno**: de un libro que se sigue leyendo salen también los trozos ya leídos. Sin esa frase, el aviso
     * haría creer que solo se envía lo que se lea a partir de ahora (arreglo 15 de la fase 9).
     */
    @Test
    fun elAvisoNombraHostPuertoYDiceQueTambienSeEnviaLoYaLeido() {
        show(advanced = AdvancedUiState(confirmation = LAN), expanded = emptySet())
        compose.onNodeWithText("se enviarán a 192.168.1.20:11434", substring = true).assertExists()
        compose.onNodeWithText(ALREADY_READ, substring = true).assertExists()
        compose.onNodeWithText("No lo actives con documentos confidenciales", substring = true).assertExists()
        compose.onNodeWithText(CLEARTEXT_NOTE, substring = true).assertExists()
    }

    /** Con `https` el texto va cifrado, y el aviso no puede decir lo contrario. */
    @Test
    fun conHttpsElAvisoNoDiceQueViajeSinCifrar() {
        show(
            advanced = AdvancedUiState(
                confirmation = RemoteConfirmation(
                    serverUrl = "https://ollama.example.org:443",
                    model = MODEL,
                    host = "ollama.example.org:443",
                    cleartext = false,
                ),
            ),
            expanded = emptySet(),
        )
        compose.onNodeWithText("se enviarán a ollama.example.org:443", substring = true).assertExists()
        compose.onNodeWithText(CLEARTEXT_NOTE, substring = true).assertDoesNotExist()
    }

    @Test
    fun enviarDesdeElAvisoLoConfirma() {
        val intents = show(advanced = AdvancedUiState(confirmation = LAN), expanded = emptySet())
        compose.onNodeWithText("Enviar a 192.168.1.20:11434").performClick()
        compose.waitForIdle()
        intents shouldBe listOf(SettingsIntent.ConfirmRemoteHost)
    }

    @Test
    fun noEnviarCierraElAvisoSinConfirmar() {
        val intents = show(advanced = AdvancedUiState(confirmation = LAN), expanded = emptySet())
        compose.onNodeWithText("No enviar").performClick()
        compose.waitForIdle()
        intents shouldBe listOf(SettingsIntent.DismissRemoteDialog)
    }

    /** El interruptor no enciende nada por sí mismo: pide encender, y el ViewModel abre el aviso. */
    @Test
    fun elInterruptorPideEncender() {
        val intents = show(expanded = setOf(SettingsSection.ADVANCED))
        compose.onNode(isToggleable()).performScrollTo().performClick()
        compose.waitForIdle()
        intents shouldBe listOf(SettingsIntent.SetRemoteEnabled(true))
    }

    /**
     * Encendida y sin confirmar para la dirección guardada, **no se envía nada**, y se dice; «Confirmar»
     * vuelve a abrir el aviso en vez de confirmar a ciegas.
     */
    @Test
    fun sinConfirmarSeDiceQueNoSeEnviaNadaYConfirmarReabreElAviso() {
        val intents = show(
            advanced = AdvancedUiState(
                urlDraft = "http://192.168.1.30:11434",
                access = RemoteModelAccess.NOT_CONFIRMED,
                savedHost = "192.168.1.30:11434",
            ),
            expanded = setOf(SettingsSection.ADVANCED),
        )
        compose.onNodeWithText("El envío a 192.168.1.30:11434 está sin confirmar", substring = true).assertExists()
        compose.onNodeWithText("Confirmar").performScrollTo().performClick()
        compose.waitForIdle()
        intents shouldBe listOf(SettingsIntent.ReviewRemoteHost)
    }

    /** Encendida con una `http` pública guardada: el interruptor encendido solo no diría que no sale nada. */
    @Test
    fun encendidaConHttpPublicoSeDiceQueNoSeEnviaNada() {
        show(
            advanced = AdvancedUiState(urlDraft = "http://8.8.8.8:11434", access = RemoteModelAccess.CLEARTEXT_REFUSED),
            expanded = setOf(SettingsSection.ADVANCED),
        )
        compose.onNodeWithText(NOTHING_SENT, substring = true).assertExists()
    }

    /** Apagada no se habla del envío: el interruptor ya lo dice, y «no se envía nada» sonaría a avería. */
    @Test
    fun apagadaNoSeHablaDelEstadoDelEnvio() {
        show(expanded = setOf(SettingsSection.ADVANCED))
        compose.onNodeWithText(NOTHING_SENT, substring = true).assertDoesNotExist()
        compose.onNodeWithText("Activado", substring = true).assertDoesNotExist()
    }

    /** Lista para enviar, nombra el servidor confirmado, que es el de los ajustes y no el del campo. */
    @Test
    fun listaNombraElServidorConfirmado() {
        show(
            advanced = AdvancedUiState(
                urlDraft = "http://192.168.1.99:11434",
                access = RemoteModelAccess.READY,
                savedHost = "192.168.1.20:11434",
            ),
            expanded = setOf(SettingsSection.ADVANCED),
        )
        compose.onNodeWithText("Activado y confirmado para 192.168.1.20:11434", substring = true).assertExists()
        compose.onNodeWithText("192.168.1.99", substring = true).assertExists()
    }

    @Test
    fun unaDireccionHttpPublicaDiceQueSoloSeAdmiteEnLaRedLocal() {
        show(
            advanced = AdvancedUiState(urlDraft = "http://8.8.8.8", addressProblem = AddressProblem.CLEARTEXT),
            expanded = setOf(SettingsSection.ADVANCED),
        )
        compose.onNodeWithText("solo se admite dentro de tu red local", substring = true).assertExists()
    }

    /** Escribir deja un borrador, y lo guarda «Guardar»: normalizar a cada tecla reescribiría lo que se escribe. */
    @Test
    fun escribirLaDireccionDejaUnBorradorYGuardarLoGuarda() {
        val intents = show(expanded = setOf(SettingsSection.ADVANCED))
        compose.onNodeWithTag(REMOTE_URL_FIELD_TAG).performScrollTo().performTextInput("192.168.1.20")
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        compose.waitForIdle()
        intents.filterIsInstance<SettingsIntent.EditRemoteUrl>().last() shouldBe
            SettingsIntent.EditRemoteUrl("192.168.1.20")
        intents.last() shouldBe SettingsIntent.SaveRemote
    }

    /** La tecla de terminar del teclado guarda igual que el botón. */
    @Test
    fun laTeclaDeTerminarGuarda() {
        val intents = show(expanded = setOf(SettingsSection.ADVANCED))
        compose.onNodeWithTag(REMOTE_MODEL_FIELD_TAG).performScrollTo().performClick()
        compose.onNodeWithTag(REMOTE_MODEL_FIELD_TAG).performImeAction()
        compose.waitForIdle()
        intents shouldContain SettingsIntent.SaveRemote
    }

    /** «Probar conexión» dice que no envía texto —por eso no pasa por el aviso— y pide la prueba. */
    @Test
    fun probarLaConexionDiceQueNoEnviaTextoYLaPide() {
        val intents = show(expanded = setOf(SettingsSection.ADVANCED))
        compose.onNodeWithText("no envía ningún texto", substring = true).assertExists()
        compose.onNodeWithText("Probar conexión").performScrollTo().performClick()
        compose.waitForIdle()
        intents shouldBe listOf(SettingsIntent.ProbeRemote)
    }

    /**
     * Ollama escucha de fábrica solo en el propio PC: «no responde» sin la pista de `OLLAMA_HOST` deja el
     * primer intento desde el móvil sin explicación (arreglo 3 de la fase 9). Y el detalle del sistema va
     * debajo, tal cual.
     */
    @Test
    fun elServidorQueNoRespondeLlevaLaPistaDeOllamaHost() {
        show(
            advanced = AdvancedUiState(
                urlDraft = "http://192.168.1.20:11434",
                probe = ProbeUiState.Done(ConnectionProbe.Unreachable("connect timed out")),
            ),
            expanded = setOf(SettingsSection.ADVANCED),
        )
        compose.onNodeWithText("OLLAMA_HOST=0.0.0.0", substring = true).assertExists()
        compose.onNodeWithText("connect timed out", substring = true).assertExists()
    }

    /** Sin el modelo se dice cómo traerlo y cuáles tiene: el nombre mal escrito es el error más probable. */
    @Test
    fun sinElModeloSeDiceComoTraerloYCualesTiene() {
        show(
            advanced = AdvancedUiState(
                urlDraft = "http://192.168.1.20:11434",
                probe = ProbeUiState.Done(ConnectionProbe.ModelMissing("0.12.3", MODEL, listOf("llama3.1:8b"))),
            ),
            expanded = setOf(SettingsSection.ADVANCED),
        )
        compose.onNodeWithText("ollama pull $MODEL", substring = true).assertExists()
        compose.onNodeWithText("llama3.1:8b", substring = true).assertExists()
    }

    /** Probar con el campo vacío dice que falta la dirección, no que la escrita no se entiende. */
    @Test
    fun probarSinDireccionDiceQueFaltaLaDireccion() {
        show(
            advanced = AdvancedUiState(urlDraft = "", probe = ProbeUiState.Done(ConnectionProbe.InvalidAddress)),
            expanded = setOf(SettingsSection.ADVANCED),
        )
        compose.onNodeWithText("Escribe primero la dirección", substring = true).assertExists()
        compose.onNodeWithText("No se entiende esta dirección", substring = true).assertDoesNotExist()
    }

    /**
     * Ajustes en pantalla con lo que se le pase, y los intents que emitió. Devuelve la lista **viva**: se
     * consulta después de tocar.
     */
    private fun show(
        preferences: UserPreferences = UserPreferences(),
        data: DataUiState = DataUiState(),
        expanded: Set<SettingsSection> = setOf(SettingsSection.TRAINING),
        notifications: NotificationAccess = NotificationAccess.NOT_NEEDED,
        advanced: AdvancedUiState = AdvancedUiState(),
    ): MutableList<SettingsIntent> {
        val intents = mutableListOf<SettingsIntent>()
        val state = SettingsUiState(
            loading = false,
            preferences = preferences,
            expanded = expanded,
            data = data,
            advanced = advanced,
        )
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                SettingsScreen(state, notifications = notifications, onIntent = { intents += it })
            }
        }
        compose.waitForIdle()
        return intents
    }

    /** Los intents que salen de tocar [button] con «Datos» desplegado. */
    private fun tapping(button: String): List<SettingsIntent> {
        val intents = show(expanded = setOf(SettingsSection.DATA))
        compose.onNodeWithText(button).performScrollTo().performClick()
        compose.waitForIdle()
        return intents
    }

    /**
     * Una negativa en pantalla: dice que no se restauró nada, dice **lo suyo** y no dice lo de las otras.
     */
    private fun refused(
        refusal: RestoreRefusal,
        own: String,
        others: List<String>,
    ) {
        show(data = DataUiState(lastResult = DataResult.Refused(refusal)), expanded = setOf(SettingsSection.DATA))
        compose.onNodeWithText(NOTHING_RESTORED, substring = true).assertExists()
        compose.onNodeWithText(own, substring = true).assertExists()
        others.forEach { compose.onNodeWithText(it, substring = true).assertDoesNotExist() }
    }

    /**
     * El informe de una restauración en pantalla, con los avisos que se le pasen. Las filas escritas y las
     * que ya estaban son siempre las mismas: lo que cambia de un test a otro son los avisos.
     */
    private fun restored(notices: List<RestoreNotice>) {
        show(
            data = DataUiState(
                lastResult = DataResult.Restored(
                    RestoreReport(
                        written = mapOf("sessions" to 3),
                        skipped = mapOf("texts" to 1),
                        notices = notices,
                    ),
                ),
            ),
            expanded = setOf(SettingsSection.DATA),
        )
    }

    /** La sesión que queda guardada tras tocar [tap] con [current] elegida. */
    private fun saved(
        current: SessionPlanKind,
        tap: String,
    ): SessionPlanKind {
        val shown = UserPreferences(defaultSessionKind = current)
        val intents = mutableListOf<SettingsIntent>()
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                SettingsScreen(
                    SettingsUiState(loading = false, preferences = shown, expanded = setOf(SettingsSection.TRAINING)),
                    notifications = NotificationAccess.NOT_NEEDED,
                    onIntent = { intents += it },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(tap).performScrollTo().performClick()
        compose.waitForIdle()
        val change = intents.single().shouldBeInstanceOf<SettingsIntent.Change>()
        return change.transform(shown).defaultSessionKind
    }
}

/** El principio de la constancia de docs/10 §96d en español, sin la fecha, que depende de la zona. */
private const val AUTO_DISABLED = "La aplicación las desactivó sola"

/** El hecho de `settings_retention_no_auto_off`: lo que en esta versión todavía no ocurre. */
private const val NO_AUTO_OFF = "Lo que todavía no ocurre"

/**
 * La promesa que no puede volver: el apagado automático de docs/10 §96d **no está llamado por nadie**.
 * Es el orden de palabras que solo sale de una afirmación; el aviso honesto lleva el «no» delante («no se
 * apagan solas tras tres seguidas») y no cae aquí.
 */
private const val AUTO_OFF_CLAIM = "tras tres seguidas se apag"

/** El principio de `settings_retention_no_notice_permission`, sin depender del resto de la frase. */
private const val NO_NOTICE = "Sin permiso para avisar"

private const val GRANT = "Permitir los avisos"
private const val OPEN_SYSTEM = "Abrir los ajustes del sistema"

/** Lo que las tres negativas comparten: ninguna deja la base a medias. */
private const val NOTHING_RESTORED = "No se ha restaurado nada"

// Lo propio de cada negativa, que es lo que la distingue de las otras dos.
private const val NOT_A_BACKUP = "no es un volcado de Lectio"
private const val WRONG_SCHEMA = "versión 7 del esquema"
private const val BROKEN_TABLE = "«sessions» del fichero no encaja"

/** Que en esta versión de Android no se escribe ninguna copia diaria (docs/03 §5.2). */
private const val NO_DAILY = "no se escribe ninguna copia diaria"

/** Que la copia diaria se escribe en una carpeta, que solo es cierto donde se escribe. */
private const val DAILY_FOLDER = "se escribe en Documents/Lectio"

/** Que todavía no hay ninguna copia diaria, que solo se dice donde sí se escriben. */
private const val NEVER_COPIED = "Todavía no se ha escrito ninguna"

// --- Lo que las dos descripciones de exportación no pueden volver a prometer ---
//
// «Todas las tablas» era falso en los dos: al volcado le faltaba `device_discontinuity` y el paquete lleva
// doce CSV de las tablas de medida, no las dieciocho del volcado. Y envejece mal: cada tabla nueva vuelve a
// falsearlo sin que nadie toque la cadena. Lo que dicen ahora es para qué sirve cada fichero.

/** La promesa que no puede volver al volcado. */
private const val ALL_TABLES = "Todas las tablas de las dos bases"

/** La promesa que no puede volver al paquete. */
private const val ALL_TABLES_CSV = "Todas las tablas en CSV"

/** Lo que distingue al volcado, y es cierto: es el único que se restaura. */
private const val ONLY_RESTORABLE = "el único fichero que se puede restaurar"

/** Y lo que no lleva, que es lo que obliga a reimportar cada documento (docs/03 §5.1). */
private const val NO_BODIES = "No lleva los cuerpos de los textos"

/** Quien enumera los ficheros del paquete es el propio paquete, así que la cadena no envejece. */
private const val SCHEMA_SAYS = "schema.json que dice qué ficheros"

/** Y el paquete dice lo que no es, que es la confusión que costaría datos. */
private const val NOT_A_BACKUP_BUNDLE = "No es una copia de seguridad"

// --- «Avanzado / experimental» (fase 9) ---

/** El modelo de partida de docs/10 §146, escrito a mano. */
private const val MODEL = "qwen3.5:9b"

/** El aviso abierto para el PC de casa, por http. */
private val LAN = RemoteConfirmation(
    serverUrl = "http://192.168.1.20:11434",
    model = MODEL,
    host = "192.168.1.20:11434",
    cleartext = true,
)

/** El relleno de la cola, que el aviso de §147b no puede callar. */
private const val ALREADY_READ = "también los trozos que ya habías leído"

/** Que por http el texto va sin cifrar, que solo es cierto con http. */
private const val CLEARTEXT_NOTE = "viaja sin cifrar"

/** Lo que dicen los tres estados encendidos que no envían. */
private const val NOTHING_SENT = "no se envía nada"
