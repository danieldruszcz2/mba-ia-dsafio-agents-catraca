# Plano F03: Vitrine e compra

## Pré-requisitos

- Features que precisam estar na `main`: F01 (Fundação e identidade) e F02 (Gestão de eventos).
- Branch: `feat/F03-vitrine-compra`
- Antes da E1, confira na `main` os nomes reais que a F01 e a F02 entregaram (seção 4 da spec: enums, repositórios, tipo do id do usuário, tabelas e colunas, `CurrentUser`, `EventCatalog`, `SeatService`) e use esses nomes.

## Etapas

Etapas pequenas, em ordem. Cada uma termina com gates verdes e um commit.

### E1: Base do pacote `sales` e regras puras

- **Fazer:** configuração do pacote (`SalesConfiguration` com `@EnableScheduling`, `@EnableConfigurationProperties(GatewayProperties.class)` e `@PropertySource("classpath:catraca-sales.properties")`); `GatewayProperties`; `PurchaseCommand` (invariantes, fábricas `storefront`/`partner`, anotações de validação, `toString` com cartão mascarado); `PurchaseResult`; `PurchaseValidator` (usa o `Validator` do Spring e mapeia violações para `InvalidRequest.Field`); `TicketCodeGenerator` (`SecureRandom`, alfabeto de 32); `TicketStatusLabels`. Se a F01 tiver página provisória em `GET /` ou `/meus-ingressos`, remova-a.
- **Arquivos:** `src/main/java/br/com/catraca/sales/{SalesConfiguration,GatewayProperties,PurchaseCommand,PurchaseResult,PurchaseValidator,TicketCodeGenerator,TicketStatusLabels}.java`, `src/main/resources/catraca-sales.properties`.
- **Testes adicionados:** `PurchaseCommandTest` (invariantes de canal, `toString` sem o número completo), `PurchaseValidatorTest`, `TicketCodeGeneratorTest`, `TicketStatusLabelsTest`, `GatewayPropertiesTest` (padrão 1, `GATEWAY_DELAY_SCALE`, negativo falha), `SalesSchemaIT` (índice único em `tickets.code` e FKs de que a F03 depende).
- **Pronto quando:** todas as regras de validação da seção 8 da spec têm teste; a aplicação sobe com fator 1 sem variável definida; gates verdes.

### E2: Gateway simulado

- **Fazer:** `PaymentGateway`, `PaymentDecision`, `SimulatedPaymentGateway` (tabela da seção 3 da spec, sorteio uniforme em ms, multiplicação pelo fator, `RandomGenerator` injetável no construtor de teste); log de subida `Gateway simulado ativo: fator de atraso <fator>` e `WARN` quando o fator for diferente de 1.
- **Arquivos:** `src/main/java/br/com/catraca/sales/{PaymentGateway,PaymentDecision,SimulatedPaymentGateway}.java`.
- **Testes adicionados:** `SimulatedPaymentGatewayTest`: cada final (`0001`–`0004`, `9999`, `0000`) → resultado; 10 000 sorteios por faixa dentro de [2000, 4000] ms e [31000, 38000] ms; fator 0 → atraso zero; fator 0,01 → faixas proporcionais.
- **Pronto quando:** a tabela inteira do gateway está coberta e os limites das faixas foram verificados; gates verdes.

### E3: Serviço de compra

- **Fazer:** `PurchaseService.purchase` (`@Transactional`) na ordem da spec: validação → `findByIdForUpdate` → `EventCatalog.findOnSale` → `SeatService.availableSeats` → gateway → `Ticket` `PENDING` (código único com `existsByCode`, até 5 tentativas; `priceCents` do evento; `cardLast4`; `createdAt` pelo `Clock`) → `PaymentJob` (`dueAt = createdAt + atraso`). `SalesTicketRepository` com `existsByCode`. Log `INFO` da compra aceita sem o número completo do cartão.
- **Arquivos:** `src/main/java/br/com/catraca/sales/{PurchaseService,SalesTicketRepository}.java`; fixture de testes `src/test/java/br/com/catraca/sales/SalesFixtures.java` (evento publicado pelo `EventService` da F02, participante).
- **Testes adicionados:** `PurchaseServiceIT`: `acceptedIsPendingAndOccupiesSeat`, `invalidCardCreatesNothing` (inclusive com evento esgotado, inexistente e cancelado), `draftOrCancelledIsNotAvailable`, `soldOutWhenNoSeat`, `recordsCurrentPrice`, `codeCollisionRetries`, `partnerHasNoParticipant`.
- **Pronto quando:** a ordem `InvalidRequest` → `EventNotAvailable` → `SoldOut` está provada; ingresso e job nascem na mesma transação; gates verdes.

### E4: Prova de concorrência (R07)

- **Fazer:** teste de concorrência contra o PostgreSQL real. Nenhuma mudança de produção é esperada. Se o teste falhar, corrija o serviço (lock, ordem das leituras), não o teste.
- **Arquivos:** `src/test/java/br/com/catraca/sales/PurchaseConcurrencyIT.java`.
- **Testes adicionados:** `PurchaseConcurrencyIT`: 5 rodadas × 30 threads liberadas por `CountDownLatch` num evento novo de lotação 5 → exatamente 5 `Accepted` e 25 `SoldOut`, 5 ingressos no banco, códigos distintos; variante com os dois canais misturados; amostrador de `occupiedSeats` (máximo ≤ 5); cenário com recusas e worker em paralelo (ocupadas ≤ 5 o tempo todo). Timeout de 60 s por rodada.
- **Pronto quando:** o teste passa 10 vezes seguidas localmente (`-Dsurefire.rerunFailingTestsCount=0`) e nos gates.

### E5: Worker de pagamento

