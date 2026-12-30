# Spec F02: Gestão de eventos

| Campo     | Valor                                   |
| --------- | --------------------------------------- |
| Feature   | F02                                     |
| Wave      | W2                                      |
| PRD       | `docs/prd.md`, seção 8.3                |
| Status    | rascunho                                |

## 1. Objetivo

Área do organizador para listar, criar, editar e publicar os próprios eventos, com as validações de R01 e R03, e a página de gestão de cada evento com URL própria (R04). A F02 também entrega os serviços que as features seguintes usam: catálogo de eventos à venda (R02), cálculo de vagas (R05), guarda de propriedade (R13) e o ponto de extensão `ManagementSection`. É por ele que check-in (F05), painel (F06) e cancelamento (F07) entram na página de gestão sem editar arquivos da F02. A F02 não cancela eventos (isso é da F07), mas bloqueia edição e publicação de evento cancelado.

## 2. Critérios cobertos

| Critério  | Resumo                                                                                              | Regras   |
| --------- | --------------------------------------------------------------------------------------------------- | -------- |
| CA-F02-01 | Criar evento com nome, início, local, lotação e preço; lotação não inteira ou < 1 e preço ≤ 0 rejeitados | R01      |
| CA-F02-02 | Data de início no passado rejeitada ao criar e ao editar                                            | R01      |
| CA-F02-03 | Evento nasce rascunho, fora do catálogo; publicado, entra no catálogo                               | R02      |
| CA-F02-04 | Reduzir lotação abaixo das vagas ocupadas é rejeitado; reduzir até elas e aumentar são aceitos      | R03, R05 |
| CA-F02-05 | Mudar o preço não altera o preço gravado nos ingressos existentes                                   | R03      |
| CA-F02-06 | Vagas disponíveis = lotação − (pendentes + confirmados); cancelado → 0                              | R05      |
| CA-F02-07 | Página de gestão com URL própria, onde o organizador edita e publica                               | R04      |
| CA-F02-08 | Lista só com os próprios eventos; URL de gestão de evento alheio não exibe nenhum dado              | R13      |
| CA-F02-09 | Evento cancelado: página sem edição; requisições de edição e publicação rejeitadas                  | R11      |
| CX-01     | Organizador A da seed entra e chega à própria lista; participante e visitante não acessam a área    | R13      |

## 3. Provides (o que esta feature entrega para as outras)

Convenções desta seção:

- Pacotes: `br.com.catraca.events` (serviços, consultas, exceções, entrada de formulário) e `br.com.catraca.events.web` (controllers, ponto de extensão, views).
- `Event`, `EventStatus`, `Ticket` e `TicketStatus` são os tipos da F01 (`br.com.catraca.domain`). `CurrentUser` é `br.com.catraca.identity.CurrentUser`.
- Id de evento: `String` (`evt_...`). Id de usuário: escrito como `Long` nesta spec, que é o tipo esperado de `CurrentUser.id()`. Se a F01 adotar outro tipo, as assinaturas trocam só o tipo desse parâmetro.
- Todas as exceções abaixo estendem `RuntimeException` e ficam em `br.com.catraca.events`.

### F02.P1: `events.EventService`

Lista dos próprios eventos, criação e edição com R01 e R03, publicação, bloqueio de evento cancelado.

```java
package br.com.catraca.events;

@Service
public class EventService {

    /** Fuso do produto (PRD 15). Usado para interpretar e exibir datas. */
    public static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");

    /** Eventos do organizador, em todos os status, ordenados por startsAt crescente e depois por id. */
    @Transactional(readOnly = true)
    public List<Event> listOwned(Long organizerId);

    /** Cria um rascunho a partir do formulário cru. Falha de validação → EventValidationException. */
    @Transactional
    public Event create(Long organizerId, EventForm form);

    /** Mesma regra, com entrada já tipada (fixtures de teste das outras features). */
    @Transactional
    public Event create(Long organizerId, EventData data);

    /**
     * Edita todos os campos. Ordem das verificações, dentro de uma transação:
     * 1) lock + dono (requireOwnedForUpdate) → OrganizerEventNotFoundException;
     * 2) status CANCELLED → EventCancelledException;
     * 3) formatos, R01 e R03 → EventValidationException (todas as violações de uma vez, no máximo uma por campo).
     */
    @Transactional
    public Event update(Long organizerId, String eventId, EventForm form);

    @Transactional
    public Event update(Long organizerId, String eventId, EventData data);

    /**
     * Lock + dono → OrganizerEventNotFoundException. CANCELLED → EventCancelledException.
     * DRAFT → PUBLISHED com publishedAt = clock.instant(). PUBLISHED → sem efeito (publishedAt não muda).
     */
    @Transactional
    public Event publish(Long organizerId, String eventId);
}
```

Tipos de entrada e erros:

```java
package br.com.catraca.events;

/** Formulário cru, como o navegador envia. JavaBean (getters/setters) por causa do th:field. */
public class EventForm {
    private String name;      // texto
    private String startsAt;  // datetime-local: yyyy-MM-dd'T'HH:mm (segundos opcionais)
    private String venue;     // texto
    private String capacity;  // inteiro
    private String price;     // reais: 100 | 100,00 | 100.00
    // getters e setters

    /** Pré-preenchimento da edição: startsAt em America/Sao_Paulo ("2030-12-05T21:00"), price "100,00". */
    public static EventForm of(Event event);
}

public record EventData(String name, Instant startsAt, String venue, int capacity, long priceCents) {}

public record FieldViolation(String field, String message) {}   // field ∈ name, startsAt, venue, capacity, price

public class EventValidationException extends RuntimeException {
    public List<FieldViolation> violations();
}

public class EventCancelledException extends RuntimeException {
    public String eventId();
}
```

