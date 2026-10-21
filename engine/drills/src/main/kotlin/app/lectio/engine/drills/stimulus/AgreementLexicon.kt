package app.lectio.engine.drills.stimulus

/** El género gramatical de una forma. [COMMON] es el de un adjetivo invariable en género (`verde`). */
enum class Gender { MASCULINE, FEMININE, COMMON }

/** El número gramatical de una forma. */
enum class GrammaticalNumber { SINGULAR, PLURAL }

/** Qué clase de palabra es una forma del léxico de la concordancia. */
enum class WordClass { ARTICLE, NOUN, ADJECTIVE }

/** Un rasgo que puede romper la concordancia (docs/04 §8.2): el género o el número. */
enum class AgreementFeature { GENDER, NUMBER }

/**
 * Una forma del léxico con sus rasgos **explícitos**: no se deducen de la terminación, que es lo que
 * hace el original y le obliga a una lista de excepciones (docs/04 §8.2).
 *
 * @property lemma la palabra de la que es forma: las formas de un mismo [lemma] y [wordClass] son las
 *   que se pueden cambiar entre sí para romper la concordancia.
 */
data class AgreementForm(
    val text: String,
    val lemma: String,
    val wordClass: WordClass,
    val gender: Gender,
    val number: GrammaticalNumber,
)

/**
 * El léxico de la concordancia (docs/04 §8.2), escrito a mano. Los sustantivos acaban en *-o* y son
 * masculinos o acaban en *-a* y son femeninos, con su plural en *-s*; los adjetivos tienen sus cuatro
 * formas (`negro negra negros negras`) o, si son invariables en género, sus dos (`verde verdes`,
 * `azul azules`). El singular de cada palabra está entre las 5.000 formas más frecuentes de la lista
 * de P7 y todas sus formas están en la lista (comprobado al escribirlo, 21-10-2026).
 *
 * Fuera, a propósito 🟦: los femeninos con *a* tónica (`el agua`), los de género doble o ambiguo
 * (`el/la mar`) y los comunes de persona (`el/la testigo`), los invariables en número (`crisis`), los
 * que llevan el género contrario a su terminación (`mano`, `mapa`, `día`) —con ellos el umbral mediría
 * saber las excepciones y no la rapidez—, y las palabras que son también una forma verbal corriente o
 * una preposición (`vino`, `cuenta`, `bajo`), que se leerían de otra manera. Los adjetivos son de los
 * que valen igual para una persona que para una cosa: la frase tiene que poder concordar sin ser rara.
 *
 * [ID] va en `drill_result.wordPoolId` de cada pasada de la concordancia, y con la semilla reproduce
 * sus estímulos: cambiar una sola forma, o su orden, obliga a cambiarlo.
 */
object AgreementLexicon {
    const val ID = "concordancia-es:v1"

    private val MASCULINE_NOUNS = (
        "gato perro libro niño barco caballo pueblo cielo mundo abogado médico amigo hermano hijo plato " +
            "banco techo zapato sombrero edificio pájaro minuto campo cuerpo ojo brazo dedo cuchillo vestido " +
            "anillo espejo teléfono periódico ejército momento cerebro castillo soldado maestro enemigo vecino " +
            "novio marido abuelo tío cerdo toro lobo conejo pescado huevo queso helado tesoro asunto negocio " +
            "contrato proyecto suelo puerto aeropuerto metro asiento documento centro círculo misterio peligro " +
            "milagro vaso carro"
        ).split(' ')

    private val FEMININE_NOUNS = (
        "casa mesa puerta ventana silla cama boca pierna cabeza carta camisa chaqueta botella taza cocina " +
            "escuela iglesia tienda plaza playa montaña tierra guerra vida idea historia palabra respuesta " +
            "semana hora fiesta cerveza película novela revista familia hermana hija amiga chica niña señora " +
            "abuela tía reina princesa enfermera maestra vaca gallina fruta manzana sopa ensalada caja bolsa " +
            "deuda empresa oficina máquina pelota guitarra bandera estrella luna lluvia piedra roca arena hoja " +
            "granja isla costa frontera carretera pista cueva"
        ).split(' ')

    private val VARIABLE_ADJECTIVES = (
        "blanco negro rojo amarillo nuevo viejo bueno malo pequeño largo alto sucio roto oscuro hermoso " +
            "bonito feo perfecto extraño perdido famoso peligroso precioso maravilloso antiguo querido raro rico"
        ).split(' ')

    private val INVARIABLE_ADJECTIVES = (
        "grande verde azul enorme terrible horrible increíble especial importante interesante diferente " +
            "excelente normal pobre fuerte simple"
        ).split(' ')

