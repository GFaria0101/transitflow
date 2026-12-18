# 0012 - Azure Container Apps com Terraform, ambiente descartável

**Estado:** Aceita

## Contexto

Até a fase 9 o TransitFlow rodava só com Docker Compose. A fase 10 pede um ambiente na nuvem que qualquer pessoa consiga criar e remover seguindo a documentação, usando as imagens já publicadas e testadas (ADR 0010). O ambiente serve para demonstração: precisa ser barato, sem dados reais e fácil de apagar por inteiro.

## Decisão

- **Azure Container Apps** para os sete contêineres (portal, API, processador, simulador de pagamentos, Keycloak, RabbitMQ e coletor OpenTelemetry). Cada um é uma Container App com uma réplica, no mesmo ambiente, e se chamam pelo nome (`http://api`), como no Compose.
- **PostgreSQL Flexible Server gerenciado**, no menor SKU, sem acesso público: fica numa sub-rede delegada e é resolvido por uma zona DNS privada. Backups automáticos de 7 dias. A API e o Keycloak usam bancos separados no mesmo servidor.
- **Rede virtual própria.** É ela que permite o ingress TCP interno do RabbitMQ e o banco privado. Só portal, Keycloak e simulador têm endereço público; API, processador, RabbitMQ e coletor só são alcançáveis de dentro do ambiente.
- **As mesmas imagens do CI**, pela tag da versão. Nada é recompilado para a nuvem: o que muda entre ambientes vem de variáveis do contêiner. Para isso o portal passou a ler os endereços em `/config.js`, gerado pelo nginx na subida, e o realm do Keycloak passou a aceitar marcadores (`${TRANSITFLOW_PORTAL_URL:http://localhost:5173}`) com o valor local como padrão.
- **Segredos gerados pelo Terraform** (banco, RabbitMQ, administrador do Keycloak, segredo do simulador e senha dos usuários de demonstração) e entregues como segredos do Container Apps. As senhas de desenvolvimento do repositório não valem na nuvem.
- **Observabilidade no Application Insights.** Os serviços continuam enviando OTLP ao coletor, como no ambiente local; na Azure o coletor exporta traces e logs para o Application Insights e também busca as métricas do Actuator, no lugar do Prometheus.
- **Estado remoto num storage account** sem chaves de acesso (só Entra ID), com versionamento. O `bootstrap.sh` cria esse storage account e o grupo de recursos uma vez; o Terraform só trabalha dentro do grupo.
- **Implantação e remoção pelo GitHub Actions** (`azure.yml`, disparo manual: `plan`, `apply` ou `destroy`). A autenticação é por federação OIDC com o environment `azure` do repositório, sem segredo armazenado. A identidade tem `Contributor` apenas no grupo do ambiente. Depois do `apply`, o workflow executa a compra de ponta a ponta contra o ambiente criado.
- **Validação a cada commit**, sem credenciais: `terraform fmt` e `validate`, tflint com as regras da Azure, Trivy para configuração insegura, ShellCheck no script de preparação, validação da configuração do coletor e `terraform test` com o provedor simulado (o que é público ou interno, imagens da versão, endereços entre serviços, segredos gerados e compartilhados).

```mermaid
flowchart LR
  U[Navegador] -->|HTTPS| PORTAL[portal]
  U -->|HTTPS| KC[keycloak]
  U -->|HTTPS| SIM[payment-simulator]
  subgraph VNET[Rede virtual]
    subgraph ACA[Ambiente do Container Apps]
      PORTAL -->|/api| API[api]
      SIM -->|callback| API
      API --> MQ[rabbitmq<br/>TCP interno]
      MQ --> PROC[loading-processor]
      API -->|OTLP| COL[otel-collector]
      PROC -->|OTLP| COL
      COL -->|métricas| API
      COL -->|métricas| PROC
      KC
    end
    PG[(PostgreSQL Flexible<br/>sem acesso público)]
  end
  API --> PG
  PROC --> PG
  KC --> PG
  COL --> APPI[Application Insights]
```

## Alternativas consideradas

- **AKS (Kubernetes gerenciado):** mais controle e o caminho natural para Helm, mas exige nós ligados o tempo todo, mais recursos para configurar e custo maior para uma demonstração. Fica como evolução opcional, com a mesma separação de imagens e configuração.
- **App Service:** bom para HTTP, mas sem forma simples de rodar o RabbitMQ e o processador sem ingress.
- **Azure Service Bus no lugar do RabbitMQ:** gerenciado e com persistência, mas mudaria o código de mensageria e os testes; o objetivo da fase é implantar o sistema que já foi testado.
- **Key Vault para os segredos:** é o destino num ambiente real. Exigiria identidade gerenciada em cada aplicação e uma permissão a mais para quem aplica o Terraform; para um ambiente que vive algumas horas, os segredos do Container Apps (criptografados) bastam.
- **Imagem própria do Keycloak com o realm embutido:** evitaria gravar o realm na subida, mas seria mais uma imagem para construir e versionar. O realm chega como segredo e é o mesmo arquivo testado no CI.
- **Bicep:** nativo da Azure, mas Terraform é o que o roadmap pede e serve para outras nuvens.

## Consequências

- O RabbitMQ não tem volume: se o contêiner for recriado, as mensagens ainda não consumidas se perdem. A outbox já foi marcada como publicada nesse caso, então o carregamento fica parado até o suporte reprocessar. Num ambiente real o broker teria disco persistente (ou seria trocado por um serviço gerenciado).
- O ambiente custa enquanto existe (estimativa no [guia](../azure.md)). Por isso o fluxo esperado é criar, demonstrar e remover.
- A primeira subida do Keycloak leva alguns minutos (build para PostgreSQL e criação do esquema).
- O endereço do ambiente muda a cada criação (`<app>.<domínio gerado>.<região>.azurecontainerapps.io`). Domínio próprio e certificado ficam fora do escopo.
- Os alertas e dashboards do ambiente local não foram portados para o Azure Monitor; os dados estão no Application Insights e podem ser consultados com KQL (exemplos no guia).
- A identidade do GitHub Actions pode alterar tudo dentro do grupo do ambiente, mas nada fora dele. O estado do Terraform contém os segredos gerados; o acesso a ele é restrito por papel no storage account.
