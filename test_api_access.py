#!/usr/bin/env python3
"""
Check SPTrans authentication and live positions without displaying credentials.

Usage:
    test_api_access.py [--token-file=<path>] [--route=<route>] [--timeout=<seconds>]
    test_api_access.py --help
    test_api_access.py --version

Options:
    --token-file=<path>   UTF-8 token file [default: token.txt].
    --route=<route>       Route identifier [default: 8085-10].
    --timeout=<seconds>   Timeout per request [default: 20].
    --help               Show usage.
    --version            Show version.

Paths are relative to the current working directory. Surrounding whitespace and
an optional UTF-8 BOM are removed from the token. Internal whitespace is rejected.
The token is sent only to the official HTTPS API. Cookies remain in memory.
Exit statuses: 0 successful check (including no vehicles), 1 authentication
rejected, 2 configuration error, 3 HTTP/network/response error, 4 route not found.
"""

from http.cookiejar import CookieJar
import json
import math
from pathlib import Path
import re
import sys
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import HTTPCookieProcessor, HTTPRedirectHandler, Request, build_opener

from docopt import docopt


__VERSION__ = "2026-12-02T0143Z"
API_BASE_URL = "https://api.olhovivo.sptrans.com.br/v2.1"
MAX_RESPONSE_BYTES = 2_000_000


class RejectRedirects(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        """
        Prevent credential-bearing requests from following redirects.
        """
        return None


def read_token(token_path: Path) -> str:
    """
    Read one token, allowing surrounding whitespace and a UTF-8 BOM.
    """
    token = token_path.read_text(encoding="utf-8-sig").strip()
    if not token or any(character.isspace() for character in token):
        raise ValueError("The token file must contain one non-empty token without internal whitespace.")
    return token


def request_json(opener, endpoint: str, parameters: dict, timeout_seconds: float,
                 method: str = "GET"):
    """
    Request bounded JSON over HTTPS using the current in-memory session.
    """
    request = Request(
        API_BASE_URL + endpoint + "?" + urlencode(parameters),
        data=b"" if method == "POST" else None,
        headers={"Accept": "application/json", "User-Agent": "CircularCollider/" + __VERSION__},
        method=method,
    )
    with opener.open(request, timeout=timeout_seconds) as response:
        body = response.read(MAX_RESPONSE_BYTES + 1)
    if len(body) > MAX_RESPONSE_BYTES:
        raise ValueError("Response exceeds the size limit.")
    return json.loads(body)


def http_error_summary(error: HTTPError) -> str:
    """
    Report status and a numeric service error code without echoing remote text.
    """
    summary = f"HTTP {error.code}."
    try:
        payload = json.loads(error.read(65536))
    except (OSError, ValueError):
        return summary
    if isinstance(payload, dict):
        error_code = payload.get("error_code")
        if type(error_code) is int and 1000 <= error_code <= 9999:
            summary += f" Service error code: {error_code}."
            if error_code == 1010:
                summary += " Cloudflare rejected the client signature; token validity is unverified."
    return summary


def main() -> int:
    """
    Authenticate, resolve the selected route and count returned vehicle positions.
    """
    options = docopt(__doc__, version=__VERSION__)
    try:
        timeout_seconds = float(options["--timeout"])
        if not math.isfinite(timeout_seconds) or timeout_seconds <= 0:
            raise ValueError
        route = options["--route"]
        if not re.fullmatch(r"[0-9A-Za-z]{4}-[0-9]{2}", route):
            raise ValueError
    except ValueError:
        print("Specify a route such as 8085-10 and a positive, finite timeout.", file=sys.stderr)
        return 2
    try:
        token = read_token(Path(options["--token-file"]))
    except (OSError, UnicodeError):
        print("Cannot read the token file as UTF-8. Check its path and permissions.", file=sys.stderr)
        return 2
    except ValueError:
        print("The token file must contain one non-empty token without internal whitespace.", file=sys.stderr)
        return 2

    opener = build_opener(HTTPCookieProcessor(CookieJar()), RejectRedirects())
    stage = "Authentication"
    try:
        authenticated = request_json(opener, "/Login/Autenticar", {"token": token}, timeout_seconds, "POST")
        token = None
        if authenticated is False:
            print("Authentication rejected. Check the registered application token.", file=sys.stderr)
            return 1
        if authenticated is not True:
            raise ValueError("Unexpected authentication response.")
        print("Authentication succeeded.", flush=True)

        stage = "Route lookup"
        route_number, route_variant = route.split("-")
        lines = request_json(opener, "/Linha/Buscar", {"termosBusca": route_number}, timeout_seconds)
        if not isinstance(lines, list) or any(not isinstance(line, dict) for line in lines):
            raise ValueError("Unexpected route response.")
        matches = [line for line in lines if str(line.get("lt")) == route_number
                   and str(line.get("tl")) == str(int(route_variant))]
        if not matches:
            print(f"No exact match for {route}.")
            return 4
        for line in matches:
            line_code = line.get("cl")
            if type(line_code) is not int:
                raise ValueError("Missing numeric line code.")
            stage = "Vehicle positions"
            positions = request_json(opener, "/Posicao/Linha", {"codigoLinha": line_code}, timeout_seconds)
            if not isinstance(positions, dict) or not isinstance(positions.get("vs"), list):
                raise ValueError("Unexpected position response.")
            print(f"{route}, line code {line_code}: {len(positions['vs'])} vehicle position(s).", flush=True)
        print("API access check passed. An empty vehicle list does not establish that service is unavailable.")
        return 0
    except HTTPError as error:
        print(f"{stage}: {http_error_summary(error)}", file=sys.stderr)
    except (URLError, OSError):
        print(f"{stage}: connection failed. Check network access, TLS trust and service availability.", file=sys.stderr)
    except (ValueError, TypeError):
        print(f"{stage}: the service returned an unexpected response.", file=sys.stderr)
    return 3


if __name__ == "__main__":
    sys.exit(main())
