"""El modo de prueba: un PC de pega que reproduce un guion (contrato de la capa D, §2; G757; `README.md` §8).

`python -m fuerza serve --replay guion.jsonl` es el servicio de siempre —recibe, guarda y contesta «recibido» igual—
que, además, en cada sesión del directo le va mandando a la tableta los eventos de un guion como si los detectara:
una `rep` o una `load` de `protocol.md` §3.4 por línea. El `analyzer` y los `progress` los pone él. Sirve para probar
la tableta y el emulador sin detector ni gráfica, y sin hacer ejercicio delante de la cámara (el detector, desde la
capa C1, está en `detector/`).

**No mide nada.** No mira el vídeo: lo único que toma de él es su reloj. Un evento sale en cuanto llega un fotograma
(`kind = 2`) cuyo `ptsMicros` alcanza su instante, que es el `endMicros` de una `rep` y el `atMicros` de una `load`;
a igual instante, la `load` primero. Su analizador es `replay/<los 12 primeros dígitos del SHA-256 del guion>`, y una
sesión analizada por él no se hace definitiva nunca en la tableta. Y el `hello` del servicio lo dice (`"replay":
true`, `protocol.md` §2.2): con él delante, la tableta graba con directo pero no le sube ni le ordena ninguna sesión.

Las reglas son las de un detector de verdad que cumple el protocolo:
- **Un cursor por sesión**, no por conexión: una reconexión, o la conexión que sustituye a otra (`replaced`), sigue
  donde iba la anterior y no repite nada.
- **Lo que cae en un hueco no se manda nunca**, porque el detector no lo habría visto: entre el `afterPtsMicros` de un
  `gap` y el siguiente fotograma clave; entre el último fotograma de una conexión y el primero de la siguiente; y,
  por lo mismo, antes del primero de la sesión (una tableta que graba sin PC y conecta después). «Dentro» es
  estrictamente entre los dos extremos.
- **Tras un hueco, la primera `load` no compara con nada**: sale con `previous` a `null`, como la del detector, que
  tras un `gap` vacía su lectura anterior y en cada conexión empieza una tubería nueva (`protocol.md` §3.4). Una que no
  trae `previous`, tal cual. La tableta guarda las lecturas de todas las conexiones de la sesión: con el `previous` del
  guion, arrastraría una carga por encima de un corte donde el PC de verdad haría preguntar.
- **El `progress` es una promesa** (`protocol.md` §3.4): tras él no sale ninguna `rep` que empiece antes ni ninguna
  `load` anterior. Su valor es lo menor entre el último fotograma recibido en la sesión y el menor inicio de **todo**
  lo que queda por mandar: no basta el del primero, porque una `load` que cae dentro de una `rep` sale antes que ella y
  empieza después. Sale como mucho uno por intervalo (`Config.progress_interval`, con `Config.clock`) y solo si sube.
- **Al `stop`**, el `progress` final con el último fotograma de la sesión, aunque no suba, y después el ack final
  (`server.py`). Lo que el vídeo no llegó a cubrir no sale nunca: ni por esa conexión ni por otra.

Lo mueve solo la conexión vigente de la sesión: una que otra ya sustituyó puede seguir leyendo lo que venía en
camino, y no debe mandar nada por un WebSocket que la tableta ya no lee.
"""

from __future__ import annotations

import hashlib
import json
import math
from collections.abc import Awaitable, Callable, Mapping
from dataclasses import dataclass
from pathlib import Path

from .records import I64_MAX, I64_MIN, Lfz1Header, RecordInfo

ANALYZER_PREFIX = "replay/"
THRESHOLDS_HASH = "replay"
EXERCISES = ("BENCH_PRESS", "SQUAT", "PULL_UP")  # los de `StrengthExercise` en Kotlin
# Lo que en el guion no puede ir: el analyzer y los progress los pone el modo de prueba.
OWN_TYPES = ("analyzer", "progress")
# Las alternativas de una `load` (protocol.md §3.4, capa C2a): tres como mucho, y con la confianza no suman más de 1
# salvo por esto, que absorbe el truncado de cada una a cuatro decimales.
MAX_ALTERNATIVES = 3
PROBABILITY_SLACK = 1e-3

