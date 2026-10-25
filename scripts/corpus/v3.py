#!/usr/bin/env python3
"""El flujo mínimo (v3) de redacción del corpus: lo que pide el menor número de tokens de modelo.

Un agente por texto, que lee **una** edición de Wikipedia (la española, recortada), escribe el texto y las
catorce preguntas en un solo fichero y se comprueba solo con este script. Todo lo demás es determinista y
gratis: bajar la fuente, redactar el encargo, montar el fichero del esquema, el ensamblador, el validador real
(con `java`, sin Gradle: 0,6 s y en paralelo) y las dos guardas que sustituyen a la verificación por un
segundo modelo —que ninguna cifra ni nombre propio del texto falte en la fuente, y que no se copie la fuente—.

  fuente   <id>...          baja la edición española de cada tema (build/corpus/v3/<id>.wiki.json)
  encargo  <id>...          escribe build/corpus/v3/<id>.encargo.md, que es lo único que lee el agente
  comprobar <id> [--info]   monta, ensambla, valida y comprueba la fidelidad de <id>.redaccion.json
  integrar <id>...          lo deja en docs/corpus/borradores (con su ficha), sin sobrescribir

El validador necesita su classpath en build/corpus/v3/cp.txt (`cp.init.gradle`, una vez por compilación).
"""

from __future__ import annotations

import argparse
import datetime
import json
import os
import re
import shutil
import subprocess
import sys
import time
import unicodedata
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(Path(__file__).resolve().parent))
T = RAIZ / "build" / "corpus" / "v3"
BORRADORES = RAIZ / "docs" / "corpus" / "borradores"
TOPE = 12_000  # caracteres de fuente por texto, unos 3.000 tokens

# id: (título en la Wikipedia en español, qué pregunta responde el texto, área)
TEMAS = {
    "div-019": ("Problema del año 2038", "¿por qué algunos sistemas informáticos fallarán en 2038 y cómo se evita?", "Informática"),
    "div-020": ("Problema de los generales bizantinos", "¿cómo pueden ponerse de acuerdo varias partes que solo se comunican por mensajeros cuando alguna puede traicionar?", "Informática"),
    "div-021": ("Memoria virtual", "¿cómo consigue un ordenador que cada programa disponga de más memoria que la que tiene físicamente?", "Informática"),
    "div-022": ("Coma flotante", "¿cómo representa un ordenador los números con decimales y por qué a veces las cuentas no salen exactas?", "Informática"),
    "div-023": ("Border Gateway Protocol", "¿cómo deciden los grandes operadores de internet por qué camino se envía el tráfico entre sus redes?", "Redes"),
    "div-024": ("Spanning Tree Protocol", "¿cómo evita una red con enlaces redundantes que los mensajes den vueltas sin fin?", "Redes"),
    "div-025": ("Protocolo de resolución de direcciones", "¿cómo averigua un equipo la dirección física de otro al que quiere enviar datos dentro de una red local?", "Redes"),
    "div-026": ("Heartbleed", "¿qué fallo permitía leer la memoria de servidores que usaban cifrado, y cómo se descubrió y se corrigió?", "Ciberseguridad"),
    "div-027": ("Desbordamiento de búfer", "¿cómo puede un programa que copia datos de más acabar ejecutando órdenes de un atacante?", "Ciberseguridad"),
    "div-028": ("Spectre (vulnerabilidad)", "¿cómo puede un procesador filtrar secretos por intentar adelantarse a lo que va a ejecutar?", "Ciberseguridad"),
}

_EXTRA = T / "temas.json"
if _EXTRA.exists():  # la oleada en curso: {id: [título de Wikipedia, pregunta, área]}
    TEMAS.update({k: tuple(v) for k, v in json.loads(_EXTRA.read_text(encoding="utf-8")).items()})

META_TRAMPA = ("texto, relato, pasaje, fragmento, ninguna, ninguno, tres, anteriores, decía, hablaba, aparecía, contaba, "
               "mencionaba, nada, sobre, respecto, explicaba, afirmaba, indicaba, momento, absoluto")


