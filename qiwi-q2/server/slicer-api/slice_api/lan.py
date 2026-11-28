"""Rede local: IPs privados deste PC (para o usuário digitar no app) e anúncio mDNS opcional.

mDNS/zeroconf anuncia ``_qiwi-slicer._tcp.local.`` com TXT ``api=v1``, ``ver=<servidor>``,
``path=/v1``. Não anuncia nada se o bind for só loopback. Dentro do Docker (rede bridge)
o multicast não chega à LAN; ali o anúncio vem desligado (``QIWI_SLICER_MDNS=0``).
O anúncio não carrega token nem nada sensível: o app ainda precisa do código de pareamento.
"""

from __future__ import annotations

import contextlib
import ipaddress
import logging
import socket

log = logging.getLogger("slice_api.lan")

SERVICE_TYPE = "_qiwi-slicer._tcp.local."


def _usable(ip: str) -> bool:
    try:
        addr = ipaddress.ip_address(ip)
    except ValueError:
        return False
    return (
        addr.version == 4
        and addr.is_private
        and not addr.is_loopback
        and not addr.is_link_local
        and not addr.is_unspecified
    )


def lan_addresses() -> list[str]:
    """IPv4 privados desta máquina; o da rota padrão primeiro. Sem dependências externas."""
    found: list[str] = []
    # Rota padrão: um socket UDP "conectado" não envia nada, só escolhe a interface.
    for probe in ("192.168.0.1", "10.255.255.255", "172.16.0.1"):
        with contextlib.suppress(OSError), socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
            sock.connect((probe, 9))
            ip = sock.getsockname()[0]
            if _usable(ip) and ip not in found:
                found.append(ip)
    with contextlib.suppress(OSError):
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ip = str(info[4][0])
            if _usable(ip) and ip not in found:
                found.append(ip)
    try:
        import ifaddr  # dependência do zeroconf; opcional

        for adapter in ifaddr.get_adapters():
            for ip in adapter.ips:
                if isinstance(ip.ip, str) and _usable(ip.ip) and ip.ip not in found:
                    found.append(ip.ip)
    except Exception as exc:  # noqa: BLE001 - ifaddr ausente ou falha de SO: só perde candidatos
        log.debug("ifaddr indisponível: %s", exc)
    return found


def preferred_lan_addresses() -> list[str]:
    """Como ``lan_addresses``, mas sem 172.16-31.x (bridge do Docker/WSL) quando há outra opção."""
    found = lan_addresses()
    good = [ip for ip in found if not looks_like_container_ip(ip)]
    return good or found


def lan_urls(port: int, addresses: list[str] | None = None) -> list[str]:
    return [f"http://{ip}:{port}" for ip in (lan_addresses() if addresses is None else addresses)]


def looks_like_container_ip(ip: str) -> bool:
    """172.17-31.x.x costuma ser rede interna do Docker (não alcançável pelo celular)."""
    try:
        return ipaddress.ip_address(ip) in ipaddress.ip_network("172.16.0.0/12")
    except ValueError:
        return False


class MdnsAdvertiser:
    """Anúncio ``_qiwi-slicer._tcp`` via python-zeroconf (opcional)."""

    def __init__(self, port: int, server_version: str, api_version: str, addresses: list[str]) -> None:
        self.port = port
        self.server_version = server_version
        self.api_version = api_version
        self.addresses = addresses
        self._zc = None
        self._info = None

    def service_info(self):
        from zeroconf import ServiceInfo

        host = (socket.gethostname().split(".")[0] or "pc")[:40]
        safe = "".join(ch if ch.isalnum() or ch == "-" else "-" for ch in host).strip("-") or "pc"
        return ServiceInfo(
            SERVICE_TYPE,
            f"QIWI slicer {safe}.{SERVICE_TYPE}",
            port=self.port,
            addresses=[socket.inet_aton(ip) for ip in self.addresses],
            properties={"api": self.api_version, "ver": self.server_version, "path": f"/{self.api_version}"},
            server=f"{safe}.local.",
        )

    def start(self) -> bool:
        if not self.addresses:
            log.warning("mDNS: nenhum IP de LAN detectado; anúncio desligado")
            return False
        try:
            from zeroconf import IPVersion, Zeroconf
        except ImportError:
            log.warning("mDNS: pacote 'zeroconf' não instalado; anúncio desligado")
            return False
        try:
            self._info = self.service_info()
            self._zc = Zeroconf(ip_version=IPVersion.V4Only)
            self._zc.register_service(self._info)
        except Exception as exc:  # noqa: BLE001 - descoberta é opcional; nunca derruba o servidor
            log.warning("mDNS: falha ao anunciar (%s); siga com o IP digitado no app", exc)
            self.stop()
            return False
        log.info("mDNS: anunciando %s em %s porta %d", SERVICE_TYPE, ", ".join(self.addresses), self.port)
        return True

    def stop(self) -> None:
        if self._zc is None:
            return
        with contextlib.suppress(Exception):
            if self._info is not None:
                self._zc.unregister_service(self._info)
        with contextlib.suppress(Exception):
            self._zc.close()
        self._zc = None
