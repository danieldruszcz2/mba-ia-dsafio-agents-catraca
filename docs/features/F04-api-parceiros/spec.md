# Spec F04: API de parceiros

| Campo     | Valor                                   |
| --------- | --------------------------------------- |
| Feature   | F04                                     |
| Wave      | W4 (paralela com F05 e F06)             |
| PRD       | `docs/prd.md` (versão 1.1), seções 6 e 8.5 |
| Status    | aprovada                                |

## 1. Objetivo

A F04 expõe as três rotas do contrato fixo da API de parceiros (PRD, seção 6): listar eventos à venda, comprar um ingresso e consultar um ingresso. A API é uma camada fina sobre o que F02 e F03 já entregam. A listagem usa o catálogo e o cálculo de vagas da F02. A compra delega ao serviço de compra único da F03, que garante a ordem dos erros e a lotação sob concorrência (R07). A consulta lê o ingresso de qualquer canal. A F04 também entrega a autenticação por chave (`X-Api-Key`), com cadeia de segurança própria: sem sessão, sem CSRF e sem redirecionamento para o login. Todo erro sai em JSON, com o corpo exato `{"error":"<código>"}`.

## 2. Critérios cobertos

| Critério  | Resumo | Regras |
| --------- | ------ | ------ |
| CA-F04-01 | `GET /api/partner/events` lista os eventos à venda com `id`, `name`, `startsAt` (ISO-8601 com fuso), `priceCents` e `availableSeats` | R02, R05 |
| CA-F04-02 | Compra válida responde `202` com `ticketId`, `code` e `status: "pending"` | R06, R09 |
| CA-F04-03 | Erros da compra na ordem `422 invalid_request` → `404 event_not_available` → `409 sold_out` | R02, R07 |
| CA-F04-04 | `GET /api/partner/tickets/{ticketId}` responde `200` com `ticketId`, `code`, `eventId`, `status` e `checkedIn`; inexistente → `404 ticket_not_found` | R09 |
| CA-F04-05 | Sem `X-Api-Key` ou com chave inválida, as três rotas respondem `401` `{"error":"unauthorized"}` | PRD, seção 6 |
| CA-F04-06 | Compras pela API não ficam vinculadas a conta de participante | PRD, seção 6 |
| CX-05     | (F02 → F04) Rascunho fora da listagem e compra nele → `404 event_not_available`; publicado aparece com `priceCents` = preço × 100 e `availableSeats` = lotação | R02, R05 |
| CX-06     | (F03 → F04) Compra com cartão final `0004` → `202 pending`, reduz `availableSeats`; entre 30 e 40 s depois fica `declined` e a vaga volta; esgotado → `409 sold_out` na API e `Ingressos esgotados` na vitrine | R05, R06, R07, R08 |
| CX-07     | (F03 → F04) Duas rodadas de 30 compras simultâneas pela API em eventos novos de lotação 5 → exatamente 5 × `202` e 25 × `409`; ingresso comprado na vitrine pode ser consultado pela API | R07, R09 |

## 3. Provides (o que esta feature entrega para as outras)

Convenções desta seção:

- Pacotes: `br.com.catraca.partner` (configuração, segurança, consultas e tipos de resposta) e `br.com.catraca.partner.web` (controller e tratamento de erros).
- Tipos da F01: `br.com.catraca.domain.Event` (getters JavaBean; `getPriceCents()` é `long`), `Ticket` (`isCheckedIn()`), `TicketStatus` (`apiValue()` dá o valor da API: `pending`, `confirmed`…), `TicketRepository extends JpaRepository<Ticket, String>`. Tipos da F02: `br.com.catraca.events.EventCatalog`, `SeatService`, `EventService.ZONE`. Tipos da F03: `br.com.catraca.sales.PurchaseService`, `PurchaseCommand`, `PurchaseResult`.
- JSON: o Spring Boot 4 usa o **Jackson 3** (`tools.jackson.core:jackson-databind`), com pacotes `tools.jackson.databind.*` (`JsonNode`, `json.JsonMapper`). As anotações continuam em `com.fasterxml.jackson.annotation`, mas a F04 não usa nenhuma: os `record`s são serializados com os nomes dos próprios componentes. As exceções do Jackson 3 não são checadas (`tools.jackson.core.JacksonException`), e o conversor do Spring as embrulha em `HttpMessageNotReadableException`.

### F04.P1: as três rotas do contrato fixo

Todas as respostas, de sucesso ou de erro, levam `Content-Type: application/json`, definido explicitamente na resposta (decisão D7). A ordem das chaves no JSON não faz parte do contrato; o conjunto de chaves faz.

| Método | Rota | Sucesso | Erros possíveis (nesta ordem) |
| ------ | ---- | ------- | ----------------------------- |
| GET  | `/api/partner/events` | `200` com array de `PartnerEventResponse` | `401` |
| POST | `/api/partner/events/{eventId}/purchases` | `202` com `PartnerPurchaseResponse` | `401` → `422` → `404` → `409` |
| GET  | `/api/partner/tickets/{ticketId}` | `200` com `PartnerTicketResponse` | `401` → `404` |

**Tipos de resposta e de entrada** (`br.com.catraca.partner`), com exatamente os campos do contrato, sem campo extra e sem campo nulo:

```java
package br.com.catraca.partner;

/** Item de GET /api/partner/events. */
public record PartnerEventResponse(String id, String name, String startsAt, long priceCents, int availableSeats) {

    /** ISO-8601 com offset, sem frações de segundo: 2027-01-15T21:00:00-03:00 ("xxx" nunca vira "Z"). */
    public static final DateTimeFormatter STARTS_AT = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx");

    /** id, name e priceCents do evento; startsAt por formatStartsAt; availableSeats como recebido. */
    public static PartnerEventResponse of(Event event, int availableSeats);

    /** startsAt.atZone(EventService.ZONE).truncatedTo(ChronoUnit.SECONDS).format(STARTS_AT). */
    public static String formatStartsAt(Instant startsAt);
}

/** Corpo de POST .../purchases. Campo ausente ou null vira null; o PurchaseService decide se é válido. */
public record PartnerPurchaseRequest(String buyerEmail, String cardNumber) {

    /**
     * Lê o corpo já convertido em árvore JSON.
     * - body nulo ou que não é objeto JSON ([], "x", 1, null) → InvalidPartnerRequestException;
     * - campo presente com valor que não é string JSON (número, booleano, objeto, array) → InvalidPartnerRequestException
     *   (no Jackson 3 o teste é JsonNode.isString(); no 2.x era isTextual());
     * - campo ausente ou com null JSON → componente null;
     * - string → o valor exato, sem trim nem normalização;
     * - outros campos do objeto são ignorados.
     */
    public static PartnerPurchaseRequest from(JsonNode body);
}

/** Corpo que não tem a forma esperada. Vira 422 invalid_request. Sem mensagem com dados do corpo. */
public class InvalidPartnerRequestException extends RuntimeException {}

/** Resposta 202 da compra. status é sempre "pending". */
public record PartnerPurchaseResponse(String ticketId, String code, String status) {
    /** ticketId e code do Accepted; status = accepted.status().apiValue() (F01). */
    public static PartnerPurchaseResponse of(PurchaseResult.Accepted accepted);
}

/** Resposta de GET /api/partner/tickets/{ticketId}. */
public record PartnerTicketResponse(String ticketId, String code, String eventId, String status, boolean checkedIn) {

    /** ticketId = getId(), code = getCode(), eventId = getEventId(),
     *  status = getStatus().apiValue() (F01: pending, confirmed, declined, cancelled, refunded),
     *  checkedIn = isCheckedIn() (checkedInAt preenchido; vale também para estornado que passou pelo check-in). */
    public static PartnerTicketResponse of(Ticket ticket);
}

/** Corpo de todo erro: {"error":"<código>"}. */
public record PartnerError(String error) {}
```

