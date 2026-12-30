# Spec F06: Painel

| Campo     | Valor                                   |
| --------- | --------------------------------------- |
| Feature   | F06                                     |
| Wave      | W4 (paralela com F04 e F05)             |
| PRD       | `docs/prd.md` (versão 1.1), seção 8.7   |
| Status    | aprovada                                |

## 1. Objetivo

A F06 mostra, na página de gestão de cada evento, os seis números de R12: Confirmados, Pendentes, Check-ins, Vagas disponíveis, Receita e Estornados. Os números somam as vendas da vitrine e da API. A receita usa o preço gravado em cada ingresso confirmado, nunca o preço atual do evento, e estorno não conta como receita. O painel entra na página pelo ponto de extensão `ManagementSection` da F02, sem editar arquivos de outra feature, e só aparece para o organizador dono do evento.

## 2. Critérios cobertos

| Critério  | Resumo | Regras |
| --------- | ------ | ------ |
| CA-F06-01 | A página de gestão mostra Confirmados, Pendentes, Check-ins, Vagas disponíveis, Receita e Estornados, com as definições de R12 | R12 |
| CA-F06-02 | Receita = soma do preço gravado em cada ingresso confirmado; recusados, cancelados e estornados não entram | R03, R12 |
| CA-F06-03 | O painel conta as vendas da vitrine e da API | R12 |
| CA-F06-04 | O painel de um evento só aparece para o organizador dono | R13 |
| CX-10     | (F02 → F06) O painel aparece na página de gestão do próprio evento; o organizador B, abrindo a URL do evento de A, não vê nenhum número; vagas disponíveis do painel batem com o cálculo de vagas | R05, R12, R13 |
| CX-11     | (F03 → F06) Lotação 2 a R$ 100,00: uma confirmada, uma recusada, outra confirmada; preço para R$ 150,00 e lotação para 3; mais uma confirmada → 3, 0, 0, 0, `R$ 350,00`, 0. Com um cartão lento em andamento, Pendentes conta 1 | R03, R05, R12 |

## 3. Provides (o que esta feature entrega para as outras)

Pacotes: `br.com.catraca.dashboard` (serviço, resumo, consulta) e `br.com.catraca.dashboard.web` (seção da página de gestão). Template em `src/main/resources/templates/dashboard/secao.html`. `Event`, `Ticket` e `TicketStatus` são os tipos da F01 (`br.com.catraca.domain`), sem associações JPA (`Ticket.eventId` é `String`).

### F06.P1 (a): `dashboard.DashboardService.summary(eventId)`

```java
package br.com.catraca.dashboard;

/** Os seis indicadores de R12 de um evento, numa fotografia. Todos os valores são >= 0. */
public record DashboardSummary(
        int confirmed,       // ingressos CONFIRMED, com ou sem check-in
        int pending,         // ingressos PENDING
        int checkins,        // ingressos CONFIRMED com checkedInAt != null
        int availableSeats,  // SeatService.availableSeats(event) da F02 (R05; evento CANCELLED → 0)
        long revenueCents,   // soma de Ticket.priceCents dos ingressos CONFIRMED (preço gravado na compra)
        int refunded) {}     // ingressos REFUNDED
```

```java
package br.com.catraca.dashboard;

@Service
public class DashboardService {

    public DashboardService(EventRepository events, DashboardQueries queries, SeatService seats);

    /**
     * Indicadores do evento, de todos os canais (STOREFRONT e PARTNER_API).
     * 1) carrega o evento com EventRepository.findById (sem lock); inexistente → IllegalArgumentException;
     * 2) uma consulta agregada nos ingressos do evento (DashboardQueries.totals);
     * 3) availableSeats = seatService.availableSeats(event).
     * Não verifica dono: quem chama já passou pela guarda de propriedade (a página de gestão da F02).
     */
    @Transactional(readOnly = true)
    public DashboardSummary summary(String eventId);
}
```

Definições (R12), aplicadas sobre o status de cada ingresso do evento:

