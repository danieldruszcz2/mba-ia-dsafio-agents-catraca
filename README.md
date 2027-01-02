# Catraca

Venda de ingressos para eventos pequenos: vitrine pública, compra com gateway de pagamento simulado, área do organizador (eventos, check-in, painel, cancelamento) e API de parceiros. Construído em modo agente, feature a feature, com especificação, contrato e avaliação independente.

> 🚧 Em construção. As seções abaixo são completadas a cada wave entregue.

## Como rodar

**Pré-requisitos:** Docker (com Docker Compose v2), Git e bash. Java não precisa: build, app e testes rodam em container.

| Ação     | Comando              |
| -------- | -------------------- |
| Subir    | `./scripts/up.sh`    |
| Derrubar | `./scripts/down.sh`  |
| Gates    | `./scripts/gates.sh` |

## Endereços

| O quê                     | Endereço                                  |
| ------------------------- | ----------------------------------------- |
| Produto (`$WEB`)          | `http://localhost:8080`                   |
| API de parceiros (`$API`) | `http://localhost:8080` (rotas em `/api/partner/...`) |
| Área do organizador       | `http://localhost:8080/organizador`       |
| Meus eventos (organizador) | `http://localhost:8080/organizador/eventos` (página de gestão de cada evento em `/organizador/eventos/{id}`) |
| Vitrine (pública)         | `http://localhost:8080/` (página de cada evento à venda em `/eventos/{id}`) |
| Meus ingressos (participante) | `http://localhost:8080/meus-ingressos`  |

## Credenciais

| Conta / chave               | Usuário                        | Senha        |
| --------------------------- | ------------------------------ | ------------ |
| Organizador A               | `organizador.a@catraca.test`   | `catraca123` |
| Organizador B               | `organizador.b@catraca.test`   | `catraca123` |
| Participante (seed)         | `participante@catraca.test`    | `catraca123` |
| Chave de parceiro (`$KEY`)  | cabeçalho `X-Api-Key: catraca-parceiro-demo` | - |

## Mapa dos artefatos

| Artefato              | Caminho                                                     |
| --------------------- | ----------------------------------------------------------- |
| PRD                   | [`docs/prd.md`](docs/prd.md)                                |
| Estado do projeto     | [`docs/estado.json`](docs/estado.json)                      |
| Porta de entrada dos agentes | [`AGENTS.md`](AGENTS.md)                             |
| F01: Fundação e identidade | [`docs/features/F01-fundacao/`](docs/features/F01-fundacao/) |
| F02: Gestão de eventos     | [`docs/features/F02-eventos/`](docs/features/F02-eventos/) |
| F03: Vitrine e compra      | [`docs/features/F03-vitrine-compra/`](docs/features/F03-vitrine-compra/) |
| F04: API de parceiros      | [`docs/features/F04-api-parceiros/`](docs/features/F04-api-parceiros/) |
| F05: Check-in              | [`docs/features/F05-checkin/`](docs/features/F05-checkin/) |
| F06: Painel                | [`docs/features/F06-painel/`](docs/features/F06-painel/) |
| F07: Cancelamento          | [`docs/features/F07-cancelamento/`](docs/features/F07-cancelamento/) |

Cada pasta de feature tem `spec.md`, `plano.md`, `contrato.md` e `avaliacoes/` (relatórios).

**PRs por feature:**

| Feature | Wave | PR | Avaliação que aprovou |
| ------- | ---- | -- | --------------------- |
| F01 | W1 | [#1](https://github.com/danieldruszcz2/mba-ia-dsafio-agents-catraca/pull/1) | [`2027-01-02-av02.md`](docs/features/F01-fundacao/avaliacoes/2027-01-02-av02.md) |
| F02 | W2 | [#2](https://github.com/danieldruszcz2/mba-ia-dsafio-agents-catraca/pull/2) | [`2027-01-02-av01.md`](docs/features/F02-eventos/avaliacoes/2027-01-02-av01.md) |
| F03 | W3 | [#3](https://github.com/danieldruszcz2/mba-ia-dsafio-agents-catraca/pull/3) | [`2027-01-02-av01.md`](docs/features/F03-vitrine-compra/avaliacoes/2027-01-02-av01.md) |

**PRs da wave paralela (W4):** _a preencher_

## Decisões

_A preencher ao longo da entrega:_

- **Stack e por quê**
- **Como R07 (lotação sob concorrência) foi garantida**
  Toda compra (vitrine e, a partir da F04, API de parceiros) passa por um único serviço, `sales.PurchaseService.purchase`, numa transação só:
  valida o pedido, trava a linha do evento com `SELECT ... FOR UPDATE` (`EventCatalog.findOnSaleForUpdate`, a
  primeira carga do evento na transação), conta as vagas ocupadas (`PENDING + CONFIRMED`), grava o ingresso
  pendente e o job do gateway, e faz commit. Compras do mesmo evento ficam em fila no lock; cada uma vê as
  anteriores já gravadas, então a última vaga vai para uma só e as demais recebem "esgotado". Edição e publicação
  de evento (F02) travam a mesma linha, e o cancelamento (F07) segue a mesma regra. Prova nos gates: `PurchaseConcurrencyTest` (30 compras
  simultâneas por rodada, lotação 5, exatamente 5 aceitas, com amostragem das vagas ocupadas durante a rodada
  e recusas liberando vagas em paralelo); no produto no ar, o CT-F03-10 dispara 30 POSTs juntos.
- **Como a resposta assíncrona do gateway foi implementada**
  A compra não espera o gateway: na mesma transação do ingresso grava um job em `payment_jobs` com o resultado
  sorteado pelo gateway simulado (final do cartão, PRD seção 5) e o instante em que ele "responde"
  (`due_at` = compra + atraso). Um worker agendado (a cada 200 ms) pega um job vencido por vez com
  `FOR UPDATE SKIP LOCKED` e aplica o resultado com `UPDATE ... WHERE status = 'PENDING'`: ingresso que já não
  está pendente (cancelado, por exemplo) fica como está, e o job é marcado processado. Como a fila é uma tabela,
  respostas pendentes sobrevivem a um reinício e são aplicadas na subida seguinte. Os atrasos reais (2–4 s e
  31–38 s) valem no modo padrão; só os gates os reduzem, com `GATEWAY_DELAY_SCALE=0.01`.
- **Como o painel calcula os indicadores**
  O painel (F06) é uma seção da página de gestão, registrada pelo ponto de extensão `ManagementSection` da F02
  (key `painel`, ordem 100), e só aparece depois da guarda de propriedade da página: outro organizador recebe
  `404` sem nenhum número. Os números saem de uma única consulta agregada nos ingressos do evento
  (`dashboard.DashboardQueries`, `COUNT(*) FILTER (WHERE …)` por status), então Confirmados, Pendentes,
  Check-ins, Receita e Estornados vêm do mesmo snapshot e contam vitrine e API juntas (o canal não filtra).
  A receita é a soma do `price_cents` gravado em cada ingresso confirmado na hora da compra (imutável por
  trigger), nunca o preço atual do evento; pendentes, recusados, cancelados e estornados ficam fora. Check-ins
  conta só confirmados com `checked_in_at`, então um estornado que tinha entrado conta só em Estornados. Vagas
  disponíveis vêm do mesmo `SeatService` da F02 usado no resumo da página, na vitrine e na API (cancelado = 0).
  Sem migration e sem contador desnormalizado: a fonte da verdade continua sendo o ingresso.
- **Como a avaliação foi isolada do implementador**
