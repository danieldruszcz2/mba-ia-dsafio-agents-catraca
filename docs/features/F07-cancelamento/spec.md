# Spec F07: Cancelamento

| Campo     | Valor                                   |
| --------- | --------------------------------------- |
| Feature   | F07                                     |
| Wave      | W5                                      |
| PRD       | `docs/prd.md` (versão 1.1), seção 8.8   |
| Status    | aprovada                                |

## 1. Objetivo

A F07 permite ao organizador cancelar, pela página de gestão, um evento publicado. O cancelamento é irreversível e acontece numa única transação: o evento passa a cancelado e, no mesmo commit, os ingressos confirmados passam a estornados e os pendentes a cancelados (R11). A partir daí, vitrine, API de parceiros, check-in e painel reagem ao status pelas próprias regras, e as respostas tardias do gateway não mudam mais nenhum ingresso. Como última feature, a F07 também entrega o fluxo de aceitação integrado (`scripts/aceitacao/F07.sh`) e a verificação do critério de integração final (CI-01) contra a `main`.

## 2. Critérios cobertos

| Critério  | Resumo | Regras |
| --------- | ------ | ------ |
| CA-F07-01 | O organizador cancela um evento publicado pela página de gestão | R11 |
| CA-F07-02 | O cancelamento é irreversível | R11 |
| CA-F07-03 | Em até 10 s, confirmados passam a estornados e pendentes a cancelados | R11 |
| CA-F07-04 | Resposta do gateway que chega depois do cancelamento não muda nenhum ingresso | R08, R11 |
| CA-F07-05 | Evento cancelado tem zero vagas disponíveis e não vende mais | R05, R11 |
| CX-12     | (F02 → F07) Depois de cancelado, a página de gestão não permite editar nem publicar, e requisições diretas de edição e publicação são rejeitadas | R11 |
| CX-13     | (F03 → F07) Com um confirmado e um pendente (`0003`), cancelar tira o evento da vitrine; em até 10 s, estornado e cancelado; 45 s depois da compra lenta, continua cancelado; Meus ingressos mostra os rótulos novos | R02, R08, R11 |
| CX-14     | (F04 → F07) O evento some de `GET /api/partner/events`, a compra responde `404 event_not_available` e `GET /api/partner/tickets/{id}` mostra `refunded` e `cancelled` | R02, R11 |
| CX-15     | (F05 → F07) No check-in do evento cancelado, código de ingresso dele → `Evento cancelado`; código de outro evento → `Ingresso inválido para este evento` | R10, R11 |
| CX-16     | (F06 → F07) O painel mostra Confirmados 0, Pendentes 0, Check-ins 0, Vagas disponíveis 0, Receita `R$ 0,00` e Estornados igual aos confirmados de antes | R05, R11, R12 |
| CI-01     | Depois do último merge, o fluxo de aceitação completo (`scripts/aceitacao.sh`, vitrine e API juntas) passa contra a `main` a partir de um clone limpo, no modo padrão do gateway | R01–R13 |

## 3. Provides (o que esta feature entrega para as outras)

Convenções desta seção:

- Pacotes: `br.com.catraca.cancellation` (serviço, consultas, resultado, exceção) e `br.com.catraca.cancellation.web` (seção da página de gestão e controller). Templates em `src/main/resources/templates/cancellation/`.
- Tipos da F01: `Event`, `EventStatus`, `Ticket`, `TicketStatus` (`br.com.catraca.domain`), `CurrentUser` (`br.com.catraca.identity`, principal do Spring Security, com `id()` `Long`) e `DateTimes` (`br.com.catraca.shared`). Tipos da F02: `OrganizerEvents`, `OrganizerEventNotFoundException`, `EventCancelledException` (`br.com.catraca.events`), `ManagementSection` e `ManagementContext` (`br.com.catraca.events.web`).
- A F07 é a última wave: nenhuma feature consome estes itens. Eles são a interface usada pelos testes, pelo contrato e pelo agregador `scripts/aceitacao.sh` da F01.

### F07.P1 (a): `cancellation.CancellationService`

```java
package br.com.catraca.cancellation;

@Service
public class CancellationService {

    /**
     * Cancela o evento numa única transação, nesta ordem:
     * 1) organizerEvents.requireOwnedForUpdate(organizerId, eventId): lock e dono, primeira carga do evento
     *    → OrganizerEventNotFoundException (F02, 404) se não existir ou for de outro organizador;
     * 2) status lido sob o lock: DRAFT → EventNotPublishedException (409);
     *    CANCELLED → EventCancelledException (F02, 409);
     * 3) event.cancel(clock.instant()) (F01: PUBLISHED → CANCELLED, cancelledAt); flush;
     * 4) ingressos do evento, em UPDATE condicional em lote: PENDING → CANCELLED e depois CONFIRMED → REFUNDED.
     * Nos casos de erro, nada é gravado.
     */
    @Transactional
    public CancellationResult cancel(Long organizerId, String eventId);
}

/** Resultado de um cancelamento bem-sucedido. */
public record CancellationResult(String eventId, Instant cancelledAt, int refundedTickets, int cancelledTickets) {}

/** Tentativa de cancelar um evento em rascunho. */
public class EventNotPublishedException extends RuntimeException {
    public EventNotPublishedException(String eventId);
    public String eventId();
}
```

Consultas do pacote (AGENTS.md, regra 9), sem métodos novos no repositório da F01:

```java
package br.com.catraca.cancellation;

interface CancellationTicketQueries extends Repository<Ticket, String> {

    /** Troca o status dos ingressos do evento que estão em `from`. Devolve quantas linhas mudaram. */
    @Modifying
    @Query("update Ticket t set t.status = :to where t.eventId = :eventId and t.status = :from")
    int updateStatus(@Param("eventId") String eventId, @Param("from") TicketStatus from, @Param("to") TicketStatus to);

    default int cancelPending(String eventId)   { return updateStatus(eventId, TicketStatus.PENDING, TicketStatus.CANCELLED); }
    default int refundConfirmed(String eventId) { return updateStatus(eventId, TicketStatus.CONFIRMED, TicketStatus.REFUNDED); }
}
```

**Comportamento de `cancel`:**

1. **Lock e dono.** `organizerEvents.requireOwnedForUpdate(organizerId, eventId)` (F02, `Propagation.MANDATORY`, roda na transação de `cancel`). É a primeira carga do evento na transação (`EventRepository.findByIdForUpdate`, `SELECT … FOR UPDATE`). Nem o controller nem o serviço leem o evento antes disso (cache de primeiro nível do Hibernate, F02 seção 9).
2. **Status.** `PUBLISHED` segue. `DRAFT` lança `EventNotPublishedException(eventId)`. `CANCELLED` lança `new EventCancelledException(eventId)`, a mesma exceção que a F02 usa na edição e na publicação, tratada pelo `EventErrorAdvice` global da F02 (409, view `events/cancelado`).
3. **Evento.** `event.cancel(clock.instant())`, o método de domínio da F01 (`PUBLISHED → CANCELLED`, grava `cancelledAt`; o status já foi conferido no passo 2, então a `IllegalStateException` dele não acontece). `publishedAt` e os demais campos não mudam (`@DynamicUpdate`: o `UPDATE events` leva só `status` e `cancelled_at`). Em seguida, `entityManager.flush()`: o `UPDATE events` vai ao banco antes dos `UPDATE tickets`. Depois disso o evento não é alterado de novo na transação: o trigger `events_cancelled_frozen` da F01 recusaria.
4. **Ingressos, em `UPDATE` condicional em lote e nesta ordem:** primeiro `cancelPending(eventId)` (`PENDING → CANCELLED`), depois `refundConfirmed(eventId)` (`CONFIRMED → REFUNDED`). A ordem fecha uma corrida com o worker do gateway (seção 9). Ingressos `DECLINED`, `CANCELLED` ou `REFUNDED` não mudam. Nenhuma outra coluna muda: `checked_in_at`, `price_cents`, `channel`, `participant_id` e `buyer_email` ficam como estavam (decisão D2; o trigger da F01 aceita `CONFIRMED → REFUNDED` com `checked_in_at` preenchido e o mantém). Os `@Modifying` não usam `clearAutomatically`: nenhum ingresso foi carregado na transação, e o evento continua gerenciado.
   Os métodos de domínio `Ticket.cancel()` e `Ticket.refund()` **não** são usados aqui: carregar os ingressos e mudar um por um perde a corrida com o worker. Um ingresso lido como `PENDING` e confirmado pelo worker logo depois iria para `CONFIRMED → CANCELLED` no flush, o trigger `tickets_status_transition` recusaria (SQLSTATE `23514`), e o cancelamento inteiro voltaria com erro 500. A F01 (seção 9) prescreve `UPDATE` condicional para atualizações que podem perder corrida, como o worker da F03 já faz.
5. **Log e retorno.** `INFO Evento cancelado: <eventId> (organizador <organizerId>): <n> estornados, <m> cancelados` e `CancellationResult(eventId, cancelledAt, n, m)`.

Evento e ingressos vão no mesmo commit, junto com a liberação do lock.

**Invariantes** (outras features dependem delas; quebrar qualquer uma é defeito da F07):

