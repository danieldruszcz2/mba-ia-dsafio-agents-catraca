# Spec F05: Check-in

| Campo     | Valor                                   |
| --------- | --------------------------------------- |
| Feature   | F05                                     |
| Wave      | W4 (paralela com F04 e F06)             |
| PRD       | `docs/prd.md` (versão 1.1), seção 8.6   |
| Status    | aprovada                                |

## 1. Objetivo

A F05 entrega o check-in por código na página de gestão de cada evento (R04). O organizador digita o código de um ingresso e a página mostra a mensagem da **primeira situação verdadeira** da lista de R10, com o texto exato. `Entrada liberada` grava `checked_in_at` no ingresso, sem mudar o status. Esse campo é o `checkedIn` da API (F04) e a base do indicador Check-ins do painel (F06). A F05 só opera eventos do próprio organizador (R13), trata igual os ingressos da vitrine e os da API e garante que dois check-ins simultâneos do mesmo código liberam a entrada uma vez só.

## 2. Critérios cobertos

| Critério  | Resumo                                                                                                   | Regras        |
| --------- | -------------------------------------------------------------------------------------------------------- | ------------- |
| CA-F05-01 | A página de gestão do evento tem o campo de check-in por código                                          | R04, R10      |
| CA-F05-02 | A mensagem é a da primeira situação verdadeira de R10, na ordem, com o texto exato                       | R10           |
| CA-F05-03 | `Entrada liberada` marca o ingresso como já usado (`checkedIn`) sem mudar o status                       | R10           |
| CA-F05-04 | O check-in só opera eventos do próprio organizador                                                      | R13           |
| CX-08     | (F02 → F05) Check-in na página de gestão do próprio evento; código de outro evento → `Ingresso inválido para este evento`; o organizador B não faz check-in num evento de A pela URL direta | R04, R10, R13 |
| CX-09     | (F03 → F05) Confirmado → `Entrada liberada` e, de novo, `Ingresso já utilizado`; pendente ou recusado → `Ingresso não confirmado`; o mesmo vale para ingressos comprados pela API | R10           |

## 3. Provides (o que esta feature entrega para as outras)

Pacotes: `br.com.catraca.checkin` (regra, serviço, consultas) e `br.com.catraca.checkin.web` (controller e seção da página de gestão). Os tipos de domínio (`Event`, `EventStatus`, `Ticket`, `TicketStatus`) são os da F01, em `br.com.catraca.domain`. Id de usuário: `Long`. Id de evento: `String` (`evt_...`).

### F05.P1: check-in por código

**Resultado do check-in.** Um valor por linha de R10, com a mensagem exata:

```java
package br.com.catraca.checkin;

public enum CheckinOutcome {
    INVALID("Ingresso inválido para este evento"),   // R10, ordem 1
    EVENT_CANCELLED("Evento cancelado"),             // R10, ordem 2
    NOT_CONFIRMED("Ingresso não confirmado"),        // R10, ordem 3
    ALREADY_USED("Ingresso já utilizado"),           // R10, ordem 4
    ADMITTED("Entrada liberada");                    // R10, ordem 5

    /** Texto exato do PRD (R10), exibido na página de gestão. */
    public String message();
}
```

**Serviço:**

```java
package br.com.catraca.checkin;

@Service
public class CheckinService {

    /**
     * Check-in do código informado no evento informado.
     * Evento inexistente ou de outro organizador → events.OrganizerEventNotFoundException (404 pela F02),
     * antes de qualquer leitura do código.
     * Thread-safe. Abre a própria transação: chame fora de transação.
     */
    @Transactional
    public CheckinOutcome checkin(Long organizerId, String eventId, String code);
}
```

**Comportamento, nesta ordem:**

1. **Guarda de propriedade:** `organizerEvents.requireOwned(organizerId, eventId)` (F02.P5). Se o evento não existir ou for de outro organizador, a exceção `OrganizerEventNotFoundException` propaga e nada mais é lido. O código nem é olhado: o organizador B recebe `404` mesmo com código vazio.
2. **Normalização do código:** `CheckinCode.normalize(code)` = `strip()` + `toUpperCase(Locale.ROOT)`; `null` vira `""`. Espaços internos, hífens e outros caracteres ficam como estão (decisão D2).
3. **Leitura do ingresso e do status do evento, numa só instrução:** código vazio não consulta o banco. Senão, `CheckinTicketQueries.findStateByCode(codigo)` devolve uma projeção `TicketCheckState(id, eventId, status, checkedInAt, eventStatus)`, lida do banco por **uma única consulta** que junta o ingresso ao evento dele (`… FROM Ticket t JOIN Event e ON e.id = t.eventId WHERE t.code = :code`, junção ad hoc do Hibernate, sem associação JPA). No PostgreSQL (READ COMMITTED) uma instrução enxerga um único estado: como a F07 muda o evento e os ingressos no mesmo commit, o status do ingresso e o do evento lidos aqui são sempre coerentes entre si. Por isso a avaliação usa o `eventStatus` lido aqui, e não o status carregado pela guarda do passo 1. Se as duas leituras fossem separadas, um cancelamento comitado entre elas faria a avaliação ver o evento publicado com o ingresso já `REFUNDED` e responder `Ingresso não confirmado` em vez de `Evento cancelado`.
4. **Avaliação de R10** pela função pura `CheckinRules.evaluate(eventStatus, eventId, state)`, com `eventStatus = state.eventStatus()` quando o ingresso foi encontrado (sem ingresso, a linha 1 decide e o status do evento não importa). A primeira linha verdadeira vence:
   1. `state` ausente (código vazio ou inexistente) ou `state.eventId() ≠ eventId` → `INVALID`;
   2. `eventStatus == CANCELLED` → `EVENT_CANCELLED`;
   3. `state.status() ≠ CONFIRMED` → `NOT_CONFIRMED`;
   4. `state.checkedInAt() ≠ null` → `ALREADY_USED`;
   5. senão → `ADMITTED` (elegível).
