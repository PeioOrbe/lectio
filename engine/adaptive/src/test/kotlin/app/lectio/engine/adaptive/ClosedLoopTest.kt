package app.lectio.engine.adaptive

import app.lectio.engine.metrics.corrected
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import kotlin.math.abs
import kotlin.random.Random

/**
 * Un lector sintético mínimo, solo para encadenar el motor: acierta cada ítem con la probabilidad
 * bruta `0,25 + 0,75·C(w)` (docs/04 §6.1). El de verdad, con perfiles, deriva y los criterios de
 * §6.5, vive en `:tools:simulator`.
 */
private class SimulatedReader(
    private val curve: CurveParams,
    private val random: Random,
) {
    fun read(
        wpm: Int,
        probe: Boolean,
    ): Pair<Observation, Double> {
        val p = 0.25 + 0.75 * CurveSolver.predict(curve, wpm.toDouble())
        val hits = (1..ITEMS).count { random.nextDouble() < p }
        val raw = hits.toDouble() / ITEMS
        return Observation(wpm.toDouble(), corrected(raw, 4), ITEMS.toDouble(), probe) to raw
    }

    companion object {
        const val ITEMS = 6
    }
}

/** Lo que deja cada sesión encadenada: el objetivo antes y después, el motivo, la curva y el sondeo. */
private data class Step(
    val targetBefore: Int,
    val targetAfter: Int,
    val reason: AdjustmentReason,
    val curveActive: Boolean,
    val sustainable: Int,
    val probeNext: Boolean,
)

/**
 * El motor en lazo cerrado, como lo encadenará `:domain`: cada sesión lee al objetivo que dejó la
 * anterior —o al WPM de sondeo cuando toca— y `update` recibe el historial con la observación nueva
 * al final. Aquí solo se prueban las invariantes **del motor** en ese encadenamiento; los tres
 * criterios de aceptación de docs/04 §6.5 —converge, no oscila, sigue la deriva— los mide
 * `SimulatorAcceptanceTest` en `:tools:simulator`, sobre lectores con perfil y deriva, y es el que
 * bloquea (docs/10 §159a). Antes de que existiera el simulador, esa medida vivía en este fichero.
 */
