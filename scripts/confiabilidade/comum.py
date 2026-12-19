"""Funções compartilhadas pelos experimentos de confiabilidade (ambiente do docker compose)."""

import json
import os
import platform
import subprocess
import sys
import time
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
RESULTADOS = RAIZ / ".resultados"


def compose(*args, check=True, capture=False, env=None):
    """docker compose na raiz do repositório."""
    result = subprocess.run(
        ["docker", "compose", *args], cwd=RAIZ, check=check, text=True, encoding="utf-8",
        capture_output=capture, env={**os.environ, **(env or {})},
    )
    return result.stdout if capture else None


def sql(query):
    """Executa SQL no PostgreSQL do compose; devolve linhas como listas de colunas."""
    out = compose("exec", "-T", "postgres", "psql", "-U", "transitflow", "-d", "transitflow",
                  "-At", "-F", "|", "-v", "ON_ERROR_STOP=1", "-c", query, capture=True)
    return [line.split("|") for line in out.strip().splitlines() if line]


def valor(query):
    linhas = sql(query)
    return linhas[0][0] if linhas else None


def filas():
    """Mensagens prontas e em processamento por fila do RabbitMQ."""
    out = compose("exec", "-T", "rabbitmq", "rabbitmqctl", "-q", "list_queues",
                  "name", "messages_ready", "messages_unacknowledged", capture=True)
    resultado = {}
    for line in out.strip().splitlines()[1:]:
        name, ready, unacked = line.split()
        resultado[name] = {"prontas": int(ready), "em_processamento": int(unacked)}
    return resultado


def versao(url):
    try:
        with urllib.request.urlopen(f"{url}/actuator/info", timeout=5) as response:
            return json.load(response).get("app", {}).get("version", "?")
    except OSError:
        return "?"


def ambiente():
    docker = subprocess.run(["docker", "version", "--format", "{{.Server.Version}}"],
                            capture_output=True, text=True).stdout.strip()
    info = json.loads(subprocess.run(["docker", "info", "--format", "{{json .}}"],
                                     capture_output=True, text=True).stdout or "{}")
    return {
        "sistema": f"{platform.system()} {platform.release()}",
        "docker": docker,
        "cpus_docker": info.get("NCPU"),
        "memoria_docker_gb": round(info.get("MemTotal", 0) / 2**30, 1),
        "api": versao("http://localhost:8080"),
        "processador": versao("http://localhost:8081"),
    }


def aguardar(condicao, timeout, intervalo=1.0, descricao="condição"):
    """Espera a condição ser verdadeira; devolve os segundos gastos ou None se esgotar."""
    inicio = time.monotonic()
    while time.monotonic() - inicio < timeout:
        if condicao():
            return round(time.monotonic() - inicio, 1)
        time.sleep(intervalo)
    print(f"tempo esgotado esperando {descricao}", file=sys.stderr)
    return None


def saudavel(url):
    try:
        with urllib.request.urlopen(f"{url}/actuator/health", timeout=3) as response:
            return response.status == 200
    except OSError:
        return False


def salvar(nome, dados):
    RESULTADOS.mkdir(exist_ok=True)
    caminho = RESULTADOS / f"{datetime.now(timezone.utc):%Y%m%dT%H%M%SZ}-{nome}.json"
    caminho.write_text(json.dumps(dados, indent=2, ensure_ascii=False, default=str), encoding="utf-8")
    return caminho


def relatorio(titulo, linhas, erros):
    print(f"\n== {titulo}")
    largura = max(len(k) for k, _ in linhas)
    for chave, valor_ in linhas:
        print(f"{chave.ljust(largura)}  {valor_}")
    if erros:
        print()
        for erro in erros:
            print(f"ERRO: {erro}")
    else:
        print("\nTodas as verificações passaram.")
