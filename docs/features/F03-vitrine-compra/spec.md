# Spec F03: Vitrine e compra

| Campo     | Valor                                   |
| --------- | --------------------------------------- |
| Feature   | F03                                     |
| Wave      | W3                                      |
| PRD       | `docs/prd.md`, seção 8.4                |
| Status    | rascunho                                |

## 1. Objetivo

A F03 entrega a vitrine pública (lista de eventos à venda e página de cada evento), a compra de um ingresso pelo participante e Meus ingressos. No centro está o **serviço de compra único** (`sales.PurchaseService`), que a API de parceiros (F04) também vai usar: valida o pedido, reserva a vaga de forma atômica, cria o ingresso pendente com código único e preço vigente e agenda a resposta do gateway simulado. A compra responde na hora. O resultado chega depois, por um worker durável que só altera ingresso que ainda está pendente.

## 2. Critérios cobertos

| Critério  | Resumo | Regras |
| --------- | ------ | ------ |
| CA-F03-01 | Vitrine sem login lista só eventos publicados e não cancelados, com vagas disponíveis | R02, R05 |
| CA-F03-02 | Compra nasce pendente, ocupa vaga e responde sem esperar o gateway | R06 |
| CA-F03-03 | Gateway segue a tabela: `0001` confirmado em até 5 s; `0002`/outros recusados em 2–5 s; `0003`/`0004` em 30–40 s | R08 |
| CA-F03-04 | Cartão sem 16 dígitos é rejeitado antes de criar o ingresso | seção 5 |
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

Pacote `br.com.catraca.sales` (web em `br.com.catraca.sales.web`). Os tipos de domínio (`TicketChannel`, `TicketStatus`, `PaymentOutcome`) são os da F01. Os nomes exatos estão na seção 4.

### F03.P1: serviço de compra único

```java
package br.com.catraca.sales;

/** Pedido de compra de UM ingresso, de qualquer canal. */
public record PurchaseCommand(
        String eventId,                                         // id do evento (evt_...); nulo/vazio => EventNotAvailable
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
2. **Lock do evento:** `eventRepository.findByIdForUpdate(eventId)` é a **primeira** leitura do evento na transação. Depois do lock, `eventCatalog.findOnSale(eventId)`; se vier vazio (inexistente, rascunho ou cancelado), retorna `EventNotAvailable`.
3. **Vagas:** se `seatService.availableSeats(event) <= 0`, retorna `SoldOut`.
4. **Gateway:** `paymentGateway.authorize(cardNumber)` devolve o resultado e o atraso da resposta. Não faz I/O.
5. **Ingresso:** grava um `Ticket` com `id` `tkt_...` (`shared.Ids`), `code` de `TicketCodeGenerator`, `status = PENDING`, `priceCents = event.priceCents` (lido sob o lock), o `channel` e o `participantId` do comando, `buyerEmail`, `cardLast4` (os 4 últimos dígitos) e `createdAt = clock.instant()`.
6. **Pagamento agendado:** grava um `PaymentJob` com `ticketId`, `outcome` e `dueAt = createdAt + responseDelay`, e `processedAt = null`.
7. Retorna `Accepted`. Ingresso e job são confirmados no mesmo commit, junto com a liberação do lock.

**Garantias para as consumidoras (F04, F05, F06, F07):**

- O mesmo serviço atende os dois canais: as compras pela API contam para lotação, painel, check-in e cancelamento exatamente como as da vitrine.
- As vagas ocupadas (`PENDING` + `CONFIRMED`) nunca passam de `capacity`, mesmo com compras simultâneas pelos dois canais (seção 9).
- `Ticket.priceCents` é o preço do evento no instante da compra e nunca muda depois (R03, R12).
- `Ticket.code` tem 8 caracteres do alfabeto `ABCDEFGHJKLMNPQRSTUVWXYZ23456789` e é único no sistema inteiro.
- O status do ingresso sai de `PENDING` uma única vez. A F03 só faz `PENDING → CONFIRMED | DECLINED`, pelo worker. `CANCELLED`/`REFUNDED` são da F07.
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

- **Fator de escala:** propriedade `catraca.gateway.delay-scale`, alimentada pela variável `GATEWAY_DELAY_SCALE`, padrão `1`. A F03 declara o mapeamento em `src/main/resources/catraca-sales.properties` (`catraca.gateway.delay-scale=${GATEWAY_DELAY_SCALE:1}`), carregado por `@PropertySource` na configuração do pacote `sales`, sem editar a configuração da F01. O modo padrão (`./scripts/up.sh`) não define a variável. Só os testes reduzem o atraso.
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
2. Aplica o resultado só se o ingresso ainda estiver pendente: `update Ticket t set t.status = :novo where t.id = :ticketId and t.status = PENDING` (JPQL em lote; `:novo` = `CONFIRMED` para `APPROVE`, `DECLINED` para `DECLINE`).
3. Marca o job como processado (`processedAt = now`), tenha o ingresso mudado ou não.
4. Log: `INFO Resposta do gateway aplicada: <ticketId> PENDING -> <status>` se a linha mudou, ou `INFO Resposta do gateway ignorada: <ticketId> não está pendente (<status atual>)` se não mudou.

Para as consumidoras isso significa:
- **F07:** depois que o cancelamento troca `PENDING → CANCELLED` ou `CONFIRMED → REFUNDED`, nenhuma resposta tardia muda o ingresso (R11). O job continua lá e é marcado como processado sem efeito. Nos testes, `processDueJobs(clock.instant().plus(Duration.ofMinutes(1)))` força a "resposta tardia" na hora.
- **Durabilidade:** o job é persistido junto com o ingresso. Se o app reiniciar, os jobs vencidos são aplicados no primeiro ciclo depois da subida.
- **R08/R05:** `DECLINED` não conta como vaga ocupada, então a recusa libera a vaga automaticamente pelo cálculo da F02.

### F03.P3: vitrine pública

| Método | Rota                     | Resposta |
| ------ | ------------------------ | -------- |
| GET    | `/`                      | 200, lista dos eventos de `EventCatalog.listOnSale()` por `startsAt` crescente (empate: nome) |
| GET    | `/eventos/{id}`          | 200 se `findOnSale(id)` existe; senão 404 com a página `vitrine/evento-indisponivel` (sem nenhum dado do evento) |
| POST   | `/eventos/{id}/comprar`  | campo de formulário `cardNumber` + `_csrf`. Respostas na seção 7 |

**Marcação estável** (ganchos `data-*` para testes e contratos da F03, F04 e F07). O texto de cada elemento com `data-col`/`data-role` fica direto no elemento, sem tags internas:

```html
<!-- GET / : um item por evento à venda -->
<li data-event-id="evt_x">
  <a href="/eventos/evt_x" data-col="name">Jazz no Porão</a>
  <span data-col="starts-at">05/02/2027 21:00</span> · <span data-col="venue">Bar X</span> · <span data-col="price">R$ 100,00</span>
  <span>Vagas disponíveis: <span data-col="available-seats">2</span></span>
  <strong data-role="sold-out">Ingressos esgotados</strong>        <!-- só quando a vaga disponível é 0 (questão Q1) -->
