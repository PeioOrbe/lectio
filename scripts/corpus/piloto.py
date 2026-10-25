#!/usr/bin/env python3
"""Las piezas deterministas del flujo barato de redacción del corpus (docs/corpus/encargo-redaccion.md).

Todo lo que se puede decidir sin un modelo se decide aquí, gratis y siempre igual:

  dossier <id> <salida-del-extractor.json>   comprueba que cada cita es literal y marca los hechos aptos
  montar  <id>                               de la redacción al fichero fuente, con las reglas mecánicas
  parchear <id> <parches.json>               aplica los parches del verificador y vuelve a montar

Los ficheros de trabajo viven en build/corpus/piloto/:
  <id>.fuentes.json    las dos ediciones de Wikipedia (scripts/corpus/fuentes.py)
  <id>.dossier.json    los hechos con sus citas comprobadas
  <id>.redaccion.json  el texto por frases, cada una con sus hechos, y los ítems por número de frase
  <id>.revision.json   lo que recibe el verificador: frases, hechos citados, ítems y problemas
"""

from __future__ import annotations

import json
import re
import subprocess
import sys
import unicodedata
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
import os
PILOTO = RAIZ / os.environ.get("LECTIO_PILOTO", "build/corpus/piloto")
PY = sys.executable
META = {
    "texto", "relato", "pasaje", "fragmento", "ninguna", "ninguno", "tres", "anteriores", "decia",
    "hablaba", "aparecia", "contaba", "mencionaba", "nada", "sobre", "respecto", "explicaba",
    "afirmaba", "indicaba", "momento", "absoluto",
}
TIPOS = ["LITERAL", "MAIN_IDEA", "INFERENCE", "CAUSAL", "DETAIL", "RETENTION"]
CITAN = {"LITERAL", "DETAIL", "RETENTION", "CAUSAL", "INFERENCE"}


def leer(p: Path):
    return json.loads(p.read_text(encoding="utf-8"))