Comportamento:

- `create` grava um `Event` com id de `shared.Ids`, `organizerId`, os campos validados, `status = DRAFT`, `publishedAt = null` e `cancelledAt = null`.
- `update` altera `name`, `startsAt`, `venue`, `capacity` e `priceCents` e não toca em `status`, `publishedAt`, `cancelledAt` nem em nenhum ingresso. A edição vale para `DRAFT` e `PUBLISHED`.
- R01 vale ao criar e ao editar: `startsAt` precisa ser estritamente posterior a `clock.instant()`.
- R03: na edição, se `capacity < seatService.occupiedSeats(eventId)` (contado sob o lock do evento), a violação é no campo `capacity`.
- A conversão de texto para valores (preço, data, lotação) e as mensagens estão na seção 8. Ficam em classes internas do pacote (`events.PriceInput`, `events.EventInput`), cobertas por testes unitários.

### F02.P2: `events.EventCatalog`

Catálogo de eventos à venda (R02). O ciclo rascunho → publicado é o `EventService.publish` (F02.P1).

```java
package br.com.catraca.events;

@Service
public class EventCatalog {

    /** Eventos à venda: status PUBLISHED (portanto não cancelados), por startsAt crescente e depois por id. */
    @Transactional(readOnly = true)
    public List<Event> listOnSale();

    /** O evento, se estiver à venda; vazio se não existir, estiver em DRAFT ou CANCELLED. */
    @Transactional(readOnly = true)
    public Optional<Event> findOnSale(String eventId);

    /**
     * Igual a findOnSale, mas lê com lock de escrita (EventRepository.findByIdForUpdate).
     * Exige transação ativa (Propagation.MANDATORY). Feito para a compra (F03.P1):
     * lock → está à venda? → seatService.availableSeats(evento) → cria o ingresso, tudo na mesma transação.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Event> findOnSaleForUpdate(String eventId);

    /** Definição única de "à venda", para quem já tem o evento em mãos. */
    public static boolean isOnSale(Event event);   // event.getStatus() == EventStatus.PUBLISHED
}
```

### F02.P3: `events.SeatService`

Cálculo de vagas (R05). A F03 usa na compra, a F04 na listagem e a F06 no painel.

```java
package br.com.catraca.events;

@Service
public class SeatService {

    /** Vagas ocupadas: ingressos PENDING + CONFIRMED do evento. Evento sem ingressos ou inexistente → 0. */
    @Transactional(readOnly = true)
    public int occupiedSeats(String eventId);

    /** Vagas disponíveis: CANCELLED → 0; senão max(0, capacity − occupiedSeats(event.getId())). */
    @Transactional(readOnly = true)
    public int availableSeats(Event event);

    /** Em lote, para listagens (vitrine, API): id do evento → vagas disponíveis, numa consulta agrupada. */
    @Transactional(readOnly = true)
    public Map<String, Integer> availableSeats(Collection<Event> events);
}
```

- A contagem lê a tabela de ingressos a cada chamada. Não existe contador desnormalizado.
- Fora de lock, o valor é uma fotografia, suficiente para exibição. Para decidir uma compra, chame depois de `findOnSaleForUpdate` (ou `findByIdForUpdate`) na mesma transação (seção 9).
- O `max(0, …)` é defensivo: pela invariante, ocupadas nunca passam da lotação.

### F02.P4: página de gestão e ponto de extensão `events.web.ManagementSection`

**Rota:** `GET /organizador/eventos/{id}` (seção 7). A página mostra o resumo do evento, as ações da F02 (Editar, Publicar) e depois as seções registradas por outras features, em ordem.

**Interface que as outras features implementam:**

```java
package br.com.catraca.events.web;

public interface ManagementSection {

    /** Identificador único e estável, no formato [a-z0-9-]+. Vira o id HTML "secao-{key}". */
    String key();

    /** Posição na página: menor primeiro; empate → ordem alfabética de key. */
    int order();

    /** Template Thymeleaf, sem extensão, relativo a templates/ (ex.: "checkin/secao"). */
    String template();

    /** Nome do th:fragment dentro do template. */
    default String fragment() { return "secao"; }

    /** Se a seção aparece para este evento e este organizador (ex.: cancelamento só em PUBLISHED). */
    default boolean appliesTo(ManagementContext context) { return true; }

    /**
     * Dados da seção. O fragmento lê esses dados na variável local `secao`.
     * Pode conter valores nulos (use HashMap; Map.of não aceita null). Somente leitura: roda em transação readOnly.
     */
    Map<String, Object> model(ManagementContext context);
}

/**
 * event: o evento já verificado como do organizador (requireOwned).
 * organizer: o organizador logado.
 * attributes: cópia somente leitura do model da requisição antes das seções. Inclui flash attributes
 *             de um redirect e atributos postos por quem chamou ManagementPage.render.
 */
public record ManagementContext(Event event, CurrentUser organizer, Map<String, Object> attributes) {}
```

**Infraestrutura da F02 (as outras features usam, não implementam):**

