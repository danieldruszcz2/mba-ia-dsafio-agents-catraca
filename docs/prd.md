# PRD: Catraca (MVP)

| Campo   | Valor                                   |
| ------- | --------------------------------------- |
| Versão  | 1.1                                     |
| Data    | 2026-12-30                              |
| Status  | Aprovado para especificação             |
| Escopo  | MVP completo, entregue em 7 features e 5 waves |

---

## 1. Visão geral

A Catraca vende ingressos para eventos pequenos: shows em bar, workshops, meetups. O organizador cria e opera os próprios eventos; o participante compra pela vitrine; parceiros externos vendem pela API.

O MVP é construído feature a feature por agentes. O maior risco não está em cada feature isolada, e sim no encontro entre elas: evento cancelado que continua liberando entrada, painel que soma estorno como receita, show que vende mais ingressos que a lotação num pico de compras. Por isso este PRD declara o que cada feature **provê** e **consome**, e toda dependência do grafo tem pelo menos um **critério cross-feature** que prova que o que uma feature provê chega e funciona na que consome.

---

## 2. Papéis

| Papel            | Descrição                                                                                                  |
| ---------------- | ---------------------------------------------------------------------------------------------------------- |
| **Visitante**    | Sem login. Vê a vitrine de eventos.                                                                        |
| **Participante** | Cria a própria conta (nome, e-mail e senha), entra, sai, compra ingressos e vê os próprios ingressos.      |
| **Organizador**  | Não se cadastra pelo produto: as contas vêm da seed. Cria e opera os próprios eventos.                     |
| **Parceiro**     | Sistema externo que vende ingressos pela API de parceiros, autenticado por uma chave (`X-Api-Key`).        |

---

## 3. Status do ingresso

Na interface aparece o rótulo; na API, o valor.

| Rótulo (interface) | Valor (API)  | Quando se aplica                                  |
| ------------------ | ------------ | ------------------------------------------------- |
| pendente           | `pending`    | compra criada, aguardando a resposta do gateway   |
| confirmado         | `confirmed`  | o gateway aprovou                                 |
| recusado           | `declined`   | o gateway recusou                                 |
| cancelado          | `cancelled`  | estava pendente quando o evento foi cancelado     |
| estornado          | `refunded`   | estava confirmado quando o evento foi cancelado   |

Ter passado pelo check-in **não é um status**: é uma informação à parte (na API, o campo `checkedIn`).

---

## 4. Regras de negócio

### Eventos

- **R01.** Um evento tem nome, data e hora de início, local, lotação (inteiro, mínimo 1) e preço (em reais, maior que zero). A data de início precisa estar no futuro, ao criar e ao editar.
- **R02.** Todo evento nasce como rascunho. Só evento publicado e não cancelado aparece na vitrine e na listagem da API de parceiros e aceita compras.
- **R03.** A lotação nunca pode ficar menor que as vagas ocupadas (R05). Mudança de preço vale só para as compras feitas depois dela.
- **R04.** Cada evento tem uma página de gestão com endereço (URL) próprio, onde o organizador edita, publica, cancela, faz o check-in e vê o painel.

### Vagas e compra

- **R05.** Vagas ocupadas são os ingressos pendentes mais os confirmados. Vagas disponíveis são a lotação menos as vagas ocupadas; em evento cancelado, são zero.
- **R06.** Cada compra é de um ingresso, feita pelo participante na vitrine ou pelo parceiro na API. A compra nasce pendente, já ocupa vaga e é respondida sem esperar o gateway.
- **R07.** Sem vaga disponível, a compra é recusada: a vitrine exibe **Ingressos esgotados** (no lugar da compra ou como resposta à tentativa) e a API responde `sold_out`. As vagas ocupadas nunca passam da lotação, nem com compras simultâneas.
- **R08.** Quando o gateway aprova, o ingresso fica confirmado. Quando recusa, fica recusado e a vaga é liberada.
- **R09.** Cada ingresso tem um código único, usado no check-in. Em **Meus ingressos**, o participante vê o evento, o status e o código de cada ingresso que comprou.

### Check-in

- **R10.** Na página de gestão do evento, o organizador informa o código de um ingresso. A **primeira situação verdadeira** da lista abaixo, seguindo a ordem, define a mensagem exibida. Em evento cancelado, a mensagem **Evento cancelado** pode aparecer no lugar do campo de check-in; se o campo continuar disponível, vale a lista.

| Ordem | Situação                                  | Mensagem exibida (texto exato)       |
| ----- | ----------------------------------------- | ------------------------------------ |
| 1     | O código não existe ou é de outro evento  | `Ingresso inválido para este evento` |
| 2     | O evento está cancelado                   | `Evento cancelado`                   |
| 3     | O ingresso não está confirmado            | `Ingresso não confirmado`            |
| 4     | O ingresso já passou pelo check-in        | `Ingresso já utilizado`              |
| 5     | Nenhuma das anteriores                    | `Entrada liberada`                   |