</li>
<p data-role="empty">…</p>                                          <!-- só quando não há eventos à venda -->

<!-- GET /eventos/{id} -->
<section data-event-id="evt_x">
  <h1 data-col="name">…</h1> <span data-col="starts-at">…</span> <span data-col="venue">…</span> <span data-col="price">…</span>
  <span>Vagas disponíveis: <span data-col="available-seats">2</span></span>
  <p data-role="purchase-error">…</p>                              <!-- só na resposta 422 -->
  <form data-role="purchase-form" method="post" action="/eventos/evt_x/comprar">   <!-- th:action: o _csrf entra sozinho -->
    <input name="cardNumber" inputmode="numeric" maxlength="16" required> <button>…</button>
  </form>
  <p data-role="sold-out">Ingressos esgotados</p>                 <!-- no lugar do formulário quando a vaga disponível é 0 -->
</section>
```

### F03.P4: Meus ingressos

`GET /meus-ingressos` lista **todos** os ingressos com `participantId` igual ao do participante logado, de qualquer status e de qualquer evento (inclusive cancelado, para o CX-13 da F07), do mais recente para o mais antigo.

```html
<p data-role="purchase-notice">…</p>          <!-- só quando ?compra=<ticketId> é um ingresso do próprio participante -->
<tr data-ticket-id="tkt_x" data-event-id="evt_y">
  <td data-col="event">Jazz no Porão</td>
  <td data-col="starts-at">05/02/2027 21:00</td>
  <td data-col="status">pendente</td>          <!-- rótulo exato do PRD, seção 3 -->
  <td data-col="code">K7Q2M9XA</td>
  <td data-col="price">R$ 100,00</td>          <!-- valor pago (questão Q6) -->
