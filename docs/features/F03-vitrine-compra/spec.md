# Spec F03: Vitrine e compra

| Campo     | Valor                                   |
| --------- | --------------------------------------- |
| Feature   | F03                                     |
| Wave      | W3                                      |
| PRD       | `docs/prd.md`, seção 8.4                |
| Status    | aprovada                                |

## 1. Objetivo

A F03 entrega a vitrine pública (lista de eventos à venda e página de cada evento), a compra de um ingresso pelo participante e Meus ingressos. No centro está o **serviço de compra único** (`sales.PurchaseService`), que a API de parceiros (F04) também vai usar: valida o pedido, reserva a vaga de forma atômica, cria o ingresso pendente com código único e preço vigente e agenda a resposta do gateway simulado. A compra responde na hora. O resultado chega depois, por um worker durável que só altera ingresso que ainda está pendente.

## 2. Critérios cobertos

| Critério  | Resumo | Regras |
| --------- | ------ | ------ |
| CA-F03-01 | Vitrine sem login lista só eventos publicados e não cancelados, com vagas disponíveis | R02, R05 |
| CA-F03-02 | Compra nasce pendente, ocupa vaga e responde sem esperar o gateway | R06 |
| CA-F03-03 | Gateway segue a tabela: `0001` confirmado em até 5 s; `0002`/outros recusados em 2–5 s; `0003`/`0004` em 30–40 s | R08 |
| CA-F03-04 | Cartão sem 16 dígitos é rejeitado antes de criar o ingresso | PRD, seção 5 |
| CA-F03-05 | Ingresso recusado libera a vaga | R05, R08 |
| CA-F03-06 | Sem vaga, a vitrine exibe `Ingressos esgotados` (no lugar da compra ou como resposta) | R07 |
| CA-F03-07 | 30 compras simultâneas em lotação 5 → exatamente 5 aceitas; ocupadas nunca passam da lotação | R07 |
| CA-F03-08 | Código único de 8 caracteres; Meus ingressos mostra evento, rótulo do status e código | R09 |
| CA-F03-09 | Ingresso grava o preço vigente na compra | R03 |
| CA-F03-10 | Resposta do gateway só altera ingresso pendente | R08 |
| CX-02     | (F01 → F03) Participante criado pelo cadastro compra e vê o ingresso; visitante que tenta comprar vai para o login | R06, R09 |
| CX-03     | (F02 → F03) Rascunho fora da vitrine; publicado aparece com vagas = lotação | R02, R05 |
| CX-04     | (F02 → F03) Com vagas ocupadas, reduzir lotação abaixo delas é rejeitado e aumentar é aceito; preço novo vale só para compras seguintes | R03, R05 |

## 3. Provides (o que esta feature entrega para as outras)

Pacote `br.com.catraca.sales` (web em `br.com.catraca.sales.web`). Os tipos de domínio (`Event`, `Ticket`, `PaymentJob`, `TicketChannel`, `TicketStatus`, `PaymentOutcome`) são os da F01, em `br.com.catraca.domain`.

### F03.P1: serviço de compra único

```java
package br.com.catraca.sales;

/** Pedido de compra de UM ingresso, de qualquer canal. */
public record PurchaseCommand(
        String eventId,                                         // id do evento (evt_...); nulo/em branco => EventNotAvailable
        TicketChannel channel,                                  // STOREFRONT | PARTNER_API (obrigatório)
        Long participantId,                                     // obrigatório em STOREFRONT, nulo em PARTNER_API
        @NotBlank @Email String buyerEmail,                     // validado pelo serviço, sem normalização
        @NotNull @Pattern(regexp = "[0-9]{16}") String cardNumber) { // validado pelo serviço; nunca persistido inteiro

    /** Só invariantes de programação (lança IllegalArgumentException/NullPointerException). Entrada do usuário NÃO é validada aqui. */
    public PurchaseCommand { /* channel != null; participantId presente se e só se channel == STOREFRONT */ }

    public static PurchaseCommand storefront(String eventId, long participantId, String buyerEmail, String cardNumber);
    public static PurchaseCommand partner(String eventId, String buyerEmail, String cardNumber);

    /** Mascara o cartão (ex.: ************0001). O número completo nunca vai para log. */
    @Override public String toString();
}
```

```java
package br.com.catraca.sales;

public sealed interface PurchaseResult {

    /** Compra aceita: ingresso criado como PENDING e pagamento agendado. status é sempre PENDING. */
    record Accepted(String ticketId, String code, String eventId, TicketStatus status, long priceCents)
            implements PurchaseResult {}

    /** Entrada inválida (PRD 6.2, ordem 1). Nenhum dado foi lido nem gravado. */
    record InvalidRequest(Set<Field> invalidFields) implements PurchaseResult {
        public enum Field { BUYER_EMAIL, CARD_NUMBER }
    }

    /** Evento inexistente, em rascunho ou cancelado (PRD 6.2, ordem 2). */
    record EventNotAvailable(String eventId) implements PurchaseResult {}

    /** Sem vaga disponível (R07; PRD 6.2, ordem 3). */
    record SoldOut(String eventId) implements PurchaseResult {}
}
```

```java
package br.com.catraca.sales;

@Service
public class PurchaseService {
    /** Thread-safe. Chame fora de transação própria: o lock do evento dura só esta transação. */
    @Transactional
    public PurchaseResult purchase(PurchaseCommand command);
}
```

**Comportamento, nesta ordem (a primeira condição verdadeira define o resultado):**

1. **Validação** com o `jakarta.validation.Validator` sobre o próprio `PurchaseCommand`. Se houver violação, retorna `InvalidRequest` com os campos violados e **não toca no banco**: não lê o evento nem cria nada. Vale mesmo que o evento não exista ou esteja esgotado.
2. **Lock e "à venda":** com `eventId` nulo ou em branco, retorna `EventNotAvailable` sem consultar. Senão chama `eventCatalog.findOnSaleForUpdate(eventId)` (F02, `Propagation.MANDATORY`, roda na transação de `purchase`). A F02 trava o evento com `EventRepository.findByIdForUpdate` como **primeira** carga do evento na transação e aplica a definição única de "à venda". Se vier vazio (inexistente, rascunho ou cancelado), retorna `EventNotAvailable`. A F03 não carrega o evento antes dessa chamada.
3. **Vagas:** se `seatService.availableSeats(event) <= 0` (contado sob o lock), retorna `SoldOut`.
4. **Gateway:** `paymentGateway.authorize(cardNumber)` devolve o resultado e o atraso da resposta. Não faz I/O.
5. **Ingresso:** grava um `Ticket` com `id` `tkt_...` e `code`, ambos gerados por `shared.Ids` (F01), `status = PENDING`, `priceCents = event.priceCents` (lido sob o lock), o `channel` e o `participantId` do comando, `buyerEmail`, `cardLast4` (os 4 últimos dígitos) e `createdAt = clock.instant()`. Se o código já existir (`existsByCode`), pede outro, até 5 tentativas; depois disso lança `IllegalStateException` (nada é gravado).
6. **Pagamento agendado:** grava um `PaymentJob` com `ticketId`, `outcome` e `dueAt = createdAt + responseDelay`, e `processedAt = null`.
7. Retorna `Accepted`. Ingresso e job são confirmados no mesmo commit, junto com a liberação do lock.