| Campo            | Conta                                                        | Não conta |
| ---------------- | ------------------------------------------------------------ | --------- |
| `confirmed`      | `CONFIRMED`, inclusive os que já passaram pelo check-in       | `PENDING`, `DECLINED`, `CANCELLED`, `REFUNDED` |
| `pending`        | `PENDING`                                                    | os demais |
| `checkins`       | `CONFIRMED` com `checkedInAt` preenchido                     | `REFUNDED` com `checkedInAt` preenchido (não é mais `CONFIRMED`); `CONFIRMED` sem check-in |
| `availableSeats` | `capacity − (PENDING + CONFIRMED)`; `0` em evento `CANCELLED` (F02, `SeatService`) | |
| `revenueCents`   | `SUM(priceCents)` dos `CONFIRMED`; `0` sem nenhum             | `PENDING`, `DECLINED`, `CANCELLED`, `REFUNDED`; o preço atual do evento nunca é usado |
| `refunded`       | `REFUNDED`, com ou sem check-in                              | os demais |

Recusados (`DECLINED`) e cancelados (`CANCELLED`) não aparecem em nenhum número; só deixam de ocupar vaga. O canal de venda não filtra nada.

**Consulta** (no pacote da F06; a F06 não edita repositórios de outras features):

```java
package br.com.catraca.dashboard;

/** Projeção da consulta agregada. Aliases de uma palavra só, em minúsculas (o PostgreSQL dobra aliases sem aspas). */
public interface TicketTotals {
    Long getConfirmed();
    Long getPending();
    Long getCheckins();
    Long getRevenue();
    Long getRefunded();
}

public interface DashboardQueries extends Repository<Ticket, String> {

    @Query(nativeQuery = true, value = """
        SELECT CAST(COUNT(*) FILTER (WHERE t.status = 'CONFIRMED') AS bigint)                                AS confirmed,
               CAST(COUNT(*) FILTER (WHERE t.status = 'PENDING') AS bigint)                                  AS pending,
               CAST(COUNT(*) FILTER (WHERE t.status = 'CONFIRMED' AND t.checked_in_at IS NOT NULL) AS bigint) AS checkins,
               CAST(COALESCE(SUM(t.price_cents) FILTER (WHERE t.status = 'CONFIRMED'), 0) AS bigint)         AS revenue,
               CAST(COUNT(*) FILTER (WHERE t.status = 'REFUNDED') AS bigint)                                 AS refunded
          FROM tickets t
         WHERE t.event_id = :eventId
        """)
    TicketTotals totals(@Param("eventId") String eventId);
}
```

- Agregação sem `GROUP BY`: sempre devolve **uma** linha, com zeros quando o evento não tem ingressos.
- `CAST(... AS bigint)` em vez de `::bigint`, para não confundir o parser de parâmetros nomeados do Hibernate.
- O serviço converte as contagens com `Math.toIntExact` e a receita com `longValue()`.

### F06.P1 (b): seção `painel` da página de gestão

```java
package br.com.catraca.dashboard.web;

@Component
class DashboardSection implements ManagementSection {

    DashboardSection(DashboardService dashboardService);

    @Override public String key()      { return "painel"; }          // id HTML "secao-painel" (F02)
    @Override public int order()       { return 100; }               // reservado pela F02 para a F06
    @Override public String template() { return "dashboard/secao"; }
    // fragment() = "secao" (padrão); appliesTo() = true (padrão): o painel aparece em DRAFT, PUBLISHED e CANCELLED

    /** Dados prontos para o fragmento (open-in-view=false): números crus e receita já formatada. */
    @Override
    public Map<String, Object> model(ManagementContext ctx) {
        DashboardSummary s = dashboardService.summary(ctx.event().getId());
        Map<String, Object> data = new HashMap<>();
        data.put("confirmados", s.confirmed());
        data.put("pendentes", s.pending());
        data.put("checkins", s.checkins());
        data.put("vagasDisponiveis", s.availableSeats());
        data.put("receita", /* shared.Money: s.revenueCents() → "R$ 350,00" */);
        data.put("estornados", s.refunded());
        return data;
    }
}
```

- `model()` roda dentro da transação `readOnly` de `ManagementPage.render` (F02), depois da guarda `requireOwned`. O evento já está no contexto de persistência, então o `findById` do serviço não gera nova leitura do evento.
- A seção não põe nada no model da página nem em flash, e não tem rota POST.

**Marcação (é interface):** o contrato da F07 (CX-16) e os testes leem o painel pelos ids abaixo.