### Cancelamento

- **R11.** O organizador pode cancelar um evento publicado, e o cancelamento é irreversível: o evento sai da vitrine e da API, não vende mais e não pode ser editado nem republicado. Em até 10 segundos, os ingressos confirmados passam a estornados e os pendentes a cancelados. Resposta do gateway que chegue depois não muda o status de nenhum deles.

### Painel

- **R12.** A página de gestão mostra o painel do evento, contando as vendas da vitrine e da API com as definições abaixo.

| Indicador         | Definição                                                                                     |
| ----------------- | --------------------------------------------------------------------------------------------- |
| Confirmados       | ingressos confirmados, inclusive os que já passaram pelo check-in                             |
| Pendentes         | ingressos pendentes                                                                           |
| Check-ins         | ingressos confirmados que já passaram pelo check-in                                           |
| Vagas disponíveis | conforme R05                                                                                  |
| Receita           | soma do valor pago pelos ingressos confirmados, com o preço vigente no momento de cada compra |
| Estornados        | ingressos estornados                                                                          |

Valores monetários aparecem no formato `R$ 350,00`.

### Acesso

- **R13.** Na área de organizador, cada organizador só vê e opera os próprios eventos, inclusive quando acessa diretamente o endereço da página de gestão de um evento de outro organizador. Participante e visitante não acessam a área de organizador.

---

## 5. Gateway de pagamento simulado

O pagamento passa por um gateway externo. No **modo padrão** do produto, o gateway é simulado e responde conforme o final do número do cartão:

| Final do cartão  | Resultado | Tempo de resposta      |
| ---------------- | --------- | ---------------------- |
| `0001`           | aprovado  | entre 2 e 5 segundos   |
| `0002`           | recusado  | entre 2 e 5 segundos   |
| `0003`           | aprovado  | entre 30 e 40 segundos |
| `0004`           | recusado  | entre 30 e 40 segundos |
| qualquer outro   | recusado  | entre 2 e 5 segundos   |

- O número do cartão tem **16 dígitos** (ex.: `4000000000000001`); fora disso, a compra é rejeitada **antes** de criar o ingresso.
- O modo padrão não exige nenhuma chave de pagamento real.
- Para testes automatizados, o atraso pode ser reduzido por configuração (fator de escala). O modo padrão sempre segue a tabela acima.

---

## 6. API de parceiros (contrato fixo)

Este contrato é fixo: nomes de campos, status HTTP e códigos de erro não podem mudar.

- Toda rota exige o cabeçalho `X-Api-Key` com a chave de parceiro documentada no README. Sem ele, ou com chave inválida: `401` com `{"error":"unauthorized"}`.
- Os IDs são strings. Formato adotado: `evt_` e `tkt_` seguidos de 8 caracteres (os IDs dos exemplos abaixo são ilustrativos).
- Compras pela API **não** ficam vinculadas a contas de participante, mas valem para lotação, painel, check-in e cancelamento exatamente como as da vitrine.

### 6.1 Listar eventos à venda

`GET /api/partner/events`: eventos publicados e não cancelados, com `availableSeats` igual às vagas disponíveis de R05.

```json
200
[
  {
    "id": "evt_8f2k",
    "name": "Jazz no Porão",
    "startsAt": "2026-12-05T21:00:00-03:00",
    "priceCents": 10000,
    "availableSeats": 2
  }
]
```

### 6.2 Comprar um ingresso

```http
POST /api/partner/events/{eventId}/purchases
Content-Type: application/json

{ "buyerEmail": "ana@example.com", "cardNumber": "4000000000000001" }
```

```json
202
{ "ticketId": "tkt_51xq", "code": "K7Q2M9XA", "status": "pending" }
```

Depois da chave, os erros são verificados **nesta ordem**:

| Ordem | Condição                                                                       | Status | Corpo                             |
| ----- | ------------------------------------------------------------------------------ | ------ | --------------------------------- |
| 1     | corpo inválido (campo faltando, e-mail mal formado ou cartão sem 16 dígitos)   | `422`  | `{"error":"invalid_request"}`     |
| 2     | evento inexistente, em rascunho ou cancelado                                   | `404`  | `{"error":"event_not_available"}` |
| 3     | falta de vaga                                                                  | `409`  | `{"error":"sold_out"}`            |

### 6.3 Consultar um ingresso

`GET /api/partner/tickets/{ticketId}`: ingresso de qualquer canal de venda.