class ClosedLoopTest : StringSpec({

    val config = AdaptiveConfig()
    val snapshot = Fixtures.snapshot
    val sessions = 60

    /** Tres lectores: transición media, estrecha y ancha. */
    val readers = listOf(CurveParams(0.92, 500.0, 40.0), CurveParams(0.90, 450.0, 25.0), CurveParams(0.95, 600.0, 60.0))

    fun simulate(
        curve: CurveParams,
        seed: Int,
        baseline: Int = 280,
        engine: AdaptiveConfig = config,
    ): List<Step> {
        val controller = AdaptiveController(engine)
        val reader = SimulatedReader(curve, Random(seed))
        var state = AdaptiveState.fromBaseline(baseline, snapshot.comprehensionTarget, engine)
        val observations = mutableListOf<Observation>()
        val sustainables = mutableListOf<Int>()
        var probeNext = false
        var probeWpm: Int? = null
        return List(sessions) {
            val wpm = if (probeNext) probeWpm!! else state.currentTargetWpm
            val (obs, raw) = reader.read(wpm, probe = probeNext)
            observations += obs
            val out = controller.update(
                state,
                SessionReport(snapshot, listOf(obs), raw, null),
                BucketHistory(observations.takeLast(engine.window), sustainables.toList(), emptyList()),
            )
            state = out.state
            sustainables += state.sustainableWpm
            probeNext = out.adjustment.probeNext
            probeWpm = out.adjustment.probeWpm
            Step(
                out.adjustment.targetBefore,
                out.adjustment.targetAfter,
                out.adjustment.reason,
                out.adjustment.curveActive,
                state.sustainableWpm,
                probeNext,
            )
        }
    }

    "encadenado, el objetivo nunca se aleja más del 15 % del anterior ni sale de los límites del lector" {
        // docs/10 §88b, sesión a sesión y venga de donde venga la propuesta: reglas, curva o sondeo.
        // Los extremos, en enteros y no con la cuenta del motor: ⌈antes × 85 / 100⌉ y
        // ⌊antes × 115 / 100⌋. En coma flotante, como estaba aquí, el test repetía la del motor
        // —⌊400 × 1,15⌋ = 459 en los dos— y no era un oráculo. Un rango solo ve lo que se pasa, no
        // lo que se queda corto: que el tope no pierda un WPM lo fijan las filas de
        // `AdaptiveControllerTest` (400 → 460, 440 → 506, 380 → 437).
        config.maxStepFraction shouldBe 0.15
        readers.forEach { curve ->
            (1..3).forEach { seed ->
                simulate(curve, seed).forEach { step ->
                    withClue(
                        "lector $curve, semilla $seed, ${step.targetBefore} → ${step.targetAfter} (${step.reason})",
                    ) {
                        val low = maxOf((step.targetBefore * 85 + 99) / 100, config.minTargetWpm)
                        val high = minOf(step.targetBefore * 115 / 100, snapshot.maxWpm)
                        step.targetAfter shouldBeInRange low..high
                        (abs(step.targetAfter - step.targetBefore) * 100 <= step.targetBefore * 15) shouldBe true
                    }
                }
            }
        }
    }

    "la curva gobierna desde la octava observación, y antes las reglas" {
        // docs/10 §87b. Con una observación por sesión, la octava sesión es la primera con curva.
        val steps = simulate(readers.first(), seed = 1)
        val rules = setOf(AdjustmentReason.RULE_INCREASE, AdjustmentReason.RULE_HOLD, AdjustmentReason.RULE_DECREASE)

        steps.take(config.minObservationsForCurve - 1).forEach { step ->
            step.curveActive shouldBe false
            rules shouldContain step.reason
        }
        steps.drop(config.minObservationsForCurve - 1).forEach { step ->
            withClue("con la curva activa el motivo es de curva, de exploración o de sondeo: ${step.reason}") {
                step.curveActive shouldBe true
                (step.reason in rules) shouldBe false
            }
        }
    }

    "el lazo es determinista: misma semilla, misma trayectoria; otra semilla, otra" {
        simulate(readers.first(), seed = 7) shouldBe simulate(readers.first(), seed = 7)
        (simulate(readers.first(), seed = 7) == simulate(readers.first(), seed = 8)) shouldBe false
    }

    "con la exploración, el sondeo por racha y el detector de cambio apagados, el motor es bit a bit el de antes" {
        // La huella se grabó el 21-09-2026 con el motor anterior a `exploreOnHighStreak` y
        // `probeOnHighStreak`, sobre este mismo lazo: tres lectores × tres semillas × 60 sesiones,
        // objetivo tras cada sesión (T), sostenible estimada (S) y motivo por su nombre entero, con
        // «!» si programó sondeo (R). El nombre entero y no la inicial: con la inicial, CURVE,
        // CURVE_CAPPED y CURVE_EXPLORE eran la misma «C», y una propuesta de la curva que saliera
        // etiquetada como exploración con el mismo objetivo pasaba sin ruido. Si cambia algo con los
        // dos apagados, no es una mejora del mecanismo nuevo: es una regresión del motor de siempre. El
        // detector de cambio (`changeDetection`, del mismo día) tampoco la mueve a null: la huella es
        // anterior a él y pasa igual.
        val off = config.copy(exploreOnHighStreak = false, probeOnHighStreak = false, changeDetection = null)
        readers.forEachIndexed { r, curve ->
            (1..3).forEach { seed ->
                val steps = simulate(curve, seed, engine = off)
                val targets = steps.joinToString(" ") { it.targetAfter.toString() }
                val sustainables = steps.joinToString(" ") { it.sustainable.toString() }
                val reasons = steps.joinToString(" ") { it.reason.name + if (it.probeNext) "!" else "" }
                withClue("lector $r, semilla $seed") {
                    targets shouldBe LegacyTrace.targets[r * 3 + seed - 1]
                    sustainables shouldBe LegacyTrace.sustainables[r * 3 + seed - 1]
                    reasons shouldBe LegacyTrace.reasons[r * 3 + seed - 1]
                }
            }
        }
    }
})

/**
 * La huella del motor sin exploración (21-09-2026): por lector (0, 1, 2) y semilla (1, 2, 3), en ese
 * orden. Los motivos se regrabaron el mismo día con su nombre entero, sobre el mismo motor: las
 * iniciales de antes coinciden con ellos una a una, y los objetivos y las sostenibles no cambiaron.
 * El tope en decimal exacto (`AdaptiveController`, también del 21-09-2026) no la movió: ninguna de
 * sus 540 sesiones topa hacia arriba desde uno de los 22 objetivos en los que la coma flotante
 * perdía un WPM, así que no hubo que regrabarla.
 */
