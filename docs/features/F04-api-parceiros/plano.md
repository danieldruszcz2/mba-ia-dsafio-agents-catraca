# Plano F04: API de parceiros

## Pré-requisitos

- Features que precisam estar na `main`: F01 (harness, `identity.WebSecurityConfig` com `/api/partner/**` excluído, entidades com `TicketStatus.apiValue()`, `testsupport`), F02 (`EventCatalog`, `SeatService`, `EventService`) e F03 (`PurchaseService`, gateway simulado e worker, vitrine com os ganchos `data-*`).
- Branch: `feat/F04-api-parceiros`, na própria worktree (W4 em paralelo com F05 e F06).
- As interfaces consumidas estão fixadas nas specs aprovadas de F01, F02 e F03 e listadas na seção 4 da spec da F04. Se algum nome na `main` divergir, use o da `main` sem mudar a semântica e registre a diferença na PR.
- A F04 não cria migration, não adiciona dependência ao `pom.xml` (os starters vêm da F01) e não edita arquivos de outras features, nem o `application.properties`. Fora do pacote `br.com.catraca.partner` só cria `src/main/resources/catraca-partner.properties` e `scripts/aceitacao/F04.sh`, e acrescenta linhas ao README.

## Etapas

Etapas pequenas, em ordem. Cada uma termina com `./scripts/gates.sh` verde e um commit. Todos os testes são classes `*Test` (Surefire); os de integração estendem `IntegrationTestBase` e usam o `testsupport` da F01 sem editá-lo.

### E1: Chave, cadeia de segurança e formato de erro

- **Fazer:**
  - `PartnerProperties` (`record`, `@Validated`, `@NotBlank`, `@DefaultValue(DEMO_API_KEY)`, `toString` sem a chave), `PartnerConfiguration` (`@EnableConfigurationProperties`, `@PropertySource("classpath:catraca-partner.properties")`) e `catraca-partner.properties` com `catraca.partner.api-key=${PARTNER_API_KEY:catraca-parceiro-demo}`.
  - `PartnerError` e `PartnerErrors` (`entity` e `write`, com `Content-Type: application/json` e bytes UTF-8 pelo `getOutputStream()`).
  - `PartnerApiKeyFilter` com `MessageDigest.isEqual` (recebida como primeiro argumento). O filtro **não** é bean.
  - `PartnerSecurityConfiguration` com a cadeia da seção 3 da spec: `securityMatcher`; stateless; sem CSRF, form login, basic, logout, request cache e anônimo; filtro antes do `AnonymousAuthenticationFilter`; `hasRole("PARTNER")`; pontos de entrada em JSON.
  - `PartnerApiController` só com a rota coringa `@RequestMapping("/**")` → `404 not_found`.
  - `PartnerApiExceptionHandler` só com o `@ExceptionHandler(Exception.class)` → `500 internal_error`, com `basePackageClasses` e `@Order(HIGHEST_PRECEDENCE)`.
- **Arquivos:** `src/main/java/br/com/catraca/partner/{PartnerProperties,PartnerConfiguration,PartnerError,PartnerErrors,PartnerApiKeyFilter,PartnerSecurityConfiguration}.java`, `src/main/java/br/com/catraca/partner/web/{PartnerApiController,PartnerApiExceptionHandler}.java`, `src/main/resources/catraca-partner.properties`.
- **Testes adicionados:**
  - `PartnerPropertiesTest`: padrão, `PARTNER_API_KEY=outra`, valor vazio ou só com espaços impede a subida, `toString`.
  - `PartnerApiKeyFilterTest`: todas as variantes de chave da seção 10 da spec; cadeia não chamada no `401`; autenticação `ROLE_PARTNER` com a chave certa.
  - `web.PartnerSecurityIntegrationTest`, parte 1:
    - sem chave e com chave errada em `/api/partner/events`, `/api/partner/events/evt_x/purchases`, `/api/partner/tickets/tkt_x` e `/api/partner/qualquer` → `401` com corpo exato e sem `Set-Cookie`/`Location`;
    - com chave, rota inexistente → `404 not_found`;
    - nenhuma sessão criada;
    - cadeia da F01 intacta: `/organizador/eventos` e `/meus-ingressos` com `X-Api-Key` → `302 /entrar`, e `GET /` → `200`.
- **Pronto quando:** nenhuma rota sob `/api/partner/**` responde sem a chave; a vitrine e a área do organizador continuam com o comportamento da F01 (o filtro não virou filtro de servlet global); o `AccessControlIntegrationTest` da F01 continua verde; a aplicação sobe no modo padrão com a chave do README; gates verdes.