```html
<!-- templates/dashboard/secao.html; a F02 envolve o fragmento em <section class="secao-gestao" id="secao-painel"> -->
<div th:fragment="secao">
  <h2>Painel</h2>
  <dl id="painel-indicadores">
    <dt>Confirmados</dt>
    <dd id="painel-confirmados" th:text="${secao.confirmados}">0</dd>
    <dt>Pendentes</dt>
    <dd id="painel-pendentes" th:text="${secao.pendentes}">0</dd>
    <dt>Check-ins</dt>
    <dd id="painel-checkins" th:text="${secao.checkins}">0</dd>
    <dt>Vagas disponíveis</dt>
    <dd id="painel-vagas-disponiveis" th:text="${secao.vagasDisponiveis}">0</dd>
    <dt>Receita</dt>
    <dd id="painel-receita" th:text="${secao.receita}">R$ 0,00</dd>
    <dt>Estornados</dt>
    <dd id="painel-estornados" th:text="${secao.estornados}">0</dd>
  </dl>
</div>
```

| Rótulo (texto exato do `<dt>`) | id do valor (`<dd>`)        | Valor exibido |
| ------------------------------ | --------------------------- | ------------- |
| `Confirmados`                  | `painel-confirmados`        | número cru (ex.: `3`) |
| `Pendentes`                    | `painel-pendentes`          | número cru |
| `Check-ins`                    | `painel-checkins`           | número cru |
| `Vagas disponíveis`            | `painel-vagas-disponiveis`  | número cru |
| `Receita`                      | `painel-receita`            | `shared.Money`, ex.: `R$ 350,00`, `R$ 0,00`, `R$ 1.234,56` (espaço comum) |
| `Estornados`                   | `painel-estornados`         | número cru |

Regras da marcação:

1. Os seis pares aparecem nesta ordem, sempre, em todos os status do evento.
2. Cada `<dt>` não tem atributos e contém só o rótulo. Cada `<dd>` tem só o atributo `id`, e o texto do elemento é o valor, sem tags internas nem espaços em volta.
3. Números crus: sem separador de milhar, sem sufixo (`1000`, não `1.000`).
4. A receita sai de `shared.Money` com espaço comum entre `R$` e o número (nunca o espaço não separável U+00A0) e aparece também quando é zero (`R$ 0,00`).
5. Mudar um rótulo ou um id exige atualizar os contratos que os usam (F06 e F07).

## 4. Consumes (o que esta feature usa das outras)

Conforme o PRD 1.1 (seção 8.7), a F06 consome F02.P3, F02.P4, F02.P5 e F03.P1, e usa como infraestrutura F01.P1 e F01.P4. Os demais itens abaixo são tipos e utilitários da F01 e serviços usados só para montar dados nos testes e no contrato.