- **I1. Uma transação só.** Evento `PUBLISHED → CANCELLED`, ingressos `PENDING → CANCELLED` e `CONFIRMED → REFUNDED` acontecem na mesma transação, sob o lock do evento, e vão juntos no mesmo commit. Nenhuma parte vai para uma transação posterior, um job, um evento assíncrono ou um `@TransactionalEventListener`. O check-in da F05, que não trava o evento, só é seguro por isso (seção 9).
- **I2. `checked_in_at` intocado.** O cancelamento nunca limpa nem preenche `checked_in_at`: os dois `UPDATE` só gravam `status`. Quem já entrou continua com o registro (D2), e o trigger `tickets_checkin_once` da F01 recusaria limpar.
- **I3. Só `UPDATE` condicional nos ingressos.** Cada ingresso muda só se ainda estiver no status de origem (`WHERE status = :from`), no mesmo padrão do worker da F03 e do check-in da F05. Nenhum ingresso é carregado como entidade na transação do cancelamento.

**Garantias:**

- **Atomicidade.** Nenhum leitor vê o evento cancelado com ingresso ainda `PENDING` ou `CONFIRMED`, nem um ingresso estornado num evento publicado.
- **Efeito imediato.** Quando `cancel` retorna, os ingressos já mudaram. O limite de 10 s de R11 sobra.
- **Depois do commit**, sem código da F07 em outras features: o catálogo da F02 deixa o evento fora da vitrine e da API e a compra responde "indisponível" (R02); `SeatService.availableSeats` devolve 0 (R05); o painel da F06 conta zero confirmados, zero pendentes e os estornados (R12); o check-in da F05 responde `Evento cancelado` (R10); edição e publicação dão 409 (F02); o worker da F03 não muda mais nenhum ingresso do evento (R08, R11).
- **Jobs de pagamento.** A F07 não toca em `payment_jobs`. Os jobs pendentes continuam na fila. Quando vencem, o worker aplica `UPDATE … WHERE status = 'PENDING'`, que não casa mais com nenhuma linha, marca o job como processado e registra `Resposta do gateway ignorada`. O trigger de transição da F01 (`tickets_status_transition`: nada sai de `CANCELLED` nem de `REFUNDED`) é a segunda barreira.
- **Irreversibilidade no banco.** Depois do commit, o trigger `events_cancelled_frozen` da F01 recusa qualquer `UPDATE` no evento (SQLSTATE `23514`), inclusive voltar a `PUBLISHED`. A F02 já recusa antes, com `409`, editar e publicar evento cancelado.

### F07.P1 (b): seção de cancelamento na página de gestão

```java
package br.com.catraca.cancellation.web;

@Component
class CancellationSection implements ManagementSection {

    /** Atributo de flash posto pelo POST de cancelamento (prefixo da key, F02 regra 3). */
    static final String FLASH_MESSAGE = "cancelamentoMessage";

    @Override public String key()      { return "cancelamento"; }
    @Override public int order()       { return 900; }
    @Override public String template() { return "cancellation/secao"; }

    /** Aparece em PUBLISHED e CANCELLED; nunca em DRAFT. */
    @Override public boolean appliesTo(ManagementContext context);   // event.getStatus() != EventStatus.DRAFT

    /**
     * Dados prontos (open-in-view=false):
     *   eventId     String
     *   cancelled   boolean   status == CANCELLED
     *   cancelledAt String    DateTimes.format(event.getCancelledAt()) (F01: "dd/MM/yyyy HH:mm" em
     *                         America/Sao_Paulo); null se não cancelado
     *   message     String    context.attributes().get(FLASH_MESSAGE); pode ser null
     */
    @Override public Map<String, Object> model(ManagementContext context);
}
```

Template `templates/cancellation/secao.html` (a F02 o envolve em `<section class="secao-gestao" id="secao-cancelamento">`). O texto de cada elemento com id fica direto no elemento, sem tags internas:

```html
<div th:fragment="secao">
  <h2>Cancelamento</h2>
  <p id="cancelamento-mensagem" th:if="${secao.message}" th:text="${secao.message}">Evento cancelado.</p>
  <th:block th:unless="${secao.cancelled}">
    <p id="cancelamento-aviso">O cancelamento é irreversível: o evento sai da vitrine e da API de parceiros, para de vender e não pode mais ser editado nem publicado. Ingressos confirmados passam a estornados e pendentes, a cancelados.</p>
    <form id="acao-cancelar" method="post"
          th:action="@{/organizador/eventos/{id}/cancelar(id=${secao.eventId})}">
      <button type="submit">Cancelar evento</button>
    </form>
  </th:block>
  <p id="cancelamento-data" th:if="${secao.cancelled}"
     th:text="|Evento cancelado em ${secao.cancelledAt}|">Evento cancelado em 30/12/2026 14:05</p>
</div>
```

| Status do evento | O que a seção mostra |
| ---------------- | -------------------- |
| `DRAFT`          | Nada: `appliesTo` é falso e não existe `id="secao-cancelamento"` na página |
| `PUBLISHED`      | Título, aviso de irreversibilidade (`cancelamento-aviso`) e o formulário `acao-cancelar`, com `action="/organizador/eventos/{id}/cancelar"`, o `_csrf` injetado pelo `th:action` e o botão `Cancelar evento` |
| `CANCELLED`      | Título e `Evento cancelado em dd/MM/yyyy HH:mm` (`cancelamento-data`); sem aviso e sem formulário |

Logo depois do cancelamento (PRG), a seção mostra também `<p id="cancelamento-mensagem">Evento cancelado.</p>`, uma vez só (flash).

### F07.P1 (c): rota `POST /organizador/eventos/{id}/cancelar`

```java
package br.com.catraca.cancellation.web;

@Controller
class CancellationController {

    /** Sucesso: flash "Evento cancelado." e redirect:/organizador/eventos/{id}. Não carrega o evento antes do serviço. */
    @PostMapping("/organizador/eventos/{id}/cancelar")
    String cancel(@PathVariable String id, @AuthenticationPrincipal CurrentUser user, RedirectAttributes flash);

    /** Rascunho: 409, view "cancellation/nao-publicado". Põe no model o CurrentUser com o nome
     *  CurrentUserAdvice.MODEL_ATTRIBUTE ("currentUser", F01): views de @ExceptionHandler não passam
     *  pelos @ModelAttribute do advice, e a F02 faz o mesmo no EventErrorAdvice. */
    @ExceptionHandler(EventNotPublishedException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    String notPublished(EventNotPublishedException ex, @AuthenticationPrincipal CurrentUser user, Model model);
}
```

| Situação | Status | Resposta |
| -------- | ------ | -------- |
| Dono, evento `PUBLISHED` | `302` | `Location: /organizador/eventos/{id}`; flash `cancelamentoMessage` = `Evento cancelado.` |
| Dono, evento `DRAFT` | `409` | View `cancellation/nao-publicado`: `<p id="cancelamento-erro">Só eventos publicados podem ser cancelados.</p>` e link para a página de gestão |
| Dono, evento `CANCELLED` | `409` | View `events/cancelado` da F02: `Evento cancelado não pode ser editado nem publicado.` |
| Evento de outro organizador ou inexistente | `404` | View `events/nao-encontrado` da F02: `Evento não encontrado.`, sem nenhum dado do evento |
| Visitante | `302` | Para `/entrar` (cadeia da F01) |
| Participante | `403` | Página "Acesso negado" (F01) |
| Sem token CSRF | `403` | Spring Security (F01) |
| `GET` na rota | `405` | A rota só aceita POST; nada muda |

A ordem das verificações é a do serviço: 404 → 409. As duas views de erro usam o `layout.html` da F01.

### F07.P1 (d): fluxo integrado `scripts/aceitacao/F07.sh` (CI-01)

Script de aceitação da F07, chamado pelo agregador `scripts/aceitacao.sh` da F01 junto com os das outras features e pelos itens CT-F07-12 e CT-F07-13 do contrato.

- Bash, fim de linha LF, bit de execução commitado (`git add --chmod=+x`), roda em Linux e macOS: sem `date -d`, `sed -i`, `grep -P` nem `\n` em substituição do `sed`; data futura calculada com fallback GNU/BSD; espera por polling com `$SECONDS` e `sleep 0.5`.
- Roda do host contra o ambiente já subido por `./scripts/up.sh` **no modo padrão** (atrasos reais do gateway). Endereço: `BASE_URL`, ou `http://localhost:${APP_PORT:-8080}`, como os scripts da F01. Chave de parceiro `catraca-parceiro-demo`.
- Usa só `scripts/login.sh`, `scripts/csrf.sh`, `scripts/post.sh`, `curl`, `xargs -P` e `docker compose exec -T db psql -U catraca -d catraca`. Não usa `jq`: confere o JSON da API pelo `psql` com `jsonb` (como o contrato da F04) ou com `sed` em objetos planos de chave única; a ordem das chaves não importa.
- Cria os próprios eventos, com sufixo único por execução, e um participante novo pelo cadastro: pode rodar várias vezes sem derrubar o ambiente.
- Segue a interface de aceitação da F01 (`ok <ID> <título>` ou `FALHA <ID>: <detalhe>`), com uma linha por passo do fluxo do CI-01: `ok F07-E2E-NN <título>` ou `FALHA F07-E2E-NN: <detalhe>`, com `NN` de `01` a `10`, na ordem. O detalhe da falha diz qual verificação falhou e o valor obtido. No fim, `F07: <n> ok, <m> falhas`, como o `F01.sh`.
- Pré-condição, como no `F01.sh`: se `GET /actuator/health` não responder `"status":"UP"`, imprime `FALHA F07-E2E-01: ambiente fora do ar (rode ./scripts/up.sh)` e sai com 1.
- Um passo que falha não interrompe os seguintes. O código de saída é 0 só se os 10 passos derem `ok`.
- Faz login a cada execução (`login.sh` recria o cookie jar): o `F01.sh`, que o agregador roda antes, derruba e sobe o ambiente, o que encerra as sessões.
- Duração alvo: até 3 min (as esperas de 45 s dos passos 4 e 8 dominam).