```json
200
{ "ticketId": "tkt_51xq", "code": "K7Q2M9XA", "eventId": "evt_8f2k", "status": "confirmed", "checkedIn": false }
```

Ingresso inexistente: `404` com `{"error":"ticket_not_found"}`.

---

## 7. Modelo de domínio compartilhado

Provido pela F01 (esquema completo desde a primeira wave, para que as features seguintes, inclusive as paralelas, não disputem migrations).

| Entidade      | Campos principais                                                                                                                                                       |
| ------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `User`        | `id`, `name`, `email` (único), `passwordHash`, `role` (`PARTICIPANT` \| `ORGANIZER`)                                                                                    |
| `Event`       | `id` (`evt_...`), `organizerId`, `name`, `startsAt`, `venue`, `capacity` (≥ 1), `priceCents` (> 0), `status` (`DRAFT` \| `PUBLISHED` \| `CANCELLED`), `publishedAt`, `cancelledAt` |
| `Ticket`      | `id` (`tkt_...`), `eventId`, `code` (único, 8 caracteres), `status` (`PENDING` \| `CONFIRMED` \| `DECLINED` \| `CANCELLED` \| `REFUNDED`), `priceCents` (preço vigente na compra), `channel` (`STOREFRONT` \| `PARTNER_API`), `participantId` (nulo na API), `buyerEmail`, `cardLast4`, `checkedInAt` (nulo até o check-in), `createdAt` |
| `PaymentJob`  | `id`, `ticketId`, `outcome` (`APPROVE` \| `DECLINE`), `dueAt`, `processedAt`                                                                                            |

Invariantes:

- Vagas ocupadas = ingressos `PENDING` + `CONFIRMED` do evento (R05).
- Status de ingresso muda de `PENDING` para outro valor **uma única vez**; atualizações do gateway só se aplicam a ingresso ainda `PENDING` (R08, R11).
- `Ticket.priceCents` nunca muda depois da compra (R03, R12).
- Toda operação que cria ingresso, altera lotação ou preço ou muda o status do evento (compra, edição, publicação, cancelamento) trava o evento com `EventRepository.findByIdForUpdate` antes de decidir (R03, R07, R11).

---

## 8. Features

### 8.1 Resumo

| ID  | Feature                 | Wave | Regras principais          |
| --- | ----------------------- | ---- | -------------------------- |
| F01 | Fundação e identidade   | W1   | R13 (base), harness        |
| F02 | Gestão de eventos       | W2   | R01, R02, R03, R04, R05, R13 |
| F03 | Vitrine e compra        | W3   | R02, R03, R05–R09          |
| F04 | API de parceiros        | W4   | R02, R05–R07, R09          |
| F05 | Check-in                | W4   | R04, R10, R13              |
| F06 | Painel                  | W4   | R03, R05, R12, R13         |
| F07 | Cancelamento            | W5   | R02, R05, R08, R10–R12     |

Pacote base Java: `br.com.catraca`. Cada feature tem o próprio subpacote (`shared`, `identity`, `domain`, `events`, `sales`, `partner`, `checkin`, `dashboard`, `cancellation`). Os nomes de interface abaixo são a **referência de handoff**: a spec da feature provedora detalha as assinaturas, e a consumidora usa esses nomes.

**Infraestrutura transversal:** todas as features rodam e são verificadas com o harness (F01.P1, inclusive `scripts/login.sh`) e com as contas da seed (F01.P4). Esse uso é declarado no "Consome" de cada feature, mas não gera aresta de produto no grafo: as arestas da seção 9 são as dependências de comportamento, cada uma com critério cross-feature.

### 8.2 F01: Fundação e identidade

Ambiente, esquema de dados, autenticação e seed. Tudo que as outras features pressupõem.

| Provê    | O quê                                                                                                                         | Interface de referência                                                     |
| -------- | ----------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------- |
| F01.P1   | Harness: subir, derrubar, gates, seed automática e utilitário de login via curl (sessão + token CSRF) para os contratos       | `scripts/up.sh`, `scripts/down.sh`, `scripts/gates.sh`, `scripts/login.sh`, `compose.yaml` |
| F01.P2   | Esquema completo (seção 7), entidades e repositórios, com leitura do evento sob lock de escrita                                | `domain.Event`, `domain.Ticket`, `domain.PaymentJob`, `EventRepository.findByIdForUpdate(id)` |
| F01.P3   | Cadastro de participante, login, logout, sessão e papéis; área `/organizador/**` só para `ORGANIZER`                           | `identity.CurrentUser` (id, nome, papel), regras do `SecurityFilterChain` web |
| F01.P4   | Seed idempotente: organizador A, organizador B e participante                                                                 | `identity.SeedRunner`                                                       |
| F01.P5   | Layout base das páginas e navegação (vitrine, entrar, cadastrar, sair, meus ingressos, área do organizador)                    | `templates/layout.html`                                                     |
| F01.P6   | Utilitários compartilhados: relógio injetável, geração de IDs, formatação de dinheiro                                          | `shared.Ids`, `shared.Money`, bean `Clock`                                  |

