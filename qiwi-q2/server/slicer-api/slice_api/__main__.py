"""Command line: ``python -m slice_api {serve,pair,rotate-token,profiles,openapi}``."""

from __future__ import annotations

import argparse
import ipaddress
import json
import logging
import sys
import time
from pathlib import Path
from urllib.parse import urlsplit

from . import API_VERSION, __version__
from .config import LOOPBACK_HOSTS, Settings, lan_allowed_from_env
from .lan import MdnsAdvertiser, lan_addresses, looks_like_container_ip, preferred_lan_addresses
from .security import (
    PairingStore,
    TokenStore,
    format_short_code,
    install_log_redaction,
    pairing_payload,
)

QR_DISCLAIMER = (
    "Este QR/código é do QIWI (servidor de fatiamento). NÃO é o QR de pareamento da QIDI e\n"
    "não dá acesso à impressora. Código e QR são CURTOS e de uso único, trocados pelo app em\n"
    "POST /v1/pairing/exchange. Nunca exponha este serviço na internet (sem port-forward)."
)


def _is_loopback(host: str) -> bool:
    if host in LOOPBACK_HOSTS:
        return True
    try:
        return ipaddress.ip_address(host).is_loopback
    except ValueError:
        return False


def cmd_serve(args: argparse.Namespace) -> int:
    settings = Settings.from_env()
    allow_lan = args.allow_lan or lan_allowed_from_env()
    if not _is_loopback(args.host) and not allow_lan:
        print(
            f"Recusado: bind em {args.host} expõe o serviço fora desta máquina.\n"
            "Use --allow-lan (ou QIWI_SLICER_ALLOW_LAN=1) apenas em rede doméstica confiável.\n"
            "Nunca faça port-forward deste serviço no roteador.",
            file=sys.stderr,
        )
        return 2
    if not _is_loopback(args.host):
        print("AVISO: servindo na LAN. Não faça port-forward; para acesso externo use VPN própria.", file=sys.stderr)

    import uvicorn

    from .app import create_app

    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    install_log_redaction()
    if settings.engine == "orca" and not settings.orca_version:
        from .autoprofile import detect_orca_version

        detected = detect_orca_version(settings.orca_binary)
        if detected:
            logging.getLogger("slice_api").info("versão do OrcaSlicer detectada: %s", detected)
            settings = settings.with_overrides(orca_version=detected)
    lan = not _is_loopback(args.host)
    if not lan:
        addresses: list[str] = []
    elif args.host in {"0.0.0.0", "::"}:
        addresses = preferred_lan_addresses()
    else:
        addresses = [args.host]
    _print_urls(settings, args.port, addresses if lan else None)
    advertiser = None
    if lan and (settings.mdns if settings.mdns is not None else True):
        advertiser = MdnsAdvertiser(args.port, __version__, API_VERSION, addresses)
        advertiser.start()
    app = create_app(settings)
    try:
        uvicorn.run(
            app,
            host=args.host,
            port=args.port,
            proxy_headers=False,
            server_header=False,
            log_level="info",
            access_log=True,
            limit_concurrency=64,
            timeout_keep_alive=10,
        )
    finally:
        if advertiser is not None:
            advertiser.stop()
    return 0


def _print_urls(settings: Settings, port: int, addresses: list[str] | None) -> None:
    if addresses is None:
        print(f"Servindo só nesta máquina: http://127.0.0.1:{port} (use -Lan/--lan para o celular)", file=sys.stderr)
        return
    if settings.public_url:
        print(f"URL para digitar no app: {settings.public_url}", file=sys.stderr)
    elif addresses:
        print("URL(s) para digitar no app (mesma rede Wi-Fi da Q2):", file=sys.stderr)
        for ip in addresses:
            print(f"  http://{ip}:{port}", file=sys.stderr)
    print("Para parear o celular: python -m slice_api pair", file=sys.stderr)