5. **Gravação, só quando o passo 4 deu `ADMITTED`:** atualização condicional

   ```sql
   UPDATE tickets SET checked_in_at = :agora
    WHERE id = :ticketId AND status = 'CONFIRMED' AND checked_in_at IS NULL
   ```

   com `:agora = clock.instant()` (bean `Clock` da F01; é o `now()` do banco trocado pelo relógio do sistema, ver seção 5.2). É um `UPDATE` JPQL em lote (`@Modifying`), não o método de domínio `Ticket.checkIn(Instant)`, que exigiria carregar a entidade e, numa corrida, chegaria ao trigger da F01 em vez de perder pelo `WHERE` (seção 5.2). 1 linha afetada → `ADMITTED`. 0 linha afetada (outra transação mudou o ingresso entre a leitura e a gravação) → **reavaliação**: relê o ingresso e o status do evento na mesma instrução (`findStateByCode`, passo 3) e aplica de novo o passo 4 com os dados novos. O resultado normal é `ALREADY_USED`; se o evento foi cancelado no meio, `EVENT_CANCELLED` (seção 9). Como o status não volta a `CONFIRMED` e `checked_in_at` não volta a nulo, a reavaliação nunca dá `ADMITTED`; por defesa, se der, o resultado é `ALREADY_USED`.
6. Retorna o resultado e registra `INFO Check-in <eventId>: <RESULTADO> (<ticketId> ou "sem ingresso")`. O código digitado **não** vai para o log: ele é a credencial de entrada.

**Garantias para as consumidoras (F04, F06, F07):**

- O check-in só altera `tickets.checked_in_at`, de nulo para o instante do check-in, uma única vez e só em ingresso `CONFIRMED`. Nunca altera `status`, `price_cents` nem qualquer outra coluna, nem o evento. Os triggers da F01 (`tickets_checkin_once` e `tickets_checkin_requires_confirmed`, SQLSTATE `23514`) são a segunda barreira dessa regra; no caminho normal nunca disparam, porque o `WHERE` da atualização condicional já exclui as linhas que eles recusariam.
- `checkedIn` (F04, `GET /api/partner/tickets/{id}`) = `checked_in_at IS NOT NULL`. Check-ins (F06, R12) = ingressos `CONFIRMED` com `checked_in_at` não nulo.
- Ingressos da vitrine (`STOREFRONT`) e da API (`PARTNER_API`) passam pelo mesmo caminho: o canal e o `participant_id` não entram na regra.
- Um código existente de evento de outro organizador dá a mesma resposta que um código inexistente (`INVALID`): o check-in não revela nada sobre ingressos alheios (R13).
- Evento cancelado: o campo continua disponível e vale a lista de R10 (decisão D1). Código do evento → `Evento cancelado`; código inválido ou de outro evento → `Ingresso inválido para este evento`. É o comportamento que o CX-15 da F07 verifica.

**Seção da página de gestão** (ponto de extensão `ManagementSection` da F02, sem editar arquivos da F02):

```java
package br.com.catraca.checkin.web;

@Component
class CheckinSection implements ManagementSection {
    public String key()      { return "checkin"; }          // reservada pela F02
    public int order()       { return 200; }                // reservada pela F02
    public String template() { return "checkin/secao"; }
    // fragment() = "secao" (padrão); appliesTo(...) = true em todos os status do evento (decisão D4)

    /** eventId, e message = CheckinOutcome.message() do flash "checkinOutcome" (null sem flash). Não consulta o banco. */
    public Map<String, Object> model(ManagementContext ctx);
}
```

**Rota** (`checkin.web.CheckinController`):

```java
@PostMapping("/organizador/eventos/{id}/checkin")
public String checkin(@PathVariable String id,
                      @RequestParam(name = "code", required = false) String code,
                      @AuthenticationPrincipal CurrentUser user,
                      RedirectAttributes flash) {
    CheckinOutcome outcome = checkinService.checkin(user.id(), id, code);   // 404 propaga para a F02
    flash.addFlashAttribute("checkinOutcome", outcome);
    return "redirect:/organizador/eventos/{id}";                           // PRG
}
```

**Ganchos estáveis (interface).** O contrato da F05 e o da F07 (CX-15) dependem destes nomes; mudar um deles exige atualizar os dois contratos.

| Gancho | Valor |
| ------ | ----- |
| Seção | `<section class="secao-gestao" id="secao-checkin">` (envoltório da F02), key `checkin`, ordem `200`, presente em todos os status do evento |
| Formulário | `<form id="checkin-form" method="post" action="/organizador/eventos/{id}/checkin">` com `<input name="code">` e o `_csrf` injetado pelo `th:action` |
| Rota | `POST /organizador/eventos/{id}/checkin`, campo `code` → `302` com `Location: /organizador/eventos/{id}` para os cinco resultados |
| Mensagem | `<p id="checkin-mensagem">texto exato de R10</p>` na página de gestão, só na primeira carga depois do POST (flash), com o texto direto no elemento, sem tags internas |
| Flash | atributo `checkinOutcome` (`CheckinOutcome`), prefixado pela key, como pede a regra 3 da F02.P4 |
| Coluna | `tickets.checked_in_at`, gravada só pelo check-in |

## 4. Consumes (o que esta feature usa das outras)

Conforme o PRD 1.1 (seção 8.6), a F05 consome F02.P4, F02.P5 e F03.P1, e usa como infraestrutura F01.P1 e F01.P4. Para isso usa também os tipos e a segurança da F01 que toda feature web usa.

