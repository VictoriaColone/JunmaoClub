#!/usr/bin/env python3
"""Render the production host policy. Write to a staging file and run nginx -t before installing."""
from argparse import ArgumentParser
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
    ~^GET:/api/v1/(auth/session|club|catalog/games|players|applications|orders)$ 1;
    ~^GET:/api/v1/orders/[A-Za-z0-9_-]+$ 1;
    ~^POST:/api/v1/orders/[A-Za-z0-9_-]+/(assign|review-refund|refund|cancel)$ 1;
    ~^GET:/api/v1/catalog/escorts/[A-Za-z0-9_-]+/(avatar|voice)$ 1;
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
    ~^/api/v1/auth/ "$host:$binary_remote_addr";
}
limit_req_zone $jm_login_key zone=jm_login:10m rate=2r/s;
limit_req_zone $binary_remote_addr zone=jm_browser:10m rate=20r/s;
limit_req_zone $binary_remote_addr zone=jm_native:10m rate=20r/s;
limit_req_zone $binary_remote_addr zone=jm_ops:10m rate=20r/s;
limit_req_zone $binary_remote_addr zone=jm_notice:10m rate=30r/s;
limit_req_status 429;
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
    ssl_reject_handshake on;
    access_log off;
    return 421;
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
    client_body_timeout 10s;
    client_header_timeout 10s;
    access_log /var/log/nginx/junmao-access.log jm_origin;
    error_log /var/log/nginx/junmao-error.log warn;
    gzip on;
    gzip_comp_level 5;
    gzip_min_length 1024;
    gzip_vary on;
    gzip_types text/plain text/css application/json application/javascript image/svg+xml;
    add_header X-Content-Type-Options nosniff always;
    add_header Referrer-Policy strict-origin-when-cross-origin always;
    add_header X-Frame-Options DENY always;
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
        proxy_connect_timeout 3s;
        proxy_hide_header X-Powered-By;
"""


def api_locations(kind, domain):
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

    def location(path, extra="", stream=False):
        selector = "= " if path else "^~ "
        timeout = 75 if stream else 30
        return f"""
    location {selector}/api/v1/{path} {{{rules}
        limit_req zone=jm_{kind} burst=40 nodelay;
        limit_req zone=jm_login burst=10 nodelay;{extra}
        proxy_pass http://jm_service/v1/{path};{PROXY}
        proxy_read_timeout {timeout}s;
    }}
"""
    return location("") if kind == "ops" else (
        location("account/profile", "\n        client_max_body_size 768k;")
        + location("players/events", "\n        proxy_buffering off;\n        proxy_cache off;", True)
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


def reserved_host(host, stage, server, mobile, primary):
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
        http += f"    location / {{ return 308 https://{host}$request_uri; }}\n"
        locations += mobile(host) + api_locations("browser", host.removeprefix("www."))
    else:
        http += "    location / { return 404; }\n"
    return http + "}\n" + server(host, locations, host)


def render(web, port=8092, domain="veteranclub.icu", *, h5_stages=None):
    if not re.fullmatch(r"(?:[a-z0-9-]+[.])+[a-z]{2,63}", domain) or not 1 <= port <= 65535:
        raise ValueError("Invalid base domain or backend port")
    if not re.fullmatch(r"/[a-zA-Z0-9_./-]+", str(web)) or ".." in Path(web).parts:
        raise ValueError("Invalid release path")
    www, ops, api, notify = (f"{x}.{domain}" for x in ("www", "ops", "api", "notify"))
    verification = verification_location(www)
    names = H5_NAMES if domain == "veteranclub.icu" else ()
    stages = h5_stages or {}
    if set(stages).difference(names):
        raise ValueError("Unexpected H5 hostname")
    # Keep the former cached www -> apex redirects from looping.
    base = POLICY + f"""
upstream jm_service {{
    server 127.0.0.1:{port};
    keepalive 16;
}}
map $args $jm_www_args {{
    "" "?entry=www";
    ~(^|&)entry=www(&|$) "?$args";
    default "?entry=www&$args";
}}
server {{
    listen 80;
    listen [::]:80;
    server_name {domain} {www} {ops} {api} {notify};
    access_log /var/log/nginx/junmao-access.log jm_origin;
    location ^~ /.well-known/acme-challenge/ {{
        root /var/www/junmao-acme;
        try_files $uri =404;
    }}
{verification}
    location / {{ return 308 https://$host$request_uri; }}
}}
"""
    def server(host, locations, cert="junmao-interfaces"):
        return f"""
server {{
    server_name {host};{TLS}
    ssl_certificate /etc/letsencrypt/live/{cert}/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/{cert}/privkey.pem;
{locations}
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
    old_admin = f"""
    location ~ ^/(home/admin/?|admin(/(home/?|index[.]html)?)?)$ {{ return 302 https://{ops}/; }}
"""
    def mobile(host, extra=""):
        return frontend("mobile") + extra + f"""
    location ^~ /mobile/static/ {{ try_files $uri =404; }}
    location ~ ^/(mobile(/.*)?|index[.]html)$ {{ return 302 https://{host}/$is_args$args; }}
"""
    apex = f"""
    location = / {{ return 302 https://{www}/$jm_www_args; }}
    location ~ ^/(MP_verify_[A-Za-z0-9]+[.]txt|mobile(/.*)?|index[.]html)$ {{
        return 302 https://{www}$request_uri;
    }}
"""
    return (
        base
        + server(domain, apex + old_admin, domain)
        + server(www, mobile(www, old_admin + verification) + api_locations("browser", domain) + callbacks(), domain)
        + server(ops, frontend("admin") + old_admin + api_locations("ops", domain))
        + server(api, api_locations("native", domain))
        + server(notify, callbacks())
        + "".join(reserved_host(host, stages.get(host, "pending"), server, mobile, www) for host in names)
    )


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--web-root", required=True, type=Path)
    parser.add_argument("--port", default=8092, type=int)
    parser.add_argument("--h5-stage", action="append", nargs=2, default=[], metavar=("HOST", "STAGE"),
                        help="Explicit stage per reserved www name: pending (default), certificate, verify, entry or site.")
    args = parser.parse_args()
    if len(dict(args.h5_stage)) != len(args.h5_stage):
        parser.error("Specify each reserved hostname at most once")
    print(render(args.web_root, args.port, h5_stages=dict(args.h5_stage)), end="")
