#!/usr/bin/env python3
"""Descarga las fuentes de un texto del corpus sin gastar un solo token de modelo.

Baja el texto plano de un artículo de Wikipedia en español y el de su versión inglesa (el enlace
entre idiomas lo da la propia API), con el número de revisión exacto: así la ficha de fuentes
apunta a lo que se leyó y no a una página que puede cambiar mañana. Quita las secciones de
referencias, enlaces y bibliografía y recorta cada edición por un fin de párrafo.

Usa `curl` y no `urllib`: en esta máquina Python no acepta el certificado que re-firma el
antivirus (docs de entorno), y curl sí.

uso: python scripts/corpus/fuentes.py <id> "<título en español>" [--en "<título inglés>"] [--tope N]
escribe build/corpus/piloto/<id>.fuentes.json
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
AGENTE = "LectioCorpus/0.1 (corpus de un proyecto personal)"
FUERA = {
    "referencias", "notas", "véase también", "vease tambien", "enlaces externos", "bibliografía",
    "bibliografia", "fuentes", "galería", "galeria", "lecturas adicionales", "notas y referencias",
    "references", "notes", "see also", "external links", "further reading", "bibliography",
    "sources", "gallery", "citations", "footnotes",
}
TITULO = re.compile(r"^(={2,})\s*(.+?)\s*\1\s*$")


def api(lang: str, **params: str) -> dict:
    url = f"https://{lang}.wikipedia.org/w/api.php"
    cmd = ["curl", "-s", "-m", "40", "-A", AGENTE, "--get", url]
    base = {"action": "query", "format": "json", "formatversion": "2", "redirects": "1"}
    for k, v in {**base, **params}.items():
        cmd += ["--data-urlencode", f"{k}={v}"]
    salida = subprocess.run(cmd, capture_output=True, check=True).stdout.decode("utf-8")
    return json.loads(salida)


def limpiar(texto: str, tope: int) -> str:
    lineas = []
    saltando_nivel = None
    for linea in texto.splitlines():
        m = TITULO.match(linea)
        if m:
            nivel = len(m.group(1))
            if saltando_nivel is not None and nivel <= saltando_nivel:
                saltando_nivel = None
            if m.group(2).strip().lower() in FUERA:
                saltando_nivel = nivel
                continue
        # Las fórmulas llegan al texto plano como restos de LaTeX: no dan hechos y cuestan tokens.
        formula = "displaystyle" in linea or linea.count("{") >= 2
        if saltando_nivel is None and not formula:
            lineas.append(linea)
    limpio = re.sub(r"\n{3,}", "\n\n", "\n".join(lineas)).strip()
    if len(limpio) > tope:
        corte = limpio.rfind("\n\n", 0, tope)
        limpio = limpio[: corte if corte > tope // 2 else tope].rstrip()
    return limpio


def edicion(lang: str, titulo: str, tope: int) -> dict:
    datos = api(lang, prop="extracts|revisions|langlinks", explaintext="1", rvprop="ids",
                lllimit="500", titles=titulo)
    pagina = datos["query"]["pages"][0]
    if pagina.get("missing"):
        raise SystemExit(f"no existe {lang}:{titulo}")
    enlaces = {l["lang"]: l["title"] for l in pagina.get("langlinks", [])}
    return {
        "lang": lang,
        "title": pagina["title"],
        "revid": pagina["revisions"][0]["revid"],
        "url": f"https://{lang}.wikipedia.org/w/index.php?oldid={pagina['revisions'][0]['revid']}",
        "text": limpiar(pagina.get("extract", ""), tope),
        "_enlaces": enlaces,
    }


def main() -> int:
    sys.stdout.reconfigure(encoding="utf-8")
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    p.add_argument("id")
    p.add_argument("es")
    p.add_argument("--en")
    p.add_argument("--tope", type=int, default=20000)
    a = p.parse_args()

    es = edicion("es", a.es, a.tope)
    titulo_en = a.en or es["_enlaces"].get("en")
    if not titulo_en:
        raise SystemExit("el artículo español no enlaza a una versión inglesa: pásala con --en")
    en = edicion("en", titulo_en, a.tope)
    for e in (es, en):
        e.pop("_enlaces")

    salida = RAIZ / "build" / "corpus" / "piloto" / f"{a.id}.fuentes.json"
    salida.parent.mkdir(parents=True, exist_ok=True)
    salida.write_text(json.dumps({"id": a.id, "ediciones": {"es": es, "en": en}}, ensure_ascii=False, indent=2) + "\n",
                      encoding="utf-8", newline="\n")
    for e in (es, en):
        print(f"{a.id} {e['lang']}: {e['title']} · revisión {e['revid']} · {len(e['text']):,} caracteres")
    return 0


if __name__ == "__main__":
    sys.exit(main())