| Item   | De  | Nome de referência | Como a F06 usa |
| ------ | --- | ------------------ | -------------- |
| F01.P1 (infraestrutura) | F01 | `scripts/up.sh`, `scripts/gates.sh`, `scripts/login.sh <email> <senha> <cookiejar>`, `scripts/csrf.sh <cookiejar>`, `scripts/post.sh <cookiejar> <caminho> [campo=valor...]` (URL de `BASE_URL` ou `http://localhost:${APP_PORT:-8080}`; imprime `HTTP <código>`, `Location: <url>` e o corpo), agregador `scripts/aceitacao.sh`, `compose.yaml` (serviço `db`, usuário e banco `catraca`) | Subida no modo padrão, gates com PostgreSQL real, sessão e POST no contrato e em `scripts/aceitacao/F06.sh`; `psql` no serviço `db` para marcar check-in, inserir vendas da API e simular o cancelamento |
| F01.P2 | F01 | `domain.Event`, `domain.Ticket`, `domain.TicketStatus`; `EventRepository.findById(id)`; tabela `tickets` (`event_id`, `status`, `price_cents`, `checked_in_at`, `channel`); triggers de guarda | Leitura do evento no serviço e consulta agregada nos ingressos. O contrato só usa transições que os triggers aceitam |
| F01.P3 | F01 | `identity.CurrentUser`; `SecurityFilterChain` web (`/organizador/**` só `ORGANIZER`; visitante → `302` para `/entrar`; outro papel → `403`) | Acesso à página onde o painel aparece. A F06 não cria regra de segurança |
| F01.P4 (infraestrutura) | F01 | `identity.SeedRunner` | Organizadores A e B e participante, no contrato e no script de aceitação |
| F01.P6 | F01 | `shared.Money` | Formatação da receita (`R$ 350,00`, espaço comum). O nome exato do método vem da F01 |
| Apoio de testes | F01 | `br.com.catraca.testsupport`: `IntegrationTestBase`, `DatabaseCleaner`, `TestUsers`, `AdjustableClock`, `DomainFixtures`, `BrowserSession` | Base dos testes de integração da F06, usada sem editar |
| F02.P3 | F02 | `events.SeatService.availableSeats(Event)` | Vagas disponíveis do painel: a mesma regra de R05 da página de gestão, da vitrine e da API (cancelado → 0) |
| F02.P4 | F02 | `events.web.ManagementSection`, `ManagementContext`, `ManagementPage` (rota `GET /organizador/eventos/{id}`); key `painel` e ordem `100` reservadas; ids do resumo `evento-vagas-disponiveis` e `evento-preco` | Registro da seção sem editar arquivos da F02. O contrato compara as vagas do painel com as do resumo (CX-10) |
| F02.P5 | F02 | `events.OrganizerEvents.requireOwned` (chamado por `ManagementPage.render`) e `events.web.EventErrorAdvice` (`404` sem dados) | Guarda de propriedade do painel: para outro organizador, a página inteira responde `404`, sem nenhum número (CA-F06-04, CX-10) |
| F02.P1, F02.P2 (só dados de teste e contrato) | F02 | `events.EventService` (`create`, `update`, `publish` com `EventData`); rotas `POST /organizador/eventos`, `POST /organizador/eventos/{id}/editar`, `POST /organizador/eventos/{id}/publicar` (campos `name`, `startsAt`, `venue`, `capacity`, `price`) | Criar, publicar e mudar preço e lotação nos testes e no contrato (CX-11) |
| F03.P1 | F03 | `sales.PurchaseService.purchase(PurchaseCommand)`, `PurchaseCommand.storefront(...)`, `PurchaseCommand.partner(...)`; `Ticket.priceCents` gravado sob o lock e imutável | Fonte dos ingressos com preço vigente. Nos testes, compras reais dos dois canais |
| F03.P2 (só testes e contrato) | F03 | `sales.PaymentWorker.processDueJobs(Instant)`; gateway simulado (`0001` aprova, `0002` recusa, `0003` aprova em 30–40 s) | Resolver pagamentos de forma determinística nos testes; no contrato, cartões reais do modo padrão |
| F03.P3 (só contrato) | F03 | `POST /eventos/{id}/comprar` (campo `cardNumber`; aceita → `302 /meus-ingressos?compra={ticketId}`); `GET /` com `data-event-id` e `data-col="available-seats"` | Compras pela vitrine no contrato; vagas da vitrine comparadas com as do painel (CX-10) |

A F04 (API de parceiros) e a F05 (check-in) são implementadas em paralelo na W4 e **não** são dependências da F06: o painel conta os ingressos de qualquer canal e lê `tickets.checked_in_at`, coluna do esquema da F01 (PRD 7). Os caminhos reais (compra pela API, check-in pela página, cancelamento) chegam ao painel e são verificados no contrato da F07 (CX-14, CX-15, CX-16) e no CI-01.

## 5. Decisões técnicas

### 5.1 Decisões de produto

Pontos que o PRD deixa em aberto, respondidos pelo caminho mais simples coerente com ele.

| ID | Decisão | Motivo |
| -- | ------- | ------ |
| D1 | O painel aparece em todos os status do evento: rascunho (com zeros e `Vagas disponíveis` = lotação, pela regra de R05), publicado e cancelado (com os números de depois do estorno) | R04 põe o painel na página de gestão sem restrição de status, e o CX-16 lê o painel de um evento cancelado. Em rascunho, o `SeatService` já devolve a lotação |
| D2 | Confirmados inclui os ingressos que já passaram pelo check-in; Check-ins conta só `CONFIRMED` com check-in | R12, ao pé da letra |
| D3 | Um ingresso estornado que tinha check-in conta só em Estornados: sai de Confirmados, de Check-ins e da Receita | Check-ins é definido como "confirmados que já passaram pelo check-in"; o estornado não é mais confirmado |
| D4 | Recusados e cancelados não aparecem em nenhum número (só deixam de ocupar vaga) | R12 não tem indicador para eles; R05 os tira das vagas ocupadas |
| D5 | Receita = soma de `Ticket.priceCents` dos confirmados, nunca o preço atual do evento; pendentes não entram, nem como "receita prevista" | R03 e R12: preço vigente na compra; "valor pago" só existe no confirmado |
| D6 | Formato: números crus (`3`, `1000`), receita por `shared.Money` (`R$ 350,00`, inclusive `R$ 0,00`) | R12 fixa só o formato monetário; o CX-16 exige `R$ 0,00` |
| D7 | Rótulos exatos e ordem da tabela de R12; título da seção `Painel`; sem texto extra quando não há vendas (os zeros bastam) | AGENTS.md, regra 6 (nomes dos indicadores) |
| D8 | O painel não separa vitrine e API: mostra só a soma | R12 pede os seis números "contando as vendas da vitrine e da API" |
| D9 | Sem rota, página ou API JSON própria do painel, e sem indicadores na lista "Meus eventos": o painel existe só como seção da página de gestão, atualizado ao recarregar | R04 e R12 colocam o painel na página de gestão; PRD 15 dispensa tempo real |