**Consultas** (`br.com.catraca.partner`), só leitura:

```java
@Service
public class PartnerEventQuery {
    /**
     * eventCatalog.listOnSale() (publicados, por startsAt e depois id) e
     * seatService.availableSeats(eventos) numa chamada em lote; mantém a ordem do catálogo.
     * Lista vazia → []. Evento ausente do mapa de vagas → IllegalStateException (defeito da F02).
     */
    @Transactional(readOnly = true)
    public List<PartnerEventResponse> listOnSale();
}

@Service
public class PartnerTicketQuery {
    /** ticketRepository.findById(ticketId).map(PartnerTicketResponse::of). Qualquer canal; não valida o formato do id. */
    @Transactional(readOnly = true)
    public Optional<PartnerTicketResponse> find(String ticketId);
}
```

**Controller** (`br.com.catraca.partner.web`):

```java
package br.com.catraca.partner.web;

@RestController
@RequestMapping("/api/partner")
public class PartnerApiController {

    /** 200 com partnerEventQuery.listOnSale(). */
    @GetMapping("/events")
    public ResponseEntity<List<PartnerEventResponse>> events();

    /**
     * 1) PartnerPurchaseRequest.from(body) → InvalidPartnerRequestException vira 422 (advice);
     * 2) purchaseService.purchase(PurchaseCommand.partner(eventId, req.buyerEmail(), req.cardNumber())),
     *    sem transação própria em volta (o lock do evento dura só a transação da F03);
     * 3) switch exaustivo sobre o PurchaseResult (tabela abaixo).
     * Sem "consumes": Content-Type errado é detectado na leitura do corpo, já com este handler escolhido,
     * e cai no advice da F04 (seção 5).
     */
    @PostMapping("/events/{eventId}/purchases")
    public ResponseEntity<?> purchase(@PathVariable String eventId, @RequestBody JsonNode body);

    /** 200 com o ingresso; vazio → 404 ticket_not_found. */
    @GetMapping("/tickets/{ticketId}")
    public ResponseEntity<?> ticket(@PathVariable String ticketId);

    /** Qualquer outra rota ou método sob /api/partner/** (já autenticado) → 404 not_found (D3). */
    @RequestMapping("/**")
    public ResponseEntity<PartnerError> notFound();
}
```

| `PurchaseResult`    | HTTP  | Corpo |
| ------------------- | ----- | ----- |
| `Accepted`          | `202` | `{"ticketId":"tkt_…","code":"…","status":"pending"}` |
| `InvalidRequest`    | `422` | `{"error":"invalid_request"}` |
| `EventNotAvailable` | `404` | `{"error":"event_not_available"}` |
| `SoldOut`           | `409` | `{"error":"sold_out"}` |

**Erros** (`br.com.catraca.partner`):

```java
public final class PartnerErrors {
    public static final String UNAUTHORIZED = "unauthorized";
    public static final String INVALID_REQUEST = "invalid_request";
    public static final String EVENT_NOT_AVAILABLE = "event_not_available";
    public static final String SOLD_OUT = "sold_out";
    public static final String TICKET_NOT_FOUND = "ticket_not_found";
    public static final String NOT_FOUND = "not_found";          // D3, fora do contrato fixo
    public static final String INTERNAL_ERROR = "internal_error"; // D3, fora do contrato fixo

    /** ResponseEntity com o status (int, ex.: 422), Content-Type application/json e corpo PartnerError. */
    public static ResponseEntity<PartnerError> entity(int status, String code);

    /** Fora do MVC (filtro e pontos de entrada da segurança): status, Content-Type application/json
     *  e os bytes UTF-8 de {"error":"<code>"} pelo getOutputStream(), sem charset no cabeçalho. */
    public static void write(HttpServletResponse response, int status, String code) throws IOException;
}
```

O status `422` é passado como número (`HttpStatusCode.valueOf(422)` por dentro), sem depender do nome da constante de `HttpStatus`.

```java
package br.com.catraca.partner.web;

/** Vale só para os controllers de br.com.catraca.partner.web e tem precedência sobre advices globais. */
@RestControllerAdvice(basePackageClasses = PartnerApiController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PartnerApiExceptionHandler {

    /** InvalidPartnerRequestException, HttpMessageNotReadableException (JSON malformado, corpo vazio),
     *  HttpMediaTypeNotSupportedException (Content-Type ausente ou não JSON) → 422 invalid_request. */
    @ExceptionHandler({InvalidPartnerRequestException.class, HttpMessageNotReadableException.class,
                       HttpMediaTypeNotSupportedException.class})
    public ResponseEntity<PartnerError> invalidRequest();

    /** Qualquer outra exceção → 500 internal_error, com log ERROR (sem corpo da requisição nem cartão). */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<PartnerError> unexpected(Exception exception);
}
```

**Garantias para as consumidoras (F07, CX-14):** depois do cancelamento, o evento some de `GET /api/partner/events` (o catálogo da F02 só tem `PUBLISHED`), a compra responde `404 event_not_available` (a F03 devolve `EventNotAvailable`) e `GET /api/partner/tickets/{id}` mostra `refunded` e `cancelled` (pelo `TicketStatus.apiValue()` da F01). A F04 não tem regra própria de cancelamento: tudo vem do estado gravado. A F07 também pode contar que, até a F04 existir, `/api/partner/**` respondia `404` (F01); com a F04, toda requisição sem chave responde `401`, como o `AccessControlIntegrationTest` da F01 já prevê.

### F04.P2: autenticação por chave e cadeia de segurança própria

```java
package br.com.catraca.partner;

/** Chave de parceiro. Padrão = chave de demonstração publicada no README. */
@ConfigurationProperties("catraca.partner")
@Validated
public record PartnerProperties(@NotBlank @DefaultValue(PartnerProperties.DEMO_API_KEY) String apiKey) {
    public static final String DEMO_API_KEY = "catraca-parceiro-demo";

    /** Nunca mostra a chave: PartnerProperties[apiKey=***]. */
    @Override public String toString();
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PartnerProperties.class)
@PropertySource("classpath:catraca-partner.properties")
public class PartnerConfiguration {}
```