```java
package br.com.catraca.events.web;

/** Registro das seções. Recebe todos os beans ManagementSection. */
@Component
public class ManagementSections {
    /** Valida na subida: key no formato [a-z0-9-]+, key única, template não vazio.
     *  Violação → IllegalStateException e a aplicação não sobe (os gates falham). */
    public ManagementSections(List<ManagementSection> sections);

    /** Seções com appliesTo == true, ordenadas por order() e key(), já com os dados de model(). */
    public List<RenderedSection> render(ManagementContext context);
}

public record RenderedSection(String key, String template, String fragment, Map<String, Object> data) {}

/** Monta a página de gestão. Usado pelo GET da F02 e por POSTs de outras features que queiram
 *  responder com a própria página (ex.: check-in exibindo a mensagem). */
@Component
public class ManagementPage {
    public static final String VIEW = "events/gestao";

    /**
     * 1) organizerEvents.requireOwned(organizer.id(), eventId) → 404 se não for dono;
     * 2) model "event" = resumo do evento (ManagedEventView);
     * 3) ManagementContext com cópia do model atual; model "managementSections" = sections.render(ctx);
     * 4) devolve VIEW.
     * Quem chama define o status HTTP, se não for 200 (ex.: response.setStatus(422)).
     */
    @Transactional(readOnly = true)
    public String render(CurrentUser organizer, String eventId, Model model);
}
```

**Como a página renderiza as seções** (`templates/events/gestao.html`):

```html
<th:block th:each="s : ${managementSections}">
  <section class="secao-gestao" th:id="|secao-${s.key}|" th:with="secao=${s.data}">
    <th:block th:replace="~{${s.template} :: ${s.fragment}}"></th:block>
  </section>
</th:block>
```

A F02 envolve cada fragmento num `<section id="secao-{key}">`, e a seção não precisa de um elemento raiz com id. Template e fragmento vêm de beans (código), nunca de entrada do usuário.

**Regras para quem implementa uma seção (F05, F06, F07):**

1. Crie no **próprio pacote** um `@Component` que implementa `ManagementSection`, e o template em `templates/<pacote>/secao.html`. Não edite nenhum arquivo da F02.
2. Keys e ordens reservadas, para evitar colisão na W4: `painel` (F06) = 100, `checkin` (F05) = 200, `cancelamento` (F07) = 900.
3. Nomes reservados pela F02 no model da página: `event`, `managementSections`, `secao`, `form`. Atributos que outra feature põe no model ou em flash levam o prefixo da sua key (ex.: `checkinMessage`).
4. Formulários dentro da seção usam `th:action`, para o token CSRF entrar automaticamente.
5. A rota POST da seção fica no controller da própria feature (ex.: `POST /organizador/eventos/{id}/checkin`), chama `OrganizerEvents.requireOwned` (direto ou pelo seu serviço) e responde de um destes dois jeitos:
   - PRG: `redirect:/organizador/eventos/{id}` com `RedirectAttributes.addFlashAttribute(...)`. O atributo chega em `context.attributes()` e no model da página.
   - Render direto: `model.addAttribute(...)` e `return managementPage.render(user, id, model)`.
6. Uma exceção em `model()` derruba a página (500). É intencional: falha cedo, coberta pelos testes de cada feature.

**Exemplo completo de seção (ilustrativo: os detalhes reais do check-in são da spec da F05):**

```java
package br.com.catraca.checkin.web;

@Component
class CheckinSection implements ManagementSection {

    @Override public String key() { return "checkin"; }
    @Override public int order() { return 200; }
    @Override public String template() { return "checkin/secao"; }

    @Override
    public Map<String, Object> model(ManagementContext ctx) {
        Map<String, Object> data = new HashMap<>();
        data.put("eventId", ctx.event().getId());
        data.put("cancelled", ctx.event().getStatus() == EventStatus.CANCELLED);
        data.put("message", ctx.attributes().get("checkinMessage")); // flash do POST, pode ser null
        return data;
    }
}
```

```html
<!-- templates/checkin/secao.html -->
<div th:fragment="secao">
  <h2>Check-in</h2>
  <p id="checkin-mensagem" th:if="${secao.message}" th:text="${secao.message}"></p>
  <form th:unless="${secao.cancelled}" method="post"
        th:action="@{/organizador/eventos/{id}/checkin(id=${secao.eventId})}">
    <label>Código <input name="code" required></label>
    <button type="submit">Validar</button>
  </form>
</div>
```

```java
// controller da F05 (esboço), no pacote da F05
@PostMapping("/organizador/eventos/{id}/checkin")
String checkin(@PathVariable String id, @RequestParam String code,
               @AuthenticationPrincipal CurrentUser user, RedirectAttributes flash) {
    CheckinResult result = checkinService.checkin(user.id(), id, code); // requireOwned → 404 se não for dono
    flash.addFlashAttribute("checkinMessage", result.message());
    return "redirect:/organizador/eventos/" + id;
}
```

Teste da seção, na feature dona: abrir `GET /organizador/eventos/{id}` como dono e verificar `id="secao-checkin"` e o formulário com `action="/organizador/eventos/{id}/checkin"`.

### F02.P5: `events.OrganizerEvents`

Guarda de propriedade (R13).

```java
package br.com.catraca.events;

@Service
public class OrganizerEvents {

    /** O evento, se existir e for do organizador; senão OrganizerEventNotFoundException. */
    @Transactional(readOnly = true)
    public Event requireOwned(Long organizerId, String eventId);

    /** Igual, com lock de escrita (EventRepository.findByIdForUpdate). Exige transação ativa (MANDATORY).
     *  A F02 usa na edição e na publicação; a F07 pode usar no cancelamento. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Event requireOwnedForUpdate(Long organizerId, String eventId);
}

/** Evento inexistente ou de outro organizador: os dois casos são indistinguíveis por fora. */
public class OrganizerEventNotFoundException extends RuntimeException {}
```

