package app.lectio.trainer

import android.app.Application
import dagger.hilt.android.HiltAndroidApp

/** Raíz del grafo de Hilt (docs/10 §16a). */
@HiltAndroidApp
class LectioApplication : Application()