### 5.2 Decisões técnicas

| Decisão | Alternativas consideradas | Motivo |
| ------- | ------------------------- | ------ |
| Uma consulta agregada nativa com `COUNT(*) FILTER (WHERE …)` e `SUM(…) FILTER (WHERE …)`, numa interface `Repository<Ticket, String>` do pacote `dashboard` | Uma contagem por status (cinco consultas); carregar os ingressos e contar em memória; contadores desnormalizados em `events` | Uma ida ao banco, números coerentes entre si (mesmo snapshot), sem migration e sem escrita dupla. `FILTER` é PostgreSQL padrão (a stack é fixa em PostgreSQL 17). A fonte da verdade continua sendo o ingresso (PRD 7) |
| Projeção por interface (`TicketTotals`) com aliases minúsculos de uma palavra e `CAST(... AS bigint)` | Aliases em camelCase; `::bigint`; `JdbcClient` | O PostgreSQL dobra aliases sem aspas para minúsculas, e `::` pode confundir o parser de parâmetros do Hibernate. A projeção do Spring Data mantém o padrão das consultas da F02 e da F03 |
| Vagas disponíveis pelo `SeatService.availableSeats(event)` da F02 | Calcular `capacity − (pending + confirmed)` a partir da consulta agregada | Uma regra só de R05 no sistema: o painel bate com o resumo da página, a vitrine e a API (CX-10), inclusive no cancelado |
| `DashboardService` não verifica dono; a guarda é a da página de gestão (`ManagementPage.render` → `requireOwned` → `404`) | Receber `organizerId` e checar de novo | O painel só existe dentro da página de gestão, que já é guardada pela F02. Duas guardas para a mesma regra poderiam divergir |
| Evento inexistente em `summary` → `IllegalArgumentException` | Devolver zeros; `Optional` | Pela página, o evento sempre existe (passou pela guarda). Um id inexistente é erro de programação e deve falhar cedo |
| Seção com dados prontos (`Map` de valores simples, receita já formatada) | Passar o `DashboardSummary` e formatar no template | `open-in-view=false` (regra 7 da F02); o fragmento não chama serviço. A formatação fica num lugar só, coberta por teste unitário |
| Nenhuma migration (faixa `V600`–`V699` não usada) e nenhuma dependência nova no `pom.xml` | Índice próprio em `tickets` | O esquema completo é da F01. O índice em `tickets(event_id, status)`, recomendado pela F03, também serve ao painel |
| Contrato com compras reais pela vitrine e com `psql` para check-in, vendas da API e cancelamento | Esperar a F04, a F05 e a F07 | Na W4, F04 e F05 estão em branches paralelas e a F07 vem depois. O `psql` usa só transições que os triggers da F01 aceitam (`PUBLISHED → CANCELLED`, `CONFIRMED → REFUNDED`, `PENDING → CANCELLED`, check-in em `CONFIRMED`) e grava códigos no alfabeto de `shared.Ids`, para não quebrar as verificações globais do script da F03 |
| Testes em classes `*Test` (`*IntegrationTest` para integração), rodadas pelo Surefire no `./mvnw verify` | `*IT` com Failsafe | Convenção técnica do AGENTS.md, como na F02 e na F03 |

## 6. Modelo de dados

A F06 não cria tabelas, colunas nem migrations. Só lê.

| Tabela         | Acesso da F06 | Colunas |
| -------------- | ------------- | ------- |
| `tickets`      | só lê         | `event_id` (filtro), `status`, `price_cents`, `checked_in_at`. `channel` não é filtrado (vitrine e API somadas) |
| `events`       | só lê         | O evento inteiro por `EventRepository.findById` (o `SeatService` usa `capacity` e `status`) |
| `payment_jobs` | não acessa    | É da F03 |
| `users`        | não acessa    | O organizador vem da página de gestão (F02) |