| Item   | De  | Nome de referência | Como a F05 usa |
| ------ | --- | ------------------ | -------------- |
| F02.P4 | F02 | `events.web.ManagementSection`, `ManagementContext` (`event`, `organizer`, `attributes`), página `GET /organizador/eventos/{id}` | Registra a seção `checkin` (ordem 200); lê o flash `checkinOutcome` em `context.attributes()`. Resposta do POST por PRG (regra 5 da F02.P4), sem chamar `ManagementPage.render` |
| F02.P5 | F02 | `events.OrganizerEvents.requireOwned(Long organizerId, String eventId)`, `OrganizerEventNotFoundException`, `events.web.EventErrorAdvice` | Guarda de propriedade, primeiro passo do serviço. A exceção propaga e o advice global da F02 responde `404` com `Evento não encontrado.` e nenhum dado do evento |
| F03.P1 | F03 | Ingressos com `code` único (8 caracteres de `ABCDEFGHJKLMNPQRSTUVWXYZ23456789`) e ciclo de status; `sales.PurchaseService.purchase(PurchaseCommand)`, `PurchaseCommand.partner(...)` e `storefront(...)` | O check-in lê código, evento, status e `checked_in_at` dos ingressos. Nos testes, ingressos dos dois canais nascem pelo serviço de compra real |
| F03.P2 | F03 | `sales.PaymentWorker.processDueJobs(Instant)`; gateway simulado (`0001` aprova, `0002` recusa, `0003` aprova depois de 30 a 40 s) | Testes confirmam ou recusam ingressos de forma determinística; o contrato usa os tempos reais |
| F03.P3, F03.P4 | F03 | `POST /eventos/{id}/comprar` (campo `cardNumber`, `302` para `/meus-ingressos?compra={ticketId}`); Meus ingressos com `data-ticket-id`, `data-col="code"` e `data-col="status"` | Só no contrato e no script de aceitação: os ingressos vêm de compras reais pela vitrine, e o código e o status são lidos em Meus ingressos |
| F02.P1 | F02 | `events.EventService.create/publish` (`EventData`); rotas `POST /organizador/eventos` e `POST /organizador/eventos/{id}/publicar` | Fixtures de teste e criação de eventos no contrato |
| F01.P1 (infraestrutura) | F01 | `scripts/up.sh`, `scripts/gates.sh` (Surefire, uma linha `Tests run: … -- in br.com.catraca.<pacote>.<Classe>` por classe), `scripts/login.sh <email> <senha> <cookiejar>` (recria o jar; imprime `login ok: <email> -> <Location>`), `scripts/csrf.sh <cookiejar>` (funciona com jar de visitante), `scripts/post.sh <cookiejar> <caminho> [campo=valor...]` (URL de `BASE_URL` ou `http://localhost:${APP_PORT:-8080}`; token novo a cada chamada; imprime `HTTP <código>`, `Location: <url absoluta ou vazia>` e o corpo); agregador `scripts/aceitacao.sh` (roda os `scripts/aceitacao/F0*.sh` executáveis em ordem e para no primeiro código ≠ 0); `compose.yaml` (serviços `app` e `db`; `docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At -c "…"`) | Contrato, `scripts/aceitacao/F05.sh` e gates |
| F01.P4 (infraestrutura) | F01 | `identity.SeedRunner`: `organizador.a@catraca.test`, `organizador.b@catraca.test` e `participante@catraca.test`, senha `catraca123` | Contrato e script de aceitação |
| F01.P2 | F01 | `domain.Ticket` (`getId`, `getEventId`, `getCode`, `getStatus`, `getChannel`, `getCheckedInAt` como `Instant`; método `checkIn(Instant)` não usado, seção 5.2), `domain.TicketStatus`, `domain.TicketChannel` (`STOREFRONT`, `PARTNER_API`), `domain.Event`, `domain.EventStatus`; entidades sem associação JPA, com `@DynamicUpdate`; `tickets_code_key` (único) e `tickets_code_format` (`^[A-Z0-9]{8}$`); triggers `tickets_checkin_once` e `tickets_checkin_requires_confirmed` (SQLSTATE `23514`); `CHECK` `tickets_checked_in_status_check` (`checked_in_at` só em `CONFIRMED` ou `REFUNDED`) | Consultas do pacote `checkin`; os triggers são a segunda barreira da gravação |
| F01.P3 | F01 | `identity.CurrentUser` (`id()` `Long`); atributo `currentUser` no model, reservado; `SecurityFilterChain` web (regra 7: `/organizador/**` só `ORGANIZER`; CSRF ligado; visitante → `302 /entrar`; sem o papel ou sem CSRF → `403` "Acesso negado") | `@AuthenticationPrincipal CurrentUser user` no controller. A F05 não cria regra de segurança nem usa o nome `currentUser` |
| F01.P6 | F01 | bean `Clock` | Instante gravado em `checked_in_at`. Nos testes, `AdjustableClock` |
| Apoio de testes | F01 | `br.com.catraca.testsupport`: `IntegrationTestBase` (`mvc`, `jdbc`, `testUsers`, `fixtures`, `clock`, `newBrowser()`; banco limpo e relógio reiniciado antes de cada teste); `TestUsers` (`organizerA()`, `organizerB()`, `participant()`, `as(user)`); `DomainFixtures` (`draftEvent`, `publishedEvent`, `cancelledEvent`, `event(…, status, …)`, `cancel(eventId)`, `ticket(eventId, status)` de canal `PARTNER_API`, a forma completa `ticket(eventId, status, channel, participantId, priceCents, checkedIn)`, `storefrontTicket`, `checkedInTicket`, `checkIn(ticketId)`, `refund(ticketId)`, `paymentJob`); `AdjustableClock` (`setInstant`, `advance`, `useSystemTime`); `BrowserSession` (`loginAs`, `get`, `post`, `postWithoutCsrf`) | Base de todos os testes de integração da F05, sem editar o pacote |

A F05 **não** consome a F04 (API de parceiros), que é implementada em paralelo na W4. O "mesmo vale para ingressos comprados pela API" do CX-09 é provado com ingressos de canal `PARTNER_API` criados pelo `PurchaseService` (gates) e pelo banco (contrato). A rota HTTP real da API entra no contrato da F07 (W5).

## 5. Decisões

### 5.1 Decisões de produto

Pontos que o PRD deixa em aberto, decididos pelo caminho mais simples coerente com ele.

