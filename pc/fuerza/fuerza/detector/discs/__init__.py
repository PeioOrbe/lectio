"""La carga por el grosor de los discos (capa C2a de la fase 12; contrato de la C2a, §4).

Con la barra quieta en los soportes, el PC mide **el ancho del canto de cada pila de discos**, con el diámetro común de
los discos como regla, y lo compara con los grosores que el usuario midió una vez (`discs` de la cabecera, §1.2 de
`protocol.md`). Manda un `load` con la carga más probable, su probabilidad, hasta tres alternativas y, aparte, su
confianza en que los discos son los mismos que en su lectura anterior (`previous`). Qué hace la tableta con eso —leer,
arrastrar o preguntar— lo decide ella (G780).

- `geometry.py`: el muestreo bilineal, el recorte rectificado, las escalas del canto y de la cara interior.
- `configs.py`: las configuraciones de un lado, el modelo de anchos y el posterior.
- `locate.py`: dónde está la barra: el agarre, las pilas, las mangas, las zonas.
- `track.py`: la cámara, el seguimiento de cada lado, la quietud, los toques y la acumulación.
- `measure.py`: las medidas de una pila sobre la imagen media.
- `reader.py`: `DiscReader`, que lo junta y emite.

**Solo NumPy**: nada de OpenCV ni SciPy, para que los tests corran con `requirements.txt`. Estos módulos importan numpy
arriba; los carga solo `Pipeline`, y solo si va a crear un lector (`pipeline.py`). **Nada se guarda**: ni ficheros ni
nada que dure más que la tubería. Todas las cifras son 🟦 (`config.DiscReaderSettings`).
"""

from .reader import DiscReader

__all__ = ["DiscReader"]
