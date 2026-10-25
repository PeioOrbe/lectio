#!/usr/bin/env python3
"""Cuánto gastó cada agente de un workflow: turnos y tokens, leídos de sus transcripciones.

Es la medida con la que se compara una forma de escribir el corpus con otra
(docs/corpus/encargo-redaccion.md). Suma, por agente, lo que la API anota en cada turno:
entrada sin caché, escritura de caché, lectura de caché y salida.

uso: python scripts/corpus/medir_tokens.py <directorio del workflow> [<otro>...]
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

CAMPOS = ["input_tokens", "cache_creation_input_tokens", "cache_read_input_tokens", "output_tokens"]


def medir(directorio: Path) -> list[dict]:
    filas = []
    for transcripcion in sorted(directorio.glob("agent-*.jsonl")):
        meta_path = transcripcion.with_suffix("").with_suffix(".meta.json")
        meta = json.loads(meta_path.read_text(encoding="utf-8")) if meta_path.exists() else {}
        fila = {"agente": meta.get("description", transcripcion.stem), "turnos": 0, "herramientas": 0}
        fila.update({c: 0 for c in CAMPOS})
        vistos: set[str] = set()
        for linea in transcripcion.read_text(encoding="utf-8").splitlines():
            d = json.loads(linea)
            mensaje = d.get("message") or {}
            uso = mensaje.get("usage")
            # el registro repite el uso en cada bloque de un mismo mensaje: se cuenta una vez por mensaje
            if uso and (mensaje.get("id") or d.get("uuid")) not in vistos:
                vistos.add(mensaje.get("id") or d.get("uuid"))
                fila["turnos"] += 1
                for c in CAMPOS:
                    fila[c] += uso.get(c) or 0
            contenido = mensaje.get("content")
            if isinstance(contenido, list) and d.get("type") == "assistant":
                fila["herramientas"] += sum(1 for b in contenido if isinstance(b, dict) and b.get("type") == "tool_use")
        filas.append(fila)
    return filas


def main() -> int:
    sys.stdout.reconfigure(encoding="utf-8")
    total = {c: 0 for c in CAMPOS + ["turnos", "herramientas"]}
    for arg in sys.argv[1:]:
        filas = medir(Path(arg))
        print(f"\n{arg}")
        print(f"  {'agente':<34} {'turnos':>6} {'herr.':>6} {'entrada':>9} {'caché escr.':>12} {'caché leída':>12} {'salida':>9}")
        for f in filas:
            print(
                f"  {f['agente'][:34]:<34} {f['turnos']:>6} {f['herramientas']:>6} {f['input_tokens']:>9,} "
                f"{f['cache_creation_input_tokens']:>12,} {f['cache_read_input_tokens']:>12,} {f['output_tokens']:>9,}"
            )
            for c in total:
                total[c] += f[c]
    sin_lectura = total["input_tokens"] + total["cache_creation_input_tokens"] + total["output_tokens"]
    print(
        f"\nTOTAL · turnos {total['turnos']:,} · herramientas {total['herramientas']:,} · entrada {total['input_tokens']:,} · "
        f"caché escrita {total['cache_creation_input_tokens']:,} · caché leída {total['cache_read_input_tokens']:,} · "
        f"salida {total['output_tokens']:,}"
    )
    print(f"      sin contar la caché leída: {sin_lectura:,} · contándola: {sin_lectura + total['cache_read_input_tokens']:,}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
