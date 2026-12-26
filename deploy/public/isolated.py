#!/usr/bin/env python3
"""Render the production host policy. Write to a staging file and run nginx -t before installing."""
from argparse import ArgumentParser, BooleanOptionalAction
from ipaddress import ip_network
from pathlib import Path
import re


# Only the two requested www names are reserved. DNS changes do not advance the stage.
H5_NAMES = ("www.junmaoclub.com", "www.junmaoclub.cn")


# Only the two exact /payments/ routes below may reach the notification handlers.
# H5 and old mini-program releases share the user API during migration.
POLICY = r"""
map $uri $jm_user_route {
    default 0;
    ~^/api/v1/auth/sms/login/acceptance(/|$) 0;
    ~^/api/v1/payments/(notify|wechat-virtual/push)(/|$) 0;
    ~^/api/v1/auth/(account|contact|logout|password|phone|session|sms|wechat)(/|$) 1;
    ~^/api/v1/(account|applications|catalog|club|orders|payments|player|players|products|wallet)(/|$) 1;
}
map $uri $jm_mini_route {
    ~^/api/v1/(auth/(phone|wechat)/h5|payments/wechat)(/|$) 0;
    default $jm_user_route;
}
map "$request_method:$uri" $jm_staff_route {
    default 0;
    ~^[A-Z]+:/api/v1/admin/ 1;
    ~^POST:/api/v1/auth/(staff/login|logout)$ 1;
    ~^GET:/api/v1/auth/staff/wechat/status$ 1;
    ~^POST:/api/v1/auth/staff/wechat/(start|poll|cancel|bind|pair|unbind)$ 1;
    ~^POST:/api/v1/auth/staff/club-applications(/status)?$ 1;
    ~^GET:/api/v1/(auth/session|club|catalog/games|players|applications|orders)$ 1;
    ~^GET:/api/v1/orders/[A-Za-z0-9_-]+$ 1;
    ~^POST:/api/v1/orders/[A-Za-z0-9_-]+/(assign|review-refund|refund|cancel)$ 1;
    ~^GET:/api/v1/catalog/clubs/[A-Za-z0-9_-]+/banners/[A-Za-z0-9_-]+/(cover|activity)$ 1;
    ~^GET:/api/v1/catalog/escorts/[A-Za-z0-9_-]+/(avatar|voice)$ 1;
    ~^GET:/api/v1/catalog/games/[A-Za-z0-9_-]+/icon$ 1;
    ~^GET:/api/v1/catalog/share/cover$ 1;
}
map $http_x_session_audience $jm_user_client {
    default 0;
    "" 1;
    user 1;
}
map $http_x_session_audience $jm_staff_client {
    default 0;
    "" 1;
    staff 1;
}
map "$request_method:$arg_timestamp:$arg_nonce:$arg_signature:$arg_echostr:$arg_msg_signature:$arg_encrypt_type" $jm_push_params {
    default 0;
    ~^GET:[^:]+:[^:]+:[^:]+:[^:]+: 1;
    ~^POST:[^:]+:[^:]+:[^:]*:[^:]*:[^:]+:aes$ 1;
}
map $uri $jm_login_key {
    default "";
    /api/v1/auth/staff/wechat/poll "";
    ~^/api/v1/auth/ "$host:$binary_remote_addr";
}
# Share the write budget across client hosts. Notifications have a separate zone.
map "$request_method:$uri" $jm_write_key {
    default "";
    ~^(POST|PATCH|DELETE):/api/v1/(auth|account|applications|orders|payments|player|wallet|admin)(/|$) $binary_remote_addr;
}
map $uri $jm_no_store {
    default "";
    ~^/api(/|$) "private, no-store";
    ~^/mobile/static/staff-wechat/ "private, no-store";
}
map $request_uri $jm_redirect_path {
    default /;
    ~^(/[^?]*) $1;
}
limit_req_zone $jm_write_key zone=jm_write:5m rate=5r/s;
limit_req_zone $binary_remote_addr zone=jm_assets:5m rate=60r/s;
limit_conn_zone $binary_remote_addr zone=jm_connections:5m;
limit_conn_zone $binary_remote_addr zone=jm_streams:5m;
limit_req_zone $jm_login_key zone=jm_login:10m rate=2r/s;
limit_req_zone $binary_remote_addr zone=jm_browser:10m rate=20r/s;
limit_req_zone $binary_remote_addr zone=jm_native:10m rate=20r/s;
limit_req_zone $binary_remote_addr zone=jm_ops:10m rate=20r/s;
limit_req_zone $binary_remote_addr zone=jm_notice:10m rate=30r/s;
limit_req_status 429;
limit_conn_status 429;
limit_req_log_level notice;
limit_conn_log_level notice;
log_format jm_origin '$host $remote_addr $request_method $uri $status $request_time';

server {
    listen 80 default_server;
    listen [::]:80 default_server;
    server_name _;
    access_log off;
    return 421;
}
server {
    listen 443 ssl default_server;
    listen [::]:443 ssl default_server;
    server_name _;
    # Protocol negotiation uses the default server before selecting a virtual host.
    ssl_protocols TLSv1.2 TLSv1.3;
    ssl_session_tickets off;
    ssl_reject_handshake on;
    access_log off;
    return 421;
}
"""

