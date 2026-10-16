#!/usr/bin/env python3
"""Genera el script de workflow de un paso del flujo barato (versión 2) con los datos ya dentro.

Cada agente recibe en su encargo todo lo que necesita —las fuentes, el dossier, el plan, la hoja— y
no tiene que abrir ningún fichero. Así no hay nada que explorar: en el piloto, un verificador que
tenía que leer un fichero hizo dieciséis llamadas a herramientas y se llevó el 65 % del coste.

uso: python scripts/corpus/workflow_v2.py <paso> <id> [<id>...]
     paso: dossier | texto | items | frases | ciegas | verificar
escribe <directorio de trabajo>/wf-<paso>.js, que se lanza con Workflow({scriptPath})
"""

from __future__ import annotations

import json
import os
import sys
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
TRABAJO = RAIZ / os.environ.get("LECTIO_PILOTO", "build/corpus/piloto2")

TEMAS = {
    "div-017": ("Las plantas CAM", "¿cómo consiguen los cactus y otras plantas de zonas secas hacer la fotosíntesis sin morir de sed?"),
    "div-018": ("El efecto Leidenfrost", "¿por qué una gota de agua dura más sobre una sartén muy caliente que sobre una templada?"),
}

NO_HERRAMIENTAS = ("No uses ninguna herramienta: no hace falta leer, buscar ni abrir nada, todo lo que necesitas está en este "
                   "mensaje. Devuelve la salida estructurada de una vez; lo que se puede contar lo comprueba un script después.")

META_TRAMPA = ("texto, relato, pasaje, fragmento, ninguna, ninguno, tres, anteriores, decía, hablaba, aparecía, contaba, "
               "mencionaba, nada, sobre, respecto, explicaba, afirmaba, indicaba, momento, absoluto")

# ------------------------------------------------------------------ esquemas

S_HECHO = {"type": "object", "properties": {
    "id": {"type": "string"}, "hecho": {"type": "string"},
    "cita_es": {"type": ["string", "null"]}, "cita_en": {"type": ["string", "null"]},
    "coinciden": {"type": "boolean"}, "discutido": {"type": "boolean"},
    "tipo": {"type": "string", "enum": ["cifra", "fecha", "nombre", "causa", "mecanismo", "comparacion", "definicion", "ejemplo"]}},
    "required": ["id", "hecho", "cita_es", "cita_en", "coinciden", "discutido", "tipo"]}
S_DOSSIER = {"type": "object", "properties": {
    "hechos": {"type": "array", "items": S_HECHO},
    "guion": {"type": "array", "items": {"type": "object", "properties": {
        "paso": {"type": "string"}, "hechos": {"type": "array", "items": {"type": "string"}}}, "required": ["paso", "hechos"]}},
    "tangenciales": {"type": "array", "items": {"type": "string"}}},
    "required": ["hechos", "guion", "tangenciales"]}
S_TEXTO = {"type": "object", "properties": {
    "title": {"type": "string"}, "resumen": {"type": "string"},
    "parrafos": {"type": "array", "items": {"type": "object", "properties": {"frases": {"type": "array", "items": {
        "type": "object", "properties": {"texto": {"type": "string"}, "hechos": {"type": "array", "items": {"type": "string"}}},
        "required": ["texto", "hechos"]}}}, "required": ["frases"]}}},
    "required": ["title", "resumen", "parrafos"]}
S_ITEM = {"type": "object", "properties": {
    "type": {"type": "string", "enum": ["LITERAL", "MAIN_IDEA", "INFERENCE", "CAUSAL", "DETAIL", "RETENTION"]},
    "trap": {"type": "boolean"}, "stem": {"type": "string"}, "options": {"type": "array", "items": {"type": "string"}},
    "correctIndex": {"type": "integer"}, "frase": {"type": ["integer", "null"]},
    "hechos": {"type": "array", "items": {"type": "string"}}, "notes": {"type": "string"}},
    "required": ["type", "trap", "stem", "options", "correctIndex", "frase", "hechos", "notes"]}
S_ITEMS = {"type": "object", "properties": {"conjuntos": {"type": "array", "items": {"type": "object", "properties": {
    "variant": {"type": "string", "enum": ["A", "B"]}, "items": {"type": "array", "items": S_ITEM}},
    "required": ["variant", "items"]}}}, "required": ["conjuntos"]}
