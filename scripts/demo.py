#!/usr/bin/env python3
"""Demonstração do fluxo de compra do TransitFlow contra a API local.

Faz o papel do passageiro e do simulador de pagamentos:
  1. cria um usuário e um cartão;
  2. envia a compra duas vezes com a mesma Idempotency-Key;
  3. envia o resultado do pagamento (com opção de duplicar ou atrasar o callback);
  4. acompanha a compra até um estado final e mostra o cartão.

Só usa a biblioteca padrão. Exemplo:
  python scripts/demo.py --product MONTHLY_PASS --duplicate-callback
"""
import argparse
import json
import sys
import time
import urllib.error
import urllib.request
import uuid

FINAL = {"COMPLETED", "PAYMENT_DECLINED", "LOADING_FAILED"}


def call(base, method, path, body=None, headers=None):
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(base + path, data=data, method=method)
    request.add_header("Content-Type", "application/json")
    for key, value in (headers or {}).items():
        request.add_header(key, value)
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            return response.status, dict(response.headers), json.loads(response.read() or b"null")
    except urllib.error.HTTPError as error:
        return error.code, dict(error.headers), json.loads(error.read() or b"null")


def step(text):
    print(f"\n== {text}")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--product", default="MONTHLY_PASS", choices=["MONTHLY_PASS", "SINGLE_TRIP"])
    parser.add_argument("--result", default="CONFIRMED", choices=["CONFIRMED", "DECLINED"])
    parser.add_argument("--duplicate-callback", action="store_true", help="reenvia o mesmo callback")
    parser.add_argument("--delay", type=float, default=0.0, help="segundos antes do callback")
    parser.add_argument("--timeout", type=float, default=60.0)
    parser.add_argument("--no-wait", action="store_true", help="só envia compra e pagamento, sem acompanhar")
    parser.add_argument("--expect", help="estado final esperado (padrão: COMPLETED, ou PAYMENT_DECLINED se recusado)")
    args = parser.parse_args()
    expected = args.expect or ("COMPLETED" if args.result == "CONFIRMED" else "PAYMENT_DECLINED")
    base = args.base_url.rstrip("/")

    step("Usuário e cartão")
    status, _, user = call(base, "POST", "/api/v1/users",
                           {"externalId": f"demo-{uuid.uuid4()}", "displayName": "Passageiro Demo"})
    assert status == 201, (status, user)
    status, _, card = call(base, "POST", f"/api/v1/users/{user['id']}/cards")
    assert status == 201, (status, card)
    print(f"cartão {card['number']} ({card['id']})")

    step("Compra enviada duas vezes com a mesma Idempotency-Key")
    key = str(uuid.uuid4())
    body = {"cardId": card["id"], "productCode": args.product}
    first_status, _, purchase = call(base, "POST", "/api/v1/purchases", body, {"Idempotency-Key": key})
    second_status, headers, replay = call(base, "POST", "/api/v1/purchases", body, {"Idempotency-Key": key})
    print(f"1ª: HTTP {first_status} compra {purchase['id']} {purchase['status']} {purchase['amount']} {purchase['currency']}")
    print(f"2ª: HTTP {second_status} compra {replay['id']} Idempotent-Replayed={headers.get('Idempotent-Replayed')}")
    assert purchase["id"] == replay["id"]

    step(f"Simulador de pagamentos: {args.result}")
    if args.delay:
        print(f"aguardando {args.delay}s antes do callback")
        time.sleep(args.delay)
    event = {"eventId": str(uuid.uuid4()), "providerReference": purchase["payment"]["providerReference"],
             "result": args.result}
    for attempt in range(2 if args.duplicate_callback else 1):
        status, _, answer = call(base, "POST", "/api/v1/payment-provider/callbacks", event)
        print(f"callback {attempt + 1}: HTTP {status} {answer}")

    if args.no_wait:
        print(f"\ncompra {purchase['id']}")
        return 0

    step("Acompanhando a compra")
    deadline = time.monotonic() + args.timeout
    last = None
    while time.monotonic() < deadline:
        _, _, current = call(base, "GET", f"/api/v1/purchases/{purchase['id']}")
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
    _, _, details = call(base, "GET", f"/api/v1/cards/{card['id']}")
    for product in details["products"]:
        print(f"{product['productCode']}: válido de {product['validFrom']} até {product['validUntil']}"
              + (f", viagens {product['tripsRemaining']}" if product["tripsRemaining"] is not None else ""))
    if not details["products"]:
        print("nenhum título carregado")
    if current["status"] != expected:
        print(f"\nERRO: estado final {current['status']}, esperado {expected}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