**Garantias para as consumidoras (F04, F05, F06, F07):**

- O mesmo serviço atende os dois canais: as compras pela API contam para lotação, painel, check-in e cancelamento exatamente como as da vitrine.
- As vagas ocupadas (`PENDING` + `CONFIRMED`) nunca passam de `capacity`, mesmo com compras simultâneas pelos dois canais (seção 9).
- `Ticket.priceCents` é o preço do evento no instante da compra e nunca muda depois (R03, R12; o trigger da F01 também impede a alteração).
- `Ticket.code` vem do gerador de `shared.Ids` (8 caracteres de `ABCDEFGHJKLMNPQRSTUVWXYZ23456789`, `SecureRandom`) e é único no sistema inteiro (checagem prévia + índice único da F01).
- O status do ingresso sai de `PENDING` uma única vez. A F03 só faz `PENDING → CONFIRMED | DECLINED`, pelo worker. `CANCELLED`/`REFUNDED` são da F07. Os triggers da F01 recusam qualquer outra transição.
- Compras pela API ficam com `participantId = null` e nunca aparecem em Meus ingressos, mesmo que `buyerEmail` coincida com o e-mail de uma conta (CA-F04-06).

**Mapeamento previsto pela F04** (o contrato HTTP é da F04; a ordem já vem garantida pelo serviço):

| Resultado           | HTTP | Corpo |
| ------------------- | ---- | ----- |
| `Accepted`          | 202  | `{"ticketId":…, "code":…, "status":"pending"}` |
| `InvalidRequest`    | 422  | `{"error":"invalid_request"}` |
| `EventNotAvailable` | 404  | `{"error":"event_not_available"}` |
| `SoldOut`           | 409  | `{"error":"sold_out"}` |

Se o JSON vier sem algum campo, a F04 monta o comando com o campo `null`, e o serviço devolve `InvalidRequest`. Tipo JSON errado (ex.: número em `cardNumber`) é tratado pela F04 como 422.

### F03.P2: gateway simulado e worker

```java
package br.com.catraca.sales;

public interface PaymentGateway {
    /** Decide o resultado e quando a resposta "chega". cardNumber já validado (16 dígitos). */
    PaymentDecision authorize(String cardNumber);
}

public record PaymentDecision(PaymentOutcome outcome, Duration responseDelay) {}

@Component
public class SimulatedPaymentGateway implements PaymentGateway {
    public SimulatedPaymentGateway(GatewayProperties properties);              // usado pelo Spring
    SimulatedPaymentGateway(GatewayProperties properties, RandomGenerator rnd); // testes (semente fixa)
}

@ConfigurationProperties("catraca.gateway")
public record GatewayProperties(@DefaultValue("1") double delayScale) {
    /** delayScale >= 0 e finito; senão a aplicação não sobe. */
}
```

Tabela do gateway simulado (final = 4 últimos dígitos). O atraso é sorteado de forma uniforme, em milissegundos, e depois multiplicado por `delayScale`:

| Final          | Resultado | Atraso sorteado (fator 1) | Faixa do PRD |
| -------------- | --------- | ------------------------- | ------------ |
| `0001`         | `APPROVE` | 2,0 s – 4,0 s             | 2 – 5 s      |
| `0002`         | `DECLINE` | 2,0 s – 4,0 s             | 2 – 5 s      |
| `0003`         | `APPROVE` | 31,0 s – 38,0 s           | 30 – 40 s    |
| `0004`         | `DECLINE` | 31,0 s – 38,0 s           | 30 – 40 s    |
| qualquer outro | `DECLINE` | 2,0 s – 4,0 s             | 2 – 5 s      |

- **Fator de escala:** propriedade `catraca.gateway.delay-scale`, alimentada pela variável `GATEWAY_DELAY_SCALE`, padrão `1`. A F03 declara o mapeamento em `src/main/resources/catraca-sales.properties` (`catraca.gateway.delay-scale=${GATEWAY_DELAY_SCALE:1}`), carregado por `@PropertySource` na configuração do pacote `sales`, sem editar a configuração da F01. O modo padrão (`./scripts/up.sh`) não define a variável.
- Na subida, o gateway registra `INFO Gateway simulado ativo: fator de atraso <fator>` (no modo padrão: `fator de atraso 1.0`). Com fator diferente de 1, registra também um `WARN` dizendo que o atraso foi reduzido e que isso é só para testes.

```java
package br.com.catraca.sales;

@Component
public class PaymentWorker {
    /** Roda a cada 200 ms (fixedDelay); processa todos os jobs vencidos e registra erros sem parar. */
    @Scheduled(fixedDelay = 200)
    public void tick();

    /** Processa todos os jobs com dueAt <= clock.instant(). Retorna quantos processou. */
    public int processDueJobs();

    /** Igual, com "agora" explícito: para testes (F03 e F07) aplicarem jobs futuros de forma determinística. */
    public int processDueJobs(Instant now);
}
```

**Processamento de um job** (uma transação por job, em `sales.PaymentJobProcessor`):

1. Pega o próximo job vencido: `SELECT * FROM payment_jobs WHERE processed_at IS NULL AND due_at <= :now ORDER BY due_at LIMIT 1 FOR UPDATE SKIP LOCKED`. Se não houver, encerra o ciclo.
2. Aplica o resultado só se o ingresso ainda estiver pendente: `update Ticket t set t.status = :novo where t.id = :ticketId and t.status = PENDING` (JPQL em lote; `:novo` = `CONFIRMED` para `APPROVE`, `DECLINED` para `DECLINE`). O `WHERE` é a primeira barreira; o trigger de transição da F01 é a segunda (recusaria `CANCELLED`/`REFUNDED`/`DECLINED → CONFIRMED` mesmo sem o `WHERE`).
3. Marca o job como processado (`processedAt = now`), tenha o ingresso mudado ou não.
4. Log: `INFO Resposta do gateway aplicada: <ticketId> PENDING -> <status>` se a linha mudou, ou `INFO Resposta do gateway ignorada: <ticketId> não está pendente (<status atual>)` se não mudou.

