package app.lectio.feature.reader

import android.util.Log
import app.lectio.domain.DeviceContext
import app.lectio.feature.reader.block.BlockRunner
import java.util.Locale

/**
 * El informe del bloque de calibración (docs/08 §7) por logcat, con la etiqueta [TAG]: una
 * línea de cabecera, una de resumen y una por ítem con su instante nominal y el real desde el
 * inicio del segmento, para compararlos con la grabación a 240 fps. Lo lee `/timing`; el formato
 * y el procedimiento están en `docs/timing-verification.md`.
 */
internal object CalibrationReport {
    const val TAG = "LectioTiming"

    /** Todo sale del [runner] del bloque: velocidad, fotograma, ítems, registro e interacciones. */
    fun log(
        device: DeviceContext?,
        runner: BlockRunner,
    ) {
        val items = runner.items
        val recorder = runner.recorder
        val r = recorder.report()
        // El periodo **medido** frente al declarado: sin cámara no se mide la latencia entre el reloj de
        // fotogramas y la pantalla (docs/08 §7), pero sí si el refresco declarado es el real. Si no lo es,
        // `frameNanos` miente y con él todos los milisegundos del informe.
        val period = runner.clock.framePeriod()
        Log.i(
            TAG,
            "calibration device=${device?.deviceModel ?: "?"} refreshHz=${device?.displayRefreshHz ?: 0f} " +
                "frameNanos=${runner.frameNanos} wpm=${runner.wpm} items=${items.size} " +
                "interactions=${runner.interactions.size} pauses=${runner.clock.pauseCount} " +
                "measuredFrameNanos=${period.medianIntervalNanos ?: -1} intervals=${period.intervalCount} " +
                "framePeriodValid=${period.valid}",
        )
        Log.i(
            TAG,
            "summary eventCount=${r.eventCount} meanAbsErrorNanos=${r.meanAbsErrorNanos} " +
                "meanSignedErrorNanos=${r.meanSignedErrorNanos} p95AbsErrorNanos=${r.p95AbsErrorNanos} " +
                "maxAbsErrorNanos=${r.maxAbsErrorNanos} meanAbsFrames=${frames(r.meanAbsFrames)} " +
                "p95Frames=${frames(r.p95Frames)} valid=${r.timingValid}",
        )
        recorder.samples(sampleRate = 1).forEach { s ->
            Log.i(
                TAG,
                // TimingSample.onsetOffsetNanos es el instante real desde el inicio del segmento, no una diferencia
                "item=${s.item} segment=${s.segmentIndex} word=${items.wordIndex[s.item]} " +
                    "nominalOnsetNanos=${s.nominalOnsetNanos} actualOnsetNanos=${s.onsetOffsetNanos} " +
                    "onsetErrorNanos=${s.onsetOffsetNanos - s.nominalOnsetNanos} " +
                    "nominalDurationNanos=${s.nominalDurationNanos} actualDurationNanos=${s.actualDurationNanos}",
            )
        }
    }

    private fun frames(value: Double): String = String.format(Locale.ROOT, "%.3f", value)
}