    // antes de [forms]: un objeto inicializa sus propiedades en el orden en que están escritas
    private val ARTICLES = listOf(
        article("el", "el", Gender.MASCULINE, GrammaticalNumber.SINGULAR),
        article("la", "el", Gender.FEMININE, GrammaticalNumber.SINGULAR),
        article("los", "el", Gender.MASCULINE, GrammaticalNumber.PLURAL),
        article("las", "el", Gender.FEMININE, GrammaticalNumber.PLURAL),
        article("un", "un", Gender.MASCULINE, GrammaticalNumber.SINGULAR),
        article("una", "un", Gender.FEMININE, GrammaticalNumber.SINGULAR),
        article("unos", "un", Gender.MASCULINE, GrammaticalNumber.PLURAL),
        article("unas", "un", Gender.FEMININE, GrammaticalNumber.PLURAL),
    )

    /** Todas las formas, en un orden fijo: los sorteos eligen por posición. */
    val forms: List<AgreementForm> = buildList {
        addAll(ARTICLES)
        MASCULINE_NOUNS.forEach { addAll(nounForms(it, Gender.MASCULINE)) }
        FEMININE_NOUNS.forEach { addAll(nounForms(it, Gender.FEMININE)) }
        VARIABLE_ADJECTIVES.forEach { addAll(variableAdjective(it)) }
        INVARIABLE_ADJECTIVES.forEach { addAll(invariableAdjective(it)) }
    }

    /** Las formas de [wordClass], en el orden de [forms]. */
    fun of(wordClass: WordClass): List<AgreementForm> = forms.filter { it.wordClass == wordClass }

    /**
     * La forma de [form] con [feature] cambiado, si existe: el mismo lema y la misma clase, el otro
     * género o el otro número. Un adjetivo invariable en género no tiene otra forma de género.
     */
    fun flipped(
        form: AgreementForm,
        feature: AgreementFeature,
    ): AgreementForm? = forms.firstOrNull { other ->
        other.lemma == form.lemma &&
            other.wordClass == form.wordClass &&
            when (feature) {
                AgreementFeature.GENDER ->
                    form.gender != Gender.COMMON &&
                        other.gender == form.gender.opposite() &&
                        other.number == form.number
                AgreementFeature.NUMBER -> other.gender == form.gender && other.number != form.number
            }
    }

    /**
     * Si las [words] concuerdan en género y número: todas en el mismo número, y en el mismo género las
     * que lo marcan —un adjetivo invariable concuerda con los dos—. Es la función que pone la etiqueta
     * de cada ensayo y con la que los tests la comprueban.
     */
    fun agree(words: List<AgreementForm>): Boolean {
        if (words.map { it.number }.distinct().size > 1) return false
        return words.map { it.gender }.filter { it != Gender.COMMON }.distinct().size <= 1
    }

    private fun article(
        text: String,
        lemma: String,
        gender: Gender,
        number: GrammaticalNumber,
    ) = AgreementForm(text, lemma, WordClass.ARTICLE, gender, number)

    /**
     * Un sustantivo y su plural. El otro género de un sustantivo es **otra palabra** cuando existe
     * (`gato` → `gata`), así que no se ofrece: la discordancia de género se hace en el artículo o el
     * adjetivo, que sí tienen las dos formas.
     */
    private fun nounForms(
        singular: String,
        gender: Gender,
    ) = listOf(
        AgreementForm(singular, singular, WordClass.NOUN, gender, GrammaticalNumber.SINGULAR),
        AgreementForm(singular + "s", singular, WordClass.NOUN, gender, GrammaticalNumber.PLURAL),
    )

    private fun variableAdjective(masculine: String): List<AgreementForm> {
        val stem = masculine.dropLast(1)
        return listOf(
            AgreementForm(masculine, masculine, WordClass.ADJECTIVE, Gender.MASCULINE, GrammaticalNumber.SINGULAR),
            AgreementForm(stem + "a", masculine, WordClass.ADJECTIVE, Gender.FEMININE, GrammaticalNumber.SINGULAR),
            AgreementForm(masculine + "s", masculine, WordClass.ADJECTIVE, Gender.MASCULINE, GrammaticalNumber.PLURAL),
            AgreementForm(stem + "as", masculine, WordClass.ADJECTIVE, Gender.FEMININE, GrammaticalNumber.PLURAL),
        )
    }

    /** `verde verdes`, `azul azules`: el plural en *-s* tras vocal y en *-es* tras consonante. */
    private fun invariableAdjective(singular: String): List<AgreementForm> {
        val plural = if (singular.last() in "aeiou") singular + "s" else singular + "es"
        return listOf(
            AgreementForm(singular, singular, WordClass.ADJECTIVE, Gender.COMMON, GrammaticalNumber.SINGULAR),
            AgreementForm(plural, singular, WordClass.ADJECTIVE, Gender.COMMON, GrammaticalNumber.PLURAL),
        )
    }

    private fun Gender.opposite(): Gender = when (this) {
        Gender.MASCULINE -> Gender.FEMININE
        Gender.FEMININE -> Gender.MASCULINE
        Gender.COMMON -> Gender.COMMON
    }
}