Message = dict[str, object]
Send = Callable[[Message], Awaitable[bool]]
Log = Callable[..., None]


class ScriptError(ValueError):
    """El guion no vale: el modo de prueba no arranca (código 2) y dice la línea que falla."""

    def __init__(self, reason: str, line: int | None = None) -> None:
        super().__init__(reason if line is None else f"línea {line}: {reason}")
        self.reason = reason
        self.line = line


class _Invalid(Exception):
    """Lo que falla dentro de una línea; `Script.parse` le pone el número."""


@dataclass(frozen=True)
class ScriptEvent:
    """Una línea del guion ya comprobada."""

    line: int
    kind: str  # "rep" o "load"
    instant: int  # cuándo sale: el endMicros de una rep, el atMicros de una load
    start: int  # lo que limita el progress: el startMicros de una rep, el atMicros de una load
    message: Message  # lo que se manda, en compacto: todo lo de la línea, también los campos que no conoce


@dataclass(frozen=True)
class Script:
    """Un guion: sus eventos en el orden en que salen, por instante y, a igualdad, la `load` primero."""

    name: str
    sha256: str  # el del fichero, byte a byte
    events: tuple[ScriptEvent, ...]

    @property
    def analyzer_id(self) -> str:
        return ANALYZER_PREFIX + self.sha256[:12]

    def analyzer(self) -> Message:
        return {"type": "analyzer", "id": self.analyzer_id, "thresholdsHash": THRESHOLDS_HASH}

    @classmethod
    def load(cls, path: Path) -> Script:
        try:
            data = path.read_bytes()
        except OSError as exc:
            raise ScriptError(f"no se puede leer: {exc.strerror or exc}") from None
        return cls.parse(data, name=str(path))

    @classmethod
    def parse(cls, data: bytes, name: str = "guion") -> Script:
        """Un JSON por línea, cada uno una `rep` o una `load` válida (`protocol.md` §3.4); lanza `ScriptError`.

        Válida es lo que aceptaría el constructor del tipo del motor (`RepObservation`, `LoadReading`), y las `rep`,
        en orden de `endMicros` y con `startMicros` no decreciente. `utf-8-sig` y el `\\r` de cada línea, para un guion
        guardado con el Bloc de notas.
        """
        try:
            text = data.decode("utf-8-sig")
        except UnicodeDecodeError as exc:
            raise ScriptError("no es UTF-8 válido", data[: exc.start].count(b"\n") + 1) from None
        lines = text.split("\n")  # solo «\n»: `splitlines` partiría también un U+2028 dentro de un texto
        if lines[-1] == "":
            lines.pop()  # el salto de línea del final no abre otra línea
        events: list[ScriptEvent] = []
        previous: ScriptEvent | None = None  # la última rep
        for number, raw in enumerate(lines, start=1):
            try:
                event = _event(number, raw)
            except _Invalid as exc:
                raise ScriptError(str(exc), number) from None
            if event.kind == "rep" and previous is not None:
                if event.instant < previous.instant:
                    raise ScriptError(
                        f"endMicros = {event.instant} y la rep de la línea {previous.line} acaba en "
                        f"{previous.instant}: las rep van en orden de endMicros",
                        number,
                    )
                if event.start < previous.start:
                    raise ScriptError(
                        f"startMicros = {event.start} y la rep de la línea {previous.line} empieza en "
                        f"{previous.start}: una persona no hace dos reps a la vez",
                        number,
                    )
            if event.kind == "rep":
                previous = event
            events.append(event)
        events.sort(key=lambda e: (e.instant, 0 if e.kind == "load" else 1, e.line))
        return cls(name=name, sha256=hashlib.sha256(data).hexdigest(), events=tuple(events))


# --------------------------------------------------------------------------------------------- una línea