HTTP_REDIRECT = """
    # Do not redirect a credential-bearing write or reflect plaintext query parameters.
    location ~* ^/api(/|$) { return 403; }
    location / {
        if ($request_method !~ ^(GET|HEAD)$) { return 405; }
        return 308 https://$host$jm_redirect_path;
    }
"""

TLS = """
    listen 443 ssl;
    listen [::]:443 ssl;
    if ($ssl_server_name != $host) { return 421; }
    ssl_protocols TLSv1.2 TLSv1.3;
    ssl_session_cache shared:JunmaoTLS:10m;
    ssl_session_timeout 10m;
    ssl_session_tickets off;
    client_max_body_size 64k;
    client_body_buffer_size 64k;
    client_body_timeout 10s;
    client_header_timeout 10s;
    access_log /var/log/nginx/junmao-access.log jm_origin;
    # WAF and upstream diagnostics can include matched values or full URLs.
    error_log /var/log/nginx/junmao-error.log crit;
    limit_conn jm_connections 64;
    limit_req zone=jm_assets burst=120 nodelay;
    gzip on;
    gzip_comp_level 5;
    gzip_min_length 1024;
    gzip_vary on;
    gzip_types text/plain text/css application/javascript image/svg+xml;
    add_header X-Content-Type-Options nosniff always;
    add_header Referrer-Policy strict-origin always;
    add_header X-Frame-Options DENY always;
    add_header Content-Security-Policy "base-uri 'self'; object-src 'none'; frame-ancestors 'none'; upgrade-insecure-requests" always;
    add_header Cache-Control $jm_no_store always;
    add_header Strict-Transport-Security "max-age=31536000" always;
"""

PROXY = """
        proxy_http_version 1.1;
        proxy_set_header Connection "";
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For "";
        proxy_set_header X-Forwarded-Host $host;
        proxy_set_header X-Forwarded-Proto https;
        proxy_set_header Forwarded "";
        proxy_set_header Ali-Real-Client-IP "";
        proxy_set_header X-Junmao-Origin "";
        proxy_set_header Accept-Encoding "";
        proxy_cache off;
        proxy_max_temp_file_size 0;
        proxy_hide_header Cache-Control;
        proxy_hide_header Expires;
        gzip off;
        proxy_connect_timeout 3s;
        proxy_hide_header X-Powered-By;
"""