Os passos e as verificações de cada um estão na seção 10.

## 4. Consumes (o que esta feature usa das outras)

Conforme o PRD 1.1 (seção 8.8), a F07 consome F02.P1, F02.P4, F02.P5, F03.P1, F03.P2, F04.P1, F05.P1 e F06.P1, e usa como infraestrutura F01.P1 e F01.P4. Usa também a base da F01 que todas as features usam (entidades, `CurrentUser`, layout, `Clock`, `testsupport`).

| Item | De | Nome de referência | Como a F07 usa |
| ---- | -- | ------------------ | -------------- |
| F01.P1 (infraestrutura) | F01 | `scripts/up.sh`, `scripts/down.sh`, `scripts/gates.sh`, `compose.yaml` (serviços `app` e `db`, usuário e banco `catraca`) | Subida no modo padrão, gates com PostgreSQL real, `psql` no contrato e no `F07.sh`, derrubar e subir de novo no CT-F07-14 |
| F01.P1 (infraestrutura) | F01 | `scripts/login.sh <email> <senha> <cookiejar>`, `scripts/csrf.sh <cookiejar>`, `scripts/post.sh <cookiejar> <caminho> [campo=valor...]` (imprime `HTTP <código>`, `Location: <url>` e o corpo; URL de `BASE_URL` ou `http://localhost:${APP_PORT:-8080}`) | Sessão, CSRF e POST no contrato e no `F07.sh` |
| F01.P1 (infraestrutura) | F01 | Agregador `scripts/aceitacao.sh [F0X ...]`: sem argumento (o modo do CI-01), roda em ordem crescente de nome todos os `scripts/aceitacao/F0*.sh` executáveis; imprime `== F0X ==` antes de cada um, para no primeiro código ≠ 0 e sai com ele; se todos passarem, imprime `aceitação: N scripts ok` e sai com 0 | Executa o `F07.sh` junto com os scripts das outras features (CI-01) |
| F01.P2 | F01 | `domain.Event` (`cancel(Instant)`: `PUBLISHED → CANCELLED` com `cancelledAt`; `getStatus()`, `getCancelledAt()`), `domain.Ticket`, `domain.EventStatus`, `domain.TicketStatus` (`label()`, `apiValue()`); `EventRepository.findByIdForUpdate(id)` → `Optional<Event>` (pela F02); `@DynamicUpdate` nas entidades | Cancelamento do evento pelo método de domínio; atualização em lote dos ingressos (sem `Ticket.cancel()`/`refund()`, passo 4); entidades sem associações JPA (`Ticket.eventId` `String`) |
| F01.P2 | F01 | Triggers de guarda (`BEFORE UPDATE`, SQLSTATE `23514`): `events_cancelled_frozen` (evento `CANCELLED` recusa qualquer UPDATE), `events_status_transition` (só `PUBLISHED → CANCELLED`; `DRAFT → CANCELLED` recusado), `tickets_status_transition` (aceita `PENDING → CANCELLED` e `CONFIRMED → REFUNDED`; nada sai de `DECLINED`, `CANCELLED` e `REFUNDED`), `tickets_checkin_once`, `tickets_price_immutable`; `CONFIRMED → REFUNDED` com `checked_in_at` preenchido aceito e mantido. O `tickets_guard` só compara `OLD` e `NEW` do próprio ingresso: não lê nem trava o evento | Segunda barreira da irreversibilidade (CA-F07-02) e da resposta tardia (CA-F07-04); verificados em `CancellationGuardsIntegrationTest` |
| F01.P3 | F01 | `identity.CurrentUser`; `identity.web.CurrentUserAdvice.MODEL_ATTRIBUTE` (`currentUser`); `SecurityFilterChain` web | `@AuthenticationPrincipal CurrentUser user` no controller; `currentUser` na view de erro do `@ExceptionHandler`; `/organizador/**` só `ORGANIZER`, CSRF ligado, visitante → `/entrar`, participante → `403` (a F07 não cria regra de segurança) |
| F01.P4 (infraestrutura) | F01 | `identity.SeedRunner`: `organizador.a@catraca.test`, `organizador.b@catraca.test`, `participante@catraca.test`, senha `catraca123`; log `Seed concluída: 3 contas (criadas: N, já existentes: M)` | Contas do contrato e do `F07.sh`; evidência da seed no CT-F07-14 |
| F01.P5 | F01 | `templates/layout.html` (lê só `currentUser`) | Layout da view `cancellation/nao-publicado` |
| F01.P6 | F01 | bean `Clock`; `shared.DateTimes.format(Instant)` (`dd/MM/yyyy HH:mm` em `America/Sao_Paulo`) | `cancelledAt` e o texto `Evento cancelado em <data e hora>`. Nos testes, `AdjustableClock` |
| `testsupport` (AGENTS.md, regra 11) | F01 | `IntegrationTestBase` (`mvc`, `jdbc`, `testUsers`, `fixtures`, `clock`, `newBrowser()`; banco limpo e relógio reiniciado antes de cada teste; testes não transacionais), `TestUsers` (`organizerA()`, `organizerB()`, `participant()`, `newOrganizer()`, `as(user)`), `AdjustableClock` (`setInstant`, `advance`, `useSystemTime`), `DomainFixtures` (`publishedEvent`, `draftEvent`, `event(…, status, …)`, `cancel(eventId)`, `ticket(…)` em qualquer status e canal, com ou sem check-in, `checkIn`, `refund`, `paymentJob`), `BrowserSession` | Base de todos os testes de integração da F07, sem editar o pacote |
| F02.P1 | F02 | `events.EventService` (`create`, `publish`, `update` com `EventData`); `EventCancelledException(String eventId)`; rotas `POST /organizador/eventos`, `…/{id}/editar`, `…/{id}/publicar` | Fixtures dos testes; exceção do "já cancelado"; bloqueio de edição e publicação depois do cancelamento (CX-12) |
| F02.P2 | F02 | `events.EventCatalog.listOnSale()`, `findOnSale(id)` | Nos testes: o evento cancelado sai do catálogo |
| F02.P3 | F02 | `events.SeatService.availableSeats(Event)` | Nos testes: zero vagas em evento cancelado (CA-F07-05) |
| F02.P4 | F02 | `events.web.ManagementSection`, `ManagementContext`, `GET /organizador/eventos/{id}`; `EventErrorAdvice` (404 `events/nao-encontrado`, 409 `events/cancelado`); ids `evento-status`, `evento-vagas-disponiveis`, `acao-editar`, `acao-publicar` | Seção `cancelamento` (ordem 900) sem editar arquivos da F02; respostas 404 e 409 iguais às da F02 |
| F02.P5 | F02 | `events.OrganizerEvents.requireOwnedForUpdate(Long, String)`, `OrganizerEventNotFoundException` | Lock e dono como primeira carga do evento no cancelamento |
| F03.P1 | F03 | `sales.PurchaseService.purchase(PurchaseCommand)`, `PurchaseCommand.storefront/partner`, `PurchaseResult` | Nos testes: ingressos pelos dois canais; compra concorrente com o cancelamento termina em `EventNotAvailable` |
| F03.P2 | F03 | `sales.PaymentWorker.processDueJobs(Instant)`; processamento de um job por transação com `UPDATE … WHERE status = 'PENDING'`; logs `Resposta do gateway aplicada/ignorada`; gateway simulado (`0001`–`0004`) | Resposta tardia determinística nos gates; análise de deadlock (seção 9); evidência no contrato |
| F03.P3 / F03.P4 | F03 | `GET /`, `GET /eventos/{id}`, `POST /eventos/{id}/comprar` (campo `cardNumber`), `GET /meus-ingressos`, `/cadastro`; ganchos `data-event-id`, `data-ticket-id`, `data-col`, `data-role`; rótulos `estornado`, `cancelado` | Vitrine e Meus ingressos no contrato, no `F07.sh` e nos testes de fluxo (CX-13) |
| F04.P1 | F04 | `X-Api-Key: catraca-parceiro-demo`; `GET /api/partner/events`; `POST /api/partner/events/{id}/purchases` (`202 {"ticketId","code","status":"pending"}`, `422 invalid_request`, `404 event_not_available`, `409 sold_out`); `GET /api/partner/tickets/{id}` (`status` por `TicketStatus.apiValue()`, `checkedIn`). Garantias da F04 para a F07: depois do cancelamento, o evento some da listagem, a compra responde `404 {"error":"event_not_available"}` e o ingresso mostra `refunded`/`cancelled`, tudo a partir do estado gravado, sem regra própria de cancelamento | Compras pela API no cenário e verificação de CX-14 |
| F05.P1 | F05 | Seção `secao-checkin` (key `checkin`, ordem 200) em todos os status do evento, com `<form id="checkin-form" method="post" action="/organizador/eventos/{id}/checkin">` e `<input name="code">`; resposta `302` para `/organizador/eventos/{id}` (PRG) e mensagem de R10 em `<p id="checkin-mensagem">` na carga seguinte (flash). Código normalizado (`strip` + maiúsculas). Check-in **sem lock do evento**: `UPDATE tickets SET checked_in_at = ? WHERE id = ? AND status = 'CONFIRMED' AND checked_in_at IS NULL`, com reavaliação quando afeta 0 linha. `checkin.CheckinService.checkin(Long organizerId, String eventId, String code)` → `CheckinOutcome` | Check-in antes do cancelamento (para CX-16) e verificação de CX-15; invariantes I1 e I2 e análise de concorrência da seção 9; o serviço só nos testes de concorrência |
| F06.P1 | F06 | Ids `painel-confirmados`, `painel-pendentes`, `painel-checkins`, `painel-vagas-disponiveis`, `painel-receita`, `painel-estornados` na página de gestão | Verificação de CX-16 e do painel no `F07.sh` |