S_PARCHE = {"type": "object", "properties": {
    "objetivo": {"type": "string", "enum": ["frase", "item"]}, "frase": {"type": ["integer", "null"]},
    "item": {"type": ["string", "null"]},
    "campo": {"type": "string", "enum": ["texto", "hechos", "stem", "option", "correctIndex", "frase", "notes"]},
    "opcion": {"type": ["integer", "null"]}, "nuevo": {"type": "string"}, "motivo": {"type": "string"}},
    "required": ["objetivo", "frase", "item", "campo", "opcion", "nuevo", "motivo"]}
S_PARCHES = {"type": "object", "properties": {
    "parches": {"type": "array", "items": S_PARCHE},
    "dudas": {"type": "array", "items": {"type": "object", "properties": {
        "donde": {"type": "string"}, "afirmacion": {"type": "string"}, "por_que": {"type": "string"}},
        "required": ["donde", "afirmacion", "por_que"]}},
    "pendientes": {"type": "array", "items": {"type": "string"}}},
    "required": ["parches", "dudas", "pendientes"]}
S_CIEGAS = {"type": "object", "properties": {
    "respuestas": {"type": "array", "items": {"type": "object", "properties": {
        "item": {"type": "string"}, "eleccion": {"type": "integer"},
        "confianza": {"type": "string", "enum": ["alta", "media", "baja"]},
        "causa": {"type": "string", "enum": ["CONOCIMIENTO", "FORMA", "PISTA", "LOGICA", "AZAR"]},
        "motivo": {"type": "string"}}, "required": ["item", "eleccion", "confianza", "causa", "motivo"]}}},
    "required": ["respuestas"]}

# ------------------------------------------------------------------ encargos


def leer(nombre: str):
    return json.loads((TRABAJO / nombre).read_text(encoding="utf-8"))


def p_dossier(i: str) -> str:
    titulo, pregunta = TEMAS[i]
    f = leer(f"{i}.fuentes.json")["ediciones"]
    return f"""Prepara el material para un texto de divulgación de 600–700 palabras sobre «{titulo}», que responda a: {pregunta} Público: un universitario medio que no es especialista. {NO_HERRAMIENTAS}

1. HECHOS: entre 45 y 65 hechos atómicos, uno por idea (una cifra con lo que mide, un paso de un mecanismo, una causa con su efecto, una comparación, un ejemplo concreto, una fecha con su suceso, una definición). Prioriza los mecanismos y las causas. Ignora fórmulas, listas largas de especies o nombres y detalles de laboratorio. Nada de biografía. Para cada hecho:
- id: H1, H2…
- hecho: una frase en español, precisa, sin exagerar ni generalizar más que la fuente.
- cita_es / cita_en: un fragmento COPIADO LITERALMENTE de esa edición (20–300 caracteres, carácter a carácter), o null si esa edición no lo dice. Una cita que no sea copia exacta se descarta con un script. Busca la cita en LAS DOS ediciones siempre que exista.
- coinciden: true solo si hay cita en las dos y dicen lo mismo, con las mismas cifras.
- discutido: true si alguna edición lo da como hipótesis o estimación discutida, o si discrepan.
- tipo: cifra, fecha, nombre, causa, mecanismo, comparacion, definicion o ejemplo.
2. GUION: la explicación que tiene que seguir el texto, en 5 o 6 pasos encadenados (del dato de entrada a las consecuencias), cada paso con una frase que diga qué explica y los ids de los hechos que usa. Cada paso se apoya en el anterior y el conjunto responde a la pregunta. Usa hechos que estén en las dos ediciones siempre que puedas.
3. TANGENCIALES: los ids de los hechos ciertos que no sirven a esa explicación (curiosidades, nombres sueltos, fenómenos vecinos).

=== EDICIÓN ESPAÑOLA: «{f['es']['title']}» ===
{f['es']['text']}

=== EDICIÓN INGLESA: «{f['en']['title']}» ===
{f['en']['text']}"""


