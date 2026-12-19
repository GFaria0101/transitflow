"""Carga de compras com falha opcional no meio, e conferência do estado final.

Roda o k6 (compra.js) contra o ambiente do docker compose. Com --falha, derruba um componente
durante a carga. Depois espera todas as compras da janela chegarem a um estado final e confere, no
banco e no broker, que cada compra paga tem exatamente um título e que nada ficou para trás.

    python scripts/confiabilidade/carga.py --taxa 20 --duracao 2m
    python scripts/confiabilidade/carga.py --taxa 20 --duracao 2m --falha processador --falha-em 30
    python scripts/confiabilidade/carga.py --taxa 20 --duracao 2m --falha broker --falha-em 30 --falha-por 20
"""

import argparse
import json
import os
import subprocess
import sys
import threading
import time

from comum import RAIZ, RESULTADOS, aguardar, ambiente, compose, filas, relatorio, salvar, saudavel, sql, valor

K6_IMAGE = "grafana/k6:2.4.0"


def injetar(falha, inicio, duracao, eventos):
    """Executa a falha escolhida; registra os instantes relativos ao início da carga."""
    def marca(texto):
        eventos.append((round(time.monotonic() - inicio, 1), texto))
        print(f"[{eventos[-1][0]:>6.1f}s] {texto}", flush=True)

    if falha == "processador":
        # SIGKILL: simula queda do processo, sem desligamento ordenado
        compose("kill", "loading-processor")
        marca("loading-processor encerrado com SIGKILL")
        time.sleep(duracao)
        compose("start", "loading-processor")
        marca("loading-processor iniciado")
    elif falha == "broker":
        compose("kill", "rabbitmq")
        marca("rabbitmq encerrado com SIGKILL")
        time.sleep(duracao)
        compose("start", "rabbitmq")
        marca("rabbitmq iniciado")
    elif falha == "api":
        compose("kill", "api")
        marca("api encerrada com SIGKILL")
        time.sleep(duracao)
        compose("start", "api")
        marca("api iniciada")
        if aguardar(lambda: saudavel("http://localhost:8080"), 120, 0.5, "a API") is not None:
            marca("api respondendo")