def leer(p: Path):
    return json.loads(p.read_text(encoding="utf-8"))


def escribir(p: Path, d) -> None:
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(json.dumps(d, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")


def plano(s: str) -> str:
    s = unicodedata.normalize("NFD", s.lower())
    return "".join(c for c in s if unicodedata.category(c) != "Mn")


PALABRA = re.compile(r"[^\W_]+")  # letras y cifras de cualquier alfabeto: «Ruhruniversität», «Bochum»


def palabras(s: str) -> list[str]:
    return [plano(w) for w in PALABRA.findall(s)]


# ---------------------------------------------------------------- fuente y encargo

def cmd_fuente(ids: list[str]) -> int:
    import fuentes
    for i in ids:
        titulo = TEMAS[i][0]
        for intento in range(4):
            time.sleep(3 + 4 * intento)  # Wikipedia limita el ritmo: sin esta pausa devuelve vacío
            try:
                e = fuentes.edicion("es", titulo, TOPE)
                break
            except Exception as x:  # noqa: BLE001
                e = None
                print(f"{i}: intento {intento + 1} falló ({type(x).__name__})")
        if e is None:
            print(f"{i}: sin fuente")
            return 1
        e.pop("_enlaces", None)
        escribir(T / f"{i}.wiki.json", {"id": i, "edicion": e})
        print(f"{i}: «{e['title']}» · revisión {e['revid']} · {len(e['text']):,} caracteres")
    return 0


ENCARGO = """# Encargo {id} · «{tema}» ({area})

Escribe un texto de divulgación en español que responda a: **{pregunta}** Público: un universitario no especialista (explica cada término técnico la primera vez que sale). Tu única fuente es la de abajo, Wikipedia en español: no busques nada más. {herramientas}

## Entrega
{entrega}
```
{{"title": "…", "resumen": "2–3 frases", "text": "párrafo 1\\n\\npárrafo 2\\n\\n…", "A": [ÍTEM ×7], "B": [ÍTEM ×7]}}
ÍTEM = {{"type": "LITERAL|MAIN_IDEA|INFERENCE|CAUSAL|DETAIL|RETENTION", "trap": true (solo la trampa), "stem": "…", "options": ["…","…","…","…"], "correctIndex": 0–3, "evidencia": "frase del texto copiada carácter a carácter, o null", "notes": "una frase: de dónde sale la correcta y por qué falla cada cebo"}}
```
{aviso_entrega}

## El texto
- 600–700 palabras, 5 o 6 párrafos separados por UNA línea en blanco, 34–40 frases de 14–20 palabras, de vocabulario corriente.
- Cada frase es una oración completa que acaba en punto, «?» o «!», y **no lleva otro punto dentro**: ni abreviaturas, ni decimales, ni nombres de fichero o de versión con punto. Los números, en letra; los años, en cifras.
- Una explicación encadenada que responde a la pregunta, de la entrada a las consecuencias, no una lista de datos. Prosa continua: sin listas, títulos, código ni fórmulas. Tipografía española. No menciones Wikipedia. Cierra con una frase que remate la respuesta.
- **Solo lo que dice la fuente**: cada cifra, año, nombre propio y causa tiene que estar en ella (un script lo comprueba). Un «por eso» o «gracias a» solo si la fuente da esa relación. Y **con tus palabras**: no copies ni doce palabras seguidas de la fuente.

## Las preguntas
Cada conjunto, A y B: seis ítems, uno de cada tipo —LITERAL, MAIN_IDEA, INFERENCE, CAUSAL, DETAIL, RETENTION—, en el orden que quieras, y **al final la trampa**. Cuatro opciones por ítem.
- LITERAL y DETAIL: un dato de una frase, con otras palabras. RETENTION: un dato de una frase de los primeros párrafos, preguntado como algo leído al principio; su correcta no usa palabras de las últimas frases. CAUSAL: el porqué o el efecto que da una frase. INFERENCE: algo que se deduce combinando dos partes del texto y que el texto no dice; hace falta el texto para acertarlo.
- MAIN_IDEA (evidencia null): en A, la idea que recorre todo el texto; en B, qué papel cumple un párrafo o qué relación hay entre dos partes, con un enunciado que no la diga.
- TRAMPA (trap true, evidencia null, el tipo que tendría): pregunta por algo que el lector esperaría y el texto NO menciona. Molde: «¿Qué decía el texto sobre lo que cuesta producir X?» → correcta «Que de eso no se decía nada en ningún momento.»; cebos «Que no sale más caro que otros.», «Que no se ha abaratado con Y.», «Que no depende de Z.». Las cuatro opciones empiezan por «Que» y llevan «no»; los cebos hablan del mismo asunto y afirman algo concreto; en B, otro molde. La correcta solo usa estas palabras de contenido: {meta}.
- `evidencia`: la frase entera del texto donde está la respuesta, copiada literal y que aparezca una sola vez.
- Las cuatro opciones miden casi lo mismo: la correcta nunca es la única más larga ni la única más corta por 4 o más caracteres. Cuenta los caracteres.
- La correcta no copia más de 30 caracteres seguidos del texto (40 en LITERAL, DETAIL y RETENTION), y en LITERAL, DETAIL, RETENTION y CAUSAL comparte con su frase una palabra de cinco o más letras.
- Cebos verosímiles y FALSOS (que el texto los contradiga o falsos en el mundo), nunca algo cierto que el texto no diga; sin «nunca», «siempre», «cualquier», «todo», «ninguna de las anteriores».
- Sin fugas: ningún enunciado contiene la respuesta de otro ítem, tampoco del otro conjunto; A y B no comparten plantilla; dos correctas no comparten tres palabras de contenido. La correcta, en posiciones repartidas (ninguna más de dos veces por conjunto).
- Que no se acierte con cultura general: pregunta por lo concreto de este texto.

## Comprobación
{comprobacion}

## Fuente: Wikipedia en español, «{titulo_wiki}», revisión {revid}
{fuente}
"""


MODO_JSON = {
    "herramientas": "No uses ninguna herramienta salvo Read, una sola vez, para leer este fichero. No des vueltas: escribe directamente.",
    "entrega": "Tu respuesta final es **solo** un objeto JSON, sin texto antes ni después y sin vallas de código, con esta forma:",
    "aviso_entrega": "Cuenta los caracteres de las opciones al escribirlas: es lo que más falla.",
    "comprobacion": "La hace un script después (ensamblado, validador, cifras y nombres de la fuente y copias): no la hagas tú ni la imites.",
}
MODO_FICHERO = {
    "herramientas": "Herramientas: solo Write (tu fichero) y Edit/Bash (la comprobación).",
    "entrega": "Un fichero, `build/corpus/v3/{id}.redaccion.json`, escrito con Write:",
    "aviso_entrega": "No lo vuelvas a leer ni a imprimir: los arreglos, con Edit.",
    "comprobacion": ("`python scripts/corpus/v3.py comprobar {id}` monta el fichero, lo valida y comprueba que no inventes nada. "
                     "Corrige solo lo que diga y repite, **como mucho tres rondas**. Termina con UNA línea: «{id}: OK» o «{id}: quedan N problemas»."),
}


MODO_ESCRIBIR = {
    "herramientas": "Herramientas: Read, una sola vez, para leer este fichero, y Write, una sola vez, para tu entrega. No des vueltas: escribe directamente.",
    "entrega": "Escribe con Write un único fichero, `{ruta}/build/corpus/v3/{id}.redaccion.json`, que sea **solo** un objeto JSON, con esta forma:",
    "aviso_entrega": "Cuenta los caracteres de las opciones al escribirlas: es lo que más falla. Después de escribirlo, tu respuesta final es solo «{id}: escrito» y nada más.",
    "comprobacion": "La hace un script después (ensamblado, validador, cifras y nombres de la fuente y copias): no la hagas tú ni la imites.",
}


def cmd_encargo(ids: list[str], modo: str = "escribir") -> int:
    textos = {"json": MODO_JSON, "fichero": MODO_FICHERO, "escribir": MODO_ESCRIBIR}[modo]
    for i in ids:
        tema, pregunta, area = TEMAS[i][0], TEMAS[i][1], TEMAS[i][2]
        e = leer(T / f"{i}.wiki.json")["edicion"]
        (T / f"{i}.encargo.md").write_text(
            ENCARGO.format(id=i, tema=tema, area=area, pregunta=pregunta, meta=META_TRAMPA,
                           titulo_wiki=e["title"], revid=e["revid"], fuente=e["text"],
                           **{k: v.format(id=i, ruta=str(RAIZ)) for k, v in textos.items()}),
            encoding="utf-8", newline="\n")
        print(f"{i}: encargo de {len((T / f'{i}.encargo.md').read_text(encoding='utf-8')):,} caracteres")
    return 0


# ---------------------------------------------------------------- montar y comprobar

def montar(i: str, red: dict) -> dict:
    e = leer(T / f"{i}.wiki.json")["edicion"]
    conjuntos = []
    for v in ("A", "B"):
        qs = []
        for it in red[v]:
            q = {"type": it["type"], "stem": it["stem"], "options": it["options"], "correctIndex": it["correctIndex"],
                 "evidencia": it.get("evidencia"), "notes": it.get("notes", "")}
            if it.get("trap"):
                q["trap"] = True
            qs.append(q)
        conjuntos.append({"variant": v, "questions": qs})
    return {
        "schemaVersion": 1, "revision": 1, "id": i, "title": red["title"], "author": None,
        "genre": "DIVULGACION", "language": "es", "license": "PROPIO",
        "attribution": "Escrito para el corpus de Lectio", "sourceUrl": None,
        "notes": ("Borrador del flujo mínimo (25-10-2026): un modelo leyó una sola edición de Wikipedia en español y "
                  "escribió el texto y las preguntas; un script comprobó que cada cifra y nombre propio estén en la "
                  "fuente. Sin segunda fuente ni verificación por otro modelo. Falta la revisión humana contra los "
                  "tres filtros de docs/06 §2.3, que es la que da la calidad A. Las fuentes, en fuentes/" + i + ".md."),
        "text": red["text"],
        "questionSets": conjuntos,
        "metadata": {
            "verificado": datetime.date.today().isoformat(),
            "resumen": red.get("resumen", ""),
            "fuentes": [{"titulo": f"Wikipedia (es), «{e['title']}», revisión {e['revid']}", "url": e["url"],
                         "que": f"El tema entero, recortado a {len(e['text']):,} caracteres: es la única fuente"}],
            "sin_segunda_fuente": ["Todo el texto: una sola edición de Wikipedia, sin contrastar con otra fuente"],
            "cifras_descartadas": [], "temas_descartados": [],
            "observaciones": [
                "Flujo mínimo v3: la fidelidad la vigiló un script (cifras y nombres propios presentes en la fuente, "
                "sin copiar doce palabras seguidas) y no un segundo modelo. Los hechos necesitan más atención al "
                "revisar que en los borradores de las oleadas anteriores.",
            ],
        },
    }


NOMBRES_OK = {"internet", "google", "wikipedia", "cristo"}  # «antes de Cristo» desarrolla «a. C.»


def fidelidad(texto: str, fuente: str) -> tuple[list[str], list[str]]:
    """(problemas, información). Problemas: cifras y nombres propios que no están en la fuente, y copias."""
    problemas, info = [], []
    f_pal = set(palabras(fuente))
    f_trozos = set()
    for w in f_pal:
        f_trozos.add(w)
        # un nombre con guion o barra («TCP/IP», «Diffie-Hellman») cuenta por partes
    f_todo = palabras(fuente)

    sin_cifra = sorted({n for n in re.findall(r"\d+", texto) if n not in {p for p in f_pal} and n not in re.findall(r"\d+", fuente)})
    if sin_cifra:
        problemas.append("cifras que no están en la fuente: " + ", ".join(sin_cifra[:8]))

    propios = []
    for par in re.split(r"\n\s*\n", texto):
        for frase in re.split(r"(?<=[.?!])\s+", par):
            toks = list(re.finditer(r"[^\W\d_][\w/-]*", frase))
            for k, m in enumerate(toks):
                w = m.group(0)
                inicio = k == 0 or frase[:m.start()].strip(" «¿¡—\"(") == ""
                if inicio or not (w[0].isupper()) or len(w) < 3:
                    continue
                partes = [plano(x) for x in re.split(r"[/-]", w) if x]
                if plano(w) in NOMBRES_OK or all(p in f_pal for p in partes):
                    continue
                propios.append(w)
    propios = sorted(set(propios))
    if propios:
        problemas.append("nombres propios o siglas que no están en la fuente: " + ", ".join(propios[:10]))

    n = 12
    gramas = {tuple(f_todo[k:k + n]) for k in range(len(f_todo) - n + 1)}
    t_pal = palabras(texto)
    t_orig = PALABRA.findall(texto)
    # una lista de nombres propios y cifras («En 1982 Lamport, Shostak y Pease…») no es redacción copiable
    copias = [" ".join(t_pal[k:k + n]) for k in range(len(t_pal) - n + 1)
              if tuple(t_pal[k:k + n]) in gramas
              and sum(1 for w in t_orig[k:k + n] if w[0].isupper() or w[0].isdigit()) < 4]
    if copias:
        problemas.append(f"copia de la fuente (doce palabras seguidas o más), p. ej. «{copias[0]}…»: redáctalo con tus palabras")

    raiz = {w[:6] for w in f_pal}
    flojas = []
    for k, frase in enumerate(re.split(r"(?<=[.?!])\s+", texto.replace("\n\n", " ")), start=1):
        largas = [w for w in palabras(frase) if len(w) >= 7]
        if len(largas) >= 3:
            c = sum(1 for w in largas if w[:6] in raiz) / len(largas)
            if c < 0.34:
                flojas.append((round(c, 2), k, frase[:90]))
    if flojas:
        info.append("frases con poca cobertura léxica de la fuente: " + "; ".join(f"[{k}] {c}" for c, k, _ in sorted(flojas)[:6]))
    return problemas, info


def java() -> str:
    for c in (os.environ.get("LECTIO_JAVA"), shutil.which("java"),
              "C:/Program Files/Android/Android Studio1/jbr/bin/java.exe",
              "C:/Program Files/Android/Android Studio/jbr/bin/java.exe"):
        if c and Path(c).exists():
            return c
    raise SystemExit("no encuentro java: define LECTIO_JAVA")


def validar(fichero: Path) -> tuple[list[str], str, list[str]]:
    cp = (T / "cp.txt").read_text(encoding="utf-8").strip()
    r = subprocess.run([java(), "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-cp", cp,
                        "app.lectio.tools.corpus.MainKt", str(fichero)],
                       capture_output=True, text=True, encoding="utf-8", cwd=RAIZ)
    salida = r.stdout.splitlines()
    avisos: list[str] = []
    medida = next((x.strip() for x in salida if "TEXT_MEASURE" in x), "")
    problemas = []
    for x in salida:
        if x.startswith("ERROR"):
            problemas.append(re.sub(r"\s{2,}", " ", x))
        elif x.startswith("AVISO") and "sin reviewedBy" not in x and "sin variante C" not in x:
            avisos.append(re.sub(r"\s{2,}", " ", x))
    if r.returncode not in (0, 1) and not salida:
        problemas.append("el validador no arrancó: " + r.stderr.strip()[:200])
    return problemas, medida, avisos


def cmd_comprobar(i: str, info: bool) -> int:
    import ensamblar
    ruta = T / f"{i}.redaccion.json"
    if not ruta.exists():
        print(f"{i}: falta {ruta.relative_to(RAIZ)}")
        return 1
    try:
        red = leer(ruta)
    except json.JSONDecodeError as x:
        print(f"{i}: el JSON no se lee ({x})")
        return 1
    problemas: list[str] = []
    for v in ("A", "B"):
        tipos = [q.get("type") for q in red.get(v, []) if not q.get("trap")]
        if len(red.get(v, [])) != 7 or sorted(tipos) != sorted(["LITERAL", "MAIN_IDEA", "INFERENCE", "CAUSAL", "DETAIL", "RETENTION"]) \
                or not red[v][-1].get("trap"):
            problemas.append(f"conjunto {v}: seis ítems, uno de cada tipo, y la trampa al final (hay {tipos})")
    if not problemas:
        fuente = montar(i, red)
        escribir(T / f"{i}.fuente.json", fuente)
        try:
            doc, meta = ensamblar.ensamblar(fuente)
        except ensamblar.Fallo as x:
            problemas.append(f"ensamblar: {x}")
        else:
            destino = T / "ensamblado" / i
            ensamblar.escribir(destino / f"{i}.json", json.dumps(doc, ensure_ascii=False, indent=2) + "\n", True)
            ensamblar.escribir(destino / "fuentes" / f"{i}.md", ensamblar.ficha(doc, meta), True)
            p, medida, avisos = validar(destino / f"{i}.json")
            problemas += p
            if avisos:  # no bloquean: quedan en la ficha para quien revisa
                meta["observaciones"] += [f"Aviso del validador sin arreglar: {a}" for a in avisos]
                ensamblar.escribir(destino / "fuentes" / f"{i}.md", ensamblar.ficha(doc, meta), True)
                fuente["metadata"]["observaciones"] = meta["observaciones"]
                escribir(T / f"{i}.fuente.json", fuente)
                print(f"{i}: {len(avisos)} avisos del validador, a la ficha")
            f_p, f_i = fidelidad(red["text"], leer(T / f"{i}.wiki.json")["edicion"]["text"])
            problemas += f_p
            if info:
                print(medida)
                for x in f_i:
                    print("info:", x)
    if problemas:
        print(f"{i}: {len(problemas)} problemas")
        for k, x in enumerate(problemas[:25], start=1):
            print(f" {k}. {x}")
        return 1
    print(f"{i}: OK · {len(red['text'].split())} palabras")
    return 0


def cmd_extraer(i: str, transcripcion: str) -> int:
    """Saca de la transcripción de un agente su última respuesta de texto, que es el JSON, sin que lo lea un modelo."""
    ultimo = None
    for linea in Path(transcripcion).read_text(encoding="utf-8").splitlines():
        try:
            d = json.loads(linea)
        except json.JSONDecodeError:
            continue
        m = d.get("message") or {}
        c = m.get("content")
        if d.get("type") == "assistant" and isinstance(c, list):
            # la respuesta final de un subagente va como texto o, en este arnés, como llamada a SubagentHandback
            textos = [b.get("text", "") for b in c if isinstance(b, dict) and b.get("type") == "text"]
            textos += [str((b.get("input") or {}).get("message", "")) for b in c
                       if isinstance(b, dict) and b.get("type") == "tool_use" and "andback" in b.get("name", "")]
            if any(t.strip() for t in textos):
                ultimo = "\n".join(textos)
    if ultimo is None:
        print(f"{i}: la transcripción no tiene respuesta de texto")
        return 1
    ini, fin = ultimo.find("{"), ultimo.rfind("}")
    try:
        red = json.loads(ultimo[ini:fin + 1])
    except (ValueError, json.JSONDecodeError) as x:
        print(f"{i}: la respuesta no es un JSON ({x})")
        return 1
    escribir(T / f"{i}.redaccion.json", red)
    print(f"{i}: redaccion.json escrito ({len(red.get('text', '').split())} palabras)")
    return 0


# ---------------------------------------------------------------- reparar sin modelo

def _frases(texto: str) -> list[str]:
    return [f for par in re.split(r"\n\s*\n", texto) for f in re.split(r"(?<=[.?!])\s+", par) if f.strip()]


def _raices(s: str) -> set[str]:
    return {w[:6] for w in palabras(s) if len(w) >= 5}


def _mejor(texto: str, consulta: str, usadas: set[str], hasta: float = 1.0) -> str | None:
    """La frase del texto que más palabras comparte con la consulta, entre las que no se usan ya como cita."""
    q = _raices(consulta)
    mejor, puntos = None, 0
    for f in _frases(texto):
        if f in usadas or texto.count(f) != 1 or texto.index(f) / max(len(texto), 1) > hasta:
            continue
        p = len(q & _raices(f)) / (1 + 0.02 * len(f.split()))
        if p > puntos:
            mejor, puntos = f, p
    return mejor if puntos > 0 else None


def cmd_reparar(ids: list[str]) -> int:
    """Lo que se arregla sin un modelo: citas que faltan o se repiten, retención fuera del primer tercio y «ello»."""
    for i in ids:
        ruta = T / f"{i}.redaccion.json"
        red = leer(ruta)
        texto = red["text"]
        items = [(v, n, q) for v in ("A", "B") for n, q in enumerate(red[v], start=1)]
        cambios: list[str] = []

        def marca(q: dict, motivo: str) -> None:
            q["notes"] = (q.get("notes", "") + f" [Cita reasignada por script: {motivo}; revisar.]").strip()

        for v, n, q in items:
            if q.get("trap"):  # «ello» es una palabra que el texto sí usa: la trampa no puede nombrarla como ausente
                for k, o in enumerate(q["options"]):
                    q["options"][k] = re.sub(r"\bello\b", "eso", o)
                q["stem"] = re.sub(r"\bello\b", "eso", q["stem"])
        usadas = {q["evidencia"] for _, _, q in items if q.get("evidencia")}
        vistas: set[str] = set()
        for v, n, q in items:
            if q.get("trap") or q["type"] == "MAIN_IDEA":
                continue
            ev = q.get("evidencia")
            hasta = 0.30 if q["type"] == "RETENTION" else 1.0
            fuera = ev is not None and texto.count(ev) == 1 and texto.index(ev) / len(texto) > hasta
            if ev is None or ev in vistas or texto.count(ev) != 1 or fuera:
                consulta = q["stem"] + " " + q["options"][q["correctIndex"]]
                nueva = _mejor(texto, consulta, usadas | vistas, hasta)
                if nueva:
                    motivo = "faltaba" if ev is None else ("estaba fuera del primer tercio" if fuera else "la citaba otro ítem")
                    q["evidencia"] = nueva
                    marca(q, motivo)
                    cambios.append(f"{v}-{n} {q['type']}: {motivo}")
                    ev = nueva
            if ev:
                vistas.add(ev)
        escribir(ruta, red)
        print(f"{i}: {len(cambios)} citas reasignadas" + (": " + "; ".join(cambios) if cambios else ""))
    return 0


def _copias(texto: str, fuente: str, n: int = 12) -> list[str]:
    """Las frases del texto que contienen doce palabras seguidas de la fuente (salvo listas de nombres y cifras)."""
    f_pal = palabras(fuente)
    gramas = {tuple(f_pal[k:k + n]) for k in range(len(f_pal) - n + 1)}
    out = []
    for fr in _frases(texto):
        w = palabras(fr)
        o = PALABRA.findall(fr)
        if any(tuple(w[k:k + n]) in gramas and sum(1 for x in o[k:k + n] if x[0].isupper() or x[0].isdigit()) < 4
               for k in range(len(w) - n + 1)):
            out.append(fr)
    return out


def cmd_copias(ids: list[str]) -> int:
    """Escribe un solo encargo con todas las frases que copian la fuente, para un único agente."""
    partes, total = [], 0
    for i in ids:
        red = leer(T / f"{i}.redaccion.json")
        fuente = leer(T / f"{i}.wiki.json")["edicion"]["text"]
        for fr in _copias(red["text"], fuente):
            total += 1
            partes.append(f"[{i}] {fr}")
    (T / "copias.md").write_text(
        "# Frases que copian la fuente\n\nReescribe **cada** frase con otras palabras y otra construcción, sin copiar ni doce "
        "palabras seguidas de la original: conserva todos los datos (cifras, años, nombres y relaciones) y no añadas ninguno. "
        "Una oración completa que acabe en un solo punto, sin puntos dentro (nada de abreviaturas ni decimales); números en "
        "letra y años en cifras; de longitud parecida. Tu respuesta final es **solo** un objeto JSON {\"<id>|<n>\": \"frase nueva\"} "
        "con una clave por frase, donde <n> es el número de la frase dentro de su texto, contando desde 1 las frases de su id "
        "en el orden en que aparecen aquí; sin texto antes ni después.\n\n" + "\n".join(partes) + "\n", encoding="utf-8", newline="\n")
    print(f"{total} frases en {len(ids)} textos -> build/corpus/v3/copias.md")
    return 0


def cmd_aplicar(transcripcion: str) -> int:
    """Sustituye en cada texto la frase copiada por la que escribió el agente, y la cita que fuera esa frase."""
    ultimo = ""
    for linea in Path(transcripcion).read_text(encoding="utf-8").splitlines():
        try:
            d = json.loads(linea)
        except json.JSONDecodeError:
            continue
        c = (d.get("message") or {}).get("content")
        if d.get("type") == "assistant" and isinstance(c, list):
            t = [b.get("text", "") for b in c if isinstance(b, dict) and b.get("type") == "text"]
            t += [str((b.get("input") or {}).get("message", "")) for b in c
                  if isinstance(b, dict) and b.get("type") == "tool_use" and "andback" in b.get("name", "")]
            if any(x.strip() for x in t):
                ultimo = "\n".join(t)
    nuevas = json.loads(ultimo[ultimo.find("{"):ultimo.rfind("}") + 1])
    por_id: dict[str, list[str]] = {}
    for k, v in nuevas.items():
        por_id.setdefault(k.split("|")[0], []).append(v)
    ok = 0
    for i, lista in por_id.items():
        red = leer(T / f"{i}.redaccion.json")
        fuente = leer(T / f"{i}.wiki.json")["edicion"]["text"]
        viejas = _copias(red["text"], fuente)
        for viejo, nuevo in zip(viejas, lista):
            if red["text"].count(viejo) != 1:
                continue
            red["text"] = red["text"].replace(viejo, nuevo.strip())
            for v in ("A", "B"):
                for q in red[v]:
                    if q.get("evidencia") == viejo:
                        q["evidencia"] = nuevo.strip()
            ok += 1
        escribir(T / f"{i}.redaccion.json", red)
    print(f"{ok} frases sustituidas en {len(por_id)} textos")
    return 0


def cmd_integrar(ids: list[str]) -> int:
    import ensamblar
    for i in ids:
        doc, meta = ensamblar.ensamblar(leer(T / f"{i}.fuente.json"))
        ensamblar.escribir(BORRADORES / f"{i}.json", json.dumps(doc, ensure_ascii=False, indent=2) + "\n", False)
        ensamblar.escribir(BORRADORES / "fuentes" / f"{i}.md", ensamblar.ficha(doc, meta), False)
        print(f"{i}: integrado")
    return 0


def main() -> int:
    sys.stdout.reconfigure(encoding="utf-8")
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    p.add_argument("orden", choices=["fuente", "encargo", "comprobar", "integrar", "extraer", "reparar", "copias", "aplicar"])
    p.add_argument("ids", nargs="+")
    p.add_argument("--info", action="store_true")
    p.add_argument("--fichero", action="store_true", help="encargo para un agente con Bash que se comprueba solo")
    p.add_argument("--json", action="store_true", help="encargo para un agente de solo lectura que responde con el JSON")
    a = p.parse_args()
    if a.orden == "fuente":
        return cmd_fuente(a.ids)
    if a.orden == "encargo":
        return cmd_encargo(a.ids, "fichero" if a.fichero else ("json" if a.json else "escribir"))
    if a.orden == "reparar":
        return cmd_reparar(a.ids)
    if a.orden == "copias":
        return cmd_copias(a.ids)
    if a.orden == "aplicar":
        return cmd_aplicar(a.ids[0])
    if a.orden == "extraer":
        return cmd_extraer(a.ids[0], a.ids[1])
    if a.orden == "comprobar":
        return max(cmd_comprobar(i, a.info) for i in a.ids)
    return cmd_integrar(a.ids)


if __name__ == "__main__":
    sys.exit(main())
