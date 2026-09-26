// Ajustes (docs/07 §9). En la fase 1, las secciones que el lector necesita: velocidad,
// temporización, ORP y apariencia, con los controles del lector. El resto llega con su fase.
// En la fase 7, la sección 7 «Datos»: exportar los tres formatos de docs/03 §5 y restaurar un
// volcado, que hasta ahora no tenían botón aunque la maquinaria estuviera escrita y probada.

plugins {
    id("lectio.android.feature")
}

android {
    namespace = "app.lectio.feature.settings"
}

dependencies {
    // El selector del sistema: CreateDocument para elegir dónde se escribe una exportación y
    // OpenDocument para elegir el volcado que se restaura. Y RequestPermission, para POST_NOTIFICATIONS.
    implementation(libs.androidx.activity.compose)

    // --- Por qué una pantalla ve dos módulos de datos, que es lo que hay que arreglar luego ---
    //
    // «Datos» tiene que decir **por qué** un fichero no se puede restaurar, y cada uno de los tres
    // motivos se arregla distinto (`BackupRefusal`, en :data:export). Hoy ese vocabulario no está en
    // :domain: `DataImporter.restore` **lanza**, y la excepción que transporta el motivo
    // (`BackupRefusedException`) vive en :data:sessions. Sin estas dos dependencias la pantalla solo
    // podría decir «no se pudo», que es exactamente lo que docs/08 §8 pide no decir.
    //
    // Está acotado a un fichero: solo `AndroidSettingsData` los importa. El ViewModel, la pantalla y
    // los tests hablan de `RestoreRefusal` y `DataResult`, que son de este módulo, así que mover el
    // vocabulario a :domain —y que `restore` devuelva un sellado en vez de lanzar— es un cambio de ese
    // fichero y de estas dos líneas, no de la pantalla.
    implementation(project(":data:export"))
    implementation(project(":data:sessions"))
}
