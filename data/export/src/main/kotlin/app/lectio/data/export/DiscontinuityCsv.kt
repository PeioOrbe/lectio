package app.lectio.data.export

/**
 * `discontinuities.csv`: una fila por **cambio de dispositivo registrado** (v9, fase 7; docs/10 §25d).
 *
 * **No estaba en la lista de docs/03 §5**, como tampoco lo estaba `probes.csv`, y entra por la misma
 * razón: **este hecho no está en ningún otro fichero del paquete**. `sessions.csv` trae un
 * `device_model` por sesión, y de ahí no se puede deducir —no distingue «cambié de móvil y traje mi
 * historial» de «leí una sesión en la tablet», no dice de dónde vino la copia, y no existe hasta que
 * hay una sesión nueva después de restaurar—. Quien dibuje `achieved_wpm` contra el tiempo en R
 * necesita la línea vertical **igual que** el panel de la app: sin ella, el salto entre dos meses se
 * lee como progreso cuando lo que cambió fue la pantalla y el reloj de fotogramas.
 *
 * **Una fila por marca, no por modelo.** `from_device_models` puede traer varios —un volcado del móvil
 * B ya contiene las sesiones que B restauró del A— y van en una sola celda separados por `|`, que es
 * el único separador que no aparece en un `Build.MODEL` ni choca con el `,` de los campos. Partirlas
 * en varias filas haría que `detected_at` dejara de ser única y que contar las filas diera más cortes
 * de los que hubo.
 *
 * **Lo que este fichero no dice, y hay que leerlo antes de fiarse de él.** Que no tenga filas
 * significa «no se registró ningún cambio de dispositivo», **no** «no hubo ninguno». Las dos cosas son
 * indistinguibles: una base que viene de la v8 no tenía dónde registrarlo, y un cambio de móvil hecho
 * con el respaldo del sistema —Auto Backup o la transferencia entre dispositivos— no pasa por la
 * restauración de un volcado y no deja marca. El `README` lo repite con estas palabras (docs/00 P1).
 */
object DiscontinuityCsv {
    val HEADER = listOf(
        "detected_at",
        "from_device_models",
        "to_device_model",
    )

    fun row(mark: DeviceDiscontinuityRecord): List<String> = CsvRow()
        .text(mark.detectedAt.toString())
        .text(mark.fromDeviceModels.joinToString(MODEL_SEPARATOR))
        .text(mark.toDeviceModel)
        .build()

    fun file(marks: List<DeviceDiscontinuityRecord>): String = Csv.file(HEADER, marks.map { row(it) })

    /** El separador de `from_device_models` dentro de su celda. Va aquí para que el diccionario lo cite. */
    const val MODEL_SEPARATOR = "|"
}
