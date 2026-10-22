package app.lectio.feature.importer

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Importar un fichero (docs/05 §1). Sin [uri], abre al entrar el selector del sistema con PDF, EPUB,
 * texto y Markdown, y cancelarlo vuelve atrás. Con [uri], un fichero compartido desde otra app (§2.4),
 * empieza directamente. Al guardar avisa con [onSaved], que recibe el identificador del texto: adónde ir
 * después lo decide quien navega (la ficha del texto, G902).
 */
@Composable
fun ImportFileRoute(
    uri: String?,
    onSaved: (textId: String) -> Unit,
    onBack: () -> Unit,
    viewModel: ImportFileViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val saved by rememberUpdatedState(onSaved)
    val back by rememberUpdatedState(onBack)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (picked == null) back() else viewModel.onIntent(ImportFileIntent.Picked(picked.toString()))
    }

    LaunchedEffect(uri) { viewModel.begin(uri) }

    val step = state.step
    LaunchedEffect(step) {
        // girar la pantalla con el selector abierto no lo abre otra vez: el ViewModel recuerda que se lanzó
        if (step is ImportStep.Picking && !step.launched) {
            viewModel.onIntent(ImportFileIntent.PickerLaunched)
            try {
                picker.launch(ImportFileViewModel.MIME_TYPES)
            } catch (ignored: ActivityNotFoundException) {
                back() // un sistema sin selector de documentos: no hay nada que elegir
            }
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ImportFileEvent.Saved -> {
                    event.notice?.let { Toast.makeText(context, noticeText(it), noticeLength(it)).show() }
                    saved(event.textId)
                }
            }
        }
    }

    ImportFileScreen(state) { intent ->
        if (intent == ImportFileIntent.Back) onBack() else viewModel.onIntent(intent)
    }
}

/** El aviso de que faltan el formato o la portada es largo y pide algo: se deja más rato a la vista. */
private fun noticeLength(notice: ImportNotice): Int =
    if (notice == ImportNotice.ASSETS_NOT_SAVED) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