### E2: Listagem de eventos à venda

- **Fazer:** `PartnerEventResponse` (`of`; `formatStartsAt` com `EventService.ZONE`, `truncatedTo(SECONDS)` e o padrão `uuuu-MM-dd'T'HH:mm:ssxxx`); `PartnerEventQuery.listOnSale()` (`EventCatalog.listOnSale()` + `SeatService.availableSeats(Collection<Event>)` numa transação somente leitura, na ordem do catálogo); rota `GET /api/partner/events` com `ResponseEntity` e `contentType(APPLICATION_JSON)`.
- **Arquivos:** `src/main/java/br/com/catraca/partner/{PartnerEventResponse,PartnerEventQuery}.java`, `PartnerApiController.java`.
- **Testes adicionados:**
  - `PartnerEventResponseTest`: conversão de fuso, segundos, sem frações, offset `-03:00`.
  - `web.PartnerEventsApiIntegrationTest`: lista vazia `[]`; rascunho e cancelado fora; exatamente as 5 chaves e os tipos; `priceCents`; `availableSeats` com cada status de ingresso; esgotado na lista com `0`; ordem por `startsAt` e id; publicado com data passada na lista (relógio adiantado); `Accept: text/html` ainda devolve JSON.
- **Pronto quando:** CA-F04-01 e a parte de listagem do CX-05 estão cobertos; a listagem faz uma consulta de vagas para todos os itens (sem N+1); gates verdes.

### E3: Compra pela API

- **Fazer:**
  - `PartnerPurchaseRequest.from(JsonNode)` e `InvalidPartnerRequestException`, com as regras de D1. Conferir no javadoc do Jackson 3 trazido pelo Boot 4.2.1 o nome do teste de nó string (`isString()`).
  - `PartnerPurchaseResponse.of(Accepted)`, com o status por `apiValue()`.
  - Rota `POST /api/partner/events/{eventId}/purchases` com `@RequestBody JsonNode`, **sem** `consumes` e **sem** `@Transactional`. Chama `PurchaseService.purchase(PurchaseCommand.partner(...))` e faz o `switch` exaustivo da seção 3 da spec.
  - No advice: o handler de `InvalidPartnerRequestException`, `HttpMessageNotReadableException` e `HttpMediaTypeNotSupportedException` → `422 invalid_request`.
- **Arquivos:** `src/main/java/br/com/catraca/partner/{PartnerPurchaseRequest,InvalidPartnerRequestException,PartnerPurchaseResponse}.java`, `PartnerApiController.java`, `PartnerApiExceptionHandler.java`.
- **Testes adicionados:**
  - `PartnerPurchaseRequestTest`: todos os casos da seção 10 da spec.
  - `web.PartnerPurchaseApiIntegrationTest`:
    - `202` com exatamente 3 chaves e os formatos;
    - ingresso `PENDING`, `PARTNER_API`, `participantId` nulo;
    - campo extra ignorado;
    - cada `422` da seção 8, sem criar ingresso;
    - `404` em evento inexistente, rascunho e cancelado; `409` em esgotado;
    - matriz de ordem;
    - CA-F04-06 com o e-mail de `testUsers.participant()`: o ingresso não aparece em `/meus-ingressos` (`newBrowser().loginAs(...)`).
  - `web.PartnerSecurityIntegrationTest`, parte 2: POST com chave, sem CSRF e sem cookie → `202`; corpo inválido + evento inexistente sem chave → `401`.
- **Pronto quando:** CA-F04-02, CA-F04-03 e CA-F04-06 estão cobertos e a ordem `401 → 422 → 404 → 409` está provada pela camada HTTP; gates verdes.

### E4: Consulta de ingresso

- **Fazer:** `PartnerTicketResponse.of(Ticket)` (status por `getStatus().apiValue()`, `checkedIn` por `isCheckedIn()`); `PartnerTicketQuery.find` (`TicketRepository.findById`, somente leitura); rota `GET /api/partner/tickets/{ticketId}` → `200` ou `404 ticket_not_found`.
- **Arquivos:** `src/main/java/br/com/catraca/partner/{PartnerTicketResponse,PartnerTicketQuery}.java`, `PartnerApiController.java`.
- **Testes adicionados:**
  - `PartnerTicketResponseTest`: os 5 valores de status e `checkedIn`.
  - `web.PartnerTicketsApiIntegrationTest`:
    - exatamente 5 chaves;
    - cada status em minúsculas, montado por `fixtures.ticket(…)`;
    - `checkedIn` verdadeiro sem mudar o status (`fixtures.checkIn`); estornado com check-in (`fixtures.refund`) → `refunded` e `true`;
    - ingresso da vitrine consultável;
    - resposta do gateway aplicada por `processDueJobs(Instant)` aparece como `confirmed`/`declined`;
    - inexistente e id qualquer → `404`.
