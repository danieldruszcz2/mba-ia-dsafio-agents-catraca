# Plano F03: Vitrine e compra

## Pré-requisitos

- Features que precisam estar na `main`: F01 (Fundação e identidade) e F02 (Gestão de eventos).
- Branch: `feat/F03-vitrine-compra`
- Antes da E1, confira na `main` os nomes que a F01 entregou e que a spec lista como "a conferir" (seção 4: enums, repositórios, métodos de `shared.Ids` para o id `tkt_...` e para o código do ingresso, API de `testsupport`, arquivos do placeholder de `GET /`), além do usuário e do banco do Postgres e do formato de `scripts/post.sh` e `scripts/csrf.sh` (seção 11). Use esses nomes sem mudar a semântica da spec. As interfaces da F02 (`EventCatalog`, `SeatService`, `EventService` e rotas do organizador) já estão fixadas na spec.

## Etapas

Etapas pequenas, em ordem. Cada uma termina com gates verdes e um commit. Todos os testes são classes `*Test` (Surefire); os de integração estendem `IntegrationTestBase` e usam o `testsupport` da F01 sem editá-lo.

### E1: Base do pacote `sales` e regras puras

- **Fazer:** configuração do pacote (`SalesConfiguration` com `@EnableScheduling`, `@EnableConfigurationProperties(GatewayProperties.class)`, `@PropertySource("classpath:catraca-sales.properties")` e o bean padrão de `TicketCodeSource`, que só delega ao gerador de código de `shared.Ids`); `GatewayProperties`; `PurchaseCommand` (invariantes, fábricas `storefront`/`partner`, anotações de validação, `toString` com cartão mascarado); `PurchaseResult`; `PurchaseValidator` (usa o `Validator` do Spring e mapeia violações para `InvalidRequest.Field`); `TicketCodeSource` (interface do pacote, sem alfabeto nem sorteio próprios); `TicketStatusLabels`.
- **Arquivos:** `src/main/java/br/com/catraca/sales/{SalesConfiguration,GatewayProperties,PurchaseCommand,PurchaseResult,PurchaseValidator,TicketCodeSource,TicketStatusLabels}.java`, `src/main/resources/catraca-sales.properties`.
- **Testes adicionados:** `PurchaseCommandTest` (invariantes de canal, `toString` sem o número completo), `PurchaseValidatorTest`, `TicketStatusLabelsTest`, `GatewayPropertiesTest` (padrão 1, `GATEWAY_DELAY_SCALE`, negativo falha), `SalesSchemaIntegrationTest` (índice único em `tickets.code`, FKs e triggers de guarda de que a F03 depende, seção 6 da spec).
- **Pronto quando:** todas as regras de validação da seção 8 da spec têm teste; a aplicação sobe com fator 1 sem variável definida; gates verdes.

### E2: Gateway simulado

- **Fazer:** `PaymentGateway`, `PaymentDecision`, `SimulatedPaymentGateway` (tabela da seção 3 da spec, sorteio uniforme em ms, multiplicação pelo fator, `RandomGenerator` injetável no construtor de teste); log de subida `Gateway simulado ativo: fator de atraso <fator>` e `WARN` quando o fator for diferente de 1.
- **Arquivos:** `src/main/java/br/com/catraca/sales/{PaymentGateway,PaymentDecision,SimulatedPaymentGateway}.java`.
- **Testes adicionados:** `SimulatedPaymentGatewayTest`: cada final (`0001`–`0004`, `9999`, `0000`) → resultado; 10 000 sorteios por faixa dentro de [2000, 4000] ms e [31000, 38000] ms; fator 0 → atraso zero; fator 0,01 → faixas proporcionais.
- **Pronto quando:** a tabela inteira do gateway está coberta e os limites das faixas foram verificados; gates verdes.

### E3: Serviço de compra

- **Fazer:** `PurchaseService.purchase` (`@Transactional`) na ordem da spec: validação → `eventId` em branco → `EventCatalog.findOnSaleForUpdate` (lock e "à venda" numa chamada; nenhuma carga do evento antes) → `SeatService.availableSeats` → gateway → `Ticket` `PENDING` (id `tkt_...` de `shared.Ids`; código por `TicketCodeSource` com `existsByCode`, até 5 tentativas; `priceCents` do evento; `cardLast4`; `createdAt` pelo `Clock`) → `PaymentJob` (`dueAt = createdAt + atraso`). `SalesTicketRepository` com `existsByCode`. Log `INFO` da compra aceita sem o número completo do cartão.
- **Arquivos:** `src/main/java/br/com/catraca/sales/{PurchaseService,SalesTicketRepository}.java`. Se precisar, um ajudante local de testes `src/test/java/br/com/catraca/sales/SalesTestData.java` sobre `TestUsers`, `DomainFixtures` e o `EventService` da F02 (sem editar o `testsupport`).
- **Testes adicionados:** `PurchaseServiceIntegrationTest`: `acceptedIsPendingAndOccupiesSeat`, `invalidCardCreatesNothing` (inclusive com evento esgotado, inexistente e cancelado), `draftOrCancelledIsNotAvailable` (inclusive `eventId` nulo e em branco), `soldOutWhenNoSeat`, `recordsCurrentPrice`, `codeFromSharedIds`, `codeCollisionRetries` (`TicketCodeSource` de teste), `partnerHasNoParticipant`, `fullCardNumberNeverLogged`.
- **Pronto quando:** a ordem `InvalidRequest` → `EventNotAvailable` → `SoldOut` está provada; ingresso e job nascem na mesma transação; gates verdes.