Para as consumidoras isso significa:
- **F07:** depois que o cancelamento troca `PENDING → CANCELLED` ou `CONFIRMED → REFUNDED`, nenhuma resposta tardia muda o ingresso (R11). O job continua lá e é marcado como processado sem efeito. Nos testes, `processDueJobs(clock.instant().plus(Duration.ofMinutes(1)))` força a "resposta tardia" na hora.
- **Durabilidade:** o job é persistido junto com o ingresso. Se o app reiniciar, os jobs vencidos são aplicados no primeiro ciclo depois da subida.
- **R08/R05:** `DECLINED` não conta como vaga ocupada, então a recusa libera a vaga automaticamente pelo cálculo da F02.

### F03.P3: vitrine pública

| Método | Rota                     | Resposta |
| ------ | ------------------------ | -------- |
| GET    | `/`                      | 200, eventos de `EventCatalog.listOnSale()`, na ordem do catálogo (`startsAt` crescente, depois id). Vagas de todos os itens numa chamada só: `SeatService.availableSeats(Collection<Event>)` |
| GET    | `/eventos/{id}`          | 200 se `findOnSale(id)` existe, com `SeatService.availableSeats(event)`; senão 404 com a página `vitrine/evento-indisponivel` (sem nenhum dado do evento) |
| POST   | `/eventos/{id}/comprar`  | campo de formulário `cardNumber` + `_csrf`. Respostas na seção 7 |

**Marcação estável** (ganchos `data-*` para testes e contratos da F03, F04 e F07). O texto de cada elemento com `data-col`/`data-role` fica direto no elemento, sem tags internas:

```html
<!-- GET / : um item por evento à venda -->
<li data-event-id="evt_x">
  <a href="/eventos/evt_x" data-col="name">Jazz no Porão</a>
  <span data-col="starts-at">05/02/2027 21:00</span> · <span data-col="venue">Bar X</span> · <span data-col="price">R$ 100,00</span>
  <span>Vagas disponíveis: <span data-col="available-seats">2</span></span>
  <strong data-role="sold-out">Ingressos esgotados</strong>        <!-- só quando a vaga disponível é 0 (D1) -->
</li>
<p data-role="empty">…</p>                                          <!-- só quando não há eventos à venda -->

<!-- GET /eventos/{id} (também nas respostas 409 e 422 da compra) -->
<section data-event-id="evt_x">
  <h1 data-col="name">…</h1> <span data-col="starts-at">…</span> <span data-col="venue">…</span> <span data-col="price">…</span>
  <span>Vagas disponíveis: <span data-col="available-seats">2</span></span>
  <p data-role="purchase-error">…</p>                              <!-- só na resposta 422 -->
  <form data-role="purchase-form" method="post" action="/eventos/evt_x/comprar">   <!-- th:action: o _csrf entra sozinho -->
    <label>Número do cartão <input name="cardNumber" inputmode="numeric" maxlength="16" required></label>
    <button>Comprar ingresso</button>
  </form>
  <p data-role="sold-out">Ingressos esgotados</p>                 <!-- quando a vaga disponível é 0 -->
  <p data-role="organizer-notice">Compras são feitas com uma conta de participante.</p>  <!-- organizador logado (D4) -->
</section>
```

Regra de exibição da página do evento: o formulário aparece se, e só se, há vaga disponível e quem vê não é organizador (visitante e participante veem); `Ingressos esgotados` aparece se, e só se, a vaga disponível é 0; o aviso aparece se, e só se, há um organizador logado.

### F03.P4: Meus ingressos

`GET /meus-ingressos` lista **todos** os ingressos com `participantId` igual ao do participante logado, de qualquer status e de qualquer evento (inclusive cancelado, para o CX-13 da F07), do mais recente para o mais antigo (`createdAt` decrescente, depois id) (D6).

```html
<p data-role="purchase-notice">…</p>          <!-- só quando ?compra=<ticketId> é um ingresso do próprio participante -->
<tr data-ticket-id="tkt_x" data-event-id="evt_y">
  <td data-col="event">Jazz no Porão</td>
  <td data-col="starts-at">05/02/2027 21:00</td>
  <td data-col="status">pendente</td>          <!-- rótulo exato do PRD, seção 3 -->
  <td data-col="code">K7Q2M9XA</td>
  <td data-col="price">R$ 100,00</td>          <!-- valor pago (D6) -->
</tr>
<p data-role="empty">…</p>                     <!-- sem ingressos -->
```

- Rótulos: `PENDING` → `pendente`, `CONFIRMED` → `confirmado`, `DECLINED` → `recusado`, `CANCELLED` → `cancelado`, `REFUNDED` → `estornado` (`sales.TicketStatusLabels.of(TicketStatus)`, público).
- `data-ticket-id` expõe o `tkt_...` do ingresso. É o que permite ao contrato da F04 consultar em `GET /api/partner/tickets/{id}` um ingresso comprado na vitrine (CX-07), junto com o `?compra=` do redirecionamento.

## 4. Consumes (o que esta feature usa das outras)

| Item   | De  | Nome de referência | Uso na F03 |
| ------ | --- | ------------------ | ---------- |
| F01.P1 (infraestrutura) | F01 | `scripts/up.sh`, `scripts/gates.sh`, `scripts/login.sh <email> <senha> <cookiejar>`, `scripts/csrf.sh <cookiejar>` (token de `GET /csrf`), `scripts/post.sh <cookiejar> <caminho> [campo=valor...]`, agregador `scripts/aceitacao.sh`, `compose.yaml` (serviços `app` e `db`) | Subida no modo padrão, gates com PostgreSQL real, sessão, CSRF e POST no contrato e em `scripts/aceitacao/F03.sh`; o agregador chama o script da F03 |
| F01.P2 | F01 | `domain.Event`, `domain.Ticket`, `domain.PaymentJob` e enums; esquema com índice único em `tickets.code` e triggers de guarda | Gravação de ingresso e job; o lock do evento chega pela F02 (`findOnSaleForUpdate`, que usa `EventRepository.findByIdForUpdate`) |
| F01.P3 | F01 | `identity.CurrentUser` (principal do Spring Security: `id` Long, `name`, `email`, `role`); `SecurityFilterChain` web; login em `/entrar`; cadastro em `/cadastro` | `@AuthenticationPrincipal CurrentUser user`: `user.id()` → `participantId`, `user.email()` → `buyerEmail`, papel decide o aviso de D4. A cadeia da F01 já deixa `GET /` e `GET /eventos/**` públicos e restringe `POST /eventos/*/comprar` e `/meus-ingressos` a `PARTICIPANT` |
| F01.P4 (infraestrutura) | F01 | `identity.SeedRunner` | Participante e organizador A da seed no contrato e no script de aceitação |
| F01.P5 | F01 | `templates/layout.html`; `CurrentUser` nas views via `@ControllerAdvice`; placeholder em `GET /` | Layout e navegação (links "vitrine" → `/` e "meus ingressos" → `/meus-ingressos`). O placeholder de `/` é substituído pela vitrine (repasse explícito da F01) |
| F01.P6 | F01 | `shared.Ids`, `shared.Money`, bean `Clock` | Id `tkt_...` e código do ingresso; `R$ 100,00`; `createdAt`, `dueAt` e "agora" do worker |
| Apoio de testes | F01 | `br.com.catraca.testsupport`: `IntegrationTestBase`, `DatabaseCleaner`, `TestUsers`, `AdjustableClock`, `DomainFixtures`, `BrowserSession` (AGENTS, regra 11) | Base de todos os testes de integração da F03, usada sem editar |
| F02.P1 | F02 | `events.EventService` (`create`, `update`, `publish`; `EventData`); rotas `POST /organizador/eventos` (→ `302` para `/organizador/eventos/{id}`) e `POST /organizador/eventos/{id}/editar`, campos `name`, `startsAt` (`AAAA-MM-DDTHH:MM`), `venue`, `capacity`, `price` (`100,00`), rejeição = `422` | Testes de CX-03/CX-04 pelo serviço real; criação e edição de eventos no contrato |
| F02.P2 | F02 | `events.EventCatalog.listOnSale()`, `findOnSale(id)`, `findOnSaleForUpdate(id)`; rota `POST /organizador/eventos/{id}/publicar` | Vitrine e página do evento; compra com lock (`findOnSaleForUpdate`); publicação no contrato |
| F02.P3 | F02 | `events.SeatService.occupiedSeats(String eventId)`, `availableSeats(Event)`, `availableSeats(Collection<Event>)` | Vagas na lista (em lote), na página do evento e na checagem de `SoldOut` sob o lock |