**Resposta HTTP** (`events.web.EventErrorAdvice`, `@ControllerAdvice` global):

| Exceção                          | Status | View                   | Conteúdo                                                                      |
| -------------------------------- | ------ | ---------------------- | ----------------------------------------------------------------------------- |
| `OrganizerEventNotFoundException` | `404`  | `events/nao-encontrado` | `Evento não encontrado.` e link para `/organizador/eventos`; nenhum dado do evento, nem o id |
| `EventCancelledException`         | `409`  | `events/cancelado`      | `Evento cancelado não pode ser editado nem publicado.` e link para a página de gestão |

Qualquer controller, inclusive os de F05, F06 e F07, que deixe essas exceções propagarem recebe a mesma resposta. A F04 (API JSON) não chama esses métodos.

## 4. Consumes (o que esta feature usa das outras)

| Item   | De  | Nome de referência                                     | Como a F02 usa                                                                                                  |
| ------ | --- | ------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------- |
| F01.P1 | F01 | `scripts/up.sh`, `scripts/gates.sh`, `scripts/login.sh`, `compose.yaml` (serviço `db`) | Contrato (subida, login com cookie jar, `psql` no serviço `db`) e gates com PostgreSQL real          |
| F01.P2 | F01 | `domain.Event`, `domain.EventStatus`, `domain.Ticket`, `domain.TicketStatus` | Entidades lidas e gravadas (só `Event`); `Ticket` só na contagem de vagas                       |
| F01.P2 | F01 | `EventRepository.findByIdForUpdate(id)`                | Leitura com `PESSIMISTIC_WRITE` (`SELECT … FOR UPDATE`) em `requireOwnedForUpdate` e `findOnSaleForUpdate`. Esperado: `Optional<Event>` |
| F01.P2 | F01 | `EventRepository.save(event)`                          | Persistir criação e edição                                                                                       |
| F01.P3 | F01 | `identity.CurrentUser` (id, nome, papel)               | Organizador logado nos controllers (esperado: `@AuthenticationPrincipal CurrentUser user`)                      |
| F01.P3 | F01 | `SecurityFilterChain` web                              | `/organizador/**` só para `ORGANIZER`; CSRF ligado; visitante vai para o login. A F02 não cria regra de segurança |
| F01.P4 | F01 | `identity.SeedRunner`                                  | Organizadores A e B e participante, usados no contrato                                                           |
| F01.P5 | F01 | `templates/layout.html`                                | Todas as páginas da F02 usam o layout, conforme a interface definida na spec da F01. O link "área do organizador" do layout aponta para `/organizador/eventos` |
| F01.P6 | F01 | `shared.Ids`                                           | Id `evt_...` do evento novo                                                                                      |
| F01.P6 | F01 | `shared.Money`                                         | Exibição do preço no formato `R$ 100,00` (espaço comum)                                                          |
| F01.P6 | F01 | bean `Clock`                                           | "Agora" de R01 e `publishedAt`. Testes usam Clock fixo                                                           |

## 5. Decisões técnicas

| Decisão | Alternativas consideradas | Motivo |
| ------- | ------------------------- | ------ |
| Conversão e validação do formulário em código próprio (`events.EventInput`, `events.PriceInput`), chamadas pelo `EventService` | Bean Validation (`@NotBlank`, `@Future`) no formulário | R01 depende do `Clock` e R03 depende do banco, sob lock. A ordem 404 → 409 → 422 precisa ficar num só lugar e as mensagens são exatas. Bean Validation dividiria a regra em dois lugares e exigiria configurar um `ClockProvider` global (território da F01). Os erros ainda chegam ao Thymeleaf pelo `BindingResult` do Spring (`rejectValue`), o que mantém `th:errors` |
| Rejeição de formulário = `422` com o formulário re-renderizado, valores preservados e uma mensagem por campo | `200` com erros; redirect com flash | Com `422`, a rejeição é verificável por curl (`%{http_code}`) sem ambiguidade, o navegador renderiza igual e os valores digitados não se perdem |
| Sucesso de criar, editar e publicar = `302` para `/organizador/eventos/{id}` (PRG, prefixo `redirect:`) | `303`; responder a página direto | Padrão do Spring MVC; evita reenvio do formulário ao recarregar; o id do evento novo sai no `Location` (o contrato o extrai daí) |
| Evento inexistente ou de outro organizador = `404` pela exceção `OrganizerEventNotFoundException` e um `@ControllerAdvice` global | `403`; checagem repetida em cada controller | Com `403`, quem não é dono descobriria que o evento existe (R13: "nenhum dado"). A exceção única dá a mesma resposta em F05, F06 e F07 sem código repetido |
| Evento cancelado = `409` com página própria, inclusive em `GET …/editar` | Redirect para a gestão; `422` | É conflito de estado, não erro de entrada; verificável por curl e distinto da validação |
| Preço: regex `^-?\d+([.,]\d{1,2})?$` e conversão por `BigDecimal` para centavos (`long`) | `NumberFormat` pt-BR | Em pt-BR, `NumberFormat` leria `100.00` como dez mil (ponto de milhar). A regex aceita exatamente `100`, `100,00` e `100.00` e é testável |
| Data: `LocalDateTime.parse` (ISO, segundos opcionais) → `atZone(America/Sao_Paulo)` → `Instant`; exibição `dd/MM/yyyy HH:mm` em São Paulo | Usar o fuso do servidor ou do `Clock` | O PRD fixa `America/Sao_Paulo`; o container pode estar em UTC |
| R03 com lock pessimista: `requireOwnedForUpdate` (via `findByIdForUpdate`) antes de contar as vagas | `@Version` otimista; isolamento `SERIALIZABLE` | É o mesmo lock da compra (F03) e do cancelamento, o que serializa os três sem retry. Optimistic falharia sob compras simultâneas, e `SERIALIZABLE` exigiria retry em todo lugar |
| Vagas contadas na tabela de ingressos (`count` por status), com a consulta no pacote da F02 | Contador `occupied_seats` em `events` | Sem migration nem escrita dupla; a fonte da verdade é o ingresso (PRD 7). Eventos pequenos, consulta barata |
| `ManagementSection` como beans + fragmento dinâmico `~{${template} :: ${fragment}}` | Cada feature editar `gestao.html`; lista fixa de `th:insert` | Na W4, três features entram em paralelo sem tocar o mesmo arquivo (PRD 10). A key única é validada na subida |
| Dados da seção como `Map<String, Object>` na variável `secao` | Tipo genérico por seção | Sem genéricos no template; SpEL acessa mapa por `secao.chave` |
| `EventForm` como classe JavaBean | `record` | `th:field` usa o `BeanWrapper` do Spring, que precisa de getters/setters |
| Publicar evento já publicado = sem efeito (`302`, `publishedAt` mantido) | `409` | Clique duplo ou reenvio não é erro do usuário; o estado final é o pedido |
| Repositórios novos no pacote da F02 (`events.OrganizerEventQueries`, `events.TicketCountQueries`, `extends Repository<…>`, consultas derivadas como `countByEventIdAndStatusIn`) | Acrescentar métodos ao `EventRepository` da F01 | AGENTS.md, regra 9: consultas novas no pacote da própria feature. As consultas derivadas resolvem `eventId`/`organizerId` como coluna ou como `event.id`/`organizer.id`, qualquer que seja o mapeamento da F01 |
| Nomes dos testes terminam em `Test` | `*IT` | O Surefire roda `*Test` por padrão, seja qual for a configuração de Failsafe da F01 |

