"""Las direcciones que el servicio atiende (contrato §5.6; `protocol.md` §2.1)."""

from __future__ import annotations

import ipaddress
from pathlib import Path
from typing import Any

import pytest
from aiohttp import WSServerHandshakeError
from support import AUTH, SAMPLE_ID, example_json, session_dir

from fuerza.netcheck import DEFAULT_NETWORKS, ENV_ALLOW, allowed_networks, is_allowed, parse_networks

DEFAULTS = allowed_networks({})


@pytest.mark.parametrize(
    "address",
    ["192.168.1.39", "192.168.0.1", "192.168.255.254", "127.0.0.1", "127.8.9.10", "::1", "::ffff:192.168.1.5"],
)
def test_the_home_network_and_the_pc_itself_are_admitted(address: str) -> None:
    assert is_allowed(address, DEFAULTS)


@pytest.mark.parametrize(
    "address",
    [
        "10.2.0.2",  # el adaptador de la VPN del PC: por eso no se admite 10.0.0.0/8 entero
        "10.0.0.5",
        "172.16.0.1",
        "8.8.8.8",
        "192.169.0.1",
        "::ffff:10.2.0.2",
        "fe80::1%3",
        "2001:db8::1",
        "",
        None,
        "no es una IP",
    ],
)
def test_anything_else_is_rejected(address: str | None) -> None:
    assert not is_allowed(address, DEFAULTS)


def test_the_defaults_are_the_ones_of_the_contract() -> None:
    assert DEFAULT_NETWORKS == ("192.168.0.0/16", "127.0.0.0/8", "::1/128")
    assert ipaddress.ip_network("10.0.0.0/8") not in DEFAULTS


def test_more_networks_come_from_the_environment() -> None:
    networks = allowed_networks({ENV_ALLOW: " 10.0.0.0/24 , ,172.16.5.7/16,fd00::/8 "})
    assert is_allowed("10.0.0.200", networks)
    assert is_allowed("172.16.200.1", networks)  # los bits de máquina se aceptan: 172.16.5.7/16 es 172.16.0.0/16
    assert is_allowed("fd00::5", networks)
    assert not is_allowed("10.0.1.1", networks)
    assert is_allowed("192.168.1.39", networks)  # las de fábrica siguen


@pytest.mark.parametrize("text", ["10.0.0.0/33", "casa", "10.0.0.0/24;192.168.0.0/16", "300.1.1.1/8"])
def test_a_network_that_cannot_be_read_is_an_error_not_ignored(text: str) -> None:
    with pytest.raises(ValueError, match=ENV_ALLOW):
        parse_networks(text)


# --------------------------------------------------------------------------------------------- el servicio


@pytest.fixture
async def lan_only(make_client: Any) -> Any:
    """El servicio admitiendo solo 192.168.0.0/16: el cliente de los tests, en 127.0.0.1, queda fuera."""
    return await make_client(networks=tuple(parse_networks("192.168.0.0/16")))


async def test_a_rejected_address_gets_403_even_for_hello(lan_only: Any) -> None:
    for headers in ({}, AUTH):
        response = await lan_only.get("/v1/hello", headers=headers)
        assert response.status == 403
        assert await response.json() == example_json("forbidden.json")
        assert response.headers.get("Connection", "").lower() == "close"


async def test_a_rejected_address_cannot_open_the_live(lan_only: Any, home: Path) -> None:
    with pytest.raises(WSServerHandshakeError) as error:
        await lan_only.ws_connect(f"/v1/sessions/{SAMPLE_ID}/live", headers=AUTH)
    assert error.value.status == 403
    assert not session_dir(home).exists()


async def test_a_rejected_address_cannot_upload(lan_only: Any, home: Path) -> None:
    response = await lan_only.put(f"/v1/sessions/{SAMPLE_ID}/upload?offset=0", data=b"x" * 100, headers=AUTH)
    assert response.status == 403
    assert not session_dir(home).exists()


async def test_the_network_is_checked_before_the_token(lan_only: Any) -> None:
    # Sin token y desde fuera: 403, no 401. A quien no es de la red no se le dice ni que hace falta un token.
    response = await lan_only.get(f"/v1/sessions/{SAMPLE_ID}/upload")
    assert response.status == 403


async def test_an_extra_network_lets_the_address_in(make_client: Any) -> None:
    client = await make_client(networks=tuple(parse_networks("192.168.0.0/16,127.0.0.1/32")))
    response = await client.get("/v1/hello")
    assert response.status == 200
