# Spec F02: Gestão de eventos

| Campo     | Valor                                   |
| --------- | --------------------------------------- |
| Feature   | F02                                     |
| Wave      | W2                                      |
| PRD       | `docs/prd.md` (versão 1.1), seção 8.3   |
| Status    | aprovada                                |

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
- `Event`, `EventStatus`, `Ticket` e `TicketStatus` são os tipos da F01 (`br.com.catraca.domain`). As entidades não têm associações JPA: `Event.organizerId` (`Long`) e `Ticket.eventId` (`String`) são ids simples.
- Id de evento: `String` no formato `evt_` + 8 caracteres `[a-z0-9]`, gerado na aplicação por `shared.Ids`. Id de usuário: `Long` (AGENTS.md, Convenções técnicas).
- `CurrentUser` é `br.com.catraca.identity.CurrentUser`, o próprio principal do Spring Security, com `id`, `name`, `email` e `role`. Nos controllers: `@AuthenticationPrincipal CurrentUser user`. Nas views, o mesmo objeto chega pelo `@ControllerAdvice` da F01.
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
    /** Público: a F07 lança a mesma exceção ao tentar cancelar um evento já cancelado (mesmo 409 e mesma view). */
    public EventCancelledException(String eventId);
    public String eventId();
}
```

Comportamento:

- `create` grava um `Event` com id de `shared.Ids`, `organizerId`, os campos validados, `status = DRAFT`, `publishedAt = null` e `cancelledAt = null`.
- `update` altera `name`, `startsAt`, `venue`, `capacity` e `priceCents` e não toca em `status`, `publishedAt`, `cancelledAt` nem em nenhum ingresso. Todos os campos são editáveis em `DRAFT` e `PUBLISHED`; só `CANCELLED` bloqueia (decisão D3, seção 5).
- R01 vale ao criar e em **toda** edição: `startsAt` precisa ser estritamente posterior a `clock.instant()`, mesmo quando a data enviada é a já gravada. Um evento cuja data já passou não aceita mais nenhuma edição (decisão D1).
- `publish` não valida a data: um rascunho com data passada pode ser publicado (decisão D2).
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

- "Publicado e não cancelado" (R02) é `status = PUBLISHED`: os triggers da F01 só deixam um evento sair de `PUBLISHED` para `CANCELLED` (seção 6).
- O catálogo não filtra por data: um evento publicado continua à venda depois da data de início (decisão D2).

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
     * Com open-in-view=false, a renderização acontece fora da transação: devolva dados prontos (valores simples ou DTOs).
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
3. Nomes reservados pela F02 no model da página: `event`, `managementSections`, `secao`, `form`. O atributo global com o `CurrentUser`, posto pelo advice da F01, também não pode ser reutilizado. Atributos que outra feature põe no model ou em flash levam o prefixo da sua key (ex.: `checkinMessage`).
4. Formulários dentro da seção usam `th:action`, para o token CSRF entrar automaticamente.
5. A rota POST da seção fica no controller da própria feature (ex.: `POST /organizador/eventos/{id}/checkin`), chama `OrganizerEvents.requireOwned` (direto ou pelo seu serviço) e responde de um destes dois jeitos:
   - PRG: `redirect:/organizador/eventos/{id}` com `RedirectAttributes.addFlashAttribute(...)`. O atributo chega em `context.attributes()` e no model da página.
   - Render direto: `model.addAttribute(...)` e `return managementPage.render(user, id, model)`.
6. Uma exceção em `model()` derruba a página (500). É intencional: falha cedo, coberta pelos testes de cada feature.
7. `spring.jpa.open-in-view=false` (F01): tudo o que o fragmento exibe sai pronto de `model()`. O fragmento não chama serviço nem dispara consulta.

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

As duas views usam o `layout.html`. Views de `@ExceptionHandler` não passam pelos `@ModelAttribute` do advice da F01, então os handlers do `EventErrorAdvice` recebem `@AuthenticationPrincipal CurrentUser user` e o põem no model com o mesmo nome de atributo usado pela F01. Assim o layout mostra a navegação do organizador logado também nas páginas de erro.

## 4. Consumes (o que esta feature usa das outras)

Conforme o PRD 1.1 (seção 8.3), a F02 consome F01.P2, F01.P3, F01.P5 e F01.P6, e usa como infraestrutura F01.P1 e F01.P4 (PRD 8.1, "Infraestrutura transversal").

| Item   | De  | Nome de referência                                     | Como a F02 usa                                                                                                  |
| ------ | --- | ------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------- |
| F01.P1 (infraestrutura) | F01 | `scripts/up.sh`, `scripts/gates.sh`, `compose.yaml` (serviço `db`) | Subida do ambiente do contrato, gates com PostgreSQL real e `psql` no serviço `db` para inserir ingressos e simular o cancelamento |
| F01.P1 (infraestrutura) | F01 | `scripts/login.sh <email> <senha> <cookiejar>`, `scripts/csrf.sh <cookiejar>`, `scripts/post.sh <cookiejar> <caminho> [campo=valor...]` | No contrato: `login.sh` recria o cookie jar autenticado; `post.sh` faz o POST com o token CSRF (obtido por `csrf.sh` em `GET /csrf`) e imprime `HTTP <código>`, `Location: <url>` e o corpo |
| F01.P1 (infraestrutura) | F01 | Saída do `gates.sh`                                    | Linhas do Surefire por classe no log; o contrato confere as classes `*Test` da F02 (CT-F02-13)                  |
| F01.P2 | F01 | `domain.Event`, `domain.EventStatus`, `domain.Ticket`, `domain.TicketStatus` | Entidades sem associações JPA (`organizerId` `Long`, `eventId` `String`). A F02 grava só `Event`; `Ticket` só na contagem de vagas. `ddl-auto=validate` e `open-in-view=false` |
| F01.P2 | F01 | `EventRepository.findByIdForUpdate(id)` → `Optional<Event>` | Leitura com `PESSIMISTIC_WRITE` (`SELECT … FOR UPDATE`) em `requireOwnedForUpdate` e `findOnSaleForUpdate`, sempre como primeira carga do evento na transação |
| F01.P2 | F01 | `EventRepository.save(event)`                          | Persistir criação e edição                                                                                       |
| F01.P2 | F01 | Triggers de guarda no banco                            | Segunda linha de defesa das transições de evento e de ingresso (seção 6)                                         |
| F01.P3 | F01 | `identity.CurrentUser` (`id`, `name`, `email`, `role`) | Principal do Spring Security: `@AuthenticationPrincipal CurrentUser user` nos controllers. O mesmo objeto vai para as views pelo `@ControllerAdvice` da F01 |
| F01.P3 | F01 | `SecurityFilterChain` web                              | `/organizador/**` só para `ORGANIZER`; CSRF ligado; sessão só por cookie. Visitante → `302` para `/entrar` (volta à página pedida depois do login); participante → `403` com a página "Acesso negado". A F02 não cria regra de segurança |
| F01.P4 (infraestrutura) | F01 | `identity.SeedRunner`                     | Organizadores A e B e participante, usados no contrato                                                           |
| F01.P5 | F01 | `templates/layout.html` e página `/organizador`        | Todas as páginas da F02 usam o layout. O link "Área do organizador" do layout leva a `/organizador` (página da F01), que tem o link "Meus eventos" para `/organizador/eventos`. A F02 não edita esses arquivos |
| F01.P6 | F01 | `shared.Ids`                                           | Id `evt_` + 8 caracteres `[a-z0-9]` do evento novo                                                               |
| F01.P6 | F01 | `shared.Money`                                         | Exibição do preço no formato `R$ 100,00` (espaço comum)                                                          |
| F01.P6 | F01 | bean `Clock`                                           | "Agora" de R01 e `publishedAt`. Nos testes, `AdjustableClock`                                                    |
| `testsupport` (AGENTS.md, regra 11) | F01 | `br.com.catraca.testsupport`: `IntegrationTestBase`, `DatabaseCleaner`, `TestUsers`, `AdjustableClock`, `DomainFixtures`, `BrowserSession` | Base de todos os testes de integração da F02, sem editar o pacote (seção 10)                     |

## 5. Decisões técnicas

**Decisões de produto** (pontos que o PRD deixa em aberto; aprovadas):

| Decisão | Alternativas consideradas | Motivo |
| ------- | ------------------------- | ------ |
| **D1.** R01 ao pé da letra na edição: toda edição valida que `startsAt` está no futuro, mesmo sem mudança de data, com a mensagem `A data de início precisa estar no futuro.` Um evento cuja data já passou não aceita mais nenhuma edição (nem de preço ou lotação) | Validar a data só quando ela muda; liberar preço e lotação de eventos passados | R01 diz "ao criar e ao editar". O formulário sempre reenvia a data, e comparar com o valor gravado criaria uma regra que o PRD não tem |
| **D2.** A publicação não valida a data, e o catálogo não filtra eventos passados | Rejeitar a publicação de evento passado; filtrar `startsAt > agora` no catálogo | R01 só fala de criar e editar; R02 define o catálogo como "publicado e não cancelado". Filtro por data fica registrado como evolução (seção 11) |
| **D3.** Todos os campos são editáveis em `DRAFT` e `PUBLISHED`; só `CANCELLED` bloqueia | Travar nome, data e local depois de publicado | R03 prevê mudar lotação e preço com o evento à venda; o PRD não restringe os demais campos, e R11 só bloqueia o cancelado |
| **D4.** Limites: nome e local com até 120 caracteres; lotação até 1.000.000; preço até R$ 1.000.000,00, com no máximo 2 casas decimais e sem separador de milhar (`1.000,00` é rejeitado pela regra de formato). Mensagens na seção 8 | Só os mínimos do PRD | Evita estouro de coluna e de `int`/`long`, e cada rejeição tem mensagem exata, verificável por curl. `1.000,00` é ambíguo entre milhar e decimal |
| **D5.** O resumo da página de gestão mostra "Vagas ocupadas" e "Vagas disponíveis", com ids `evento-vagas-ocupadas` e `evento-vagas-disponiveis` | Deixar as vagas só para o painel da F06 | Torna CA-F02-06 verificável já na W2. Os ids próprios não colidem com o painel; os dois usam o `SeatService` e mostram o mesmo valor |
| **D6.** Rótulos de status do evento: `rascunho`, `publicado` e `cancelado`. "Meus eventos" lista todos os status, por data de início crescente (desempate por id), e mostra `Você ainda não tem eventos.` quando a lista está vazia | Esconder cancelados; ordenar por criação | Minúsculos, como os rótulos de ingresso (PRD 3). O organizador precisa chegar à página de gestão de um evento cancelado |
| **D7.** "Publicado e não cancelado" (R02) = `status = PUBLISHED` | Conferir também `cancelledAt` | Os triggers da F01 só permitem `PUBLISHED → CANCELLED`, e um cancelado não volta: `PUBLISHED` já implica não cancelado |

**Decisões de implementação:**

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
| Repositórios novos no pacote da F02: `events.OrganizerEventQueries extends Repository<Event, String>` (`findByOrganizerIdOrderByStartsAtAscIdAsc`, `findByStatusOrderByStartsAtAscIdAsc`, `findByIdAndStatus`) e `events.TicketCountQueries extends Repository<Ticket, String>` (`countByEventIdAndStatusIn` e uma consulta JPQL agrupada por `eventId` para o lote) | Acrescentar métodos ao `EventRepository` da F01 | AGENTS.md, regra 9: consultas novas no pacote da própria feature. Como as entidades guardam ids simples (`organizerId`, `eventId`), as consultas derivadas não precisam de join |
| Testes de integração sobre o pacote `testsupport` da F01, com nomes terminados em `Test` | Infraestrutura de teste própria; sufixo `*IT` | AGENTS.md, regra 11, e convenção de testes: o Surefire roda `*Test` no `./mvnw verify`, e o `gates.sh` mostra uma linha por classe |
| Contrato com os scripts da F01 (`login.sh`, `post.sh`) e com `psql` no serviço `db` para inserir ingressos e simular o cancelamento | Funções próprias de CSRF; esperar a F03 e a F07 | Os scripts são a interface comum de todos os contratos. Na W2 ainda não há compra nem cancelamento; o SQL respeita os triggers (o evento é publicado pela interface antes do cancelamento simulado) |

## 6. Modelo de dados

A F02 não cria migration. Ela usa o esquema completo da F01 (PRD seção 7):

| Tabela    | Acesso da F02 | Colunas |
| --------- | ------------- | ------- |
| `events`  | insere, lê, altera | Insere `id`, `organizer_id`, `name`, `starts_at`, `venue`, `capacity`, `price_cents`, `status = 'DRAFT'`. Altera `name`, `starts_at`, `venue`, `capacity`, `price_cents` (edição) e `status = 'PUBLISHED'` com `published_at` (publicação). **Nunca** grava `cancelled_at` nem `status = 'CANCELLED'` (F07) |
| `tickets` | só lê         | `event_id`, `status` (contagem `PENDING` + `CONFIRMED`). **Nunca** altera ingresso: `price_cents` fica intacto (R03) |
| `users`   | não acessa diretamente | O organizador vem de `CurrentUser`; `events.organizer_id` guarda o id (`Long`) |
| `payment_jobs` | não acessa | É da F03 |

Convenções físicas (AGENTS.md, Convenções técnicas): tabelas `users`, `events`, `tickets` e `payment_jobs`, colunas em snake_case, enums gravados como texto (`'DRAFT'`, `'PENDING'`…) e datas como `timestamptz`. As colunas de `tickets` são as do PRD, seção 7, em snake_case: `id`, `event_id`, `code`, `status`, `price_cents`, `channel`, `participant_id`, `buyer_email`, `card_last4`, `checked_in_at`, `created_at`. O contrato insere ingressos com essas colunas.

**Triggers de guarda no banco** (criados pela F01):

| Guarda | Efeito para a F02 |
| ------ | ----------------- |
| Eventos só fazem `DRAFT → PUBLISHED` e `PUBLISHED → CANCELLED` | A F02 só faz `DRAFT → PUBLISHED`. A edição mantém o status, e o Hibernate regrava todas as colunas: a F02 depende de que os triggers aceitem o UPDATE que não muda o status, e o `EventServiceIntegrationTest` prova isso em `DRAFT` e em `PUBLISHED` (seção 11, item 1) |
| Evento `CANCELLED` não aceita UPDATE de nenhum campo | O `EventService` recusa antes de gravar (`409`); o trigger é a segunda linha de defesa. Um `500` nessa situação indica que a checagem da F02 falhou |
| Ingressos só fazem `PENDING → CONFIRMED \| DECLINED \| CANCELLED` e `CONFIRMED → REFUNDED` | A F02 não altera ingressos |
| `tickets.price_cents` é imutável | Garante no banco a parte de R03 que a F02 já respeita (nunca escreve em `tickets`) |
| `checked_in_at` só com `CONFIRMED` | Não afeta a F02 |

Consequências para testes e contrato: um evento só chega a `CANCELLED` passando por `PUBLISHED`. Nos testes, `DomainFixtures` monta esse caminho; no contrato, o evento é publicado pela interface antes do UPDATE que simula a F07. INSERT de ingressos direto no banco continua permitido.

## 7. Rotas e telas

Todas as rotas exigem papel `ORGANIZER` (regra da F01). Visitante: `302` para `/entrar`, e depois do login volta à página pedida. Participante: `403` com a página "Acesso negado" da F01.

Navegação até a área: o link "Área do organizador" do layout leva a `/organizador` (página da F01), que tem o link "Meus eventos" para `/organizador/eventos`. Depois do login, o organizador cai em `/organizador`.

| Método | Rota                                  | Quem acessa              | Comportamento |
| ------ | ------------------------------------- | ------------------------ | ------------- |
| GET    | `/organizador/eventos`                | organizador              | `200`, lista "Meus eventos" só com os eventos do organizador logado, em todos os status, por data de início crescente |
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

**Formulário** (`form.html`): título `Novo evento` ou `Editar evento`. Campos: `name` (texto), `startsAt` (`datetime-local`), `venue` (texto), `capacity` (`number`, `min=1`, `step=1`) e `price` (texto, `inputmode="decimal"`, aceita vírgula). O erro de cada campo aparece em `<p class="erro" id="erro-{campo}">mensagem</p>`. Na edição, os valores vêm de `EventForm.of(evento)`, com `startsAt` = `2030-12-05T21:00` e `price` = `100,00` (sem separador de milhar: `1234567` centavos → `12345,67`, para que o formulário possa ser reenviado sem mudança).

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

Rótulos de status do evento (D6), na lista e na página de gestão: `DRAFT` → `rascunho`, `PUBLISHED` → `publicado`, `CANCELLED` → `cancelado`. As vagas do resumo (D5) vêm do `SeatService`: em evento cancelado, "Vagas disponíveis" mostra `0`.

## 8. Erros, validações e mensagens exatas

**Normalização:** todos os campos passam por `trim`. Cada campo mostra no máximo uma mensagem: a da primeira regra que falhar, na ordem da tabela. Os limites são os da decisão D4.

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

Regras de data (D1 e D2): a checagem de futuro vale em toda edição, mesmo quando a data enviada é a gravada; a publicação não checa a data.

Respostas:

| Situação                                   | Status | Corpo |
| ------------------------------------------ | ------ | ----- |
| Formulário inválido (criar ou editar)      | `422`  | Formulário com os valores digitados e `<p class="erro" id="erro-{campo}">` |
| Evento inexistente ou de outro organizador | `404`  | `events/nao-encontrado`: `Evento não encontrado.`, sem nenhum dado do evento |
| Editar ou publicar evento cancelado        | `409`  | `events/cancelado`: `Evento cancelado não pode ser editado nem publicado.` |
| Visitante em qualquer rota da seção 7      | `302`  | Para `/entrar` (F01) |
| Participante em qualquer rota da seção 7   | `403`  | Página "Acesso negado" (F01) |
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
- **Segunda linha de defesa:** os triggers da F01 (seção 6) recusam transições de status inválidas e qualquer UPDATE em evento cancelado, mesmo que um bug passe pela checagem do serviço.

## 10. Estratégia de testes

Infraestrutura (pacote `br.com.catraca.testsupport` da F01, usado sem edição):

- Integração com PostgreSQL real do perfil de gates do compose, sem banco em memória: os testes de integração estendem `IntegrationTestBase`, e o `DatabaseCleaner` isola um teste do outro. Os triggers de guarda estão ativos nos testes.
- Relógio: `AdjustableClock`, posto em `2026-12-30T12:00:00-03:00` no início de cada teste e adiantado nos casos de evento cuja data já passou (D1 e D2).
- Usuários: organizadores A e B e participante vêm de `TestUsers`, como `CurrentUser`.
- Dados: `DomainFixtures` cria ingressos em qualquer status e leva eventos a `PUBLISHED` e `CANCELLED` pelo caminho que os triggers aceitam.
- Web: MockMvc (`MockMvcTester`) com Spring Security ativo e `BrowserSession` para os fluxos com login, sessão e CSRF reais.
- Concorrência: transações explícitas (`TransactionTemplate`) em threads separadas, sem `@Transactional` no teste.
- Todas as classes terminam em `Test` e rodam pelo Surefire no `./mvnw verify` dos gates.

Testes da F02 (`src/test/java/br/com/catraca/events/…`):

| Classe | Tipo | O que prova |
| ------ | ---- | ----------- |
| `PriceInputTest` | unitário | `100`, `100,00`, `100.00`, `99,9`; rejeita `0`, `0,00`, `-10`, `abc`, `1.000,00`, `10,001`; limite R$ 1.000.000,00 (aceita) e R$ 1.000.000,01 (rejeita); formatação `100,00` e `12345,67` para edição |
| `EventInputTest` | unitário | Cada mensagem da seção 8; uma mensagem por campo; limites de D4 (120/121 caracteres, lotação 1.000.000/1.000.001); fronteira de R01 com `AdjustableClock` (agora → rejeita, +1 min → aceita); segundos opcionais; `2030-12-05T21:00` → `2030-12-06T00:00Z` |
| `SeatServiceIntegrationTest` | integração | Cada status de ingresso (só `PENDING` e `CONFIRMED` contam); disponíveis = lotação − ocupadas; cancelado → 0; sem ingressos → lotação; versão em lote |
| `EventCatalogIntegrationTest` | integração | Rascunho fora; publicado dentro; cancelado fora; publicado com data já passada continua dentro (D2); ordem por `startsAt`; `findOnSale` vazio para rascunho, cancelado e inexistente; `findOnSaleForUpdate` sem transação → `IllegalTransactionStateException` |
| `OrganizerEventsIntegrationTest` | integração | Dono passa; outro organizador e inexistente → `OrganizerEventNotFoundException`; `requireOwnedForUpdate` exige transação |
| `EventServiceIntegrationTest` | integração | Cria `DRAFT` com `publishedAt` nulo e id `evt_` + 8 `[a-z0-9]`; R01 em create e update (também em evento publicado); evento cuja data já passou (relógio adiantado) não aceita edição nem mantendo a data (D1); todos os campos editáveis em `DRAFT` e `PUBLISHED`, passando pelos triggers do banco (D3); R03 abaixo/igual/acima; preço muda e `Ticket.priceCents` fica intacto; publish (`publishedAt` = relógio, segunda vez sem efeito, data passada aceita por D2); update/publish em `CANCELLED` → exceção e nada muda; ordem 404 → 409 → 422 |
| `CapacityLockConcurrencyTest` | concorrência | (a) Uma "compra" simulada segura o lock e insere um ingresso; a edição para lotação = ocupadas antigas fica bloqueada (verificado em `pg_stat_activity`, sem sleep fixo) e, depois do commit, é rejeitada com o N novo. (b) A edição segura o lock; a "compra" fica bloqueada e enxerga a lotação nova. (c) 20 rodadas intercaladas de edições e compras: ocupadas ≤ lotação em todas |
| `ManagementSectionsTest` | unitário | Ordenação por `order` e `key`; key duplicada → `IllegalStateException`; key fora de `[a-z0-9-]+` → `IllegalStateException`; `appliesTo` falso omite a seção |
| `ManagementSectionIntegrationTest` | integração | Duas seções só de teste (`src/test`, ordens 200 e 100) aparecem na página em ordem, dentro de `secao-{key}`, recebem evento e organizador, leem flash attribute e atributo posto por quem chama `ManagementPage.render` |
| `EventErrorAdviceIntegrationTest` | integração | Controller só de teste que lança as exceções: `404` sem dados e `409` com a mensagem exata; as duas páginas renderizam o layout com o organizador logado |
| `EventPagesIntegrationTest` | integração web | Todas as rotas da seção 7: `302` + `Location`, `422` + mensagens e valores preservados, ids da página de gestão (inclusive `evento-vagas-*`), links e formulário de publicar por status, edição pré-preenchida, `404` sem dados para B, `409` em cancelado, lista só própria com todos os status, rótulos e ordem por data, texto de lista vazia, CX-01 (participante `403` com "Acesso negado", visitante `302` para `/entrar`, POST sem CSRF `403`) |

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

1. **Integração com a F01.** Já alinhados e refletidos nas seções 3, 4, 6, 7 e 10: id de usuário `Long`; `CurrentUser` como principal (`@AuthenticationPrincipal`) e nas views pelo advice; id de evento por `shared.Ids`; entidades sem associações JPA; `ddl-auto=validate` e `open-in-view=false`; `findByIdForUpdate` → `Optional<Event>`; nomes físicos e tipos do banco; triggers de guarda; `shared.Money` com espaço comum; sessão só por cookie; `302` para `/entrar` e `403` "Acesso negado"; navegação por `/organizador`; scripts `login.sh`, `csrf.sh` e `post.sh`; saída do `gates.sh`; pacote `testsupport`. Detalhes que a F02 segue pela spec da F01, sem mudar o desenho desta spec, conferidos antes da E1 (plano):
   - forma de construir e alterar `Event` (construtor ou fábrica, setters ou métodos de domínio) e o nome exato dos acessores de `CurrentUser` (os exemplos desta spec usam `user.id()`);
   - colunas `events.name` e `events.venue` com pelo menos 120 caracteres (D4);
   - nome do atributo do `CurrentUser` no model, que o `EventErrorAdvice` repõe nas páginas de erro (seção 3, F02.P5);
   - serviço do PostgreSQL no compose chamado `db`, com `POSTGRES_USER` (e `POSTGRES_DB`, se diferente) no ambiente do container: o contrato roda `psql` nele;
   - os triggers aceitam UPDATE de evento que mantém o status (edição em `DRAFT` e `PUBLISHED`). Se não aceitarem, o `EventServiceIntegrationTest` falha já na E4 e o ajuste é na F01, não na F02.
2. **Fragmento com expressão dinâmica** (`~{${s.template} :: ${s.fragment}}`): validado logo na etapa E6 pelo `ManagementSectionIntegrationTest`. Se o modo restrito do Thymeleaf 3.1 bloquear, a alternativa é pré-processamento (`~{__${s.template}__ :: __${s.fragment}__}`), já que os valores vêm de beans.
3. **W4 paralela:** a key única é validada na subida e as ordens estão reservadas (seção 3). Cada feature cria só arquivos no próprio pacote e em `templates/<pacote>/`. Um conflito de key derruba os gates da segunda PR, não a `main`.
4. **Seção com defeito derruba a página.** É escolha consciente (falha cedo); cada feature testa a própria seção.
5. **Lock e cache do Hibernate** (seção 9): F03 e F07 precisam seguir a regra da primeira carga com lock.
6. **N+1 nas listagens:** a vitrine e a API devem usar `SeatService.availableSeats(Collection<Event>)`.
7. **Advice global:** captura só as duas exceções da F02. A F04 não as lança. Views de `@ExceptionHandler` não recebem os `@ModelAttribute` do advice da F01; por isso o `EventErrorAdvice` repõe o `CurrentUser` no model (seção 3, F02.P5).
8. **Eventos com data passada continuam à venda** se publicados (D2). F03 e F04 herdam esse comportamento do `EventCatalog`, e os contratos delas não devem supor filtro por data. Filtrar eventos passados fica registrado como evolução.
9. **Evento cuja data já passou fica congelado para edição** (D1): nem preço nem lotação mudam mais. O cancelamento da F07 não passa pelo `EventService.update` e continua possível.
10. **`open-in-view=false`:** a página de gestão monta `ManagedEventView` e os dados das seções dentro da transação de `ManagementPage.render`. Uma seção que deixe uma consulta para a hora da renderização falha nos testes da própria feature.
11. **"Vagas disponíveis" aparece duas vezes** na página de gestão quando o painel da F06 entrar (resumo da F02 e painel), com o mesmo valor, porque ambos usam o `SeatService` (D5). Os ids são distintos.

## 12. Questões em aberto

Nenhuma.
