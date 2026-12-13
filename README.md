<img src="docs/img/portada.png" alt="Lectio, proyecto personal para Android con entrenador de lectura y registro de fuerza. Al lado, el resumen de una lectura con su velocidad y su comprensión.">

# Lectio

![Kotlin](https://img.shields.io/badge/Kotlin-2.4-555555?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack_Compose-Material_3-555555?logo=jetpackcompose&logoColor=white)
![Android](https://img.shields.io/badge/Android-8.0+-555555?logo=android&logoColor=white)
![Python](https://img.shields.io/badge/Python-3.13-555555?logo=python&logoColor=white)

Lectio es un proyecto personal e individual. Empecé en septiembre de 2026 con una app de Android para entrenar mi
lectura. En octubre pensé en registrar también mis entrenamientos de fuerza y añadí esa parte a la misma app.

La parte de lectura muestra un texto a la velocidad que elijas, pregunta sobre lo leído y guarda los dos resultados
juntos. Con esos datos puedes comprobar si leer más deprisa te sirve o si solo entiendes menos. La de fuerza graba las
series con la cámara de la tableta y cuenta las repeticiones en el PC.

Las dos comparten una regla: si algo no se pudo medir, la app lo dice en lugar de rellenarlo. Los datos de una no
afectan a la otra.

En la lectura, la app registra en qué fotograma apareció cada palabra. Si la pantalla fue tarde, esa lectura no entra en
el análisis.

<img src="docs/img/lector-rsvp.gif" width="640" alt="El lector mostrando un texto palabra a palabra, con una letra en color que no se mueve de su sitio">

El lector a 250 palabras por minuto, grabado en un emulador.

> Lectio is a personal, individual project: an Android app written in Kotlin and Jetpack Compose. It started as a reading
> trainer that stores speed and comprehension together. Later I added a strength log that films each set with the tablet
> and counts the repetitions on a PC.

## Entrenador de lectura

Una sesión tiene una lectura y un cuestionario. Al terminar, la app corrige los aciertos por azar y propone la velocidad
de la siguiente.

<img src="docs/img/pantallas.png" alt="Cuatro pantallas de Lectio: el inicio, el lector, una pregunta de comprensión y el resumen con el ajuste de velocidad">

- El texto se puede leer palabra a palabra, por grupos, con puntos de fijación o en página normal.
- Si una lectura no tuvo preguntas, el resumen dice «sin medir» en el lugar de la comprensión.
- A las 24 horas y a los 7 días la app vuelve a preguntar por lo leído.
- Importa EPUB, PDF, TXT y Markdown, y quita encabezados repetidos, números de página y guiones de corte.
- Incluye 85 textos en español con 180 conjuntos de preguntas.
- Exporta los datos en CSV y JSON con un diccionario de variables.

No hay cuentas ni telemetría.

### Biblioteca y lector de libros

Los libros importados se ordenan por autor y por serie. También se pueden leer en páginas, con subrayados, notas y
diccionario. Esas lecturas quedan fuera de las estadísticas de entrenamiento.

<img src="docs/img/biblioteca-y-lector.png" width="760" alt="La biblioteca en una tableta, con la ficha de un libro al lado, y una página del lector en tono sepia">

### Experimentos

Un experimento compara dos formas de leer. Antes de la primera sesión se escriben la hipótesis y la predicción, y la app
ya no deja cambiarlas. El informe enseña cada medida por separado y la conclusión la escribe el usuario.

Las pantallas y el análisis están hechos, pero todavía no se ha podido hacer ningún experimento. Cada uno pide 24 textos
del mismo género con preguntas revisadas a mano, y esa revisión está pendiente. Por el mismo motivo tampoco se han hecho
las pruebas que miden si el entrenamiento mejora la lectura en página normal. El
informe de la imagen tiene datos de ejemplo.

<img src="docs/img/experimento.png" width="480" alt="Informe de un experimento que compara leer palabra a palabra con leer de forma convencional">

## Registro de fuerza con cámara

Esta parte llegó un mes después que la lectura. La tableta graba series de banca, sentadilla y dominadas. Un servicio en Python analiza el vídeo en el PC con la tarjeta
gráfica, cuenta las repeticiones y calcula la carga por el grosor de los discos. Si una lectura es dudosa, la tableta
pregunta durante el descanso.

Esta parte está sin calibrar. En una sesión real de 11 minutos acertó las 6 dominadas, pero contó 33 sentadillas donde
hubo 25: las 8 de más eran los movimientos de sacar y devolver la barra.

<img src="docs/img/fuerza.png" width="800" alt="Tres pantallas del registro de fuerza: el recuento de una serie, una pregunta sobre la carga y el panel de progreso">

## Cómo está hecho

El proyecto tiene 49 módulos de Gradle. Los once motores y el dominio son Kotlin puro, sin dependencias de Android, y se
prueban en la JVM sin emulador.

```mermaid
flowchart TD
    app["app<br/>navegación e inyección de dependencias"] --> feature
    feature["feature, 12 módulos<br/>Compose y ViewModel"] --> domain
    domain["domain<br/>casos de uso y puertos"] --> engine
    engine["engine, 11 módulos<br/>RSVP, tiempos, adaptativo y métricas"]
    data["data, 9 módulos<br/>sesiones, importación, corpus y exportación"] --> domain
    domain --> qgen["qgen, 4 módulos<br/>generadores de preguntas"]
    data <-->|red local o USB| pc["pc/fuerza<br/>servicio en Python"]
```

La app usa Hilt, Room, DataStore con Protocol Buffers, WorkManager y CameraX. Los PDF se leen con PdfBox, los EPUB con
Jsoup y el Markdown con commonmark. El servicio del PC usa aiohttp, PyAV y RTMPose sobre ONNX Runtime con CUDA.

### Tiempo en pantalla

Una pantalla de 60 Hz solo cambia cada 16,7 ms. Si se redondea la duración de cada palabra a ese paso, pedir 500 o 550
palabras por minuto da lo mismo: 514. Lectio redondea el instante en que debe aparecer cada palabra, contado desde el
principio, y así el error no se acumula.

Una lectura se descarta si el percentil 95 del error pasa de 1,5 fotogramas. En la tableta donde está instalada la app,
a 90 Hz, ese percentil es de 0,78 fotogramas y el error medio, de 0,34.

### Comprobaciones automáticas

Hay 6.304 tests de la app y 371 capturas de referencia de la interfaz. La compilación o los tests fallan en estos casos:

- un motor depende de Android, o una pantalla depende de otra;
- un motor tiene menos del 85 % de líneas cubiertas;
- el permiso de internet llega desde un módulo no autorizado;
- un texto de la app contiene una de las promesas prohibidas en [`docs/00`](docs/00-indice-y-principios.md), §4.

Un simulador prueba el algoritmo que ajusta la velocidad contra tres lectores sintéticos. Cumple 3 de los 9 criterios de
aceptación, porque seis preguntas por sesión dan poca información para localizar el límite de cada lector. Los cálculos
están en [`docs/04`](docs/04-algoritmos.md), §6.5.

## Compilar

Hace falta un JDK 17 o posterior y el SDK de Android con la plataforma 37. Gradle llega con el wrapper.

```bash
git clone https://github.com/PeioOrbe/lectio.git
cd lectio
./gradlew :app:assembleDebug     # deja el APK en app/build/outputs/apk/debug/
./gradlew testDebugUnitTest      # tests de la app, sin emulador
```

Para abrirlo en Android Studio hace falta la versión Quail 4 (2026.1.4) o posterior. El servicio de fuerza se instala
aparte, con los pasos de [`pc/fuerza/README.md`](pc/fuerza/README.md). La instalación de la versión firmada está en
[`docs/02`](docs/02-arquitectura.md), §7.

<details>
<summary>Si Gradle no arranca o no descarga las dependencias</summary>

<br>

Comprueba que `JAVA_HOME` apunta a un JDK que existe, porque con una ruta rota no arranca ni el wrapper.

Si un antivirus o un proxy intercepta el tráfico TLS, la JVM tiene que confiar en su certificado raíz. Se configura en
`~/.gradle/gradle.properties` con `javax.net.ssl.trustStore`.

</details>

## Estado

La versión actual es la 0.9 y está instalada en una tableta. Se puede leer, responder
preguntas e importar libros. Para los experimentos falta revisar las preguntas de los textos. Para el registro de fuerza
faltan la calibración del detector y las diez sesiones reales que pide su criterio de aceptación.

## Documentación

El diseño se escribió antes que el código y está en [`docs/`](docs/).

| Documento | Contenido |
|---|---|
| [00](docs/00-indice-y-principios.md) | Principios y afirmaciones prohibidas |
| [01](docs/01-revision-critica.md) | Qué dice la investigación sobre cada ejercicio |
| [02](docs/02-arquitectura.md) | Arquitectura, tiempos y servicio del PC |
| [03](docs/03-modelo-de-datos.md) | Bases de datos, migraciones y exportación |
| [04](docs/04-algoritmos.md) | Algoritmos y métricas |
| [05](docs/05-ingesta-de-texto.md) | Importación de textos |
| [06](docs/06-comprension-y-retencion.md) | Preguntas y corpus |
| [07](docs/07-interfaz-modos-niveles.md) | Pantallas, modos y niveles |
| [08](docs/08-experimentos-y-plan.md) | Experimentos, tests y plan por fases |
| [Tiempos](docs/timing-verification.md) | Verificación en un dispositivo real |

El código se escribe con [Claude Code](https://claude.com/claude-code). El flujo de trabajo está en
[`docs/11`](docs/11-guia-claude-code.md).

## Autor y licencia

El proyecto es de [Peio Orbe Caballero](https://github.com/PeioOrbe), que lo desarrolla por su cuenta. El repositorio todavía no tiene licencia. El material de
terceros y sus licencias están en [`THIRD_PARTY.md`](THIRD_PARTY.md).

Las capturas salen de los tests de interfaz y enseñan datos de ejemplo.