def _event(line: int, raw: str) -> ScriptEvent:
    text = raw.strip()
    if not text:
        raise _Invalid("está vacía")
    try:
        value = json.loads(text, object_pairs_hook=_unique_keys, parse_constant=_no_constant)
    except ValueError as exc:
        raise _Invalid(f"no es JSON: {exc}") from None
    if not isinstance(value, dict):
        raise _Invalid("no es un objeto JSON")
    if "type" not in value:
        raise _Invalid("falta type")
    kind = value["type"]
    if not isinstance(kind, str):
        raise _Invalid(f"type = {_show(kind)} no es texto")
    fields = _Fields(value)
    if kind == "rep":
        start, end = _rep(fields)
        return ScriptEvent(line=line, kind=kind, instant=end, start=start, message=value)
    if kind == "load":
        at = _load(fields)
        return ScriptEvent(line=line, kind=kind, instant=at, start=at, message=value)
    if kind in OWN_TYPES:
        raise _Invalid(f"type = {kind!r}: el analyzer y los progress los pone el modo de prueba; el guion, rep y load")
    raise _Invalid(f"type = {kind!r}: el guion solo lleva rep y load")


def _rep(fields: _Fields) -> tuple[int, int]:
    """Los campos de `RepObservation` (`protocol.md` §3.4); devuelve su inicio y su fin."""
    start = fields.micros("startMicros")
    turn = fields.micros("turnMicros")
    end = fields.micros("endMicros")
    fields.exercise("exercise")
    fields.confidence("exerciseConfidence")  # con exercise null no la lee nadie, pero el tipo la pide
    fields.confidence("confidence")
    fields.optional_flag("bottomReached")
    fields.optional_flag("topReached")
    fields.optional_number("meanConcentricVelocityCmPerS")
    fields.optional_number("rangeOfMotionCm")
    if not start <= turn <= end:
        raise _Invalid(
            f"una rep va de su inicio a su fin pasando por el giro: startMicros {start}, turnMicros {turn}, "
            f"endMicros {end}"
        )
    return start, end


def _load(fields: _Fields) -> int:
    """Los campos de `LoadReading` (`protocol.md` §3.4); devuelve su instante.

    Desde la capa C2a, también `method`, `alternatives` y `previous`, que pueden faltar (valen `null`, o la lista
    vacía) y, si están, se comprueban con **la lista entera de malformaciones** de `protocol.md` §3.4, la misma que la
    tableta reparte entre `PcEvents.kt` (los tipos, 1–3) y los `init` de `LoadReading`, `LoadAlternative` y
    `PreviousReading` (los valores, 4–12). Aquí van todas juntas y en ese orden.
    """
    at = fields.micros("atMicros")
    left = fields.discs("leftKg")
    right = fields.discs("rightKg")
    confidence = fields.confidence("confidence")
    fields.flag("referenceCardVisible")
    # 1–3: los tipos.
    method = fields.optional_text("method")
    alternatives = fields.alternatives("alternatives")
    previous = fields.previous("previous")
    # 4: un method vacío.
    if method == "":
        raise _Invalid("method está vacío: o un texto, o null")
    # 5: más de tres alternativas.
    if len(alternatives) > MAX_ALTERNATIVES:
        raise _Invalid(f"alternatives tiene {len(alternatives)}: tres como mucho")
    # 6: discos y probabilidades fuera de rango.
    for index, (alt_left, alt_right, probability) in enumerate(alternatives):
        for disc in (*alt_left, *alt_right):
            if not math.isfinite(disc) or disc <= 0.0:
                raise _Invalid(f"alternatives[{index}]: un disco pesa algo, y {_show(disc)} no")
        if not 0.0 <= probability <= 1.0:
            raise _Invalid(f"alternatives[{index}].probability = {_show(probability)}: va de 0 a 1")
    # 7: de más a menos probable.
    for index in range(1, len(alternatives)):
        if alternatives[index][2] > alternatives[index - 1][2]:
            raise _Invalid(f"alternatives[{index}] es más probable que la anterior: van de más a menos")
    # 8: cada alternativa, simétrica por sumas.
    sums = []
    for index, (alt_left, alt_right, _) in enumerate(alternatives):
        if _grams(alt_left) != _grams(alt_right):
            raise _Invalid(f"alternatives[{index}]: los dos lados no suman lo mismo")
        sums.append(_grams(alt_left))
    # 9: dos alternativas, la misma carga.
    if len(set(sums)) != len(sums):
        raise _Invalid("dos alternativas suman lo mismo por lado")
    # 10: una alternativa que repite la suma de un solo lado leído, o de dos lados de la misma suma.
    read = [_grams(side) for side in (left, right) if side is not None]
    if (len(read) == 1 or (len(read) == 2 and read[0] == read[1])) and read[0] in sums:
        raise _Invalid("una alternativa tiene la suma por lado de la propia lectura")
    # 11: más probabilidad que 1.
    if confidence + sum(probability for _, _, probability in alternatives) > 1.0 + PROBABILITY_SLACK:
        raise _Invalid("confidence y las probabilidades de alternatives suman más de 1")
    # 12: previous, en rango y de antes.
    if previous is not None:
        previous_at, same = previous
        if not 0.0 <= same <= 1.0:
            raise _Invalid(f"previous.sameConfidence = {_show(same)}: va de 0 a 1")
        if previous_at >= at:
            raise _Invalid(f"previous.atMicros = {previous_at} no es de antes que atMicros = {at}")
    return at