## 5. Decisões técnicas

### 5.1 Decisões de produto

Pontos que o PRD deixa em aberto, decididos pelo caminho mais simples coerente com ele.

| ID | Decisão | Alternativas consideradas | Motivo |
| -- | ------- | ------------------------- | ------ |
| D1 | Cancelar é um único POST, pelo botão `Cancelar evento`. Não há página nem passo de confirmação; o aviso de irreversibilidade fica ao lado do botão | Página de confirmação; caixa "confirmo"; `confirm()` em JavaScript | O PRD não pede confirmação. Um POST com CSRF já evita cancelamento por link, e o aviso explica a consequência. Mantém a rota testável por curl |
| D2 | O estorno mantém `checked_in_at`. Um ingresso que já entrou fica `refunded` com `checkedIn: true` na API; no painel, deixa de contar em Check-ins, porque Check-ins conta só confirmados (R12) | Limpar `checked_in_at` no estorno | Check-in não é status (PRD 3) e é histórico. Apagar perderia informação sem regra que peça isso |
| D3 | Só `PENDING` e `CONFIRMED` mudam. `DECLINED` continua recusado, e jobs de pagamento pendentes continuam na fila e são processados sem efeito | Apagar ou marcar os jobs; mudar recusados | R11 fala só de confirmados e pendentes. Não tocar em `payment_jobs` mantém a tabela com uma dona só (F03), e o worker já é seguro (seção 9) |
| D4 | Rascunho não pode ser cancelado: `409` com `Só eventos publicados podem ser cancelados.`, e a seção não aparece em `DRAFT`. Cancelar de novo um evento cancelado dá `409` com a mensagem da F02 | Cancelar rascunho como "excluir"; segundo cancelamento sem efeito | R11 fala de "evento publicado", e o trigger da F01 só aceita `PUBLISHED → CANCELLED`. O segundo POST encontra um estado que não aceita mais operação nenhuma, a mesma regra da edição e da publicação |
| D5 | Evento cuja data de início já passou continua cancelável | Bloquear como a edição (F02, D1) | R11 não restringe por data. O congelamento da F02 vale para a edição, e o cancelamento não passa por `EventService.update` (F02, seção 11, item 9) |
| D6 | Textos que o PRD não define: título `Cancelamento`; aviso da seção 3; botão `Cancelar evento`; flash `Evento cancelado.`; `Evento cancelado em <data e hora>`, com a data por `shared.DateTimes.format` (`dd/MM/yyyy HH:mm`, fuso `America/Sao_Paulo`, o formato de todas as datas da interface); `Só eventos publicados podem ser cancelados.` | | Mensagens exatas, sem aspas nem apóstrofos, encontradas por `grep -F`. Ids próprios separam esses textos da mensagem de check-in `Evento cancelado` (R10) |
| D7 | Sem motivo do cancelamento e sem aviso aos compradores | Campo de motivo; notificação | E-mail e notificações estão fora de escopo (PRD 15). Meus ingressos e a API já mostram os rótulos novos |

### 5.2 Decisões de implementação

| Decisão | Alternativas consideradas | Motivo |
| ------- | ------------------------- | ------ |
| Lock e dono por `OrganizerEvents.requireOwnedForUpdate`, como primeira carga do evento | Consulta própria com lock; `requireOwned` sem lock e depois `findByIdForUpdate` | É o lock que o PRD (seção 7) exige em toda mudança de status do evento, o mesmo de compra, edição e publicação. Ler sem lock antes deixaria a instância antiga no cache do Hibernate |
| Tudo numa transação síncrona: evento e ingressos no mesmo commit | Job assíncrono que muda os ingressos depois | Atomicidade sem estado intermediário, efeito imediato (bem dentro dos 10 s de R11) e nenhum processo novo. É também o que o check-in da F05, que não trava o evento, exige (invariante I1, seção 9) |
| Evento pelo método de domínio `Event.cancel(Instant)` da F01 | `UPDATE` em JPQL no evento | O evento já está carregado e travado; o método repete a regra do trigger (`PUBLISHED → CANCELLED`) e grava `cancelledAt` junto, o que a `CHECK` `events_cancelled_at_check` exige |
| Ingressos por `UPDATE` condicional em lote, em JPQL (`update Ticket … where eventId = … and status = …`), um por status | Carregar os ingressos e chamar `Ticket.cancel()`/`refund()` em cada um | O worker da F03 e o check-in da F05 não travam o evento e podem mudar um ingresso durante o cancelamento. Entidade por entidade, um pendente confirmado no meio iria a `CONFIRMED → CANCELLED` e o trigger derrubaria a transação (passo 4). O `UPDATE` condicional reavalia o `WHERE` na versão nova da linha quando espera um lock (seção 9), como a F01 prescreve. Dois comandos por cancelamento e nenhum ingresso no contexto de persistência |
| Ordem: `PENDING → CANCELLED` antes de `CONFIRMED → REFUNDED` | Estornar primeiro; um só `UPDATE` com `CASE` | Na ordem inversa, um ingresso confirmado pelo worker entre os dois comandos escaparia dos dois e ficaria `CONFIRMED` num evento cancelado (seção 9). Dois comandos dão as contagens separadas sem depender da semântica de `CASE` na reavaliação |
| `flush()` do evento antes dos `UPDATE` em lote | Deixar a ordem por conta do Hibernate | O `UPDATE` em JPQL não força o flush do evento (outra tabela). O flush explícito grava o evento antes dos ingressos. A atomicidade não muda, mas a sequência fica previsível para os triggers e para os testes |
| Rascunho → exceção própria (`EventNotPublishedException`) com `@ExceptionHandler` no controller da F07 | Reaproveitar `EventCancelledException`; `422` | É conflito de estado com mensagem própria. O handler fica no pacote da F07, sem editar o advice da F02 |
| Já cancelado → `EventCancelledException` da F02 | Exceção própria com outra página | Mesma resposta da edição e da publicação (409, mesma view e mensagem), sem código repetido |
| Sucesso por PRG (`redirect:` + flash `cancelamentoMessage`) | Renderizar a página direto com `ManagementPage.render` | Recarregar a página não reenvia o cancelamento. Padrão já usado pela F02 e pela F05 |
| Seção pelo `ManagementSection` (key `cancelamento`, ordem 900, `appliesTo` falso em `DRAFT`) | Editar `gestao.html` da F02 | Isolamento entre features (AGENTS.md, regra 9). Ordem 900 põe a ação destrutiva por último, depois do painel (100) e do check-in (200) |
| Nenhuma migration (faixa `V700`–`V799` fica livre) | Índice novo | O esquema é da F01. O índice recomendado `tickets(event_id, status)` (F03, seção 6) atende os dois `UPDATE` |
| Testes cross-feature nos gates pelas interfaces HTTP de F03, F04, F05 e F06 (MockMvc); nos testes de concorrência, os serviços públicos `PurchaseService`, `PaymentWorker.processDueJobs` e `CheckinService.checkin` | Chamar os serviços internos em todos os testes | Prova o que o usuário e o parceiro veem e não acopla a F07 ao código interno das outras. A concorrência precisa de threads controladas, o que pede a chamada direta aos serviços que as outras features expõem |
| Critérios com tempos reais (10 s, 45 s, modo padrão) no `scripts/aceitacao/F07.sh`; lógica, concorrência e resposta tardia nos gates com `AdjustableClock` e `processDueJobs(Instant)` | Provar os tempos nos gates com fator de atraso reduzido | AGENTS.md, regra 11. Gates rápidos e determinísticos; tempos reais só com o produto no ar |
| `F07.sh` imprime uma linha por passo do fluxo (10 linhas) | Uma linha por critério | O passo é a unidade do fluxo integrado. O detalhe da falha aponta o critério; o mapeamento passo → critérios está na seção 10 |
| CI-01 verificado em dois momentos: na avaliação da PR, contra o commit avaliado (a branch contém a `main`); depois do merge, de novo contra a `main`, numa avaliação nova | Só depois do merge; só na PR | O CI-01 exige a `main` depois do último merge, mas a PR só entra com o fluxo já provado. O merge commit (sem squash, AGENTS.md regra 8) mantém o commit avaliado como ancestral da `main`, e o contrato confere isso |
| Testes em classes `*Test` (`*IntegrationTest`, `*ConcurrencyTest`) | `*IT` com Failsafe | Convenção do AGENTS.md; mesmo padrão de F02 e F03 |

## 6. Modelo de dados

A F07 não cria migration nem tabela. Usa o esquema completo da F01 (PRD, seção 7).

| Tabela | Acesso da F07 | Colunas |
| ------ | ------------- | ------- |
| `events` | lê com lock, altera | `SELECT … FOR UPDATE` (via F02); `UPDATE` de `status = 'CANCELLED'` e `cancelled_at`. Nunca altera `published_at`, `capacity`, `price_cents` nem os demais campos |
| `tickets` | altera em lote | `UPDATE tickets SET status = 'CANCELLED' WHERE event_id = ? AND status = 'PENDING'` e depois `UPDATE tickets SET status = 'REFUNDED' WHERE event_id = ? AND status = 'CONFIRMED'`. Nenhuma outra coluna |
| `payment_jobs` | não acessa | É da F03 (decisão D3) |
| `users` | não acessa | O organizador vem do `CurrentUser` |

