"""Qué direcciones puede atender el servicio (contrato §5.6; `protocol.md` §2.1).

Escucha en todas las interfaces (`0.0.0.0`), porque la IP del PC en la red de casa no se conoce de antemano, y
rechaza con 403 a quien no venga de una red admitida antes de mirar nada más. Es la segunda barrera: la primera es la
regla del cortafuegos de Windows, solo para el perfil privado (`README.md`).

Por defecto, `192.168.0.0/16` y el propio PC. **No** `10.0.0.0/8` entero: el PC tiene un adaptador de VPN en
10.2.0.2, y admitir esa red sería admitir lo que llegue por la VPN. Una red de casa que no sea 192.168.x.x se añade
con `LECTIO_FUERZA_ALLOW`.
"""

from __future__ import annotations

import ipaddress
import os
from collections.abc import Iterable, Mapping

ENV_ALLOW = "LECTIO_FUERZA_ALLOW"
DEFAULT_NETWORKS = ("192.168.0.0/16", "127.0.0.0/8", "::1/128")

Network = ipaddress.IPv4Network | ipaddress.IPv6Network


def parse_networks(text: str) -> list[Network]:
    """Redes en CIDR separadas por comas; los huecos se ignoran y una que no se entiende es un error.

    Se aceptan bits de máquina (`192.168.1.39/24` es `192.168.1.0/24`): es lo que se copia de `ipconfig`.
    """
    networks: list[Network] = []
    for item in text.split(","):
        item = item.strip()
        if not item:
            continue
        try:
            networks.append(ipaddress.ip_network(item, strict=False))
        except ValueError as exc:
            raise ValueError(f"{ENV_ALLOW}: {item!r} no es una red en CIDR (por ejemplo, 10.0.0.0/24)") from exc
    return networks


def allowed_networks(env: Mapping[str, str] | None = None) -> list[Network]:
    """Las de fábrica y las de `LECTIO_FUERZA_ALLOW`."""
    env = os.environ if env is None else env
    return parse_networks(",".join(DEFAULT_NETWORKS)) + parse_networks(env.get(ENV_ALLOW, ""))


def is_allowed(address: str | None, networks: Iterable[Network]) -> bool:
    """Si una dirección de origen es de alguna red admitida; una que no se entiende, no lo es."""
    if not address:
        return False
    try:
        ip = ipaddress.ip_address(address.split("%", 1)[0])  # sin la zona de una IPv6 de enlace (fe80::1%3)
    except ValueError:
        return False
    # Con un socket de doble pila, una IPv4 llega como ::ffff:192.168.1.5: se juzga como la IPv4 que es.
    if isinstance(ip, ipaddress.IPv6Address) and ip.ipv4_mapped is not None:
        ip = ip.ipv4_mapped
    return any(ip.version == network.version and ip in network for network in networks)