## 6. Modelo de dados

A F02 não cria migration. Ela usa o esquema completo da F01 (PRD seção 7):

| Tabela    | Acesso da F02 | Colunas |
| --------- | ------------- | ------- |
| `events`  | insere, lê, altera | Insere `id`, `organizer_id`, `name`, `starts_at`, `venue`, `capacity`, `price_cents`, `status = 'DRAFT'`. Altera `name`, `starts_at`, `venue`, `capacity`, `price_cents` (edição) e `status = 'PUBLISHED'` com `published_at` (publicação). **Nunca** grava `cancelled_at` nem `status = 'CANCELLED'` (F07) |
| `tickets` | só lê         | `event_id`, `status` (contagem `PENDING` + `CONFIRMED`). **Nunca** altera ingresso: `price_cents` fica intacto (R03) |
| `users`   | não acessa diretamente | O organizador vem de `CurrentUser` |

Nomes físicos assumidos no contrato: tabelas `events` e `tickets`, colunas em snake_case, enums gravados como texto (`'DRAFT'`, `'PENDING'`…) e `starts_at` como `timestamptz`.

## 7. Rotas e telas

Todas as rotas exigem papel `ORGANIZER` (regra da F01). Visitante vai para o login (`302`); participante recebe `403`.

| Método | Rota                                  | Quem acessa              | Comportamento |
| ------ | ------------------------------------- | ------------------------ | ------------- |
| GET    | `/organizador/eventos`                | organizador              | `200`, lista "Meus eventos" só com os eventos do organizador logado |
| GET    | `/organizador/eventos/novo`           | organizador              | `200`, formulário vazio |
| POST   | `/organizador/eventos`                | organizador              | Válido: cria rascunho, `302` → `/organizador/eventos/{id}`. Inválido: `422` com o formulário e as mensagens |
| GET    | `/organizador/eventos/{id}`           | organizador dono         | `200`, página de gestão (R04). Não dono ou inexistente: `404` |
| GET    | `/organizador/eventos/{id}/editar`    | organizador dono         | `200`, formulário pré-preenchido. `404` / `409` (cancelado) |
| POST   | `/organizador/eventos/{id}/editar`    | organizador dono         | Válido: `302` → `/organizador/eventos/{id}`. `404` → `409` → `422`, nessa ordem |
| POST   | `/organizador/eventos/{id}/publicar`  | organizador dono         | `302` → `/organizador/eventos/{id}` (rascunho vira publicado; publicado fica igual). `404` / `409` |

Rotas das outras features na mesma área (não são da F02): `POST /organizador/eventos/{id}/checkin` (F05) e `POST /organizador/eventos/{id}/cancelar` (F07).

Todos os formulários são `method="post"` com `th:action`, e o Spring Security injeta `<input type="hidden" name="_csrf" value="…">`. Os campos do formulário de evento são `name`, `startsAt`, `venue`, `capacity` e `price`.

**Templates** (`src/main/resources/templates/events/`): `lista.html`, `form.html` (criar e editar), `gestao.html`, `nao-encontrado.html`, `cancelado.html`.

**Lista** (`lista.html`):

