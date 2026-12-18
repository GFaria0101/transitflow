#!/usr/bin/env python3
"""Localiza uma compra em todos os componentes: spans no Jaeger e logs no Loki.

Busca os traces marcados com ``transitflow.purchase_id`` na API e no processador e os logs com
``purchase_id``, e imprime uma linha do tempo única. Os dados levam alguns segundos para chegar
(envio em lote), por isso o script tenta de novo até ``--wait`` segundos.

  python scripts/trace_purchase.py 276ceedc-543d-4be2-9520-1fe2fab2df40
  python scripts/trace_purchase.py <id> --require transitflow-api,transitflow-loading-processor

Sai com código 1 se algum serviço exigido não aparecer nos traces e nos logs. Só usa a biblioteca padrão.
"""
import argparse
import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone

SERVICES = ["transitflow-api", "transitflow-loading-processor"]
TAG = "transitflow.purchase_id"


def get_json(url):
    with urllib.request.urlopen(url, timeout=10) as response:
        return json.loads(response.read())


def find_spans(jaeger, purchase_id):
    """Traces que têm algum span com a compra (API v3 do Jaeger, formato OTLP); todos os spans deles."""
    now = datetime.now(timezone.utc)
    spans = {}
    for service in SERVICES:
        query = urllib.parse.urlencode({
            "query.service_name": service,
            "query.attributes": json.dumps({TAG: purchase_id}),
            "query.start_time_min": (now - timedelta(hours=6)).strftime("%Y-%m-%dT%H:%M:%SZ"),
            "query.start_time_max": (now + timedelta(minutes=5)).strftime("%Y-%m-%dT%H:%M:%SZ"),
        })
        try:
            data = get_json(f"{jaeger}/api/v3/traces?{query}")
        except urllib.error.HTTPError as error:
            if error.code == 404:  # nenhum trace encontrado
                continue
            sys.exit(f"Jaeger respondeu HTTP {error.code} em {jaeger}")
        except urllib.error.URLError as error:
            sys.exit(f"Jaeger indisponível em {jaeger}: {error}")
        for resource in data.get("result", {}).get("resourceSpans", []):
            attributes = {a["key"]: a["value"].get("stringValue") for a in resource["resource"].get("attributes", [])}
            for scope in resource.get("scopeSpans", []):
                for span in scope.get("spans", []):
                    started, ended = int(span["startTimeUnixNano"]), int(span["endTimeUnixNano"])
                    status = span.get("status", {}).get("code")
                    spans[span["spanId"]] = {
                        "time": started / 1e9,
                        "service": attributes.get("service.name", "?"),
                        "trace": span["traceId"],
                        "name": span["name"],
                        "duration_ms": (ended - started) / 1e6,
                        "error": status in (2, "STATUS_CODE_ERROR"),
                    }
    return list(spans.values())


def find_logs(loki, purchase_id):
    query = urllib.parse.urlencode({
        "query": f'{{service_name=~"transitflow-.+"}} | purchase_id="{purchase_id}"',
        "start": str(int((time.time() - 6 * 3600) * 1e9)),
        "limit": 500,
        "direction": "forward",
    })
    try:
        result = get_json(f"{loki}/loki/api/v1/query_range?{query}")["data"]["result"]
    except urllib.error.URLError as error:
        sys.exit(f"Loki indisponível em {loki}: {error}")
    lines = []
    for stream in result:
        labels = stream["stream"]
        for value in stream["values"]:
            ns, line = value[0], value[1]
            lines.append({
                "time": int(ns) / 1e9,
                "service": labels.get("service_name", "?"),
                "level": labels.get("severity_text") or labels.get("detected_level", ""),
                "trace": labels.get("trace_id", ""),
                "line": line,
            })
    return lines


def fmt(ts):
    return datetime.fromtimestamp(ts, tz=timezone.utc).strftime("%H:%M:%S.%f")[:-3]


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("purchase_id")
    parser.add_argument("--jaeger-url", default="http://localhost:16686")
    parser.add_argument("--loki-url", default="http://localhost:3100")
    parser.add_argument("--wait", type=float, default=30.0, help="segundos esperando os dados chegarem")
    parser.add_argument("--require", default="", help="serviços que precisam aparecer, separados por vírgula")
    args = parser.parse_args()
    required = {s for s in args.require.split(",") if s}

    deadline = time.monotonic() + args.wait
    while True:
        spans = find_spans(args.jaeger_url.rstrip("/"), args.purchase_id)
        logs = find_logs(args.loki_url.rstrip("/"), args.purchase_id)
        seen_traces = {s["service"] for s in spans}
        seen_logs = {l["service"] for l in logs}
        missing = {s for s in required if s not in seen_traces or s not in seen_logs}
        if (spans or logs) and not missing:
            break
        if time.monotonic() >= deadline:
            break
        time.sleep(2)

    # Numerados na ordem em que começaram
    first_seen = {}
    for span in sorted(spans, key=lambda x: x["time"]):
        first_seen.setdefault(span["trace"], span["time"])
    traces = sorted(first_seen, key=first_seen.get)
    print(f"Compra {args.purchase_id}: {len(traces)} trace(s), {len(spans)} span(s), {len(logs)} log(s)\n")
    events = [(s["time"], "span", s) for s in spans] + [(l["time"], "log", l) for l in logs]
    for ts, kind, item in sorted(events, key=lambda e: e[0]):
        trace = traces.index(item["trace"]) + 1 if item["trace"] in traces else "-"
        if kind == "span":
            flag = " ERRO" if item["error"] else ""
            print(f"{fmt(ts)}  {item['service']:<30} trace {trace}  span {item['name']} ({item['duration_ms']:.1f} ms){flag}")
        else:
            print(f"{fmt(ts)}  {item['service']:<30} trace {trace}  log  {item['level']:<5} {item['line']}")

    print()
    for i, trace in enumerate(traces, 1):
        print(f"trace {i}: {args.jaeger_url.rstrip('/')}/trace/{trace}")
    if missing:
        for service in sorted(missing):
            where = [name for name, seen in (("traces", seen_traces), ("logs", seen_logs)) if service not in seen]
            print(f"\nERRO: {service} não aparece em {' e '.join(where)}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