**Guardas da F01 de que a F07 depende** (verificadas em `CancellationGuardsIntegrationTest`; se faltar alguma, é defeito da F01 a reportar, não a corrigir na F07):

| Guarda (F01, seção 6) | Uso na F07 |
| --------------------- | ---------- |
| `events_status_transition`: evento só vai a `CANCELLED` a partir de `PUBLISHED`; `DRAFT → CANCELLED` recusado | O serviço recusa rascunho antes (409); o trigger é a segunda barreira |
| `events_cancelled_frozen`: evento `CANCELLED` recusa **qualquer** UPDATE, mesmo sem mudança | Irreversibilidade no banco (CA-F07-02). O evento é atualizado uma vez só na transação (passo 3) |
| `events_cancelled_at_check` (`CHECK`): `cancelled_at` preenchido se e só se `CANCELLED` | `Event.cancel(Instant)` grava os dois juntos |
| `tickets_status_transition`: `PENDING → CANCELLED` e `CONFIRMED → REFUNDED` aceitos; nada sai de `CANCELLED`, `REFUNDED` ou `DECLINED` | Os dois `UPDATE` do cancelamento; resposta tardia do gateway nunca muda o ingresso, mesmo sem o `WHERE` do worker (CA-F07-04) |
| `tickets_checkin_once` e `tickets_checked_in_status_check`: `CONFIRMED → REFUNDED` com `checked_in_at` preenchido aceito e mantido; alterar `checked_in_at` preenchido recusado | Estorno de quem já entrou (D2, invariante I2) |
| `tickets_price_immutable` | O estorno não mexe no valor pago |
| O `tickets_guard` só compara `OLD` e `NEW` do ingresso, sem ler nem travar o evento | Mantém a ordem de locks da seção 9 |

Toda recusa chega como `DataIntegrityViolationException` (SQLSTATE `23514`, com o nome da constraint). No caminho normal do cancelamento nenhuma acontece; se acontecer, é defeito e vira 500.

## 7. Rotas e telas

Rotas na área do organizador. A cadeia da F01 exige papel `ORGANIZER`: visitante → `302` para `/entrar`; participante → `403`.

| Método | Rota | Quem acessa | Comportamento |
| ------ | ---- | ----------- | ------------- |
| POST | `/organizador/eventos/{id}/cancelar` | organizador dono | `PUBLISHED`: cancela e responde `302` para `/organizador/eventos/{id}` com o flash `Evento cancelado.`. `DRAFT`: `409` (`cancellation/nao-publicado`). `CANCELLED`: `409` (`events/cancelado`, F02). Outro organizador ou inexistente: `404` (`events/nao-encontrado`, F02). Sem CSRF: `403` |
| GET | `/organizador/eventos/{id}` (rota da F02) | organizador dono | Página de gestão com a seção `secao-cancelamento`, conforme o status (seção 3, F07.P1 b) |

**Templates** (`src/main/resources/templates/cancellation/`): `secao.html` (fragmento `secao`) e `nao-publicado.html` (sobre o `layout.html`, com o título `Cancelamento não permitido`, o parágrafo `cancelamento-erro` e o link `Voltar para o evento`, que leva a `/organizador/eventos/{id}`; o id do evento vai no model como `cancelamentoEventId`).

**Página de gestão depois do cancelamento** (efeito combinado das features):

| Elemento | Dono | Valor |
| -------- | ---- | ----- |
| `evento-status` | F02 | `cancelado` |
| `acao-editar`, `acao-publicar` | F02 | ausentes |
| `evento-vagas-disponiveis` | F02 | `0` |
| `painel-*` | F06 | Confirmados `0`, Pendentes `0`, Check-ins `0`, Vagas disponíveis `0`, Receita `R$ 0,00`, Estornados = confirmados antes do cancelamento |
| `secao-checkin` | F05 | Formulário `checkin-form` com o campo `code`, presente em todos os status; mensagens de R10 em `checkin-mensagem` |
| `secao-cancelamento` | F07 | `Evento cancelado em dd/MM/yyyy HH:mm`; sem formulário |

## 8. Erros, validações e mensagens exatas

| Situação | Onde | HTTP | Texto exato | Origem |
| -------- | ---- | ---- | ----------- | ------ |
| Cancelamento feito | `cancelamento-mensagem`, na página de gestão depois do redirect (uma vez) | 200 | `Evento cancelado.` | D6 |
| Data do cancelamento | `cancelamento-data` | 200 | `Evento cancelado em 30/12/2026 14:05` (`dd/MM/yyyy HH:mm`, `America/Sao_Paulo`) | D6 |
| Aviso | `cancelamento-aviso` | 200 | `O cancelamento é irreversível: o evento sai da vitrine e da API de parceiros, para de vender e não pode mais ser editado nem publicado. Ingressos confirmados passam a estornados e pendentes, a cancelados.` | D6 |
| Botão | `acao-cancelar` | | `Cancelar evento` | D6 |
| Título da seção | `secao-cancelamento` | | `Cancelamento` | D6 |
| Cancelar rascunho | `cancelamento-erro` | 409 | `Só eventos publicados podem ser cancelados.` | D4 |
| Cancelar evento já cancelado | view `events/cancelado` (F02) | 409 | `Evento cancelado não pode ser editado nem publicado.` | F02 |
| Editar ou publicar evento cancelado | view `events/cancelado` (F02) | 409 | `Evento cancelado não pode ser editado nem publicado.` | F02 (CX-12) |
| Evento de outro organizador ou inexistente | view `events/nao-encontrado` (F02) | 404 | `Evento não encontrado.` | F02 |
| Check-in de ingresso do evento cancelado | `checkin-mensagem` (F05) | | `Evento cancelado` | PRD R10 |
| Check-in de código de outro evento ou inexistente | `checkin-mensagem` (F05) | | `Ingresso inválido para este evento` | PRD R10 |
| Rótulos em Meus ingressos | F03 | | `estornado`, `cancelado` | PRD 3 |
| Status na API | F04 | | `refunded`, `cancelled` | PRD 3 e 6.3 |

`Evento cancelado` (check-in, sem ponto), `Evento cancelado.` (flash) e `Evento cancelado em …` (data) aparecem na mesma página com ids diferentes. Testes e contrato sempre leem pelo id.

## 9. Concorrência e consistência

**Isolamento:** `READ COMMITTED`, o padrão do PostgreSQL, como em F02 e F03. Cada comando enxerga o que foi comitado antes de ele começar; um `UPDATE` que espera o lock de uma linha reavalia o `WHERE` sobre a versão nova da linha depois do commit da outra transação.

**Ordem dos locks de cada transação que escreve:**

| Transação | Feature | Locks, em ordem |
| --------- | ------- | --------------- |
| Compra (vitrine e API) | F03, F04 | evento (`FOR UPDATE`) → insere ingresso e job (linhas novas) |
| Edição e publicação | F02 | evento |
| Cancelamento | F07 | evento (`FOR UPDATE`) → ingressos `PENDING` do evento → ingressos `CONFIRMED` do evento |
| Processamento de um job | F03 | job (`FOR UPDATE SKIP LOCKED`) → **um** ingresso; depois só o próprio job |
| Check-in | F05 | **um** ingresso, só no `UPDATE … WHERE id = ? AND status = 'CONFIRMED' AND checked_in_at IS NULL`; não trava o evento |
| Vitrine, API (GET), painel | F03, F04, F06 | nenhum (leituras) |

**Por que não há deadlock com o cancelamento:**

1. Quem trava o evento (compra, edição, publicação, cancelamento) trava antes de qualquer ingresso. Duas dessas transações nunca se cruzam: a segunda espera no evento sem segurar nada.
2. Worker e check-in não travam o evento e travam **um** ingresso, no próprio `UPDATE` condicional. Esse `UPDATE` é o único ponto em que eles podem esperar. Depois dele, o check-in só lê, e o worker só grava `processed_at` no job que já é dele. Ou seja: worker e check-in esperam no máximo uma vez, num ingresso, e **nesse momento não seguram nenhum lock** que o cancelamento queira (o job não interessa ao cancelamento).
3. O cancelamento pode esperar um worker ou um check-in que acabou de atualizar um ingresso do evento, e esse worker ou check-in não está esperando ninguém: ele comita (ou desfaz) e solta a linha. O contrário também pode acontecer: um worker ou check-in espera num ingresso que o cancelamento já atualizou, sem segurar nada. Em nenhum caso duas transações esperam uma pela outra: o grafo de espera não fecha ciclo.
4. Jobs só são disputados entre workers, e o `SKIP LOCKED` faz cada um pular os jobs travados em vez de esperar.
5. Chaves estrangeiras: cancelamento, worker e check-in só mudam `status`, `checked_in_at` e `processed_at`, nunca colunas de chave, então o PostgreSQL não trava as linhas pai (`events`, `tickets`) nessas atualizações. A compra insere ingresso (trava `FOR KEY SHARE` no evento), mas já segura o lock exclusivo dele.
6. Dentro do cancelamento, os dois `UPDATE` travam vários ingressos do mesmo evento. Nenhuma outra transação trava mais de um ingresso desse evento ao mesmo tempo (outro cancelamento espera no evento; worker e check-in travam um só), então a ordem das linhas não importa.
7. Os triggers da F01 não mudam esse quadro: o `tickets_guard` só compara `OLD` e `NEW` do próprio ingresso, sem ler nem travar o evento (F01, seção 6.2).