- **Fazer:** `PaymentJobQueue` (`EntityManager`: consulta nativa `… FOR UPDATE SKIP LOCKED LIMIT 1` e marcação de `processedAt`); atualização condicional em `SalesTicketRepository` (`update Ticket … where id = :id and status = PENDING`, devolve as linhas afetadas); `PaymentJobProcessor` (uma transação por job); `PaymentWorker` (`@Scheduled(fixedDelay = 200)`, `processDueJobs()`, `processDueJobs(Instant)`, logs "aplicada"/"ignorada", erro de um ciclo não derruba o agendamento).
- **Arquivos:** `src/main/java/br/com/catraca/sales/{PaymentJobQueue,PaymentJobProcessor,PaymentWorker}.java`, `SalesTicketRepository.java`.
- **Testes adicionados:** `PaymentWorkerIT`: `appliesOnlyWhenDue`, `approveConfirmsAndDeclineDeclines`, `declineFreesSeat`, `onlyPendingIsUpdated` (`CANCELLED`, `REFUNDED`, `CONFIRMED` e `DECLINED` intactos; job marcado processado), `concurrentWorkersProcessEachJobOnce` (4 threads, 50 jobs), `overdueJobsAfterRestart`.
- **Pronto quando:** cada job é aplicado no máximo uma vez, só em ingresso pendente, e sobrevive a reinício; gates verdes.

### E6: Vitrine pública

- **Fazer:** `StorefrontController` com `GET /` e `GET /eventos/{id}`; templates `vitrine/lista.html`, `vitrine/evento.html` e `vitrine/evento-indisponivel.html` sobre o `layout.html` da F01, com os ganchos `data-*` da spec; formatação de data (`America/Sao_Paulo`, `dd/MM/yyyy HH:mm`) e dinheiro (`shared.Money`); 404 renderizado pela própria vitrine; página do organizador sem formulário (Q4).
- **Arquivos:** `src/main/java/br/com/catraca/sales/web/StorefrontController.java`, `src/main/resources/templates/vitrine/{lista,evento,evento-indisponivel}.html`.
- **Testes adicionados:** `web.StorefrontPagesIT` (MockMvc + PostgreSQL): só eventos à venda; vagas = lotação − ocupadas; esgotado mostra `Ingressos esgotados` sem `name="cardNumber"`; rascunho e cancelado → 404 sem o nome do evento no corpo; visitante sem login → 200; organizador sem formulário.
- **Pronto quando:** CA-F03-01 e a parte de CA-F03-06 da página estão cobertos; gates verdes.

### E7: Compra pela vitrine e Meus ingressos

- **Fazer:** `POST /eventos/{id}/comprar` (autorização de participante por `AccessDeniedException`, `PurchaseCommand.storefront` com o e-mail da conta, respostas 302/422/404/409); `MyTicketsController` com `GET /meus-ingressos` (consulta `findMyTickets` com projeção `MyTicketView`, aviso de `?compra=` só para ingresso do próprio participante); template `vitrine/meus-ingressos.html`.
- **Arquivos:** `src/main/java/br/com/catraca/sales/web/{StorefrontController,MyTicketsController,PurchaseForm}.java`, `src/main/java/br/com/catraca/sales/MyTicketView.java`, `SalesTicketRepository.java`, `src/main/resources/templates/vitrine/{evento,meus-ingressos}.html`.
- **Testes adicionados:** `web.StorefrontPurchaseIT`: `respondsWithoutWaitingGateway` (302 para `/meus-ingressos?compra=tkt_…`, ingresso pendente), `invalidCardShows422`, `soldOutAttemptShowsMessage` (409), `unavailableEventIs404`, `visitorRedirectedToLogin` (com CSRF válido, zero ingressos), `organizerGets403`, `missingCsrfIsRejected`. `web.MyTicketsIT`: rótulos exatos dos 5 status; só os próprios ingressos; inclui evento cancelado; compra da API com o mesmo e-mail não aparece; `?compra=` de outro participante é ignorado.
- **Pronto quando:** CX-02, CA-F03-02, CA-F03-06 e CA-F03-08 estão cobertos na camada web; gates verdes.

### E8: Aceitação, contrato e documentação

- **Fazer:** `SalesAcceptanceIT` de ponta a ponta (fator 0,01, worker real, MockMvc): CX-02 com conta criada pelo cadastro da F01, CX-03 e CX-04 pelo `EventService` da F02, fluxos do gateway (`0001` confirmado, `0002`/`9999` recusados com vaga liberada, `0003`/`0004` resolvidos depois dos rápidos). Rodar o `contrato.md` inteiro num clone limpo em Linux (WSL), subido por `./scripts/up.sh` no modo padrão, e corrigir o que falhar. Preencher no README, seção "Decisões", os itens "Como R07 (lotação sob concorrência) foi garantida" e "Como a resposta assíncrona do gateway foi implementada".
- **Arquivos:** `src/test/java/br/com/catraca/sales/SalesAcceptanceIT.java`, `README.md` (seção Decisões).
- **Testes adicionados:** `SalesAcceptanceIT` (`signedUpParticipantBuys`, `draftHiddenThenPublishedShowsCapacity`, `capacityAndPriceRules`, `gatewayFlows`).
- **Pronto quando:** todos os itens `CT-F03-NN` passam no clone limpo com atrasos reais; gates verdes; README atualizado.

## Definição de pronto da feature

- [ ] Todas as etapas concluídas
- [ ] `./scripts/gates.sh` verde
- [ ] Todo item do `contrato.md` executável no ambiente subido por `./scripts/up.sh`
- [ ] `AGENTS.md` e README atualizados, se a feature mudou comandos, rotas ou credenciais