def api_locations(kind, domain, waf):
    role = "staff" if kind == "ops" else "user"
    route = {"ops": "staff", "browser": "user", "native": "mini"}[kind]
    rules = f"""
        if ($jm_{route}_route = 0) {{ return 404; }}
        if ($jm_{role}_client = 0) {{ return 403; }}
        proxy_set_header X-Session-Audience {role};"""
    if kind == "native":
        rules += """
        if ($http_origin != "") { return 403; }
        proxy_set_header Cookie "";
        proxy_hide_header Set-Cookie;"""
    else:
        host = "ops" if kind == "ops" else "www"
        rules += f"""
        if ($http_origin !~* ^(https://{host}[.]{domain.replace('.', '[.]')})?$) {{ return 403; }}"""
        if kind == "ops":
            rules += """
        proxy_set_header X-Client-Type h5;"""

    def location(path, extra="", stream=False, prefix=False):
        selector = "^~ " if prefix or not path else "= "
        timeout = 75 if stream else 30
        filtering = "\n        modsecurity on;" if waf else ""
        return f"""
    location {selector}/api/v1/{path} {{{rules}{filtering}
        limit_req zone=jm_{kind} burst=40 nodelay;
        limit_req zone=jm_write burst=15 nodelay;
        limit_req zone=jm_login burst=10 nodelay;{extra}
        proxy_pass http://jm_service/v1/{path};{PROXY}
        proxy_read_timeout {timeout}s;
    }}
"""
    if kind == "ops":
        image_limits = "\n        client_max_body_size 768k;\n        client_body_buffer_size 768k;"
        payout_limits = "\n        client_max_body_size 128k;\n        client_body_buffer_size 128k;"
        return (
            location("admin/club-banners", image_limits)
            + location("admin/share", image_limits)
            + location("auth/staff/club-applications", payout_limits)
            # The slash-terminated proxy below would otherwise redirect the club list request.
            + location("admin/clubs")
            + location("admin/clubs/", payout_limits, prefix=True)
            + location("admin/games", payout_limits)
            + location("admin/games/", payout_limits, prefix=True)
            + location("")
        )
    return (
        location("account/profile", "\n        client_max_body_size 768k;\n        client_body_buffer_size 768k;")
        + location("players/events", "\n        proxy_buffering off;\n        limit_conn jm_connections 64;\n        limit_conn jm_streams 24;", True)
        + location("")
    )


def callbacks():
    result = ""
    for path, methods in [("notify/wechat", "POST"), ("wechat-virtual/push", "GET|POST")]:
        check = "\n        if ($jm_push_params = 0) { return 400; }" if path.endswith("/push") else ""
        result += f"""
    location = /api/v1/payments/{path} {{
        if ($request_method !~ ^({methods})$) {{ return 405; }}{check}
        limit_req zone=jm_notice burst=100 nodelay;
        proxy_set_header Cookie "";
        proxy_set_header Authorization "";
        proxy_set_header X-Session-Audience "";
        proxy_set_header X-Client-Type "";
        proxy_hide_header Set-Cookie;
        proxy_pass http://jm_service/v1/payments/{path};{PROXY}
        proxy_read_timeout 30s;
    }}
"""
    return result


def verification_location(host, directory="/var/www/junmao-wechat-verification"):
    return f"""
    location ~ ^/MP_verify_[A-Za-z0-9]+[.]txt$ {{
        if ($host != {host}) {{ return 404; }}
        root {directory};
        default_type text/plain;
        disable_symlinks on;
        limit_except GET {{ deny all; }}
        try_files $uri =404;
    }}
"""


