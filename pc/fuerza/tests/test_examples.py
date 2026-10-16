"""Los ejemplos de protocol/examples son, byte a byte, lo que escribe generar.py (protocol.md §5).

Los leen los tests de Kotlin: si alguien edita uno a mano, o cambia el generador sin rehacerlos, esto falla aquí
antes de que los dos lados empiecen a probar contra cosas distintas.
"""

from __future__ import annotations

import hashlib
import importlib.util
import sys
from pathlib import Path
from types import ModuleType

from support import CONTRACT_HEADER_JSON, EXAMPLES, SAMPLE_BOUNDS, example_bytes, example_json

from fuerza import __version__


def load_generator() -> ModuleType:
    spec = importlib.util.spec_from_file_location("generar", EXAMPLES / "generar.py")
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    # Sin __pycache__ dentro de protocol/examples: la carpeta solo tiene lo que leen los dos lados.
    previous, sys.dont_write_bytecode = sys.dont_write_bytecode, True
    try:
        spec.loader.exec_module(module)
    finally:
        sys.dont_write_bytecode = previous
    return module


def test_committed_examples_are_what_the_generator_writes(tmp_path: Path) -> None:
    written = load_generator().write(tmp_path)
    assert written
    for path in written:
        committed = EXAMPLES / path.name
        assert committed.exists(), f"falta {path.name}: rehaz los ejemplos con generar.py"
        assert committed.read_bytes() == path.read_bytes(), f"{path.name} no es lo que escribe generar.py"


def test_there_are_no_examples_the_generator_does_not_write() -> None:
    generated = set(load_generator().examples())
    present = {path.name for path in EXAMPLES.iterdir() if path.suffix in (".json", ".lfz")}
    assert present == generated


def test_the_generator_runs_from_the_command_line(tmp_path: Path) -> None:
    assert load_generator().main(["--out", str(tmp_path)]) == 0
    assert (tmp_path / "sample.lfz").read_bytes() == example_bytes("sample.lfz")


def test_sample_header_is_the_contract_json() -> None:
    sample = example_bytes("sample.lfz")
    assert sample[:4] == b"LFZ1"
    length = int.from_bytes(sample[4:8], "big")
    assert sample[8 : 8 + length].decode("utf-8") == CONTRACT_HEADER_JSON
    assert 8 + length == SAMPLE_BOUNDS[1]
    assert len(sample) == SAMPLE_BOUNDS[-1]


def test_truncated_is_the_sample_without_its_last_seven_bytes() -> None:
    assert example_bytes("truncated.lfz") == example_bytes("sample.lfz")[:-7]


def test_the_json_examples_use_the_numbers_of_the_sample() -> None:
    sample = example_bytes("sample.lfz")
    final = example_json("ack-final.json")
    assert final["sha256"] == hashlib.sha256(sample).hexdigest()
    assert final["bytes"] == len(sample)
    assert example_json("ack.json")["bytes"] == SAMPLE_BOUNDS[4]
    assert example_json("complete.json") == {"bytes": len(sample), "sha256": hashlib.sha256(sample).hexdigest()}
    assert example_json("stop.json")["bytes"] == len(sample)


def test_hello_examples_carry_the_service_version() -> None:
    # Si sube la versión del servicio, hay que rehacer los ejemplos (SERVICE_VERSION en generar.py).
    assert example_json("hello.json")["version"] == __version__
    assert example_json("hello-unauthorized.json")["version"] == __version__