**Nomes a conferir com a spec da F01** (a semântica está fixada acima; só o nome muda, se a F01 fixar outro):

| Assumido aqui | Observação |
| ------------- | ---------- |
| Enums `domain.TicketStatus`, `domain.TicketChannel`, `domain.EventStatus`, `domain.PaymentOutcome` e o tipo de `CurrentUser.role` | Valores da seção 7 do PRD, gravados como texto |
| `domain.TicketRepository` e `domain.PaymentJobRepository` | Só `save` |
| Métodos de `shared.Ids` para o id `tkt_...` e para o código do ingresso | A F03 só chama; não tem alfabeto nem sorteio próprios |
| API das classes de `testsupport` (avançar o `AdjustableClock`, criar usuários e fixtures, sessão do `BrowserSession`) | Os testes da seção 10 usam essas classes pelo nome |
| Arquivos do placeholder de `/` | Indicados no repasse da F01 |

Consultas novas ficam no pacote `sales` (AGENTS, regra 9): `sales.SalesTicketRepository extends Repository<Ticket, String>` (`existsByCode`, atualização condicional, consulta de Meus ingressos com projeção `MyTicketView`, com join por id entre `Ticket` e `Event`, já que as entidades não têm associação JPA) e `sales.PaymentJobQueue` (`EntityManager`: consulta nativa com `SKIP LOCKED` e marcação de processado).

## 5. Decisões

### 5.1 Decisões de produto

Respostas às questões do rascunho, aceitas.

| ID | Decisão |
| -- | ------- |
| D1 | Evento esgotado continua na vitrine, com `Vagas disponíveis: 0` e `Ingressos esgotados` no item. |
| D2 | A F03 não filtra por data: evento publicado com data já passada continua à venda. O catálogo da F02 é a fonte única, para a vitrine e para a API. |
| D3 | O visitante vê o formulário de compra. Ao enviar, vai para o login (`302` para `/entrar`, CX-02) e nada é criado. Depois do login, segue o destino padrão da F01 (participante → `/`). O Spring Security só guarda requisições GET para retomar depois do login, então o POST de compra não é repetido. |
| D4 | Organizador não compra. Na página do evento ele vê os dados sem o formulário, com o aviso `Compras são feitas com uma conta de participante.`. `POST /eventos/{id}/comprar` e `/meus-ingressos` respondem `403` a quem não é `PARTICIPANT` pela cadeia de segurança da F01; o controller da F03 só decide exibir o aviso. |
| D5 | O formulário tem só o campo "Número do cartão"; o `buyerEmail` é o e-mail da conta. O número precisa ter exatamente 16 dígitos, sem espaços nem hífens (a mesma regra da API): `4000 0000 0000 0001` é recusado com 422. |
| D6 | Meus ingressos mostra evento, data do evento, status (rótulo), código e valor pago, do mais recente para o mais antigo, incluindo ingressos de evento cancelado. Não mostra check-in. |
| D7 | Textos que o PRD não define: os da seção 8 marcados com D7. |

### 5.2 Decisões técnicas

