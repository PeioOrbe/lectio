package app.lectio.core.database

/*
 * Lo que la v11 crea para el cuestionario del libro (fase 9): `book_quiz` y `book_quiz_item`, **vacías y
 * sin tocar ninguna tabla anterior**, como la v8, la v9 y la v10. No hay filas antiguas que rellenar ni
 * centinela que poner: antes de la v11 no había cuestionarios del libro.
 *
 * Va en su propio fichero porque la v11 es **una** migración para tres áreas —la lectura de corrido, la
 * cola del modelo del PC y este cuestionario— y una sola `MIGRATION_10_11` en `LectioDatabase` concatena
 * lo de cada una. Así el SQL de este área se lee aparte y no se pisa con el de las otras.
 *
 * El SQL es **el que genera Room** para [app.lectio.core.database.entity.BookQuizEntity] y
 * [app.lectio.core.database.entity.BookQuizItemEntity], con los mismos tipos, nulabilidad, clave ajena e
 * índices: `MigrationTest` valida la base migrada contra el `11.json` que escribe KSP. Cómo cae cada tipo:
 * los `Instant` a `INTEGER` por `Converters`; `SummaryLevel` y `QuestionType` a `TEXT`, que es como Room
 * guarda un enum por su nombre; las opciones, `List<String>`, a `TEXT` en JSON; los `Boolean` a `INTEGER`,
 * y el `Boolean?` de `isCorrect` a un `INTEGER` que admite nulo.
 *
 * Pensado para el SQLite de la API 26 (3.18), y aquí no cuesta nada: dos `CREATE TABLE` y tres
 * `CREATE INDEX`, sin `ALTER TABLE` ni recrear ninguna tabla.
 */

/**
 * Las dos tablas, el cuestionario antes que sus preguntas: `book_quiz_item` cuelga de `book_quiz` con
 * `CASCADE`, así que la tabla padre tiene que existir primero.
 */
internal val CREATE_V11_BOOK_QUIZ: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS `book_quiz` (" +
        "`id` TEXT NOT NULL, " +
        "`textId` TEXT NOT NULL, " +
        "`seed` INTEGER NOT NULL, " +
        "`selectionId` TEXT NOT NULL, " +
        "`createdAt` INTEGER NOT NULL, " +
        "`completedAt` INTEGER, " +
        "`bookFinished` INTEGER NOT NULL, " +
        "`chunksRead` INTEGER NOT NULL, " +
        "`chunkCount` INTEGER NOT NULL, " +
        "`chunksPending` INTEGER NOT NULL, " +
        "PRIMARY KEY(`id`))",
    "CREATE TABLE IF NOT EXISTS `book_quiz_item` (" +
        "`quizId` TEXT NOT NULL, " +
        "`orderIndex` INTEGER NOT NULL, " +
        "`questionId` TEXT NOT NULL, " +
        "`questionSetId` TEXT NOT NULL, " +
        "`level` TEXT NOT NULL, " +
        "`chapterSegmentId` TEXT, " +
        "`chapterOrder` INTEGER, " +
        "`chapterLabel` TEXT NOT NULL, " +
        "`evidenceSegmentId` TEXT, " +
        "`type` TEXT NOT NULL, " +
        "`stem` TEXT NOT NULL, " +
        "`options` TEXT NOT NULL, " +
        "`optionOrder` TEXT NOT NULL, " +
        "`correctIndex` INTEGER NOT NULL, " +
        "`sourceCharStart` INTEGER, " +
        "`sourceCharEnd` INTEGER, " +
        "`selectedIndex` INTEGER, " +
        "`isCorrect` INTEGER, " +
        "`responseMillis` INTEGER, " +
        "`answeredAt` INTEGER, " +
        "PRIMARY KEY(`quizId`, `orderIndex`), " +
        "FOREIGN KEY(`quizId`) REFERENCES `book_quiz`(`id`) " +
        "ON UPDATE NO ACTION ON DELETE CASCADE )",
)

/**
 * Los tres índices que declaran las dos entidades, ni uno más: el del texto del cuestionario, que es el de
 * todas sus lecturas; el **único** (`quizId`, `questionId`), que impide preguntar dos veces lo mismo en un
 * cuestionario —y empieza por `quizId`, así que cubre también la clave ajena—; y el de `questionId`, para
 * contar cuántas veces salió cada pregunta.
 */
internal val INDEX_V11_BOOK_QUIZ: List<String> = listOf(
    "CREATE INDEX IF NOT EXISTS `index_book_quiz_textId` ON `book_quiz` (`textId`)",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_book_quiz_item_quizId_questionId` " +
        "ON `book_quiz_item` (`quizId`, `questionId`)",
    "CREATE INDEX IF NOT EXISTS `index_book_quiz_item_questionId` ON `book_quiz_item` (`questionId`)",
)