| ID | Decisão | Motivo |
| -- | ------- | ------ |
| D1 | Em evento cancelado, o campo de check-in **continua disponível** e vale a lista de R10: código do evento → `Evento cancelado`; código inexistente ou de outro evento → `Ingresso inválido para este evento` | R10 admite as duas formas. Com o campo disponível, a regra é uma só para todos os status e o CX-15 fica verificável pelas duas mensagens |
| D2 | O código é normalizado com `strip()` + maiúsculas (`Locale.ROOT`) antes da busca. Código vazio, só com espaços ou ausente → `Ingresso inválido para este evento`. Espaços internos, hífens e outros caracteres não são removidos (`K7Q2 M9XA` é inválido) | Tolera o erro mais comum de digitação (caixa e espaço nas pontas) sem inventar formato. `Locale.ROOT` evita o `i` turco |
| D3 | Os cinco resultados respondem igual, `302` para a página de gestão (PRG), e a mensagem aparece uma vez (flash). Recarregar a página não repete o check-in nem a mensagem. O status HTTP não codifica o resultado | É o padrão PRG da F02 (regra 5 da F02.P4). O resultado está no texto exato de R10, não no HTTP |
| D4 | A seção aparece em **todos** os status do evento: rascunho, publicado e cancelado. Em rascunho, qualquer código resulta em `Ingresso inválido para este evento`, porque rascunho não tem ingressos (a compra exige evento publicado, e o evento não volta a rascunho) | CA-F05-01 pede o campo na página de gestão sem restrição de status, e a lista de R10 já dá a resposta certa em todos os casos |
| D5 | Sem janela de horário: o check-in vale antes, durante e depois da data de início do evento | O PRD não restringe; uma janela exigiria regra e mensagem que R10 não tem |
| D6 | A página mostra só a mensagem de R10. Não repete o código digitado nem mostra dados do ingresso ou do comprador | A mensagem basta para liberar ou barrar a entrada, e não expõe dados pessoais |
| D7 | Não existe desfazer check-in | O PRD não prevê, e o trigger da F01 só deixa `checked_in_at` ser preenchido uma vez |
| D8 | Textos que o PRD não define: título `Check-in`, rótulo `Código do ingresso`, botão `Validar entrada` | Precisam ser fixos para os testes; não aparecem em nenhum critério |

### 5.2 Decisões técnicas

| Decisão | Alternativas consideradas | Motivo |
| ------- | ------------------------- | ------ |
| **Atualização condicional** (`… WHERE id = ? AND status = 'CONFIRMED' AND checked_in_at IS NULL`) e reavaliação com leitura nova quando afeta 0 linha | `SELECT … FOR UPDATE` no ingresso antes de avaliar; lock do evento; `@Version` otimista com nova tentativa | Uma instrução atômica decide quem libera a entrada: no PostgreSQL, o `UPDATE` que espera o lock da linha reavalia o `WHERE` sobre a versão nova, e só um dos concorrentes afeta a linha. Sem lock explícito, sem nova tentativa e sem coluna de versão. É o padrão que a spec da F01 (seção 9) indica para atualizações que podem perder corrida, o mesmo do worker da F03 |
| `UPDATE` JPQL em lote em vez do método de domínio `Ticket.checkIn(Instant)` | Carregar o `Ticket`, chamar `checkIn` e deixar o Hibernate gravar | Com a entidade, dois check-ins simultâneos passariam pela checagem em memória, e o segundo `UPDATE` (só por id) chegaria ao trigger `tickets_checkin_once`: `DataIntegrityViolationException` (SQLSTATE `23514`) e `500`, em vez de `Ingresso já utilizado`. O trigger é a segunda barreira, não o mecanismo (spec da F01, seção 9) |
| O check-in **não** trava o evento | `findByIdForUpdate` antes de avaliar, que a spec da F01 (seção 9) cita como forma recomendada de serializar com o cancelamento | A invariante do PRD (seção 7) exige o lock só em operações que criam ingresso, alteram lotação ou preço ou mudam o status do evento. O check-in não faz nenhuma delas, e travar o evento faria cada check-in esperar as compras do mesmo evento no pico da entrada. A corrida com o cancelamento fica resolvida pela atualização condicional, com a mesma garantia do lock: nenhum `Entrada liberada` comita depois do cancelamento (seção 9) |
| Ingresso e status do evento lidos por **projeções** (`TicketCheckState`, `EventStatus`), nunca pela entidade `Ticket` | Carregar `Ticket` e checar em memória | Projeção não entra no cache de primeiro nível do Hibernate. Assim a reavaliação sempre lê o banco, sem `refresh` nem `clear` |
| Regra de R10 numa função pura, `CheckinRules.evaluate`, separada do acesso a dados | Ifs dentro do serviço | A ordem de R10 fica num lugar só e é provada por tabela-verdade exaustiva num teste unitário (seção 10) |
| `checked_in_at` = `clock.instant()` (bean `Clock` da F01), passado como parâmetro | `now()` do banco | Mesmo relógio do resto do sistema (compra, gateway). Os testes fixam o instante com o `AdjustableClock`. A semântica da decisão (`checked_in_at` preenchido no momento do check-in) não muda |
| Guarda de propriedade pelo `OrganizerEvents.requireOwned` e `404` pelo `EventErrorAdvice` da F02 | Checagem própria; `403` | Reaproveita a regra e a página da F02: evento inexistente e evento alheio ficam indistinguíveis (R13), com a mesma resposta das outras rotas da página de gestão |
| PRG com flash `checkinOutcome` (o enum), traduzido para a mensagem pela seção | Flash da mensagem pronta; render direto com `ManagementPage.render` | O texto vem de um lugar só (`CheckinOutcome.message()`). PRG evita repetir o check-in ao recarregar (D3) |
| `return "redirect:/organizador/eventos/{id}"` | Concatenar o id na string | O Spring expande a variável de caminho da própria requisição, já codificada |
| `@RequestParam(required = false)`; ausente = vazio | Campo obrigatório (`400`) | Uma regra só para "não há código": `Ingresso inválido para este evento` (D2) |
| Consultas novas no pacote `checkin`: `CheckinTicketQueries extends Repository<Ticket, String>` (`findStateByCode`, que traz também o status do evento pela junção, e `markCheckedIn`) | Métodos novos no repositório da F01 | AGENTS.md, regra 9 |
| Ingresso e status do evento lidos **na mesma instrução** (junção em `findStateByCode`) | Usar o status do evento carregado pela guarda de dono; consulta separada do evento | Uma instrução enxerga um único estado do banco. Com o cancelamento da F07 num commit só, ingresso e evento nunca aparecem em estados de momentos diferentes, e `Evento cancelado` vence `Ingresso não confirmado` também na corrida exata com o cancelamento |
| Sem migration (faixa `V500`–`V599` não usada) | Índice próprio | A coluna `checked_in_at`, o índice único em `code` (que já atende a busca por código) e o trigger são da F01 |
| Testes em classes `*Test`; critérios que exigem o produto no ar e os tempos reais do gateway também em `scripts/aceitacao/F05.sh` | `*IT` com Failsafe | Convenção técnica do AGENTS.md e regra 11 |