| Decisão | Alternativas consideradas | Motivo |
| ------- | ------------------------- | ------ |
| **R07: lock pessimista na linha do evento.** `EventCatalog.findOnSaleForUpdate` → conta as vagas → insere ingresso e job, tudo na mesma transação de `purchase` | Contador com `UPDATE … WHERE ocupadas < lotação`; isolamento `SERIALIZABLE` com nova tentativa; advisory lock; lock otimista (`@Version`) no evento | Serializa só as compras do **mesmo** evento, sem coluna redundante (as vagas continuam derivadas de R05, uma fonte só) e sem tempestade de novas tentativas com 30 concorrentes. Cada transação dura milissegundos. É o lock que a invariante do PRD (seção 7) exige em toda operação que cria ingresso. É fácil de provar com teste |
| Lock e "à venda" numa chamada só: `findOnSaleForUpdate`, sem carregar o evento antes na transação | `findByIdForUpdate` + `findOnSale`; checar `status == PUBLISHED` direto na entidade | A F02 garante que a leitura com lock é a primeira carga do evento (se ele já estivesse no contexto de persistência, o Hibernate devolveria a instância antiga) e mantém a definição única de "à venda" |
| Ordem fixa: validação → evento → vagas | Validar no controller da vitrine e no da API | É a ordem do PRD (6.2). Uma regra só para os dois canais. Validar sem tocar no banco evita abrir lock à toa para pedido inválido |
| Validação por Bean Validation no próprio `PurchaseCommand` (`@NotBlank @Email`, `@NotNull @Pattern("[0-9]{16}")`), sem normalizar (sem trim, sem tirar espaços) | Regex própria de e-mail; normalizar espaços do cartão | Ecossistema Spring (`-validation`). `@Email` é o mesmo validador que se espera no cadastro da F01, então a conta nunca é recusada na compra. "16 dígitos" fica literal, igual nos dois canais (D5) |
| `PurchaseResult` como `sealed interface` com `record`s | Exceções por erro; enum + campos opcionais | `switch` exaustivo na F04 e na vitrine. Resultado esperado não é exceção |
| **Gateway assíncrono durável:** `PaymentJob` persistido + `@Scheduled(fixedDelay = 200)` + `FOR UPDATE SKIP LOCKED` | `@Async`/`ScheduledExecutorService`/`TaskScheduler.schedule` em memória; broker de mensagens | Em memória, a resposta se perde num restart. Broker fica fora da stack. Polling de 200 ms cabe nas margens de tempo e `SKIP LOCKED` permite mais de um worker sem processar o mesmo job duas vezes |
| **Um job por transação** no worker | Lote de N jobs por transação | Cada transação do worker trava um ingresso só. Assim ele nunca forma ciclo de lock com o cancelamento (F07), que trava vários ingressos do evento de uma vez (seção 9) |
| Resultado e atraso decididos na compra e gravados no job; só `cardLast4` é persistido | Chamar o gateway no worker com o número completo | O número completo do cartão nunca vai para banco nem log. O modelo `PaymentJob.outcome` do PRD já prevê isso |
| Aplicação condicional `… where t.status = PENDING` (JPQL em lote), com o trigger de transição da F01 como segunda barreira | Carregar a entidade e checar em memória | Atômico contra a F07 sem lock extra: no PostgreSQL, o `UPDATE` reavalia o `WHERE` depois de esperar o lock da linha (seção 9). Linha que não casa o `WHERE` não dispara o trigger, então o caso normal não gera erro |
| Faixas de atraso: 2,0–4,0 s (rápidos) e 31–38 s (lentos) | Usar a faixa inteira do PRD (2–5 s e 30–40 s) | Com o ciclo de 200 ms e a latência do HTTP, "confirmado em até 5 s" e "pendente aos 30 s / resolvido aos 40 s" passam com folga, sem sair da tabela do PRD |
| `GATEWAY_DELAY_SCALE` mapeado por `@PropertySource` do pacote `sales` | Editar o `application.*` da F01 | Isolamento entre features (AGENTS, regra 9). Se a F01 também mapear, a configuração dela prevalece com o mesmo valor |
| Código do ingresso pelo gerador de `shared.Ids` (F01). A F03 só garante a unicidade: `existsByCode` com até 5 tentativas e o índice único da F01 como última barreira. A chamada passa por `sales.TicketCodeSource` (interface do pacote, cuja implementação padrão só delega a `shared.Ids`), para o teste de colisão forçar um código repetido | Gerador próprio na F03; confiar só no índice único | Um gerador só no sistema (sem `0/O/1/I`, que se confundem ao digitar no check-in; 32⁸ ≈ 1,1 × 10¹² combinações, imprevisível). A checagem prévia evita erro na colisão com código já gravado. A colisão exata entre duas transações simultâneas (≈ 2⁻⁴⁰ por par) faz o índice rejeitar uma delas, que falha sem gravar nada. Risco aceito |
| Autorização pela cadeia web da F01 (`POST /eventos/*/comprar` e `/meus-ingressos` só `PARTICIPANT`); a F03 não edita o `SecurityFilterChain` nem repete a checagem | Checar o papel no controller (`AccessDeniedException`); method security | A regra já existe e é da F01: visitante → `302` para `/entrar`, papel errado → `403`, POST sem CSRF → `403`. Duas fontes da mesma regra divergiriam. O controller só usa o papel para decidir exibir o aviso de D4 |
| `@AuthenticationPrincipal CurrentUser user`; `buyerEmail = user.email()` | Ler o e-mail no repositório de `User` | O principal da F01 já traz o e-mail, e a conta não muda de e-mail (edição de perfil fora de escopo, PRD 15). A F03 não acessa a tabela `users` |
| A vitrine renderiza as próprias respostas de erro (404/409/422) com status HTTP explícito | `ResponseStatusException` → página `/error` | Não depende de a F01 liberar o dispatch de `/error` para visitantes. Status distintos facilitam o contrato |
| Compra aceita → `302 /meus-ingressos?compra={ticketId}` | Redirecionar sem parâmetro | Permite destacar o ingresso novo e dá ao contrato (e ao da F04, CX-07) o `tkt_...` sem consultar o banco |
| Thymeleaf no servidor, com ganchos `data-*` estáveis | Parsear o texto da página | Testes e contratos com `curl` ficam robustos a mudanças de layout |
| Sem limite de ingressos por participante | Limitar por conta | O PRD não limita: cada compra é de um ingresso, e o participante pode comprar de novo |
| Datas em `America/Sao_Paulo`, formato `dd/MM/yyyy HH:mm`; dinheiro por `shared.Money` | | PRD seção 15 e R12 |
| **Nenhuma migration** | `V300+` para índices | O esquema completo é da F01 (PRD, seção 7). `SalesSchemaIntegrationTest` confirma as restrições de que a F03 depende |
| Critérios que exigem o produto no ar com tempos reais vão em `scripts/aceitacao/F03.sh` (host); o resto fica nos gates, com `AdjustableClock` | Provar os tempos nos gates com fator de atraso reduzido | Gates rápidos e determinísticos (relógio ajustável e `processDueJobs(Instant)`). As faixas reais do gateway (2–5 s e 30–40 s), a resposta sem esperar o gateway e as 30 compras por HTTP só se provam com o produto subido no modo padrão (AGENTS, regra 11) |
| Testes em classes `*Test` (integração: `*IntegrationTest`; concorrência: `*ConcurrencyTest`), rodadas pelo Surefire no `./mvnw verify` | `*IT` com Failsafe | Convenção técnica do AGENTS.md; mesmo padrão da F02 |
| Substituir o placeholder de `GET /` deixado pela F01 | Mapear a vitrine em outra rota | `GET /` é rota da F03 pelo PRD (8.4), e a F01 deixa o placeholder com repasse explícito. Manter os dois daria mapeamento ambíguo na subida |

## 6. Modelo de dados

A F03 não cria tabelas nem colunas. As entidades da F01 não têm associações JPA (`eventId` e `participantId` são ids simples), o esquema é validado na subida (`ddl-auto=validate`) e `open-in-view=false`: as views só recebem entidades com campos simples ou projeções, sem carga preguiçosa fora de transação.

| Tabela         | Operação da F03 | Detalhe |
| -------------- | --------------- | ------- |
| `events`       | lê (com lock)   | `SELECT … FOR UPDATE` via `findOnSaleForUpdate` na compra (o dialeto pode emitir `FOR NO KEY UPDATE`; os dois são mutuamente exclusivos entre compras). Lê `capacity`, `price_cents`, `status`, `name`, `starts_at` e `venue`. Nunca altera |
| `tickets`      | insere, atualiza, lê | Insere `PENDING`; o worker faz `status` `PENDING → CONFIRMED/DECLINED` condicionalmente; Meus ingressos filtra por `participant_id`; `existsByCode`. Nunca altera `price_cents` |
| `payment_jobs` | insere, atualiza, lê | Insere na compra; o worker pega com `FOR UPDATE SKIP LOCKED` e grava `processed_at` |
| `users`        | não acessa      | O participante e o e-mail vêm do `CurrentUser` |

**Restrições da F01 de que a F03 depende** (verificadas por `SalesSchemaIntegrationTest`; se faltar alguma, é defeito da F01 a reportar, não a corrigir na F03):