private object LegacyTrace {
    val targets = listOf(
        "280 280 280 280 280 280 280 303 319 335 333 348 363 378 360 372 384 383 394 393 404 415 414 402 410 " +
            "409 399 405 399 398 398 397 392 396 396 399 400 404 407 403 407 412 415 415 411 412 408 411 411 410 " +
            "413 412 406 398 404 405 404 401 402 405",
        "280 280 280 280 280 294 294 338 340 356 372 388 386 370 346 339 346 352 345 350 353 359 364 370 369 " +
            "368 373 373 378 383 377 376 386 386 390 395 395 394 399 404 403 402 402 392 391 390 394 386 389 390 " +
            "391 388 388 391 400 411 406 404 407 409",
        "259 259 259 259 259 272 272 272 287 301 316 332 348 364 381 344 355 366 373 383 394 405 416 415 414 " +
            "413 421 430 419 427 426 425 421 421 421 424 417 417 420 419 422 425 425 424 424 419 421 421 423 425 " +
            "427 427 427 425 424 426 428 427 429 427",
        "280 280 280 280 280 280 280 303 319 335 333 348 363 378 360 372 384 369 379 370 378 386 385 376 379 " +
            "385 391 398 390 384 384 378 373 377 377 380 381 384 388 384 388 390 392 393 390 390 388 390 390 390 " +
            "392 389 382 383 387 388 386 386 384 386",
        "280 280 280 280 280 294 294 338 340 356 372 388 386 370 346 331 331 336 330 335 334 342 347 351 351 " +
            "350 354 354 358 362 357 359 363 362 366 370 373 372 376 380 379 378 378 370 369 369 372 366 369 366 " +
            "366 364 363 365 372 380 378 376 379 380",
        "259 259 259 259 259 259 259 237 249 248 247 257 268 279 291 265 273 282 284 293 302 311 321 331 342 " +
            "340 351 362 361 372 370 369 379 378 387 397 375 368 374 380 391 398 390 390 393 386 389 389 392 395 " +
            "397 397 396 394 396 396 398 397 399 397",
        "280 280 280 280 280 280 294 338 379 398 417 435 451 467 449 460 470 458 466 465 471 477 477 470 477 " +
            "477 482 488 481 477 477 472 467 471 471 474 476 480 483 479 482 488 491 491 487 487 486 489 488 487 " +
            "489 488 477 468 474 475 472 475 476 482",
        "280 280 294 294 294 309 309 355 356 372 387 403 401 385 373 378 386 394 384 391 396 403 410 417 416 " +
            "415 421 421 427 433 425 425 430 436 442 447 453 453 458 464 464 463 462 456 454 453 458 448 450 453 " +
            "456 454 455 458 463 467 466 465 467 470",
        "280 280 280 280 280 294 294 338 356 374 392 410 428 445 443 412 421 428 427 435 442 450 461 460 468 " +
            "467 474 481 480 487 486 486 485 484 480 484 479 479 483 483 486 490 489 489 491 484 487 486 489 488 " +
            "491 490 492 488 489 492 494 495 497 497",
    )
    val sustainables = listOf(
        "283 312 331 323 317 312 307 303 319 335 333 348 363 378 360 372 384 383 394 393 404 415 414 402 410 " +
            "409 399 405 399 398 398 397 392 396 396 399 400 404 407 403 407 412 415 415 411 412 408 411 411 410 " +
            "413 412 406 398 404 405 404 401 402 405",
        "321 339 331 344 354 363 356 364 340 356 372 388 386 370 346 339 346 352 345 350 353 359 364 370 369 " +
            "368 373 373 378 383 377 376 386 386 390 395 395 394 399 404 403 402 402 392 391 390 394 386 389 390 " +
            "391 388 388 391 400 411 406 404 407 409",
        "188 199 206 236 258 276 274 272 287 301 316 332 348 364 381 344 355 366 373 383 394 405 416 415 414 " +
            "413 421 430 419 427 426 425 421 421 421 424 417 417 420 419 422 425 425 424 424 419 421 421 423 425 " +
            "427 427 427 425 424 426 428 427 429 427",
        "283 312 331 323 317 312 307 303 319 335 333 348 363 378 360 372 384 369 379 370 378 386 385 376 379 " +
            "385 391 398 390 384 384 378 373 377 377 380 381 384 388 384 388 390 392 393 390 390 388 390 390 390 " +
            "392 389 382 383 387 388 386 386 384 386",
        "321 339 331 344 354 363 356 364 340 356 372 388 386 370 346 331 331 336 330 335 334 342 347 351 351 " +
            "350 354 354 358 362 357 359 363 362 366 370 373 372 376 380 379 378 378 370 369 369 372 366 369 366 " +
            "366 364 363 365 372 380 378 376 379 380",
        "188 199 206 210 236 237 237 237 249 248 247 257 268 279 291 265 273 282 284 293 302 311 321 331 342 " +
            "340 351 362 361 372 370 369 379 378 387 397 375 368 374 380 391 398 390 390 393 386 389 389 392 395 " +
            "397 397 396 394 396 396 398 397 399 397",
        "283 312 331 323 337 347 356 365 379 398 417 435 451 467 449 460 470 458 466 465 471 477 477 470 477 " +
            "477 482 488 481 477 477 472 467 471 471 474 476 480 483 479 482 488 491 491 487 487 486 489 488 487 " +
            "489 488 477 468 474 475 472 475 476 482",
        "321 339 352 364 373 380 373 381 356 372 387 403 401 385 373 378 386 394 384 391 396 403 410 417 416 " +
            "415 421 421 427 433 425 425 430 436 442 447 453 453 458 464 464 463 462 456 454 453 458 448 450 453 " +
            "456 454 455 458 463 467 466 465 467 470",
        "283 279 276 300 317 330 325 338 356 374 392 410 428 445 443 412 421 428 427 435 442 450 461 460 468 " +
            "467 474 481 480 487 486 486 485 484 480 484 479 479 483 483 486 490 489 489 491 484 487 486 489 488 " +
            "491 490 492 488 489 492 494 495 497 497",
    )
    val reasons = listOf(
        "RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD CURVE CURVE CURVE CURVE CURVE CURVE " +
            "CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE " +
            "CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT " +
            "CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! " +
            "PROBE_RESULT CURVE CURVE CURVE",
        "RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_INCREASE RULE_HOLD CURVE_CAPPED CURVE CURVE CURVE " +
            "CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE " +
            "CURVE CURVE CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE " +
            "CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! " +
            "PROBE_RESULT CURVE CURVE CURVE CURVE",
        "RULE_DECREASE RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_INCREASE RULE_HOLD CURVE CURVE CURVE CURVE CURVE " +
            "CURVE CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE " +
            "CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! " +
            "PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE " +
            "CURVE CURVE! PROBE_RESULT CURVE CURVE",
        "RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD CURVE CURVE CURVE CURVE CURVE CURVE " +
            "CURVE CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE " +
            "CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE " +
            "CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT " +
            "CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE",
        "RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_INCREASE RULE_HOLD CURVE_CAPPED CURVE CURVE CURVE " +
            "CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE " +
            "CURVE CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE " +
            "CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE " +
            "CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE CURVE",
        "RULE_DECREASE RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD CURVE CURVE CURVE CURVE CURVE " +
            "CURVE CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE " +
            "CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! " +
            "PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE " +
            "CURVE CURVE! PROBE_RESULT CURVE CURVE",
        "RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_INCREASE CURVE_CAPPED CURVE CURVE CURVE " +
            "CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT " +
            "CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE " +
            "CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT " +
            "CURVE CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE",
        "RULE_HOLD RULE_HOLD RULE_INCREASE RULE_HOLD RULE_HOLD RULE_INCREASE RULE_HOLD CURVE_CAPPED CURVE CURVE " +
            "CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE " +
            "CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE CURVE CURVE " +
            "CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! " +
            "PROBE_RESULT CURVE CURVE CURVE CURVE CURVE!",
        "RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_HOLD RULE_INCREASE RULE_HOLD CURVE CURVE CURVE CURVE CURVE " +
            "CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE " +
            "CURVE CURVE CURVE CURVE CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT " +
            "CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT CURVE CURVE CURVE CURVE! " +
            "PROBE_RESULT CURVE CURVE CURVE CURVE! PROBE_RESULT",
    )
}
