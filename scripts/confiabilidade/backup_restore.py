"""Backup, perda do banco e restauração.

Faz compras, gera um backup lógico (pg_dump), faz mais compras e então destrói o volume do
PostgreSQL. Restaura o backup num banco vazio e confere: os dados são idênticos aos do momento do
backup, as compras posteriores se perderam (RPO = intervalo desde o último backup) e o sistema volta
a vender. Mede o tempo entre a perda e a primeira compra concluída depois da restauração (RTO).

ATENÇÃO: apaga o volume do PostgreSQL do ambiente local.

    python scripts/confiabilidade/backup_restore.py
"""

import argparse
import hashlib
import os
import re
import subprocess
import sys
import time

from comum import RAIZ, RESULTADOS, aguardar, compose, filas, relatorio, salvar, saudavel, sql, valor

TABELAS = {
    "purchase": "id, status, amount, idempotency_key",
    "payment": "id, status, provider_reference",
    "loading": "id, status, attempts",
    "loaded_product": "id, purchase_id",
    "outbox_event": "event_id, published_at is not null",
    "processed_event": "event_id",
    "audit_entry": "id",
    "card": "id, number",
    "app_user": "id, external_id",
}


def demo(*args):
    out = subprocess.run([sys.executable, str(RAIZ / "scripts" / "demo.py"), *args], capture_output=True,
                         text=True, encoding="utf-8", env={**os.environ, "PYTHONIOENCODING": "utf-8"})
    encontrado = re.search(r"^compra:? ([0-9a-f-]{36})$", out.stdout, re.MULTILINE)
    if out.returncode != 0 or not encontrado:
        print(out.stdout, out.stderr)
        raise SystemExit(f"demonstração falhou ({' '.join(args)})")
    return encontrado.group(1)


def retrato():
    """Contagem e hash de cada tabela, ordenados pela chave: dois retratos iguais = mesmos dados."""
    resultado = {}
    for tabela, colunas in TABELAS.items():
        linhas = sql(f"select {colunas} from {tabela} order by 1")
        resultado[tabela] = {
            "linhas": len(linhas),
            "hash": hashlib.sha256("\n".join("|".join(l) for l in linhas).encode()).hexdigest()[:16],
        }
    return resultado


def existe(compra):
    return valor(f"select count(*) from purchase where id = '{compra}'") == "1"


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--compras-antes", type=int, default=5)
    parser.add_argument("--compras-depois", type=int, default=2)
    args = parser.parse_args()

    etapas = []

    def marca(texto, **dados):
        etapas.append({"etapa": texto, **dados})
        detalhes = ", ".join(f"{k}={v}" for k, v in dados.items())
        print(f"== {texto}" + (f" ({detalhes})" if detalhes else ""), flush=True)

    antes = [demo("--product", "SINGLE_TRIP") for _ in range(args.compras_antes)]
    marca("compras antes do backup", quantidade=len(antes))

    RESULTADOS.mkdir(exist_ok=True)
    arquivo = RESULTADOS / "transitflow.dump"
    inicio = time.monotonic()
    with open(arquivo, "wb") as destino:
        subprocess.run(["docker", "compose", "exec", "-T", "postgres", "pg_dump", "-U", "transitflow",
                        "-d", "transitflow", "--format=custom"], cwd=RAIZ, stdout=destino, check=True)
    esperado = retrato()
    marca("backup (pg_dump, formato custom)", segundos=round(time.monotonic() - inicio, 1),
          tamanho_kb=round(arquivo.stat().st_size / 1024))

    depois = [demo("--product", "MONTHLY_PASS") for _ in range(args.compras_depois)]
    marca("compras depois do backup", quantidade=len(depois))

    perda = time.monotonic()
    compose("stop", "api", "loading-processor")
    compose("rm", "-sf", "postgres")
    volumes = subprocess.run(["docker", "volume", "ls", "-q", "--filter", "label=com.docker.compose.project=transitflow"],
                             capture_output=True, text=True, check=True).stdout.split()
    pgdata = next(v for v in volumes if v.endswith("pgdata"))
    subprocess.run(["docker", "volume", "rm", pgdata], check=True, capture_output=True)
    marca("banco perdido: contêiner e volume removidos", volume=pgdata)

    compose("up", "-d", "--wait", "postgres")
    inicio = time.monotonic()
    with open(arquivo, "rb") as origem:
        subprocess.run(["docker", "compose", "exec", "-T", "postgres", "pg_restore", "-U", "transitflow",
                        "-d", "transitflow", "--no-owner", "--exit-on-error"], cwd=RAIZ, stdin=origem, check=True)
    marca("restauração (pg_restore)", segundos=round(time.monotonic() - inicio, 1))
    restaurado = retrato()

    compose("up", "-d", "--wait", "api", "loading-processor")
    aguardar(lambda: saudavel("http://localhost:8080"), 60, 1.0, "a API")
    nova = demo("--product", "SINGLE_TRIP")
    rto = round(time.monotonic() - perda, 1)
    marca("primeira compra concluída após a restauração", compra=nova, rto_segundos=rto)

    diferencas = [t for t in TABELAS if esperado[t] != restaurado[t]]
    perdidas = [c for c in depois if not existe(c)]
    erros = []
    if diferencas:
        erros.append(f"tabelas diferentes do backup: {', '.join(diferencas)}")
    if any(not existe(c) for c in antes):
        erros.append("compras anteriores ao backup não foram restauradas")
    if len(perdidas) != len(depois):
        erros.append("compras posteriores ao backup aparecem no banco restaurado (backup não é o esperado)")
    dlq = filas().get("loading.requested.dlq", {}).get("prontas", 0)
    if dlq:
        erros.append(f"{dlq} mensagens na DLQ após a restauração")

    relatorio("Resultado", [
        *[(e["etapa"], ", ".join(f"{k}={v}" for k, v in e.items() if k != "etapa") or "-") for e in etapas],
        ("tabelas idênticas ao backup", f"{len(TABELAS) - len(diferencas)} de {len(TABELAS)}"),
        ("linhas restauradas", ", ".join(f"{t} {restaurado[t]['linhas']}" for t in TABELAS)),
        ("compras feitas depois do backup", f"{len(perdidas)} de {len(depois)} perdidas (RPO)"),
        ("RTO (perda até compra concluída)", f"{rto} s"),
        ("DLQ", dlq),
    ], erros)
    caminho = salvar("backup-restore", {"parametros": vars(args), "etapas": etapas, "retrato_backup": esperado,
                                        "retrato_restaurado": restaurado, "rto_s": rto, "erros": erros})
    print(f"\nResultado salvo em {caminho.relative_to(RAIZ)}")
    return 1 if erros else 0


if __name__ == "__main__":
    sys.exit(main())