### E4: Prova de concorrência (R07)

- **Fazer:** teste de concorrência contra o PostgreSQL real. Nenhuma mudança de produção é esperada. Se o teste falhar, corrija o serviço (lock, ordem das leituras), não o teste.
- **Arquivos:** `src/test/java/br/com/catraca/sales/PurchaseConcurrencyTest.java`.
- **Testes adicionados:** `PurchaseConcurrencyTest`: 5 rodadas × 30 threads liberadas por `CountDownLatch` num evento novo de lotação 5 → exatamente 5 `Accepted` e 25 `SoldOut`, 5 ingressos no banco, códigos distintos; variante com os dois canais misturados; amostrador de `occupiedSeats` (máximo ≤ 5); cenário com recusas e worker em paralelo (ocupadas ≤ 5 o tempo todo). Timeout de 60 s por rodada.
- **Pronto quando:** o teste passa 10 vezes seguidas em container, como nos gates (`-Dsurefire.rerunFailingTestsCount=0`), e nos gates.

### E5: Worker de pagamento

- **Fazer:** `PaymentJobQueue` (`EntityManager`: consulta nativa `… FOR UPDATE SKIP LOCKED LIMIT 1` e marcação de `processedAt`); atualização condicional em `SalesTicketRepository` (`update Ticket … where id = :id and status = PENDING`, devolve as linhas afetadas; o trigger da F01 é só a segunda barreira); `PaymentJobProcessor` (uma transação por job); `PaymentWorker` (`@Scheduled(fixedDelay = 200)`, `processDueJobs()`, `processDueJobs(Instant)`, logs "aplicada"/"ignorada", erro de um ciclo não derruba o agendamento).
- **Arquivos:** `src/main/java/br/com/catraca/sales/{PaymentJobQueue,PaymentJobProcessor,PaymentWorker}.java`, `SalesTicketRepository.java`.
- **Testes adicionados:** `PaymentWorkerIntegrationTest` (relógio parado no `AdjustableClock`, jobs com `dueAt` futuro): `appliesOnlyWhenDue`, `approveConfirmsAndDeclineDeclines`, `declineFreesSeat`, `onlyPendingIsUpdated` (`CANCELLED`, `REFUNDED`, `CONFIRMED` e `DECLINED` intactos, levados até lá pelas transições permitidas pelos triggers; job marcado processado), `concurrentWorkersProcessEachJobOnce` (4 threads, 50 jobs), `overdueJobsAfterRestart`.
- **Pronto quando:** cada job é aplicado no máximo uma vez, só em ingresso pendente, e sobrevive a reinício; gates verdes.

### E6: Vitrine pública

- **Fazer:** substituir o placeholder que a F01 deixou em `GET /` (repasse explícito da F01: remover o controller/template indicados no repasse; é a única edição fora de `sales`). `StorefrontController` com `GET /` (`EventCatalog.listOnSale()` + `SeatService.availableSeats(Collection<Event>)`, sem N+1) e `GET /eventos/{id}` (`findOnSale` + `availableSeats(event)`); templates `vitrine/lista.html`, `vitrine/evento.html` e `vitrine/evento-indisponivel.html` sobre o `layout.html` da F01, com os ganchos `data-*` da spec; formatação de data (`America/Sao_Paulo`, `dd/MM/yyyy HH:mm`) e dinheiro (`shared.Money`); 404 renderizado pela própria vitrine; regra de exibição da página do evento (formulário, `Ingressos esgotados`, aviso de organizador de D4), com o papel lido do `CurrentUser`.
- **Arquivos:** `src/main/java/br/com/catraca/sales/web/StorefrontController.java`, `src/main/resources/templates/vitrine/{lista,evento,evento-indisponivel}.html`; remoção do placeholder da F01.
- **Testes adicionados:** `web.StorefrontPagesIntegrationTest` (MockMvc + PostgreSQL): só eventos à venda, na ordem do catálogo; vagas = lotação − ocupadas; esgotado mostra `Ingressos esgotados` no item da lista e no lugar do formulário (sem `name="cardNumber"`); rascunho e cancelado → 404 sem o nome do evento no corpo; visitante sem login → 200 com formulário; `organizerSeesNoticeWithoutForm`; lista vazia.
- **Pronto quando:** CA-F03-01 e a parte de CA-F03-06 da página estão cobertos; `GET /` responde a vitrine, sem mapeamento ambíguo; gates verdes.

