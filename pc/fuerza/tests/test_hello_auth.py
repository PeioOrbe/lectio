"""`hello` y el token (contrato §3 y §5.5; `protocol.md` §2.1 y §2.2)."""

from __future__ import annotations

import asyncio
from pathlib import Path

import pytest
from aiohttp import WSServerHandshakeError
from aiohttp.test_utils import TestClient
from support import AUTH, SAMPLE_ID, TOKEN, example_json, session_dir

from fuerza import __version__
from fuerza.auth import check_bearer, load_or_create_token, read_token


def hello_example(name: str) -> dict[str, object]:
    # La versión sale del servicio, no del fichero: protocol.md §5.3.
    return {**example_json(name), "version": __version__}


async def test_hello_without_a_token_says_it_is_lectio_but_not_authorized(client: TestClient) -> None:
    response = await client.get("/v1/hello")
    assert response.status == 200
    assert await response.json() == hello_example("hello-unauthorized.json")


async def test_hello_with_the_token_says_authorized(client: TestClient) -> None:
    response = await client.get("/v1/hello", headers=AUTH)
    assert response.status == 200
    assert await response.json() == hello_example("hello.json")


@pytest.mark.parametrize(
    "header",
    [f"Bearer {TOKEN}x", f"Bearer {TOKEN[:-1]}", "Bearer ", f"Basic {TOKEN}", TOKEN, "Bearer tökén"],
    ids=["de más", "de menos", "vacío", "otro esquema", "sin esquema", "no ASCII"],
)
async def test_hello_with_another_token_says_not_authorized(client: TestClient, header: str) -> None:
    response = await client.get("/v1/hello", headers={"Authorization": header})
    assert response.status == 200
    assert (await response.json())["authorized"] is False


async def test_the_bearer_scheme_is_case_insensitive(client: TestClient) -> None:
    response = await client.get("/v1/hello", headers={"Authorization": f"bearer  {TOKEN} "})
    assert (await response.json())["authorized"] is True


@pytest.mark.parametrize(
    "method, path",
    [
        ("GET", f"/v1/sessions/{SAMPLE_ID}/upload"),
        ("PUT", f"/v1/sessions/{SAMPLE_ID}/upload?offset=0"),
        ("POST", f"/v1/sessions/{SAMPLE_ID}/upload/complete"),
        ("GET", "/v1/no-existe"),
        ("GET", f"/v1/sessions/{SAMPLE_ID}/live"),
    ],
)
@pytest.mark.parametrize("headers", [{}, {"Authorization": "Bearer otro"}], ids=["sin token", "otro token"])
async def test_everything_but_hello_needs_the_token(
    client: TestClient, home: Path, method: str, path: str, headers: dict[str, str]
) -> None:
    response = await client.request(method, path, headers=headers, data=b"x" * 10 if method != "GET" else None)
    assert response.status == 401
    assert await response.json() == example_json("unauthorized.json")
    assert response.headers["WWW-Authenticate"].startswith("Bearer")
    # Sin token no se crea nada en el disco.
    assert not session_dir(home).exists()


async def test_the_live_handshake_needs_the_token(client: TestClient) -> None:
    with pytest.raises(WSServerHandshakeError) as error:
        await client.ws_connect(f"/v1/sessions/{SAMPLE_ID}/live")
    assert error.value.status == 401


async def test_without_a_token_nobody_learns_whether_a_route_exists(client: TestClient) -> None:
    assert (await client.get("/v1/no-existe")).status == 401
    response = await client.get("/v1/no-existe", headers=AUTH)
    assert response.status == 404
    assert await response.json() == {"error": "not_found"}


async def test_a_known_route_with_another_method_is_405_in_json(client: TestClient) -> None:
    response = await client.delete(f"/v1/sessions/{SAMPLE_ID}/upload", headers=AUTH)
    assert response.status == 405
    assert await response.json() == {"error": "method_not_allowed"}


@pytest.mark.parametrize("session_id", ["a.b", "x" * 65, "sesión", "a%20b", "con espacio", "a~b"])
async def test_a_session_id_outside_the_pattern_is_400(client: TestClient, home: Path, session_id: str) -> None:
    for method, path in [
        ("GET", f"/v1/sessions/{session_id}/upload"),
        ("PUT", f"/v1/sessions/{session_id}/upload?offset=0"),
        ("POST", f"/v1/sessions/{session_id}/upload/complete"),
        ("GET", f"/v1/sessions/{session_id}/live"),
    ]:
        response = await client.request(method, path, headers=AUTH)
        assert response.status == 400, (method, path)
        assert await response.json() == {"error": "bad_session_id"}
    assert not (home / "sessions").exists()


async def test_the_longest_valid_session_id_is_accepted(client: TestClient) -> None:
    response = await client.get(f"/v1/sessions/{'A_z-9' * 12 + 'abcd'}/upload", headers=AUTH)
    assert response.status == 200


# --------------------------------------------------------------------------------------------- el fichero del token


def test_the_token_is_created_once_and_kept(tmp_path: Path) -> None:
    token, created = load_or_create_token(tmp_path)
    assert created
    assert len(token) == 32  # secrets.token_urlsafe(24)
    assert (tmp_path / "token.txt").read_text(encoding="utf-8") == token + "\n"
    again, created_again = load_or_create_token(tmp_path)
    assert (again, created_again) == (token, False)


def test_an_empty_token_file_gets_a_new_token(tmp_path: Path) -> None:
    (tmp_path / "token.txt").write_text("  \n", encoding="utf-8")
    token, created = load_or_create_token(tmp_path)
    assert created
    assert read_token(tmp_path) == token


def test_check_bearer_never_raises() -> None:
    assert check_bearer(None, TOKEN) is False
    assert check_bearer("", TOKEN) is False
    assert check_bearer("Bearer ñandú", TOKEN) is False
    assert check_bearer(f"Bearer {TOKEN}", TOKEN) is True


def test_a_token_file_saved_with_a_bom_still_reads_the_same(tmp_path: Path) -> None:
    (tmp_path / "token.txt").write_text(TOKEN + "\r\n", encoding="utf-8-sig")
    assert read_token(tmp_path) == TOKEN


@pytest.mark.parametrize(
    "raw",
    [b"Bearer t\xf6ken", b"Bearer \xed\xa0\x80", b"B\xe9arer x"],
    ids=["latin-1", "sustituto", "esquema"],
)
async def test_a_header_that_is_not_utf8_is_not_authorized_and_not_a_500(client: TestClient, raw: bytes) -> None:
    # aiohttp entrega esos bytes como sustitutos (de U+DC80 a U+DCFF); codificarlos sin cuidado lanzaría y daría
    # un 500. Se manda a mano porque el cliente de aiohttp no deja escribir una cabecera así.
    for path, expected in ((b"/v1/hello", b"200"), (f"/v1/sessions/{SAMPLE_ID}/upload".encode(), b"401")):
        reader, writer = await asyncio.open_connection(client.server.host, client.server.port)
        request = b"GET " + path + b" HTTP/1.1\r\nHost: pc\r\nAuthorization: " + raw + b"\r\nConnection: close\r\n\r\n"
        writer.write(request)
        await writer.drain()
        response = await asyncio.wait_for(reader.read(), timeout=5)
        writer.close()
        await writer.wait_closed()
        status_line = response.split(b"\r\n", 1)[0]
        assert status_line.split(b" ")[1] == expected, response
        if expected == b"200":
            assert b'"authorized": false' in response
