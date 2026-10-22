r"""Rehace las dos Literata que lleva el lector cómodo (fase 11, G590) desde los originales de Google Fonts.

De dónde salen: github.com/google/fonts, carpeta `ofl/literata`, descargados el 16-10-2026:

    Literata[opsz,wght].ttf          955.132 bytes   (redonda)
    Literata-Italic[opsz,wght].ttf   902.728 bytes   (cursiva)
    OFL.txt                                          (la licencia, va a assets/licenses/Literata-OFL.txt)

Los originales son variables en dos ejes, el tamaño óptico (`opsz`) y el peso (`wght`). Este script
fija el tamaño óptico en 12 —el de un cuerpo de texto de lectura— y deja el peso variable entre 400 y
700, que son los cuatro pesos que pide `LiterataFontFamily` (Normal, Medium, SemiBold y Bold). Antes
recorta los glifos al latín que usa la app: el ASCII y el Latin-1 (tildes, ñ, ü, ¿, ¡, «»), la
Œ y la œ, la puntuación general (rayas de diálogo, comillas, puntos suspensivos), el euro y poco
más, con todas las funciones tipográficas (`layout_features = *`) y todos los nombres, para que el
aviso de copyright y la licencia del propio fichero sigan dentro. El resultado son 122.624 bytes la
redonda y 119.888 la cursiva, con fontTools 4.60.1; otra versión de fontTools puede dar unos bytes
distintos con los mismos glifos. Dos pasadas con la misma versión tampoco dan el mismo SHA-256: fontTools
escribe la hora de la pasada en `head.modified`. El resto de las tablas sale idéntico (comprobado el
16-10-2026 rehaciendo las dos y comparándolas tabla a tabla con las de la app).

La licencia es la SIL Open Font License 1.1 y no declara ningún nombre reservado (Reserved Font
Name), así que la versión recortada puede seguir llamándose Literata (THIRD_PARTY.md).

Cómo se ejecuta, con un entorno de Python fuera del repositorio —dentro dejaría ficheros sin
seguimiento, y `scripts/movil/instalar.sh` exige el árbol limpio—:

    py -3.13 -m venv %TEMP%\literata-venv
    %TEMP%\literata-venv\Scripts\python -m pip install fonttools==4.60.1
    %TEMP%\literata-venv\Scripts\python scripts/fuentes/literata.py <carpeta con los originales> <salida>

y después se copian `literata.ttf` y `literata_italic.ttf` de la salida a
`core/designsystem/src/main/res/font/`, comprobando los tamaños de arriba.
"""
import os
import sys

from fontTools.ttLib import TTFont
from fontTools.varLib import instancer
from fontTools import subset

UNICODES = (
    "U+0000-00FF,U+0131,U+0152-0153,U+02BB-02BC,U+02C6,U+02DA,U+02DC,"
    "U+2000-206F,U+2074,U+20AC,U+2122,U+2191,U+2193,U+2212,U+2215,U+FEFF,U+FFFD"
)


def build(src, dst):
    font = TTFont(src)
    axes = {a.axisTag: (a.minValue, a.defaultValue, a.maxValue) for a in font["fvar"].axes}
    print(os.path.basename(src), axes)
    options = subset.Options()
    options.layout_features = ["*"]
    options.name_IDs = ["*"]
    options.name_languages = ["*"]
    options.notdef_outline = True
    options.glyph_names = False
    subsetter = subset.Subsetter(options=options)
    subsetter.populate(unicodes=subset.parse_unicodes(UNICODES))
    subsetter.subset(font)
    tmp = dst + ".tmp"
    font.save(tmp)
    font = instancer.instantiateVariableFont(TTFont(tmp), {"opsz": 12, "wght": (400, 700)})
    font.save(dst)
    os.remove(tmp)
    print(" ->", dst, os.path.getsize(dst), "bytes")


def main():
    src_dir, out_dir = sys.argv[1], sys.argv[2]
    os.makedirs(out_dir, exist_ok=True)
    build(os.path.join(src_dir, "Literata[opsz,wght].ttf"), os.path.join(out_dir, "literata.ttf"))
    build(os.path.join(src_dir, "Literata-Italic[opsz,wght].ttf"), os.path.join(out_dir, "literata_italic.ttf"))


if __name__ == "__main__":
    main()