```html
<h1>Meus eventos</h1>
<a id="acao-novo-evento" href="/organizador/eventos/novo">Novo evento</a>
<table id="lista-eventos">
  <tr data-evento-id="evt_…">
    <td><a href="/organizador/eventos/evt_…">Nome</a></td>
    <td>05/12/2030 21:00</td> <td>Local</td> <td>rascunho</td>
  </tr>
</table>
<p id="lista-vazia">Você ainda não tem eventos.</p>   <!-- só quando a lista está vazia -->
```

**Formulário** (`form.html`): título `Novo evento` ou `Editar evento`. Campos: `name` (texto), `startsAt` (`datetime-local`), `venue` (texto), `capacity` (`number`, `min=1`, `step=1`) e `price` (texto, `inputmode="decimal"`, aceita vírgula). O erro de cada campo aparece em `<p class="erro" id="erro-{campo}">mensagem</p>`. Na edição, os valores vêm de `EventForm.of(evento)`, com `startsAt` = `2030-12-05T21:00` e `price` = `100,00`.

**Página de gestão** (`gestao.html`):

```html
<h1 id="evento-nome">Jazz no Porão</h1>
<dl id="evento-resumo">
  <dt>Status</dt>            <dd id="evento-status">rascunho</dd>
  <dt>Início</dt>            <dd id="evento-inicio">05/12/2030 21:00</dd>
  <dt>Local</dt>             <dd id="evento-local">Porão</dd>
  <dt>Lotação</dt>           <dd id="evento-lotacao">5</dd>
  <dt>Preço</dt>             <dd id="evento-preco">R$ 100,00</dd>
  <dt>Vagas ocupadas</dt>    <dd id="evento-vagas-ocupadas">0</dd>
  <dt>Vagas disponíveis</dt> <dd id="evento-vagas-disponiveis">5</dd>
</dl>
<div id="evento-acoes">
  <a id="acao-editar" href="/organizador/eventos/{id}/editar">Editar</a>                        <!-- status ≠ CANCELLED -->
  <form id="acao-publicar" method="post" action="/organizador/eventos/{id}/publicar">…</form>  <!-- só DRAFT -->
</div>
<section class="secao-gestao" id="secao-{key}">…</section>                                     <!-- uma por seção registrada -->
```

Rótulos de status do evento: `DRAFT` → `rascunho`, `PUBLISHED` → `publicado`, `CANCELLED` → `cancelado`.

## 8. Erros, validações e mensagens exatas

**Normalização:** todos os campos passam por `trim`. Cada campo mostra no máximo uma mensagem: a da primeira regra que falhar, na ordem da tabela.

| Campo      | Regra (em ordem)                                                         | Mensagem exata |
| ---------- | ------------------------------------------------------------------------ | -------------- |
| `name`     | vazio                                                                    | `Informe o nome do evento.` |
| `name`     | mais de 120 caracteres                                                   | `O nome deve ter no máximo 120 caracteres.` |
| `startsAt` | vazio                                                                    | `Informe a data e hora de início.` |
| `startsAt` | não é `yyyy-MM-ddTHH:mm` (segundos opcionais) válido                     | `Data e hora de início inválidas.` |
| `startsAt` | interpretado em `America/Sao_Paulo`, não é posterior a `clock.instant()` | `A data de início precisa estar no futuro.` |
| `venue`    | vazio                                                                    | `Informe o local do evento.` |
| `venue`    | mais de 120 caracteres                                                   | `O local deve ter no máximo 120 caracteres.` |
| `capacity` | vazio, não casa `^-?\d+$` (ex.: `2.5`, `abc`) ou menor que 1             | `A lotação deve ser um número inteiro maior ou igual a 1.` |
| `capacity` | maior que 1.000.000                                                      | `A lotação deve ser no máximo 1.000.000.` |
| `capacity` | (só edição) menor que as vagas ocupadas N, contadas sob lock (R03)       | `A lotação não pode ficar menor que as vagas ocupadas (N).` |
| `price`    | vazio ou não casa `^-?\d+([.,]\d{1,2})?$`                                | `Informe o preço em reais, como 100, 100,00 ou 100.00.` |
| `price`    | menor ou igual a zero                                                    | `O preço deve ser maior que zero.` |
| `price`    | maior que R$ 1.000.000,00                                                | `O preço deve ser no máximo R$ 1.000.000,00.` |

Conversões:

- Preço: troca `,` por `.`, `new BigDecimal(…)`, `movePointRight(2)`, `longValueExact()`. Exemplos: `100` → 10000, `100,00` → 10000, `100.00` → 10000, `99,9` → 9990. A lotação é lida como `BigInteger` antes da faixa, para não estourar com valores enormes.
- Data: `2030-12-05T21:00` → `2030-12-06T00:00:00Z`. Igual a "agora" não é futuro.

Respostas:

| Situação                                   | Status | Corpo |
| ------------------------------------------ | ------ | ----- |
| Formulário inválido (criar ou editar)      | `422`  | Formulário com os valores digitados e `<p class="erro" id="erro-{campo}">` |
| Evento inexistente ou de outro organizador | `404`  | `events/nao-encontrado`: `Evento não encontrado.`, sem nenhum dado do evento |
| Editar ou publicar evento cancelado        | `409`  | `events/cancelado`: `Evento cancelado não pode ser editado nem publicado.` |
| POST sem token CSRF                        | `403`  | Comportamento do Spring Security (F01) |

O Thymeleaf (`th:text`) só escapa `& < > " '`, então acentos saem em UTF-8 e as mensagens são encontradas por `grep -F`. As mensagens não usam aspas nem apóstrofos.

## 9. Concorrência e consistência