Se houvesse um deadlock, o PostgreSQL abortaria uma das transações (`40P01`), o que viraria erro 500 ou job reprocessado. O `CancellationConcurrencyTest` (cenário e, com workers e check-ins em laço) falha se isso acontecer.

**Check-in × cancelamento (R10, R11; depende das invariantes I1 e I2):** o check-in da F05 lê ingresso e evento sem lock e decide pelo `UPDATE` condicional.

- Se o cancelamento comitou antes da leitura do check-in: o check-in vê o evento cancelado e responde `Evento cancelado`.
- Se o check-in leu antes do commit e o cancelamento já estornou o ingresso: o `UPDATE` do check-in espera a linha, reavalia o `WHERE` sobre a versão nova (`REFUNDED`) e afeta 0 linha; a reavaliação da F05 lê o evento cancelado e responde `Evento cancelado`. Isso só é verdade porque evento e ingressos vão no mesmo commit (I1): com o estorno numa transação posterior, o check-in poderia encontrar o ingresso ainda `CONFIRMED` num evento já cancelado e liberar a entrada.
- Se o check-in gravou antes de o cancelamento chegar ao ingresso: o `UPDATE` de estorno espera, reavalia sobre a versão nova (`CONFIRMED` com `checked_in_at`) e estorna mantendo `checked_in_at` (I2; a F01 aceita). A pessoa entrou antes do cancelamento, e o registro fica.
- Em nenhum caso um `Entrada liberada` comita depois do cancelamento.
- Mensagem na corrida exata: a F05 lê o ingresso e o status do evento **na mesma instrução** (spec da F05, passo 3). Como a F07 muda o evento e os ingressos no mesmo commit (I1), o check-in nunca vê o evento publicado com o ingresso já `REFUNDED`. Por isso a resposta é sempre `Evento cancelado`, também na corrida exata. Isso depende de I1.

**Worker × cancelamento: por que nenhuma resposta escapa (R08, R11):**

- Se o worker já comitou `PENDING → CONFIRMED`, o `UPDATE` de estorno vê `CONFIRMED` e estorna.
- Se o cancelamento já trocou o ingresso, o `UPDATE` do worker não casa com a linha (0 linhas), mesmo que tenha esperado o lock: a reavaliação do `WHERE` vê `CANCELLED`/`REFUNDED`. O job fica processado sem efeito (`Resposta do gateway ignorada`).
- Se o worker atualizou o ingresso e ainda não comitou quando o cancelamento chega: o `UPDATE PENDING → CANCELLED` espera, reavalia sobre a versão nova (`CONFIRMED` ou `DECLINED`) e pula a linha; o `UPDATE CONFIRMED → REFUNDED`, que é um comando novo com snapshot novo, vê o `CONFIRMED` comitado e estorna. Um `DECLINED` fica recusado.
- **A ordem dos dois comandos importa.** Se o estorno viesse primeiro, um ingresso ainda `PENDING` no snapshot do estorno, confirmado e comitado pelo worker logo depois, não casaria com nenhum dos dois `UPDATE` e ficaria `CONFIRMED` num evento cancelado. Com `PENDING → CANCELLED` primeiro, todo ingresso pendente é travado e cancelado, ou espera o worker e cai no estorno. O `CancellationConcurrencyTest` (cenário c) prova isso e falharia com a ordem invertida.
- Fora dessas janelas, o trigger da F01 recusa `CANCELLED`/`REFUNDED → CONFIRMED`/`DECLINED`.

**Compra × cancelamento (R02, R07, R11):** os dois travam o evento antes de decidir. Se a compra pega o lock antes, o ingresso dela é comitado como `PENDING` e o cancelamento, que só lê depois de pegar o lock, o vê e cancela. Se o cancelamento pega antes, a compra espera; depois do commit, o `SELECT … FOR UPDATE` devolve a versão nova da linha (`CANCELLED`), o catálogo da F02 diz "indisponível" e a compra termina em `EventNotAvailable` sem gravar nada. Nenhum ingresso novo entra num evento cancelado.

**Edição/publicação × cancelamento:** serializadas pelo mesmo lock. Depois do commit do cancelamento, editar e publicar dão 409 (F02).

**Dois cancelamentos ao mesmo tempo** (clique duplo): o segundo espera o lock, lê `CANCELLED` e dá 409. `cancelledAt` é o do primeiro.

**Duração:** a transação do cancelamento tem um `SELECT … FOR UPDATE`, um `UPDATE` no evento e dois `UPDATE` indexados nos ingressos de um evento pequeno: milissegundos. Compras e workers que esperam por ela esperam isso.

**Leituras de exibição** (página de gestão, vitrine, API, painel) não usam lock: depois do commit, todas veem o estado cancelado.

## 10. Estratégia de testes

### 10.1 Gates

`./scripts/gates.sh`, em container, `./mvnw verify` com Surefire. Classes `*Test` em `src/test/java/br/com/catraca/cancellation/`.

Infraestrutura (pacote `testsupport` da F01, sem edição):

- Integração com PostgreSQL real, estendendo `IntegrationTestBase` (campos `mvc`, `jdbc`, `testUsers`, `fixtures`, `clock` e `newBrowser()`), banco limpo e relógio reiniciado antes de cada teste, triggers ativos, testes sem `@Transactional`.
- `AdjustableClock` parado em `2026-12-30T12:00:00-03:00` (`DEFAULT_INSTANT`). Ingressos criados pelo `PurchaseService` real têm `dueAt` no futuro; a "resposta tardia" é forçada com `paymentWorker.processDueJobs(clock.instant().plus(Duration.ofMinutes(1)))`. O worker agendado, com o relógio parado, não alcança esses jobs.
- Usuários de `TestUsers` (`organizerA()`, `organizerB()`, `participant()`); eventos pelo `EventService` da F02 ou por `fixtures.publishedEvent`/`draftEvent`; ingressos em qualquer status, canal e com ou sem check-in pela forma completa `fixtures.ticket(eventId, status, channel, participantId, priceCents, checkedIn)`, `fixtures.checkIn` e `fixtures.paymentJob`. Restrições do banco conferidas por `jdbc` (SQLSTATE `23514` e nome da constraint).
- Web: `mvc` (MockMvcTester) com Spring Security ativo e `newBrowser()` (`BrowserSession`: sessão e CSRF reais, `loginAs`, `get`, `post`, `postWithoutCsrf`).
- Concorrência: `TransactionTemplate` em threads separadas, sem `@Transactional` no teste; bloqueio detectado em `pg_stat_activity` (`wait_event_type = 'Lock'`) por polling com timeout, sem sleep fixo.

