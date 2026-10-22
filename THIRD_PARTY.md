# Material de terceros

Lo que Lectio incluye y no es código propio, con su licencia. El APK lleva los textos de las
licencias en `assets/licenses/` y el aviso de la lista de frecuencias junto a ella.

| Qué | Dónde | Autoría | Licencia |
|---|---|---|---|
| Atkinson Hyperlegible Next (variable, redonda) | `core/designsystem/src/main/res/font/atkinson_hyperlegible_next.ttf` | Copyright 2020-2024 The Atkinson Hyperlegible Next Project Authors (https://github.com/googlefonts/atkinson-hyperlegible-next) | SIL Open Font License 1.1, `core/designsystem/src/main/assets/licenses/AtkinsonHyperlegibleNext-OFL.txt` |
| Atkinson Hyperlegible Mono (variable, redonda) | `core/designsystem/src/main/res/font/atkinson_hyperlegible_mono.ttf` | Copyright 2020-2024 The Atkinson Hyperlegible Mono Project Authors (https://github.com/googlefonts/atkinson-hyperlegible-next-mono) | SIL Open Font License 1.1, `core/designsystem/src/main/assets/licenses/AtkinsonHyperlegibleMono-OFL.txt` |
| Literata (variable en peso, redonda y cursiva; fase 11, solo el lector cómodo) | `core/designsystem/src/main/res/font/literata.ttf` y `literata_italic.ttf` | Copyright 2017 The Literata Project Authors (https://github.com/googlefonts/literata) | SIL Open Font License 1.1, `core/designsystem/src/main/assets/licenses/Literata-OFL.txt` |
| Lista de frecuencias del español, 50.000 formas (fase 2; antes, sus 5.000 primeras) | `engine/tokenizer/src/main/resources/app/lectio/engine/tokenizer/lexicon/` | FrequencyWords de Hermit Dave, a partir de OpenSubtitles 2018 | CC BY-SA 4.0; sin cambios y distribuida con la misma licencia (`NOTICE.txt`) |
| Jsoup 1.21.1 (fase 11, solo `:data:ingest-epub`: el XHTML de los EPUB) | dependencia de Gradle, `org.jsoup:jsoup` en `gradle/libs.versions.toml` | Copyright (c) 2009-2025 Jonathan Hedley (https://jsoup.org) | MIT, `data/ingest-epub/src/main/assets/licenses/Jsoup-MIT.txt` |
| OkHttp 5.5.0, el cliente HTTP y WebSocket del enlace con el PC de la fuerza (fase 12, G802) | dependencia de `:data:strength-remote` (`com.squareup.okhttp3:okhttp`, que en Android es `okhttp-android`), dentro del APK | Square, Inc. y colaboradores (https://github.com/square/okhttp) | Apache License 2.0 |
| Okio, la entrada y salida sobre la que trabaja OkHttp | dependencia de OkHttp (`com.squareup.okio:okio`), dentro del APK | Square, Inc. y colaboradores (https://github.com/square/okio) | Apache License 2.0 |
| La lista de sufijos públicos (Public Suffix List) que OkHttp lleva dentro para reconocer dominios | dentro de OkHttp, y con él dentro del APK | Mozilla Foundation y colaboradores de la lista (https://publicsuffix.org) | Mozilla Public License 2.0 |

Las bibliotecas de código que entran por Gradle tienen su licencia en `docs/02` §1.3, y esta tabla no las
repite. Las dos excepciones saben abrir conexiones (regla 7): Jsoup, porque el encargo de la fase 11 lo pide
(§3), aunque Lectio solo la usa para analizar bytes que ya están en el ZIP del libro, y su licencia, sin
cambios, va en el APK junto a las de las fuentes; y OkHttp, con lo que trae, que es el enlace de la fuerza
con el PC (fase 12).

Descargadas el 19-09-2026 de github.com/google/fonts (`ofl/atkinsonhyperlegiblenext`,
`ofl/atkinsonhyperlegiblemono`) y github.com/hermitdave/FrequencyWords (`content/2018/es/es_50k.txt`),
con los tamaños que publica cada repositorio (114.552, 53.960 y 658.626 bytes). Las fuentes no
declaran nombres reservados, así que el nombre se puede usar tal cual.

Literata, descargada el 16-10-2026 de github.com/google/fonts (`ofl/literata`): los originales,
`Literata[opsz,wght].ttf` (955.132 bytes) y `Literata-Italic[opsz,wght].ttf` (902.728 bytes), son
variables en tamaño óptico y peso, y la app no los lleva tal cual. `scripts/fuentes/literata.py`, con
fontTools 4.60.1, fija el tamaño óptico en 12, deja el peso variable entre 400 y 700 y recorta los
glifos al latín: quedan 122.624 bytes la redonda y 119.888 la cursiva (G590). Es una versión modificada
en el sentido de la OFL, y por eso importa que Literata **no declare ningún nombre reservado** (Reserved
Font Name): la línea de copyright de su `OFL.txt` no nombra ninguno, así que la versión recortada puede
seguir llamándose Literata. La licencia va sin cambios, y los ficheros conservan su tabla de nombres
con el aviso de copyright y la licencia.

OkHttp, Okio y la lista de sufijos públicos (fase 12) no se copiaron a mano: llegan como dependencias de Gradle, en la
versión del catálogo (`gradle/libs.versions.toml`), que sube Dependabot. Sus textos de licencia **todavía no están**
en `assets/licenses/`: antes de publicar el APK tienen que estar, porque la Apache 2.0 pide entregar su texto con lo
que se distribuye y la MPL 2.0 pide decir dónde está el código de lo que se usa (la lista es pública en
https://github.com/publicsuffix/list).
