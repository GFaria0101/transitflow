#!/usr/bin/env python3
"""Demonstração do fluxo de compra do TransitFlow contra o ambiente local (docker compose).

Faz o papel do passageiro e do simulador de pagamentos, com tokens do Keycloak:
  1. o passageiro entra (password grant do cliente transitflow-cli, só em desenvolvimento);
  2. emite um cartão e envia a compra duas vezes com a mesma Idempotency-Key;
  3. o simulador obtém um token próprio (client credentials) e envia o resultado do pagamento;
  4. o passageiro acompanha a compra até um estado final;
  5. outro passageiro tenta ver o cartão e recebe 404.

Usuários e senhas são os do realm de desenvolvimento (infra/keycloak). Só usa a biblioteca padrão:
  python scripts/demo.py --product MONTHLY_PASS --duplicate-callback
"""
import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

FINAL = {"COMPLETED", "PAYMENT_DECLINED", "LOADING_FAILED"}
KEYCLOAK = os.environ.get("KEYCLOAK_URL", "http://localhost:8180")
TOKEN_URL = f"{KEYCLOAK}/realms/transitflow/protocol/openid-connect/token"
SIMULATOR_SECRET = os.environ.get("PAYMENT_SIMULATOR_SECRET", "payment-simulator-dev-secret")


def token(form):
    request = urllib.request.Request(TOKEN_URL, data=urllib.parse.urlencode(form).encode(), method="POST")
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            return json.loads(response.read())["access_token"]
    except urllib.error.HTTPError as error:
        sys.exit(f"falha ao obter token ({form.get('username', form['client_id'])}): "
                 f"HTTP {error.code} {error.read().decode()}")


def login(username):
    password = os.environ.get(f"{username.upper()}_PASSWORD") or os.environ.get(
        "TRANSITFLOW_DEMO_PASSWORD", f"{username}-dev-password")
    return token({"grant_type": "password", "client_id": "transitflow-cli",
                  "username": username, "password": password})


def simulator_token():
    return token({"grant_type": "client_credentials", "client_id": "payment-simulator",
                  "client_secret": SIMULATOR_SECRET})


def call(base, method, path, bearer=None, body=None, headers=None):
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(base + path, data=data, method=method)
    request.add_header("Content-Type", "application/json")
    if bearer:
        request.add_header("Authorization", f"Bearer {bearer}")
    for key, value in (headers or {}).items():
        request.add_header(key, value)
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            return response.status, dict(response.headers), json.loads(response.read() or b"null")
    except urllib.error.HTTPError as error:
        raw = error.read()
        try:
            payload = json.loads(raw or b"null")
        except ValueError:
            payload = raw.decode(errors="replace")
        return error.code, dict(error.headers), payload


