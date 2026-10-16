"""Prueba un modelo de Ollama con el prompt de trozo de la fase 9 sobre tres textos del corpus.

Uso: scripts/timing/.venv/Scripts/python scripts/ollama/probar_modelos.py "qwen3.5:9b,gemma4:latest"
(o cualquier Python 3). Necesita Ollama escuchando en 127.0.0.1:11434 con esos modelos descargados.
Imprime, por texto y modelo, el tiempo, los tokens, el resumen, las preguntas con la correcta marcada
y si la cita es literal. Es la prueba con la que se eligió qwen3.5:9b el 30-09-2026 (los resultados de
aquel día, en los .txt de esta carpeta). El prompt de la app vive en qgen/remote Prompts.kt: si se
cambia allí, esta prueba ya no lo reproduce exactamente.
"""
import json
import os
import sys
import time
import urllib.request
import unicodedata

sys.stdout.reconfigure(encoding="utf-8")

REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
MODELS = sys.argv[1].split(",") if len(sys.argv) > 1 else ["qwen3.5:9b"]
TEXTS = ["div-001", "nar-001", "ens-001"]

SYSTEM = """Eres un profesor que escribe preguntas de comprensión lectora en español para un lector adulto.
Recibes un FRAGMENTO de un libro y, a veces, un RESUMEN de lo que venía antes.
Devuelves un resumen breve del fragmento y preguntas de opción múltiple sobre él.

Reglas de las preguntas:
- Pregunta por ideas, no por datos sueltos: la idea principal, lo que se deduce, por qué ocurre algo, qué consecuencia tiene, qué pretende un personaje o el autor. Nada de fechas, cifras, nombres propios o palabras concretas que se respondan de memoria sin haber entendido.
- Tiene que hacer falta haber leído el fragmento: nada que se sepa por cultura general.
- Cuatro opciones, una sola correcta, las cuatro de longitud y estilo parecidos. Las incorrectas son errores que cometería alguien que leyó por encima: confunden causa y efecto, exageran, atribuyen algo a quien no es o mezclan ideas del texto. Nada absurdo, mágico, ridículo ni ajeno al texto. Nada de "todas las anteriores" ni "ninguna de las anteriores".
- El enunciado no puede contener la respuesta.
- "cita" es UNA sola frase del FRAGMENTO copiada carácter por carácter, sin cambiar nada, sin puntos suspensivos y sin juntar trozos de frases distintas, que justifica la respuesta correcta.
- El resumen tiene como mucho 80 palabras y dice lo esencial del fragmento, para poder preguntar después por el capítulo entero sin volver a leerlo."""

SCHEMA = {
    "type": "object",
    "properties": {
        "resumen": {"type": "string"},
        "preguntas": {
            "type": "array",
            "minItems": 1,
            "maxItems": 2,
            "items": {
                "type": "object",
                "properties": {
                    "tipo": {"type": "string", "enum": ["IDEA_PRINCIPAL", "INFERENCIA", "CAUSA"]},
                    "enunciado": {"type": "string"},
                    "opciones": {"type": "array", "items": {"type": "string"}, "minItems": 4, "maxItems": 4},
                    "correcta": {"type": "integer", "minimum": 0, "maximum": 3},
                    "cita": {"type": "string"},
                },
                "required": ["tipo", "enunciado", "opciones", "correcta", "cita"],
            },
        },
    },
    "required": ["resumen", "preguntas"],
}


def chat(model, user, think=False):
    body = {
        "model": model,
        "stream": False,
        "format": SCHEMA,
        "options": {"num_ctx": 4096, "temperature": 0.3},
        "messages": [{"role": "system", "content": SYSTEM}, {"role": "user", "content": user}],
        "keep_alive": "10m",
    }
    if think is not None:
        body["think"] = think
    req = urllib.request.Request(
        "http://127.0.0.1:11434/api/chat",
        data=json.dumps(body).encode("utf-8"),
        headers={"Content-Type": "application/json"},
    )
    t0 = time.perf_counter()
    with urllib.request.urlopen(req, timeout=600) as r:
        out = json.loads(r.read().decode("utf-8"))
    return out, time.perf_counter() - t0


def norm(s):
    return " ".join(unicodedata.normalize("NFC", s).split())


for model in MODELS:
    print("=" * 30, model)
    for tid in TEXTS:
        d = json.load(open(os.path.join(REPO, "docs", "corpus", "borradores", f"{tid}.json"), encoding="utf-8"))
        text = d["text"]
        user = f"RESUMEN DE LO ANTERIOR:\n(ninguno: es el principio)\n\nFRAGMENTO:\n{text}"
        try:
            out, secs = chat(model, user)
        except Exception as e:  # noqa: BLE001
            try:
                out, secs = chat(model, user, think=None)
            except Exception as e2:  # noqa: BLE001
                print(tid, "ERROR", e, e2)
                continue
        msg = out["message"]["content"]
        pe, ev = out.get("prompt_eval_count"), out.get("eval_count")
        print(f"--- {tid}: {secs:.1f} s, prompt {pe} tok, salida {ev} tok, load {out.get('load_duration', 0)/1e9:.1f} s")
        try:
            data = json.loads(msg)
        except json.JSONDecodeError:
            print("JSON INVÁLIDO:", msg[:400])
            continue
        print("RESUMEN:", data["resumen"], f"({len(data['resumen'].split())} palabras)")
        for q in data["preguntas"]:
            found = q["cita"] in text
            found_norm = norm(q["cita"]) in norm(text)
            print(f"  [{q['tipo']}] {q['enunciado']}")
            for i, o in enumerate(q["opciones"]):
                print(f"     {'*' if i == q['correcta'] else ' '} {'ABCD'[i]}) {o}")
            print(f"     cita literal: {found} (normalizada: {found_norm}) «{q['cita'][:120]}»")
