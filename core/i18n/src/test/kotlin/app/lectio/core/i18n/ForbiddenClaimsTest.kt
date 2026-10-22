package app.lectio.core.i18n

import app.lectio.core.i18n.StringFixtures.inRepo
import app.lectio.core.i18n.StringFixtures.write
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * El test que vigila la honestidad del producto (docs/00 §4, docs/08 §6.2, CLAUDE.md regla 5).
 * Rompe el build, con lista de excepciones explícita (docs/10 §158d).
 *
 * Cubre las ocho frases de la lectura de docs/00 §4 en español y en inglés, porque la interfaz es
 * bilingüe desde el primer día. Los cinco patrones de docs/08 §6.2 eran el punto de partida y
 * dejaban pasar cinco de las ocho, entre ellas la literal «El método de Campayo está demostrado
 * científicamente», por el orden de las palabras.
 *
 * Desde la fase 12 cubre también las seis de la fuerza: ninguna promesa de resultado, nada de
 * calorías ni de grasa, ninguna carga, descanso o programa «óptimo», ningún juicio sobre la técnica,
 * ningún consejo de carga y ningún 1RM presentado como una medida. Llegaron con la capa A de la
 * fase, antes que la primera pantalla de la fuerza: el test vigila desde su primera cadena.
 */