- índice único em `tickets.code`; FK `tickets.event_id → events.id`; FK `payment_jobs.ticket_id → tickets.id`;
- trigger de ingresso: só `PENDING → CONFIRMED | DECLINED | CANCELLED` e `CONFIRMED → REFUNDED`; `price_cents` imutável;
- trigger de evento: só `DRAFT → PUBLISHED` e `PUBLISHED → CANCELLED`; evento `CANCELLED` não aceita `UPDATE`.

Recomendados para desempenho: índice em `tickets(event_id, status)`, índice em `tickets(participant_id)`, índice parcial em `payment_jobs(due_at) WHERE processed_at IS NULL`.

## 7. Rotas e telas

| Método | Rota | Quem acessa | Comportamento |
| ------ | ---- | ----------- | ------------- |
| GET  | `/` | todos (público na cadeia da F01) | Eventos à venda com nome (link), data, local, preço e `Vagas disponíveis: N`. Com N = 0, também `Ingressos esgotados` (D1). Sem eventos: mensagem de lista vazia |
| GET  | `/eventos/{id}` | todos (público na cadeia da F01) | À venda: dados + formulário de compra (só o campo do cartão, D5) ou, sem vaga, `Ingressos esgotados` no lugar do formulário. Visitante vê o formulário (D3). Organizador logado: sem formulário, com o aviso de D4. Não à venda: **404** com `vitrine/evento-indisponivel`, sem nenhum dado |
| POST | `/eventos/{id}/comprar` | `PARTICIPANT` (cadeia da F01) | Visitante: `302` para `/entrar` (entry point da F01), sem criar nada; depois do login, destino padrão da F01 (D3). Logado sem o papel: **403** (F01). Sem token CSRF: **403** (F01). Participante: monta `PurchaseCommand.storefront(id, user.id(), user.email(), cardNumber)` e responde conforme o resultado: `Accepted` → **302** `/meus-ingressos?compra={ticketId}`; `InvalidRequest` → **422**, a página do evento com `data-role="purchase-error"`; `EventNotAvailable` → **404** `vitrine/evento-indisponivel`; `SoldOut` → **409**, a página do evento com `Ingressos esgotados` no lugar do formulário |
| GET  | `/meus-ingressos` | `PARTICIPANT` (cadeia da F01) | Visitante → `302` para `/entrar`; organizador → **403** (F01). Lista os ingressos do participante (seção 3, F03.P4). Com `?compra={ticketId}` de um ingresso dele, mostra o aviso de compra recebida; parâmetro de outro ingresso é ignorado |

Templates (todos usam o `layout.html` da F01): `templates/vitrine/lista.html`, `templates/vitrine/evento.html`, `templates/vitrine/evento-indisponivel.html`, `templates/vitrine/meus-ingressos.html`. Controllers: `sales.web.StorefrontController` (as três primeiras rotas) e `sales.web.MyTicketsController`.

A F01 deixa um placeholder em `GET /` com repasse explícito para a F03. A F03 o remove e põe a vitrine no lugar (plano, E6). É a única edição fora de `sales`, prevista no repasse.

## 8. Erros, validações e mensagens exatas

**Validação de entrada** (no `PurchaseService`, para os dois canais):

| Campo        | Regra | Falha |
| ------------ | ----- | ----- |
| `buyerEmail` | `@NotBlank @Email` (Hibernate Validator), sem trim | `InvalidRequest{BUYER_EMAIL}` |
| `cardNumber` | `@NotNull @Pattern("[0-9]{16}")`: exatamente 16 dígitos ASCII, sem espaços nem hífens | `InvalidRequest{CARD_NUMBER}` |
| `eventId`    | nulo, em branco, inexistente, rascunho ou cancelado | `EventNotAvailable` (não é erro de corpo) |

Na vitrine, `buyerEmail` vem da conta (já validado no cadastro). Se ainda assim vier `BUYER_EMAIL`, a resposta é 422 com mensagem genérica e um `WARN` no log.

**Textos da interface:**

| Situação | Onde | HTTP | Texto | Origem |
| -------- | ---- | ---- | ----- | ------ |
| Sem vaga disponível | página do evento (no lugar do formulário) e resposta da tentativa | 200 / 409 | `Ingressos esgotados` | PRD R07 (exato) |
| Sem vaga, na lista | `/` | 200 | `Ingressos esgotados` ao lado de `Vagas disponíveis: 0` | D1 |
| Status do ingresso | Meus ingressos | 200 | `pendente`, `confirmado`, `recusado`, `cancelado`, `estornado` | PRD seção 3 (exato) |
| Valores | todas as páginas | | `R$ 100,00` (`shared.Money`) | PRD R12 |
| Vagas | `/` e página do evento | | `Vagas disponíveis: N` | D7 |
| Cartão inválido | página do evento | 422 | `Informe os 16 dígitos do número do cartão, sem espaços.` | D7 |
| E-mail da conta inválido (não deveria ocorrer) | página do evento | 422 | `Não foi possível concluir a compra.` | D7 |
| Evento indisponível | `vitrine/evento-indisponivel` | 404 | `Evento não encontrado.` | D7 |
| Compra aceita | Meus ingressos (`?compra=`) | 200 | `Compra recebida! O ingresso fica pendente até a resposta do pagamento.` | D7 |
| Vitrine vazia | `/` | 200 | `Nenhum evento à venda no momento.` | D7 |
| Meus ingressos vazio | `/meus-ingressos` | 200 | `Você ainda não tem ingressos.` | D7 |
| Organizador na página do evento | página do evento | 200 | `Compras são feitas com uma conta de participante.` | D4, D7 |
| Rótulo do campo | página do evento | | `Número do cartão` | D5, D7 |
| Botão de compra | página do evento | | `Comprar ingresso` | D7 |

As páginas de `403` e o login são da F01.

**Logs:** a compra aceita registra `INFO` com ticket, evento, canal e `cardLast4`. O worker registra "aplicada" ou "ignorada" (seção 3). Nenhum log, `toString` ou mensagem de erro contém o número completo do cartão.

## 9. Concorrência e consistência