## 6. Modelo de dados

A F05 não cria tabelas, colunas nem migrations.

| Tabela    | Operação da F05 | Detalhe |
| --------- | --------------- | ------- |
| `tickets` | lê, altera uma coluna | Lê `id`, `event_id`, `code`, `status`, `checked_in_at` pela busca por `code` (índice único da F01). Altera **só** `checked_in_at`, de nulo para o instante do check-in, pela atualização condicional da seção 3 |
| `events`  | lê | Pela guarda de propriedade da F02 (`id`, `organizer_id`, `status`) e, na reavaliação, só `status` |
| `users`, `payment_jobs` | não acessa | O organizador vem do `CurrentUser` |

**Restrições da F01 de que a F05 depende** (spec da F01, seções 6.1 e 6.2; provadas pelos testes da F01 e conferidas de novo pelo `CheckinServiceIntegrationTest`; se faltar alguma, é defeito da F01 a reportar, não a corrigir na F05):

- `tickets_code_key` (único) e `tickets_code_format` (`^[A-Z0-9]{8}$`): a busca por código acha no máximo um ingresso. Um código digitado fora desse formato simplesmente não é encontrado (`INVALID`);
- `tickets_checkin_requires_confirmed`: `checked_in_at` só pode ser preenchido com o ingresso `CONFIRMED` antes e depois do UPDATE;
- `tickets_checkin_once`: um `checked_in_at` preenchido não muda nem volta a nulo;
- `tickets_status_transition` (só `PENDING → CONFIRMED | DECLINED | CANCELLED` e `CONFIRMED → REFUNDED`): é o que garante que a reavaliação nunca encontra um ingresso elegível de novo;
- `CONFIRMED → REFUNDED` com `checked_in_at` preenchido é aceito e mantém o valor (o cancelamento da F07 estorna quem já entrou).

As recusas dos triggers chegam como SQLSTATE `23514`. No caminho da F05 elas não acontecem, porque o `WHERE` da atualização condicional exclui as linhas que seriam recusadas.

## 7. Rotas e telas

| Método | Rota | Quem acessa | Comportamento |
| ------ | ---- | ----------- | ------------- |
| GET    | `/organizador/eventos/{id}` | organizador dono (rota da F02) | A página de gestão inclui a seção `secao-checkin` com o formulário em todos os status do evento (D4). Logo depois de um check-in, mostra `<p id="checkin-mensagem">` com a mensagem; nas cargas seguintes, não |
| POST   | `/organizador/eventos/{id}/checkin` | organizador dono | Campo `code` + `_csrf`. Executa `CheckinService.checkin` e responde `302` com `Location: /organizador/eventos/{id}` e o flash `checkinOutcome`, qualquer que seja o resultado (D3). Evento inexistente ou de outro organizador: `404` (`events/nao-encontrado` da F02), sem nenhum dado do evento e sem gravar nada |

Respostas da cadeia de segurança da F01, antes do controller: visitante → `302` para `/entrar`; participante → `403` ("Acesso negado"); POST sem token CSRF → `403`. A rota não tem GET: o Spring responde `405`.

**Ordem das verificações no POST:** segurança da F01 (sessão, papel, CSRF) → guarda de propriedade (`404`) → lista de R10.

**Template** `src/main/resources/templates/checkin/secao.html` (a F02 envolve o fragmento em `<section class="secao-gestao" id="secao-checkin">`):

```html
<div th:fragment="secao">
  <h2>Check-in</h2>
  <p id="checkin-mensagem" th:if="${secao.message != null}" th:text="${secao.message}">Entrada liberada</p>
  <form id="checkin-form" method="post"
        th:action="@{/organizador/eventos/{id}/checkin(id=${secao.eventId})}">
    <label for="checkin-codigo">Código do ingresso</label>
    <input id="checkin-codigo" name="code" type="text" autocomplete="off" autocapitalize="characters" required>
    <button type="submit">Validar entrada</button>
  </form>
</div>
```

- O `th:action` faz o Spring Security injetar `<input type="hidden" name="_csrf" …>`.
- O `required` é só conforto do navegador: o servidor trata código vazio ou ausente (D2).
- `model()` devolve `eventId` e `message` (texto de `CheckinOutcome.message()` ou `null`). Nada no fragmento consulta o banco (`open-in-view=false`, regra 7 da F02.P4).

## 8. Erros, validações e mensagens exatas

**Mensagens de R10** (texto exato; a primeira linha verdadeira vence):

| Ordem | Situação | `CheckinOutcome` | Mensagem exibida |
| ----- | -------- | ---------------- | ---------------- |
| 1 | Código vazio, ausente, inexistente ou de outro evento (inclusive de outro organizador) | `INVALID` | `Ingresso inválido para este evento` |
| 2 | Evento `CANCELLED` | `EVENT_CANCELLED` | `Evento cancelado` |
| 3 | Ingresso com status diferente de `CONFIRMED` | `NOT_CONFIRMED` | `Ingresso não confirmado` |
| 4 | Ingresso `CONFIRMED` com `checked_in_at` preenchido | `ALREADY_USED` | `Ingresso já utilizado` |
| 5 | Nenhuma das anteriores; `checked_in_at` gravado agora | `ADMITTED` | `Entrada liberada` |

