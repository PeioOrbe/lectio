// PresentationScheduler y TimingRecorder: línea temporal absoluta cuantizada por instantes (docs/02 §2.3).
//
// El planificador recibe duraciones en nanosegundos y no sabe de dónde salen: no depende de
// :engine:rsvp. Los tests sí, porque TimingProperties (docs/08 §6.2) comprueba la cadena entera,
// del texto a la línea temporal cuantizada.

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    testImplementation(project(":engine:rsvp"))
    testImplementation(testFixtures(project(":engine:tokenizer")))
}