| Classe | Tipo | O que prova |
| ------ | ---- | ----------- |
| `CancellationServiceIntegrationTest` | integração | `cancelsPublishedEventAndTicketsInAllStatuses`: evento publicado com ingressos `PENDING` ×2, `CONFIRMED` ×2 (um com check-in), `DECLINED`, `CANCELLED` e `REFUNDED` → `REFUNDED` ×2 (com `checked_in_at` mantido), `CANCELLED` ×2 novos, os outros intactos; resultado com 2 e 2 (já estornados e cancelados não entram na conta); `cancelledAt` = relógio; `publishedAt`, preços e canais inalterados; ingressos de outro evento intactos. `draftIsRejected` (`EventNotPublishedException`, nada muda). `cancelledIsRejected` (`EventCancelledException`, `cancelledAt` mantido). `otherOrganizerAndUnknownGet404` (`OrganizerEventNotFoundException`, nada muda). `cancelledEventHasNoSeatsAndDoesNotSell` (`SeatService.availableSeats` = 0, fora de `EventCatalog.listOnSale`/`findOnSale`, `PurchaseService.purchase` pelos dois canais → `EventNotAvailable`, nenhum ingresso novo). `pastEventCanBeCancelled` (D5). `logsSummary` |
| `CancellationGuardsIntegrationTest` | integração | Guardas da F01 de que a F07 depende (seção 6), por `jdbc`, com SQLSTATE `23514` e o nome da constraint: `CONFIRMED` com `checked_in_at` → `REFUNDED` aceito e `checked_in_at` mantido; `PENDING → CANCELLED` aceito; `CANCELLED`/`REFUNDED → CONFIRMED`/`DECLINED` recusados (`tickets_status_transition`); evento `CANCELLED → PUBLISHED` e UPDATE de `capacity` em evento cancelado recusados (`events_cancelled_frozen`); `DRAFT → CANCELLED` recusado (`events_status_transition`). Invariante I2: depois de `cancel`, o `checked_in_at` de cada ingresso é igual ao de antes (inclusive nulo) |
| `LateGatewayResponseIntegrationTest` | integração | `lateResponsesDoNotChangeTickets`: compras pelo `PurchaseService` real (vitrine e API) com `0001`, `0002`, `0003` e `0004`; jobs rápidos aplicados com `processDueJobs(agora + 5 s)` (`0001` confirmado, `0002` recusado); cancelamento; `processDueJobs(agora + 1 min)` processa os jobs lentos e nada muda (`REFUNDED`, `DECLINED`, `CANCELLED`, `CANCELLED`); todos os jobs com `processedAt`; log `Resposta do gateway ignorada` para os dois lentos (`OutputCaptureExtension`). `repeatedProcessingIsNoOp` |
| `CancellationConcurrencyTest` | concorrência | (a) `purchaseWaitsAndSeesUnavailable`: cancelamento numa transação externa ainda aberta; a compra fica bloqueada no lock do evento; depois do commit, `EventNotAvailable` e nenhum ingresso novo. (b) `cancellationWaitsForPurchaseAndCancelsIt`: compra numa transação externa aberta; o cancelamento espera e, depois do commit da compra, cancela o ingresso novo (`cancelledTickets` = 1). (c) `workerConfirmingDuringCancellationEndsRefunded`: uma transação reproduz o passo 2 do worker da F03 (`UPDATE … SET status = 'CONFIRMED' WHERE id = ? AND status = 'PENDING'`) e fica aberta; o cancelamento espera nesse ingresso; depois do commit, o ingresso termina `REFUNDED` e entra em `refundedTickets`. (c') o mesmo com `DECLINED`: termina recusado, fora das contagens. (d) `workerAfterCancellationIsNoOp`: cancelamento aberto; `processDueJobs(agora + 1 min)` em outra thread espera no ingresso; depois do commit, o ingresso continua `CANCELLED` e o job fica processado. (e) `stressNoDeadlock`: 20 rodadas, cada uma num evento novo de lotação 20 com 10 ingressos pendentes (finais `0001`–`0004`) e 4 confirmados; 2 threads de worker em laço, 4 check-ins (`CheckinService.checkin` da F05, códigos dos confirmados), 5 compras e 1 cancelamento liberados juntos por `CountDownLatch` → nenhuma exceção (nenhum `40P01`, nenhum erro de trigger), evento `CANCELLED`, zero `PENDING`/`CONFIRMED` no evento, cada compra `Accepted` (e o ingresso dela terminou cancelado, estornado ou recusado) ou `EventNotAvailable`, cada check-in `ADMITTED` se e só se o ingresso dele terminou `REFUNDED` com `checked_in_at` (qualquer outro resultado: `REFUNDED` sem `checked_in_at`). (f) `checkinDuringCancellation`: (f1) o cancelamento estorna e fica aberto; `CheckinService.checkin` com o código de um confirmado, em outra thread, bloqueia no `UPDATE` (visto em `pg_stat_activity`); depois do commit, `EVENT_CANCELLED` e `checked_in_at` nulo. (f2) uma transação grava o `checked_in_at` de um confirmado e fica aberta; o cancelamento espera nesse ingresso; depois do commit do check-in, o ingresso termina `REFUNDED` com o `checked_in_at` gravado (I2). Timeout de 60 s por rodada ou cenário |
| `web.CancellationSectionTest` | unitário | `appliesTo` por status (`DRAFT` falso; `PUBLISHED` e `CANCELLED` verdadeiro); `model` com e sem flash; `cancelledAt` igual a `DateTimes.format(event.getCancelledAt())`, inclusive um instante UTC que já é outro dia (`2026-12-31T02:30Z` → `30/12/2026 23:30`); `null` fora de `CANCELLED` |
| `web.CancellationPagesIntegrationTest` | integração web | Rascunho sem `secao-cancelamento`; publicado com `secao-cancelamento` depois de `secao-painel` e `secao-checkin`, aviso, formulário com `action="/organizador/eventos/{id}/cancelar"`, `_csrf` e botão `Cancelar evento`; POST do dono → `302` para a página de gestão; a página seguinte mostra `Evento cancelado.` e `Evento cancelado em 30/12/2026 12:00`, sem formulário, sem `acao-editar`/`acao-publicar`, `evento-status` = `cancelado`, com `secao-painel` e `secao-checkin` (formulário `checkin-form` e campo `code`) ainda presentes; recarregada, sem o flash; CX-12: `GET …/editar`, `POST …/editar` e `POST …/publicar` → `409` com a mensagem da F02; rascunho → `409` com `Só eventos publicados podem ser cancelados.` e o layout do organizador; já cancelado → `409` com a mensagem da F02; organizador B e id inexistente → `404` sem dados; participante → `403`; visitante → `302 /entrar`; sem CSRF → `403`; `GET` na rota → `405`; nada muda nos casos de erro |
| `CancellationFlowIntegrationTest` | integração web (cross-feature) | Pelas rotas HTTP de F03, F04, F05 e F06: compra `0001` e `0003` na vitrine (participante), `0001` e `0004` pela API, jobs rápidos aplicados, check-in do confirmado da vitrine, painel antes; POST de cancelamento. **CX-13:** evento fora de `/`, `/eventos/{id}` → 404, Meus ingressos com `estornado` e `cancelado`. **CX-14:** fora de `GET /api/partner/events`, compra → `404 {"error":"event_not_available"}`, `GET /api/partner/tickets/{id}` → `refunded`, `refunded`, `cancelled`, `cancelled` (e `checkedIn: true` no que entrou). **CX-15:** check-in com os códigos do evento → `Evento cancelado`; código de outro evento → `Ingresso inválido para este evento`. **CX-16:** painel `0`, `0`, `0`, `0`, `R$ 0,00`, `2`. **CA-F07-04:** depois de `processDueJobs(agora + 1 min)`, Meus ingressos, API e painel continuam iguais |

### 10.2 Aceitação: `scripts/aceitacao/F07.sh` (CI-01)

Fluxo integrado, na ordem, contra o ambiente no modo padrão (seção 3, F07.P1 d). Eventos criados pelo organizador A, com sufixo único. "Painel" = os seis ids `painel-*` da F06. Uma linha `ok`/`FALHA` por passo.

| Passo | O que o script verifica | Critérios | Regras |
| ----- | ----------------------- | --------- | ------ |
| 01 | Criação com data passada → `422` com `A data de início precisa estar no futuro.`; com lotação `0` e com preço `0` → `422`. `E_P` (lotação 2, `R$ 100,00`) criado como rascunho: fora de `/`, `/eventos/E_P` → 404, fora de `GET /api/partner/events`, compra pela API → `404 event_not_available`. Publicação → `302`; aparece em `/` com `Vagas disponíveis: 2` e na API com `availableSeats` 2, `priceCents` 10000 e `startsAt` terminando em offset (`-03:00`) | CA-F02-01, CA-F02-02, CA-F02-03, CX-03, CX-05, CA-F04-01 | R01, R02, R05 |
| 02 | Participante novo por `POST /cadastro` (`302 /entrar?cadastrado`) e login; compra `0001` em `E_P` → `302 /meus-ingressos?compra=tkt_…` em menos de 2 s; `confirmado` em Meus ingressos em até 5 s; a linha tem o nome do evento, o rótulo e um código `^[A-HJ-NP-Z2-9]{8}$`; `GET /api/partner/tickets/{id}` do ingresso da vitrine → `confirmed` | CX-02, CA-F03-02, CA-F03-03, CA-F03-08, CX-07 (consulta) | R06, R08, R09 |
| 03 | `E_S` (lotação 1, `R$ 80,00`) publicado; compra pela API com `0004` → `202` e `status: pending` (instante T3); `availableSeats` 0 na API; `/eventos/E_S` com `Ingressos esgotados` no lugar do formulário; nova compra pela API → `409 {"error":"sold_out"}`; compra na vitrine → `409` com `Ingressos esgotados`; painel de `E_S` com Pendentes 1 e Vagas disponíveis 0; tudo antes de T3 + 30 s, com o ingresso ainda `pending` | CX-06, CA-F03-06, CA-F04-02, CA-F04-03, CX-11 (pendente) | R05, R06, R07 |
| 04 | Em T3 + 45 s: o ingresso está `declined` na API; `availableSeats` 1 e `Vagas disponíveis: 1`; painel de `E_S` com Pendentes 0 e Vagas disponíveis 1 | CX-06, CA-F03-03, CA-F03-05 | R05, R08 |
| 05 | Em `E_P` (1 confirmado): compra `0002` na vitrine e `0001` pela API → `recusado` e `confirmed` em até 5 s; lotação 1 → `422` com `A lotação não pode ficar menor que as vagas ocupadas (2).`; preço `150,00` e lotação 3 → `302`; compra `0001` na vitrine → `confirmado` em até 5 s; painel: Confirmados 3, Pendentes 0, Check-ins 0, Vagas disponíveis 0, Receita `R$ 350,00`, Estornados 0; banco: dois confirmados com `price_cents` 10000 e um com 15000 | CX-04, CX-11, CA-F02-04, CA-F02-05, CA-F03-09, CA-F06-01, CA-F06-02, CA-F06-03 | R03, R05, R12 |
| 06 | Check-in em `E_P`: confirmado da vitrine → `Entrada liberada`; de novo → `Ingresso já utilizado`; confirmado da API → `Entrada liberada`; recusado → `Ingresso não confirmado`; código do ingresso de `E_S` → `Ingresso inválido para este evento`; `INVALIDO` → `Ingresso inválido para este evento`; API do confirmado da vitrine → `confirmed` com `checkedIn: true`. `E_C` (lotação 1) com compra `0003` pela API, cancelado pela F07 → check-in desse código → `Evento cancelado` | CA-F05-01, CA-F05-02, CA-F05-03, CX-08, CX-09, CX-15 | R04, R09, R10 |
| 07 | Organizador B: lista sem `E_P`; `GET /organizador/eventos/E_P` → 404 sem o nome do evento e sem ids `painel-`; `POST …/checkin` e `POST …/cancelar` em `E_P` → 404, e `E_P` continua `PUBLISHED`; em evento próprio `E_B`, código de um ingresso de `E_P` → `Ingresso inválido para este evento` | CA-F02-08, CA-F05-04, CA-F06-04, CX-08, CX-10 | R10, R13 |
| 08 | `E_K` (lotação 6, `R$ 100,00`): `0001` na vitrine e pela API, `0002` na vitrine, `0003` na vitrine e `0004` pela API (instante T8); depois das respostas rápidas, check-in do confirmado da vitrine; painel antes 2/2/1/2/`R$ 200,00`/0. Cancelamento pela página de gestão → `302` e, na página, `Evento cancelado.` e `Evento cancelado em …`, antes de T8 + 30 s. Em até 10 s: API `refunded`, `refunded`, `declined`, `cancelled`, `cancelled`; Meus ingressos `estornado`, `recusado`, `cancelado`; fora de `/` e da API; `/eventos/E_K` → 404; compra na vitrine → 404 e pela API → `404 event_not_available`; painel 0/0/0/0/`R$ 0,00`/2; check-in → `Evento cancelado` (código próprio) e `Ingresso inválido para este evento` (código de outro evento); editar, publicar e cancelar de novo → `409`; página sem `acao-editar`, `acao-publicar` e `acao-cancelar`. Em T8 + 45 s: os dois lentos continuam `cancelled`/`cancelado`, com os jobs processados | CA-F07-01 a CA-F07-05, CX-12, CX-13, CX-14, CX-15, CX-16 | R02, R05, R08, R10, R11, R12 |
| 09 | Duas rodadas, cada uma num evento novo de lotação 5 (`R$ 50,00`): 30 compras simultâneas pela API (`xargs -P 30`, cartão `0001`) → exatamente 5 × `202` e 25 × `409`; 5 ingressos no banco; em até 6 s, painel com Confirmados 5, Pendentes 0, Vagas disponíveis 0 e Receita `R$ 250,00`; `availableSeats` 0; vitrine com `Ingressos esgotados` | CA-F03-07, CX-07, CA-F06-03 | R05, R07, R12 |
| 10 | Sem `X-Api-Key` e com chave errada, nas três rotas → `401 {"error":"unauthorized"}`; sem `cardNumber`, e-mail mal formado e cartão de 15 dígitos → `422 {"error":"invalid_request"}` (também num evento inexistente: 422 vem antes de 404); evento inexistente e rascunho → `404 {"error":"event_not_available"}`; ingresso inexistente → `404 {"error":"ticket_not_found"}` | CA-F04-03, CA-F04-04, CA-F04-05 | R02 |

Regras cobertas pelo fluxo: R01 (01, 05), R02 (01, 08, 10), R03 (05), R04 (06), R05 (01, 03, 04, 05, 08, 09), R06 (02, 03), R07 (03, 09), R08 (02, 04, 08), R09 (02, 06), R10 (06, 07, 08), R11 (06, 08), R12 (05, 08, 09), R13 (07).

O agregador `scripts/aceitacao.sh` da F01 roda este script junto com os das outras features. O CI-01 é o agregador inteiro passando contra a `main`, num clone limpo, no modo padrão (contrato, CT-F07-13).

### 10.3 Critério → testes

| Critério | Gates (`br.com.catraca.cancellation…`) | Aceitação (`F07.sh`) |
| -------- | -------------------------------------- | -------------------- |
| CA-F07-01 | `CancellationServiceIntegrationTest`, `web.CancellationPagesIntegrationTest` | passo 08 |
| CA-F07-02 | `CancellationServiceIntegrationTest.cancelledIsRejected`, `CancellationGuardsIntegrationTest`, `web.CancellationPagesIntegrationTest` | passo 08 |
| CA-F07-03 | `CancellationServiceIntegrationTest.cancelsPublishedEventAndTicketsInAllStatuses`, `CancellationConcurrencyTest` (b, c, e) | passo 08 (≤ 10 s com tempos reais) |
| CA-F07-04 | `LateGatewayResponseIntegrationTest`, `CancellationConcurrencyTest` (c, d, e), `CancellationGuardsIntegrationTest` | passo 08 (T8 + 45 s) |
| CA-F07-05 | `CancellationServiceIntegrationTest.cancelledEventHasNoSeatsAndDoesNotSell`, `CancellationConcurrencyTest` (a) | passo 08 |
| CX-12 | `web.CancellationPagesIntegrationTest` | passo 08 |
| CX-13 | `CancellationFlowIntegrationTest` | passo 08 |
| CX-14 | `CancellationFlowIntegrationTest` | passo 08 |
| CX-15 | `CancellationFlowIntegrationTest`, `CancellationConcurrencyTest` (e, f) | passos 06 e 08 |
| CX-16 | `CancellationFlowIntegrationTest` | passo 08 |
| CI-01 | (todos os gates de todas as features) | passos 01 a 10, pelo agregador `scripts/aceitacao.sh` |

## 11. Riscos e pontos de integração

1. **Guardas da F01.** A F07 depende de o trigger aceitar `CONFIRMED → REFUNDED` com `checked_in_at` preenchido, mantendo o valor (D2), e de recusar qualquer UPDATE em evento `CANCELLED`. A spec da F01 garante as duas coisas (seção 6.2); `CancellationGuardsIntegrationTest` confere já na E1. Se falhar, é defeito da F01 a reportar, não a contornar na F07.
2. **`EventCancelledException(String eventId)` público.** A spec da F02 declara o construtor público para esse uso. Se mesmo assim ele não estiver público na `main`, é defeito da F02 a reportar; enquanto isso, a F07 usa uma exceção própria tratada no próprio controller, com o mesmo status, a mesma view `events/cancelado` e a mesma mensagem, sem editar a F02.
3. **`currentUser` na view de erro.** A view `cancellation/nao-publicado` depende de o handler pôr o `CurrentUser` no model com `CurrentUserAdvice.MODEL_ATTRIBUTE` (F01), porque views de `@ExceptionHandler` não passam pelo advice. Sem isso o layout mostraria a navegação de visitante; `web.CancellationPagesIntegrationTest` confere o layout do organizador.
4. **Invariantes I1–I3 são interface para a F05.** O check-in não trava o evento e só é seguro porque o cancelamento muda evento e ingressos no mesmo commit e não mexe em `checked_in_at` (seção 9). Uma refatoração que mova o estorno para depois do commit (evento de domínio, job, `@Async`) quebra o CX-15 numa corrida; `CancellationConcurrencyTest` (f1) pega.
5. **F05: ganchos da página.** O contrato e o `F07.sh` dependem de `secao-checkin` aparecer em todos os status, do `checkin-form` com `name="code"`, do `302` para a página de gestão e da mensagem em `checkin-mensagem` na carga seguinte (interface fixada pela F05). Mudar um gancho exige atualizar os contratos da F05 e da F07.
6. **F06.** Os ids `painel-*` têm o valor como texto direto do elemento. O contrato lê assim.
7. **Ganchos de F03 e F04 são interface:** `data-*` da vitrine e de Meus ingressos, `?compra=`, campos e corpos de erro da API (contrato fixo, PRD 6). O contrato e o `F07.sh` não dependem da ordem das chaves do JSON. Mudar um gancho exige atualizar este contrato e o `F07.sh`.
8. **Janela de tempo do CX-13.** O cancelamento precisa acontecer antes da resposta do cartão `0003` (31 s no mínimo, F03). O `F07.sh` cancela por volta de 8 s depois da compra lenta e reprova o passo se passar de 30 s. No contrato manual, CT-F07-03 e CT-F07-04 rodam em sequência, sem pausa; o CT-F07-04 imprime o tempo e manda repetir os dois se passar de 30 s.
9. **CI-01 depende do merge.** A verificação definitiva roda depois do merge da F07 (seção 5.2). O agregador é da F01 (`== F0X ==` antes de cada script, para no primeiro código ≠ 0, `aceitação: N scripts ok` no fim); o contrato confere o código de saída, a linha final, um `== F0X ==` por script executável e as 10 linhas da F07. O `F01.sh` derruba e sobe o ambiente no meio do agregador, por isso o `F07.sh` faz o próprio login.
10. **Porta 8080 e nome do projeto no CT-F07-13.** O clone novo usa a mesma porta do ambiente avaliado; o item derruba o ambiente atual antes de subir o clone. A pasta do clone tem nome único (`catraca-ci-<RUN>`): o nome do projeto Compose vem da pasta, e duas pastas com o mesmo nome compartilhariam containers e volumes (F01, seção 11), o que tiraria o "limpo" do clone.
11. **Isolamento `READ COMMITTED`.** Se a F01 mudasse o isolamento padrão para `REPEATABLE READ`, o `UPDATE` em lote falharia com `40001` quando o worker mudasse um ingresso no meio. `CancellationConcurrencyTest` (c) pegaria.
12. **Primeira carga com lock.** O controller não pode carregar o evento (nem por `requireOwned`) antes de chamar o serviço; senão o `requireOwnedForUpdate` devolveria a instância antiga do cache (F02, seção 9).
13. **Scripts de outras features no CI-01.** `F04.sh`, `F05.sh` e `F06.sh` (W4) simulam o cancelamento pelo banco (`PUBLISHED → CANCELLED` com `cancelled_at`, estorno e cancelamento de ingressos na mesma transação). Essas transições continuam aceitas pelos triggers depois da F07, e a F07 não muda o esquema, então os scripts continuam válidos na `main`.
14. **Mensagem do check-in na corrida exata com o cancelamento** (seção 9): a F05 lê o ingresso e o status do evento na mesma instrução. Com I1, a resposta é `Evento cancelado` também na corrida. Se a F05 separar as duas leituras, abre-se uma janela de milissegundos com `Ingresso não confirmado`, sem liberar a entrada; seria defeito da F05. O contrato e o `F07.sh` fazem o check-in com o sistema parado, depois do cancelamento.

## 12. Questões em aberto

Nenhuma.