def p_texto(i: str) -> str:
    titulo, pregunta = TEMAS[i]
    d = leer(f"{i}.dossier.json")
    hechos = "\n".join(f"{h['id']}{' [pregunta]' if h['apto_item'] else ''}{' [tangencial]' if h['id'] in d.get('tangenciales', []) else ''}: {h['hecho']}"
                       for h in d["hechos"])
    guion = "\n".join(f"{n}. {g['paso']} ({', '.join(g['hechos'])})" for n, g in enumerate(d.get("guion", []), start=1))
    return f"""Escribe un texto de divulgación en español sobre «{titulo}», que responda a: {pregunta} Público: un universitario medio no especialista, que al acabar tiene que haberlo entendido. Las preguntas sobre el texto las escribirá otro después. {NO_HERRAMIENTAS}

Tienes un GUION y unos HECHOS numerados, sacados de dos ediciones de Wikipedia. Los hechos son lo ÚNICO que puedes afirmar.

- Sigue el guion paso a paso: un párrafo por paso (dos si hace falta). Que se lea como una explicación trabada, en la que cada frase se apoya en la anterior, y no como una lista de datos. Los hechos marcados [tangencial] úsalos solo si hacen falta para que la explicación se entienda o para llegar a la longitud, nunca como una curiosidad suelta.
- 620–670 palabras, 34–40 frases de 14–20 palabras. Cada frase es una oración completa que acaba en punto, «?» o «!», sin ningún otro punto dentro: nada de abreviaturas con punto ni decimales (los números, en letra; los años, en cifras).
- Cada frase lleva en "hechos" los identificadores que respaldan lo que dice. No afirmes nada que no esté en ellos: ni una cifra, ni una causa, ni una generalización más amplia que el hecho. Un conector causal («así», «por eso», «gracias a», «debido a») solo si los hechos dan esa relación. Como mucho cinco frases sin hechos, y solo si enlazan o explican sin añadir datos.
- Al menos 16 frases, repartidas por todo el texto y 4 de ellas entre las doce primeras, se apoyan en hechos marcados [pregunta]: son los únicos que luego pueden preguntarse.
- Prosa continua, sin listas, títulos, fórmulas ni subíndices; tipografía española («», —). No menciones Wikipedia. Varía los comienzos de frase. Cierra con una frase que remate la respuesta a la pregunta.
- "resumen": 2–3 frases de qué trata. "title": un título breve y claro.

GUION
{guion}

HECHOS
{hechos}"""


def p_items(i: str) -> str:
    plan = leer(f"{i}.plan.json")
    texto = "\n".join(plan["texto_numerado"])
    huecos = "\n".join(
        f"- {h['variant']} · {h['type']} · frase {h['frase']} · hechos {', '.join(x['id'] for x in h['hechos'])}"
        + (f" · palabras prohibidas en la correcta: {', '.join(h['palabras_prohibidas_en_la_correcta'])}" if h.get("palabras_prohibidas_en_la_correcta") else "")
        for h in plan["huecos"])
    return f"""Escribe las preguntas de comprensión de un texto de divulgación ya escrito: dos conjuntos, A y B, de siete ítems cada uno. {NO_HERRAMIENTAS}

Cada conjunto, en este orden: sus cinco HUECOS (ya decididos por un script: tipo, frase de evidencia y hechos; no los cambies y copia los hechos en "hechos"), después un MAIN_IDEA y al final la trampa. Cuatro opciones por ítem.

TIPOS
- LITERAL: lo que dice la frase, con otras palabras. DETAIL: un dato concreto de la frase. CAUSAL: el porqué o el efecto que da la frase. RETENTION: un dato de la frase, preguntado como algo que se leyó al principio; su correcta no lleva ninguna palabra prohibida.
- INFERENCE: algo que se deduce combinando la frase con otra parte del texto y que el texto no dice. Tiene que hacer falta el texto para acertarla: si el enunciado ya da la respuesta o basta la lógica, no vale.
- MAIN_IDEA (frase null, hechos vacío): el de A, la idea que recorre todo el texto; el de B, otra cosa (qué papel cumple un párrafo, o qué relación hay entre dos partes), con un enunciado que no diga cuál es esa relación.
- TRAMPA (trap true, frase null, hechos vacío, type el que tendría si puntuara): pregunta por algo que el lector esperaría y el texto NO menciona. Su correcta usa solo estas palabras de contenido: {META_TRAMPA} (más palabras funcionales). Las cuatro opciones empiezan por «Que» y llevan «no». Los tres cebos tratan del mismo asunto, son verosímiles, no usan palabras de seis o más letras del texto y AFIRMAN algo concreto: nunca «no hay datos», «no se sabe» ni nada que también sea cierto si el texto calla. Molde distinto en A y B.

EN TODOS
- La correcta de LITERAL, DETAIL, RETENTION y CAUSAL comparte al menos una palabra de cinco o más letras con su frase, pero no copia más de 30 caracteres seguidos del texto (40 en LITERAL, DETAIL y RETENTION).
- Las cuatro opciones miden casi lo mismo: la correcta nunca es la única más larga ni la única más corta por 4 o más caracteres. Cuenta los caracteres.
- Las opciones responden a la pregunta con naturalidad y son gramaticales. Solo empiezan por «Que» si la pregunta es «¿Qué dice/decía el texto…?» o la trampa.
- Cebos del mismo tipo que la correcta, verosímiles y FALSOS: que el texto los contradiga o que sean falsos en el mundo. Nunca algo cierto que el texto no diga. Sin «nunca», «siempre», «cualquier», «todo». Sin «ninguna/todas las anteriores» salvo en la trampa.
- Sin fugas: ningún enunciado contiene la correcta ni da la respuesta de otro ítem, tampoco del otro conjunto; dos correctas no comparten tres palabras de contenido; los enunciados de A y B no son la misma plantilla.
- La correcta en posiciones repartidas: ninguna más de dos veces por conjunto.
- Filtro 1: que no se acierte con cultura general. Pregunta por lo concreto del texto.
- "notes": de dónde sale la correcta y por qué cada cebo es falso, en una o dos frases.

HUECOS
{huecos}

TEXTO NUMERADO
{texto}"""