def _grams(discs: list[float]) -> int:
    """Lo que suma un lado en gramos, como `roundToLong(kg · 1000)` de Kotlin (la mitad, hacia arriba)."""
    return math.floor(sum(discs) * 1000.0 + 0.5)


class _Fields:
    """Los campos de un evento, comprobados uno a uno: lo que rechazaría el constructor del motor, aquí también.

    Un número es un número JSON finito: ni `true` (en Python, un `int`) ni un `1e400`, que Python lee como infinito.
    Los campos que no conoce no los mira: se mandan con el evento y la tableta los ignora.
    """

    def __init__(self, value: Mapping[str, object]) -> None:
        self._value = value

    def _get(self, key: str) -> object:
        if key not in self._value:
            raise _Invalid(f"falta {key}")
        return self._value[key]

    def micros(self, key: str) -> int:
        return _micros(key, self._get(key))

    def exercise(self, key: str) -> None:
        item = self._get(key)
        if item is not None and item not in EXERCISES:
            raise _Invalid(f"{key} = {_show(item)}: solo {', '.join(EXERCISES)} o null")

    def confidence(self, key: str) -> float:
        item = self._get(key)
        number = _finite(item)
        if number is None or not 0.0 <= number <= 1.0:
            raise _Invalid(f"{key} = {_show(item)}: una confianza es un número de 0 a 1")
        return number

    def optional_text(self, key: str) -> str | None:
        """Un campo que puede faltar o ser null; si está, un texto (malformación 1 de `protocol.md` §3.4)."""
        item = self._value.get(key)
        if item is not None and not isinstance(item, str):
            raise _Invalid(f"{key} = {_show(item)} no es un texto ni null")
        return item

    def alternatives(self, key: str) -> list[tuple[list[float], list[float], float]]:
        """`alternatives`: falta o null es la lista vacía; si está, una lista de objetos con `leftKg`, `rightKg` (listas
        de números) y `probability` (un número). Solo los tipos (malformación 2); los valores, en `_load`."""
        item = self._value.get(key)
        if item is None:
            return []
        if not isinstance(item, list):
            raise _Invalid(f"{key} = {_show(item)} no es una lista ni null")
        found = []
        for index, entry in enumerate(item):
            if not isinstance(entry, dict):
                raise _Invalid(f"{key}[{index}] = {_show(entry)} no es un objeto")
            for name in ("leftKg", "rightKg", "probability"):
                if name not in entry:
                    raise _Invalid(f"{key}[{index}]: falta {name}")
            sides = []
            for name in ("leftKg", "rightKg"):
                side = entry[name]
                if not isinstance(side, list) or any(_number(disc) is None for disc in side):
                    raise _Invalid(f"{key}[{index}].{name} = {_show(side)} no es una lista de números")
                sides.append([_number(disc) for disc in side])
            probability = _number(entry["probability"])
            if probability is None:
                raise _Invalid(f"{key}[{index}].probability = {_show(entry['probability'])} no es un número")
            found.append((sides[0], sides[1], probability))
        return found  # type: ignore[return-value]

    def previous(self, key: str) -> tuple[int, float] | None:
        """`previous`: falta o null, None; si está, un objeto con `atMicros` (un entero) y `sameConfidence` (un número).
        Solo los tipos (malformación 3); los valores, en `_load`."""
        item = self._value.get(key)
        if item is None:
            return None
        if not isinstance(item, dict):
            raise _Invalid(f"{key} = {_show(item)} no es un objeto ni null")
        for name in ("atMicros", "sameConfidence"):
            if name not in item:
                raise _Invalid(f"{key}: falta {name}")
        at = _micros(f"{key}.atMicros", item["atMicros"])
        same = _number(item["sameConfidence"])
        if same is None:
            raise _Invalid(f"{key}.sameConfidence = {_show(item['sameConfidence'])} no es un número")
        return at, same

    def optional_number(self, key: str) -> None:
        item = self._get(key)
        if item is not None and _finite(item) is None:
            raise _Invalid(f"{key} = {_show(item)} no es un número ni null")

    def flag(self, key: str) -> None:
        item = self._get(key)
        if type(item) is not bool:
            raise _Invalid(f"{key} = {_show(item)} no es un booleano")

    def optional_flag(self, key: str) -> None:
        item = self._get(key)
        if item is not None and type(item) is not bool:
            raise _Invalid(f"{key} = {_show(item)} no es un booleano ni null")

    def discs(self, key: str) -> list[float] | None:
        item = self._get(key)
        if item is None:
            return None  # ese lado no se pudo leer
        if not isinstance(item, list):
            raise _Invalid(f"{key} = {_show(item)} no es una lista de pesos ni null")
        weights = []
        for disc in item:
            weight = _finite(disc)
            if weight is None or weight <= 0.0:
                raise _Invalid(f"{key} = {_show(item)}: un disco pesa algo, y {_show(disc)} no")
            weights.append(weight)
        return weights