def reserved_host(host, stage, server, mobile, primary, waf):
    """Keep a pending name closed even when it starts resolving before approval."""
    if host not in H5_NAMES or stage not in ("pending", "certificate", "verify", "entry", "site"):
        raise ValueError("Unknown H5 host or stage")
    http = f"""
server {{
    listen 80;
    listen [::]:80;
    server_name {host};
    access_log off;
"""
    if stage != "pending":
        http += """
    location ^~ /.well-known/acme-challenge/ {
        root /var/www/junmao-acme;
        limit_except GET { deny all; }
        try_files $uri =404;
    }
"""
    if stage in ("pending", "certificate"):
        return http + f"""
    location / {{ return 444; }}
}}
server {{
    listen 443 ssl;
    listen [::]:443 ssl;
    server_name {host};
    access_log off;
    ssl_reject_handshake on;
    return 444;
}}
"""
    verification = verification_location(host, f"/var/www/junmao-wechat-verification/{host}")
    http += verification
    locations = verification
    if stage == "entry":
        # Only the H5 shell can enter the authorized origin. Browsers retain
        # Vue's hash route. Never copy arbitrary query parameters or proxy APIs.
        entry = f"""
    add_header Cache-Control "no-store" always;
    location ~ ^/(index[.]html|mobile(/(index[.]html)?)?)?$ {{
        if ($request_method !~ ^(GET|HEAD)$) {{ return 405; }}
        return 302 https://{primary}/;
    }}
"""
        http += entry + "    location / { return 404; }\n"
        locations += entry
    elif stage == "site":
        http += HTTP_REDIRECT
        locations += mobile(host) + api_locations("browser", host.removeprefix("www."), waf)
    else:
        http += "    location / { return 404; }\n"
    return http + "}\n" + server(host, locations, host)


def edge_policy(networks):
    """Only trust the actual ESA socket peers. Never trust X-Forwarded-For.

    The separate, root-only map contains a single random token followed by
    ' 1;'. A missing token file prevents activation rather than opening access.
    """
    peers = []
    for line in networks:
        value = line.strip()
        if not value:
            continue
        net = ip_network(value, strict=True)
        if (not net.is_global or net.is_multicast or net.is_reserved
                or net.prefixlen < (8 if net.version == 4 else 24)):
            raise ValueError("Only explicit public ESA origin networks are supported")
        peers.append(str(net))
    peers = sorted(set(peers))
    if not peers:
        raise ValueError("Refusing to activate an empty ESA origin network list")
    entries = "".join(f"    {network} edge;\n" for network in peers)
    trusted = "".join(f"    set_real_ip_from {network};\n" for network in peers)
    policy = """
geo $realip_remote_addr $jm_peer {
    default public;
    127.0.0.1/32 local;
    ::1/128 local;
""" + entries + """}
map $http_x_junmao_origin $jm_origin_token {
    default 0;
    include /etc/nginx/junmao-esa/token.map;
}
map "$jm_peer:$jm_origin_token" $jm_allow_origin {
    default 0;
    "local:0" 1;
    "local:1" 1;
    "edge:1" 1;
}
"""
    guard = trusted + """    real_ip_header Ali-Real-Client-IP;
    real_ip_recursive off;
    if ($jm_allow_origin = 0) { return 403; }
"""
    return policy, guard


def mtls_policy():
    """Use a dedicated client CA for each host. Never trust a source IP header on a direct host."""
    # geo maps malformed inputs to 255.255.255.255. Reject chains and port suffixes
    # before they can be used for accounting or passed to the application.
    return r"""
geo $http_ali_real_client_ip $jm_valid_edge_ip {
    default 1;
    240.0.0.0/4 0;
    0.0.0.0/8 0;
    ::/128 0;
}
map "$ssl_client_verify:$jm_valid_edge_ip:$http_ali_real_client_ip" $jm_cert_ip {
    default "";
    ~^SUCCESS:1:[0-9a-fA-F:.]+$ $http_ali_real_client_ip;
}
map $uri $jm_cert_login_key {
    default "";
    ~^/api/v1/auth/ "$host:$jm_cert_ip";
}
map "$request_method:$uri" $jm_cert_write_key {
    default "";
    ~^(POST|PATCH|DELETE):/api/v1/ $jm_cert_ip;
}
limit_req_zone $jm_cert_login_key zone=jm_cert_login:10m rate=2r/s;
limit_req_zone $jm_cert_write_key zone=jm_cert_write:5m rate=5r/s;
limit_req_zone $jm_cert_ip zone=jm_cert_assets:5m rate=60r/s;
limit_req_zone $jm_cert_ip zone=jm_cert_browser:10m rate=20r/s;
limit_req_zone $jm_cert_ip zone=jm_cert_notice:10m rate=30r/s;
limit_conn_zone $jm_cert_ip zone=jm_cert_connections:5m;
limit_conn_zone $jm_cert_ip zone=jm_cert_streams:5m;
"""