def p_frases(i: str) -> str:
    d = leer(f"{i}.frases.json")
    cuerpo = []
    for f in d["frases"]:
        citas = " | ".join(f"{h['id']}: " + " / ".join(f"[{l}] {c}" for l, c in h["citas"].items()) for h in f["hechos"]) or "(sin hechos)"
        cuerpo.append(f"[{f['n']}] {f['texto']}\n     CITAS: {citas}")
    marcas = "\n".join(f"- frase {m['frase']}: {m['motivo']}" for m in d["marcas"]) or "(ninguna)"
    return f"""Comprueba, frase a frase, que un texto de divulgación dice lo que dicen sus fuentes: ni más ni menos. {NO_HERRAMIENTAS}

Cada frase trae debajo las citas LITERALES de Wikipedia (edición española [es] e inglesa [en]) de los hechos que la respaldan.

Una frase está MAL si: cambia una cifra, una fecha o un nombre; afirma una causa o una consecuencia que las citas no dan (un «así», «por eso» o «gracias a» que inventa la relación); generaliza más que la cita («todas», «siempre», «muchas» donde la cita dice «algunas»); mezcla dos hechos en una relación que ninguna cita establece; o, si no tiene hechos, afirma algo nuevo en vez de solo enlazar.

Una frase que dice lo mismo que sus citas está BIEN, aunque el dato sea secundario: no la toques.

Para cada frase MAL, un parche {{objetivo "frase", frase N, campo "texto", nuevo: la frase corregida entera, motivo}}: corrige lo mínimo, quita lo que sobra y conserva todo lo demás. Nunca vacíes una frase: no sustituyas un dato por una generalidad sin contenido («tiene características complejas», «vamos a entender…»). Nunca añadas nada que no esté en las citas. Números en letra, años en cifras, sin abreviaturas con punto. Si una frase sin hechos afirma algo que sí dice una cita de otra frase, puedes darle ese hecho con un segundo parche {{objetivo "frase", frase N, campo "hechos", nuevo: "H3, H7"}} en vez de reescribirla. Los campos que no apliquen, null.

Mira con especial cuidado las MARCADAS: un script las señala porque ahí es donde el piloto tuvo errores.

"dudas": solo si una CITA te parece falsa en el mundo real (un error de Wikipedia), como mucho tres. "pendientes": lo que no se arregla con un parche.

MARCADAS
{marcas}

TEXTO CON SUS CITAS
{chr(10).join(cuerpo)}"""


def p_ciegas(i: str) -> str:
    hoja = (TRABAJO / f"{i}.hoja.txt").read_text(encoding="utf-8")
    return f"""Eres un revisor independiente de preguntas de comprensión lectora. Responde A CIEGAS esta hoja de 14 preguntas de opción múltiple sobre un texto de divulgación que NO vas a ver. {NO_HERRAMIENTAS}

Para cada pregunta: la opción que eliges (1–4, la numeración de la hoja), tu confianza y una frase de por qué. Clasifica la causa de tu elección: CONOCIMIENTO = ya sabías el dato o el tema; FORMA = la opción destaca por su redacción, longitud o simetría, o las otras son absurdas; PISTA = otra pregunta de la hoja te da la respuesta o te descarta opciones; LOGICA = se deduce del propio enunciado; AZAR. Sé severo y honesto: no intentes acertar a toda costa; lo que interesa es qué ítems se aciertan sin leer y por qué. En "item" copia el identificador tal como aparece en la hoja.

{hoja}"""