Dependências do esquema da F01: colunas acima com esses nomes físicos, status gravado como texto (`'CONFIRMED'`, `'PENDING'`, `'REFUNDED'`…), `price_cents` imutável depois da compra (trigger) e `checked_in_at` preenchido só em ingresso `CONFIRMED`. O ingresso estornado mantém o `checked_in_at` que tinha (a transição `CONFIRMED → REFUNDED` não apaga o registro do check-in; seção 11).

## 7. Rotas e telas

A F06 não cria rotas. O painel é uma seção da página de gestão da F02.

| Método | Rota | Quem acessa | Comportamento |
| ------ | ---- | ----------- | ------------- |
| GET | `/organizador/eventos/{id}` (F02) | organizador dono | `200`, página de gestão com `<section class="secao-gestao" id="secao-painel">` e os seis indicadores (seção 3), em qualquer status do evento (D1). Com as seções das outras features, o painel vem primeiro (ordem `100`; check-in `200`, cancelamento `900`) |
| GET | `/organizador/eventos/{id}` (F02) | outro organizador; id inexistente | `404` com `Evento não encontrado.` (F02), sem `secao-painel` e sem nenhum número do painel |
| GET | `/organizador/eventos/{id}` (F02) | participante | `403` "Acesso negado" (F01) |
| GET | `/organizador/eventos/{id}` (F02) | visitante | `302` para `/entrar` (F01) |

Template: `src/main/resources/templates/dashboard/secao.html` (fragmento `secao`), marcação na seção 3.

## 8. Erros, validações e mensagens exatas

O painel não tem formulário nem entrada de usuário, então não tem validação nem mensagem de erro própria.

| Texto exato | Onde |
| ----------- | ---- |
| `Painel` | título (`<h2>`) da seção (D7) |
| `Confirmados`, `Pendentes`, `Check-ins`, `Vagas disponíveis`, `Receita`, `Estornados` | rótulos (`<dt>`), nesta ordem (R12, AGENTS.md regra 6) |
| `R$ 350,00` (formato) | valor de Receita, por `shared.Money`, com espaço comum (R12) |

Respostas de erro da página (não são da F06): `404` `Evento não encontrado.` (F02) para outro organizador ou id inexistente; `403` (F01) para participante; `302` para `/entrar` (F01) para visitante. Uma exceção em `DashboardSection.model()` derruba a página com `500` (regra 6 da F02), por isso a seção é coberta por testes de integração.

## 9. Concorrência e consistência

- **Somente leitura, sem lock.** O painel não trava o evento nem ingressos: nunca bloqueia compra, edição, check-in ou cancelamento.
- **Fotografia.** A consulta agregada roda numa instrução só, então Confirmados, Pendentes, Check-ins, Receita e Estornados vêm do mesmo snapshot e são coerentes entre si. Vagas disponíveis vem de outra instrução (`SeatService`, na mesma transação `READ COMMITTED` da página). Se uma compra ou uma resposta do gateway for confirmada exatamente entre as duas instruções, a página pode mostrar uma diferença de uma unidade entre as vagas e os outros números; recarregar mostra o estado novo (PRD 15). O resumo da F02 tem a mesma característica.
- **Preço vigente (R03).** A receita depende só de `tickets.price_cents`, gravado pela compra sob o lock do evento e imutável (trigger da F01). Mudar o preço do evento depois não altera a receita já contada.
- **Cache do Hibernate.** `summary` carrega o evento com `findById`, sem lock. Não deve ser chamado numa transação que ainda vai travar o mesmo evento (regra da primeira carga com lock, seção 9 da F02). A seção só roda na transação de leitura da página, onde isso não acontece.
- **Cancelamento (F07).** Como o cancelamento troca evento e ingressos numa transação só, o painel lê o estado antes ou depois dela, nunca no meio: antes, os números do evento publicado; depois, Confirmados 0, Pendentes 0, Check-ins 0, Vagas 0, Receita `R$ 0,00` e Estornados = ex-confirmados (CX-16).

## 10. Estratégia de testes

**Gates** (`./scripts/gates.sh`, em container, `./mvnw verify` com Surefire): classes em `src/test/java/br/com/catraca/dashboard/`.