Consequências da ordem, todas cobertas por teste:

- Código de outro evento num evento cancelado → `Ingresso inválido para este evento` (1 antes de 2).
- Num evento cancelado, todo ingresso do próprio evento (confirmado, pendente, já usado, estornado ou cancelado) → `Evento cancelado` (2 antes de 3, 4 e 5).
- Na prática, `Ingresso não confirmado` aparece para ingressos `PENDING` e `DECLINED`: `CANCELLED` e `REFUNDED` só existem em evento cancelado, onde vale a linha 2.
- Ingresso recusado ou pendente nunca vira `Ingresso já utilizado`, porque nada é gravado neles.

**Normalização** (D2): `"  k7q2m9xa  "` → `K7Q2M9XA`; `""`, `"   "` e campo ausente → vazio → `INVALID`; `"K7Q2 M9XA"` e `"K7Q2-M9XA"` não são alterados → `INVALID`.

**Respostas HTTP:**

| Situação | Status | Corpo |
| -------- | ------ | ----- |
| Organizador dono, qualquer resultado de R10 | `302` | `Location: /organizador/eventos/{id}`; a mensagem aparece na página de gestão |
| Evento inexistente ou de outro organizador | `404` | `events/nao-encontrado` (F02): `Evento não encontrado.`, sem nenhum dado do evento |
| Visitante | `302` | Para `/entrar` (F01) |
| Participante | `403` | Página "Acesso negado" (F01) |
| POST sem token CSRF | `403` | Spring Security (F01) |

O Thymeleaf (`th:text`) só escapa `& < > " '`, então os acentos das mensagens saem em UTF-8 e são encontrados por `grep -F`.

## 9. Concorrência e consistência

- **Transação:** uma por chamada de `checkin`, em `READ COMMITTED` (padrão do PostgreSQL). A avaliação lê sem lock; a decisão de liberar é da atualização condicional.
- **Dois check-ins simultâneos do mesmo código:** os dois leem `CONFIRMED` e `checked_in_at` nulo e tentam o `UPDATE`. O primeiro trava a linha, grava e comita. O segundo espera o lock e, depois do commit, o PostgreSQL reavalia o `WHERE` sobre a versão nova: `checked_in_at` não é mais nulo, 0 linha afetada. A reavaliação relê o ingresso e dá `ALREADY_USED`. Resultado: **exatamente um** `Entrada liberada`, qualquer que seja o número de concorrentes, e `checked_in_at` gravado uma vez.
- **Check-in × cancelamento (F07):** a F07 trava o evento, muda o evento para `CANCELLED` e os ingressos `CONFIRMED` para `REFUNDED` numa transação.
  - Se o cancelamento comitou antes da leitura do check-in (passo 3): a avaliação vê o evento cancelado → `EVENT_CANCELLED`. Vale mesmo que o cancelamento tenha comitado depois da guarda de dono (passo 1), porque o status do evento avaliado é o lido junto com o ingresso, na mesma instrução, e não o da guarda.
  - Se o check-in leu antes do commit do cancelamento: o `UPDATE` do check-in encontra o ingresso `REFUNDED` (se a F07 ainda segura a linha, espera o commit e o PostgreSQL reavalia o `WHERE` sobre a versão nova); o `WHERE` (`status = 'CONFIRMED'`) falha, 0 linha afetada, sem disparar o trigger; a reavaliação lê o evento cancelado → `EVENT_CANCELLED`. A entrada não é liberada.
  - Se o check-in gravou antes de a F07 chegar ao ingresso: o check-in comita primeiro, e a F07 estorna depois um ingresso `CONFIRMED` com `checked_in_at` (a pessoa já entrou). A F01 garante que `CONFIRMED → REFUNDED` com `checked_in_at` preenchido é aceito e mantém o valor (spec da F01, seção 6.2).
  - Em nenhum caso um `Entrada liberada` comita depois do cancelamento: ou o check-in comita antes (e vale a ordem check-in → cancelamento), ou encontra o ingresso já estornado. Isso depende de a F07 mudar o evento e os ingressos na mesma transação (PRD, F07.P1; seção 11).
- **Por que não travar o evento:** a spec da F01 (seção 9) recomenda o lock do evento como forma de serializar operações que mudam ingressos com o cancelamento, e admite o `UPDATE` condicional para atualizações que podem perder corrida. A F05 usa o segundo: a garantia acima é a mesma que o lock daria, sem fazer cada check-in esperar as compras do mesmo evento no pico da entrada (seção 5.2).
- **Check-in × gateway (F03):** o worker só muda ingresso `PENDING`; o check-in só grava em ingresso `CONFIRMED`. Um ingresso pendente que recebe `Ingresso não confirmado` não é alterado e, depois de confirmado pelo gateway, é liberado normalmente.
- **Sem deadlock:** o check-in trava no máximo uma linha (o ingresso), e só no `UPDATE`. Não trava o evento.
- **Cache do Hibernate:** o serviço não carrega a entidade `Ticket`. Ingresso e status do evento são projeções lidas do banco a cada instrução, então a reavaliação enxerga o que foi comitado antes dela.
- **Segunda barreira:** o trigger da F01 recusa `checked_in_at` em ingresso não confirmado e uma segunda gravação, mesmo que um bug passe pelo `WHERE`.

## 10. Estratégia de testes

**Gates** (`./scripts/gates.sh`, em container, `./mvnw verify` com Surefire): classes `*Test` em `src/test/java/br/com/catraca/checkin/`.