`src/main/resources/catraca-partner.properties` (do pacote da F04, sem editar a configuração da F01, no mesmo padrão do `catraca-sales.properties` da F03):

```properties
catraca.partner.api-key=${PARTNER_API_KEY:catraca-parceiro-demo}
```

- Sem `PARTNER_API_KEY`, vale `catraca-parceiro-demo`. O modo padrão (`./scripts/up.sh`) não define a variável, e o compose da F01 não precisa repassá-la.
- `PARTNER_API_KEY` definida e vazia (ou só com espaços) → a validação `@NotBlank` falha e a aplicação não sobe (D11).

```java
package br.com.catraca.partner;

/**
 * Filtro da cadeia da API. NÃO é bean do Spring: é criado dentro do método da SecurityFilterChain.
 * (Um Filter anotado como @Component seria registrado pelo Spring Boot como filtro de servlet
 * em todas as URLs e responderia 401 também na vitrine e na área do organizador.)
 */
public final class PartnerApiKeyFilter extends OncePerRequestFilter {
    public static final String HEADER = "X-Api-Key";
    public static final String AUTHORITY = "ROLE_PARTNER";

    public PartnerApiKeyFilter(PartnerProperties properties);

    /**
     * recebida = request.getHeader("X-Api-Key").
     * - nula, vazia ou diferente da chave configurada → PartnerErrors.write(response, 401, "unauthorized")
     *   e retorna SEM chamar o resto da cadeia;
     * - igual → SecurityContext novo com UsernamePasswordAuthenticationToken.authenticated("partner", null,
     *   [ROLE_PARTNER]) no SecurityContextHolderStrategy e chain.doFilter(...).
     * Comparação em tempo constante: MessageDigest.isEqual(recebida.getBytes(UTF_8), esperada.getBytes(UTF_8)),
     * com a recebida como primeiro argumento (o tempo depende só do tamanho dela). Sem trim, sensível a maiúsculas.
     * Nenhum log contém a chave recebida nem a configurada.
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException;
}
```

```java
package br.com.catraca.partner;

@Configuration(proxyBeanMethods = false)
public class PartnerSecurityConfiguration {

    public static final String PATHS = "/api/partner/**";

    /**
     * http.securityMatcher(PATHS)
     *     .csrf(disable).formLogin(disable).httpBasic(disable).logout(disable)
     *     .requestCache(disable).anonymous(disable)
     *     .sessionManagement(STATELESS)
     *     .addFilterBefore(new PartnerApiKeyFilter(properties), AnonymousAuthenticationFilter.class)
     *     .authorizeHttpRequests(anyRequest().hasRole("PARTNER"))
     *     .exceptionHandling(authenticationEntryPoint e accessDeniedHandler → PartnerErrors.write(401, "unauthorized"))
     */
    @Bean
    @Order(1)
    public SecurityFilterChain partnerApiSecurityFilterChain(HttpSecurity http, PartnerProperties properties) throws Exception;
}
```

- A cadeia web da F01 exclui `/api/partner/**` (matcher negado), então as duas cadeias nunca disputam a mesma requisição. O `@Order(1)` só deixa explícito que a da API é avaliada primeiro.
- A chave é verificada **antes de qualquer outra coisa**, em qualquer rota sob `/api/partner/**`, inclusive rotas inexistentes: o filtro responde `401` sem chegar ao MVC.
- O `authorizeHttpRequests(...hasRole("PARTNER"))` e os pontos de entrada em JSON são a segunda linha de defesa: se o filtro deixasse passar uma requisição sem autenticação, ela ainda sairia como `401` JSON, nunca como `302` ou `403`.
- Stateless: nenhuma sessão é criada e nenhuma resposta da API tem `Set-Cookie`. Sem CSRF: o parceiro faz POST só com a chave.

## 4. Consumes (o que esta feature usa das outras)

| Item   | De  | Nome de referência | Como a F04 usa |
| ------ | --- | ------------------ | -------------- |
| F01.P1 (infraestrutura) | F01 | `scripts/up.sh`, `scripts/down.sh`, `scripts/gates.sh`, `compose.yaml` (serviços `app` e `db`; usuário, banco e senha `catraca`; `db` sem porta no host) | Ambiente do contrato no modo padrão; gates com PostgreSQL real (`db-test`, `GATEWAY_DELAY_SCALE=0.01`); SQL nos contratos com `docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At`, para conferir ingressos, simular estados (check-in, estorno, cancelamento) e ler JSON sem `jq` |
| F01.P1 (infraestrutura) | F01 | `scripts/login.sh <email> <senha> <cookiejar>`, `scripts/csrf.sh <cookiejar>`, `scripts/post.sh <cookiejar> <caminho> [campo=valor...]` (`BASE_URL` ou `http://localhost:${APP_PORT:-8080}`; o `post.sh` imprime `HTTP <código>`, `Location: <url absoluta ou vazia>` e o corpo) | No contrato e em `scripts/aceitacao/F04.sh`: criar e publicar eventos como organizador A e comprar na vitrine como participante (CX-06, CX-07) |
| F01.P1 (infraestrutura) | F01 | Agregador `scripts/aceitacao.sh` (roda os `scripts/aceitacao/F0*.sh` executáveis em ordem e para no primeiro código ≠ 0) | Roda `scripts/aceitacao/F04.sh`, que imprime `ok <ID> <título>` ou `FALHA <ID>: <detalhe>` por item e sai com código ≠ 0 se algo falhar |
| F01.P1 (infraestrutura) | F01 | `application.properties` sem pool nem threads configurados (padrões do Boot); `spring.jpa.open-in-view=false` | Dimensionamento da seção 9. A F04 não edita o arquivo: a propriedade nova vai em `catraca-partner.properties` por `@PropertySource`, como a F01 orienta |
| F01.P2 | F01 | `domain.Ticket` (`getId`, `getCode`, `getEventId`, `getStatus`, `isCheckedIn`), `domain.TicketStatus.apiValue()`, `domain.TicketRepository extends JpaRepository<Ticket, String>` (entidades sem associações JPA) | `findById` na consulta de ingresso; valor da API do status vindo do próprio enum. A F04 nunca grava ingresso diretamente |
| F01.P2 | F01 | `domain.Event` (`getId`, `getName`, `getStartsAt` `Instant`, `getPriceCents` `long`) | Campos da listagem |
| F01.P3 | F01 | `identity.WebSecurityConfig`: cadeia web com `securityMatcher` negado para `/api/partner/**` | A F04 cria a própria cadeia sem tocar na da F01 e sem disputar ordem |
| F01.P4 (infraestrutura) | F01 | `identity.SeedRunner` | Organizador A e participante da seed no contrato; e-mail do participante usado no CA-F04-06 |
| F01.P6 | F01 | bean `Clock` | Indireto, pela F03 (`createdAt`, `dueAt`). Nos testes, `AdjustableClock` |
| Apoio de testes | F01 | `br.com.catraca.testsupport`: `IntegrationTestBase` (`mvc` `MockMvcTester`, `jdbc`, `fixtures`, `testUsers`, `clock`, `newBrowser()`; limpa o banco e reinicia o relógio antes de cada teste), `DomainFixtures` (`draftEvent`, `publishedEvent`, `cancelledEvent`, `ticket(eventId, status, channel, participantId, priceCents, checkedIn)`, `storefrontTicket`, `checkIn`, `refund`), `TestUsers` (`organizerA()`, `participant()`), `AdjustableClock`, `BrowserSession` | Base dos testes de integração da F04, sem editar o pacote |
| F02.P2 | F02 | `events.EventCatalog.listOnSale()` | Listagem: só `PUBLISHED`, ordem `startsAt` e depois id, sem filtro por data (F02, D2) |
| F02.P3 | F02 | `events.SeatService.availableSeats(Collection<Event>)` | Vagas de todos os itens da listagem numa consulta agrupada (sem N+1) |
| F02.P1 | F02 | `events.EventService.ZONE` (`America/Sao_Paulo`); rotas `POST /organizador/eventos` e `POST /organizador/eventos/{id}/publicar` | Fuso do `startsAt`; criação e publicação de eventos no contrato e nos testes (`EventService.create`/`publish` com `EventData`) |
| F03.P1 | F03 | `sales.PurchaseService.purchase(PurchaseCommand)` → `PurchaseResult`; `PurchaseCommand.partner(eventId, buyerEmail, cardNumber)` | Toda compra da API. A F03 valida (`@NotBlank @Email`, `[0-9]{16}`), trava o evento, conta vagas, grava ingresso `PARTNER_API` com `participantId = null` e agenda o pagamento |
| F03.P2 | F03 | `sales.PaymentWorker`, gateway simulado (tabela da seção 5 do PRD) | Indireto: muda o status lido em `GET /api/partner/tickets/{id}` (CX-06) |
| F03.P3 e P4 | F03 | `GET /eventos/{id}` e `GET /` com `data-role="sold-out"` e `data-col="available-seats"`; `POST /eventos/{id}/comprar` → `302 /meus-ingressos?compra={ticketId}`; `data-ticket-id` e `data-col="code"` em Meus ingressos | CX-06 (vitrine esgotada) e CX-07 (ingresso da vitrine consultado pela API) |