- **Edição e publicação:** uma transação por requisição. A **primeira** leitura do evento é `requireOwnedForUpdate` (`SELECT … FOR UPDATE`). Sob o lock acontecem a checagem de dono, o status, as validações, a contagem de vagas (R03) e a gravação. O lock é solto no commit.
- **Edição × compra (F03):** a compra pega o mesmo lock (`findOnSaleForUpdate` / `findByIdForUpdate`) antes de contar as vagas e inserir o ingresso, e as duas operações ficam serializadas. Se a compra comitar antes, a contagem da edição, feita depois de obter o lock, enxerga o ingresso novo: em `READ COMMITTED`, cada comando vê o que foi comitado antes de começar. Se a edição comitar antes, a compra vê a lotação nova. Em nenhum dos dois casos as vagas ocupadas passam da lotação.
- **Edição/publicação × cancelamento (F07):** o status é lido sob o lock. Depois de comitado o cancelamento, editar e publicar dão `409`. A F07 deve cancelar com `requireOwnedForUpdate`.
- **Cache de primeiro nível do Hibernate:** se o evento já foi carregado sem lock na mesma transação, a consulta com lock devolve a instância gerenciada sem atualizar os campos. Regra para F02, F03 e F07: na transação que decide, a leitura com lock é a primeira carga do evento.
- **Publicação repetida:** idempotente sob lock (`publishedAt` não muda).
- **Leituras de exibição** (lista, página de gestão, catálogo, vagas na vitrine) não usam lock: são fotografias.
- **Preço (R03):** a F02 nunca escreve em `tickets`. O preço vigente é lido pela compra sob o mesmo lock.

## 10. Estratégia de testes

Infraestrutura:

- Integração com PostgreSQL real do perfil de gates do compose (F01), sem banco em memória.
- `Clock` fixo em `2026-12-30T12:00:00-03:00` (override do bean com `@TestBean` ou o mecanismo de teste da F01).
- MockMvc (`MockMvcTester`) com Spring Security ativo. Autenticação pelo mecanismo de teste da F01 para `CurrentUser`; organizadores e participante criados pelo próprio teste.

Testes da F02 (`src/test/java/br/com/catraca/events/…`):

| Classe | Tipo | O que prova |
| ------ | ---- | ----------- |
| `PriceInputTest` | unitário | `100`, `100,00`, `100.00`, `99,9`; rejeita `0`, `0,00`, `-10`, `abc`, `1.000,00`, `10,001`; limite R$ 1.000.000,00; formatação `100,00` para edição |
| `EventInputTest` | unitário | Cada mensagem da seção 8; uma mensagem por campo; fronteira de R01 com Clock fixo (agora → rejeita, +1 min → aceita); segundos opcionais; `2030-12-05T21:00` → `2030-12-06T00:00Z` |
| `SeatServiceIntegrationTest` | integração | Cada status de ingresso (só `PENDING` e `CONFIRMED` contam); disponíveis = lotação − ocupadas; cancelado → 0; sem ingressos → lotação; versão em lote |
| `EventCatalogIntegrationTest` | integração | Rascunho fora; publicado dentro; cancelado fora; ordem por `startsAt`; `findOnSale` vazio para rascunho, cancelado e inexistente; `findOnSaleForUpdate` sem transação → `IllegalTransactionStateException` |
| `OrganizerEventsIntegrationTest` | integração | Dono passa; outro organizador e inexistente → `OrganizerEventNotFoundException`; `requireOwnedForUpdate` exige transação |
| `EventServiceIntegrationTest` | integração | Cria `DRAFT` com `publishedAt` nulo; R01 em create e update (também em evento publicado); R03 abaixo/igual/acima; preço muda e `Ticket.priceCents` fica intacto; publish (`publishedAt` = Clock, segunda vez sem efeito); update/publish em `CANCELLED` → exceção e nada muda; ordem 404 → 409 → 422 |
| `CapacityLockConcurrencyTest` | concorrência | (a) Uma "compra" simulada segura o lock e insere um ingresso; a edição para lotação = ocupadas antigas fica bloqueada (verificado em `pg_stat_activity`, sem sleep fixo) e, depois do commit, é rejeitada com o N novo. (b) A edição segura o lock; a "compra" fica bloqueada e enxerga a lotação nova. (c) 20 rodadas intercaladas de edições e compras: ocupadas ≤ lotação em todas |
| `ManagementSectionsTest` | unitário | Ordenação por `order` e `key`; key duplicada → `IllegalStateException`; key fora de `[a-z0-9-]+` → `IllegalStateException`; `appliesTo` falso omite a seção |
| `ManagementSectionIntegrationTest` | integração | Duas seções só de teste (`src/test`, ordens 200 e 100) aparecem na página em ordem, dentro de `secao-{key}`, recebem evento e organizador, leem flash attribute e atributo posto por quem chama `ManagementPage.render` |
| `EventErrorAdviceIntegrationTest` | integração | Controller só de teste que lança as exceções: `404` sem dados e `409` com a mensagem exata |
| `EventPagesIntegrationTest` | integração web | Todas as rotas da seção 7: `302` + `Location`, `422` + mensagens e valores preservados, ids da página de gestão, links e formulário de publicar por status, edição pré-preenchida, `404` sem dados para B, `409` em cancelado, lista só própria, CX-01 (participante `403`, visitante para o login, POST sem CSRF `403`) |

Critério → testes:

