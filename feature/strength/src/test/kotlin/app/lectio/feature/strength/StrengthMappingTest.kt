package app.lectio.feature.strength

import app.lectio.core.model.DiscSpec
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.CameraUnavailableException
import app.lectio.domain.strength.CaptureFailure
import app.lectio.domain.strength.LiveLinkState
import app.lectio.domain.strength.PairingSave
import app.lectio.domain.strength.PairingTest
import app.lectio.domain.strength.PcState
import app.lectio.domain.strength.PreflightWarnings
import app.lectio.domain.strength.RecordingStatus
import app.lectio.domain.strength.UploadErrors
import app.lectio.domain.strength.UploadOutcome
import app.lectio.domain.strength.UploadProgress
import app.lectio.domain.strength.UploadSkip
import app.lectio.engine.strength.DiscWidths
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Lo que las pantallas de la fuerza enseñan de lo que dice `:domain` (fase 12, G750; contrato de la capa B §4.3–§4.5 y
 * §6.1), fila a fila: el encuadre según el permiso, dónde está cada grabación, por qué falta subirla, qué dijo «Probar
 * conexión» y cuándo acaba una pasada de subida. Las filas salen del contrato, no del código.
 */
class StrengthMappingTest : StringSpec({

    "el encuadre: sin permiso lo pide, bloqueado dice dónde se da, y con él se abre, se ve o dice que falló" {
        val rows = listOf(
            Triple(CameraAccess.UNKNOWN, false to false, ViewfinderState.PERMISSION_NEEDED),
            Triple(CameraAccess.DENIED, true to false, ViewfinderState.PERMISSION_NEEDED),
            Triple(CameraAccess.BLOCKED, true to true, ViewfinderState.BLOCKED),
            Triple(CameraAccess.GRANTED, false to false, ViewfinderState.OPENING),
            Triple(CameraAccess.GRANTED, true to false, ViewfinderState.SHOWING),
            Triple(CameraAccess.GRANTED, true to true, ViewfinderState.UNAVAILABLE),
        )
        rows.forEach { (access, flags, expected) ->
            withClue("$access, abierto=${flags.first}, falló=${flags.second}") {
                StrengthMapping.viewfinder(access, showing = flags.first, failed = flags.second) shouldBe expected
            }
        }
    }

    "sin permiso de cámara no se graba; con la cámara sin abrir, sí se intenta" {
        StrengthUiState(viewfinder = ViewfinderState.PERMISSION_NEEDED).canRecord.shouldBeFalse()
        StrengthUiState(viewfinder = ViewfinderState.BLOCKED).canRecord.shouldBeFalse()
        StrengthUiState(viewfinder = ViewfinderState.UNAVAILABLE).canRecord.shouldBeTrue()
        StrengthUiState(viewfinder = ViewfinderState.SHOWING, starting = true).canRecord.shouldBeFalse()
    }

    "«Grabar sin PC» solo cuando el PC ya contestó y no responde; mientras se le pregunta, «Grabar»" {
        StrengthUiState(pc = null).withoutPc.shouldBeFalse()
        StrengthUiState(pc = PcState.Responds).withoutPc.shouldBeFalse()
        withClue("con el modo de prueba se graba con directo: es para lo que existe (L4-2)") {
            StrengthUiState(pc = PcState.Replay).withoutPc.shouldBeFalse()
        }
        listOf(
            PcState.Unreachable,
            PcState.NotPaired,
            PcState.WrongToken,
            PcState.NotLocal,
            PcState.NetworkRejected,
        ).forEach {
            withClue(it) { StrengthUiState(pc = it).withoutPc.shouldBeTrue() }
        }
    }

    "el aviso de los discos dice lo que pasa: falta una medida o, con todas puestas, los diámetros no son iguales" {
        fun disc(
            kg: Double,
            diameterMm: Int?,
            thicknessMm: Int?,
        ) = DiscSpec(
            weightKg = kg,
            count = 2,
            colorName = "",
            colorArgb = null,
            diameterMm = diameterMm,
            thicknessMm = thicknessMm,
        )

        fun warning(vararg discs: DiscSpec) = StrengthMapping.discsWarning(DiscWidths.check(20.0, discs.toList()))

        warning(disc(20.0, 450, 35), disc(10.0, 450, 25)).shouldBeNull()
        withClue("todas las medidas puestas y el de 10 kg con 400 mm: no falta ninguna, y no se dice que falte") {
            warning(disc(20.0, 450, 35), disc(10.0, 400, 25)) shouldBe DiscsWarning.DIAMETERS_DIFFER
        }
        warning(disc(20.0, 450, 35), disc(10.0, 450, null)) shouldBe DiscsWarning.MISSING
        withClue("con una medida vacía se dice eso, aunque los diámetros puestos difieran: es lo que falta") {
            warning(disc(20.0, 450, null), disc(10.0, 400, 25)) shouldBe DiscsWarning.MISSING
        }
    }

    "solo al PC de verdad se le sube y se le ordena algo: al modo de prueba, nada (L4-2)" {
        PcState.Responds.takesUploads().shouldBeTrue()
        listOf(
            PcState.Replay,
            PcState.NotPaired,
            PcState.WrongToken,
            PcState.NotLectio,
            PcState.OtherProtocol,
            PcState.Unreachable,
            PcState.NotLocal,
            PcState.NetworkRejected,
        ).forEach { withClue(it) { it.takesUploads().shouldBeFalse() } }
    }

    "la batería es «poca» cuando lo dice StrengthPreflight, y lo que se enseña es su cifra" {
        val warnings = PreflightWarnings(lowStorage = true, lowBattery = true, charging = false)
        StrengthMapping.battery(31, warnings) shouldBe BatteryView(percent = 31, charging = false, low = true)
        StrengthMapping.battery(null, warnings.copy(lowBattery = false)).percent.shouldBeNull()
    }

    "por qué no empezó, por lo que lanzó StartStrengthSession" {
        StrengthMapping.startFailure(CameraUnavailableException("sin frontal")) shouldBe StartFailure.CAMERA
        StrengthMapping.startFailure(IOException("disco")) shouldBe StartFailure.STORAGE
        StrengthMapping.startFailure(IllegalStateException("otra cosa")) shouldBe StartFailure.OTHER
    }

    "dónde está cada grabación: recibida, pendiente con su tamaño, perdida, o abierta" {
        fun status(
            uploadState: StrengthUploadState,
            bytes: Long? = 3_400_000_000L,
        ) = StrengthMapping.row(
            RecordedSession(closedSession("s", uploadState = uploadState), bytes),
            progress = null,
            activeId = null,
            zone = ZoneOffset.UTC,
        ).status

        withClue("el PC la tiene entera, por el directo o por la subida: para la lista es lo mismo") {
            status(StrengthUploadState.NOT_NEEDED) shouldBe RowStatus.Received
            status(StrengthUploadState.DONE) shouldBe RowStatus.Received
        }
        status(StrengthUploadState.PENDING) shouldBe RowStatus.Pending(3_400_000_000L)
        status(StrengthUploadState.PENDING, bytes = null) shouldBe RowStatus.Pending(null)
        status(StrengthUploadState.LOST) shouldBe RowStatus.Lost

        withClue("sin ningún fotograma, NOT_NEEDED es que no se grabó nada, no que el PC la tenga (L2-8)") {
            val empty = closedSession("s", uploadState = StrengthUploadState.NOT_NEEDED)
                .copy(recordedDurationMicros = null)
            StrengthMapping.row(RecordedSession(empty, null), null, null, ZoneOffset.UTC).status shouldBe
                RowStatus.NothingRecorded
        }

        withClue("con la grabación ya borrada de la tableta (capa E), su estado propio, por delante de la subida") {
            val deleted = closedSession("s", uploadState = StrengthUploadState.DONE).copy(videoDeletedAt = T0)
            StrengthMapping.row(RecordedSession(deleted, null), null, null, ZoneOffset.UTC).status shouldBe
                RowStatus.VideoDeleted
        }

        val open = RecordedSession(openSession("abierta"), null)
        StrengthMapping.row(open, null, activeId = "abierta", zone = ZoneOffset.UTC).status shouldBe RowStatus.Recording
        StrengthMapping.row(open, null, activeId = "otra", zone = ZoneOffset.UTC).status shouldBe RowStatus.Open
    }

    "una pendiente se ve subiéndose solo con el progreso suyo, no con el de otra" {
        val session = RecordedSession(closedSession("s"), 3_400_000_000L)
        val own = UploadProgress("s", sentBytes = 1_200_000_000L, totalBytes = 3_400_000_000L)
        StrengthMapping.row(session, own, null, ZoneOffset.UTC).status shouldBe
            RowStatus.Uploading(1_200_000_000L, 3_400_000_000L)
        StrengthMapping.row(session, own.copy(sessionId = "otra"), null, ZoneOffset.UTC).status shouldBe
            RowStatus.Pending(3_400_000_000L)
    }

    "interrumpida es cualquier final que no sea parar a mano, y la hora es la de la zona que se pase" {
        StrengthMapping.row(RecordedSession(closedSession("s"), null), null, null, ZoneOffset.UTC).interrupted
            .shouldBeFalse()
        StrengthEndReason.entries.filter { it != StrengthEndReason.USER_STOPPED }.forEach { reason ->
            val row = StrengthMapping.row(
                RecordedSession(closedSession("s", endReason = reason), null),
                null,
                null,
                ZoneOffset.UTC,
            )
            withClue(reason) { row.interrupted.shouldBeTrue() }
        }
        val madrid =
            StrengthMapping.row(RecordedSession(closedSession("s"), null), null, null, ZoneId.of("Europe/Madrid"))
        withClue("T0 son las 18:00 en UTC y las 20:00 en Madrid en octubre") {
            madrid.startedAt shouldBe LocalDateTime.of(2026, 10, 16, 20, 0)
        }
    }

    "el registro de cada fila: «sin analizar» solo sin análisis; con series, provisional o definitivo (capa D, §6)" {
        fun registry(session: StrengthSessionRecord) =
            StrengthMapping.row(RecordedSession(session, null), null, null, ZoneOffset.UTC).registry

        val closed = closedSession("s")
        registry(closed) shouldBe RowRegistry.NOT_ANALYZED
        registry(closed.copy(analyzerId = "fuerza-0.2", analyzerThresholdsHash = "h")) shouldBe RowRegistry.PROVISIONAL
        registry(
            closed.copy(
                analyzerId = "fuerza-0.2",
                analyzerThresholdsHash = "h",
                registryState = StrengthRegistryState.DEFINITIVE,
            ),
        ) shouldBe RowRegistry.DEFINITIVE
    }

    "por qué falta subirla, en el orden de G746 al revés" {
        val base = StoppedContent.Ready(
            durationMicros = 1L,
            endReason = StrengthEndReason.USER_STOPPED,
            linkMode = StrengthLinkMode.LIVE,
            liveGapCount = 0,
            uploadState = StrengthUploadState.PENDING,
            lastError = null,
            fileBytes = null,
            live = NOT_ANALYZED,
        )
        StoppedMapping.pendingReason(base.copy(linkMode = StrengthLinkMode.OFFLINE, liveGapCount = 3)) shouldBe
            PendingReason.OFFLINE
        StoppedMapping.pendingReason(base.copy(liveGapCount = 2)) shouldBe PendingReason.GAPS
        StoppedMapping.pendingReason(base.copy(endReason = StrengthEndReason.INTERRUPTED_PROCESS)) shouldBe
            PendingReason.UNCLOSED
        withClue("directo limpio y cerrado en orden: el ack final no llegó o no cuadró") {
            StoppedMapping.pendingReason(base) shouldBe PendingReason.UNCONFIRMED
        }
    }

    "«Sesión terminada»: NOT_NEEDED sin duración es que no se grabó nada, no que el PC la tenga (L2-8)" {
        val done = StoppedContent.Ready(
            durationMicros = 2_460_000_000L,
            endReason = StrengthEndReason.INTERRUPTED_STORAGE,
            linkMode = StrengthLinkMode.OFFLINE,
            liveGapCount = 0,
            uploadState = StrengthUploadState.NOT_NEEDED,
            lastError = null,
            fileBytes = null,
            live = NOT_ANALYZED,
        )
        done.nothingRecorded.shouldBeFalse()
        done.copy(durationMicros = null).nothingRecorded.shouldBeTrue()
        withClue("una perdida sin duración es perdida, que lo dice aparte") {
            done.copy(durationMicros = null, uploadState = StrengthUploadState.LOST).nothingRecorded.shouldBeFalse()
        }
    }

    "la línea de la subida: el progreso de esta sesión manda; si no, lo que pidió la pantalla" {
        val own = UploadProgress("s", 10, 100)
        val other = UploadProgress("otra", 10, 100)
        StoppedMapping.uploadLine("s", UploadPhase.Idle, own) shouldBe UploadLine.Uploading(10, 100)
        StoppedMapping.uploadLine("s", UploadPhase.NoPc(PcState.Unreachable), own) shouldBe
            UploadLine.Uploading(10, 100)
        StoppedMapping.uploadLine("s", UploadPhase.Requested, null) shouldBe UploadLine.Preparing
        StoppedMapping.uploadLine("s", UploadPhase.Requested, other) shouldBe UploadLine.Queued
        StoppedMapping.uploadLine("s", UploadPhase.Checking, other) shouldBe UploadLine.CheckingPc
        StoppedMapping.uploadLine("s", UploadPhase.NoPc(PcState.NotPaired), null) shouldBe
            UploadLine.NoPc(PcState.NotPaired)
        StoppedMapping.uploadLine("s", UploadPhase.Idle, other) shouldBe UploadLine.Idle
    }

    "una sesión que no se pudo leer dice que no está" {
        StoppedMapping.content(null) { NOT_ANALYZED } shouldBe StoppedContent.Missing
    }

    "lo que dice «Probar conexión»: las frases de §4.5, y sin token no se dice que responde" {
        val rows = listOf(
            PcState.WrongToken to PairingResult.WRONG_TOKEN,
            PcState.NotLectio to PairingResult.NOT_LECTIO,
            PcState.OtherProtocol to PairingResult.OTHER_PROTOCOL,
            PcState.Unreachable to PairingResult.UNREACHABLE,
            PcState.NotLocal to PairingResult.NOT_LOCAL,
            // el 403 del PC no es «esa dirección no es de tu red local»: se arregla en el PC (L4-3)
            PcState.NetworkRejected to PairingResult.NETWORK_REJECTED,
        )
        rows.forEach { (state, expected) ->
            withClue(state) {
                PairingMapping.tested(PairingTest.Answered(state), tokenWritten = true) shouldBe expected
            }
        }
        PairingMapping.tested(PairingTest.Answered(PcState.Responds), tokenWritten = true) shouldBe
            PairingResult.RESPONDS
        PairingMapping.tested(PairingTest.Answered(PcState.Responds), tokenWritten = false) shouldBe
            PairingResult.RESPONDS_WITHOUT_TOKEN
        withClue("el modo de prueba responde y se dice que lo es (L4-2); sin token, no se dice que el token vale") {
            PairingMapping.tested(PairingTest.Answered(PcState.Replay), tokenWritten = true) shouldBe
                PairingResult.REPLAY
            PairingMapping.tested(PairingTest.Answered(PcState.Replay), tokenWritten = false) shouldBe
                PairingResult.REPLAY_WITHOUT_TOKEN
        }
        PairingMapping.tested(PairingTest.InvalidAddress, tokenWritten = true) shouldBe PairingResult.INVALID_ADDRESS
    }

    "lo que dice «Guardar»: nada si se guardó, y por qué no si no" {
        PairingMapping.saved(PairingSave.Saved(LAN_PAIRING)).shouldBeNull()
        PairingMapping.saved(PairingSave.InvalidAddress) shouldBe PairingResult.INVALID_ADDRESS
        PairingMapping.saved(PairingSave.NotLocal) shouldBe PairingResult.NOT_LOCAL
        PairingMapping.saved(PairingSave.MissingToken) shouldBe PairingResult.MISSING_TOKEN
    }

    "la grabación que se para: «Parando» en cuanto se pide, aunque el estado aún no lo diga" {
        val status = RecordingStatus(
            link = LiveLinkState.SENDING,
            liveGapCount = 2,
            anchorNanos = 1L,
            failure = null,
            recording = true,
        )
        RecordingMapping.withStatus(RecordingUiState(), status, stopRequested = false).also {
            it.link shouldBe LiveLinkState.SENDING
            it.liveGapCount shouldBe 2
            it.stopping.shouldBeFalse()
        }
        RecordingMapping.withStatus(RecordingUiState(), status, stopRequested = true).stopping.shouldBeTrue()
        RecordingMapping.withStatus(RecordingUiState(), status.copy(recording = false), false).stopping.shouldBeTrue()
        val failed = status.copy(failure = CaptureFailure.Camera)
        RecordingMapping.withStatus(RecordingUiState(), failed, stopRequested = false).failure shouldBe
            CaptureFailure.Camera
    }

    "una pasada de subida acaba cuando el PC deja de responder o ya no hay PC, no por lo de una sesión" {
        UploadOutcome.Failed(UploadErrors.NETWORK).endsThePass.shouldBeTrue()
        UploadOutcome.NotAttempted(UploadSkip.NOT_PAIRED).endsThePass.shouldBeTrue()
        withClue("el PC que no contesta como el de verdad, o el modo de prueba, vale para todas las sesiones (L4-2)") {
            UploadOutcome.NotAttempted(UploadSkip.PC_UNAVAILABLE).endsThePass.shouldBeTrue()
            UploadOutcome.NotAttempted(UploadSkip.REPLAY).endsThePass.shouldBeTrue()
        }
        UploadOutcome.Failed(UploadErrors.MISMATCH).endsThePass.shouldBeFalse()
        UploadOutcome.Failed(UploadErrors.CONFLICT).endsThePass.shouldBeFalse()
        UploadOutcome.NotAttempted(UploadSkip.STILL_OPEN).endsThePass.shouldBeFalse()
        UploadOutcome.Uploaded.endsThePass.shouldBeFalse()
        UploadOutcome.Lost.endsThePass.shouldBeFalse()
    }
})
