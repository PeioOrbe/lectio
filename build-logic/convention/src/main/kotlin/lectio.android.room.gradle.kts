import app.lectio.buildlogic.lib

// Room con KSP y esquemas exportados. Los esquemas son el registro histórico contra el que
// se prueban las migraciones (docs/03 §4): van al repositorio y no se editan a mano. Cada
// cambio de esquema lleva su Migration y su test (CLAUDE.md, regla 3); nada de migraciones
// destructivas, ni siquiera "mientras desarrollamos".

plugins {
    id("androidx.room")
    id("com.google.devtools.ksp")
}

room {
    schemaDirectory("$projectDir/schemas")
}

// Los esquemas los escribe KSP en `schemas/` y los tests de migración los leen como assets
// (docs/03 §4). Gradle no sabe que la tarea de KSP produce ese directorio, así que en una misma
// invocación `mergeDebugUnitTestAssets` podía copiar el esquema viejo antes de que KSP regenerara
// el nuevo, y `MigrationTest` validaba contra el anterior y fallaba en la primera pasada (fase 5,
// dos veces). No es una dependencia —los assets no necesitan KSP para existir— sino un orden:
// si las dos tareas van en el mismo grafo, la de KSP primero.
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("UnitTestAssets") }.configureEach {
    mustRunAfter(tasks.matching { it.name.startsWith("ksp") && it.name.endsWith("Kotlin") })
}

dependencies {
    // Por nombre y no por accesor: este plugin se aplica junto a lectio.android.library,
    // que es quien crea esas configuraciones, y aquí todavía no existen.
    // api: quien recibe la base de datos ve RoomDatabase, que es su supertipo.
    add("api", lib("androidx-room-runtime"))
    add("implementation", lib("androidx-room-ktx"))
    add("ksp", lib("androidx-room-compiler"))
    add("testImplementation", lib("androidx-room-testing"))
}