- Os testes de integração estendem `IntegrationTestBase`, com PostgreSQL real e banco limpo (`DatabaseCleaner`). Usuários vêm de `TestUsers`; eventos, do `EventService` real da F02 (`EventData`) ou de `DomainFixtures`; ingressos, do `PurchaseService` real da F03 (`PurchaseCommand.storefront` e `PurchaseCommand.partner`) ou de `DomainFixtures`.
- Pagamentos resolvidos com `PaymentWorker.processDueJobs(Instant)` e o `AdjustableClock` parado (o worker agendado não alcança os jobs futuros). Check-in e estorno são levados ao banco pelas transições que os triggers aceitam: check-in por `DomainFixtures` ou, se ela não oferecer, por um `UPDATE` de `checked_in_at` num ajudante local (`dashboard.DashboardTestData`, em `src/test`); estorno com o evento `PUBLISHED → CANCELLED` e o ingresso `CONFIRMED → REFUNDED`.
- Web: MockMvc com o Spring Security da F01 e `BrowserSession` (sessão e CSRF reais).

| Classe | Tipo | O que prova |
| ------ | ---- | ----------- |
| `DashboardQueriesIntegrationTest` | integração | Um evento com ingressos em **todos** os status (`PENDING`, `CONFIRMED`, `CONFIRMED` com check-in, `DECLINED`, `CANCELLED`, `REFUNDED`, `REFUNDED` com check-in), com preços diferentes e dos dois canais: cada total bate com a definição da seção 3. Evento sem ingressos → uma linha com zeros. Ingressos de outro evento não entram |
| `DashboardServiceIntegrationTest` | integração | `revenueUsesRecordedPrice` (preço muda pelo `EventService.update` entre compras; a receita soma o preço de cada ingresso, não o atual); `checkinCountsOnlyConfirmed` (check-in em confirmado conta em Confirmados e Check-ins); `refundedWithCheckinIsOnlyRefunded` (estornado com check-in: Check-ins 0, Confirmados 0, Estornados 1, fora da receita); `declinedAndCancelledInNoNumber`; `pendingNotInRevenue` (compra `0003` sem processar: Pendentes 1, receita igual); `countsBothChannels` (vitrine e `PARTNER_API` misturados, criados pelo `PurchaseService`); `availableSeatsMatchesSeatService` (publicado com ingressos, rascunho = lotação, cancelado = 0, sempre igual a `seatService.availableSeats(event)`); `unknownEventFails` (`IllegalArgumentException`) |
| `web.DashboardSectionTest` | unitário | Key `painel`, ordem `100`, template `dashboard/secao`, fragmento `secao`, `appliesTo` verdadeiro em `DRAFT`, `PUBLISHED` e `CANCELLED`; `model()` com os seis valores, números crus e receita `R$ 350,00` / `R$ 0,00` / `R$ 1.234,56` com espaço comum (sem U+00A0) |
| `web.DashboardPageIntegrationTest` | integração web | Dono: `200`, `id="secao-painel"`, os seis `<dt>` na ordem e os seis `<dd>` com os ids e valores exatos, em rascunho (zeros, vagas = lotação), publicado e cancelado (Estornados); organizador B na URL do evento de A: `404` sem `secao-painel`, sem `painel-` e sem os valores; participante `403`; visitante `302` para `/entrar` |
| `DashboardFlowIntegrationTest` | integração (fluxo) | CX-11 de ponta a ponta pelas rotas HTTP reais (`BrowserSession`): A cria e publica evento de lotação 2 a `100,00`; o participante compra com `0001`, `0002` e `0001`; A edita para `150,00` e lotação 3; nova compra `0001` → painel 3, 0, 0, 0, `R$ 350,00`, 0; fase do cartão lento (`0003` sem processar) com Pendentes 1 e receita inalterada. CX-10: vagas do painel = `evento-vagas-disponiveis` do resumo = `available-seats` da vitrine, antes e depois do cancelamento (0) |

**Aceitação** (`scripts/aceitacao/F06.sh`): bash, fim de linha LF, bit de execução commitado, roda em Linux e macOS. Roda do host contra o ambiente subido por `./scripts/up.sh` no modo padrão (atrasos reais do gateway), com `scripts/login.sh`, `scripts/post.sh`, `curl` e `docker compose exec -T db psql -U catraca -d catraca`. URL de `BASE_URL` ou `http://localhost:${APP_PORT:-8080}`. Cria os próprios eventos com sufixo único (pode rodar mais de uma vez sem derrubar o ambiente) e reproduz com asserções os itens `CT-F06-01` a `CT-F06-07` do contrato, imprimindo `ok CT-F06-NN <título>` ou `FALHA CT-F06-NN: <detalhe>` por item; sai com código diferente de 0 se algum falhar. Pode adiantar a compra lenta do CT-F06-05 e verificar outros itens enquanto espera (duração alvo: menos de 2 min). Continua válido depois da W5: só usa transições que os triggers aceitam, com F04, F05 e F07 presentes ou não. É chamado pelo agregador `scripts/aceitacao.sh` (F01) e pelo item `CT-F06-09`.