def step(text):
    print(f"\n== {text}")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--user", default="ana", help="passageiro que compra")
    parser.add_argument("--other-user", default="bruno", help="passageiro que tenta ver o cartão alheio")
    parser.add_argument("--product", default="MONTHLY_PASS", choices=["MONTHLY_PASS", "SINGLE_TRIP"])
    parser.add_argument("--result", default="CONFIRMED", choices=["CONFIRMED", "DECLINED"])
    parser.add_argument("--duplicate-callback", action="store_true", help="reenvia o mesmo callback")
    parser.add_argument("--delay", type=float, default=0.0, help="segundos antes do callback")
    parser.add_argument("--timeout", type=float, default=60.0)
    parser.add_argument("--no-wait", action="store_true", help="só envia compra e pagamento, sem acompanhar")
    parser.add_argument("--expect", help="estado final esperado (padrão: COMPLETED, ou PAYMENT_DECLINED se recusado)")
    parser.add_argument("--expect-attempts", type=int, help="número de tentativas de carregamento esperado")
    args = parser.parse_args()
    expected = args.expect or ("COMPLETED" if args.result == "CONFIRMED" else "PAYMENT_DECLINED")
    base = args.base_url.rstrip("/")

    step(f"Login de {args.user} e emissão de cartão")
    passenger = login(args.user)
    status, _, me = call(base, "GET", "/api/v1/me", passenger)
    assert status == 200, (status, me)
    status, _, card = call(base, "POST", "/api/v1/me/cards", passenger)
    assert status == 201, (status, card)
    print(f"{me['username']}: cartão {card['number']} ({card['id']})")

    step("Compra enviada duas vezes com a mesma Idempotency-Key")
    key = str(uuid.uuid4())
    body = {"cardId": card["id"], "productCode": args.product}
    first_status, _, purchase = call(base, "POST", "/api/v1/purchases", passenger, body, {"Idempotency-Key": key})
    assert first_status == 201, (first_status, purchase)
    second_status, headers, replay = call(base, "POST", "/api/v1/purchases", passenger, body, {"Idempotency-Key": key})
    print(f"1ª: HTTP {first_status} compra {purchase['id']} {purchase['status']} {purchase['amount']} {purchase['currency']}")
    print(f"2ª: HTTP {second_status} compra {replay['id']} Idempotent-Replayed={headers.get('Idempotent-Replayed')}")
    assert purchase["id"] == replay["id"]

    step(f"Simulador de pagamentos: {args.result}")
    if args.delay:
        print(f"aguardando {args.delay}s antes do callback")
        time.sleep(args.delay)
    simulator = simulator_token()
    event = {"eventId": str(uuid.uuid4()), "providerReference": purchase["payment"]["providerReference"],
             "result": args.result}
    for attempt in range(2 if args.duplicate_callback else 1):
        status, _, answer = call(base, "POST", "/api/v1/payment-provider/callbacks", simulator, event)
        print(f"callback {attempt + 1}: HTTP {status} {answer}")

    if args.no_wait:
        print(f"\ncompra {purchase['id']}")
        return 0

    step("Acompanhando a compra")
    deadline = time.monotonic() + args.timeout
    last = None
    while time.monotonic() < deadline:
        _, _, current = call(base, "GET", f"/api/v1/purchases/{purchase['id']}", passenger)
        loading = current.get("loading") or {}
        snapshot = (current["status"], loading.get("status"), loading.get("attempts"))
        if snapshot != last:
            print(f"compra={snapshot[0]} carregamento={snapshot[1]} tentativas={snapshot[2]}"
                  + (f" erro={loading.get('lastError')}" if loading.get("lastError") else ""))
            last = snapshot
        if current["status"] in FINAL:
            break
        time.sleep(0.5)
    else:
        print("tempo esgotado sem estado final")
        return 1

    step("Cartão")
    _, _, details = call(base, "GET", f"/api/v1/cards/{card['id']}", passenger)
    for product in details["products"]:
        print(f"{product['productCode']}: válido de {product['validFrom']} até {product['validUntil']}"
              + (f", viagens {product['tripsRemaining']}" if product["tripsRemaining"] is not None else ""))
    if not details["products"]:
        print("nenhum título carregado")

    step("Autorização")
    intruder_status, _, _ = call(base, "GET", f"/api/v1/cards/{card['id']}", login(args.other_user))
    anonymous_status, _, _ = call(base, "GET", f"/api/v1/cards/{card['id']}")
    print(f"{args.other_user} consulta o cartão de {args.user}: HTTP {intruder_status}")
    print(f"sem token: HTTP {anonymous_status}")

    print(f"\ncompra: {purchase['id']}")

    errors = []
    if current["status"] != expected:
        errors.append(f"estado final {current['status']}, esperado {expected}")
    attempts = (current.get("loading") or {}).get("attempts")
    if args.expect_attempts is not None and attempts != args.expect_attempts:
        errors.append(f"{attempts} tentativas de carregamento, esperado {args.expect_attempts}")
    if intruder_status != 404:
        errors.append(f"cartão alheio devolveu {intruder_status}, esperado 404")
    if anonymous_status != 401:
        errors.append(f"requisição sem token devolveu {anonymous_status}, esperado 401")
    for error in errors:
        print(f"\nERRO: {error}")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