def _validate_url(url: str) -> str:
    parts = urlsplit(url)
    if parts.scheme not in {"http", "https"} or not parts.hostname:
        raise SystemExit("--url precisa ser http(s)://host:porta")
    if parts.username or parts.password or parts.query or parts.fragment:
        raise SystemExit("--url não pode conter credenciais, query ou fragmento")
    try:
        ip = ipaddress.ip_address(parts.hostname)
        if ip.is_global:
            print("AVISO: a URL aponta para IP público. Use o IP da LAN (ou VPN); sem port-forward.", file=sys.stderr)
    except ValueError:
        pass
    return url.rstrip("/")


def _candidate_urls(settings: Settings, port: int) -> tuple[list[str], list[str]]:
    """(urls, avisos): PUBLIC_URL configurada ou IPs privados detectados nesta máquina."""
    if settings.public_url:
        return [_validate_url(settings.public_url)], []
    warnings = []
    addresses = lan_addresses()
    good = [ip for ip in addresses if not looks_like_container_ip(ip)]
    if addresses and not good:
        warnings.append(
            "Só achei IPs internos de container (172.16-31.x). No Docker, defina QIWI_PUBLIC_URL no .env "
            "com o IP do PC na rede de casa (ex.: http://192.168.0.10:8787)."
        )
    if not addresses:
        warnings.append("Nenhum IP de rede local detectado. Informe --url http://<IP-do-PC>:<porta>.")
    return [f"http://{ip}:{port}" for ip in (good or addresses)], warnings


def cmd_pair(args: argparse.Namespace) -> int:
    settings = Settings.from_env()
    tokens = TokenStore(settings.token_file)
    token, created = tokens.ensure()
    if args.url:
        urls, url_warnings = [_validate_url(args.url)], []
    else:
        urls, url_warnings = _candidate_urls(settings, args.port)
    url = urls[0] if urls else f"http://127.0.0.1:{args.port}"
    store = PairingStore(settings.pairing_file)
    pairing_token, expires_at, short_code, code_expires_at = store.create_pair(
        args.ttl or settings.pairing_ttl_s, args.code_ttl or settings.pairing_code_ttl_s
    )
    payload = pairing_payload(url, pairing_token, expires_at)
    if args.json:
        print(json.dumps(payload, separators=(",", ":")))
        return 0
    minutes = max(1, round((code_expires_at - time.time()) / 60))
    print(QR_DISCLAIMER)
    print()
    print("=" * 60)
    print("  No app QIWI: Configurações > Servidor de fatiamento")
    print("  1) Endereço do servidor:")
    for candidate in urls or [url]:
        print(f"       {candidate}")
    print(f"  2) Código de pareamento:  {format_short_code(short_code)}")
    print(f"     (vale {minutes} min, uma única vez)")
    print("=" * 60)
    for warning in url_warnings:
        print(f"AVISO: {warning}")
    print()
    if created:
        print(f"Token criado em {settings.token_file} (permissão 0600).")
    if args.show_token:
        print("Token Bearer de longo prazo (só se o app pedir digitação manual):")
        print(f"  {token}")
        print()
    print("Ou escaneie o QR QIWI abaixo (validade curta, uso único). Payload:")
    print(f"  {json.dumps(payload, separators=(',', ':'))}")
    try:
        import qrcode  # type: ignore[import-not-found]

        qr = qrcode.QRCode(border=1)
        qr.add_data(json.dumps(payload, separators=(",", ":")))
        qr.print_ascii(invert=True)
    except ImportError:
        print("\n(Para ver o QR no terminal: pip install qrcode, ou use 'qrencode -t ansiutf8 <payload>'.)")
    return 0


