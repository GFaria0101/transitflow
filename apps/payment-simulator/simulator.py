#!/usr/bin/env python3
"""Simulador do provedor de pagamentos.

Imita a página de pagamento hospedada de um provedor real: o portal redireciona o passageiro para
cá, ele confirma ou recusa, o simulador envia o resultado para a API (callback autenticado com o
token do cliente ``payment-simulator``) e devolve o passageiro ao portal.

O retorno do navegador não carrega o resultado: a API só confia no callback, como faria com um
provedor de verdade. Só usa a biblioteca padrão.
"""
import html
import json
import logging
import os
import re
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from dataclasses import dataclass, field
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

log = logging.getLogger("payment-simulator")

REFERENCE = re.compile(r"^PAY-[0-9A-F]{20}$")
AMOUNT = re.compile(r"^\d{1,8}(\.\d{1,2})?$")
CURRENCY = re.compile(r"^[A-Z]{3}$")
RESULTS = {"CONFIRMED", "DECLINED"}


@dataclass
class Settings:
    api_url: str = os.environ.get("API_URL", "http://localhost:8080")
    token_url: str = os.environ.get(
        "TOKEN_URL", "http://localhost:8180/realms/transitflow/protocol/openid-connect/token")
    client_id: str = os.environ.get("CLIENT_ID", "payment-simulator")
    client_secret: str = os.environ.get("CLIENT_SECRET", "payment-simulator-dev-secret")
    allowed_return_origins: list[str] = field(default_factory=lambda: [
        origin.strip() for origin in os.environ.get("ALLOWED_RETURN_ORIGINS", "http://localhost:5173").split(",")
        if origin.strip()])
    port: int = int(os.environ.get("PORT", "8090"))


class CallbackError(Exception):
    pass


class ProviderClient:
    """Obtém o token por client credentials (com cache) e envia o callback à API."""

    def __init__(self, settings: Settings):
        self.settings = settings
        self._token: str | None = None
        self._expires_at = 0.0
        self._lock = threading.Lock()

    def token(self) -> str:
        with self._lock:
            if self._token is None or time.monotonic() >= self._expires_at:
                form = urllib.parse.urlencode({
                    "grant_type": "client_credentials",
                    "client_id": self.settings.client_id,
                    "client_secret": self.settings.client_secret,
                }).encode()
                try:
                    with urllib.request.urlopen(self.settings.token_url, data=form, timeout=10) as response:
                        body = json.loads(response.read())
                except (urllib.error.URLError, ValueError) as error:
                    raise CallbackError(f"falha ao obter token: {error}") from error
                self._token = body["access_token"]
                # Renova um pouco antes de expirar
                self._expires_at = time.monotonic() + max(int(body.get("expires_in", 60)) - 30, 5)
            return self._token

    def send(self, reference: str, result: str) -> dict:
        event = {"eventId": str(uuid.uuid4()), "providerReference": reference, "result": result}
        request = urllib.request.Request(
            f"{self.settings.api_url}/api/v1/payment-provider/callbacks",
            data=json.dumps(event).encode(),
            method="POST",
            headers={"Content-Type": "application/json", "Authorization": f"Bearer {self.token()}"},
        )
        try:
            with urllib.request.urlopen(request, timeout=10) as response:
                answer = json.loads(response.read() or b"{}")
        except urllib.error.HTTPError as error:
            raise CallbackError(f"API respondeu HTTP {error.code}") from error
        except urllib.error.URLError as error:
            raise CallbackError(f"API indisponível: {error.reason}") from error
        log.info("callback %s %s %s -> %s", event["eventId"], reference, result, answer.get("outcome"))
        return answer


def allowed_return(url: str, origins: list[str]) -> bool:
    """Evita redirecionamento aberto: só volta para o portal configurado."""
    parsed = urllib.parse.urlsplit(url)
    origin = f"{parsed.scheme}://{parsed.netloc}"
    return parsed.scheme in ("http", "https") and origin in origins


