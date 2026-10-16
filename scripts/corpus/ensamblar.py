#!/usr/bin/env python3
"""Ensambla un texto del corpus curado a partir de su fuente (docs/corpus/encargo-redaccion.md).

La fuente es el JSON que escribe quien redacta: el fichero del esquema v1 (docs/06 §2.2) con dos
diferencias. Cada ítem lleva su evidencia como **cita literal** en `evidencia`, en vez de
`sourceCharStart` y `sourceCharEnd`, y el fichero trae un bloque `metadata` que no se empaqueta.

Los offsets los calcula este script con `str.index`, no quien redacta: en A4, pedir a otro que
contara las frases desplazó once tramos a una frase que no respaldaba su respuesta
(docs/corpus/borradores/validacion-a4.md).

Escribe `docs/corpus/borradores/<id>.json` y `docs/corpus/borradores/fuentes/<id>.md`, y no
sobrescribe ninguno de los dos sin --forzar: un borrador puede llevar ya revisión encima.

Solo comprueba lo que necesita para calcular bien los offsets y no escribir un fichero que el
lector estricto rechace. El juez es `./gradlew validateCorpus`, que va después.

uso: python scripts/corpus/ensamblar.py <fuente.json> [--forzar] [--destino DIR]
"""

from __future__ import annotations

import argparse
import json
import re
import sys
import unicodedata
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
DESTINO = RAIZ / "docs" / "corpus" / "borradores"

TIPOS = {"LITERAL", "MAIN_IDEA", "INFERENCE", "CAUSAL", "DETAIL", "RETENTION"}
VARIANTES = ["A", "B", "C"]
CAMPOS_TEXTO = [
    "schemaVersion", "revision", "id", "title", "author", "genre", "language",
    "license", "attribution", "sourceUrl",
]
# La firma es de la persona que revisa (docs/06 §2.4): una fuente que la traiga se rechaza.
FIRMA = {"reviewedBy", "reviewedAt", "textSha256"}
OFFSETS = {"sourceCharStart", "sourceCharEnd"}


class Fallo(Exception):
    pass


def comprobar_texto(texto: str) -> list[str]:
    errores = []
    if texto != unicodedata.normalize("NFC", texto):
        errores.append("el texto no está en NFC")
    fuera = sorted({c for c in texto if ord(c) > 0xFFFF})
    if fuera:
        errores.append(f"puntos de código fuera del BMP: {fuera}")
    if "\r" in texto:
        errores.append("el texto trae \\r: los saltos son LF")
    if texto != texto.strip():
        errores.append("el texto empieza o acaba en blanco")
    if re.search(r"[ \t]+\n", texto):
        errores.append("hay líneas que acaban en espacio")
    if "\n\n\n" in texto:
        errores.append("entre dos párrafos va una sola línea en blanco")
    if re.search(r"(?<!\n)\n(?!\n)", texto):
        errores.append("hay saltos de línea sueltos: los párrafos se separan con una línea en blanco")
    return errores


def ensamblar_item(texto: str, id_item: str, bruto: dict) -> dict:
    prohibidas = (FIRMA | OFFSETS) & bruto.keys()
    if prohibidas:
        raise Fallo(f"{id_item}: la fuente no lleva {sorted(prohibidas)}")
    tipo = bruto["type"]
    if tipo not in TIPOS:
        raise Fallo(f"{id_item}: tipo desconocido «{tipo}»")
    trampa = bool(bruto.get("trap", False))
    opciones = bruto["options"]
    if len(opciones) != 4 or len(set(opciones)) != 4:
        raise Fallo(f"{id_item}: son cuatro opciones distintas")
    evidencia = bruto.get("evidencia")

    item: dict = {"id": id_item, "type": tipo}
    if trampa:
        item["trap"] = True
    item["stem"] = bruto["stem"]
    item["options"] = opciones
    item["correctIndex"] = bruto["correctIndex"]

    if trampa:
        if evidencia:
            raise Fallo(f"{id_item}: una trampa no cita el texto (docs/06 §2.2)")
    elif evidencia is None:
        if tipo != "MAIN_IDEA":
            raise Fallo(f"{id_item}: un {tipo} tiene que citar dónde está la respuesta")
    else:
        if evidencia != evidencia.strip():
            raise Fallo(f"{id_item}: la cita empieza o acaba en blanco")
        veces = texto.count(evidencia)
        if veces != 1:
            donde = "no está en el texto" if veces == 0 else f"aparece {veces} veces"
            raise Fallo(f"{id_item}: la cita {donde}: «{evidencia[:70]}…»")
        inicio = texto.index(evidencia)
        item["sourceCharStart"] = inicio
        item["sourceCharEnd"] = inicio + len(evidencia)

    item["answerableWithoutText"] = False
    if bruto.get("notes"):
        item["notes"] = bruto["notes"]
    return item


