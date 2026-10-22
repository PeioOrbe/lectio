"""El lector de los discos detrás del códec de verdad (contrato de la C2a, §9.1): las **únicas** escenas que pasan por
el H.264 de `libx264` (Baseline, sin B, un clave por segundo, ~8 Mbps) y por el `FrameDecoder` del servicio, dentro de un
`LFZ1` con la barra y los discos en la cabecera. Pocas y cortas, para que el trabajo del CI no se alargue. Si el códec
no está, fallan: no se saltan."""

from __future__ import annotations

import io

import discscene
import pytest
from discscene import Moment, Rack, Script

from fuerza.config import DETECTOR, DISC_READER
from fuerza.detector.pipeline import Pipeline
from fuerza.detector.pose import FakePoseBackend
from fuerza.records import Lfz1Reader

MICROS = 1_000_000


def rig() -> discscene.Rig:
    # De pie, 1080 de ancho como el móvil; sin la parte de abajo del fotograma, que ni la barra ni la cámara miran.
    return discscene.Rig(cam=discscene.Cam(height=1280, cy=960.0), key_noise=2.5, block_noise=1.5)


def analyze(scene: discscene.Rig, script: Script) -> list[dict[str, object]]:
    """El guion grabado en H.264 y leído como lo lee el servicio: los `load` que salen."""
    data = discscene.encode_lfz(scene, script)
    reader = Lfz1Reader(io.BytesIO(data))
    pipeline = Pipeline(reader.header, FakePoseBackend(lambda pts: scene.seen(script.at(pts / MICROS))),
                        DETECTOR, DISC_READER)
    events = []
    for record in reader:
        events += pipeline.feed(record.kind, record.pts_micros, record.payload)
    events += pipeline.finish()
    assert pipeline.decode_errors == 0
    return [event for event in events if event["type"] == "load"]


@pytest.mark.parametrize("discs", [(20.0, 10.0), (20.0,), (20.0, 15.0, 10.0, 5.0)])
def test_through_the_codec_the_load_is_right_or_not_sure(discs: tuple[float, ...]) -> None:
    scene = rig()
    rack = Rack(scene, scene.rack_bar(discs, discs))
    loads = analyze(scene, discscene.rack_session(rack, rest=2.5))
    assert loads, "ninguna lectura"
    truth = round(sum(discs) * 1000)
    for load in loads:
        sides = [side for side in (load["leftKg"], load["rightKg"]) if side is not None]
        right = sides and all(round(sum(side) * 1000) == truth for side in sides)  # type: ignore[arg-type]
        assert right or load["confidence"] < 0.95, load  # type: ignore[operator]


def test_a_still_scene_with_a_key_frame_each_second_gives_its_e1_within_two_seconds() -> None:
    # Con un clave por segundo, el ruido de cada clave mueve un poco cada borde una vez por segundo: la quietud compara
    # medianas de un segundo, y no se reinicia con él. Tras un toque, el estado quieto nuevo empieza al irse la persona
    # (a los 6 s) y su E1 llega antes de los 8.
    scene = rig()
    rack = Rack(scene, scene.rack_bar((20.0, 10.0), (20.0, 10.0)))
    script = discscene.rack_session(rack, rest=1.0).hold(2.0, rack.changing(1)).hold(3.0, Moment(rack.bar))
    loads = analyze(scene, script)
    after = [load for load in loads if load["atMicros"] > 6_000_000]  # type: ignore[operator]
    assert after and after[0]["atMicros"] <= 8_000_000, [load["atMicros"] for load in loads]
