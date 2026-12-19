"""Atualização e rollback de versão com dados e eventos em andamento.

Sobe a versão anterior, faz compras, atualiza para a nova (que aplica migrações), deixa um evento
preso na outbox com o broker parado e volta para a versão anterior. Confere que a versão antiga
funciona sobre o esquema novo, publica o evento gravado pela nova e lê as compras feitas pelas duas.

ATENÇÃO: recria o ambiente local do docker compose, apagando os volumes.

    python scripts/confiabilidade/rollback.py --anterior 0.8.0 --nova 0.10.0
"""

import argparse
import os
import re
import subprocess
import sys
import time

from comum import RAIZ, aguardar, compose, relatorio, salvar, sql, valor, versao

APLICACOES = ["api", "loading-processor", "portal", "payment-simulator"]


def subir(versao_, servicos=()):
    inicio = time.monotonic()
    comando = ["up", "-d", "--no-build", "--wait", "--quiet-pull", *servicos]
    # Configuração de produção: sem o perfil local, que aplica dados de demonstração. Até a 0.10.0
    # eles eram a migração V1000 e impediam migrações novas nesse perfil (ver o experimento 006).
    ambiente_ = {"TRANSITFLOW_VERSION": versao_, "SPRING_PROFILES_ACTIVE": ""}
    try:
        compose(*comando, env=ambiente_)
    except subprocess.CalledProcessError:
        # Volume recém-criado às vezes não está pronto no Docker Desktop (RabbitMQ sem acesso ao cookie)
        compose(*comando, env=ambiente_)
    return round(time.monotonic() - inicio, 1)


def demo(*args):
    out = subprocess.run([sys.executable, str(RAIZ / "scripts" / "demo.py"), *args], capture_output=True,
                         text=True, encoding="utf-8", env={**os.environ, "PYTHONIOENCODING": "utf-8"})
    encontrado = re.search(r"^compra:? ([0-9a-f-]{36})$", out.stdout, re.MULTILINE)
    if out.returncode != 0 or not encontrado:
        print(out.stdout, out.stderr)
        raise SystemExit(f"demonstração falhou ({' '.join(args)})")
    return encontrado.group(1)


def estado(compra):
    linha = sql(f"""select p.status, coalesce(l.status, '-'), (select count(*) from loaded_product lp where lp.purchase_id = p.id)
                     from purchase p left join loading l on l.purchase_id = p.id where p.id = '{compra}'""")[0]
    return {"compra": linha[0], "carregamento": linha[1], "titulos": int(linha[2])}


def esquema():
    return valor("select max(version::int) from flyway_schema_history where success")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--anterior", default="0.8.0", help="versão em produção antes da atualização")
    parser.add_argument("--nova", default="0.10.0", help="versão que será revertida")
    args = parser.parse_args()

    etapas = []

    def marca(texto, **dados):
        etapas.append({"etapa": texto, **dados})
        detalhes = ", ".join(f"{k}={v}" for k, v in dados.items())
        print(f"== {texto}" + (f" ({detalhes})" if detalhes else ""), flush=True)

    print("Recriando o ambiente local do zero")
    compose("down", "-v", "--remove-orphans")

    tempo = subir(args.anterior)
    marca(f"{args.anterior} no ar", segundos=tempo, api=versao("http://localhost:8080"), esquema=esquema())
    compra_anterior = demo("--product", "SINGLE_TRIP")
    marca("compra na versão anterior", compra=compra_anterior)

    tempo = subir(args.nova, APLICACOES)
    marca(f"atualizado para {args.nova}", segundos=tempo, api=versao("http://localhost:8080"), esquema=esquema())
    compra_nova = demo("--product", "MONTHLY_PASS")
    marca("compra na versão nova", compra=compra_nova)

    # Evento gravado pela versão nova (com o contexto de trace) e ainda não publicado
    compose("stop", "rabbitmq")
    compra_presa = demo("--product", "SINGLE_TRIP", "--no-wait")
    pendentes = int(valor("select count(*) from outbox_event where published_at is null"))
    marca("broker parado: compra paga com evento na outbox", compra=compra_presa, outbox_pendente=pendentes,
          trace_parent_gravado=valor(f"""select trace_parent is not null from outbox_event o join loading l on l.id = o.aggregate_id
                                         where l.purchase_id = '{compra_presa}'"""))

    # O rollback sobe o RabbitMQ de novo (dependência da API) junto com a versão anterior
    tempo = subir(args.anterior, APLICACOES)
    marca(f"rollback para {args.anterior}, broker de volta", segundos=tempo, api=versao("http://localhost:8080"),
          esquema=esquema())
    escoou = aguardar(lambda: estado(compra_presa)["compra"] == "COMPLETED", 120, 1.0, "a compra presa concluir")
    api_iniciada = subprocess.run(["docker", "inspect", "-f", "{{.State.StartedAt}}",
                                   compose("ps", "-q", "api", capture=True).strip()],
                                  capture_output=True, text=True, check=True).stdout.strip()
    publicado_pela_anterior = valor(f"""select o.published_at >= '{api_iniciada}'::timestamptz
                                         from outbox_event o join loading l on l.id = o.aggregate_id
                                        where l.purchase_id = '{compra_presa}'""") == "t"
    marca("evento gravado pela versão nova publicado pela anterior", segundos_depois_do_rollback=escoou,
          publicado_depois_da_api_anterior_iniciar=publicado_pela_anterior)
    compra_depois = demo("--product", "MONTHLY_PASS")
    marca("compra depois do rollback", compra=compra_depois)

    compras = {"anterior": compra_anterior, "nova": compra_nova, "presa": compra_presa, "depois do rollback": compra_depois}
    estados = {nome: estado(compra) for nome, compra in compras.items()}
    erros = [f"compra {nome}: {e}" for nome, e in estados.items() if e != {"compra": "COMPLETED", "carregamento": "COMPLETED", "titulos": 1}]
    if escoou is None:
        erros.append("o evento gravado pela versão nova não foi publicado após o rollback")
    elif not publicado_pela_anterior:
        erros.append("o evento foi publicado antes de a versão anterior subir; o rollback não foi exercitado")

    relatorio("Resultado", [
        *[(e["etapa"], ", ".join(f"{k}={v}" for k, v in e.items() if k != "etapa") or "-") for e in etapas],
        *[(f"estado final ({nome})", f"{e['compra']}, carregamento {e['carregamento']}, títulos {e['titulos']}")
          for nome, e in estados.items()],
    ], erros)
    caminho = salvar("rollback", {"parametros": vars(args), "etapas": etapas, "estados": estados, "erros": erros})
    print(f"\nResultado salvo em {caminho.relative_to(RAIZ)}")
    return 1 if erros else 0


if __name__ == "__main__":
    sys.exit(main())