def percentis(inicio_sql):
    linha = sql(f"""
        select count(*),
               round(extract(epoch from percentile_cont(0.5) within group (order by l.completed_at - p.updated_at)) * 1000),
               round(extract(epoch from percentile_cont(0.95) within group (order by l.completed_at - p.updated_at)) * 1000),
               round(extract(epoch from percentile_cont(0.99) within group (order by l.completed_at - p.updated_at)) * 1000),
               round(extract(epoch from max(l.completed_at - p.updated_at)) * 1000)
          from loading l join payment p on p.purchase_id = l.purchase_id
         where l.completed_at is not null and l.created_at >= '{inicio_sql}'""")[0]
    return dict(zip(["n", "p50_ms", "p95_ms", "p99_ms", "max_ms"], [int(x) if x else None for x in linha]))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--taxa", type=int, default=10, help="compras por segundo")
    parser.add_argument("--duracao", default="1m", help="duração da carga (formato do k6: 30s, 2m)")
    parser.add_argument("--falha", choices=["nenhuma", "processador", "broker", "api"], default="nenhuma")
    parser.add_argument("--falha-em", type=float, default=20, help="segundos após o início da carga")
    parser.add_argument("--falha-por", type=float, default=10, help="segundos com o componente fora")
    parser.add_argument("--timeout", type=float, default=300, help="espera máxima para as compras terminarem")
    args = parser.parse_args()

    if (os.environ.get("CARD_SYSTEM_FAILURE_RATE") not in (None, "", "0", "0.0")
            or os.environ.get("CARD_SYSTEM_FAILURES_PER_LOADING") not in (None, "", "0")):
        print("aviso: falhas simuladas no sistema de cartões alteram o tempo de conclusão")

    inicio_sql = valor("select now()")
    env = ambiente()
    RESULTADOS.mkdir(exist_ok=True)
    resumo_k6 = RESULTADOS / "k6-resumo.json"
    resumo_k6.unlink(missing_ok=True)

    print(f"Carga: {args.taxa} compras/s por {args.duracao}, falha: {args.falha}")
    eventos = []
    inicio = time.monotonic()
    # No Linux, o k6 roda com o usuário do host para poder gravar o resumo em .resultados
    usuario = ["--user", f"{os.getuid()}:{os.getgid()}"] if hasattr(os, "getuid") else []
    k6 = subprocess.Popen([
        "docker", "run", "--rm", "--network", "host", *usuario,
        "-v", f"{RAIZ / 'scripts' / 'confiabilidade'}:/scripts:ro", "-v", f"{RESULTADOS}:/out",
        "-e", f"RATE={args.taxa}", "-e", f"DURATION={args.duracao}", "-e", "OUT=/out/k6-resumo.json",
        K6_IMAGE, "run", "--quiet", "/scripts/compra.js",
    ], env={**os.environ, "MSYS_NO_PATHCONV": "1"})

    # Uso de CPU por contêiner durante a carga, a cada 5 s
    amostras = {}
    def amostrar():
        while k6.poll() is None:
            saida = subprocess.run(["docker", "stats", "--no-stream", "--format", "{{.Name}}|{{.CPUPerc}}"],
                                   capture_output=True, text=True).stdout
            for linha in saida.strip().splitlines():
                nome, cpu = linha.split("|")
                if nome.startswith("transitflow-"):
                    servico = nome.removeprefix("transitflow-").rsplit("-", 1)[0]
                    amostras.setdefault(servico, []).append(float(cpu.rstrip("%") or 0))
            time.sleep(5)
    threading.Thread(target=amostrar, daemon=True).start()

    injetor = None
    if args.falha != "nenhuma":
        def agendada():
            time.sleep(args.falha_em)
            injetar(args.falha, inicio, args.falha_por, eventos)
        injetor = threading.Thread(target=agendada, daemon=True)
        injetor.start()

    k6_status = k6.wait()
    fim_carga = round(time.monotonic() - inicio, 1)
    if injetor:
        injetor.join()
    print(f"[{fim_carga:>6.1f}s] carga encerrada (k6 saiu com {k6_status})")

    # Todas as compras da janela pagas e carregadas (ou em estado final)
    def pendentes():
        return int(valor(f"""select count(*) from purchase
                              where created_at >= '{inicio_sql}'
                                and status not in ('COMPLETED', 'PAYMENT_DECLINED', 'LOADING_FAILED')"""))
    print("Aguardando as compras terminarem...")
    escoamento = aguardar(lambda: pendentes() == 0, args.timeout, 1.0, "as compras terminarem")

    metricas = json.loads(resumo_k6.read_text(encoding="utf-8"))["metrics"] if resumo_k6.exists() else {}
    def contador(nome):
        return int(metricas.get(nome, {}).get("values", {}).get("count", 0))
    def tendencia(nome):
        valores = metricas.get(nome, {}).get("values", {})
        return {chave: round(valores[chave], 1) for chave in ("med", "p(95)", "p(99)", "max") if chave in valores}

    def texto(t):
        return f"med {t.get('med')} ms, p95 {t.get('p(95)')} ms, p99 {t.get('p(99)')} ms, máx {t.get('max')} ms"

    por_estado = dict(sql(f"select status, count(*) from purchase where created_at >= '{inicio_sql}' group by status"))
    por_estado = {k: int(v) for k, v in por_estado.items()}
    total = sum(por_estado.values())
    sem_titulo = int(valor(f"""select count(*) from purchase p
                                where p.created_at >= '{inicio_sql}' and p.status = 'COMPLETED'
                                  and not exists (select 1 from loaded_product lp where lp.purchase_id = p.id)"""))
    titulos = int(valor(f"""select count(*) from loaded_product lp join purchase p on p.id = lp.purchase_id
                             where p.created_at >= '{inicio_sql}'"""))
    duplicados = int(valor(f"""select count(*) from (select lp.purchase_id from loaded_product lp
                                 join purchase p on p.id = lp.purchase_id where p.created_at >= '{inicio_sql}'
                                 group by lp.purchase_id having count(*) > 1) d"""))
    tentativas = dict(sql(f"select attempts, count(*) from loading where created_at >= '{inicio_sql}' group by attempts order by 1"))
    outbox_pendente = int(valor("select count(*) from outbox_event where published_at is null"))
    conclusao = percentis(inicio_sql)
    estado_filas = filas()

    criadas_k6 = contador("compras_criadas")
    requisicoes = contador("http_reqs")
    recusadas = int(metricas.get("http_req_failed", {}).get("values", {}).get("passes", 0))
    confirmadas_k6 = contador("pagamentos_confirmados")
    erros = []
    if not metricas:
        erros.append("o k6 não gravou o resumo; a contagem do k6 não pode ser conferida")
    if k6_status not in (0, 99):
        erros.append(f"k6 terminou com código {k6_status}")
    if escoamento is None:
        erros.append(f"{pendentes()} compras sem estado final após {args.timeout:.0f}s")
    if total != criadas_k6:
        erros.append(f"{total} compras no banco, {criadas_k6} criadas pelo k6")
    if por_estado.get("COMPLETED", 0) != confirmadas_k6:
        erros.append(f"{por_estado.get('COMPLETED', 0)} concluídas, {confirmadas_k6} pagamentos confirmados")
    if sem_titulo:
        erros.append(f"{sem_titulo} compras concluídas sem título")
    if duplicados or titulos != por_estado.get("COMPLETED", 0):
        erros.append(f"{titulos} títulos para {por_estado.get('COMPLETED', 0)} compras concluídas ({duplicados} duplicados)")
    if outbox_pendente:
        erros.append(f"{outbox_pendente} eventos pendentes na outbox")
    dlq = estado_filas.get("loading.requested.dlq", {}).get("prontas", 0)
    if dlq:
        erros.append(f"{dlq} mensagens na DLQ")
    k6_limites_ok = k6_status == 0
    cpu = {k: round(sum(v) / len(v)) for k, v in sorted(amostras.items(), key=lambda kv: -sum(kv[1]) / len(kv[1]))
           if k in ("api", "loading-processor", "postgres", "rabbitmq", "keycloak")}

    relatorio("Resultado", [
        ("ambiente", f"{env['sistema']}, Docker {env['docker']} ({env['cpus_docker']} CPUs, {env['memoria_docker_gb']} GB), API {env['api']}"),
        ("carga", f"{args.taxa}/s por {args.duracao}; falha: {args.falha}"
                  + (f" aos {args.falha_em:.0f}s por {args.falha_por:.0f}s" if args.falha != "nenhuma" else "")),
        ("eventos", "; ".join(f"{t}s {texto}" for t, texto in eventos) or "-"),
        ("compras criadas (k6/banco)", f"{criadas_k6} / {total}"),
        ("requisições com erro", f"{recusadas} de {requisicoes}"),
        ("repetições absorvidas", contador("compras_repetidas")),
        ("callbacks duplicados", contador("callbacks_duplicados")),
        ("estados finais", ", ".join(f"{k} {v}" for k, v in sorted(por_estado.items()))),
        ("títulos (duplicados)", f"{titulos} ({duplicados})"),
        ("tentativas por carregamento", ", ".join(f"{k}: {v}" for k, v in tentativas.items())),
        ("latência da compra", texto(tendencia("latencia_compra"))),
        ("latência do callback", texto(tendencia("latencia_callback"))),
        ("pagamento até título", f"p50 {conclusao['p50_ms']} ms, p95 {conclusao['p95_ms']} ms, p99 {conclusao['p99_ms']} ms, máx {conclusao['max_ms']} ms"),
        ("escoamento após a carga", f"{escoamento} s" if escoamento is not None else "não terminou"),
        ("outbox pendente / DLQ", f"{outbox_pendente} / {dlq}"),
        ("CPU média (% de 1 núcleo)", ", ".join(f"{k} {v}" for k, v in cpu.items())),
        ("limites do k6", "respeitados" if k6_limites_ok else "ultrapassados"),
    ], erros)

    caminho = salvar(f"carga-{args.falha}", {
        "parametros": vars(args), "ambiente": env, "eventos": eventos, "estados": por_estado,
        "compras_k6": criadas_k6, "requisicoes": requisicoes, "requisicoes_com_erro": recusadas, "pagamentos_k6": confirmadas_k6, "repeticoes": contador("compras_repetidas"),
        "callbacks_duplicados": contador("callbacks_duplicados"), "titulos": titulos, "duplicados": duplicados,
        "tentativas": tentativas, "latencia_compra_ms": tendencia("latencia_compra"),
        "latencia_callback_ms": tendencia("latencia_callback"), "pagamento_ate_titulo": conclusao,
        "escoamento_s": escoamento, "outbox_pendente": outbox_pendente, "filas": estado_filas,
        "limites_k6_ok": k6_limites_ok, "cpu_media": cpu, "erros": erros,
    })
    print(f"\nResultado salvo em {caminho.relative_to(RAIZ)}")
    return 1 if erros else 0


if __name__ == "__main__":
    sys.exit(main())