**Consome:** nada.

### 8.3 F02: Gestão de eventos

Área do organizador: criar, editar, publicar e a página de gestão de cada evento.

| Provê    | O quê                                                                                                                         | Interface de referência                                                     |
| -------- | ----------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------- |
| F02.P1   | Lista dos próprios eventos e criação/edição com validações R01 e R03; edição e publicação bloqueadas em evento cancelado      | `events.EventService`                                                       |
| F02.P2   | Ciclo rascunho → publicado (R02) e catálogo de eventos à venda (publicados e não cancelados)                                   | `events.EventCatalog.listOnSale()`, `findOnSale(id)`                        |
| F02.P3   | Cálculo de vagas (R05)                                                                                                        | `events.SeatService.occupiedSeats(eventId)`, `availableSeats(event)`        |
| F02.P4   | Página de gestão com URL própria (R04) e ponto de extensão para seções de outras features                                     | `GET /organizador/eventos/{id}`, interface `events.web.ManagementSection`   |
| F02.P5   | Guarda de propriedade (R13): evento de outro organizador responde 404 sem nenhum dado                                         | `events.OrganizerEvents.requireOwned(organizerId, eventId)`                 |

**Consome:** F01.P2, F01.P3, F01.P5, F01.P6; infraestrutura F01.P1 e F01.P4.

### 8.4 F03: Vitrine e compra

Vitrine pública, compra pelo participante, gateway simulado e Meus ingressos.

| Provê    | O quê                                                                                                                         | Interface de referência                                                     |
| -------- | ----------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------- |
| F03.P1   | Serviço de compra único para todos os canais: valida, reserva vaga de forma atômica (R05–R07), cria ingresso pendente com código único e preço vigente, agenda o pagamento | `sales.PurchaseService.purchase(PurchaseCommand)` → `PurchaseResult` (`Accepted`, `InvalidRequest`, `EventNotAvailable`, `SoldOut`) |
| F03.P2   | Gateway simulado e worker assíncrono que aplica o resultado só em ingresso pendente (R08)                                     | `sales.PaymentGateway`, `sales.SimulatedPaymentGateway`, `sales.PaymentWorker` |
| F03.P3   | Vitrine pública e página do evento com compra ou **Ingressos esgotados**                                                      | `GET /`, `GET /eventos/{id}`, `POST /eventos/{id}/comprar`                  |
| F03.P4   | Meus ingressos (R09)                                                                                                          | `GET /meus-ingressos`                                                       |

**Consome:** F01.P2, F01.P3, F01.P5, F01.P6, F02.P2, F02.P3, F02.P1 (edição de lotação e preço, verificada no CX-04); infraestrutura F01.P1 e F01.P4.

### 8.5 F04: API de parceiros

| Provê    | O quê                                                                                                                         | Interface de referência                                                     |
| -------- | ----------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------- |
| F04.P1   | As três rotas do contrato fixo (seção 6), com a ordem de erros 401 → 422 → 404 → 409                                          | `/api/partner/**`                                                           |
| F04.P2   | Autenticação por chave, com filtro de segurança próprio (sem CSRF e sem redirecionar para login)                              | `partner.PartnerApiKeyFilter`, `SecurityFilterChain` da API                 |

**Consome:** F02.P2, F02.P3, F03.P1; infraestrutura F01.P1 e F01.P4.

### 8.6 F05: Check-in

| Provê    | O quê                                                                                                                         | Interface de referência                                                     |
| -------- | ----------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------- |
| F05.P1   | Check-in por código na página de gestão, com as mensagens de R10 na ordem exata; marca `checkedInAt`                          | `checkin.CheckinService.checkin(organizerId, eventId, code)`, seção `ManagementSection` de check-in, `POST /organizador/eventos/{id}/checkin` |

**Consome:** F02.P4, F02.P5, F03.P1 (ingressos e ciclo de status); infraestrutura F01.P1 e F01.P4.

### 8.7 F06: Painel

| Provê    | O quê                                                                                                                         | Interface de referência                                                     |
| -------- | ----------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------- |
| F06.P1   | Os seis números de R12 na página de gestão, somando vitrine e API                                                             | `dashboard.DashboardService.summary(eventId)`, seção `ManagementSection` de painel |

**Consome:** F02.P3, F02.P4, F02.P5, F03.P1 (ingressos com preço vigente); infraestrutura F01.P1 e F01.P4.