## 5. Decisões técnicas

### 5.1 Decisões de produto

Pontos que o PRD deixa em aberto, decididos pelo caminho mais simples coerente com ele.

| ID | Decisão | Motivo |
| -- | ------- | ------ |
| D1 | Corpo da compra: precisa ser um objeto JSON; `buyerEmail` e `cardNumber`, quando presentes, precisam ser strings JSON. Número, booleano, objeto ou array num desses campos → `422`. Campo ausente ou `null` → `422` (pela validação da F03). Campos extras são ignorados. Os valores não são normalizados (sem trim, sem tirar espaços ou hífens do cartão) | O PRD trata "corpo inválido" como um caso só. Aceitar `"cardNumber": 4000000000000001` (número) dependeria da coerção do Jackson; a F03 já previu esse caso como `422`. Ignorar campos extras é o comportamento usual de uma API JSON e não muda nenhum campo do contrato |
| D2 | `Content-Type` ausente ou que não é JSON (`text/plain`, `application/x-www-form-urlencoded`), JSON malformado e corpo vazio → `422 invalid_request`, não `415` nem `400` | A tabela do PRD (6.2) só tem `422` para corpo inválido, e o contrato não pode ganhar status novos para o mesmo caso |
| D3 | Com chave válida, rota inexistente ou método não suportado sob `/api/partner/**` → `404 {"error":"not_found"}`; erro inesperado → `500 {"error":"internal_error"}` | Mantém "todo erro é JSON com `error`" também fora das três rotas, sem mudar nada do contrato fixo (são casos que o PRD não define). `404` também para método errado é mais simples que distinguir `405` |
| D4 | A listagem inclui eventos esgotados (com `availableSeats: 0`) e eventos publicados com data já passada | PRD 6.1: "eventos publicados e não cancelados". A F02 (D2) e a F03 (D1, D2) seguem a mesma regra; o catálogo é a fonte única |
| D5 | `startsAt` no formato `uuuu-MM-dd'T'HH:mm:ssxxx` em `America/Sao_Paulo`: segundos sempre presentes, sem frações, offset sempre numérico (`-03:00`) | É o formato do exemplo do PRD (6.1). Uma string formatada pela F04 não depende da configuração global de datas do Jackson |
| D6 | A chave é comparada exatamente: sensível a maiúsculas, sem trim. Cabeçalho vazio vale como ausente. Toda rota sob `/api/partner/**` exige a chave, inclusive as inexistentes | PRD 6: "toda rota exige o cabeçalho". Verificar antes de tudo não revela quais rotas existem |
| D7 | Toda resposta da API tem `Content-Type: application/json`, qualquer que seja o `Accept` do cliente | O contrato é JSON; recusar por `Accept` criaria um status (`406`) que o PRD não prevê |
| D8 | O `buyerEmail` é gravado como veio e nunca liga o ingresso a uma conta, nem quando coincide com o e-mail de um participante | CA-F04-06; a F03 já grava `participantId = null` no canal `PARTNER_API` |
| D9 | `GET /api/partner/tickets/{ticketId}` não valida o formato do id: qualquer id sem ingresso → `404 ticket_not_found` | Um caso só para "não existe", como no PRD 6.3 |
| D10 | A resposta `202` não tem cabeçalho `Location`, e a `401` não tem `WWW-Authenticate` | O contrato fixo define só status e corpo; nada a acrescentar |
| D11 | A chave vem de `PARTNER_API_KEY`, com padrão `catraca-parceiro-demo`. Valor vazio impede a subida | O README publica a chave de demonstração; quem quiser outra chave define a variável. Uma chave vazia seria um erro de configuração silencioso |

### 5.2 Decisões técnicas