def p_verificar(i: str) -> str:
    r = leer(f"{i}.revision.json")
    texto = "\n".join(f"[{f['n']}] {f['texto']}" for f in r["frases"])
    hechos = "\n".join(f"{k}: {v['hecho']}" for k, v in r["hechos_citados"].items())
    items = []
    for c in r["conjuntos"]:
        for n, it in enumerate(c["items"], start=1):
            ops = "\n".join(f"     {k}{' ✔' if k == it['correctIndex'] else ''}) {o}" for k, o in enumerate(it["options"]))
            items.append(f"{c['variant']}-{n} · {it['type']}{' · TRAMPA' if it.get('trap') else ''} · frase {it.get('frase')} · hechos {', '.join(it.get('hechos', []))}\n   {it['stem']}\n{ops}")
    ciegas = r.get("lectura_a_ciegas") or {}
    ciegas_txt = "\n".join(f"- {x['item']} ({x['causa']}): {x['motivo']}" for x in ciegas.get("por_forma_pista_o_logica", [])) or "(ninguno)"
    problemas = "\n".join(f"- {x}" for x in r["problemas_mecanicos"]) or "(ninguno)"
    return f"""Eres el verificador de las 14 preguntas de comprensión de un texto de divulgación. El texto ya está comprobado frase a frase contra sus fuentes: tu trabajo son las preguntas. {NO_HERRAMIENTAS}

Devuelve PARCHES, uno por campo cambiado: {{objetivo "item", item "A-3", campo "stem" | "option" (con "opcion" 0–3) | "correctIndex" | "notes", nuevo: el valor nuevo entero, motivo}}. Los campos que no apliquen, null. No cambies la frase ni los hechos de un ítem.

QUÉ ARREGLAR
1. Lo que un lector acertó SIN LEER por forma, pista o lógica (abajo): reescribe el ítem para que haga falta el texto. Lo acertado por conocimiento no se toca: lo decide la persona que revisa.
2. Los problemas mecánicos (abajo), todos. Longitudes: que las cuatro opciones midan casi lo mismo (la correcta nunca la única más larga ni la única más corta por 4 o más caracteres); cuenta los caracteres de lo que escribas.
3. Sentido: la correcta sale de su frase; ningún cebo es defendible con el texto delante ni es verdadero en el mundo; una INFERENCE necesita el texto y no se acierta por el enunciado; ningún enunciado contiene la correcta ni da la de otro ítem; en la trampa, ningún cebo es cierto también si el texto calla («no hay datos», «no se sabe») y los cebos afirman algo concreto sobre el mismo asunto.
4. Forma: opciones gramaticales, que respondan a la pregunta con naturalidad; «Que…» solo en «¿Qué dice/decía el texto…?» y en las trampas.

No rompas: la correcta de LITERAL, DETAIL, RETENTION y CAUSAL comparte una palabra de cinco o más letras con su frase; ninguna correcta copia más de 30 caracteres seguidos del texto (40 en LITERAL, DETAIL y RETENTION); la correcta de una trampa usa solo palabras meta ({META_TRAMPA}) y sus cebos no usan palabras de seis o más letras del texto.

"pendientes": lo que no se arregla con parches.

ACERTADOS SIN LEER POR FORMA, PISTA O LÓGICA
{ciegas_txt}

PROBLEMAS MECÁNICOS (script y validador real)
{problemas}

TEXTO NUMERADO
{texto}

HECHOS
{hechos}

PREGUNTAS (✔ = correcta)
{chr(10).join(items)}"""


