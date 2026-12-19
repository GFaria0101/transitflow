"""Tabela em Markdown com os resultados gravados em .resultados/ (usada no resumo do workflow).

    python scripts/confiabilidade/resumo.py >> "$GITHUB_STEP_SUMMARY"
"""

import json
import sys
from pathlib import Path

RESULTADOS = Path(__file__).resolve().parents[2] / ".resultados"


def carga(d):
    p = d["parametros"]
    nome = f"carga {p['taxa']}/s por {p['duracao']}"
    if p["falha"] != "nenhuma":
        nome += f", queda: {p['falha']} ({p['falha_por']:.0f} s)"
    t, lat = d["pagamento_ate_titulo"], d["latencia_compra_ms"]
    detalhe = (f"{d['compras_k6']} compras, {d['titulos']} títulos ({d['duplicados']} duplicados); "
               f"compra p95 {lat.get('p(95)')} ms; título p50 {t['p50_ms']} / p95 {t['p95_ms']} ms; "
               f"requisições com erro {d.get('requisicoes_com_erro', '-')}")
    return nome, detalhe


def backup(d):
    iguais = sum(d["retrato_backup"][t] == d["retrato_restaurado"][t] for t in d["retrato_backup"])
    return "backup e restauração", f"{iguais} de {len(d['retrato_backup'])} tabelas idênticas; RTO {d['rto_s']} s"


def rollback(d):
    p = d["parametros"]
    concluidas = sum(e["compra"] == "COMPLETED" for e in d["estados"].values())
    return f"rollback {p['nova']} → {p['anterior']}", f"{concluidas} de {len(d['estados'])} compras concluídas"


def main():
    linhas = ["## Experimentos de confiabilidade", "", "| experimento | resultado | verificações |", "|---|---|---|"]
    for arquivo in sorted(RESULTADOS.glob("*.json")):
        if arquivo.name == "k6-resumo.json":
            continue
        dados = json.loads(arquivo.read_text(encoding="utf-8"))
        tipo = arquivo.stem.split("-", 1)[1]
        nome, detalhe = (carga if tipo.startswith("carga") else backup if tipo == "backup-restore" else rollback)(dados)
        status = "✅" if not dados["erros"] else "❌ " + "; ".join(dados["erros"])
        linhas.append(f"| {nome} | {detalhe} | {status} |")
    print("\n".join(linhas))
    return 0


if __name__ == "__main__":
    sys.exit(main())