| Decisão | Alternativas consideradas | Motivo |
| ------- | ------------------------- | ------ |
| **Cadeia de segurança própria** com `securityMatcher("/api/partner/**")`, stateless, sem CSRF, sem form login, sem request cache, sem anônimo, e pontos de entrada que respondem `401` JSON | Regras da API dentro da cadeia web da F01; `permitAll` + checagem da chave no controller | PRD 8.5 (F04.P2). A F01 já exclui o caminho da cadeia dela, então nenhum arquivo da F01 muda. Com a checagem no filtro, a chave vem antes de qualquer outra verificação, inclusive de rota inexistente e de corpo inválido |
| `PartnerApiKeyFilter` criado dentro do `@Bean` da cadeia, **não** como bean | `@Component` com `FilterRegistrationBean.setEnabled(false)` | O Spring Boot registra todo bean `Filter` como filtro de servlet em todas as URLs. Criar o filtro só na cadeia elimina o risco por construção |
| Comparação com `MessageDigest.isEqual`, chave recebida como primeiro argumento | `String.equals` | Tempo constante em relação ao conteúdo da chave esperada; o tempo do `isEqual` do JDK 21 depende só do tamanho do primeiro argumento |
| Chave em `@ConfigurationProperties("catraca.partner")` (`record`, `@Validated`, `@DefaultValue`) e `catraca-partner.properties` por `@PropertySource` para ler `PARTNER_API_KEY` | `@Value("${PARTNER_API_KEY:...}")`; editar o `application.*` da F01 | Ecossistema Spring, validado na subida, testável com `ApplicationContextRunner`. Isolamento entre features (AGENTS, regra 9), no mesmo padrão do `GATEWAY_DELAY_SCALE` da F03. O padrão fica no código e no arquivo do pacote: a aplicação sobe mesmo sem a variável |
| Corpo da compra lido como `JsonNode` (`@RequestBody`) e convertido por `PartnerPurchaseRequest.from` | `@RequestBody PartnerPurchaseRequest` direto; configurar coerção no `JsonMapper` global | Com o `record` direto, o Jackson aceitaria número em `cardNumber` (coerção de escalares) e a regra dependeria da configuração global. A árvore deixa a F04 decidir os tipos sem tocar no `JsonMapper` da aplicação. JSON malformado, corpo vazio e `Content-Type` errado continuam sendo detectados pelo conversor do Spring |
| Validação de e-mail e cartão **só** na F03 (`PurchaseService`) | Repetir `@Email` e `[0-9]{16}` na F04 | Uma regra só para os dois canais. A F03 valida antes de tocar no banco, o que já garante `422` antes de `404` e `409` |
| Advice `@RestControllerAdvice(basePackageClasses = PartnerApiController.class)` com `@Order(HIGHEST_PRECEDENCE)` | Advice global; `ResponseEntityExceptionHandler` | Não muda o tratamento de erro das páginas (F01, F02, F03). A precedência impede que um advice global de outra feature (por exemplo, um `@ExceptionHandler(Exception.class)`) responda HTML ou outro formato na API |
| Mapeamento sem `consumes` e rota coringa `@RequestMapping("/**")` no mesmo controller | `consumes = APPLICATION_JSON`; deixar `404`/`405` com o tratamento padrão do Spring | Exceções lançadas na escolha do handler (`consumes` não satisfeito, rota ou método inexistente) acontecem sem handler conhecido, e um advice restrito ao pacote não as alcança: a resposta viraria `415`/`405`/`404` pelo `/error`, fora do formato. Sem `consumes` e com a rota coringa, toda requisição autenticada sob `/api/partner/**` chega a um método da F04 |
| Respostas sempre por `ResponseEntity` com `contentType(APPLICATION_JSON)` | Deixar o Spring negociar pelo `Accept` | Com o `Content-Type` já definido, o Spring não negocia e nunca responde `406` (D7) |
| `record`s de resposta com exatamente os campos do contrato; `startsAt` como `String` formatada | DTO com campos opcionais e `@JsonInclude(NON_NULL)`; `OffsetDateTime` serializado pelo Jackson | Nenhum campo extra, nenhum nulo, nenhuma anotação. O formato da data não depende de `WRITE_DATES_AS_TIMESTAMPS` nem de outro ajuste global |
| Valor do status pela `TicketStatus.apiValue()` da F01; `checkedIn` por `Ticket.isCheckedIn()` | Mapeamento próprio na F04 (`switch`); `status.name().toLowerCase()` | A F01 já guarda o valor da API ao lado do rótulo (PRD, seção 3), uma fonte só. O `PartnerTicketResponseTest` fixa os cinco valores que o contrato fixo exige |
| Listagem com `SeatService.availableSeats(Collection<Event>)` numa transação somente leitura | `availableSeats(event)` por item | Uma consulta agrupada em vez de N (F02, risco 6) |
| Controller sem `@Transactional` na compra | Transação na F04 envolvendo a chamada | A F03 exige ser chamada fora de transação própria: o lock do evento dura só a transação de `purchase` |
| **Pool e threads: padrões do Spring Boot, sem configuração da F04** (Hikari `maximum-pool-size` 10 e `connection-timeout` 30 s; Tomcat `threads.max` 200 e `accept-count` 100; threads de plataforma) | Aumentar o pool; ligar threads virtuais (`spring.threads.virtual.enabled`); `lock_timeout` | Dimensionamento na seção 9: 30 compras do mesmo evento resolvem em menos de 1 s com folga de mais de 30 vezes sobre o `connection-timeout`. Threads virtuais não ajudam, porque o gargalo é o lock do evento, e o pool continuaria limitando. A F04 não edita configuração da F01. O teste de concorrência HTTP verifica a premissa |
| Critérios com tempos reais do gateway e concorrência pelo host em `scripts/aceitacao/F04.sh`; o resto nos gates | Provar CX-06 nos gates com fator de atraso reduzido | AGENTS, regra 11. Os gates usam `AdjustableClock` e `processDueJobs(Instant)`; a faixa real de 30–40 s só se prova com o produto no modo padrão |
| Contrato e script conferem JSON com o `psql` do serviço `db` (`jsonb`) | `jq`; `grep`/`sed` no JSON | Quem avalia só tem Docker, Git, bash e curl. O PostgreSQL 17 do compose já lê JSON, confere conjunto de chaves e tipos sem depender da ordem das chaves |
| **Nenhuma migration** | | O esquema completo é da F01, e a F04 só lê `events` e `tickets` |

## 6. Modelo de dados

A F04 não cria tabelas, colunas nem migrations.

| Tabela         | Acesso da F04 | Detalhe |
| -------------- | ------------- | ------- |
| `events`       | lê (pela F02) | `id`, `name`, `starts_at`, `price_cents`, `status` via `EventCatalog.listOnSale()` |
| `tickets`      | lê; insere só pela F03 | Leitura por `id` (`TicketRepository.findById`): `code`, `event_id`, `status`, `checked_in_at`. Contagem de vagas pela F02. A inserção (`status = 'PENDING'`, `channel = 'PARTNER_API'`, `participant_id = NULL`, `buyer_email`, `card_last4`, `price_cents`) é feita pelo `PurchaseService` |
| `payment_jobs` | não acessa    | Gravado pela F03 na compra e processado pelo worker |
| `users`        | não acessa    | A API não tem conta de usuário: o parceiro é identificado só pela chave |

## 7. Rotas e telas

A F04 não tem telas.