def _micros(key: str, item: object) -> int:
    # 1.0 y 1e6 no son enteros (protocol.md §1.2), y aquí caben en 64 bits, como un Long.
    if type(item) is not int or not I64_MIN <= item <= I64_MAX:
        raise _Invalid(f"{key} = {_show(item)} no es un entero de 64 bits")
    return item


def _number(item: object) -> float | None:
    """El valor de un número JSON, finito o no (un `1e400` es un número que no es finito); None si no es un número, un
    booleano incluido. Que sea finito lo mira quien lo usa: es otra malformación."""
    if type(item) is float:
        return item
    if type(item) is int:
        try:
            return float(item)
        except OverflowError:
            return math.inf
    return None


def _finite(item: object) -> float | None:
    """El valor de un número JSON finito; None si no lo es."""
    if type(item) is float:
        return item if math.isfinite(item) else None
    if type(item) is int:
        try:
            return float(item)
        except OverflowError:  # un entero que como Double sería infinito
            return None
    return None


def _unique_keys(pairs: list[tuple[str, object]]) -> dict[str, object]:
    """Una clave repetida no se sabe cuál vale (Python se queda con la última): mejor no arrancar."""
    value: dict[str, object] = {}
    for key, item in pairs:
        if key in value:
            raise _Invalid(f"la clave {key} está repetida")
        value[key] = item
    return value


def _no_constant(name: str) -> object:
    raise _Invalid(f"{name} no es un número JSON")


def _show(item: object) -> str:
    return json.dumps(item, ensure_ascii=False)


# --------------------------------------------------------------------------------------------- en marcha