| Critério  | Testes |
| --------- | ------ |
| CA-F02-01 | `PriceInputTest`, `EventInputTest`, `EventServiceIntegrationTest`, `EventPagesIntegrationTest` |
| CA-F02-02 | `EventInputTest`, `EventServiceIntegrationTest`, `EventPagesIntegrationTest` |
| CA-F02-03 | `EventServiceIntegrationTest`, `EventCatalogIntegrationTest` |
| CA-F02-04 | `EventServiceIntegrationTest`, `CapacityLockConcurrencyTest` |
| CA-F02-05 | `EventServiceIntegrationTest` |
| CA-F02-06 | `SeatServiceIntegrationTest`, `EventPagesIntegrationTest` |
| CA-F02-07 | `EventPagesIntegrationTest`, `ManagementSectionsTest`, `ManagementSectionIntegrationTest` |
| CA-F02-08 | `OrganizerEventsIntegrationTest`, `EventErrorAdviceIntegrationTest`, `EventPagesIntegrationTest` |
| CA-F02-09 | `EventServiceIntegrationTest`, `EventPagesIntegrationTest` |
| CX-01     | `EventPagesIntegrationTest` |

## 11. Riscos e pontos de integração

1. **Alinhamento com a spec da F01, escrita em paralelo.** A F02 assume os itens abaixo. Se a F01 decidir diferente, ajuste esta spec e o contrato antes de implementar:
   - tipo do id de usuário (`Long`) e como `CurrentUser` chega ao controller (`@AuthenticationPrincipal`);
   - API da entidade `Event`: construtor/fábrica e setters ou métodos de domínio, e quem gera o id (`shared.Ids`);
   - `findByIdForUpdate` devolvendo `Optional<Event>`;
   - nomes físicos (`events`, `tickets`, snake_case), enums como texto, `starts_at` `timestamptz`, colunas obrigatórias de `tickets` (o contrato insere ingressos direto no banco);
   - tamanho das colunas `name`/`venue` ≥ 120;
   - `shared.Money` com espaço comum (o `NumberFormat` pt-BR usa espaço não separável);
   - `server.servlet.session.tracking-modes=cookie` (sem `;jsessionid` nas URLs);
   - visitante → `302` para o login e participante → `403` em `/organizador/**`;
   - interface do `scripts/login.sh` (`<email> <senha> <cookie-jar>`);
   - saída do `gates.sh` com as linhas por classe do Surefire;
   - convenção de nomes de testes e o mecanismo de autenticação em testes.
2. **Fragmento com expressão dinâmica** (`~{${s.template} :: ${s.fragment}}`): validado logo na etapa E6 pelo `ManagementSectionIntegrationTest`. Se o modo restrito do Thymeleaf 3.1 bloquear, a alternativa é pré-processamento (`~{__${s.template}__ :: __${s.fragment}__}`), já que os valores vêm de beans.
3. **W4 paralela:** a key única é validada na subida e as ordens estão reservadas (seção 3). Cada feature cria só arquivos no próprio pacote e em `templates/<pacote>/`. Um conflito de key derruba os gates da segunda PR, não a `main`.
4. **Seção com defeito derruba a página.** É escolha consciente (falha cedo); cada feature testa a própria seção.
5. **Lock e cache do Hibernate** (seção 9): F03 e F07 precisam seguir a regra da primeira carga com lock.
6. **N+1 nas listagens:** a vitrine e a API devem usar `SeatService.availableSeats(Collection<Event>)`.
7. **Advice global:** captura só as duas exceções da F02. A F04 não as lança.
8. **Eventos com data passada continuam à venda** se publicados (o PRD não filtra): ver questão 2.

## 12. Questões em aberto

1. **Edição de evento cuja data de início já passou.** O formulário sempre reenvia a data, e R01 exige data futura ao editar. Na leitura literal, um evento que já aconteceu não pode mais ter nenhum campo editado (nem preço, nem lotação). *Proposta:* aplicar R01 literalmente: toda edição valida `startsAt` contra o Clock, mesmo sem mudança de data, com a mensagem `A data de início precisa estar no futuro.`
2. **Publicação e catálogo de eventos com data passada.** R01 só fala de criar e editar, e R02 define o catálogo como "publicado e não cancelado". *Proposta:* seguir o PRD literalmente, sem validar data ao publicar e sem filtrar eventos passados do catálogo (vitrine e API). Fica registrado como evolução.
3. **Campos editáveis depois de publicado.** R03 deixa claro que lotação e preço mudam com o evento à venda; o PRD não restringe nome, data e local. *Proposta:* todos os campos editáveis em `DRAFT` e `PUBLISHED`; só `CANCELLED` bloqueia.
4. **Limites e formatos de entrada** (o PRD só fixa mínimos). *Proposta:* nome e local com até 120 caracteres; lotação até 1.000.000; preço até R$ 1.000.000,00, com no máximo 2 casas decimais e sem separador de milhar (`1.000,00` é rejeitado com a mensagem de formato). Mensagens na seção 8.
5. **Vagas no resumo da página de gestão.** A F02 mostra "Vagas ocupadas" e "Vagas disponíveis" no resumo, o que torna CA-F02-06 verificável na W2. Quando o painel da F06 entrar, "Vagas disponíveis" aparece duas vezes na página, com o mesmo valor, porque ambos usam o `SeatService`. *Proposta:* manter no resumo, com ids próprios (`evento-vagas-*`), sem colidir com o painel.
6. **Rótulos e lista "Meus eventos".** *Proposta:* rótulos `rascunho`, `publicado` e `cancelado` (minúsculos, como os de ingresso no PRD 3); a lista mostra eventos de todos os status, por data de início crescente, com o texto `Você ainda não tem eventos.` quando vazia.