| Método | Rota | Quem acessa | Comportamento |
| ------ | ---- | ----------- | ------------- |
| qualquer | `/api/partner/**` | sem chave ou chave inválida | `401` `{"error":"unauthorized"}`, antes de qualquer outra verificação |
| GET    | `/api/partner/events` | parceiro (chave válida) | `200` com os eventos à venda, na ordem do catálogo (`startsAt` crescente, depois id). Cada item tem exatamente `id`, `name`, `startsAt`, `priceCents`, `availableSeats`. Sem eventos: `[]` |
| POST   | `/api/partner/events/{eventId}/purchases` | parceiro | Corpo `{"buyerEmail":"…","cardNumber":"…"}` com `Content-Type: application/json`. `202` `{"ticketId","code","status":"pending"}` ou `422` → `404` → `409` (seção 8). Não precisa de CSRF nem de cookie |
| GET    | `/api/partner/tickets/{ticketId}` | parceiro | `200` `{"ticketId","code","eventId","status","checkedIn"}` para ingresso de qualquer canal; inexistente → `404` `{"error":"ticket_not_found"}` |
| qualquer outro | `/api/partner/**` | parceiro | `404` `{"error":"not_found"}` (D3) |

Exemplo (valores ilustrativos):

```http
GET /api/partner/events
X-Api-Key: catraca-parceiro-demo

200 Content-Type: application/json
[{"id":"evt_8f2k9q1z","name":"Jazz no Porão","startsAt":"2027-01-15T21:00:00-03:00","priceCents":10000,"availableSeats":2}]
```

## 8. Erros, validações e mensagens exatas

Todo erro tem `Content-Type: application/json` e o corpo exato `{"error":"<código>"}`, sem espaços e sem outros campos.

| Ordem | Situação | Status | Corpo | Quem decide |
| ----- | -------- | ------ | ----- | ----------- |
| 1 | `X-Api-Key` ausente, vazio ou diferente da chave configurada, em qualquer rota sob `/api/partner/**` | `401` | `{"error":"unauthorized"}` | `PartnerApiKeyFilter` |
| 2 | Compra com corpo que não vira o JSON esperado: JSON malformado, corpo vazio, `Content-Type` ausente ou não JSON, corpo que não é objeto, campo com tipo diferente de string (D1, D2) | `422` | `{"error":"invalid_request"}` | `PartnerApiExceptionHandler` |
| 2 | Compra com `buyerEmail` ausente, `null`, vazio ou mal formado (`@NotBlank @Email`), ou `cardNumber` ausente, `null` ou sem exatamente 16 dígitos ASCII (`[0-9]{16}`) | `422` | `{"error":"invalid_request"}` | `PurchaseService` (F03) → `InvalidRequest` |
| 3 | Compra em evento inexistente, em rascunho ou cancelado | `404` | `{"error":"event_not_available"}` | `PurchaseService` → `EventNotAvailable` |
| 4 | Compra sem vaga disponível | `409` | `{"error":"sold_out"}` | `PurchaseService` → `SoldOut` |
| - | Ingresso inexistente em `GET /api/partner/tickets/{ticketId}` | `404` | `{"error":"ticket_not_found"}` | `PartnerApiController` |
| - | Rota ou método inexistente sob `/api/partner/**`, com chave válida (D3) | `404` | `{"error":"not_found"}` | `PartnerApiController.notFound` |
| - | Erro inesperado (D3) | `500` | `{"error":"internal_error"}` | `PartnerApiExceptionHandler` |

Exemplos de `422` (todos sem criar ingresso): `{"cardNumber":"4000000000000001"}`; `{"buyerEmail":"ana@example.com"}`; `{}`; `{"buyerEmail":"ana.example.com",…}`; `{"buyerEmail":"ana@",…}`; `{"buyerEmail":"",…}`; cartão `400000000000001` (15), `40000000000000011` (17), `400000000000000A`, `4000 0000 0000 0001`; `{"buyerEmail":"ana@example.com","cardNumber":4000000000000001}` (número); `[]`; `{"buyerEmail":"ana@example.com",` (malformado); corpo vazio; JSON válido com `Content-Type: text/plain`, com `application/x-www-form-urlencoded` ou sem `Content-Type`.

A validação de e-mail é a do Hibernate Validator (`@Email`), a mesma do cadastro da F01: `ana@example` (sem ponto no domínio) é aceito. O contrato usa só exemplos que qualquer validador rejeita.

Campos extras no corpo (por exemplo `"origem":"parceiro-x"`) são ignorados e não impedem a compra.

**Logs:** a compra aceita é registrada pela F03 (com `cardLast4`). A F04 não registra o corpo das requisições, o número do cartão nem a chave. O `500` registra a exceção com a rota, sem corpo.

## 9. Concorrência e consistência

- **R07 é garantida pela F03.** `PurchaseService.purchase` trava o evento com `EventCatalog.findOnSaleForUpdate` (que usa `EventRepository.findByIdForUpdate` como primeira carga) e só então conta as vagas e grava o ingresso, tudo numa transação. Compras do mesmo evento ficam em fila no lock, venham da vitrine ou da API. A F04 só precisa chamar o serviço **fora** de transação própria, para que o lock dure apenas a transação da F03.
- **Ordem dos erros sob concorrência.** O `422` é decidido sem tocar no banco (F04 e F03). O `404` e o `409` são decididos sob o lock, então uma compra nunca recebe `409` de um evento que já não está à venda nem `202` além da lotação.
- **Leituras da API** (`GET events` e `GET tickets`) não usam lock: são fotografias, como a vitrine. Entre a listagem e a compra, as vagas podem mudar; a compra decide de novo sob o lock.
- **Dimensionamento para 30 requisições simultâneas** (CX-07, decisão da seção 5.2):
  - Uma compra ocupa uma conexão só durante a transação (`open-in-view=false`, F01): espera do lock + leitura do evento + contagem + dois `INSERT`. Em container, cada transação leva poucos milissegundos (estimativa conservadora: 20 ms).
  - Com o pool padrão do Hikari (10 conexões), até 10 compras estão em transação ao mesmo tempo: uma com o lock e as outras esperando por ele. As outras 20 esperam uma conexão livre. Como as compras do mesmo evento são serializadas de qualquer jeito, aumentar o pool não acelera nada.
  - Pior caso da rodada: 30 × 20 ms ≈ 0,6 s. A espera máxima por conexão fica na mesma ordem, contra o `connection-timeout` padrão de 30 s: folga de mais de 30 vezes. A espera pelo lock não tem timeout (sem `lock_timeout`), e não há ciclo: cada compra trava um evento só.
  - O Tomcat atende as 30 conexões ao mesmo tempo (`threads.max` padrão 200). O worker de pagamento da F03 usa uma conexão por job, por poucos milissegundos, a cada 200 ms.
  - O teste `PartnerPurchaseHttpConcurrencyTest` (seção 10) confere a premissa (pool ≥ 5, `connection-timeout` ≥ 10 s, `server.tomcat.threads.max` ≥ 30, lidos da configuração efetiva) e mede cada rodada (menos de 10 s). Se a F01 mudar esses valores para baixo, o teste aponta a diferença antes do contrato.