| Critério  | Gates | Aceitação / contrato |
| --------- | ----- | -------------------- |
| CA-F06-01 | `DashboardQueriesIntegrationTest`, `DashboardServiceIntegrationTest`, `web.DashboardSectionTest`, `web.DashboardPageIntegrationTest` | CT-F06-01, CT-F06-02, CT-F06-03 |
| CA-F06-02 | `DashboardQueriesIntegrationTest`, `DashboardServiceIntegrationTest` (`revenueUsesRecordedPrice`, `refundedWithCheckinIsOnlyRefunded`, `declinedAndCancelledInNoNumber`), `DashboardFlowIntegrationTest` | CT-F06-02, CT-F06-04, CT-F06-05 |
| CA-F06-03 | `DashboardQueriesIntegrationTest`, `DashboardServiceIntegrationTest.countsBothChannels` | CT-F06-03 |
| CA-F06-04 | `web.DashboardPageIntegrationTest` | CT-F06-07 |
| CX-10     | `DashboardServiceIntegrationTest.availableSeatsMatchesSeatService`, `web.DashboardPageIntegrationTest`, `DashboardFlowIntegrationTest` | CT-F06-01, CT-F06-06, CT-F06-07 |
| CX-11     | `DashboardFlowIntegrationTest`, `DashboardServiceIntegrationTest.revenueUsesRecordedPrice`, `pendingNotInRevenue` | CT-F06-04, CT-F06-05 |

## 11. Riscos e pontos de integração

1. **W4 paralela.** F04 e F05 não existem na branch da F06. O painel não depende delas: conta `tickets` de qualquer canal e lê `checked_in_at`. Pressupostos para a integração: a F04 compra só pelo `PurchaseService` (canal `PARTNER_API`) e a F05 registra o check-in só em `checked_in_at` de ingresso `CONFIRMED`, sem outra coluna ou tabela. Os caminhos reais são verificados no contrato da F07 (CX-14, CX-15, CX-16) e no CI-01.
2. **Ordem e keys na página de gestão.** Key `painel` e ordem `100` são as reservadas pela F02; uma key repetida derruba a subida e os gates da segunda PR, não a `main`.
3. **Ids e rótulos são interface.** O contrato da F07 (CX-16) lê `painel-confirmados`, `painel-pendentes`, `painel-checkins`, `painel-vagas-disponiveis`, `painel-receita` e `painel-estornados`. Mudar um deles exige atualizar os contratos da F06 e da F07.
4. **"Vagas disponíveis" aparece duas vezes** na página (resumo da F02, id `evento-vagas-disponiveis`, e painel, id `painel-vagas-disponiveis`), com o mesmo valor (os dois usam o `SeatService`). Testes e contrato leem pelos ids e restringem o rótulo à `secao-painel`.
5. **Trigger de check-in × estorno (F01).** A F06 (testes e contrato) assume que o trigger da F01 aceita `CONFIRMED → REFUNDED` num ingresso com `checked_in_at` preenchido, mantendo o valor (a regra "check-in só em `CONFIRMED`" vale para marcar o check-in). É o mesmo caminho do cancelamento real da F07. Se o trigger recusar, é defeito da F01 a reportar, não a contornar na F06.
6. **`shared.Money`.** O nome exato do método e a garantia de espaço comum vêm da F01; `web.DashboardSectionTest` confere o resultado byte a byte.
7. **SQL nativo não é validado na subida** (`ddl-auto=validate` só confere as entidades). Um nome físico errado só aparece em execução: por isso `DashboardQueriesIntegrationTest` roda já na E1.
8. **Contrato e script usam o banco direto.** `psql -U catraca -d catraca` no serviço `db`; os scripts `login.sh` e `post.sh` com a interface da F01. Os ingressos inseridos como vendas da API usam id `tkt_` + 8 `[a-z0-9]` e código no alfabeto de `shared.Ids`, para não quebrar a verificação global de códigos do script da F03 quando o agregador roda tudo no mesmo banco.
9. **Fotografia entre duas instruções** (seção 9): diferença momentânea de uma unidade sob compras simultâneas é aceita; testes e contrato leem o painel com o sistema parado.

## 12. Questões em aberto

Nenhuma.
