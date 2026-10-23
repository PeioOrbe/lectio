"""El servicio de la fuerza en el PC del usuario (contrato de la capa B de la fase 12, §5; `protocol.md`).

**Recibe, guarda y responde «recibido»**: el directo por WebSocket y la subida de la grabación entera. Desde la capa E
corta además un clip por serie de su copia de la grabación (`clips.py`) y la borra cuando la tableta ya los tiene.
Desde la capa C1, si el PC tiene los modelos y la gráfica, **analiza el vídeo** (`detector/`): cuenta las reps y
reconoce el ejercicio, en el directo y en cada grabación subida, sin calibrar todavía; desde la C2a lee los discos y
desde la C2 mide de cada rep lo que el plano frontal deja ver. No manda
nada a ninguna parte y no toca Ollama. Con `serve --replay`, el modo de prueba (`replay.py`) le manda a la tableta los
eventos de un guion, sin mirar el vídeo: sirve para probarla sin detector y no mide nada.
"""

__version__ = "0.3.1"

# Lo que contesta `GET /v1/hello` (`protocol.md` §2.2): el nombre distingue este servicio de cualquier otro que
# escuche en el puerto, y `PROTOCOL` cambia solo cuando un cambio rompe a uno de los dos lados.
SERVICE = "lectio-fuerza"
PROTOCOL = 1
