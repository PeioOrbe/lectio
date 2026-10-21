"""El servicio instalado sin las dependencias del detector arranca igual (contrato de la C2a, §4).

`instalar.ps1` instala solo aiohttp y PyAV, y PyAV no trae numpy. `server.py` importa `detector/live.py`, y este
`pipeline.py`, al cargarse: si `pipeline.py` importara el lector de los discos arriba, el servicio no arrancaría.
"""

from __future__ import annotations

import subprocess
import sys

from support import ROOT


def test_the_service_starts_without_numpy() -> None:
    # En un proceso aparte, con numpy bloqueado: `import numpy` lanza ImportError, como en un PC sin el detector.
    code = (
        "import sys\n"
        "sys.modules['numpy'] = None\n"
        "import fuerza.server\n"
        "import fuerza.detector.pipeline\n"
        "print('arranca')\n"
    )
    result = subprocess.run(
        [sys.executable, "-c", code], cwd=ROOT, capture_output=True, text=True, timeout=60, check=False
    )
    assert result.returncode == 0, result.stderr
    assert result.stdout.strip() == "arranca"


def test_without_numpy_the_disc_reader_does_not_import() -> None:
    # Y lo que sí lo necesita lo dice al importarlo, no antes: la prueba de que el bloqueo de arriba bloquea algo.
    code = (
        "import sys\n"
        "sys.modules['numpy'] = None\n"
        "try:\n"
        "    import fuerza.detector.discs\n"
        "except ImportError:\n"
        "    print('sin numpy')\n"
    )
    result = subprocess.run(
        [sys.executable, "-c", code], cwd=ROOT, capture_output=True, text=True, timeout=60, check=False
    )
    assert result.stdout.strip() == "sin numpy", result.stderr
