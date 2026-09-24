package app.lectio.trainer.navigation

import androidx.navigation.NavController
import app.lectio.domain.StepDestination

/*
 * Cómo se mueve la pila en una sesión con plan (docs/02 §4, docs/fase-6-diseno.md §4). Vive aparte de
 * LectioNavHost, que solo conecta cada pantalla con una de estas, para probarlo sin Hilt sobre las mismas
 * rutas tipadas (SessionNavigationTest): la promesa es que atrás nunca lleva a un paso ya hecho, que nunca
 * hay dos anfitriones de la misma sesión y que la fatiga no deja un anfitrión debajo.
 */

/**
 * Al anfitrión de [sessionId]: uno **nuevo**, que sustituye al que hubiera en la pila y a todo lo que tenga
 * encima (`popUpTo<TrainingSession> { inclusive = true }`). Así vuelve un paso hecho —saca el paso y el
 * anfitrión de debajo, y el nuevo pregunta otra vez a la base—, y así se llega desde «Entrenar» al empezar
 * la sesión y desde el inicio al retomarla. Sin él, un doble toque en «Retomar» dejaba dos anfitriones, y el
 * de debajo sobrevivía a cada paso y reaparecía al terminar.
 */
internal fun NavController.showSessionHost(sessionId: String) {
    navigate(TrainingSession(sessionId)) { popUpTo<TrainingSession> { inclusive = true } }
}

/** La pantalla del paso que toca, encima del anfitrión: cuál es lo decide [StepRoutes]. */
internal fun NavController.openStep(destination: StepDestination) {
    navigate(StepRoutes.of(destination))
}

/**
 * Salir de la pantalla de un paso sin terminarlo —atrás, «Volver» en un error o salir de una lectura— vuelve
 * al anfitrión de debajo, que al pasar a primer plano pregunta a la base: si la sesión sigue abierta, ofrece
 * el mismo paso; si el paso la cerró al salir, va al inicio (`TrainingSessionViewModel`). La pantalla del paso
 * no sabe si la cerró, y la navegación tampoco: lo sabe la base.
 */
internal fun NavController.leaveStep() {
    popBackStack()
}

/**
 * La sesión está cerrada con todos sus pasos: la fatiga sustituye al anfitrión, como al cuestionario libre,
 * y atrás desde ella no vuelve a un anfitrión que la vería cerrada y la pediría otra vez.
 */
internal fun NavController.hostToFatigue(sessionId: String) {
    navigate(Fatigue(sessionId)) { popUpTo<TrainingSession> { inclusive = true } }
}

/** Salir de la sesión, ya cerrada como incompleta, o de una que no se pudo leer: al inicio. */
internal fun NavController.leaveToHome() {
    if (!popBackStack<Home>(inclusive = false)) navigate(Home)
}