- **Reserva de vaga (R07).** `purchase` roda numa transação `READ COMMITTED` (padrão do PostgreSQL). O `SELECT … FOR UPDATE` do evento, feito por `findOnSaleForUpdate`, faz cada compra do mesmo evento esperar a anterior terminar. Como cada instrução do `READ COMMITTED` tira um snapshot novo, a contagem de vagas que vem depois do lock já enxerga os ingressos confirmados pela compra anterior. Toda inserção de ingresso de um evento passa por esse lock (os dois canais usam o mesmo serviço). Por isso `ocupadas ≤ capacity` é invariante.
- **Liberação de vaga.** O worker (`PENDING → DECLINED`) não pega o lock do evento: liberar vaga nunca viola a lotação. No pior caso, uma compra concorrente vê a vaga ainda ocupada e recebe `SoldOut` por milissegundos, o que é aceitável.
- **Preço vigente (R03).** `priceCents` é lido do evento sob o lock. Uma edição de preço concorrente (F02) ou fica antes (a compra vê o preço novo) ou depois (a compra grava o antigo), nunca no meio.
- **Lock nas outras operações (PRD, seção 7).** A invariante do PRD obriga edição e publicação (F02) e cancelamento (F07) a travar o mesmo evento antes de decidir. Assim a regra "lotação ≥ ocupadas" e a regra "cancelado não vende" ficam serializadas com as compras.
- **Worker × cancelamento (R08, R11).** Se a F07 já trocou o ingresso (commit feito), o `UPDATE … WHERE status = 'PENDING'` do worker afeta 0 linhas. Se a F07 ainda está com a linha travada, o `UPDATE` do worker espera e, depois do commit da F07, o PostgreSQL reavalia o `WHERE` sobre a versão nova: 0 linhas. Se o worker confirmou antes, a F07 vê `CONFIRMED` e estorna. O resultado é sempre coerente com R11. Se algum código futuro esquecer o `WHERE`, o trigger de transição da F01 recusa a mudança.
- **Sem deadlock.** A compra trava o evento e insere linhas novas. O worker trava um job e depois **um** ingresso. A F07 trava o evento e depois os ingressos dele. Como o worker nunca segura dois ingressos nem o evento, não há ciclo. As FKs não travam o evento nas atualizações de status, porque as colunas de chave não mudam.
- **Worker em paralelo / mais de uma instância.** `FOR UPDATE SKIP LOCKED` garante que cada job é pego por um processador só. `processed_at` só é gravado na mesma transação que aplica o resultado. Se essa transação falhar, as duas mudanças são desfeitas e o job volta para a fila.
- **Pool e pico.** Com 30 compras simultâneas e o pool Hikari padrão (10 conexões), as requisições esperam conexão ou lock por poucos milissegundos cada. Não é preciso mudar timeout.

## 10. Estratégia de testes

**Gates** (`./scripts/gates.sh`, em container, `./mvnw verify` com Surefire): classes `*Test` em `src/test/java/br/com/catraca/sales/`.

- Os testes de integração estendem `IntegrationTestBase` (F01), com PostgreSQL real, e começam de banco limpo (`DatabaseCleaner`). Usuários vêm de `TestUsers`; eventos, do `EventService` real da F02 (`create`/`publish`/`update` com `EventData`) ou de `DomainFixtures`; ingressos em status específicos são levados até lá pelas transições que os triggers permitem (evento `DRAFT → PUBLISHED → CANCELLED`; ingresso `PENDING → CONFIRMED → REFUNDED`, `PENDING → DECLINED`, `PENDING → CANCELLED`).
- Web: MockMvc com o Spring Security da F01 ativo e `BrowserSession` (cookies e CSRF).
- Tempo: `AdjustableClock`. Os testes do worker mantêm o relógio parado, criam jobs com `dueAt` no futuro e os aplicam com `processDueJobs(Instant)`, ou avançam o relógio e esperam o worker agendado (polling com timeout). O worker agendado de outros contextos em cache não alcança esses jobs, porque o relógio dele não passa do `dueAt`.
- Testes que dependem de commit (concorrência, worker, web) não usam `@Transactional` no teste.

**Aceitação** (`scripts/aceitacao/F03.sh`): bash, fim de linha LF, bit de execução commitado, roda em Linux e macOS. Roda do host contra o ambiente subido por `./scripts/up.sh` **no modo padrão** (atrasos reais), com `scripts/login.sh`, `scripts/csrf.sh`, `scripts/post.sh`, `curl` e `docker compose exec -T db psql`. Cria os próprios eventos com sufixo único, então pode rodar mais de uma vez sem derrubar o ambiente. Reproduz com asserções os itens `CT-F03-01` a `CT-F03-15` do contrato, imprime uma linha `ok CT-F03-NN <título>` ou `FALHA CT-F03-NN: <detalhe>` por item e sai com código diferente de 0 se algum falhar. Dispara primeiro as compras lentas (`0003`/`0004`) e verifica os outros itens enquanto espera (duração alvo: menos de 2 min). É chamado pelo agregador `scripts/aceitacao.sh` da F01 e pelo item `CT-F03-17` do contrato.