def mtls_locations(host, locations):
    # No shared TLS session between CAs. There is no IP or loopback exception.
    guard = f"""
    ssl_session_cache off;
    ssl_client_certificate /etc/nginx/junmao-esa/{host}.client-ca.pem;
    ssl_verify_client on;
    ssl_verify_depth 1;
    if ($jm_cert_ip = "") {{ return 403; }}
"""
    locations = guard + locations.replace("ssl_session_cache shared:JunmaoTLS:10m;", "")
    locations = locations.replace("proxy_set_header X-Real-IP $remote_addr;", "proxy_set_header X-Real-IP $jm_cert_ip;")
    return locations.replace("limit_req zone=jm_", "limit_req zone=jm_cert_").replace("limit_conn jm_", "limit_conn jm_cert_")


def render(web, port=8092, domain="veteranclub.icu", *, h5_stages=None, waf=True,
           edge_hosts=(), edge_networks=(), mtls_hosts=(), extra_domains=()):
    extra = tuple(dict.fromkeys(extra_domains))
    for item in (domain, *extra):
        if not re.fullmatch(r"(?:[a-z0-9-]+[.])+[a-z]{2,63}", item) or not 1 <= port <= 65535:
            raise ValueError("Invalid base domain or backend port")
    if domain in extra:
        raise ValueError("Duplicate domain")
    if not re.fullmatch(r"/[a-zA-Z0-9_./-]+", str(web)) or ".." in Path(web).parts:
        raise ValueError("Invalid release path")
    www, ops, api, notify = (f"{x}.{domain}" for x in ("www", "ops", "api", "notify"))
    extra_www = {f"www.{d}" for d in extra}
    names = tuple(h for h in (H5_NAMES if domain == "veteranclub.icu" else ()) if h not in extra_www)
    stages = h5_stages or {}
    if set(stages).difference(names):
        raise ValueError("Unexpected H5 hostname")
    h5_hosts = {www} | extra_www | {host for host in names if stages.get(host) == "site"}
    all_interface_hosts = {ops, api, notify} | {f"{x}.{d}" for d in extra for x in ("ops", "api", "notify")}
    if set(mtls_hosts).difference(h5_hosts) or set(mtls_hosts).intersection(edge_hosts):
        raise ValueError("mTLS requires a serving H5 host with exactly one origin policy")
    if set(edge_hosts).difference(h5_hosts | all_interface_hosts):
        raise ValueError("ESA protection requires an explicit, active production host")
    if bool(edge_hosts) != bool(edge_networks):
        raise ValueError("Supply both the ESA host list and the verified origin networks")
    edge, guard = edge_policy(edge_networks) if edge_hosts else ("", "")
    # Keep the former cached www -> apex redirects from looping.
    waf_rules = "modsecurity_rules_file /etc/nginx/junmao-waf/main.conf;\n" if waf else ""
    base = waf_rules + edge + POLICY + (mtls_policy() if mtls_hosts else "") + f"""
upstream jm_service {{
    server 127.0.0.1:{port};
    keepalive 16;
}}
map $args $jm_www_args {{
    "" "?entry=www";
    ~(^|&)entry=www(&|$) "?$args";
    default "?entry=www&$args";
}}"""
    def server(host, locations, cert="junmao-interfaces"):
        content = TLS + (guard if host in edge_hosts else "") + f"""
    ssl_certificate /etc/letsencrypt/live/{cert}/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/{cert}/privkey.pem;
{locations}"""
        if host in mtls_hosts:
            content = mtls_locations(host, content)
        return f"""
server {{
    server_name {host};{content}
    location / {{ return 404; }}
}}
"""

    def frontend(name):
        return f"""
    root {web};
    location = / {{ expires -1; try_files /{name}/index.html =404; }}
    location = /favicon.ico {{ try_files $uri =404; }}
    location ^~ /{name}/assets/ {{ expires 365d; try_files $uri =404; }}
"""
    def mobile(host, extra_loc=""):
        return frontend("mobile") + extra_loc + f"""
    location ^~ /mobile/static/ {{ try_files $uri =404; }}
    location ~ ^/(mobile(/.*)?|index[.]html)$ {{ return 302 https://{host}/$is_args$args; }}
"""

    def domain_suite(d, interface_cert):
        d_www, d_ops, d_api, d_notify = (f"{x}.{d}" for x in ("www", "ops", "api", "notify"))
        d_verification = verification_location(d_www)
        d_old_admin = f"""
    location ~ ^/(home/admin/?|admin(/(home/?|index[.]html)?)?)$ {{ return 302 https://{d_ops}/; }}
"""
        d_apex = f"""
    location = / {{ return 302 https://{d_www}/$jm_www_args; }}
    location ~ ^/(MP_verify_[A-Za-z0-9]+[.]txt|mobile(/.*)?|index[.]html)$ {{
        return 302 https://{d_www}$request_uri;
    }}
"""
        d_http = f"""
server {{
    listen 80;
    listen [::]:80;
    server_name {d} {d_www} {d_ops} {d_api} {d_notify};
    access_log /var/log/nginx/junmao-access.log jm_origin;
    error_log /var/log/nginx/junmao-error.log crit;
    location ^~ /.well-known/acme-challenge/ {{
        root /var/www/junmao-acme;
        try_files $uri =404;
    }}
{d_verification}{HTTP_REDIRECT}
}}
"""
        return (
            d_http
            + server(d, d_apex + d_old_admin, d)
            + server(d_www, mobile(d_www, d_old_admin + d_verification) + api_locations("browser", d, waf) + callbacks(), d)
            + server(d_ops, frontend("admin") + "\n    location = /admin/official { expires -1; try_files /admin/index.html =404; }\n" + d_old_admin + api_locations("ops", d, waf), interface_cert)
            + server(d_api, api_locations("native", d, waf), interface_cert)
            + server(d_notify, callbacks(), interface_cert)
        )

    return (
        base
        + domain_suite(domain, "junmao-interfaces")
        + "".join(domain_suite(d, d) for d in extra)
        + "".join(reserved_host(host, stages.get(host, "pending"), server, mobile, www, waf) for host in names)
    )


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--web-root", required=True, type=Path)
    parser.add_argument("--port", default=8092, type=int)
    parser.add_argument("--waf", action=BooleanOptionalAction, default=True,
                        help="Require ModSecurity and signed OWASP CRS rules (default: enabled)")
    parser.add_argument("--esa-host", action="append", default=[], help="Restrict this migrated TLS hostname to ESA")
    parser.add_argument("--esa-networks", type=Path, help="Verified ESA origin networks, one CIDR per line")
    parser.add_argument("--esa-mtls-host", action="append", default=[],
                        help="Require a dedicated per-host ESA client certificate on this H5 domain")
    parser.add_argument("--h5-stage", action="append", nargs=2, default=[], metavar=("HOST", "STAGE"),
                        help="Explicit stage per reserved www name: pending (default), certificate, verify, entry or site.")
    parser.add_argument("--extra-domain", action="append", default=[],
                        help="Render an additional full-site domain suite (@, www, ops, api, notify) using its own certificate.")
    args = parser.parse_args()
    if len(dict(args.h5_stage)) != len(args.h5_stage):
        parser.error("Specify each reserved hostname at most once")
    networks = args.esa_networks.read_text().splitlines() if args.esa_networks else ()
    print(render(args.web_root, args.port, h5_stages=dict(args.h5_stage), waf=args.waf,
                 edge_hosts=args.esa_host, edge_networks=networks, mtls_hosts=args.esa_mtls_host,
                 extra_domains=args.extra_domain), end="")
