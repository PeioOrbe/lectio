package app.lectio.trainer.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.SessionOrigin
import app.lectio.feature.home.HomeRoute as FeatureHomeRoute
import app.lectio.feature.profile.TrainRoute as FeatureTrainRoute
import app.lectio.feature.reader.ReaderRoute as FeatureReaderRoute
import app.lectio.feature.reader.conventional.ConventionalRoute as FeatureConventionalRoute

/*
 * PUENTE hasta integrar la oleada 3 de la fase 6 (tarea E2). Se borra al integrar.
 *
 * La navegación (LectioNavHost) está escrita con las firmas del contrato de la oleada: ReaderRoute y
 * ConventionalRoute con `stepIndex` y `onStepDone` (y `columns`), de la tarea E1; TrainRoute con
 * `onStartSession` y HomeRoute con `onResumePlan` y `onOpenDrills`, de la tarea G2. En esta rama esas
 * firmas todavía no existen, y estas cuatro funciones, del mismo nombre y en el paquete de la navegación,
 * las ocupan para que `:app` compile: LectioNavHost no importa las de los módulos, así que resuelve a
 * estas. Cada una llama a la de su módulo con lo que ya acepta y deja lo nuevo sin hacer, a la vista:
 *
 * - un paso de lectura o las dos columnas enseñan «pendiente» en vez de leer otra cosa;
 * - «Empezar» en «Entrenar» no va a ninguna parte (la pantalla de la fase 5 abría el lector del nivel, y
 *   la sesión de un bloque desaparece en la fase 6), y el inicio no ofrece retomar un plan ni Ejercicios.
 *
 * AL INTEGRAR, con las ramas de E1 y G2 ya dentro: borrar este fichero y añadir a LectioNavHost.kt
 *
 *     import app.lectio.feature.home.HomeRoute
 *     import app.lectio.feature.profile.TrainRoute
 *     import app.lectio.feature.reader.ReaderRoute
 *     import app.lectio.feature.reader.conventional.ConventionalRoute
 *
 * Nada más: las llamadas ya son las del contrato. (Y borrar el puente de G2, la TrainRoute con `onStart`.)
 * Si se borra el fichero y faltan los imports, no compila; si se añaden los imports y se deja el fichero,
 * los imports ganan y esto queda muerto.
 */

@Composable
internal fun ReaderRoute(
    textId: String?,
    segmentId: String?,
    sessionId: String?,
    guided: Boolean,
    onExit: () -> Unit,
    onOpenSettings: () -> Unit,
    onReadChunk: (textId: String, segmentId: String, guided: Boolean) -> Unit,
    onMeasure: (sessionId: String) -> Unit,
    levelId: Int? = null,
    stepIndex: Int? = null,
    @Suppress("UNUSED_PARAMETER") onStepDone: (sessionId: String) -> Unit = {},
) {
    if (stepIndex != null || textId == null) {
        Pending(onExit)
    } else {
        FeatureReaderRoute(
            textId = textId,
            segmentId = segmentId,
            sessionId = sessionId,
            guided = guided,
            onExit = onExit,
            onOpenSettings = onOpenSettings,
            onReadChunk = onReadChunk,
            onMeasure = onMeasure,
            levelId = levelId,
        )
    }
}

@Composable
internal fun ConventionalRoute(
    textId: String,
    segmentId: String?,
    origin: SessionOrigin,
    paced: Boolean,
    onExit: () -> Unit,
    onMeasure: (sessionId: String) -> Unit,
    @Suppress("UNUSED_PARAMETER") sessionId: String? = null,
    stepIndex: Int? = null,
    columns: Int = 1,
    @Suppress("UNUSED_PARAMETER") onStepDone: (sessionId: String) -> Unit = {},
) {
    if (stepIndex != null || columns != 1) {
        Pending(onExit)
    } else {
        FeatureConventionalRoute(
            textId = textId,
            segmentId = segmentId,
            origin = origin,
            paced = paced,
            onExit = onExit,
            onMeasure = onMeasure,
        )
    }
}

@Composable
internal fun TrainRoute(
    @Suppress("UNUSED_PARAMETER") onStartSession: (sessionId: String) -> Unit,
    onOpenLibrary: () -> Unit,
    onImportFile: () -> Unit,
    onBack: () -> Unit,
) {
    FeatureTrainRoute(
        onStart = { _, _, _ -> },
        onOpenLibrary = onOpenLibrary,
        onImportFile = onImportFile,
        onBack = onBack,
    )
}

@Composable
@Suppress("LongParameterList") // la firma del inicio, cada salida con su nombre
internal fun HomeRoute(
    onTrain: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenLibrary: () -> Unit,
    onImportFile: () -> Unit,
    onPasteText: () -> Unit,
    onOpenText: (textId: String) -> Unit,
    onReadChunk: (textId: String, segmentId: String) -> Unit,
    onResumeSession: (sessionId: String, textId: String) -> Unit,
    onOpenSettings: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onResumePlan: (sessionId: String) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenDrills: () -> Unit = {},
) {
    FeatureHomeRoute(
        onTrain = onTrain,
        onOpenProfile = onOpenProfile,
        onOpenLibrary = onOpenLibrary,
        onImportFile = onImportFile,
        onPasteText = onPasteText,
        onOpenText = onOpenText,
        onReadChunk = onReadChunk,
        onResumeSession = onResumeSession,
        onOpenSettings = onOpenSettings,
    )
}

/** Lo que enseña un puente en lugar de hacer lo que todavía no puede: se dice, y atrás sale. */
@Composable
private fun Pending(onExit: () -> Unit) {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(I18nR.string.common_screen_pending), style = MaterialTheme.typography.bodyLarge)
            OutlinedButton(onClick = onExit) { Text(stringResource(I18nR.string.common_back)) }
        }
    }
}