- **Sem estado na F04.** A cadeia é stateless e não há cache: duas instâncias da aplicação dariam o mesmo resultado, porque o lock é no banco.

## 10. Estratégia de testes

**Gates** (`./scripts/gates.sh`, em container, `./mvnw verify` com Surefire): classes `*Test` em `src/test/java/br/com/catraca/partner/`.

- Integração com PostgreSQL real do perfil de gates (`db-test`), estendendo `IntegrationTestBase`, que limpa o banco e reinicia o `AdjustableClock` antes de cada teste. Eventos pelo `fixtures` (`draftEvent`, `publishedEvent`, `cancelledEvent`) ou pelo `EventService` real da F02; ingressos em cada status, canal e com check-in pelo `fixtures` (`ticket(…)`, `storefrontTicket`, `checkIn`, `refund`), que só usa transições aceitas pelos triggers; compras de verdade pelo `PurchaseService` da F03 e pela própria rota da API.
- Web: o `mvc` (`MockMvcTester`) da base, com o Spring Security ativo e as duas cadeias (F01 e F04) carregadas; `newBrowser()` quando o teste precisa da vitrine com login.
- JSON: o corpo é lido como árvore e comparado por **conjunto de chaves**, tipos e valores; os corpos de erro são comparados como texto exato (`{"error":"unauthorized"}`).
- Tempo: `AdjustableClock` parado; respostas do gateway aplicadas com `PaymentWorker.processDueJobs(Instant)`.
- Os testes não são `@Transactional` (como a base): cada requisição e cada fixture comitam de verdade.
- O teste de concorrência HTTP sobe o servidor de verdade: a classe estende `IntegrationTestBase` e declara `@SpringBootTest(webEnvironment = RANDOM_PORT)`, que prevalece sobre o `@SpringBootTest` herdado (contexto próprio em cache, com os mesmos beans de teste). As requisições saem de um `java.net.http.HttpClient` para `http://localhost:<porta>` e passam por Tomcat, filtro, controller, Jackson, pool e lock.

| Classe | Tipo | O que prova |
| ------ | ---- | ----------- |
| `PartnerPropertiesTest` | unitário (`ApplicationContextRunner` com `PartnerConfiguration`) | Padrão `catraca-parceiro-demo` sem variável; `PARTNER_API_KEY=outra` → `outra`; `PARTNER_API_KEY=` (vazia) e só espaços → contexto não sobe; `toString` não contém a chave |
| `PartnerApiKeyFilterTest` | unitário (requisição, resposta e cadeia simuladas) | Sem cabeçalho, vazio, chave errada, mesmo prefixo, maiúsculas diferentes, chave com um caractere a mais → `401`, corpo exato, `Content-Type: application/json`, cadeia **não** chamada, contexto de segurança vazio; chave certa → cadeia chamada uma vez, autenticação com `ROLE_PARTNER` |
| `PartnerEventResponseTest` | unitário | `formatStartsAt`: `2027-01-16T00:00:00Z` → `2027-01-15T21:00:00-03:00`; instante com segundos e nanossegundos → segundos mantidos, sem frações; offset sempre `-03:00` |
| `PartnerPurchaseRequestTest` | unitário | Strings → valores exatos (sem trim); campo ausente e `null` → `null`; número, booleano, objeto e array no campo → exceção; corpo `[]`, string, número e `null` → exceção; campo extra ignorado |
| `PartnerTicketResponseTest` | unitário | Os 5 status saem como `pending`, `confirmed`, `declined`, `cancelled`, `refunded` (fixa o `apiValue()` que o contrato usa); `checkedIn` falso sem check-in e verdadeiro com check-in |
| `web.PartnerSecurityIntegrationTest` | integração web | As três rotas e uma rota inexistente, sem chave e com chave errada → `401` com corpo exato, sem `Set-Cookie`, sem `Location`; `401` vem antes de `422` (corpo inválido + evento inexistente sem chave → `401`); com chave, POST sem CSRF e sem cookie → `202`; nenhuma sessão criada; a cadeia da F01 continua igual: `GET /organizador/eventos` e `GET /meus-ingressos` com `X-Api-Key` → `302 /entrar`, `GET /` → `200` sem exigir chave |
| `web.PartnerEventsApiIntegrationTest` | integração web | Lista vazia → `[]`; só publicados (rascunho e cancelado fora); cada item com exatamente as 5 chaves e os tipos certos; `priceCents` = preço em centavos; `availableSeats` = lotação − pendentes − confirmados (recusado, cancelado e estornado não contam), e `0` em evento esgotado, que continua na lista (D4); ordem por `startsAt` (e por id no empate); `startsAt` no formato de D5; publicado com data passada continua na lista |
| `web.PartnerPurchaseApiIntegrationTest` | integração web | `202` com exatamente `ticketId`, `code`, `status`; `status` = `pending`; `ticketId` `tkt_` + 8 e `code` `^[A-HJ-NP-Z2-9]{8}$`; ingresso `PENDING`, `PARTNER_API`, `participantId` nulo, `buyerEmail` e `cardLast4` gravados; campo extra ignorado; cada caso de `422` da seção 8 sem criar ingresso; `404` em inexistente, rascunho e cancelado; `409` em esgotado; matriz de ordem (corpo inválido em inexistente, rascunho, cancelado e esgotado → `422`; corpo válido em inexistente/rascunho/cancelado → `404`; esgotado → `409`); CA-F04-06: compra com o e-mail de `testUsers.participant()` não aparece em `/meus-ingressos` dele (`newBrowser().loginAs(...)`) e fica com `participantId` nulo |
| `web.PartnerTicketsApiIntegrationTest` | integração web | Exatamente as 5 chaves; os 5 status em minúsculas; `checkedIn` falso e verdadeiro (`fixtures.checkIn`, sem mudar o status; estornado com check-in → `refunded` e `true`); ingresso comprado na vitrine (`PurchaseCommand.storefront`) é consultado; resposta do gateway aplicada (`processDueJobs`) aparece na consulta; inexistente e id em formato qualquer → `404 ticket_not_found` |
| `web.PartnerApiErrorsIntegrationTest` | integração web | Com chave: rota inexistente e método errado (`DELETE /api/partner/events`, `POST /api/partner/tickets/x`) → `404 {"error":"not_found"}`; `Accept: text/html` → resposta JSON igual; `PurchaseService` simulado (`@MockitoBean`) lançando `RuntimeException` → `500 {"error":"internal_error"}`; um advice global de teste com `@ExceptionHandler(Exception.class)` não captura as exceções da API (precedência) |
| `web.PartnerPurchaseHttpConcurrencyTest` | concorrência (servidor real) | Duas rodadas, cada uma num evento novo de lotação 5: 30 requisições HTTP liberadas juntas por `CountDownLatch` → exatamente 5 × `202` e 25 × `409`, nenhum outro status; 5 ingressos `PARTNER_API` com `participantId` nulo; códigos distintos; vagas ocupadas = 5; cada rodada termina em menos de 10 s (timeout de 15 s por requisição); premissa de dimensionamento da seção 9 lida da configuração efetiva |