### 8.8 F07: Cancelamento

| Provê    | O quê                                                                                                                         | Interface de referência                                                     |
| -------- | ----------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------- |
| F07.P1   | Cancelamento irreversível de evento publicado, numa transação: evento → cancelado, confirmados → estornados, pendentes → cancelados | `cancellation.CancellationService.cancel(organizerId, eventId)`, seção `ManagementSection` de cancelamento, `POST /organizador/eventos/{id}/cancelar` |

**Consome:** F02.P1, F02.P4, F02.P5, F03.P1, F03.P2, F04.P1, F05.P1, F06.P1; infraestrutura F01.P1 e F01.P4.

---

## 9. Grafo de dependências

```mermaid
graph LR
  F01[F01 Fundação] --> F02[F02 Eventos]
  F01 --> F03[F03 Vitrine e compra]
  F02 --> F03
  F02 --> F04[F04 API de parceiros]
  F03 --> F04
  F02 --> F05[F05 Check-in]
  F03 --> F05
  F02 --> F06[F06 Painel]
  F03 --> F06
  F02 --> F07[F07 Cancelamento]
  F03 --> F07
  F04 --> F07
  F05 --> F07
  F06 --> F07
```

| Aresta     | O que passa de uma para a outra                                        | Critério cross-feature |
| ---------- | ---------------------------------------------------------------------- | ---------------------- |
| F01 → F02  | Sessão, papéis e organizadores da seed                                 | CX-01                  |
| F01 → F03  | Conta de participante e sessão                                         | CX-02                  |
| F02 → F03  | Catálogo de eventos à venda, cálculo de vagas, preço vigente           | CX-03, CX-04           |
| F02 → F04  | Catálogo de eventos à venda e cálculo de vagas                         | CX-05                  |
| F03 → F04  | Serviço de compra, gateway e ingressos                                 | CX-06, CX-07           |
| F02 → F05  | Página de gestão e guarda de propriedade                               | CX-08                  |
| F03 → F05  | Ingressos com código e status                                          | CX-09                  |
| F02 → F06  | Página de gestão, guarda de propriedade, cálculo de vagas              | CX-10                  |
| F03 → F06  | Ingressos com status e preço vigente                                   | CX-11                  |
| F02 → F07  | Bloqueio de edição e publicação, página de gestão                      | CX-12                  |
| F03 → F07  | Ciclo de status do ingresso e worker do gateway                        | CX-13                  |
| F04 → F07  | Listagem e compra pela API                                             | CX-14                  |
| F05 → F07  | Check-in                                                               | CX-15                  |
| F06 → F07  | Painel                                                                 | CX-16                  |

---

## 10. Waves

| Wave | Features              | Modo         | Pré-condição                         |
| ---- | --------------------- | ------------ | ------------------------------------ |
| W1   | F01                   | sequencial   | -                                    |
| W2   | F02                   | sequencial   | F01 na main                          |
| W3   | F03                   | sequencial   | F02 na main                          |
| W4   | **F04, F05, F06**     | **paralelo** | F03 na main                          |
| W5   | F07                   | sequencial   | F04, F05 e F06 na main               |

Na W4, cada feature fica na sua branch e worktree, implementadas ao mesmo tempo e integradas por PR. Para reduzir conflitos, cada uma trabalha no próprio pacote e registra a sua seção da página de gestão pelo ponto de extensão `ManagementSection` (F02.P4), sem editar arquivos das outras.

---

## 11. Critérios de aceite por feature

### F01: Fundação e identidade

- **CA-F01-01.** Em um clone limpo, o comando de subida deixa o produto acessível, com a seed carregada, sem nenhum outro passo.
- **CA-F01-02.** O comando de derrubar encerra tudo que a subida iniciou: nenhuma porta do produto responde e nenhum container do projeto continua rodando.
- **CA-F01-03.** Depois de derrubar, subir de novo funciona sem erro, inclusive a seed, e as credenciais da seed continuam funcionando.
- **CA-F01-04.** O comando de gates roda testes automatizados e passa.
- **CA-F01-05.** O produto sobe no modo padrão sem nenhuma chave de pagamento configurada.
- **CA-F01-06.** O visitante cria uma conta de participante com nome, e-mail e senha, entra e sai. E-mail já cadastrado é rejeitado.
- **CA-F01-07.** A seed cria o organizador A, o organizador B e o participante, e pode rodar de novo sem erro.
- **CA-F01-08.** Visitante e participante não acessam a área de organizador: o visitante é levado ao login e o participante recebe `403` (R13).
- **CA-F01-09.** O `AGENTS.md` da raiz tem os comandos de subir, derrubar e gates, as regras do projeto e o mapa dos artefatos; o `CLAUDE.md` aponta para ele.

