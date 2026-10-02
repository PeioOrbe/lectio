package app.lectio.trainer.navigation

import androidx.navigation.NavController
import app.lectio.core.model.SessionOrigin
import app.lectio.domain.StepDestination
import app.lectio.domain.purposeOf

/*
 * Cómo se mueve la pila en una sesión con plan (docs/02 §4, docs/02 §4). Vive aparte de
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
internal inline fun <reified T : Any> NavController.leaveStep() {
    goBackFrom<T>()
}

/**
 * Atrás desde [T], que es **la pantalla cuyo botón se ha tocado**, no «la de arriba».
 *
 * `popBackStack()` a secas desapila lo que haya encima cuando se ejecuta, y eso convierte un toque
 * repetido en dos pantallas perdidas. Con el inicio debajo se queda sin destino que pintar: la app sigue
 * viva y en primer plano enseñando una pantalla **en blanco** de la que solo se sale con el atrás del
 * sistema. No hace falta nada rebuscado —dos toques seguidos en el «Atrás» de la barra, que es un toque y
 * su repetición—: el primero desapila la pantalla y el segundo, que llega antes de que esa pantalla deje
 * de estar compuesta, desapila lo que ahora está arriba. Comprobado en el emulador el 30-09-2026: en
 * Estadísticas, Ajustes y Perfil deja la app en blanco, y desde la ficha de un texto salta la biblioteca
 * y cae en el inicio.
 *
 * Nombrar [T] lo arregla **por construcción** y no por temporización: el segundo toque pide desapilar una
 * pantalla que ya no está en la pila, y no hace nada. Es el mismo defecto que `showSessionHost` arregló en
 * la navegación **hacia delante** («un doble toque en “Retomar” dejaba dos anfitriones»), en la dirección
 * contraria y con peor final: hacia delante sobra una pantalla, hacia atrás no queda ninguna.
 *
 * La condición de que haya algo debajo es la última red: salir de la app es cosa del atrás del sistema,
 * que cierra la actividad, y ningún botón de la barra lo hace.
 */
internal inline fun <reified T : Any> NavController.goBackFrom() {
    if (previousBackStackEntry != null) popBackStack<T>(inclusive = true)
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

/**
 * De Ejercicios al **texto continuo en dos columnas** (docs/10 §119c, docs/07 §4.1), sobre el trozo de
 * «Seguir leyendo»: el modo 1 libre con dos columnas, que va a sus preguntas, a la fatiga y al resumen, y al
 * terminar vuelve a Ejercicios. Las columnas van en la ruta porque son lo único que lo separa del modo 1 de
 * siempre; sin ellas la variante sería la condición de control con otro nombre, y no la maquetación de
 * periódico que se quiere medir.
 */
internal fun NavController.openColumnsText(
    textId: String,
    segmentId: String,
) {
    // un doble toque no deja dos lecturas en columnas, cada una con su sesión (docs/02 §4, LectioNavHost.kt)
    navigate(Conventional(textId, segmentId, columns = StepRoutes.TWO_COLUMNS)) { launchSingleTop = true }
}

/**
 * Del resumen del lector RSVP a su cuestionario: «Medir», o la sesión del programa de niveles, que va derecha
 * a él al terminar (docs/07 §5 y §7.4). El cuestionario **sustituye** al lector: al terminarlo, atrás vuelve a
 * donde se empezó a leer y no a un resumen que ya no dice la verdad, porque la comprensión acaba de medirse.
 *
 * **Uno solo aunque llegue dos veces** (docs/02 §4). El segundo toque llega con el lector ya fuera de la pila:
 * su `popUpTo` no encuentra nada que quitar y, sin `launchSingleTop`, apilaría un segundo `Comprehension`
 * encima del primero, con su propio cuestionario de la misma sesión. Es la mitad de la navegación; la otra, el
 * cerrojo por sesión de `ReaderViewModel.measure`, impide que el lector lo pida dos veces. Igual que el
 * cuestionario del libro desde el lector (R6).
 */
internal fun NavController.readerToQuestions(sessionId: String) {
    navigate(Comprehension(sessionId)) {
        popUpTo<Reader> { inclusive = true }
        launchSingleTop = true
    }
}

/**
 * De una lectura del modo 1 a su cuestionario, con el **para qué** que dice el origen de su sesión
 * (`purposeOf`, docs/06 §1): `BASELINE` solo admite corpus curado sin usar, y entrenar acepta lo que haya.
 * El cuestionario sustituye a la lectura en la pila, como en el lector, para que atrás vuelva a donde se
 * empezó a leer y no a un texto que ya se leyó.
 *
 * **El `purpose` viaja por la ruta y no se deduce en el cuestionario**: es lo que dice `Comprehension`, y
 * es lo que hace que no se pueda cambiar a mitad de una medida. Se perdía aquí —toda lectura preguntaba
 * para entrenar, también la línea base—, y no fallaba nada: la regla de oro se rompía en silencio.
 *
 * Con `launchSingleTop`, como [readerToQuestions], aunque `finish` del modo 1 ya tenga su cerrojo: si el
 * evento llegara dos veces, el segundo no apila otro cuestionario sobre el primero.
 */
internal fun NavController.conventionalToQuestions(
    sessionId: String,
    origin: SessionOrigin,
) {
    navigate(Comprehension(sessionId, purpose = purposeOf(origin).name)) {
        popUpTo<Conventional> { inclusive = true }
        launchSingleTop = true
    }
}