def ensamblar(fuente: dict) -> tuple[dict, dict]:
    faltan = [c for c in CAMPOS_TEXTO + ["text", "questionSets", "metadata"] if c not in fuente]
    if faltan:
        raise Fallo(f"faltan campos: {faltan}")
    if FIRMA & fuente.keys():
        raise Fallo("la firma no va en la fuente")
    id_texto = fuente["id"]
    if not re.fullmatch(r"[a-z]{3}-\d{3}", id_texto):
        raise Fallo(f"«{id_texto}» no tiene la forma {{pre}}-{{NNN}}")
    texto = fuente["text"]
    errores = comprobar_texto(texto)
    if errores:
        raise Fallo("; ".join(errores))

    conjuntos = []
    variantes = [c["variant"] for c in fuente["questionSets"]]
    if variantes != VARIANTES[: len(variantes)] or len(variantes) < 2:
        raise Fallo(f"los conjuntos van A, B y, si la hay, C, en ese orden: {variantes}")
    for conjunto in fuente["questionSets"]:
        if FIRMA & conjunto.keys():
            raise Fallo(f"conjunto {conjunto['variant']}: la firma no va en la fuente")
        preguntas = conjunto["questions"]
        if len(preguntas) != 7:
            raise Fallo(f"conjunto {conjunto['variant']}: son siete ítems, seis y la trampa")
        items = [
            ensamblar_item(texto, f"{id_texto}-{conjunto['variant']}-{n}", bruto)
            for n, bruto in enumerate(preguntas, start=1)
        ]
        conjuntos.append({"variant": conjunto["variant"], "questions": items})

    doc: dict = {c: fuente[c] for c in CAMPOS_TEXTO}
    if fuente.get("reservedFor") is not None:
        doc["reservedFor"] = fuente["reservedFor"]
    if fuente.get("notes"):
        doc["notes"] = fuente["notes"]
    doc["text"] = texto
    doc["questionSets"] = conjuntos
    return doc, fuente["metadata"]


def ficha(doc: dict, meta: dict) -> str:
    """Las fuentes y el resumen, para quien revisa. No se empaquetan."""
    lineas = [
        f"# {doc['id']} · {doc['title']}",
        "",
        "> Ficha del borrador: de dónde sale cada dato. No se empaqueta ni la lee la app; es para",
        "> quien revisa los hechos y los ítems (docs/corpus/encargo-redaccion.md).",
        ">",
        "> **Léela después de la hoja de tapado**, no antes: nombra datos que preguntan los ítems, y",
        "> leída primero te daría las respuestas del filtro 1.",
        "",
        f"Hechos comprobados el {meta.get('verificado', '(sin fecha)')}.",
        "",
        "## Resumen",
        "",
        meta.get("resumen", "(sin resumen)"),
        "",
        "## Fuentes abiertas",
        "",
        "| Fuente | Qué se tomó |",
        "|---|---|",
    ]
    for f in meta.get("fuentes", []):
        lineas.append(f"| [{f['titulo']}]({f['url']}) | {f['que']} |")
    for titulo, clave in [
        ("Datos con una sola fuente", "sin_segunda_fuente"),
        ("Cifras descartadas", "cifras_descartadas"),
        ("Temas descartados", "temas_descartados"),
        ("Observaciones", "observaciones"),
    ]:
        valores = meta.get(clave) or []
        if valores:
            lineas += ["", f"## {titulo}", ""] + [f"- {v}" for v in valores]
    return "\n".join(lineas) + "\n"


def escribir(ruta: Path, contenido: str, forzar: bool) -> None:
    if ruta.exists() and not forzar:
        raise Fallo(f"{ruta} ya existe: --forzar para sobrescribirlo")
    ruta.parent.mkdir(parents=True, exist_ok=True)
    with open(ruta, "w", encoding="utf-8", newline="\n") as f:
        f.write(contenido)


def main() -> int:
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("fuente", type=Path)
    parser.add_argument("--forzar", action="store_true")
    parser.add_argument("--destino", type=Path, default=DESTINO)
    args = parser.parse_args()

    try:
        fuente = json.loads(args.fuente.read_text(encoding="utf-8"))
        doc, meta = ensamblar(fuente)
        destino_json = args.destino / f"{doc['id']}.json"
        destino_ficha = args.destino / "fuentes" / f"{doc['id']}.md"
        escribir(destino_json, json.dumps(doc, ensure_ascii=False, indent=2) + "\n", args.forzar)
        escribir(destino_ficha, ficha(doc, meta), args.forzar)
    except Fallo as e:
        print(f"ERROR {args.fuente.name}: {e}", file=sys.stderr)
        return 1
    except (KeyError, TypeError, json.JSONDecodeError) as e:
        print(f"ERROR {args.fuente.name}: fuente mal formada ({type(e).__name__}: {e})", file=sys.stderr)
        return 1

    for conjunto in doc["questionSets"]:
        for q in conjunto["questions"]:
            tramo = f"{q['sourceCharStart']}..{q['sourceCharEnd']}" if "sourceCharStart" in q else "sin tramo"
            print(f"  {q['id']:<12} {q['type']:<10} {'trampa' if q.get('trap') else '':<7} {tramo}")
    ruta = destino_json.relative_to(RAIZ) if destino_json.is_relative_to(RAIZ) else destino_json
    ruta = str(ruta).replace("\\", "/")
    print(f"escrito {ruta}")
    print(f"siguiente: ./gradlew validateCorpus -Pcorpus={ruta}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