### F02: Gestão de eventos

- **CA-F02-01.** O organizador cria um evento com nome, data e hora de início, local, lotação e preço em reais. Lotação não inteira ou menor que 1 e preço menor ou igual a zero são rejeitados (R01).
- **CA-F02-02.** Data de início no passado é rejeitada ao criar e ao editar (R01).
- **CA-F02-03.** Todo evento nasce como rascunho e fica fora do catálogo de eventos à venda; depois de publicado, entra no catálogo (R02).
- **CA-F02-04.** Reduzir a lotação abaixo das vagas ocupadas é rejeitado; reduzir até as vagas ocupadas e aumentar são aceitos (R03, R05).
- **CA-F02-05.** Mudar o preço altera o preço do evento sem alterar o preço já gravado nos ingressos existentes (R03).
- **CA-F02-06.** Vagas disponíveis = lotação − (pendentes + confirmados); em evento cancelado, zero (R05).
- **CA-F02-07.** Cada evento tem uma página de gestão com URL própria, onde o organizador edita e publica (R04).
- **CA-F02-08.** O organizador só vê os próprios eventos na lista, e a URL da página de gestão de um evento de outro organizador não exibe nenhum dado dele (R13).
- **CA-F02-09.** Evento cancelado não pode ser editado nem republicado: a página não oferece edição e as requisições de edição e publicação são rejeitadas (R11).

### F03: Vitrine e compra

- **CA-F03-01.** A vitrine, aberta sem login, lista só eventos publicados e não cancelados, com as vagas disponíveis (R02, R05).
- **CA-F03-02.** A compra pelo participante nasce pendente, já ocupa vaga e é respondida sem esperar o gateway (R06).
- **CA-F03-03.** O gateway simulado segue a tabela da seção 5: com o final `0001` o ingresso fica confirmado em até 5 segundos; com `0002` ou outro final, recusado em 2 a 5 segundos; com `0003` e `0004`, a resposta leva de 30 a 40 segundos (R08).
- **CA-F03-04.** Cartão sem 16 dígitos é rejeitado antes de criar o ingresso.
- **CA-F03-05.** Ingresso recusado libera a vaga (R05, R08).
- **CA-F03-06.** Sem vaga disponível, a vitrine exibe **Ingressos esgotados** (no lugar da compra ou como resposta à tentativa) (R07).
- **CA-F03-07.** Com 30 compras simultâneas num evento de lotação 5, exatamente 5 são aceitas e as vagas ocupadas nunca passam da lotação (R07).
- **CA-F03-08.** Cada ingresso tem um código único de 8 caracteres; em Meus ingressos o participante vê evento, status (rótulo) e código de cada ingresso que comprou (R09).
- **CA-F03-09.** O ingresso grava o preço vigente no momento da compra (R03).
- **CA-F03-10.** Resposta do gateway só altera ingresso que ainda está pendente (R08).

### F04: API de parceiros

- **CA-F04-01.** `GET /api/partner/events` lista os eventos à venda com `id`, `name`, `startsAt` (ISO-8601 com fuso), `priceCents` e `availableSeats` (R02, R05).
- **CA-F04-02.** `POST /api/partner/events/{eventId}/purchases` válido responde `202` com `ticketId`, `code` e `status: "pending"` (R06, R09).
- **CA-F04-03.** Erros da compra na ordem: `422 invalid_request` (campo faltando, e-mail mal formado, cartão sem 16 dígitos) → `404 event_not_available` (inexistente, rascunho ou cancelado) → `409 sold_out` (R02, R07).
- **CA-F04-04.** `GET /api/partner/tickets/{ticketId}` responde `200` com `ticketId`, `code`, `eventId`, `status` e `checkedIn`; ingresso inexistente responde `404 ticket_not_found` (R09).
- **CA-F04-05.** Sem `X-Api-Key` ou com chave inválida, as três rotas respondem `401` com `{"error":"unauthorized"}`.
- **CA-F04-06.** Compras pela API não ficam vinculadas a conta de participante.

### F05: Check-in

- **CA-F05-01.** A página de gestão do evento tem o campo de check-in por código (R04, R10).
- **CA-F05-02.** A mensagem exibida é a da primeira situação verdadeira da lista de R10, na ordem, com o texto exato (R10).
- **CA-F05-03.** `Entrada liberada` marca o ingresso como já usado (`checkedIn`), sem mudar o status (R10).
- **CA-F05-04.** O check-in só opera eventos do próprio organizador (R13).

### F06: Painel

