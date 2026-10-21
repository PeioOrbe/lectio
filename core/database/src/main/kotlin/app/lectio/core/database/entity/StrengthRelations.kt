package app.lectio.core.database.entity

import androidx.room.Embedded
import androidx.room.Relation

/*
 * Lo que leen juntos el registro y el panel de la fuerza (fase 12, capa E, G826): una sesión con sus series y las reps
 * de esas series —y, para su registro, con sus dudas—. **No son tablas** ni cambian el esquema: son la forma de una
 * lectura de `StrengthDao`, que Room hace en una sola transacción (`@Transaction` con `@Relation`), de modo que unas
 * series nunca llegan con las reps de otras aunque `StrengthDao.replaceSets` las sustituya mientras se lee.
 *
 * Las filas de una `@Relation` llegan **sin orden**: lo pone quien las traduce (`StrengthMappers`, en
 * `:data:strength`), con el mismo que dan `StrengthDao.setsOf`, `repsOf` y `doubtsOf`.
 */

/** Una serie con sus reps. */
data class StrengthSetWithReps(
    @Embedded val set: StrengthSetEntity,
    @Relation(parentColumn = "id", entityColumn = "setId")
    val reps: List<StrengthRepEntity>,
)

/** Una sesión con sus series, cada una con sus reps: lo que el panel lee de cada sesión. */
data class StrengthSessionWithSets(
    @Embedded val session: StrengthSessionEntity,
    @Relation(entity = StrengthSetEntity::class, parentColumn = "id", entityColumn = "sessionId")
    val sets: List<StrengthSetWithReps>,
)

/**
 * Una sesión con sus series, sus reps y sus dudas: lo que necesita su registro. Las dudas cuelgan de la sesión y no de
 * la serie (`StrengthDoubtEntity`), así que vienen también las de una serie que ya no está.
 */
data class StrengthSessionDetail(
    @Embedded val session: StrengthSessionEntity,
    @Relation(entity = StrengthSetEntity::class, parentColumn = "id", entityColumn = "sessionId")
    val sets: List<StrengthSetWithReps>,
    @Relation(parentColumn = "id", entityColumn = "sessionId")
    val doubts: List<StrengthDoubtEntity>,
)