**Aceitação** (`scripts/aceitacao/F04.sh`): bash, fim de linha LF, bit de execução commitado, roda em Linux e macOS. Roda do host contra o ambiente subido por `./scripts/up.sh` **no modo padrão**, com `curl`, `scripts/login.sh`, `scripts/post.sh` e `docker compose exec -T db psql` (também para ler JSON). Cria os próprios eventos com sufixo único, então pode rodar mais de uma vez sem derrubar o ambiente. Reproduz com asserções os itens `CT-F04-01` a `CT-F04-10` do contrato, imprime `ok CT-F04-NN <título>` ou `FALHA CT-F04-NN: <detalhe>` por item (todos os itens rodam, mesmo depois de uma falha), termina com `F04: N ok, M falhas` e sai com código ≠ 0 se algum falhar. Não depende de jq nem de nada além de bash 3.2, curl e Docker. Dispara primeiro a compra lenta do CX-06 e verifica os outros itens enquanto espera (duração alvo: menos de 90 s). É chamado pelo agregador `scripts/aceitacao.sh` da F01 e pelo item `CT-F04-12`.

| Critério | Gates (`br.com.catraca.partner…`) | Aceitação / contrato |
| -------- | --------------------------------- | -------------------- |
| CA-F04-01 | `PartnerEventResponseTest`, `web.PartnerEventsApiIntegrationTest` | CT-F04-03 |
| CA-F04-02 | `web.PartnerPurchaseApiIntegrationTest` | CT-F04-05 |
| CA-F04-03 | `PartnerPurchaseRequestTest`, `web.PartnerPurchaseApiIntegrationTest`, `web.PartnerSecurityIntegrationTest` (401 primeiro) | CT-F04-06, CT-F04-07 |
| CA-F04-04 | `PartnerTicketResponseTest`, `web.PartnerTicketsApiIntegrationTest` | CT-F04-08 |
| CA-F04-05 | `PartnerApiKeyFilterTest`, `PartnerPropertiesTest`, `web.PartnerSecurityIntegrationTest` | CT-F04-01, CT-F04-02 |
| CA-F04-06 | `web.PartnerPurchaseApiIntegrationTest` | CT-F04-05 |
| CX-05 | `web.PartnerEventsApiIntegrationTest`, `web.PartnerPurchaseApiIntegrationTest` (rascunho → 404) | CT-F04-04 |
| CX-06 | `web.PartnerTicketsApiIntegrationTest` (recusa aplicada pelo worker), `web.PartnerEventsApiIntegrationTest` (recusado não ocupa vaga), `web.PartnerPurchaseApiIntegrationTest` (409) | CT-F04-09 (tempos reais) |
| CX-07 | `web.PartnerPurchaseHttpConcurrencyTest`, `web.PartnerTicketsApiIntegrationTest` (ingresso da vitrine) | CT-F04-10 |

Todos os critérios também entram pelos itens `CT-F04-11` (gates) e `CT-F04-12` (script de aceitação).

## 11. Riscos e pontos de integração

1. **Interfaces da F01 já fixadas na spec aprovada dela** e usadas aqui pelo nome: acessores de `Event` e `Ticket`, `TicketStatus.apiValue()`, `Ticket.isCheckedIn()`, `TicketRepository`, `IntegrationTestBase` e `DomainFixtures`. O único ponto a confirmar na E5 é o `webEnvironment = RANDOM_PORT` declarado na subclasse da `IntegrationTestBase`. Se o Spring recusar a combinação, o teste de concorrência fica com a mesma configuração (`@SpringBootTest(webEnvironment = RANDOM_PORT)` + `@Import(TestSupportConfiguration.class)`) sem estender a base, e chama `databaseCleaner.clean()` e `clock.reset()` no próprio `@BeforeEach`.
2. **Cadeia web da F01:** a F04 depende do matcher negado para `/api/partner/**` (`identity.WebSecurityConfig`). Se a cadeia da F01 também casar o caminho, a requisição sem chave poderia receber `302 /entrar` ou `403` de CSRF. O `PartnerSecurityIntegrationTest` falha nesse caso; o ajuste é na F01.
3. **Advices globais de outras features:** a precedência `HIGHEST_PRECEDENCE` do advice da F04 resolve a disputa. O `PartnerApiErrorsIntegrationTest` prova isso com um advice global de teste.
4. **Jackson 3:** pacotes `tools.jackson.*`; nomes de métodos de `JsonNode` mudaram em relação ao 2.x (por exemplo, `isTextual()` → `isString()`). Conferir no javadoc da versão trazida pelo Spring Boot 4.2.1 durante a E3; a regra de D1 não muda.
5. **`PurchaseService` em transação alheia:** se alguém anotar o controller ou um serviço intermediário da F04 com `@Transactional`, o lock do evento passaria a durar a requisição inteira. O teste de concorrência HTTP mede o tempo da rodada e mostraria a degradação.
6. **Ganchos da vitrine (F03) no contrato:** CX-06 e CX-07 leem `data-role="sold-out"`, `data-role="purchase-form"`, `data-col="available-seats"`, `data-ticket-id`, `data-col="code"` e o `?compra=` do redirecionamento. Se a F03 mudar um gancho, este contrato muda junto.
7. **Banco no contrato:** o `psql` usa usuário e banco `catraca` no serviço `db` (F01). O contrato só **altera** ingressos e eventos criados pela própria API ou pela interface, com as transições que os triggers da F01 aceitam: `PENDING → CANCELLED`, `CONFIRMED → REFUNDED`, `PUBLISHED → CANCELLED` (com `cancelled_at`) e `checked_in_at` em ingresso `CONFIRMED`. Não insere ingressos: todos os códigos continuam saindo do gerador de `shared.Ids`, e as verificações globais de código do script da F03 continuam valendo.
8. **Tempo no CX-06:** a F03 sorteia a recusa lenta entre 31 e 38 s. O contrato verifica `pending` aos 25 s e `declined` aos 45 s, e confere no banco que o intervalo entre a compra e a resposta aplicada ficou entre 30 e 40 s. Uma máquina lenta atrasa o ciclo do worker, mas não muda o `dueAt`.
9. **W4 em paralelo (F05 e F06):** a F04 só cria arquivos no pacote `partner`, em `catraca-partner.properties` e em `scripts/aceitacao/F04.sh`, e não registra seção na página de gestão. O único arquivo compartilhado é o README (linhas novas na tabela "Endereços"); conflito ali se resolve no merge da PR, sem mudar código.
10. **Listagem crescendo entre execuções:** contratos e scripts criam eventos a cada execução, e a listagem traz todos os publicados. As verificações procuram o evento pelo id e conferem estrutura em todos os itens, sem supor tamanho fixo.

## 12. Questões em aberto

Nenhuma.
