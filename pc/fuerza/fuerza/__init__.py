"""El servicio de la fuerza en el PC del usuario (contrato de la capa B de la fase 12, §5; `protocol.md`).

En esta capa **solo recibe, guarda y responde «recibido»**: el directo por WebSocket y la subida de la grabación
entera. No detecta nada (capa C), no corta clips (capa E), no manda nada a ninguna parte y no toca Ollama. Con
`serve --replay`, el modo de prueba (`replay.py`) le manda además a la tableta los eventos de un guion, sin mirar el
vídeo: sirve para probarla sin detector y no mide nada.
"""

__version__ = "0.1.0"

# Lo que contesta `GET /v1/hello` (`protocol.md` §2.2): el nombre distingue este servicio de cualquier otro que
# escuche en el puerto, y `PROTOCOL` cambia solo cuando un cambio rompe a uno de los dos lados.
SERVICE = "lectio-fuerza"
PROTOCOL = 1