def p_arreglo(i: str) -> str:
    """La vuelta final y estrecha: solo los ítems con problemas, con las longitudes ya contadas."""
    r = leer(f"{i}.revision.json")
    extra = [x for x in (TRABAJO / f"{i}.observaciones.txt").read_text(encoding="utf-8").splitlines() if x.strip()] \
        if (TRABAJO / f"{i}.observaciones.txt").exists() else []
    afectados = set()
    for pr in r["problemas_mecanicos"] + extra:
        for m in __import__("re").finditer(r"\b([AB]-\d)\b", pr):
            afectados.add(m.group(1))
        if "CONJUNTO" in pr:
            afectados.update(f"{pr.split()[1].rstrip(':')}-{n}" for n in range(1, 8))
    texto = "\n".join(f"[{f['n']}] {f['texto']}" for f in r["frases"])
    items = []
    for c in r["conjuntos"]:
        for n, it in enumerate(c["items"], start=1):
            if f"{c['variant']}-{n}" in afectados:
                ops = "\n".join(f"     {k}{' ✔' if k == it['correctIndex'] else ''}) [{len(o)} car.] {o}" for k, o in enumerate(it["options"]))
                items.append(f"{c['variant']}-{n} · {it['type']}{' · TRAMPA' if it.get('trap') else ''} · frase {it.get('frase')}\n   {it['stem']}\n{ops}")
    problemas = "\n".join(f"- {x}" for x in r["problemas_mecanicos"] + extra)
    return f"""Última vuelta de arreglo de unas preguntas de comprensión: arregla SOLO estos problemas, sin tocar nada más. {NO_HERRAMIENTAS}

Devuelve PARCHES, uno por campo: {{objetivo "item", item "A-3", campo "stem" | "option" (con "opcion" 0–3) | "correctIndex", nuevo, motivo}}; los campos que no apliquen, null.

- Longitudes: las cuatro opciones de un ítem tienen que medir casi lo mismo; la correcta nunca es la única más larga ni la única más corta por 4 o más caracteres. Al lado de cada opción va su longitud: cuenta la de lo que escribas.
- «vuelve a salir al final del texto» (RETENTION): cambia en la correcta esa palabra por otra que no esté en las últimas frases del texto.
- ECHO: reescribe la respuesta o el enunciado señalado para que no repita cinco palabras seguidas ni la misma idea con las mismas palabras que el otro ítem.
- Posición de la correcta repetida: mueve la correcta de uno de esos ítems a otra posición (cambia el orden de las opciones con parches de "option" y ajusta "correctIndex").
- Lo demás, como diga el problema. No rompas: la correcta de LITERAL, DETAIL, RETENTION y CAUSAL comparte una palabra de cinco o más letras con su frase y no copia más de 40 caracteres seguidos del texto; los cebos son falsos y del mismo tipo que la correcta.

PROBLEMAS
{problemas}

ÍTEMS AFECTADOS (✔ = correcta)
{chr(10).join(items)}

TEXTO NUMERADO
{texto}"""


PASOS = {
    "arreglo": (p_arreglo, S_PARCHES, "parches", "sonnet", "medium"),
    #          encargo       esquema     clave        modelo    esfuerzo
    "dossier": (p_dossier, S_DOSSIER, "extraido", "haiku", None),
    "texto": (p_texto, S_TEXTO, "texto", "sonnet", "medium"),
    "items": (p_items, S_ITEMS, "items", "sonnet", "medium"),
    "frases": (p_frases, S_PARCHES, "parches", "haiku", None),
    "ciegas": (p_ciegas, S_CIEGAS, "respuestas", "haiku", None),
    "verificar": (p_verificar, S_PARCHES, "parches", "sonnet", "high"),
}


def main() -> int:
    sys.stdout.reconfigure(encoding="utf-8")
    paso, ids = sys.argv[1], sys.argv[2:]
    encargo, esquema, clave, modelo, esfuerzo = PASOS[paso]
    datos = [{"id": i, "prompt": encargo(i)} for i in ids]
    opciones = {"schema": esquema, "model": modelo, "agentType": "Explore"}
    if esfuerzo:
        opciones["effort"] = esfuerzo
    js = f"""export const meta = {{
  name: 'corpus-v2-{paso}',
  description: 'Flujo barato v2, paso «{paso}»: un agente por texto, con los datos en el encargo y sin herramientas',
  phases: [{{ title: '{paso}' }}],
}}

const DATOS = {json.dumps(datos, ensure_ascii=False)}
const OPCIONES = {json.dumps(opciones, ensure_ascii=False)}

phase('{paso}')
const res = await parallel(DATOS.map((d) => () => agent(d.prompt, {{ ...OPCIONES, label: '{paso} ' + d.id, phase: '{paso}' }})))
return DATOS.map((d, i) => ({{ id: d.id, {clave}: res[i] }}))
"""
    salida = TRABAJO / f"wf-{paso}.js"
    salida.write_text(js, encoding="utf-8", newline="\n")
    print(f"{salida} · {len(js):,} caracteres · " + ", ".join(f"{d['id']}: {len(d['prompt']):,} car. de encargo" for d in datos))
    return 0


if __name__ == "__main__":
    sys.exit(main())