def checkout_page(reference: str, amount: str, currency: str, return_url: str) -> str:
    e = html.escape
    return f"""<!doctype html>
<html lang="pt-BR"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Pagamento simulado</title>
<style>
 body {{ font-family: system-ui, sans-serif; background: #eef1f6; margin: 0; display: grid; place-items: center; min-height: 100vh; }}
 main {{ background: #fff; padding: 28px; border-radius: 12px; width: min(380px, 92vw); box-shadow: 0 4px 20px rgb(0 0 0 / .08); }}
 h1 {{ font-size: 1.1rem; margin: 0 0 4px; }} .tag {{ color: #6b7280; font-size: .85rem; margin: 0 0 20px; }}
 .amount {{ font-size: 2rem; font-weight: 700; margin: 0 0 4px; }} code {{ color: #374151; }}
 form {{ display: grid; gap: 10px; margin-top: 24px; }}
 button {{ font: inherit; padding: 10px; border-radius: 8px; border: 1px solid #d1d5db; background: #fff; cursor: pointer; }}
 button[value=CONFIRMED] {{ background: #2846c4; border-color: #2846c4; color: #fff; }}
</style></head>
<body><main>
<h1>Provedor de pagamentos</h1>
<p class="tag">Ambiente simulado: nenhum valor é cobrado.</p>
<p class="amount">{e(amount)} {e(currency)}</p>
<p>Referência <code>{e(reference)}</code></p>
<form method="post" action="/checkout">
 <input type="hidden" name="reference" value="{e(reference)}">
 <input type="hidden" name="return" value="{e(return_url)}">
 <button name="result" value="CONFIRMED">Confirmar pagamento</button>
 <button name="result" value="DECLINED">Recusar pagamento</button>
</form>
</main></body></html>"""


def error_page(message: str) -> str:
    return (f"<!doctype html><html lang=\"pt-BR\"><meta charset=\"utf-8\"><title>Erro</title>"
            f"<body style=\"font-family:system-ui;padding:40px\"><h1>Pagamento não concluído</h1>"
            f"<p role=\"alert\">{html.escape(message)}</p></body></html>")


def make_handler(settings: Settings, client: ProviderClient):
    class Handler(BaseHTTPRequestHandler):
        server_version = "payment-simulator"

        def do_GET(self):
            url = urllib.parse.urlsplit(self.path)
            if url.path == "/health":
                return self._send(HTTPStatus.OK, "text/plain", "ok")
            if url.path != "/checkout":
                return self._send(HTTPStatus.NOT_FOUND, "text/html", error_page("Página não encontrada."))
            query = dict(urllib.parse.parse_qsl(url.query))
            reference = query.get("reference", "")
            amount = query.get("amount", "")
            currency = query.get("currency", "")
            return_url = query.get("return", "")
            if not (REFERENCE.match(reference) and AMOUNT.match(amount) and CURRENCY.match(currency)):
                return self._send(HTTPStatus.BAD_REQUEST, "text/html", error_page("Pedido de pagamento inválido."))
            if not allowed_return(return_url, settings.allowed_return_origins):
                return self._send(HTTPStatus.BAD_REQUEST, "text/html", error_page("Endereço de retorno não permitido."))
            return self._send(HTTPStatus.OK, "text/html", checkout_page(reference, amount, currency, return_url))

        def do_POST(self):
            if urllib.parse.urlsplit(self.path).path != "/checkout":
                return self._send(HTTPStatus.NOT_FOUND, "text/html", error_page("Página não encontrada."))
            length = min(int(self.headers.get("Content-Length") or 0), 4096)
            form = dict(urllib.parse.parse_qsl(self.rfile.read(length).decode()))
            reference = form.get("reference", "")
            result = form.get("result", "")
            return_url = form.get("return", "")
            if not REFERENCE.match(reference) or result not in RESULTS:
                return self._send(HTTPStatus.BAD_REQUEST, "text/html", error_page("Pedido de pagamento inválido."))
            if not allowed_return(return_url, settings.allowed_return_origins):
                return self._send(HTTPStatus.BAD_REQUEST, "text/html", error_page("Endereço de retorno não permitido."))
            try:
                client.send(reference, result)
            except CallbackError as error:
                log.warning("callback não enviado: %s", error)
                return self._send(HTTPStatus.BAD_GATEWAY, "text/html",
                                  error_page(f"Não foi possível avisar a loja ({error}). Tente novamente."))
            self.send_response(HTTPStatus.SEE_OTHER)
            self.send_header("Location", return_url)
            self.end_headers()

        def _send(self, status: HTTPStatus, content_type: str, body: str):
            data = body.encode()
            self.send_response(status)
            self.send_header("Content-Type", f"{content_type}; charset=utf-8")
            self.send_header("Content-Length", str(len(data)))
            self.send_header("X-Frame-Options", "DENY")
            self.end_headers()
            self.wfile.write(data)

        def log_message(self, fmt, *args):
            log.debug(fmt, *args)

    return Handler


def serve(settings: Settings) -> ThreadingHTTPServer:
    return ThreadingHTTPServer(("0.0.0.0", settings.port), make_handler(settings, ProviderClient(settings)))


if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
    config = Settings()
    server = serve(config)
    log.info("ouvindo na porta %s, API em %s", config.port, config.api_url)
    server.serve_forever()