### E7: Compra pela vitrine e Meus ingressos

- **Fazer:** `POST /eventos/{id}/comprar` com `@AuthenticationPrincipal CurrentUser user` e `PurchaseCommand.storefront(id, user.id(), user.email(), cardNumber)`, respostas 302/422/404/409. Sem checagem de papel no controller: visitante, papel errado e CSRF ausente ficam com a cadeia da F01 (sem editar o `SecurityFilterChain`). `MyTicketsController` com `GET /meus-ingressos` (consulta `findMyTickets` com projeção `MyTicketView`, join por id com `Event`, ordem mais recente primeiro; aviso de `?compra=` só para ingresso do próprio participante); template `vitrine/meus-ingressos.html`.
- **Arquivos:** `src/main/java/br/com/catraca/sales/web/{StorefrontController,MyTicketsController,PurchaseForm}.java`, `src/main/java/br/com/catraca/sales/MyTicketView.java`, `SalesTicketRepository.java`, `src/main/resources/templates/vitrine/{evento,meus-ingressos}.html`.
- **Testes adicionados:** `web.StorefrontPurchaseIntegrationTest`: `respondsWithoutWaitingGateway` (302 para `/meus-ingressos?compra=tkt_…`, ingresso pendente), `invalidCardShows422`, `soldOutAttemptShowsMessage` (409), `unavailableEventIs404`, `visitorRedirectedToLogin` (com CSRF válido → `302 /entrar`, zero ingressos), `visitorPurchaseIsNotReplayedAfterLogin` (depois do login, destino `/` e zero ingressos), `organizerGets403`, `missingCsrfIsRejected`, `buyerEmailIsAccountEmail`. `web.MyTicketsIntegrationTest`: rótulos exatos dos 5 status; só os próprios ingressos; inclui evento cancelado; compra da API com o mesmo e-mail não aparece; ordem mais recente primeiro; colunas evento, data, status, código e valor; `?compra=` de outro participante é ignorado; visitante → `302 /entrar`; organizador → `403`.
- **Pronto quando:** CX-02, CA-F03-02, CA-F03-06 e CA-F03-08 estão cobertos na camada web; gates verdes.

### E8: Fluxo de ponta a ponta, script de aceitação, contrato e documentação

- **Fazer:**
  - `SalesFlowIntegrationTest` nos gates (MockMvc com `BrowserSession`, `AdjustableClock`, worker agendado real): CX-02 com conta criada por `POST /cadastro` (→ `302 /entrar?cadastrado`, sem login automático) e depois login; CX-03 e CX-04 pelo `EventService` da F02; fluxos do gateway (`0001` confirmado, `0002`/`9999` recusados com vaga liberada, `0003`/`0004` só depois de avançar o relógio além de 31 s).
  - `scripts/aceitacao/F03.sh` conforme a seção 10 da spec: reproduz `CT-F03-01` a `CT-F03-15` com asserções, uma linha `ok`/`FALHA` por item, código de saída ≠ 0 se algum falhar; usa `scripts/login.sh`, `scripts/csrf.sh` e `scripts/post.sh` (sem extrair token de HTML); dispara as compras lentas primeiro. Bash, LF, Linux e macOS, commitado com `git add --chmod=+x`.
  - Num clone limpo em Linux (WSL): `./scripts/up.sh` no modo padrão, `./scripts/aceitacao/F03.sh` e todos os itens do `contrato.md`; corrigir o código até tudo bater (o contrato não muda sem revisão).
  - README: na seção "Decisões", os itens "Como R07 (lotação sob concorrência) foi garantida" e "Como a resposta assíncrona do gateway foi implementada"; na tabela "Endereços", a vitrine (`/`) e Meus ingressos (`/meus-ingressos`).
- **Arquivos:** `src/test/java/br/com/catraca/sales/SalesFlowIntegrationTest.java`, `scripts/aceitacao/F03.sh`, `README.md`.
- **Testes adicionados:** `SalesFlowIntegrationTest` (`signedUpParticipantBuys`, `draftHiddenThenPublishedShowsCapacity`, `capacityAndPriceRules`, `gatewayFlows`); `scripts/aceitacao/F03.sh`.
- **Pronto quando:** todos os itens `CT-F03-NN` passam no clone limpo com atrasos reais; `./scripts/aceitacao/F03.sh` sai com 0 contra o ambiente no modo padrão; gates verdes; README atualizado.

## Definição de pronto da feature

- [ ] Todas as etapas concluídas
- [ ] `./scripts/gates.sh` verde
- [ ] `./scripts/aceitacao/F03.sh` verde contra o ambiente subido por `./scripts/up.sh` no modo padrão
- [ ] Todo item do `contrato.md` executável no ambiente subido por `./scripts/up.sh`
- [ ] `AGENTS.md` e README atualizados, se a feature mudou comandos, rotas ou credenciais
