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

dependencies {
    // Por nombre y no por accesor: este plugin se aplica junto a lectio.android.library,
    // que es quien crea esas configuraciones, y aquí todavía no existen.
    // api: quien recibe la base de datos ve RoomDatabase, que es su supertipo.
    add("api", lib("androidx-room-runtime"))
    add("implementation", lib("androidx-room-ktx"))
    add("ksp", lib("androidx-room-compiler"))
    add("testImplementation", lib("androidx-room-testing"))
}