class _Cursor:
    """Lo que la sesión lleva del guion. Vive lo que el servicio: sobrevive a las reconexiones y a `replaced`."""

    def __init__(self) -> None:
        self.next = 0  # el primer evento sin mandar ni saltar: los de antes ya no salen nunca más
        self.seen_up_to: int | None = None  # el mayor ptsMicros de fotograma recibido en la sesión
        # Un hueco abierto: desde aquí, excluido, hasta el fotograma que lo cierre; -inf si empieza antes de todo.
        self.hole_from: float | None = None
        # Desde el último hueco no ha salido ninguna `load`: la primera que salga no compara con nada.
        self.fresh = False
        self.progress: int | None = None  # el último progress de la sesión
        self.progress_at: float | None = None  # cuándo salió, con Config.clock
        self.sent = 0  # los dos, para el registro del stop
        self.skipped = 0


class Replay:
    """El guion en marcha en el servicio: un cursor por sesión."""

    def __init__(self, script: Script, clock: Callable[[], float], interval: float) -> None:
        self.script = script
        self.clock = clock
        self.interval = interval
        self._cursors: dict[str, _Cursor] = {}
        # El menor inicio de lo que queda desde cada posición, con +inf al final: el tope del progress, que tiene que
        # mirar todo lo que queda y no solo lo primero (el docstring del módulo dice por qué).
        bounds: list[float] = [math.inf]
        for event in reversed(script.events):
            bounds.append(min(bounds[-1], event.start))
        bounds.reverse()
        self._min_start = bounds

    def min_start(self, index: int) -> float:
        return self._min_start[index]

    def connection(
        self, session_key: str, send: Send, log: Log, is_current: Callable[[], bool]
    ) -> ReplayConnection:
        """Lo de una conexión del directo; `session_key` es `Storage.key` del id, como las conexiones vivas."""
        cursor = self._cursors.setdefault(session_key, _Cursor())
        return ReplayConnection(self, cursor, send, log, is_current)