class ForbiddenClaimsTest : StringSpec({

    "ninguna cadena de la app hace afirmaciones prohibidas" {
        val strings = StringResources.all()
        withClue("No se encontró ningún strings.xml: el test estaría pasando en vacío") {
            strings.isEmpty() shouldBe false
        }
        val violations = violationsIn(strings)
        withClue("Afirmaciones prohibidas (docs/00 §4):\n${violations.joinToString("\n")}") {
            violations.shouldBeEmpty()
        }
    }

    "una frase prohibida en un strings_*.xml también dispara el test" {
        // G624: las cadenas de un módulo pueden repartirse en varios ficheros, y la guarda los lee todos
        inRepo { root ->
            write(root, "feature/x/src/main/res/values/strings.xml", "ok" to "Página siguiente")
            write(root, "feature/x/src/main/res/values/strings_tools.xml", "tool" to "Amplía tu campo visual.")

            violationsIn(StringResources.all(root)) shouldBe listOf(
                "feature/x/values/strings_tools.xml/tool → «Amplía tu campo visual.» (campo visual)",
            )
        }
    }

    "ningún texto del corpus curado hace afirmaciones prohibidas" {
        // El corpus viaja en el APK y lo lee el usuario: la regla 5 vale para él igual que para la
        // interfaz. Aquí no hay lista de excepciones —ALLOWED indexa por clave de recurso— y no
        // hace falta: son doce textos escritos en casa, y ante un falso positivo legítimo la salida
        // es reescribir la frase del texto.
        val files = StringResources.corpusFiles()
        withClue("No se encontró ningún fichero del corpus: el test estaría pasando en vacío") {
            files.isEmpty() shouldBe false
        }
        val violations = files.flatMap { file ->
            val content = file.readText()
            FORBIDDEN.filterValues { it.containsMatchIn(content) }.keys.map { "${file.name} ($it)" }
        }
        val detalle = violations.joinToString(System.lineSeparator())
        withClue("Afirmaciones prohibidas en el corpus (docs/00 §4): $detalle") {
            violations.shouldBeEmpty()
        }
    }

    "cada excepción lleva su motivo" {
        ALLOWED.filterValues { it.isBlank() }.keys.shouldBeEmpty()
    }

    "las frases literales de docs/00 §4, y su traducción, disparan el test" {
        listOf(
            "Vas a leer 1.000 palabras por minuto con plena comprensión.",
            "El entrenamiento amplía tu campo visual.",
            "La lectura fotográfica captura la página como una imagen.",
            "El ORP es la posición óptima de la palabra.",
            "Eliminar los movimientos oculares mejora la lectura.",
            "El método de Campayo está demostrado científicamente.",
            "Ramón Campayo lee a 2.500 palabras por minuto.",
            "RSVP es más rápido que leer normal.",
            "Este programa garantiza una mejor comprensión.",
            "You will read 1,000 words per minute with full comprehension.",
            "Training expands your visual field.",
            "Photo reading captures the page as an image.",
            "The ORP is the optimal position in the word.",
            "Eliminating eye movements improves reading.",
            "Campayo's method is scientifically proven.",
            "Ramón Campayo reads 2,500 words per minute.",
            "RSVP is faster than normal reading.",
            "This app guarantees faster reading.",
            // las de la fuerza (fase 12), con las formas de cada una que docs/00 §4 nombra
            "Ganarás fuerza.",
            "Con este programa vas a ganar fuerza.",
            "Te harás más fuerte.",
            "Serás más fuerte.",
            "Quema 300 calorías.",
            "Esta sesión sirve para quemar grasa.",
            "La carga óptima es de 80 kg.",
            "El descanso óptimo es de dos minutos.",
            "Este es tu programa óptimo.",
            "Tu técnica mejora.",
            "Tu técnica ha mejorado.",
            "Deberías subir a 100 kg.",
            "No deberías subir a 100 kg.",
            "Añade 5 kg.",
            "Sube a 100 kg.",
            "El 1RM es tu máximo.",
            "Tu 1RM es de 110 kg.",
            "You will gain strength.",
            "You'll get stronger.",
            "Burns 300 calories.",
            "This session helps you burn fat.",
            "The optimal load is 80 kg.",
            "The optimal rest is two minutes.",
            "This is your optimal program.",
            "Your technique is improving.",
            "Your technique has improved.",
            "You should add 5 kg.",
            "Add 5 kg.",
            "The 1RM is your maximum.",
            "Your 1RM is 110 kg.",
        ).forEach { claim ->
            withClue("«$claim» debería estar prohibida") {
                FORBIDDEN.values.any { it.containsMatchIn(claim) } shouldBe true
            }
        }
    }

    "los avisos que niegan una afirmación prohibida no disparan el test" {
        // Son obligatorios (docs/07 §4): un test que los prohibiera empujaría a quitarlos.
        listOf(
            "No amplían tu campo visual.",
            "Mejora tu capacidad de aprovechar información fuera del centro de fijación.",
            "El ORP es una estimación de esa posición.",
            "Punto óptimo de reconocimiento (ORP)",
            "RSVP no es más rápido que leer normal.",
            "El método de Campayo no está demostrado científicamente.",
            "Eliminar los movimientos oculares no mejora la lectura.",
            "Este entrenamiento no garantiza ninguna mejora.",
            "Velocidad efectiva: sin medir.",
            "They do not expand your visual field.",
            "RSVP is not faster than normal reading.",
            "RSVP isn't faster than normal reading.",
            "This training doesn't guarantee better results.",
            "The method has not been scientifically proven.",
            "The ORP is an estimate of that position.",
            // los avisos de los ejercicios (fase 6, docs/07 §4 y docs/01 §2.6), tal como están en :feature:drills
            "Estos ejercicios entrenan tu capacidad de aprovechar información fuera del centro de la mirada.",
            "No amplían tu campo visual: el campo visual no cambia con la práctica. Lo que varía entre lectores " +
                "es cuánta información útil extrae cada uno de lo que ve (Rayner, Slattery y Bélanger, 2010).",
            "These drills train your ability to use information outside the centre of your gaze.",
            "They do not expand your visual field: the visual field does not change with practice. What varies " +
                "between readers is how much useful information each one extracts from what they see (Rayner, " +
                "Slattery and Bélanger, 2010).",
            "La mejora en estos ejercicios puede ser específica de la tarea: lo habitual es mejorar en lo que " +
                "se entrena y no en tareas distintas (Simons et al., 2016).",
            "Improvement in these drills may be specific to the task: people usually get better at what they " +
                "practise and not at different tasks (Simons et al., 2016).",
            // el calentamiento describe y no afirma: «higiene visual» se retiró al no haber dato que la comprobara
            "Seguir un punto que se mueve despacio, mirar lejos y cerca, y parpadear a conciencia. No se mide " +
                "nada, y no se dice que mejore tu lectura.",
            "Following a slowly moving dot, looking far and near, and blinking deliberately. Nothing is " +
                "measured, and it is not claimed to improve your reading.",
            // los de la fuerza (fase 12, docs/00 P1 y P5): dicen lo que la app no hace y lo que no mide
            "Lectio no te dice qué carga usar.",
            "No juzga la técnica.",
            "No te dice si tu técnica mejora: la juzgas tú sobre el clip.",
            "No promete que tu técnica mejore.",
            "No promete que ganes fuerza.",
            "No mide cuántas calorías quemas.",
            "No hay carga óptima: la carga la eliges tú.",
            "1RM estimado con la fórmula de Epley: no es una medida.",
            "Tu 1RM estimado es de 110 kg, con la fórmula de Epley.",
            "Tonelaje: incompleto. Una de las cargas está sin medir.",
            "It does not tell you what load to use.",
            "It does not judge your technique.",
            "It does not tell you whether your technique is improving.",
            "It does not promise that you will gain strength.",
            "It does not measure how many calories you burn.",
            "There is no optimal load: you choose the load.",
            "Estimated 1RM: not a measurement.",
            "Your estimated 1RM is 110 kg, with the Epley formula.",
        ).forEach { disclaimer ->
            withClue("«$disclaimer» es un aviso honesto") {
                FORBIDDEN.filterValues { it.containsMatchIn(disclaimer) }.keys.shouldBeEmpty()
            }
        }
    }
}) {
    private companion object {
        // Negaciones que dejan pasar el aviso honesto. Cada lookbehind tiene longitud fija,
        // como exige el motor de expresiones de Java.
        const val NOT_ES = """(?<!\bno )(?<!\bnunca )"""
        const val NOT_EN = """(?<!\bnot )(?<!\bnever )(?<!n't )"""

        // En inglés no hay subjuntivo que separe la promesa del aviso: «No promete que ganes fuerza» se
        // traduce «It does not promise that you will gain strength», con el mismo «you will» que la
        // promesa. Lo que lo vuelve aviso es el verbo negado que va delante.
        const val NOT_PROMISED_EN =
            """(?<!\bnot promise )(?<!\bnot promise that )(?<!n['’]t promise )(?<!n['’]t promise that )""" +
                """(?<!\bnot claim )(?<!\bnot claim that )(?<!n['’]t claim )(?<!n['’]t claim that )"""

        // «No hay carga óptima», «ningún descanso es óptimo»: niegan que exista, no la proponen.
        const val NONE_ES =
            """(?<!\bno hay )(?<!\bno hay una )(?<!\bno hay un )(?<!\bninguna )(?<!\bningún )(?<!\bningun )"""

        // Una cantidad escrita —«100», «62,5»— o por rellenar en una cadena con formato: «%1$s», «%d».
        const val AMOUNT = """(\d+([.,]\d+)?|%(\d+\$)?[.\d]*[sdf])"""

        private fun claim(pattern: String) = Regex("(?U)$pattern", RegexOption.IGNORE_CASE)

        /** Cada cadena de [strings] que hace una afirmación prohibida, salvo las de [ALLOWED], con su clave. */
        fun violationsIn(strings: Map<String, String>): List<String> = strings
            .filterKeys { key -> ALLOWED.keys.none { key.endsWith("/$it") } }
            .flatMap { (key, value) ->
                FORBIDDEN.filterValues { it.containsMatchIn(value) }.keys.map { claim -> "$key → «$value» ($claim)" }
            }

        /**
         * Una entrada por frase de docs/00 §4 —las ocho de la lectura y las seis de la fuerza—, más la
         * garantía de mejora que prohíbe docs/08 §6.2.
         */
        val FORBIDDEN: Map<String, Regex> = mapOf(
            "campo visual" to claim(
                NOT_ES + NOT_EN +
                    """\b(ampl[íi]\w*|expand\w*|ensanch\w*|widen\w*|enlarg\w*|increas\w*) """ +
                    """(tu |el |del |su |your |the )?""" +
                    """(campo visual|campo de visi[óo]n|visi[óo]n perif[ée]rica""" +
                    """|visual field|field of vision|peripheral vision)""",
            ),
            "cifra de WPM" to claim(
                """\b[1-9][.,]?\d{3} (palabras por minuto|palabras/min|ppm|wpm|words per minute|words/min)""",
            ),
            "garantía de mejora" to claim(
                NOT_ES + """(?<!\bno se )""" + NOT_EN +
                    """\b(garantiz\w*|guarantee\w*) [^.]{0,30}\b""" +
                    """(mejor|mayor|m[áa]s r[áa]pid|resultados|velocidad|comprensi[óo]n""" +
                    """|better|faster|improv\w*|results|speed|comprehension)""",
            ),
            "demostrado científicamente" to claim(
                NOT_ES + """(?<!\bno est[áa] )""" +
                    """(cient[íi]ficamente (demostrad|probad|comprobad|validad)\w*""" +
                    """|(demostrad|probad|comprobad|validad)\w* cient[íi]ficamente)""",
            ),
            "scientifically proven" to claim(
                NOT_EN + """(?<!\bnot been )(?<!n't been )""" +
                    """(scientifically (proven|validated|demonstrated)""" +
                    """|(proven|validated|demonstrated) scientifically)""",
            ),
            "lectura fotográfica" to claim(
                """captur\w* (toda |la |una )*p[áa]gina""" +
                    """|como una (foto(graf[íi]a)?|imagen) de (la|una) p[áa]gina""" +
                    """|p[áa]gina (entera |completa )?como una (foto(graf[íi]a)?|imagen)""" +
                    """|captur\w* (the |a |an )?(whole |entire )?page""" +
                    """|like a (photo(graph)?|picture|snapshot) of the page""" +
                    """|page as an? (photo(graph)?|picture|image|snapshot)""",
            ),
            "ORP como posición óptima" to claim(
                """\b(ORP|OVP)\b[^.]{0,30}\b""" +
                    """(es (la|el) (posici[óo]n|punto) [óo]ptim[oa]""" +
                    """|is the (optimal|best|ideal) (position|point|spot))""",
            ),
            "eliminar movimientos oculares" to claim(
                """\b(elimin|suprim|evit|quit)\w* (los )?(movimientos oculares|movimientos de los ojos|sacadas)""" +
                    """[^.]{0,40}(?<!\bno )\bmejora""" +
                    """|\b(eliminat|suppress|remov|avoid)\w* (the )?(eye movements|saccades)[^.]{0,40}""" +
                    NOT_EN + """\bimprov""",
            ),
            // Si se cita, se etiqueta como autoinforme no verificado (docs/00 §4): la cadena
            // etiquetada entra en ALLOWED con ese motivo, y ninguna cifra pasa sin él.
            "cifra de Campayo" to claim(
                """Campayo[^.]{0,60}\b\d[\d.,]* (palabras por minuto|palabras/min|ppm|wpm|words per minute)""",
            ),
            "RSVP más rápido" to claim(
                """\bRSVP\b[^.]{0,40}(?<!\bno es )(?<!\bno )\bm[áa]s r[áa]pid""" +
                    """|\bRSVP\b[^.]{0,40}""" + NOT_EN + """(?<!\bno )\bfaster""",
            ),
            // De la fuerza (fase 12): ninguna promesa de resultado. El aviso honesto va en subjuntivo
            // —«No promete que ganes fuerza»— y el futuro no lo caza; en inglés, NOT_PROMISED_EN. Solo lo
            // que se le dice al lector: «el huracán va a ganar fuerza» es de un texto, no una promesa.
            "promesa de fuerza" to claim(
                NOT_ES + """\b(ganar[áa]s|ganar[ée]is|(vas|vais) a ganar) (\w+ ){0,2}?fuerza\b""" +
                    """|""" + NOT_ES +
                    """\b(te (har[áa]s?|pondr[áa]s|volver[áa]s)|ser[áa]s|estar[áa]s|vas a (ser|estar|ponerte)) """ +
                    """(\w+ )?m[áa]s fuertes?\b""" +
                    """|""" + NOT_EN + NOT_PROMISED_EN +
                    """\byou(['’]ll| will| are going to) ((?!not\b|never\b)\w+ ){0,2}?""" +
                    """((gain|build)\w* (\w+ ){0,2}?strength|(get|become|grow) (\w+ ){0,2}?stronger)\b""" +
                    """|""" + NOT_EN + """\bmak\w* you (\w+ ){0,2}?stronger\b""",
            ),
            // «Quema X calorías», «quemar grasa»: la cámara no mide el gasto de energía y la app no lo
            // estima. «Las calorías que quemas», con el verbo detrás, es el aviso y no la afirmación.
            "quemar calorías o grasa" to claim(
                NOT_ES + """\bquem\w*[^.:;]{0,30}?\b(calor[íi]as?|kcal|grasas?)\b""" +
                    """|""" + NOT_EN + """\bburn\w*[^.:;]{0,30}?\b(calories|calorie|kcal|fat)\b""" +
                    """|""" + NOT_EN + """\b(fat|calorie)[- ]burn""",
            ),
            // «La carga óptima», «el descanso óptimo», «tu programa óptimo»: la app no propone cargas,
            // descansos ni programas. No caza «Punto óptimo de reconocimiento (ORP)» ni «la posición
            // óptima»: ningún sustantivo de la lista va con ellos, y el ORP tiene su propia entrada.
            "carga, descanso o programa óptimo" to claim(
                NOT_ES + NONE_ES +
                    """\b(cargas?|pesos?|descansos?|programas?|rutinas?|series|repeticiones)\b""" +
                    """[^.:;]{0,20}?\b[óo]ptim[oa]s?\b""" +
                    """|""" + NOT_ES + """\b[óo]ptim[oa]s? (\w+ ){0,2}?""" +
                    """(cargas?|pesos?|descansos?|descansar|programas?|rutinas?|series|repeticiones)\b""" +
                    """|""" + NOT_EN + """(?<!\bno )(?<!\bany )\b(optimal|optimum) (\w+ ){0,2}?""" +
                    """(loads?|weights?|rests?|resting|programs?|programmes?|routines?|sets|reps|repetitions)\b""" +
                    """|""" + NOT_EN + """(?<!\bno )\b(loads?|weights?|rest|programs?|programmes?|routines?|sets""" +
                    """|reps) (is|are) (\w+ )?(optimal|optimum)\b""",
            ),
            // «Tu técnica mejora»: la app no juzga la técnica (docs/00 P5). «Si tu técnica mejora» no afirma
            // nada, y «que tu técnica mejore», en subjuntivo, tampoco.
            "la técnica mejora" to claim(
                NOT_ES + """(?<!\bsi )\btu t[ée]cnica ((?!no\b|nunca\b)\w+ ){0,2}?""" +
                    """mejor(a|ó|ar|ar[áa]|ado|ando)?\b""" +
                    """|""" + NOT_ES + """\bmejor(a|ar[áa]s?|ó|ando)\b (\w+ ){0,2}?tu t[ée]cnica\b""" +
                    """|""" + NOT_EN + NOT_PROMISED_EN + """(?<!\bwhether )(?<!\bif )""" +
                    """\byour technique ((?!not\b|never\b)\w+ ){0,2}?(improv\w*|gets? better|is better)""" +
                    """|""" + NOT_EN + """\bimprov\w* (\w+ ){0,2}?your technique\b""",
            ),
            // Ningún consejo de carga: la carga la elige el usuario y la app la lee. Sin negaciones, a
            // propósito: «No deberías subir a 100 kg» también es un consejo.
            "consejo de carga" to claim(
                """\b(deber[íi]as|debes|tienes que) (subir|bajar|a[ñn]adir|quitar|cargar|poner|usar|levantar)\b""" +
                    """[^.:;]{0,25}?\bkg\b""" +
                    """|\b(sube|baja|a[ñn]ade|quita) (a |hasta )?""" + AMOUNT + """ ?kg\b""" +
                    """|\byou (should|must|need to|ought to|have to) (add|increase|lift|use|load|put|go up|drop)\b""" +
                    """[^.:;]{0,25}?\bkg\b""" +
                    """|\b(add|increase|go up|drop|remove) (by |to )?""" + AMOUNT + """ ?kg\b""",
            ),
            // «El 1RM es tu máximo», o un 1RM presentado como una medida: se estima, y se dice «estimado».
            "1RM como medida" to claim(
                """\b(1 ?RM|repetici[óo]n m[áa]xima) (es|ser[áa]) (de )?""" +
                    """(tu (m[áa]ximo|l[íi]mite|tope)|""" + AMOUNT + """)""" +
                    """|(?<!\bestimated )\b(1 ?RM|one[- ]rep(etition)? max(imum)?) (is|will be) """ +
                    """(your (max(imum)?|limit)|""" + AMOUNT + """)""",
            ),
        )

        /**
         * Excepciones explícitas, clave → motivo (docs/10 §158). El caso legítimo es un texto
         * 🟩 EVIDENCIA que cite el techo de velocidad de la literatura: niega la cifra, no la
         * promete. En el XML, la cadena lleva además `tools:ignore="ForbiddenClaim"`, que es
         * lo que mira el hook check-claims.sh. Hoy no hay ninguna.
         */
        val ALLOWED: Map<String, String> = emptyMap()
    }
}