| Critério | Gates (`br.com.catraca.sales…`) | Aceitação (`scripts/aceitacao/F03.sh`) |
| -------- | ------------------------------- | -------------------------------------- |
| CA-F03-01 | `web.StorefrontPagesIntegrationTest`: rascunho fora; publicado dentro com vagas = lotação − ocupadas (lote); cancelado fora e com 404 na página, sem o nome do evento; visitante sem login recebe 200; ordem do catálogo; lista vazia | CT-F03-01, CT-F03-02 |
| CA-F03-02 | `PurchaseServiceIntegrationTest.acceptedIsPendingAndOccupiesSeat` (ingresso `PENDING`, job com `dueAt` futuro, vagas −1); `web.StorefrontPurchaseIntegrationTest.respondsWithoutWaitingGateway` (302 com o relógio parado, ingresso ainda pendente) | CT-F03-04 (resposta em menos de 2 s com cartão `0003`) |
| CA-F03-03 | `SimulatedPaymentGatewayTest` (cada final → resultado; 10 000 sorteios por faixa dentro de [2000, 4000] ms e [31000, 38000] ms; fator 0, 0,01 e 1; fator negativo recusado); `GatewayPropertiesTest` (`ApplicationContextRunner`: padrão 1, `GATEWAY_DELAY_SCALE=0.5` → 0,5); `PaymentWorkerIntegrationTest.appliesOnlyWhenDue` (`processDueJobs(dueAt − 1 ms)` não aplica; `processDueJobs(dueAt)` aplica `CONFIRMED`/`DECLINED`); `SalesFlowIntegrationTest.gatewayFlows` (relógio avançado, worker agendado real) | CT-F03-05, CT-F03-06 (tempos reais) |
| CA-F03-04 | `PurchaseValidatorTest` (15, 17, letras, espaços, vazio, nulo; e-mails inválidos); `PurchaseServiceIntegrationTest.invalidCardCreatesNothing` (inclusive com evento esgotado, inexistente e cancelado → `InvalidRequest`, zero ingressos e jobs); `web.StorefrontPurchaseIntegrationTest.invalidCardShows422` | CT-F03-07 |
| CA-F03-05 | `PaymentWorkerIntegrationTest.declineFreesSeat` (`availableSeats` volta e uma compra nova é aceita) | CT-F03-08 |
| CA-F03-06 | `web.StorefrontPagesIntegrationTest.soldOutReplacesForm` (lista e página); `web.StorefrontPurchaseIntegrationTest.soldOutAttemptShowsMessage` (409 + `Ingressos esgotados`) | CT-F03-09 |
| CA-F03-07 | `PurchaseConcurrencyTest`: 5 rodadas, cada uma num evento novo de lotação 5, com 30 threads liberadas juntas por `CountDownLatch` → exatamente 5 `Accepted` e 25 `SoldOut`, 5 ingressos no banco, códigos distintos; variante com canais misturados (`STOREFRONT` + `PARTNER_API`); thread amostradora que mede `occupiedSeats` durante a rodada (máximo ≤ 5); cenário com recusas (cartões `0001`/`0002` e uma thread chamando `processDueJobs` com instante futuro) → ocupadas ≤ 5 o tempo todo. Timeout de 60 s por rodada | CT-F03-10 (30 compras HTTP simultâneas, duas rodadas) |
| CA-F03-08 | `PurchaseServiceIntegrationTest.codeFromSharedIds` (código `^[A-HJ-NP-Z2-9]{8}$`, id `tkt_` + 8) e `codeCollisionRetries` (`TicketCodeSource` de teste repete um código já gravado e o serviço pede outro; 5 colisões → exceção e nada gravado); `SalesSchemaIntegrationTest` (índice único em `code`); `web.MyTicketsIntegrationTest` (rótulos exatos dos 5 status, só os próprios ingressos, inclui evento cancelado, não inclui compra da API com o mesmo e-mail, ordem, colunas) | CT-F03-04, CT-F03-11 |
| CA-F03-09 | `PurchaseServiceIntegrationTest.recordsCurrentPrice` (preço do evento muda pelo `EventService` entre duas compras; cada ingresso guarda o seu) | CT-F03-12, CT-F03-14 |
| CA-F03-10 | `PaymentWorkerIntegrationTest.onlyPendingIsUpdated` (ingressos `CANCELLED`, `REFUNDED`, `CONFIRMED` e `DECLINED` ficam intactos, o job é marcado processado e o log diz "ignorada"); `concurrentWorkersProcessEachJobOnce` (4 threads, 50 jobs); `overdueJobsAfterRestart` (job vencido no passado é aplicado pelo worker agendado) | CT-F03-15 |
| CX-02 | `web.StorefrontPurchaseIntegrationTest.visitorRedirectedToLogin` (POST com CSRF válido e sem login → `302 /entrar`, zero ingressos), `visitorPurchaseIsNotReplayedAfterLogin` (depois do login, destino padrão da F01 `/` e zero ingressos), `organizerGets403`, `missingCsrfIsRejected`, `buyerEmailIsAccountEmail`; `SalesFlowIntegrationTest.signedUpParticipantBuys` (`POST /cadastro` → `302 /entrar?cadastrado` → login → compra → Meus ingressos) | CT-F03-03, CT-F03-04 |
| CX-03 | `SalesFlowIntegrationTest.draftHiddenThenPublishedShowsCapacity` (pelo `EventService` da F02) | CT-F03-01 |
| CX-04 | `SalesFlowIntegrationTest.capacityAndPriceRules` (pelo `EventService` da F02: reduzir abaixo das ocupadas falha, aumentar passa, preço novo só nas compras seguintes) | CT-F03-13, CT-F03-14 |

Outros testes dos gates: `PurchaseCommandTest` (invariantes de canal, `toString` sem o número completo), `TicketStatusLabelsTest`, `PurchaseServiceIntegrationTest.fullCardNumberNeverLogged` (saída capturada), `web.StorefrontPagesIntegrationTest.organizerSeesNoticeWithoutForm` (D4), `SalesSchemaIntegrationTest` (FKs e os triggers listados na seção 6).

## 11. Riscos e pontos de integração

- **Nomes da F01 a conferir** (seção 4): enums, repositórios, métodos de `shared.Ids`, API de `testsupport`, arquivos do placeholder. A semântica está fixada; antes da E1 o plano confere os nomes na `main`.
- **Banco no contrato e no script de aceitação:** o `psql` usa usuário e banco `catraca` no serviço `db`. É uma suposição: o nome exato vem da spec da F01, e só a função `sql` dos ajudantes muda.
- **Scripts da F01 no contrato:** o contrato assume que `scripts/post.sh` monta a URL a partir do endereço do produto (`http://localhost:8080`, porta por `APP_PORT`), codifica cada `campo=valor` (url-encode), imprime sempre a linha `Location:` (vazia sem redirecionamento) e grava a sessão no cookie jar; e que `scripts/csrf.sh` funciona com o cookie jar de um visitante sem login, criando a sessão nele. Se a F01 fixar outro formato, só os ajudantes `postar` e `corpo` mudam. A interface do agregador `scripts/aceitacao.sh` (como chama `scripts/aceitacao/F03.sh` e lê o código de saída) também vem da F01.
- **Regras de segurança da F01:** a F03 depende de `GET /` e `GET /eventos/**` públicos, `POST /eventos/*/comprar` e `/meus-ingressos` só `PARTICIPANT`, CSRF ligado e entry point em `/entrar`. A F03 não edita o `SecurityFilterChain`; se uma regra faltar, é defeito da F01 a reportar.
- **Placeholder da F01 em `GET /`:** a F03 o substitui conforme o repasse (seção 7). Se ficar, a subida falha com mapeamento ambíguo.
- **Lock do evento (ponto de integração):** a F03 trava pela F02 (`findOnSaleForUpdate`); edição e publicação (F02) e cancelamento (F07) seguem a mesma invariante do PRD (seção 7). `SeatService` conta `PENDING + CONFIRMED` e devolve 0 em evento cancelado (R05).
- **F07:** testes de "resposta tardia" usam `PaymentWorker.processDueJobs(Instant)`. O cancelamento muda os ingressos na mesma transação que trava o evento.
- **F04:** chamar `purchase` fora de transação própria e montar o comando com `null` para campos ausentes. O id `tkt_...` de um ingresso da vitrine sai de `data-ticket-id` ou do `?compra=` (CX-07).
- **Ganchos `data-*` são interface:** os contratos de F03, F04 (CX-06) e F07 (CX-13) dependem deles. Mudar um gancho exige atualizar esses contratos.
- **Triggers da F01:** fixtures de teste, o contrato e o script de aceitação só usam transições permitidas (evento `PUBLISHED → CANCELLED` e ingresso `PENDING → CANCELLED` para simular o cancelamento que ainda não existe na W3).
- **Tempo nas verificações:** as faixas escolhidas (seção 5.2) dão folga de ≥ 0,8 s em cada limite verificado. Uma máquina muito lenta pode atrasar o ciclo do worker, mas não muda o `dueAt`.
- **Colisão de código entre transações simultâneas:** probabilidade desprezível (seção 5.2). Se acontecer, uma compra falha com erro 500 sem gravar nada.

## 12. Questões em aberto

Nenhuma.
