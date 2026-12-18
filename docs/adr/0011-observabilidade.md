# 0011 - Observabilidade: traces e logs por OpenTelemetry, métricas pelo Prometheus

**Estado:** Aceita

## Contexto

Uma compra passa por quatro lugares: requisição HTTP na API, gravação na outbox, mensagem no RabbitMQ e processamento no `loading-processor`, com possíveis novas tentativas minutos depois. Até a fase 8, para entender o que aconteceu com uma compra era preciso cruzar logs de contêineres diferentes e consultar o banco. A fase 9 pede que uma compra possa ser localizada em todos os componentes a partir do seu id.

## Decisão

- **Agente Java do OpenTelemetry nas imagens**, em vez do starter do Spring. O agente instrumenta HTTP, JDBC e o cliente do RabbitMQ sem código e propaga o contexto nos cabeçalhos da mensagem. Os exportadores ficam desligados por padrão (`OTEL_*_EXPORTER=none`): quem roda a imagem sem coletor não tem erro nem atraso. O Compose liga traces e logs via OTLP.
- **O trace atravessa a outbox.** O relay publica em outra thread, minutos depois, então o contexto se perderia. A transação que grava o evento guarda o `traceparent` atual em `outbox_event.trace_parent`; o relay abre o span `outbox publish` como filho dele. Resultado: requisição de pagamento, publicação, consumo e carregamento ficam no mesmo trace.
- **Id da compra como atributo, não como nome.** Os spans principais recebem `transitflow.purchase_id` e `transitflow.loading_id`; os logs de negócio usam pares chave-valor do SLF4J (`purchase_id`, `loading_id`), que o agente envia como atributos. Novas tentativas agendadas geram traces próprios, mas com os mesmos atributos, então a busca por id encontra todos.
- **Métricas por pull.** A API e o processador expõem `/actuator/prometheus` (Micrometer) e o Prometheus coleta. Métricas de negócio: compras criadas e repetidas, callbacks por resultado, tentativas de carregamento por desfecho, tempo do pagamento ao título no cartão, chamadas ao sistema de cartões, publicações da outbox. Indicadores lidos do banco: outbox pendente e idade do evento mais antigo, carregamentos atrasados e carregamentos falhos aguardando o suporte. O RabbitMQ entra pelo plugin nativo de Prometheus.
- **Um coletor no meio.** Os serviços enviam para o OpenTelemetry Collector, que manda traces para o Jaeger e logs para o Loki. O coletor descarta ruído: spans de banco sem pai (polling da outbox e do agendador) e traces inteiros de `/actuator` (health checks e coletas do Prometheus).
- **Grafana como ponto de entrada**, com dois dashboards provisionados: *Operação* (indicadores, fluxo, dependências, latência e logs de aviso e erro) e *Investigar uma compra* (logs e traces filtrados pelo id). Os logs no Loki levam ao trace no Jaeger e vice-versa.
- **Alertas como regras do Prometheus**: outbox parada, carregamentos atrasados, mensagens na DLQ, carregamentos aguardando o suporte e serviço fora do ar.
- **`scripts/trace_purchase.py`** junta traces e logs de uma compra numa linha do tempo. O CI roda o script depois da demonstração e falha se a compra não aparecer na API e no processador.

```mermaid
flowchart LR
  API[api] -- OTLP traces e logs --> C[OTel Collector]
  P[loading-processor] -- OTLP traces e logs --> C
  C -- traces --> J[Jaeger]
  C -- logs --> L[Loki]
  PR[Prometheus] -- /actuator/prometheus --> API
  PR -- /actuator/prometheus --> P
  PR -- :15692 --> R[RabbitMQ]
  G[Grafana] --> PR
  G --> L
  G --> J
```

## Alternativas consideradas

- **Starter do OpenTelemetry para Spring Boot:** dá mais controle no código, mas cobre menos bibliotecas e cada aplicação teria que configurar a exportação. O agente resolve as duas aplicações da mesma forma.
- **Métricas também via OTLP:** eliminaria o scraping, mas o Prometheus coletando diretamente mostra quando um serviço sumiu (`up == 0`) e não depende do coletor.
- **Id da compra como baggage:** propagaria sozinho para todos os spans, mas também para chamadas externas e logs de terceiros. Atributos explícitos ficam só onde fazem sentido.
- **Stack ELK ou um serviço gerenciado:** mais pesado para rodar localmente, ou dependente de conta externa. Loki, Jaeger e Prometheus sobem em segundos no Compose e têm equivalentes gerenciados na nuvem.

## Consequências

- O Jaeger roda em memória e o Loki e o Prometheus em volumes locais: os dados somem ao recriar o ambiente. Na nuvem (fase 10) o destino muda para armazenamento persistente ou serviço gerenciado; os serviços continuam falando OTLP.
- O Jaeger está fixado na 2.20: as versões seguintes só expõem a API v3, que o datasource do Grafana ainda não usa. O script de investigação já usa a v3.
- Não há traces do navegador, do nginx nem do simulador de pagamento. O trace começa na API.
- `/actuator/prometheus` é público na rede do Compose e não contém dados pessoais (os rótulos são produto, resultado e desfecho, nunca ids). Fora do Compose a porta da API não deve ser exposta diretamente.
- Não há Alertmanager: as regras aparecem no Prometheus e no Grafana, mas não notificam ninguém.
- O agente acrescenta alguns segundos à inicialização e cerca de 20 MB a cada imagem.
