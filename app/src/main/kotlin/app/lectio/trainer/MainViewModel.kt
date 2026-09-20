package app.lectio.trainer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.AppThemeMode
import app.lectio.domain.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Lo que la Activity necesita más allá de la navegación: el tema fuera del lector (docs/07 §9,
 * docs/10 §108c) y lo que otra app compartió con Lectio ([SharedContent]), que espera aquí a que la
 * navegación lo recoja.
 */
@HiltViewModel
class MainViewModel @Inject constructor(settings: SettingsRepository) : ViewModel() {
    val appThemeMode: StateFlow<AppThemeMode> = settings.preferences
        .map { it.appThemeMode }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), AppThemeMode.SYSTEM)

    private val _shared = MutableStateFlow<SharedContent?>(null)

    /** Lo compartido que todavía no se ha abierto; se recoge una vez, con [consumeShared]. */
    val shared: StateFlow<SharedContent?> = _shared.asStateFlow()

    /** El texto compartido que la pantalla de pegar recibe al abrirse; sobrevive a la navegación. */
    var sharedText: String? = null
        private set

    fun offer(content: SharedContent?) {
        if (content != null) _shared.value = content
    }

    /** La navegación ya lo abrió: no se vuelve a abrir al girar ni al volver. */
    fun consumeShared() {
        val content = _shared.value
        if (content is SharedContent.Text) sharedText = content.text
        _shared.value = null
    }

    /** La pantalla de pegar ya tiene el texto: el siguiente pegado empieza vacío. */
    fun clearSharedText() {
        sharedText = null
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