</tr>
<p data-role="empty">…</p>                     <!-- sem ingressos -->
```

- Rótulos: `PENDING` → `pendente`, `CONFIRMED` → `confirmado`, `DECLINED` → `recusado`, `CANCELLED` → `cancelado`, `REFUNDED` → `estornado` (`sales.TicketStatusLabels.of(TicketStatus)`, público).
- `data-ticket-id` expõe o `tkt_...` do ingresso. É o que permite ao contrato da F04 consultar em `GET /api/partner/tickets/{id}` um ingresso comprado na vitrine (CX-07).

## 4. Consumes (o que esta feature usa das outras)

| Item   | De  | Nome de referência | Uso na F03 |
| ------ | --- | ------------------ | ---------- |
| F01.P1 | F01 | `scripts/up.sh`, `scripts/gates.sh`, `scripts/login.sh`, `compose.yaml` | Subida no modo padrão, gates com PostgreSQL real, login nos contratos |
| F01.P2 | F01 | `domain.Event`, `domain.Ticket`, `domain.PaymentJob`, `EventRepository.findByIdForUpdate(id)` | Lock do evento na compra; gravação de ingresso e job; leitura do e-mail da conta pelo repositório de `User` |
| F01.P3 | F01 | `identity.CurrentUser` (id, nome, papel), `SecurityFilterChain` web | Identifica o participante; visitante é mandado para o login; CSRF nos formulários |
| F01.P4 | F01 | `identity.SeedRunner` | Participante e organizador A da seed nos contratos e testes |
| F01.P5 | F01 | `templates/layout.html` | Layout e navegação (links "vitrine" → `/` e "meus ingressos" → `/meus-ingressos`) |
| F01.P6 | F01 | `shared.Ids`, `shared.Money`, bean `Clock` | `tkt_...`; `R$ 100,00`; `createdAt`, `dueAt` e "agora" do worker |
| F02.P1 | F02 | `events.EventService` | Testes de aceitação de CX-03/CX-04 criam, publicam e editam eventos pelo serviço real |
| F02.P2 | F02 | `events.EventCatalog.listOnSale()`, `findOnSale(id)` | Vitrine; definição única de "à venda", usada também na compra, depois do lock |
| F02.P3 | F02 | `events.SeatService.occupiedSeats(eventId)`, `availableSeats(event)` | Vagas exibidas e checagem de `SoldOut` sob o lock |
| F02.P4 | F02 | `GET /organizador/eventos/{id}` e as ações de criar/editar/publicar | Só nos ajudantes do contrato (CX-03, CX-04) |

**Nomes assumidos, a conferir com a spec da F01** (se a F01 fixar outros nomes, a F03 usa os dela sem mudar a semântica):

| Assumido aqui | Observação |
| ------------- | ---------- |
| Enums `domain.TicketStatus`, `domain.TicketChannel`, `domain.EventStatus`, `domain.PaymentOutcome`, gravados como texto (`'PENDING'`, …) | Valores da seção 7 do PRD |
| `domain.TicketRepository`, `domain.PaymentJobRepository`, repositório de `User` | Só `save`/`findById` |
| Tipo do id do usuário = `Long` | Acompanha `CurrentUser.id()`. Só a F03 usa `participantId` |
| Tabelas `events`, `tickets`, `payment_jobs`, `users`, colunas em snake_case (`due_at`, `processed_at`, `price_cents`, `event_id`, …) | Usadas na consulta nativa do worker e no contrato (`psql`) |
| `Ticket.eventId` como campo simples (sem `@ManyToOne`) | Se for relação, as consultas JPQL usam `t.event` |
| `CurrentUser` obtido como a F01 expuser (ex.: `@AuthenticationPrincipal`) | |

Consultas novas ficam no pacote `sales` (AGENTS, regra 9): `sales.SalesTicketRepository extends Repository<Ticket, String>` (`existsByCode`, atualização condicional, consulta de Meus ingressos com projeção `MyTicketView`) e `sales.PaymentJobQueue` (`EntityManager`: consulta nativa com `SKIP LOCKED` e marcação de processado).

## 5. Decisões técnicas

| Decisão | Alternativas consideradas | Motivo |
| ------- | ------------------------- | ------ |
| **R07: lock pessimista na linha do evento.** `findByIdForUpdate` → conta as vagas → insere ingresso e job, tudo na mesma transação de `purchase` | Contador com `UPDATE … WHERE ocupadas < lotação`; isolamento `SERIALIZABLE` com nova tentativa; advisory lock; lock otimista (`@Version`) no evento | Serializa só as compras do **mesmo** evento, sem coluna redundante (as vagas continuam derivadas de R05, uma fonte só) e sem tempestade de novas tentativas com 30 concorrentes. Cada transação dura milissegundos. É fácil de provar com teste |
| `findByIdForUpdate` é a **primeira** leitura do evento na transação; depois vem `EventCatalog.findOnSale` | Checar `status == PUBLISHED` direto na entidade | Se o evento já estivesse no contexto de persistência, o Hibernate devolveria a instância antiga sem atualizar. O catálogo da F02 continua sendo a única definição de "à venda" |
| Ordem fixa: validação → evento → vagas | Validar no controller da vitrine e no da API | É a ordem do PRD (6.2). Uma regra só para os dois canais. Validar sem tocar no banco evita abrir lock à toa para pedido inválido |
| Validação por Bean Validation no próprio `PurchaseCommand` (`@NotBlank @Email`, `@NotNull @Pattern("[0-9]{16}")`), sem normalizar (sem trim, sem tirar espaços) | Regex própria de e-mail; normalizar espaços do cartão | Ecossistema Spring (`-validation`). `@Email` é o mesmo validador que se espera no cadastro da F01, então a conta nunca é recusada na compra. "16 dígitos" fica literal, igual nos dois canais (ver Q5) |
| `PurchaseResult` como `sealed interface` com `record`s | Exceções por erro; enum + campos opcionais | `switch` exaustivo na F04 e na vitrine. Resultado esperado não é exceção |
| **Gateway assíncrono durável:** `PaymentJob` persistido + `@Scheduled(fixedDelay = 200)` + `FOR UPDATE SKIP LOCKED` | `@Async`/`ScheduledExecutorService`/`TaskScheduler.schedule` em memória; broker de mensagens | Em memória, a resposta se perde num restart. Broker fica fora da stack. Polling de 200 ms cabe nas margens de tempo e `SKIP LOCKED` permite mais de um worker sem processar o mesmo job duas vezes |
| **Um job por transação** no worker | Lote de N jobs por transação | Cada transação do worker trava um ingresso só. Assim ele nunca forma ciclo de lock com o cancelamento (F07), que trava vários ingressos do evento de uma vez (seção 9) |
| Resultado e atraso decididos na compra e gravados no job; só `cardLast4` é persistido | Chamar o gateway no worker com o número completo | O número completo do cartão nunca vai para banco nem log. O modelo `PaymentJob.outcome` do PRD já prevê isso |
| Aplicação condicional `… where t.status = PENDING` (JPQL em lote) | Carregar a entidade e checar em memória | Atômico contra a F07 sem lock extra: no PostgreSQL, o `UPDATE` reavalia o `WHERE` depois de esperar o lock da linha (seção 9) |
| Faixas de atraso: 2,0–4,0 s (rápidos) e 31–38 s (lentos) | Usar a faixa inteira do PRD (2–5 s e 30–40 s) | Com o ciclo de 200 ms e a latência do HTTP, "confirmado em até 5 s" e "pendente aos 30 s / resolvido aos 40 s" passam com folga, sem sair da tabela do PRD |
| `GATEWAY_DELAY_SCALE` mapeado por `@PropertySource` do pacote `sales` | Editar o `application.*` da F01 | Isolamento entre features (AGENTS, regra 9). Se a F01 também mapear, a configuração dela prevalece com o mesmo valor |
| Código do ingresso: 8 caracteres de `ABCDEFGHJKLMNPQRSTUVWXYZ23456789` com `SecureRandom`; `existsByCode` com até 5 tentativas; índice único da F01 como última barreira | UUID truncado; sequência codificada | Sem `0/O/1/I`, que se confundem ao digitar no check-in (F05). 32⁸ ≈ 1,1 × 10¹² combinações, imprevisível. Colisão entre duas transações simultâneas exatamente no mesmo código (≈ 2⁻⁴⁰ por par) faz o índice rejeitar uma delas, que falha sem gravar nada. Risco aceito |
| Autorização de participante no controller: sem `CurrentUser` ou com papel diferente de `PARTICIPANT`, lança `AccessDeniedException` | Editar o `SecurityFilterChain` da F01; ligar method security global | Não mexe em arquivo da F01. O `ExceptionTranslationFilter` manda visitante para o login (entry point da F01) e responde 403 para quem está logado sem o papel |
| A vitrine renderiza as próprias respostas de erro (404/409/422) com status HTTP explícito | `ResponseStatusException` → página `/error` | Não depende de a F01 liberar o dispatch de `/error` para visitantes. Status distintos facilitam o contrato |
| Compra aceita → `302 /meus-ingressos?compra={ticketId}` | Redirecionar sem parâmetro | Permite destacar o ingresso novo e dá ao contrato (e ao da F04, CX-07) o `tkt_...` sem consultar o banco |
| Thymeleaf no servidor, com ganchos `data-*` estáveis | Parsear o texto da página | Testes e contratos com `curl` ficam robustos a mudanças de layout |
| Sem limite de ingressos por participante | Limitar por conta | O PRD não limita: cada compra é de um ingresso, e o participante pode comprar de novo |
| Datas em `America/Sao_Paulo`, formato `dd/MM/yyyy HH:mm`; dinheiro por `shared.Money` | | PRD seção 15 e R12 |
| **Nenhuma migration** | `V300+` para índices | O esquema completo é da F01 (PRD, seção 7). `SalesSchemaIT` confirma as restrições de que a F03 depende |

## 6. Modelo de dados

A F03 não cria tabelas nem colunas.

| Tabela         | Operação da F03 | Detalhe |
| -------------- | --------------- | ------- |
| `events`       | lê (com lock)   | `SELECT … FOR UPDATE` via `findByIdForUpdate` na compra (o dialeto pode emitir `FOR NO KEY UPDATE`; os dois são mutuamente exclusivos entre compras). Lê `capacity`, `price_cents` e `status` |
| `tickets`      | insere, atualiza, lê | Insere `PENDING`; o worker faz `status` `PENDING → CONFIRMED/DECLINED` condicionalmente; Meus ingressos filtra por `participant_id`; `existsByCode` |
| `payment_jobs` | insere, atualiza, lê | Insere na compra; o worker pega com `FOR UPDATE SKIP LOCKED` e grava `processed_at` |
| `users`        | lê              | E-mail da conta → `buyerEmail` nas compras da vitrine |

**Restrições que a F01 precisa entregar** (verificadas por `SalesSchemaIT`): índice único em `tickets.code`; FK `tickets.event_id → events.id`; FK `payment_jobs.ticket_id → tickets.id`. Recomendados para desempenho: índice em `tickets(event_id, status)`, índice em `tickets(participant_id)`, índice parcial em `payment_jobs(due_at) WHERE processed_at IS NULL`. Se faltar alguma restrição obrigatória, é defeito da F01 a reportar, não a corrigir na F03.

## 7. Rotas e telas

| Método | Rota | Quem acessa | Comportamento |
| ------ | ---- | ----------- | ------------- |
| GET  | `/` | todos (sem login) | Eventos à venda com nome (link), data, local, preço e `Vagas disponíveis: N`. Com N = 0, também `Ingressos esgotados` (Q1). Sem eventos: mensagem de lista vazia |
| GET  | `/eventos/{id}` | todos | À venda: dados + formulário de compra (só o campo do cartão) ou, sem vaga, `Ingressos esgotados` no lugar do formulário. Organizador logado: sem formulário, com aviso (Q4). Não à venda: **404** com `vitrine/evento-indisponivel`, sem nenhum dado |
| POST | `/eventos/{id}/comprar` | `PARTICIPANT` | Visitante: redireciona para o login da F01, sem criar nada. Organizador: **403**. Participante: monta `PurchaseCommand.storefront(id, user.id, emailDaConta, cardNumber)` e responde conforme o resultado: `Accepted` → **302** `/meus-ingressos?compra={ticketId}`; `InvalidRequest` → **422**, a página do evento com `data-role="purchase-error"`; `EventNotAvailable` → **404** `vitrine/evento-indisponivel`; `SoldOut` → **409**, a página do evento com `Ingressos esgotados` no lugar do formulário |
| GET  | `/meus-ingressos` | `PARTICIPANT` | Visitante → login; organizador → **403**. Lista os ingressos do participante (seção 3, F03.P4). Com `?compra={ticketId}` de um ingresso dele, mostra o aviso de compra recebida; parâmetro de outro ingresso é ignorado |

Templates (todos usam o `layout.html` da F01): `templates/vitrine/lista.html`, `templates/vitrine/evento.html`, `templates/vitrine/evento-indisponivel.html`, `templates/vitrine/meus-ingressos.html`. Controllers: `sales.web.StorefrontController` (as três primeiras rotas) e `sales.web.MyTicketsController`.

Se a F01 entregar uma página provisória em `GET /` ou `/meus-ingressos`, a F03 a remove na E1 do plano. É a única edição fora de `sales`, e se justifica porque essas rotas são da F03 pelo PRD (8.4).

## 8. Erros, validações e mensagens exatas

**Validação de entrada** (no `PurchaseService`, para os dois canais):

| Campo        | Regra | Falha |
| ------------ | ----- | ----- |
| `buyerEmail` | `@NotBlank @Email` (Hibernate Validator), sem trim | `InvalidRequest{BUYER_EMAIL}` |
| `cardNumber` | `@NotNull @Pattern("[0-9]{16}")`: exatamente 16 dígitos ASCII, sem espaços nem hífens | `InvalidRequest{CARD_NUMBER}` |
| `eventId`    | nulo, vazio, inexistente, rascunho ou cancelado | `EventNotAvailable` (não é erro de corpo) |

Na vitrine, `buyerEmail` vem da conta (já validado no cadastro). Se ainda assim vier `BUYER_EMAIL`, a resposta é 422 com mensagem genérica e um `WARN` no log.

**Textos da interface:**

| Situação | Onde | HTTP | Texto | Origem |
| -------- | ---- | ---- | ----- | ------ |
| Sem vaga disponível | página do evento (no lugar do formulário) e resposta da tentativa | 200 / 409 | `Ingressos esgotados` | PRD R07 (exato) |
| Sem vaga, na lista | `/` | 200 | `Ingressos esgotados` ao lado de `Vagas disponíveis: 0` | Q1 |
| Status do ingresso | Meus ingressos | 200 | `pendente`, `confirmado`, `recusado`, `cancelado`, `estornado` | PRD seção 3 (exato) |
| Valores | todas as páginas | | `R$ 100,00` (`shared.Money`) | PRD R12 |
| Vagas | `/` e página do evento | | `Vagas disponíveis: N` | Q7 |
| Cartão inválido | página do evento | 422 | `Informe os 16 dígitos do número do cartão, sem espaços.` | proposta Q7 |
| E-mail da conta inválido (não deveria ocorrer) | página do evento | 422 | `Não foi possível concluir a compra.` | proposta Q7 |
| Evento indisponível | `vitrine/evento-indisponivel` | 404 | `Evento não encontrado.` | proposta Q7 |
| Compra aceita | Meus ingressos (`?compra=`) | 200 | `Compra recebida! O ingresso fica pendente até a resposta do pagamento.` | proposta Q7 |
| Vitrine vazia | `/` | 200 | `Nenhum evento à venda no momento.` | proposta Q7 |
| Meus ingressos vazio | `/meus-ingressos` | 200 | `Você ainda não tem ingressos.` | proposta Q7 |
| Organizador na página do evento | página do evento | 200 | `Compras são feitas com uma conta de participante.` | proposta Q4/Q7 |
| Botão de compra | página do evento | | `Comprar ingresso` | proposta Q7 |

**Logs:** a compra aceita registra `INFO` com ticket, evento, canal e `cardLast4`. O worker registra "aplicada" ou "ignorada" (seção 3). Nenhum log, `toString` ou mensagem de erro contém o número completo do cartão.

## 9. Concorrência e consistência

- **Reserva de vaga (R07).** `purchase` roda numa transação `READ COMMITTED` (padrão do PostgreSQL). O `SELECT … FOR UPDATE` do evento faz cada compra do mesmo evento esperar a anterior terminar. Como cada instrução do `READ COMMITTED` tira um snapshot novo, a contagem de vagas que vem depois do lock já enxerga os ingressos confirmados pela compra anterior. Toda inserção de ingresso de um evento passa por esse lock (os dois canais usam o mesmo serviço). Por isso `ocupadas ≤ capacity` é invariante.
- **Liberação de vaga.** O worker (`PENDING → DECLINED`) não pega o lock do evento: liberar vaga nunca viola a lotação. No pior caso, uma compra concorrente vê a vaga ainda ocupada e recebe `SoldOut` por milissegundos, o que é aceitável.
- **Preço vigente (R03).** `priceCents` é lido do evento sob o lock. Uma edição de preço concorrente (F02) ou fica antes (a compra vê o preço novo) ou depois (a compra grava o antigo), nunca no meio.
- **Pré-requisitos para F02 e F07 (pontos de integração):** a edição de lotação e preço (F02) e o cancelamento (F07) precisam travar o evento com `findByIdForUpdate` antes de validar e alterar. Assim a regra "lotação ≥ ocupadas" e a regra "cancelado não vende" ficam serializadas com as compras.
- **Worker × cancelamento (R08, R11).** Se a F07 já trocou o ingresso (commit feito), o `UPDATE … WHERE status = 'PENDING'` do worker afeta 0 linhas. Se a F07 ainda está com a linha travada, o `UPDATE` do worker espera e, depois do commit da F07, o PostgreSQL reavalia o `WHERE` sobre a versão nova: 0 linhas. Se o worker confirmou antes, a F07 vê `CONFIRMED` e estorna. O resultado é sempre coerente com R11.
- **Sem deadlock.** A compra trava o evento e insere linhas novas. O worker trava um job e depois **um** ingresso. A F07 trava o evento e depois os ingressos dele. Como o worker nunca segura dois ingressos nem o evento, não há ciclo. As FKs não travam o evento nas atualizações de status, porque as colunas de chave não mudam.
- **Worker em paralelo / mais de uma instância.** `FOR UPDATE SKIP LOCKED` garante que cada job é pego por um processador só. `processed_at` só é gravado na mesma transação que aplica o resultado. Se essa transação falhar, as duas mudanças são desfeitas e o job volta para a fila.
- **Pool e pico.** Com 30 compras simultâneas e o pool Hikari padrão (10 conexões), as requisições esperam conexão ou lock por poucos milissegundos cada. Não é preciso mudar timeout.

## 10. Estratégia de testes

Testes de integração usam PostgreSQL real (perfil de gates da F01), nunca banco em memória. Testes de concorrência não usam `@Transactional` no teste: cada um cria eventos próprios e não depende de limpeza. Para que o worker de outros contextos Spring em cache não interfira, os testes do worker criam jobs com `dueAt` no futuro e chamam `processDueJobs(Instant)` explicitamente.

| Critério | Testes (em `src/test/java/br/com/catraca/sales/`) |
| -------- | ------------------------------------------------- |
| CA-F03-01 | `web.StorefrontPagesIT`: rascunho fora; publicado dentro com vagas = lotação − ocupadas; cancelado (status alterado no repositório) fora e com 404 na página; visitante sem login recebe 200 |
| CA-F03-02 | `PurchaseServiceIT.acceptedIsPendingAndOccupiesSeat` (ingresso `PENDING`, job com `dueAt` futuro, vagas −1); `web.StorefrontPurchaseIT.respondsWithoutWaitingGateway` (302 imediato, ingresso ainda pendente) |
| CA-F03-03 | `SimulatedPaymentGatewayTest` (cada final → resultado; 10 000 sorteios por faixa dentro de [2000, 4000] ms e [31000, 38000] ms; fator 0, 0,01 e 1; fator negativo recusado); `GatewayPropertiesTest` (`ApplicationContextRunner`: padrão 1, `GATEWAY_DELAY_SCALE=0.5` → 0,5); `PaymentWorkerIT.appliesOnlyWhenDue` (`processDueJobs(dueAt − 1 ms)` não aplica; `processDueJobs(dueAt)` aplica `CONFIRMED`/`DECLINED`); `SalesAcceptanceIT.gatewayFlows` (fator 0,01, worker real) |
| CA-F03-04 | `PurchaseValidatorTest` (15, 17, letras, espaços, vazio, nulo; e-mails inválidos); `PurchaseServiceIT.invalidCardCreatesNothing` (inclusive com evento esgotado, inexistente e cancelado → `InvalidRequest`, zero ingressos e jobs); `web.StorefrontPurchaseIT` (422 com a mensagem) |
| CA-F03-05 | `PaymentWorkerIT.declineFreesSeat` (`availableSeats` volta e uma compra nova é aceita) |
| CA-F03-06 | `web.StorefrontPagesIT.soldOutReplacesForm`; `web.StorefrontPurchaseIT.soldOutAttemptShowsMessage` (409 + `Ingressos esgotados`) |
| CA-F03-07 | `PurchaseConcurrencyIT`: 5 rodadas, cada uma num evento novo de lotação 5, com 30 threads liberadas juntas por `CountDownLatch` → exatamente 5 `Accepted` e 25 `SoldOut`, 5 ingressos no banco, códigos distintos; variante com canais misturados (`STOREFRONT` + `PARTNER_API`); thread amostradora que mede `occupiedSeats` durante a rodada (máximo ≤ 5); cenário com recusas (cartões `0001`/`0002` e uma thread chamando `processDueJobs` com instante futuro) → ocupadas ≤ 5 o tempo todo |
| CA-F03-08 | `TicketCodeGeneratorTest` (tamanho, alfabeto, sem `0 O 1 I`); `PurchaseServiceIT.codeCollisionRetries` (gerador com sequência forçada repete um código já gravado e o serviço tenta de novo); `SalesSchemaIT` (índice único em `code`); `web.MyTicketsIT` (rótulos exatos, só os próprios ingressos, inclui evento cancelado, não inclui compra da API com o mesmo e-mail) |
| CA-F03-09 | `PurchaseServiceIT.recordsCurrentPrice` (preço do evento muda entre duas compras; cada ingresso guarda o seu) |
| CA-F03-10 | `PaymentWorkerIT.onlyPendingIsUpdated` (ingressos `CANCELLED`, `REFUNDED`, `CONFIRMED` e `DECLINED` ficam intactos e o job é marcado processado); `PaymentWorkerIT.concurrentWorkersProcessEachJobOnce` (4 threads, 50 jobs); `PaymentWorkerIT.overdueJobsAfterRestart` (job vencido no passado é aplicado no próximo ciclo) |
| CX-02 | `web.StorefrontPurchaseIT.visitorRedirectedToLogin` (POST com CSRF válido e sem login → redirecionamento para o login, zero ingressos); `organizerGets403`; `SalesAcceptanceIT.signedUpParticipantBuys` (conta criada pelo serviço de cadastro da F01 compra e vê o ingresso) |
| CX-03 | `SalesAcceptanceIT.draftHiddenThenPublishedShowsCapacity` (pelo `EventService` da F02) |
| CX-04 | `SalesAcceptanceIT.capacityAndPriceRules` (pelo `EventService` da F02: reduzir abaixo das ocupadas falha, aumentar passa, preço novo só nas compras seguintes) |

`SalesAcceptanceIT` é o teste de aceitação da F03 nos gates (`@SpringBootTest` + MockMvc + `spring-security-test`, fator 0,01, worker real, polling com timeout). O `contrato.md` repete os critérios de fora, no ambiente subido por `./scripts/up.sh` com os atrasos reais.

## 11. Riscos e pontos de integração

- **Nomes da F01 assumidos** (seção 4): enums, repositórios, tipo do id do usuário, nomes de tabelas e colunas, forma de obter o `CurrentUser`. Conciliar com a spec da F01 antes de aprovar esta spec.
- **Regras de segurança da F01:** `GET /` e `GET /eventos/**` precisam ser públicos, o CSRF fica ligado nos formulários e o entry point manda visitante para a página de login. As rotas `POST /eventos/*/comprar` e `/meus-ingressos` podem estar como "autenticadas" na F01 ou públicas: em ambos os casos o visitante acaba no login, porque a F03 também lança `AccessDeniedException`.
- **Página provisória da F01 em `GET /`:** se existir, gera mapeamento ambíguo na subida. A F03 a remove (seção 7).
- **F02:** a edição de lotação e preço precisa usar `findByIdForUpdate`, e `SeatService` precisa contar `PENDING + CONFIRMED` e devolver 0 em evento cancelado (R05). Sem o lock na edição, R03 pode falhar sob concorrência.
- **F07:** o cancelamento precisa travar o evento com `findByIdForUpdate` e mudar os ingressos na mesma transação. Testes de "resposta tardia" usam `PaymentWorker.processDueJobs(Instant)`.
- **F04:** chamar `purchase` fora de transação própria e montar o comando com `null` para campos ausentes. O id `tkt_...` de um ingresso da vitrine sai de `data-ticket-id` ou do `?compra=` (CX-07).
- **Ganchos `data-*` são interface:** os contratos de F03, F04 (CX-06) e F07 (CX-13) dependem deles. Mudar um gancho exige atualizar esses contratos.
- **Contrato depende de interfaces da F01/F02 ainda em especificação:** assinatura de `scripts/login.sh`, rota e campos do cadastro, rotas e campos de criar/editar/publicar evento, nome do serviço de banco no compose. Tudo fica concentrado nos "Ajudantes" do contrato, para conciliar num lugar só.
- **Tempo nas verificações:** as faixas escolhidas (seção 5) dão folga de ≥ 0,8 s em cada limite verificado. Uma máquina muito lenta pode atrasar o ciclo do worker, mas não muda o `dueAt`.
- **Convenção de nomes dos testes:** o sufixo `IT` pressupõe que os gates da F01 rodam o `maven-failsafe-plugin` ou que o surefire inclui `**/*IT.java`. Se não for assim, os testes seguem o padrão de nomes da F01, mantendo os mesmos métodos (e o CT-F03-16 acompanha os nomes).
- **Colisão de código entre transações simultâneas:** probabilidade desprezível (seção 5). Se acontecer, uma compra falha com erro 500 sem gravar nada.

## 12. Questões em aberto

Dúvidas de comportamento do produto. Cada uma tem a proposta usada provisoriamente nesta spec e no contrato.

- **Q1. Evento esgotado na lista da vitrine.** O PRD diz que a vitrine lista os eventos à venda "com as vagas disponíveis", mas não diz se o esgotado continua listado. **Proposta:** continua, com `Vagas disponíveis: 0` e `Ingressos esgotados` no item.
- **Q2. Evento publicado com data já passada.** R02 exige só "publicado e não cancelado"; R01 só valida a data ao criar e editar. **Proposta:** seguir o PRD ao pé da letra: a F03 não filtra por data. O catálogo da F02 é a fonte única, inclusive para a API.
- **Q3. Visitante na página do evento.** **Proposta:** vê o mesmo formulário de compra. Ao enviar, é levado ao login (CX-02). Depois do login, segue o destino padrão da F01, sem voltar sozinho para o evento.
- **Q4. Organizador logado pode comprar?** O PRD só fala em participante. **Proposta:** não. A página do evento mostra os dados sem o formulário, com o aviso `Compras são feitas com uma conta de participante.`; `POST /eventos/{id}/comprar` e `GET /meus-ingressos` respondem 403 para organizador.
- **Q5. Formulário de compra da vitrine.** **Proposta:** só o campo "Número do cartão". O e-mail do ingresso é o da conta. O número precisa ter exatamente 16 dígitos, sem espaços nem hífens (a mesma regra da API). `4000 0000 0000 0001` é recusado com 422.
- **Q6. Conteúdo de Meus ingressos.** R09 pede evento, status e código. **Proposta:** mostrar também a data do evento e o valor pago (`R$ 100,00`), do mais recente para o mais antigo, incluindo ingressos de eventos cancelados. Não mostrar check-in.
- **Q7. Textos que o PRD não define.** **Proposta:** os da tabela da seção 8 marcados como "proposta": erro de cartão, erro genérico, evento não encontrado, aviso de compra recebida, vitrine vazia, Meus ingressos vazio, aviso para organizador, `Vagas disponíveis: N` e o botão `Comprar ingresso`.