class ReplayConnection:
    """Lo que el modo de prueba hace en una conexión del directo. `server.py` lo llama en cinco sitios, los mismos que
    al análisis del detector (`detector/live.py`): la cabecera, cada registro, el `gap`, el `stop` y el final. De la
    cabecera y de los bytes del registro no le hace falta nada: no mira el vídeo."""

    def __init__(
        self, replay: Replay, cursor: _Cursor, send: Send, log: Log, is_current: Callable[[], bool]
    ) -> None:
        self._replay = replay
        self._cursor = cursor
        self._send = send
        self._log = log
        self._is_current = is_current
        self._analyzing = False  # su cabecera se aceptó: desde ahí es una conexión que analiza
        self._first_frame = True  # todavía no ha llegado ningún fotograma por ella

    async def on_header(self, header: Lfz1Header | None = None) -> None:
        """La cabecera se aceptó: el `analyzer`, el primer mensaje de texto de la conexión (`protocol.md` §3.4)."""
        if not self._is_current():
            return
        self._analyzing = True
        analyzer = self._replay.script.analyzer()
        self._log("replay_analyzer", id=analyzer["id"])
        await self._send(analyzer)

    async def on_record(self, info: RecordInfo, data: bytes = b"") -> None:
        """Un registro escrito. Un fotograma manda lo que su instante alcanza y, si toca, un `progress`."""
        if not (self._analyzing and info.is_frame and self._is_current()):
            return
        cursor = self._cursor
        pts = info.pts_micros
        closes = info.is_key_frame
        if self._first_frame:
            # Del último fotograma de la sesión —el de la conexión anterior— a este, el detector no vio nada; y antes
            # del primero de la sesión, tampoco.
            self._first_frame = False
            closes = True
            self._open_hole(-math.inf if cursor.seen_up_to is None else cursor.seen_up_to)
        cursor.seen_up_to = pts if cursor.seen_up_to is None else max(cursor.seen_up_to, pts)
        hole: tuple[float, int] | None = None
        if cursor.hole_from is not None:
            if not closes:
                return  # dentro de un hueco abierto no se decide nada hasta el fotograma clave que lo cierra
            hole, cursor.hole_from = (cursor.hole_from, pts), None
        if await self._release(pts, hole):
            await self._maybe_progress()

    def on_gap(self, message: Mapping[str, object]) -> None:
        """`gap`: un hueco desde `afterPtsMicros` hasta el siguiente fotograma clave (`protocol.md` §3.2)."""
        if not (self._analyzing and self._is_current()):
            return
        after = message.get("afterPtsMicros")
        if type(after) is int:
            self._open_hole(after)
        else:  # sin un entero, el hueco empieza en lo último que se vio
            self._open_hole(-math.inf if self._cursor.seen_up_to is None else self._cursor.seen_up_to)

    async def on_stop(self) -> None:
        """`stop`: el `progress` final, antes del ack final (`protocol.md` §3.3). Sin cabecera, nada."""
        if not (self._analyzing and self._is_current()):
            return
        cursor = self._cursor
        unsent = len(self._replay.script.events) - cursor.next
        # Lo que el vídeo no llegó a cubrir no sale nunca: ni por esta conexión ni por otra de la sesión.
        cursor.next, cursor.hole_from = len(self._replay.script.events), None
        final = cursor.seen_up_to
        self._log("replay_stop", analyzedUpToMicros=final, sent=cursor.sent, skipped=cursor.skipped, unsent=unsent)
        if final is None:
            return  # ningún fotograma en toda la sesión: no hay instante que prometer
        # Aunque no suba, y fuera del intervalo: es el que dice que no falta nada. Nunca baja: es el mayor visto.
        cursor.progress, cursor.progress_at = final, self._replay.clock()
        await self._send({"type": "progress", "analyzedUpToMicros": final})

    def on_close(self) -> None:
        """La conexión acabó: el cursor es de la sesión y sigue, y aquí no hay nada que parar."""

    # ------------------------------------------------------------------------- piezas

    def _open_hole(self, start: float) -> None:
        cursor = self._cursor
        cursor.hole_from = start if cursor.hole_from is None else min(cursor.hole_from, start)
        cursor.fresh = True

    async def _release(self, pts: int, hole: tuple[float, int] | None) -> bool:
        """Saca, en orden, lo que el vídeo ya cubre; lo que cae dentro del hueco no sale nunca.

        Devuelve False si esta conexión dejó de ser la vigente o ya no se puede escribir en ella. Cada evento se da
        por usado **antes** de mandarlo: si el WebSocket muere a la vez, se pierde, pero no sale dos veces por dos
        conexiones (la tableta lo contaría dos veces).
        """
        events = self._replay.script.events
        cursor = self._cursor
        while cursor.next < len(events) and events[cursor.next].instant <= pts:
            if not self._is_current():
                return False
            event = events[cursor.next]
            cursor.next += 1
            if hole is not None and hole[0] < event.instant < hole[1]:
                cursor.skipped += 1
                self._log(
                    "replay_skipped",
                    line=event.line,
                    type=event.kind,
                    instantMicros=event.instant,
                    holeFromMicros=None if hole[0] == -math.inf else hole[0],
                    holeToMicros=hole[1],
                )
                continue
            message = event.message
            if event.kind == "load" and cursor.fresh:
                cursor.fresh = False
                if message.get("previous") is not None:
                    message = {**message, "previous": None}
            if not await self._send(message):
                self._log("replay_lost", line=event.line, type=event.kind, instantMicros=event.instant)
                return False
            cursor.sent += 1
            self._log("replay_sent", line=event.line, type=event.kind, instantMicros=event.instant, ptsMicros=pts)
        return True

    async def _maybe_progress(self) -> None:
        """Un `progress` si sube y ha pasado el intervalo desde el anterior de la sesión (`protocol.md` §3.4)."""
        cursor = self._cursor
        assert cursor.seen_up_to is not None
        bound = int(min(cursor.seen_up_to, self._replay.min_start(cursor.next)))
        if cursor.progress is not None and bound <= cursor.progress:
            return
        now = self._replay.clock()
        if cursor.progress_at is not None and now - cursor.progress_at < self._replay.interval:
            return
        if not self._is_current():
            return
        # Se apunta antes de mandarlo: lo que queda por mandar ya lo cumple, llegue o no a la tableta.
        cursor.progress, cursor.progress_at = bound, now
        await self._send({"type": "progress", "analyzedUpToMicros": bound})