def cmd_profiles(args: argparse.Namespace) -> int:
    from .autoprofile import detect_orca_version, ensure_auto_profiles
    from .profiles import ProfileRepository

    settings = Settings.from_env()
    version = settings.orca_version or detect_orca_version(settings.orca_binary)
    status = ensure_auto_profiles(
        settings.auto_profiles_dir, settings.orca_binary, version, settings.orca_resources_dir
    )
    print(json.dumps(status.public(), indent=2, ensure_ascii=False))
    repo = ProfileRepository(settings.profiles_dir, settings.expected_printer_models, status.root)
    for profile in repo.list():
        print(f"\n[{profile.id}] fonte={profile.source} utilizável={profile.usable} placa={profile.default_bed_type}")
        for problem in profile.problems:
            print(f"  problema: {problem}")
        for key, name in profile.quality_presets().items():
            print(f"  qualidade {key:9s} -> {name}")
        if args.verbose:
            for kind in ("machine", "process", "filament"):
                for preset in profile.presets[kind]:
                    print(
                        f"  {kind:8s} {preset.name}{'  PROBLEMAS: ' + '; '.join(preset.problems) if preset.problems else ''}"
                    )
    return 0 if status.state == "ready" or settings.profiles_dir.is_dir() else 1


def cmd_rotate(_: argparse.Namespace) -> int:
    settings = Settings.from_env()
    TokenStore(settings.token_file).rotate()
    print(f"Novo token gravado em {settings.token_file}. Pareie o app de novo (python -m slice_api pair).")
    return 0


def cmd_openapi(args: argparse.Namespace) -> int:
    from .app import build_openapi, create_app

    app = create_app(Settings(data_dir=Path("/nonexistent-openapi-only"), engine="fake"))
    text = json.dumps(build_openapi(app), indent=2, ensure_ascii=False, sort_keys=False) + "\n"
    if args.output == "-":
        sys.stdout.write(text)
    else:
        Path(args.output).write_text(text, encoding="utf-8")
        print(f"OpenAPI gravado em {args.output}")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="python -m slice_api", description="QIWI slice-api")
    sub = parser.add_subparsers(dest="command", required=True)

    serve = sub.add_parser("serve", help="inicia o servidor HTTP")
    serve.add_argument("--host", default="127.0.0.1", help="padrão 127.0.0.1 (somente esta máquina)")
    serve.add_argument("--port", type=int, default=8787)
    serve.add_argument("--allow-lan", action="store_true", help="permite bind fora do loopback (LAN confiável)")
    serve.set_defaults(func=cmd_serve)

    pair = sub.add_parser("pair", help="imprime código curto, URL(s) da LAN e QR QIWI")
    pair.add_argument(
        "--url", default=None, help="URL que o celular usará (padrão: QIWI_SLICER_PUBLIC_URL ou IPs detectados)"
    )
    pair.add_argument("--port", type=int, default=8787, help="porta usada nas URLs detectadas (padrão 8787)")
    pair.add_argument("--ttl", type=int, default=None, help="validade do QR em segundos (30..3600)")
    pair.add_argument("--code-ttl", type=int, default=None, help="validade do código curto em segundos (60..3600)")
    pair.add_argument("--show-token", action="store_true", help="mostra também o token Bearer de longo prazo")
    pair.add_argument("--json", action="store_true", help="imprime só o payload JSON do QR")
    pair.set_defaults(func=cmd_pair)

    profiles = sub.add_parser("profiles", help="gera/mostra os perfis Q2 automáticos e os presets de qualidade")
    profiles.add_argument("-v", "--verbose", action="store_true", help="lista todos os presets")
    profiles.set_defaults(func=cmd_profiles)

    rotate = sub.add_parser("rotate-token", help="gera novo token (revoga o anterior)")
    rotate.set_defaults(func=cmd_rotate)

    openapi = sub.add_parser("openapi", help="gera o documento OpenAPI")
    openapi.add_argument("--output", default="-")
    openapi.set_defaults(func=cmd_openapi)

    args = parser.parse_args(argv)
    return int(args.func(args))


if __name__ == "__main__":
    sys.exit(main())