- Os testes de integração estendem `IntegrationTestBase` (F01): PostgreSQL real com os triggers ativos, Spring Security ativo, testes sem `@Transactional`, banco limpo e relógio reiniciado antes de cada teste. Usam os campos `mvc`, `jdbc`, `testUsers`, `fixtures` e `clock` e o `newBrowser()` da base, sem editar o `testsupport`.
- Usuários: `testUsers.organizerA()`, `organizerB()` e `participant()`.
- Eventos: `fixtures.draftEvent`, `publishedEvent`, `cancelledEvent` e `fixtures.cancel(eventId)` (só o evento, como o cancelamento simulado da W4), ou o `EventService` da F02.
- Ingressos: `fixtures.ticket(eventId, status)` (canal `PARTNER_API`, sem participante), `fixtures.storefrontTicket(eventId, participantId, status)`, a forma completa `fixtures.ticket(eventId, status, channel, participantId, priceCents, checkedIn)`, `fixtures.checkedInTicket`, `fixtures.refund(ticketId)`; e o `PurchaseService` real da F03 (`PurchaseCommand.storefront` e `PurchaseCommand.partner`), com `PaymentWorker.processDueJobs(Instant)` para aplicar a resposta do gateway.
- Relógio: `AdjustableClock`, congelado em `2026-12-30T12:00:00-03:00` (`DEFAULT_INSTANT`); o instante gravado em `checked_in_at` é conferido contra ele, e `clock.advance(...)` leva o relógio para depois da data do evento (D5).
- Web: `mvc` com `testUsers.as(user)` e `csrf()`, ou `BrowserSession` (`loginAs`, `post`, `postWithoutCsrf`, `get`) para sessão, cookies, CSRF e flash reais. O `404` de evento alheio vem com corpo no MockMvc, porque o `EventErrorAdvice` da F02 renderiza a view direto; os `403` da F01 vêm sem corpo (só o status é conferido).
- Concorrência: transações explícitas (`TransactionTemplate` ou `jdbc` numa conexão própria) em threads separadas; bloqueios conferidos em `pg_stat_activity` (`wait_event_type = 'Lock'`), sem sleep fixo.

| Classe | Tipo | O que prova |
| ------ | ---- | ----------- |
| `CheckinCodeTest` | unitário | `strip` + maiúsculas; `null`, `""` e `"   "` → vazio; espaço interno e hífen preservados; `Locale.ROOT` (maiúsculas corretas com o locale padrão em `tr`) |
| `CheckinRulesTest` | unitário | Tabela-verdade **exaustiva** de `evaluate`: ingresso ausente ou de outro evento × status do evento (`DRAFT`, `PUBLISHED`, `CANCELLED`) × 5 status do ingresso × com e sem `checkedInAt` → o resultado da primeira linha verdadeira de R10; texto exato das cinco mensagens |
| `CheckinServiceIntegrationTest` | integração | Cada linha de R10 com dados reais: código inexistente, vazio, só espaços, de outro evento do mesmo organizador e de evento de outro organizador → `INVALID`; evento cancelado → `EVENT_CANCELLED`; `PENDING` e `DECLINED` → `NOT_CONFIRMED`; segundo check-in → `ALREADY_USED`; `ADMITTED` grava `checked_in_at` = relógio e mantém `status`, `price_cents` e o evento. Precedência: código de outro evento em evento cancelado → `INVALID`; evento cancelado com ingresso confirmado, já usado, pendente, estornado e cancelado → `EVENT_CANCELLED`; rascunho → `INVALID` (D4); evento com data passada aceita check-in (D5). Normalização (`"  minúsculas  "` → `ADMITTED`). Guarda: organizador B e evento inexistente → `OrganizerEventNotFoundException`, inclusive com código vazio, e nada é gravado. Canal `PARTNER_API` (compra por `PurchaseCommand.partner` e `fixtures.ticket`, sem participante): confirmado → `ADMITTED` e depois `ALREADY_USED`; pendente e recusado → `NOT_CONFIRMED`. Pendente → `NOT_CONFIRMED` → confirmado por `processDueJobs(clock.instant().plus(1 min))` → `ADMITTED`. Restrições da seção 6, conferidas por `jdbc` (índice único de `code`; SQLSTATE `23514` ao preencher `checked_in_at` em `PENDING` e ao alterá-lo de novo) |
| `CheckinConcurrencyTest` | concorrência | (a) 10 rodadas, cada uma com um ingresso confirmado novo e 20 threads liberadas juntas por `CountDownLatch` chamando `checkin` com o mesmo código → exatamente 1 `ADMITTED` e 19 `ALREADY_USED`, `checked_in_at` com um valor só. (b) Uma transação grava `checked_in_at` e segura a linha sem comitar; o `checkin` fica bloqueado no `UPDATE` (visto em `pg_stat_activity`); depois do commit → `ALREADY_USED` (caminho de 0 linha e reavaliação). (c) Igual, mas a transação desfaz → o `checkin` bloqueado termina `ADMITTED`. (d) Uma transação simula a F07 (evento → `CANCELLED`, ingresso → `REFUNDED`) e segura as linhas; o `checkin` bloqueia e, depois do commit, termina `EVENT_CANCELLED`, sem `checked_in_at`. Timeout de 30 s por cenário |
| `web.CheckinSectionTest` | unitário | key `checkin`, ordem `200`, template `checkin/secao`, `appliesTo` verdadeiro nos três status; `model()` com flash `ADMITTED` → `message` = `Entrada liberada`; sem flash → `message` nulo |
| `web.CheckinPagesIntegrationTest` | integração web | Página de gestão do dono com `id="secao-checkin"`, `id="checkin-form"`, `action="/organizador/eventos/{id}/checkin"`, `name="code"` e `_csrf`, sem `checkin-mensagem`, em rascunho, publicado e cancelado. POST do dono → `302` com `Location: /organizador/eventos/{id}`; a carga seguinte mostra `<p id="checkin-mensagem">` com cada uma das cinco mensagens exatas, e a carga depois dela não mostra mais (PRG). Campo `code` ausente → `Ingresso inválido para este evento`. Organizador B e evento inexistente → `404` com `Evento não encontrado.`, sem id, nome nem código, e o ingresso intacto. Participante → `403`; visitante → `302 /entrar`; sem CSRF → `403` |
| `CheckinFlowIntegrationTest` | integração ponta a ponta | CX-08 e CX-09 pelos caminhos reais: participante compra pela vitrine (`POST /eventos/{id}/comprar`), o worker aplica a resposta do gateway (relógio avançado), o organizador A faz o check-in por HTTP (`BrowserSession`): confirmado → `Entrada liberada` → `Ingresso já utilizado`; pendente e recusado → `Ingresso não confirmado`; código de outro evento de A → inválido; organizador B na URL do evento de A → `404`; compra pelo `PurchaseService` no canal `PARTNER_API` recebe o mesmo tratamento |

