"""La geometría del lector de los discos (contrato de la C2a, §4.5 y §9.1): las escalas del canto y de la cara interior
contra la proyección de puntos 3D, la rectificación y el muestreo bilineal."""

from __future__ import annotations

import math

import numpy as np
import pytest

from fuerza.detector.discs.geometry import Line, inner_face_mm, rectify, rim_scale, sample

F = 690.0
R = 225.0  # el radio de un disco de 450 mm


def project(x: float, y: float, z: float) -> tuple[float, float]:
    """Una cámara estenopeica con el centro óptico en el origen de la imagen."""
    return F * x / z, F * y / z


@pytest.mark.parametrize("depth", [2500.0, 3500.0, 4000.0])
@pytest.mark.parametrize("u", [-0.9, -0.6, -0.4, 0.4, 0.75, 0.9])
def test_the_rim_scale_is_the_one_of_the_projection(depth: float, u: float) -> None:
    # Dos puntos del canto de la fila u, 10 mm separados a lo largo de la barra, en la generatriz delantera (a Z − R·c).
    c = math.sqrt(1.0 - u * u)
    a = project(700.0, u * R, depth - R * c)
    b = project(710.0, u * R, depth - R * c)
    measured = 10.0 / (b[0] - a[0])
    # La altura del disco en la imagen: las tangentes desde la cámara al círculo de radio R a la profundidad Z.
    height = 2.0 * F * R / math.sqrt(depth * depth - R * R)
    # La escala del contrato toma Z/f = D/H y deja fuera el 1/√(1 − ρ²) de la silueta: un 0,4 % a 2,5 m.
    assert rim_scale(u, 2 * R, height, F) == pytest.approx(measured, rel=6e-3)


@pytest.mark.parametrize("inner", [600.0, 655.0, 1100.0])
@pytest.mark.parametrize("u", [-0.9, -0.4, 0.6])
def test_the_inner_face_is_the_one_of_the_projection(inner: float, u: float) -> None:
    # La cara interior de una pila a `inner` mm del eje óptico se ve de canto entre su punto cercano (el final del canto)
    # y el lejano (su arco): lo que ocupa, en los mm del canto de esa fila.
    depth = 3500.0
    c = math.sqrt(1.0 - u * u)
    near = project(-inner, u * R, depth - R * c)[0]
    far = project(-inner, u * R, depth + R * c)[0]
    height = 2.0 * F * R / math.sqrt(depth * depth - R * R)
    mm = (far - near) * rim_scale(u, 2 * R, height, F)
    assert inner_face_mm(u, inner, height, F) == pytest.approx(mm, rel=5e-3)


def test_a_wrong_focal_moves_the_scale_little() -> None:
    # Un 20 % de error en f mueve k un ~1,2 % de media en las bandas (un 1,6 % en |u| = 0,4): el ancho absoluto aguanta
    # una f mala.
    height = 89.0
    for u in (0.4, 0.9):
        good = rim_scale(u, 450.0, height, F)
        for wrong in (0.8 * F, 1.2 * F):
            assert abs(rim_scale(u, 450.0, height, wrong) / good - 1.0) < 0.02


def test_bilinear_sampling_is_exact_on_a_ramp_and_nan_outside() -> None:
    ys, xs = np.mgrid[0:40, 0:60].astype(np.float32)
    image = 3.0 * xs + 2.0 * ys + 5.0
    points_x = np.array([0.0, 10.25, 33.5, 58.999, 59.0, -0.01, 60.0])
    points_y = np.array([0.0, 7.75, 12.1, 38.5, 39.0, 3.0, 3.0])
    values = sample(image, points_x, points_y)
    expected = 3.0 * points_x + 2.0 * points_y + 5.0
    np.testing.assert_allclose(values[:5], expected[:5], atol=1e-3)
    assert np.isnan(values[5]) and np.isnan(values[6])


def test_sampling_a_bgr_image_is_sampling_its_gray() -> None:
    rng = np.random.default_rng(3)
    bgr = rng.integers(0, 256, size=(20, 30, 3), dtype=np.uint8)
    gray = bgr.astype(np.float32) @ np.array([0.114, 0.587, 0.299], dtype=np.float32)
    xs = rng.uniform(0, 29, size=50)
    ys = rng.uniform(0, 19, size=50)
    np.testing.assert_allclose(sample(bgr, xs, ys), sample(gray, xs, ys), atol=1e-3)


def test_rectifying_and_back() -> None:
    # Ida y vuelta: el recorte rectificado de una recta inclinada vale en (s, t) lo que la imagen en `line.point(s, t)`.
    ys, xs = np.mgrid[0:200, 0:300].astype(np.float32)
    image = 0.5 * xs - 0.25 * ys + 0.002 * xs * xs
    line = Line.through((60.0, 80.0), (240.0, 110.0))
    s_values = np.arange(-50.0, 51.0, 5.0)
    t_values = np.arange(-20.0, 21.0, 4.0)
    crop = rectify(image, line, s_values, t_values)
    for i, t in enumerate(t_values):
        for j, s in enumerate(s_values):
            x, y = line.point(s, t)
            assert crop[i, j] == pytest.approx(float(sample(image, np.array([x]), np.array([y]))[0]), abs=1e-3)
            back = line.coords(x, y)
            assert back == pytest.approx((s, t), abs=1e-9)
    # Y desplazado por la cámara: lo mismo que la recta movida.
    moved = rectify(image, line, s_values, t_values, offset=(2.5, -1.0))
    np.testing.assert_allclose(moved, rectify(image, line.moved(2.5, -1.0), s_values, t_values), atol=1e-4)
    assert line.tilt_deg == pytest.approx(math.degrees(math.atan2(30.0, 180.0)))