- **Pronto quando:** CA-F04-04 e a parte de consulta do CX-07 estão cobertos; gates verdes.

### E5: Erros transversais e concorrência pela camada HTTP

- **Fazer:** nenhuma mudança de produção esperada. São testes que fixam o comportamento fora do caminho feliz e a premissa de dimensionamento da seção 9 da spec. Se um teste falhar, corrija o código (cadeia, advice, transação), não o teste.
- **Arquivos:** `src/test/java/br/com/catraca/partner/web/{PartnerApiErrorsIntegrationTest,PartnerPurchaseHttpConcurrencyTest}.java` e, em `src/test`, o advice global só de teste usado pelo primeiro.
- **Testes adicionados:**
  - `web.PartnerApiErrorsIntegrationTest`: rota e método inexistentes → `404 not_found`; `PurchaseService` simulado com `@MockitoBean` lançando exceção → `500 internal_error`; um advice global de teste com `@ExceptionHandler(Exception.class)` não captura as exceções da API.
  - `web.PartnerPurchaseHttpConcurrencyTest`, com `@SpringBootTest(webEnvironment = RANDOM_PORT)` sobre a `IntegrationTestBase` e `java.net.http.HttpClient`:
    - 2 rodadas × 30 requisições liberadas por `CountDownLatch`, cada rodada num evento novo de lotação 5 → 5 × `202` e 25 × `409`, nada mais;
    - 5 ingressos `PARTNER_API` com códigos distintos;
    - rodada em menos de 10 s, com timeout de 15 s por requisição;
    - pool Hikari ≥ 5, `connection-timeout` ≥ 10 s e `server.tomcat.threads.max` ≥ 30 na configuração efetiva.
- **Pronto quando:** o teste de concorrência passa 10 vezes seguidas em container, como nos gates (`./scripts/gates.sh -Dtest=PartnerPurchaseHttpConcurrencyTest -Dsurefire.rerunFailingTestsCount=0`), e nos gates completos; todo erro da API sai em JSON.

### E6: Script de aceitação, execução do contrato e documentação

- **Fazer:**
  - `scripts/aceitacao/F04.sh` conforme a seção 10 da spec:
    - reproduz `CT-F04-01` a `CT-F04-10` com asserções, com os ajudantes da seção 1.1 do contrato;
    - imprime uma linha `ok CT-F04-NN <título>` ou `FALHA CT-F04-NN: <detalhe>` por item, `F04: N ok, M falhas` no fim, e sai com código ≠ 0 se algum item falhar;
    - usa `curl`, `scripts/login.sh`, `scripts/post.sh` e `docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At` (JSON lido como `jsonb`, sem `jq`);
    - dispara primeiro a compra lenta do CX-06 e verifica os outros itens enquanto espera;
    - cria eventos com sufixo único por execução;
    - bash 3.2, LF, Linux e macOS, commitado com `git add --chmod=+x`.
  - Num clone limpo em Linux (WSL), rodar `./scripts/up.sh` no modo padrão, `./scripts/aceitacao/F04.sh`, `./scripts/aceitacao.sh` (o agregador da F01 chama o script novo) e todos os itens do `contrato.md`. Corrigir o código até tudo bater; o contrato não muda sem revisão.
  - README:
    - na tabela "Endereços", as três rotas da API (`GET /api/partner/events`, `POST /api/partner/events/{eventId}/purchases`, `GET /api/partner/tickets/{ticketId}`);
    - uma linha dizendo que a chave pode ser trocada por `PARTNER_API_KEY`. A chave de demonstração já está na seção Credenciais.
- **Arquivos:** `scripts/aceitacao/F04.sh`, `README.md`.
- **Testes adicionados:** `scripts/aceitacao/F04.sh`.
- **Pronto quando:** todos os itens `CT-F04-NN` passam no clone limpo com os tempos reais do gateway; `./scripts/aceitacao/F04.sh` sai com 0 contra o ambiente no modo padrão; gates verdes; README atualizado.

## Definição de pronto da feature

- [ ] Todas as etapas concluídas
- [ ] `./scripts/gates.sh` verde
- [ ] `./scripts/aceitacao/F04.sh` verde contra o ambiente subido por `./scripts/up.sh` no modo padrão
- [ ] Todo item do `contrato.md` executável no ambiente subido por `./scripts/up.sh`
- [ ] `AGENTS.md` e README atualizados, se a feature mudou comandos, rotas ou credenciais