- **CA-F06-01.** A página de gestão mostra Confirmados, Pendentes, Check-ins, Vagas disponíveis, Receita e Estornados, conforme as definições de R12 (R12).
- **CA-F06-02.** Receita = soma do preço gravado em cada ingresso confirmado; recusados, cancelados e estornados não entram (R03, R12).
- **CA-F06-03.** O painel conta as vendas da vitrine e da API (R12).
- **CA-F06-04.** O painel de um evento só aparece para o organizador dono (R13).

### F07: Cancelamento

- **CA-F07-01.** O organizador cancela um evento publicado pela página de gestão (R11).
- **CA-F07-02.** O cancelamento é irreversível (R11).
- **CA-F07-03.** Em até 10 segundos, ingressos confirmados passam a estornados e pendentes a cancelados (R11).
- **CA-F07-04.** Resposta do gateway que chegue depois do cancelamento não muda o status de nenhum ingresso (R08, R11).
- **CA-F07-05.** Evento cancelado tem zero vagas disponíveis e não vende mais (R05, R11).

---

## 12. Critérios cross-feature

Cada aresta do grafo tem pelo menos um critério. O critério entra no contrato da feature **consumidora**, avaliada quando a provedora já está na main.

| ID    | Aresta     | Critério                                                                                                                                                                                                                       | Regras             |
| ----- | ---------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | ------------------ |
| CX-01 | F01 → F02  | O organizador A da seed entra e chega à própria lista de eventos; o participante da seed e o visitante não acessam nenhuma rota da área de organizador.                                                                       | R13                |
| CX-02 | F01 → F03  | Um participante criado pelo cadastro compra na vitrine e vê o ingresso em Meus ingressos; o visitante que tenta comprar é levado ao login.                                                                                     | R06, R09           |
| CX-03 | F02 → F03  | Evento criado como rascunho não aparece na vitrine; depois de publicado, aparece com vagas disponíveis iguais à lotação.                                                                                                       | R02, R05           |
| CX-04 | F02 → F03  | Com ingressos ocupando vagas, reduzir a lotação abaixo das vagas ocupadas é rejeitado e aumentar é aceito; depois de mudar o preço, só as compras seguintes gravam o novo preço.                                              | R03, R05           |
| CX-05 | F02 → F04  | Rascunho fica fora de `GET /api/partner/events` e a compra nele responde `404 event_not_available`; publicado aparece com `priceCents` = preço × 100 e `availableSeats` = lotação.                                             | R02, R05           |
| CX-06 | F03 → F04  | Compra pela API com o cartão final `0004` responde `202 pending`, reduz `availableSeats`, e entre 30 e 40 segundos depois o ingresso está `declined` e a vaga volta; com o evento esgotado, a API responde `409 sold_out` e a vitrine exibe Ingressos esgotados. | R05, R06, R07, R08 |
| CX-07 | F03 → F04  | Em duas rodadas, cada uma num evento novo de lotação 5, 30 compras simultâneas pela API resultam em exatamente 5 respostas `202` e 25 `409`; um ingresso comprado na vitrine pode ser consultado em `GET /api/partner/tickets/{id}`. | R07, R09           |
| CX-08 | F02 → F05  | O check-in fica na página de gestão do próprio evento; o código de um ingresso de outro evento resulta em `Ingresso inválido para este evento`; o organizador B não faz check-in num evento de A pela URL direta.               | R04, R10, R13      |
| CX-09 | F03 → F05  | Ingresso confirmado resulta em `Entrada liberada` e, de novo, em `Ingresso já utilizado`; ingresso pendente ou recusado resulta em `Ingresso não confirmado`; o mesmo vale para ingressos comprados pela API.                  | R10                |
| CX-10 | F02 → F06  | O painel aparece na página de gestão do próprio evento; o organizador B, abrindo a URL do evento de A, não vê nenhum número do painel; vagas disponíveis do painel batem com o cálculo de vagas.                               | R05, R12, R13      |
| CX-11 | F03 → F06  | Evento de lotação 2 e R$ 100,00: uma compra confirmada, uma recusada, outra confirmada; preço muda para R$ 150,00 e lotação para 3; mais uma confirmada → Confirmados 3, Pendentes 0, Check-ins 0, Vagas 0, Receita R$ 350,00, Estornados 0. Enquanto um cartão lento está em andamento, Pendentes conta 1. | R03, R05, R12      |
| CX-12 | F02 → F07  | Depois de cancelado, a página de gestão não permite editar nem publicar o evento, e requisições diretas de edição e publicação são rejeitadas.                                                                                  | R11                |
| CX-13 | F03 → F07  | Num evento com um ingresso confirmado e um pendente (cartão `0003`), cancelar tira o evento da vitrine; em até 10 segundos o confirmado fica estornado e o pendente, cancelado; passados 45 segundos da compra lenta, continua cancelado; Meus ingressos mostra os novos rótulos. | R02, R08, R11      |
| CX-14 | F04 → F07  | Depois de cancelado, o evento some de `GET /api/partner/events`, a compra responde `404 event_not_available` e `GET /api/partner/tickets/{id}` mostra `refunded` e `cancelled`.                                               | R02, R11           |
| CX-15 | F05 → F07  | No check-in de evento cancelado, o código de um ingresso dele resulta em `Evento cancelado` (ou a mensagem aparece no lugar do campo); se o campo continuar disponível, código de outro evento continua `Ingresso inválido para este evento`. | R10, R11           |
| CX-16 | F06 → F07  | Depois do cancelamento, o painel mostra Confirmados 0, Pendentes 0, Check-ins 0, Vagas disponíveis 0, Receita R$ 0,00 e Estornados igual ao número de ingressos que estavam confirmados.                                       | R05, R11, R12      |