def escribir(p: Path, d) -> None:
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(json.dumps(d, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")


def norm(s: str) -> str:
    s = unicodedata.normalize("NFC", s).replace("​", "").replace(" ", " ")
    return re.sub(r"\s+", " ", s).strip()


def plano(s: str) -> str:
    """Minúsculas y sin tildes (conservando la eñe), para comparar palabras como el validador."""
    s = unicodedata.normalize("NFD", s.lower())
    s = "".join(c for c in s if unicodedata.category(c) != "Mn" or c == "̃")
    return unicodedata.normalize("NFC", s)


def palabras(s: str) -> list[str]:
    return re.findall(r"[a-zñ0-9]+", plano(s))


# ---------------------------------------------------------------- dossier


def dossier(id_: str, extraido: Path) -> None:
    fuentes = leer(PILOTO / f"{id_}.fuentes.json")["ediciones"]
    textos = {l: norm(e["text"]) for l, e in fuentes.items()}
    bruto = leer(extraido)
    hechos = bruto.get("hechos", bruto)
    salida, stats = [], {"total": len(hechos), "citas_falsas": 0, "aptos": 0}
    for h in hechos:
        citas = {}
        for lang in ("es", "en"):
            c = h.get(f"cita_{lang}")
            if c and norm(c) in textos[lang]:
                citas[lang] = norm(c)
            elif c:
                stats["citas_falsas"] += 1
        if not citas:
            continue
        apto = len(citas) == 2 and bool(h.get("coinciden")) and not h.get("discutido")
        stats["aptos"] += apto
        salida.append({
            "id": h["id"], "hecho": h["hecho"], "tipo": h.get("tipo"), "citas": citas,
            "apto_item": apto, "discutido": bool(h.get("discutido")),
        })
    stats["con_cita_valida"] = len(salida)
    validos = {h["id"] for h in salida}
    guion = [{"paso": g["paso"], "hechos": [x for x in g.get("hechos", []) if x in validos]}
             for g in (bruto.get("guion") or [])]
    tangenciales = [x for x in (bruto.get("tangenciales") or []) if x in validos]
    escribir(PILOTO / f"{id_}.dossier.json",
             {"id": id_, "estadistica": stats, "guion": guion, "tangenciales": tangenciales, "hechos": salida})
    print(id_, stats)


# ---------------------------------------------------------------- validador real


def validar(fichero: Path) -> list[str]:
    """Lo que dice `validateCorpus` de un fichero, sin el aviso de la firma, que es de la persona."""
    gradle = RAIZ / ("gradlew.bat" if sys.platform == "win32" else "gradlew")
    r = subprocess.run([str(gradle), "validateCorpus", f"-Pcorpus={fichero.as_posix()}", "--console=plain"],
                       cwd=RAIZ, capture_output=True, text=True, encoding="utf-8", errors="replace")
    salida = r.stdout + r.stderr
    if "BUILD SUCCESSFUL" not in salida:
        return ["VALIDADOR: Gradle no terminó bien:\n" + salida[-1500:]]
    return [f"VALIDADOR: {re.sub(r' +', ' ', l.strip())}" for l in salida.splitlines()
            if re.match(r"^(AVISO|ERROR) ", l) and " IDS " not in l]


# ---------------------------------------------------------------- montar


def frases_de(red: dict) -> list[tuple[int, str, list[str]]]:
    out, n = [], 0
    for par_i, par in enumerate(red["parrafos"]):
        for f in par["frases"]:
            n += 1
            out.append((par_i, norm(f["texto"]), f.get("hechos", [])))
    return out


def componer(red: dict) -> str:
    return "\n\n".join(" ".join(norm(f["texto"]) for f in par["frases"]) for par in red["parrafos"])


def problemas_mecanicos(red: dict, dos: dict, texto: str) -> list[str]:
    hechos = {h["id"]: h for h in dos["hechos"]}
    frases = frases_de(red)
    p: list[str] = []
    n_pal = len(texto.split())
    if not 560 <= n_pal <= 690:
        p.append(f"TEXTO: {n_pal} palabras separadas por espacios; el objetivo es 600–690 (tope duro 700 en el validador)")
    sin_hechos = [i + 1 for i, (_, _, hs) in enumerate(frases) if not hs]
    if len(sin_hechos) > 5:
        p.append(f"TRAZA: {len(sin_hechos)} frases sin ningún hecho del dossier: {sin_hechos}")
    for i, (_, t, hs) in enumerate(frases, start=1):
        desconocidos = [h for h in hs if h not in hechos]
        if desconocidos:
            p.append(f"TRAZA: la frase {i} cita hechos que no están en el dossier: {desconocidos}")
        if not re.search(r"[.?!»]$", t):
            p.append(f"FRASE {i}: no acaba en punto, cierre de interrogación o exclamación")
        if re.search(r"[.?!]\s+\S", t):
            p.append(f"FRASE {i}: parece contener dos frases o una abreviatura con punto")
    # posiciones de cada frase en el texto compuesto
    pos, cursor = [], 0
    for _, t, _ in frases:
        i = texto.index(t, cursor)
        pos.append((i, i + len(t)))
        cursor = i + len(t)
    citadas = []
    for conj in red["conjuntos"]:
        items = conj["items"]
        tipos = [it["type"] for it in items if not it.get("trap")]
        if len(items) != 7 or not items[-1].get("trap") or sorted(tipos) != sorted(TIPOS):
            p.append(f"CONJUNTO {conj['variant']}: tienen que ser seis tipos distintos y la trampa la última")
        correctas = [it["correctIndex"] for it in items]
        for k in range(4):
            if correctas.count(k) > 2:
                p.append(f"CONJUNTO {conj['variant']}: la correcta está {correctas.count(k)} veces en la posición {k + 1}")
        for n, it in enumerate(items, start=1):
            nombre = f"{conj['variant']}-{n}"
            f = it.get("frase")
            if it.get("trap"):
                if f:
                    p.append(f"{nombre}: la trampa no cita frase")
                resto = [w for w in palabras(it["options"][it["correctIndex"]]) if len(w) > 3 and w not in META]
                de_texto = set(palabras(texto))
                cebos_en_texto = [w for k, o in enumerate(it["options"]) if k != it["correctIndex"]
                                  for w in palabras(o) if len(w) > 5 and w in de_texto]
                if cebos_en_texto:
                    p.append(f"{nombre} (trampa): los cebos usan palabras del texto: {sorted(set(cebos_en_texto))}")
                continue
            if it["type"] in CITAN and not f:
                p.append(f"{nombre}: un {it['type']} tiene que citar una frase")
            if f:
                if not 1 <= f <= len(frases):
                    p.append(f"{nombre}: la frase {f} no existe")
                    continue
                if it["type"] != "MAIN_IDEA":
                    citadas.append((f, nombre))
                if it["type"] == "RETENTION" and pos[f - 1][1] > len(texto) / 3:
                    p.append(f"{nombre}: la RETENTION cita la frase {f}, que acaba al {pos[f - 1][1] / len(texto):.0%} del texto; tiene que ser el primer tercio")
                if it["type"] == "RETENTION":
                    cola = {w[:5] for w in palabras(texto[int(len(texto) * 0.8):])}
                    eco = [w for w in palabras(it["options"][it["correctIndex"]]) if len(w) >= 5 and w[:5] in cola]
                    if eco:
                        p.append(f"{nombre}: la RETENTION tiene palabras de su correcta en el último 20 %: {eco}")
                if it["type"] in {"LITERAL", "DETAIL", "RETENTION", "CAUSAL"}:
                    raices_f = {w[:5] for w in palabras(frases[f - 1][1]) if len(w) >= 5}
                    raices_c = {w[:5] for w in palabras(it["options"][it["correctIndex"]]) if len(w) >= 5}
                    if raices_c and not raices_c & raices_f:
                        p.append(f"{nombre}: la correcta no comparte ninguna palabra con su frase {f}")
            no_aptos = [h for h in it.get("hechos", []) if h in hechos and not hechos[h]["apto_item"]]
            if no_aptos:
                p.append(f"{nombre}: pregunta por hechos que no son aptos para un ítem (una sola edición, discrepan o discutidos): {no_aptos}")
            if not it.get("hechos") and it["type"] != "MAIN_IDEA":
                p.append(f"{nombre}: no dice de qué hechos del dossier sale")
            lens = [len(o) for o in it["options"]]
            c = lens[it["correctIndex"]]
            otras = [l for k, l in enumerate(lens) if k != it["correctIndex"]]
            if (c > max(otras) and c - max(otras) >= 4) or (c < min(otras) and min(otras) - c >= 4):
                p.append(f"{nombre}: la correcta es la única más larga o más corta por 4+ caracteres ({lens})")
            if max(lens) > 25 and max(lens) / min(lens) >= 1.35:
                p.append(f"{nombre}: opciones demasiado desiguales ({lens})")
    citadas.sort()
    for (f1, a), (f2, b) in zip(citadas, citadas[1:]):
        if f2 - f1 < 2:
            p.append(f"TRAMOS: {a} y {b} citan las frases {f1} y {f2}: entre dos evidencias tiene que quedar una frase entera sin citar")
    return p


def montar(id_: str) -> None:
    fuentes = leer(PILOTO / f"{id_}.fuentes.json")["ediciones"]
    dos = leer(PILOTO / f"{id_}.dossier.json")
    red = leer(PILOTO / f"{id_}.redaccion.json")
    texto = componer(red)
    frases = frases_de(red)
    hechos = {h["id"]: h for h in dos["hechos"]}
    problemas = problemas_mecanicos(red, dos, texto)

    conjuntos = []
    for conj in red["conjuntos"]:
        qs = []
        for it in conj["items"]:
            f = it.get("frase")
            qs.append({
                "type": it["type"], **({"trap": True} if it.get("trap") else {}),
                "stem": norm(it["stem"]), "options": [norm(o) for o in it["options"]],
                "correctIndex": it["correctIndex"],
                "evidencia": frases[f - 1][1] if f and 1 <= f <= len(frases) and not it.get("trap") else None,
                "notes": it.get("notes", ""),
            })
        conjuntos.append({"variant": conj["variant"], "questions": qs})

    usados = {h for _, _, hs in frases for h in hs}
    fuente = {
        "schemaVersion": 1, "revision": 1, "id": id_, "title": norm(red["title"]), "author": None,
        "genre": "DIVULGACION", "language": "es", "license": "PROPIO",
        "attribution": "Escrito para el corpus de Lectio", "sourceUrl": None,
        "notes": ("Borrador del flujo barato (piloto del 27-09-2026): cada frase sale de hechos de un dossier con cita "
                  "literal de Wikipedia en español y en inglés, en su revisión fija. Falta la revisión humana contra los "
                  "tres filtros de docs/06 §2.3, que es la que da la calidad A. Las fuentes, en fuentes/" + id_ + ".md."),
        "text": texto,
        "questionSets": conjuntos,
        "metadata": {
            "verificado": red.get("_fecha", "2026-09-27"),
            "resumen": red.get("resumen", ""),
            "fuentes": [
                {"titulo": f"Wikipedia ({l}), «{e['title']}», revisión {e['revid']}", "url": e["url"],
                 "que": f"{sum(1 for h in usados if h in hechos and l in hechos[h]['citas'])} de los hechos del texto, con cita literal"}
                for l, e in fuentes.items()
            ],
            "sin_segunda_fuente": [
                f"{h}: {hechos[h]['hecho']}" for h in sorted(usados) if h in hechos and not hechos[h]["apto_item"]
            ],
            "cifras_descartadas": [],
            "temas_descartados": [],
            "observaciones": [
                "Las dos fuentes son dos ediciones de Wikipedia: que coincidan caza las cifras en discordia, no un "
                "error copiado en las dos. Es la rebaja aceptada para el flujo barato (27-09-2026).",
            ] + [f"PENDIENTE: {x}" for x in red.get("_pendientes", [])],
        },
    }
    escribir(PILOTO / f"{id_}.fuente.json", fuente)

    # ensamblar a un directorio del piloto y pasar el validador real
    destino = PILOTO / "ensamblado" / id_
    r = subprocess.run([PY, str(RAIZ / "scripts/corpus/ensamblar.py"), str(PILOTO / f"{id_}.fuente.json"),
                        "--destino", str(destino), "--forzar"], cwd=RAIZ, capture_output=True, text=True, encoding="utf-8")
    if r.returncode != 0:
        problemas.append("ENSAMBLAR: " + r.stderr.strip())
    else:
        problemas += validar(destino / f"{id_}.json")

    revision = {
        "id": id_,
        "frases": [{"n": i, "parrafo": par + 1, "texto": t, "hechos": hs} for i, (par, t, hs) in enumerate(frases, start=1)],
        "hechos_citados": {h: hechos[h] for h in sorted(usados | {x for c in red["conjuntos"] for it in c["items"] for x in it.get("hechos", [])}) if h in hechos},
        "conjuntos": red["conjuntos"],
        "problemas_mecanicos": problemas,
        "marcas": marcas(red, dos),
        "lectura_a_ciegas": leer(PILOTO / f"{id_}.ciegas.json") if (PILOTO / f"{id_}.ciegas.json").exists() else None,
    }
    escribir(PILOTO / f"{id_}.revision.json", revision)
    # lo que necesita el verificador de frases: cada frase con las citas de sus hechos
    escribir(PILOTO / f"{id_}.frases.json", {
        "id": id_,
        "frases": [{"n": i, "texto": t, "hechos": [{"id": h, "citas": hechos[h]["citas"]} for h in hs if h in hechos]}
                   for i, (_, t, hs) in enumerate(frases, start=1)],
        "marcas": revision["marcas"],
    })
    print(f"{id_}: {len(texto.split())} palabras · {len(frases)} frases · {len(problemas)} problemas mecánicos")
    for x in problemas:
        print("  -", x)


# ---------------------------------------------------------------- marcas

CONECTORES = re.compile(
    r"(?<!\w)(así|por eso|por ello|por tanto|por lo tanto|de ahí|gracias a|debido a|porque|ya que|puesto que|"
    r"en consecuencia|lo que (hace|permite|provoca|explica)|de modo que|de manera que|con lo que|esto explica)(?!\w)",
    re.IGNORECASE,
)


def marcas(red: dict, dos: dict) -> list[dict]:
    """Frases que un verificador tiene que mirar con lupa. No son errores: son sitios donde el piloto
    los tuvo (un «así» que inventaba una causa, una frase de enlace que añadía un dato)."""
    hechos = {h["id"]: h for h in dos["hechos"]}
    tang = set(dos.get("tangenciales", []))
    out = []
    for n, (_, t, hs) in enumerate(frases_de(red), start=1):
        m = CONECTORES.search(t)
        if m:
            tipos = {hechos[h]["tipo"] for h in hs if h in hechos}
            out.append({"frase": n, "motivo": f"conector «{m.group(0)}»: comprueba que las citas dan esa relación"
                        + ("" if tipos & {"causa", "mecanismo"} else " (ninguno de sus hechos es una causa ni un mecanismo)")})
        if not hs:
            out.append({"frase": n, "motivo": "frase sin hechos: solo puede enlazar o explicar, no afirmar nada nuevo"})
    # Los hechos «tangenciales» no se marcan aquí: son ciertos y están citados, y marcarlos llevó a un
    # verificador a vaciar frases correctas (piloto v2, 27-09-2026). Son una guía para el redactor.
    del tang
    return out


# ---------------------------------------------------------------- plan

# Qué tipos de hecho sirven a qué tipo de ítem, por orden de preferencia. Lo decide el script y no el
# redactor: pedirle al modelo que eligiera diez frases separadas entre sí, dos en el primer tercio y
# sin eco al final le hizo deliberar hasta agotar 64 000 tokens de salida, cuatro veces (piloto, 27-09-2026).
AFINIDAD = {
    "RETENTION": ["cifra", "nombre", "fecha", "ejemplo", "definicion", "comparacion", "mecanismo", "causa"],
    "CAUSAL": ["causa", "mecanismo"],
    "INFERENCE": ["cifra", "comparacion", "mecanismo", "causa"],
    "DETAIL": ["cifra", "nombre", "ejemplo", "fecha", "comparacion"],
    "LITERAL": ["mecanismo", "definicion", "comparacion", "causa", "ejemplo", "cifra", "nombre", "fecha"],
}
ORDEN_HUECOS = [(v, t) for t in ["RETENTION", "CAUSAL", "INFERENCE", "DETAIL", "LITERAL"] for v in ("A", "B")]


def problemas_texto(red: dict, dos: dict, texto: str) -> list[str]:
    hechos = {h["id"]: h for h in dos["hechos"]}
    frases = frases_de(red)
    p = []
    n_pal = len(texto.split())
    if not 560 <= n_pal <= 690:
        p.append(f"TEXTO: {n_pal} palabras separadas por espacios; el objetivo es 610–680 (tope duro 700 en el validador)")
    sin = [i for i, (_, _, hs) in enumerate(frases, start=1) if not hs]
    if len(sin) > 5:
        p.append(f"TRAZA: {len(sin)} frases sin ningún hecho del dossier: {sin}")
    for i, (_, t, hs) in enumerate(frases, start=1):
        malos = [h for h in hs if h not in hechos]
        if malos:
            p.append(f"TRAZA: la frase {i} cita hechos que no están en el dossier: {malos}")
        if not re.search(r"[.?!»]$", t):
            p.append(f"FRASE {i}: no acaba en punto, cierre de interrogación o exclamación")
        if re.search(r"[.?!]\s+\S", t):
            p.append(f"FRASE {i}: parece contener dos frases o una abreviatura con punto")
    return p


def plan(id_: str) -> None:
    dos = leer(PILOTO / f"{id_}.dossier.json")
    red = leer(PILOTO / f"{id_}.redaccion.json")
    hechos = {h["id"]: h for h in dos["hechos"]}
    texto = componer(red)
    frases = frases_de(red)
    problemas = problemas_texto(red, dos, texto)
    pos, cursor = [], 0
    for _, t, _ in frases:
        i = texto.index(t, cursor)
        pos.append((i, i + len(t)))
        cursor = i + len(t)
    cola = {w[:5] for w in palabras(texto[int(len(texto) * 0.8):]) if len(w) >= 5}

    cand = {}
    for n, (_, t, hs) in enumerate(frases, start=1):
        aptos = [h for h in hs if h in hechos and hechos[h]["apto_item"]]
        if aptos:
            propias = [w for w in palabras(t) if len(w) >= 5 and w[:5] not in cola]
            cand[n] = {"aptos": aptos, "tipos": {hechos[h]["tipo"] for h in aptos},
                       "primer_tercio": pos[n - 1][1] <= len(texto) / 3, "sin_eco": propias}

    def encaja(hueco_tipo, n):
        c = cand[n]
        if hueco_tipo == "RETENTION" and not (c["primer_tercio"] and c["sin_eco"]):
            return None
        for rango, t in enumerate(AFINIDAD[hueco_tipo]):
            if t in c["tipos"]:
                return rango
        return None

    mejor = {"asig": None}

    def buscar(k, asig, usadas):
        if k == len(ORDEN_HUECOS):
            mejor["asig"] = dict(asig)
            return True
        v, tipo = ORDEN_HUECOS[k]
        opciones = sorted((r, n) for n in cand if n not in usadas and all(abs(n - u) >= 2 for u in usadas)
                          for r in [encaja(tipo, n)] if r is not None)
        for _, n in opciones[:8]:
            asig[(v, tipo)] = n
            usadas.add(n)
            if buscar(k + 1, asig, usadas):
                return True
            usadas.discard(n)
            del asig[(v, tipo)]
        return False

    buscar(0, {}, set())
    if not mejor["asig"]:
        problemas.append(
            f"PLAN: no hay diez frases con hechos aptos separadas entre sí (hay {len(cand)} frases con hechos aptos, "
            f"{sum(1 for c in cand.values() if c['primer_tercio'])} en el primer tercio). El texto tiene que apoyar más "
            "frases, repartidas, en hechos con apto_item true, y al menos tres de ellas en el primer tercio."
        )
        huecos = []
    else:
        huecos = [
            {"variant": v, "type": t, "frase": n, "texto_frase": frases[n - 1][1],
             "hechos": [{"id": h, "hecho": hechos[h]["hecho"], "citas": hechos[h]["citas"]} for h in cand[n]["aptos"]],
             **({"palabras_prohibidas_en_la_correcta": sorted({w for w in palabras(frases[n - 1][1]) if len(w) >= 5 and w[:5] in cola})}
                if t == "RETENTION" else {})}
            for (v, t), n in sorted(mejor["asig"].items(), key=lambda kv: (kv[0][0], kv[1]))
        ]
    # lo que necesita el verificador de frases, que va antes de los ítems: cada frase con sus citas
    escribir(PILOTO / f"{id_}.frases.json", {
        "id": id_,
        "frases": [{"n": i, "texto": t, "hechos": [{"id": h, "citas": hechos[h]["citas"]} for h in hs if h in hechos]}
                   for i, (_, t, hs) in enumerate(frases, start=1)],
        "marcas": marcas(red, dos),
    })
    escribir(PILOTO / f"{id_}.plan.json", {
        "id": id_, "texto_numerado": [f"[{n}] {t}" for n, (_, t, _) in enumerate(frases, start=1)],
        "huecos": huecos, "problemas_texto": problemas,
        "palabras_del_texto_prohibidas_en_cebos_de_trampa": "cualquier palabra de seis o más letras que aparezca en el texto",
    })
    print(f"{id_}: {len(texto.split())} palabras · {len(frases)} frases · {len(cand)} frases con hechos aptos · "
          f"{'plan completo' if huecos else 'SIN PLAN'} · {len(problemas)} problemas del texto")
    for h in huecos:
        print(f"   {h['variant']} {h['type']:<9} frase {h['frase']}")
    for x in problemas:
        print("  -", x)


# ---------------------------------------------------------------- lectura a ciegas


def hoja(id_: str, semilla: int = 11) -> None:
    """La hoja de tapado del validador real, sin la marca «(trampa)», y sus claves aparte."""
    gradle = RAIZ / ("gradlew.bat" if sys.platform == "win32" else "gradlew")
    fichero = (PILOTO / "ensamblado" / id_ / f"{id_}.json").as_posix()
    salidas = []
    for extra in ("", " --claves"):
        r = subprocess.run([str(gradle), "validateCorpus", f"-Pcorpus={fichero}",
                            f"-Popts=--hoja-tapado --semilla {semilla}{extra}", "--console=plain"],
                           cwd=RAIZ, capture_output=True, text=True, encoding="utf-8", errors="replace")
        txt = r.stdout
        txt = txt[txt.index("hoja de tapado"):]
        txt = re.split(r"(?m)^\[Incubating\]|^BUILD |^Deprecated", txt)[0]
        salidas.append(txt)
    limpia = re.sub(r"  \(trampa\)", "", salidas[0])
    limpia = re.sub(r"(?m)^el resultado lo escribes tú.*$", "", limpia).rstrip() + "\n"
    (PILOTO / f"{id_}.hoja.txt").write_text(limpia, encoding="utf-8", newline="\n")
    claves = {m.group(1): int(m.group(2)) for m in re.finditer(r"^(\S+-[ABC]-\d): (\d)$", salidas[1], re.M)}
    escribir(PILOTO / f"{id_}.claves.json", claves)
    print(f"{id_}: hoja de tapado con {len(claves)} ítems")


def ciegas(id_: str) -> None:
    """Cruza las respuestas a ciegas con las claves: lo acertado por forma, pista o lógica es un defecto."""
    claves = leer(PILOTO / f"{id_}.claves.json")
    resp = leer(PILOTO / f"{id_}.respuestas.json")["respuestas"]
    aciertos = [r for r in resp if claves.get(r["item"]) == r["eleccion"]]
    defectos = [r for r in aciertos if r["causa"] in ("FORMA", "PISTA", "LOGICA") and not r["item"].endswith("-7")]
    salida = {
        "acertados_sin_leer": len([r for r in aciertos if not r["item"].endswith("-7")]),
        "de": len([r for r in resp if not r["item"].endswith("-7")]),
        "trampas_acertadas": len([r for r in aciertos if r["item"].endswith("-7")]),
        "por_forma_pista_o_logica": [{"item": r["item"].split("-", 2)[-1] if r["item"].count("-") > 2 else r["item"],
                                      "causa": r["causa"], "motivo": r["motivo"]} for r in defectos],
        "por_conocimiento": [r["item"] for r in aciertos if r["causa"] == "CONOCIMIENTO"],
    }
    escribir(PILOTO / f"{id_}.ciegas.json", salida)
    print(f"{id_}: a ciegas {salida['acertados_sin_leer']}/{salida['de']} "
          f"({len(defectos)} por forma, pista o lógica; {len(salida['por_conocimiento'])} por conocimiento)")


# ---------------------------------------------------------------- guardar y unir


def guardar(salida: Path, clave: str, sufijo: str) -> None:
    d = leer(salida)
    res = d["result"] if isinstance(d.get("result"), list) else json.loads(d["result"])
    for r in res:
        if r.get(clave) is None:
            print(r["id"], "SIN RESULTADO")
            continue
        escribir(PILOTO / f"{r['id']}.{sufijo}.json", r[clave])
        print(r["id"], "→", f"{r['id']}.{sufijo}.json")


def unir(id_: str) -> None:
    red = leer(PILOTO / f"{id_}.redaccion.json")
    red["conjuntos"] = leer(PILOTO / f"{id_}.items.json")["conjuntos"]
    # Los hechos de cada hueco los decidió el script: se ponen desde el plan y no se fían al modelo, que
    # en el piloto v2 escribió frases en vez de identificadores.
    plan_ = leer(PILOTO / f"{id_}.plan.json")
    por_hueco = {(h["variant"], h["frase"]): [x["id"] for x in h["hechos"]] for h in plan_["huecos"]}
    for c in red["conjuntos"]:
        for it in c["items"]:
            clave = (c["variant"], it.get("frase"))
            if clave in por_hueco and not it.get("trap"):
                it["hechos"] = por_hueco[clave]
            elif it["type"] == "MAIN_IDEA" or it.get("trap"):
                it["hechos"] = []
    escribir(PILOTO / f"{id_}.redaccion.json", red)
    montar(id_)


# ---------------------------------------------------------------- parchear


def parchear(id_: str, parches_path: Path) -> None:
    red = leer(PILOTO / f"{id_}.redaccion.json")
    datos = leer(parches_path)
    parches = datos.get("parches", datos)
    lista = [f for par in red["parrafos"] for f in par["frases"]]
    items = {f"{c['variant']}-{n}": it for c in red.get("conjuntos", []) for n, it in enumerate(c["items"], start=1)}
    aplicados, fallidos = 0, []
    for q in parches:
        try:
            if q["objetivo"] == "frase":
                f = lista[int(q["frase"]) - 1]
                if q["campo"] == "texto":
                    f["texto"] = q["nuevo"]
                elif q["campo"] == "hechos":
                    f["hechos"] = [x.strip() for x in q["nuevo"].split(",") if x.strip()]
                else:
                    raise ValueError(q["campo"])
            else:
                it = items[q["item"]]
                campo = q["campo"]
                if campo == "stem":
                    it["stem"] = q["nuevo"]
                elif campo == "option":
                    it["options"][int(q["opcion"])] = q["nuevo"]
                elif campo == "correctIndex":
                    it["correctIndex"] = int(q["nuevo"])
                elif campo == "frase":
                    it["frase"] = int(q["nuevo"]) if q["nuevo"] not in ("", "null") else None
                elif campo == "hechos":
                    it["hechos"] = [x.strip() for x in q["nuevo"].split(",") if x.strip()]
                elif campo == "notes":
                    it["notes"] = q["nuevo"]
                else:
                    raise ValueError(campo)
            aplicados += 1
        except (KeyError, IndexError, ValueError, TypeError) as e:
            fallidos.append(f"{q}: {type(e).__name__} {e}")
    red.setdefault("_pendientes", []).extend(datos.get("pendientes", []))
    escribir(PILOTO / f"{id_}.redaccion.json", red)
    print(f"{id_}: {aplicados} parches aplicados, {len(fallidos)} fallidos")
    for x in fallidos:
        print("  FALLO", x)
    # antes de los ítems (verificador de frases) se rehace el plan; después, el montaje con el validador
    montar(id_) if red.get("conjuntos") else plan(id_)


def main() -> int:
    sys.stdout.reconfigure(encoding="utf-8")
    orden, id_ = sys.argv[1], sys.argv[2]
    if orden == "dossier":
        dossier(id_, Path(sys.argv[3]))
    elif orden == "montar":
        montar(id_)
    elif orden == "parchear":
        parchear(id_, Path(sys.argv[3]))
    elif orden == "plan":
        plan(id_)
    elif orden == "guardar":
        guardar(Path(id_), sys.argv[3], sys.argv[4])
    elif orden == "unir":
        unir(id_)
    elif orden == "hoja":
        hoja(id_)
    elif orden == "ciegas":
        ciegas(id_)
    else:
        raise SystemExit(__doc__)
    return 0


if __name__ == "__main__":
    sys.exit(main())
