"""Prueba la verificación de la clave y el prompt de capítulo de la fase 9 con un modelo de Ollama.

Uso: python scripts/ollama/probar_verificacion.py qwen3.5:9b. Al importar probar_modelos.py repite
primero su prueba; después verifica la clave de cada pregunta (una segunda llamada que responde a
ciegas con las opciones barajadas) y genera un capítulo a partir de los tres resúmenes.
"""
import json
import os
import random
import sys
import time
import urllib.request

sys.stdout.reconfigure(encoding="utf-8")
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import probar_modelos as s  # noqa: E402  (al importarse, repite la prueba de probar_modelos.py)

MODEL = sys.argv[1] if len(sys.argv) > 1 else "qwen3.5:9b"

VERIFY_SYSTEM = """Eres un lector atento. Recibes un FRAGMENTO y una pregunta de opción múltiple sobre él.
Responde con el índice (0 a 3) de la opción que el FRAGMENTO respalda. Si ninguna o más de una lo están, responde -1."""
VERIFY_SCHEMA = {"type": "object", "properties": {"respuesta": {"type": "integer", "minimum": -1, "maximum": 3}}, "required": ["respuesta"]}

CHAPTER_SYSTEM = """Eres un profesor que escribe preguntas de comprensión lectora en español para un lector adulto.
Recibes los RESÚMENES, en orden, de las partes de un capítulo de un libro (no el texto).
Devuelves un resumen del capítulo entero y preguntas de opción múltiple sobre el capítulo en su conjunto: su idea principal, cómo se relacionan sus partes, qué cambia del principio al final, por qué ocurre algo. Nada de fechas, cifras, nombres propios o detalles que solo estén en una parte.
Cuatro opciones de longitud y estilo parecidos, una sola correcta; las incorrectas son errores de quien leyó por encima (confunden causa y efecto, exageran, mezclan partes), nunca absurdas. El resumen tiene como mucho 120 palabras."""
CHAPTER_SCHEMA = {
    "type": "object",
    "properties": {
        "resumen": {"type": "string"},
        "preguntas": {"type": "array", "minItems": 1, "maxItems": 2, "items": {
            "type": "object",
            "properties": {
                "tipo": {"type": "string", "enum": ["IDEA_PRINCIPAL", "INFERENCIA", "CAUSA"]},
                "enunciado": {"type": "string"},
                "opciones": {"type": "array", "items": {"type": "string"}, "minItems": 4, "maxItems": 4},
                "correcta": {"type": "integer", "minimum": 0, "maximum": 3},
            },
            "required": ["tipo", "enunciado", "opciones", "correcta"]}},
    },
    "required": ["resumen", "preguntas"],
}


def call(system, schema, user):
    body = {"model": MODEL, "stream": False, "think": False, "format": schema,
            "options": {"num_ctx": 4096, "temperature": 0.0}, "keep_alive": "10m",
            "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}]}
    req = urllib.request.Request("http://127.0.0.1:11434/api/chat", data=json.dumps(body).encode(),
                                 headers={"Content-Type": "application/json"})
    t0 = time.perf_counter()
    with urllib.request.urlopen(req, timeout=600) as r:
        out = json.loads(r.read().decode())
    return json.loads(out["message"]["content"]), time.perf_counter() - t0, out.get("prompt_eval_count"), out.get("eval_count")


summaries = []
rng = random.Random(7)
ok = bad = 0
for tid in s.TEXTS:
    d = json.load(open(os.path.join(s.REPO, "docs", "corpus", "borradores", f"{tid}.json"), encoding="utf-8"))
    gen, secs, *_ = call(s.SYSTEM, s.SCHEMA, f"RESUMEN DE LO ANTERIOR:\n(ninguno)\n\nFRAGMENTO:\n{d['text']}")
    summaries.append(gen["resumen"])
    for q in gen["preguntas"]:
        order = list(range(4))
        rng.shuffle(order)
        shown = [q["opciones"][i] for i in order]
        expected = order.index(q["correcta"])
        opts = "\n".join(f"{i}) {o}" for i, o in enumerate(shown))
        v, vs, pe, ev = call(VERIFY_SYSTEM, VERIFY_SCHEMA, f"FRAGMENTO:\n{d['text']}\n\nPREGUNTA: {q['enunciado']}\n{opts}")
        hit = v["respuesta"] == expected
        ok += hit
        bad += not hit
        print(f"{tid} verificación {vs:.1f} s (entrada {pe}, salida {ev}): {'coincide' if hit else 'NO coincide'} ({v['respuesta']} vs {expected}) · {q['enunciado'][:70]}")
print(f"clave confirmada {ok}/{ok + bad}")

user = "RESÚMENES DEL CAPÍTULO, EN ORDEN:\n" + "\n\n".join(f"Parte {i + 1}: {x}" for i, x in enumerate(summaries))
cap, secs, pe, ev = call(CHAPTER_SYSTEM, CHAPTER_SCHEMA, user)
print(f"\nCAPÍTULO: {secs:.1f} s (entrada {pe}, salida {ev})\nRESUMEN: {cap['resumen']}")
for q in cap["preguntas"]:
    print(f"  [{q['tipo']}] {q['enunciado']}")
    for i, o in enumerate(q["opciones"]):
        print(f"     {'*' if i == q['correcta'] else ' '} {'ABCD'[i]}) {o}")