### Critério de integração final

- **CI-01.** Depois do último merge, o fluxo de aceitação completo (todas as regras, com vitrine e API juntas, `scripts/aceitacao.sh`) passa contra a main a partir de um clone limpo, no modo padrão do gateway. Coberto no contrato da F07, a última feature.

---

## 13. Rastreabilidade das regras

| Regra | Critérios                                                     |
| ----- | ------------------------------------------------------------- |
| R01   | CA-F02-01, CA-F02-02                                          |
| R02   | CA-F02-03, CA-F03-01, CA-F04-01, CA-F04-03, CX-03, CX-05, CX-13, CX-14 |
| R03   | CA-F02-04, CA-F02-05, CA-F03-09, CA-F06-02, CX-04, CX-11      |
| R04   | CA-F02-07, CA-F05-01, CX-08                                   |
| R05   | CA-F02-04, CA-F02-06, CA-F03-01, CA-F03-05, CA-F04-01, CA-F07-05, CX-03, CX-04, CX-05, CX-06, CX-10, CX-11, CX-16 |
| R06   | CA-F03-02, CA-F04-02, CX-02, CX-06                            |
| R07   | CA-F03-06, CA-F03-07, CA-F04-03, CX-06, CX-07                 |
| R08   | CA-F03-03, CA-F03-05, CA-F03-10, CA-F07-04, CX-06, CX-13      |
| R09   | CA-F03-08, CA-F04-02, CA-F04-04, CX-02, CX-07                 |
| R10   | CA-F05-01, CA-F05-02, CA-F05-03, CX-08, CX-09, CX-15          |
| R11   | CA-F02-09, CA-F07-01, CA-F07-02, CA-F07-03, CA-F07-04, CA-F07-05, CX-12, CX-13, CX-14, CX-15, CX-16 |
| R12   | CA-F06-01, CA-F06-02, CA-F06-03, CX-10, CX-11, CX-16          |
| R13   | CA-F01-08, CA-F02-08, CA-F05-04, CA-F06-04, CX-01, CX-08, CX-10 |

---

## 14. Requisitos de ambiente

| ID    | Requisito                                                                                                                         |
| ----- | --------------------------------------------------------------------------------------------------------------------------------- |
| RA-01 | A máquina de quem avalia tem só Linux ou macOS, Docker, Git e Node.js LTS. O produto é Java e roda inteiro em container; os comandos e contratos usam só bash, curl e Docker, presentes em Linux e macOS (o Node não é usado). |
| RA-02 | Um comando sobe tudo a partir de um clone limpo, com a seed carregada, sem nenhum outro passo.                                    |
| RA-03 | Um comando derruba tudo que a subida iniciou.                                                                                     |
| RA-04 | Um comando roda os gates (testes automatizados incluídos), em container, e passa na main.                                         |
| RA-05 | A seed cria dois organizadores e um participante e pode rodar de novo sem erro. Credenciais e chave de parceiro ficam no README.   |
| RA-06 | O modo padrão usa o gateway simulado, sem nenhuma chave real.                                                                     |
| RA-07 | O `AGENTS.md` na raiz é a porta de entrada dos agentes; o `CLAUDE.md` aponta para ele.                                            |
| RA-08 | Produto e API de parceiros respondem no mesmo endereço (`http://localhost:8080` por padrão; porta configurável).                  |

---

## 15. Fora de escopo

- Deploy e qualquer ambiente além do local.
- Gateway de pagamento real, e-mail e notificações.
- App mobile e qualidade visual.
- Cadastro de organizador pelo produto.
- Mais de um ingresso por compra, mapa de assentos, cancelamento ou transferência de ingresso pelo participante.
- Atualização em tempo real: recarregar a página para ver o status novo basta.
- Fuso horário configurável: o produto usa `America/Sao_Paulo`.
- Recuperação de senha, edição de perfil e exclusão de conta.