**Aceitação** (`scripts/aceitacao/F05.sh`): bash, fim de linha LF, bit de execução commitado, roda em Linux e macOS. Roda do host contra o ambiente subido por `./scripts/up.sh` **no modo padrão** (gateway com os tempos reais), com `scripts/login.sh`, `scripts/csrf.sh`, `scripts/post.sh`, `curl` e `docker compose exec -T db psql`. Cria os próprios eventos com sufixo único e pode rodar mais de uma vez sem derrubar o ambiente. Reproduz com asserções os itens `CT-F05-01` a `CT-F05-09` do contrato e imprime uma linha `ok CT-F05-NN <título>` ou `FALHA CT-F05-NN: <detalhe>` por item (interface da F01); sai com código diferente de 0 se algum falhar. Duração alvo: menos de 1 min. É chamado pelo agregador `scripts/aceitacao.sh` da F01, que para no primeiro script com código diferente de 0, e pelo item `CT-F05-11` do contrato. Como o CI-01 roda todos os scripts contra a `main` depois da F07, o `F05.sh` não supõe a ausência de outras features: lê só a seção `secao-checkin` da página (o painel da F06 e o cancelamento da F07 também entram nela), cria ingressos de API pelo banco mesmo com a F04 presente e simula o cancelamento pelo banco (transição que continua válida depois da F07).

| Critério | Gates (`br.com.catraca.checkin…`) | Aceitação e contrato |
| -------- | --------------------------------- | -------------------- |
| CA-F05-01 | `web.CheckinSectionTest`, `web.CheckinPagesIntegrationTest` | CT-F05-01, CT-F05-07 |
| CA-F05-02 | `CheckinRulesTest`, `CheckinCodeTest`, `CheckinServiceIntegrationTest`, `CheckinConcurrencyTest`, `web.CheckinPagesIntegrationTest` | CT-F05-02 a CT-F05-05, CT-F05-07 a CT-F05-09 |
| CA-F05-03 | `CheckinServiceIntegrationTest`, `CheckinConcurrencyTest` | CT-F05-02, CT-F05-08, CT-F05-09 |
| CA-F05-04 | `CheckinServiceIntegrationTest`, `web.CheckinPagesIntegrationTest` | CT-F05-05, CT-F05-06 |
| CX-08 | `CheckinFlowIntegrationTest`, `web.CheckinPagesIntegrationTest` | CT-F05-01, CT-F05-05, CT-F05-06 |
| CX-09 | `CheckinFlowIntegrationTest`, `CheckinServiceIntegrationTest` | CT-F05-02, CT-F05-04, CT-F05-08 |

## 11. Riscos e pontos de integração

1. **Integração com a F01.** Alinhada com a spec final da F01 e refletida nas seções 4, 6, 9 e 10: `Ticket` sem associação JPA e com `@DynamicUpdate`, `TicketChannel`, `CurrentUser.id()` `Long` e o atributo reservado `currentUser`, triggers e `CHECK` de `checked_in_at` (SQLSTATE `23514`), estorno de ingresso já usado aceito, `testsupport` com as assinaturas da seção 3 da F01, saída em três partes do `post.sh`, `csrf.sh` com jar de visitante, `psql` com usuário e banco `catraca` no serviço `db`, interface do agregador de aceitação. Resta conferir na `main`, antes da E1, só que nada mudou desde então. A sessão fica em memória e a F01 não limita sessões por usuário: o CT-F05-09 abre dez sessões do organizador A.
2. **Lock do evento recomendado pela F01.** A spec da F01 (seção 9) recomenda travar o evento em operações que mudam ingressos. A F05 usa a outra forma que a mesma seção admite, o `UPDATE` condicional, pelos motivos da seção 5.2; a equivalência com o lock, na corrida com o cancelamento, está na seção 9 e é provada pelo cenário (d) do `CheckinConcurrencyTest`.
3. **W4 paralela.** A F04 e a F06 não existem na branch da F05. A F05 cria arquivos só em `br.com.catraca.checkin` e em `templates/checkin/`, com a key `checkin` e a ordem `200` reservadas pela F02. A F06 lê `checked_in_at` para o indicador Check-ins e a F04 o expõe como `checkedIn`, sem depender de código da F05.
4. **Ganchos da página são interface.** O contrato da F07 (CX-15) usa a seção, o formulário, o campo `code`, a mensagem `checkin-mensagem` e a resposta `302`. Mudar um gancho exige atualizar os contratos da F05 e da F07.
5. **Flash depende da sessão.** A mensagem vai na sessão HTTP (cookie, F01) e é consumida pela primeira carga de `/organizador/eventos/{id}`. Um cliente sem cookie jar não vê a mensagem; o contrato sempre usa o mesmo cookie jar no POST e no GET seguinte.
6. **Cancelamento numa transação só (F07).** A garantia da seção 9 (nenhum `Entrada liberada` depois do cancelamento) depende de a F07 mudar o evento e os ingressos na mesma transação, como manda o PRD (F07.P1). Se a F07 estornasse os ingressos numa transação posterior, um check-in que lesse o evento antes do commit poderia liberar a entrada já com o evento cancelado. A F07 também não deve limpar `checked_in_at` ao estornar (o trigger `tickets_checkin_once` recusaria).
7. **API de parceiros real.** O caminho HTTP da compra pela API (F04) só é verificado contra o check-in no contrato da F07 (W5). Na W4 a prova usa o mesmo `PurchaseService` que a F04 chama, com `PurchaseCommand.partner`, e ingressos `PARTNER_API` inseridos no banco no contrato.
8. **Ingresso pendente no contrato.** O cartão `0003` fica pendente entre 31 e 38 s (F03); os itens que dependem dele fazem o check-in nos primeiros segundos depois da compra.

## 12. Questões em aberto

Nenhuma.
