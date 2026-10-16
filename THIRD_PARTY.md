# Material de terceros

Lo que Lectio incluye y no es código propio, con su licencia. El APK lleva los textos de las
licencias en `assets/licenses/` y el aviso de la lista de frecuencias junto a ella.

| Qué | Dónde | Autoría | Licencia |
|---|---|---|---|
| Atkinson Hyperlegible Next (variable, redonda) | `core/designsystem/src/main/res/font/atkinson_hyperlegible_next.ttf` | Copyright 2020-2024 The Atkinson Hyperlegible Next Project Authors (https://github.com/googlefonts/atkinson-hyperlegible-next) | SIL Open Font License 1.1, `core/designsystem/src/main/assets/licenses/AtkinsonHyperlegibleNext-OFL.txt` |
| Atkinson Hyperlegible Mono (variable, redonda) | `core/designsystem/src/main/res/font/atkinson_hyperlegible_mono.ttf` | Copyright 2020-2024 The Atkinson Hyperlegible Mono Project Authors (https://github.com/googlefonts/atkinson-hyperlegible-next-mono) | SIL Open Font License 1.1, `core/designsystem/src/main/assets/licenses/AtkinsonHyperlegibleMono-OFL.txt` |
| Lista de frecuencias del español, 50.000 formas (fase 2; antes, sus 5.000 primeras) | `engine/tokenizer/src/main/resources/app/lectio/engine/tokenizer/lexicon/` | FrequencyWords de Hermit Dave, a partir de OpenSubtitles 2018 | CC BY-SA 4.0; sin cambios y distribuida con la misma licencia (`NOTICE.txt`) |
| OkHttp 5.5.0, el cliente HTTP y WebSocket del enlace con el PC de la fuerza (fase 12, G745) | dependencia de `:data:strength-remote` (`com.squareup.okhttp3:okhttp`, que en Android es `okhttp-android`), dentro del APK | Square, Inc. y colaboradores (https://github.com/square/okhttp) | Apache License 2.0 |
| Okio, la entrada y salida sobre la que trabaja OkHttp | dependencia de OkHttp (`com.squareup.okio:okio`), dentro del APK | Square, Inc. y colaboradores (https://github.com/square/okio) | Apache License 2.0 |
| La lista de sufijos públicos (Public Suffix List) que OkHttp lleva dentro para reconocer dominios | dentro de OkHttp, y con él dentro del APK | Mozilla Foundation y colaboradores de la lista (https://publicsuffix.org) | Mozilla Public License 2.0 |

Descargadas el 19-09-2026 de github.com/google/fonts (`ofl/atkinsonhyperlegiblenext`,
`ofl/atkinsonhyperlegiblemono`) y github.com/hermitdave/FrequencyWords (`content/2018/es/es_50k.txt`),
con los tamaños que publica cada repositorio (114.552, 53.960 y 658.626 bytes). Las fuentes no
declaran nombres reservados, así que el nombre se puede usar tal cual.

OkHttp, Okio y la lista de sufijos públicos (fase 12) no se copiaron a mano: llegan como dependencias de Gradle, en la
versión del catálogo (`gradle/libs.versions.toml`), que sube Dependabot. Sus textos de licencia **todavía no están**
en `assets/licenses/`: antes de publicar el APK tienen que estar, porque la Apache 2.0 pide entregar su texto con lo
que se distribuye y la MPL 2.0 pide decir dónde está el código de lo que se usa (la lista es pública en
https://github.com/publicsuffix/list).
