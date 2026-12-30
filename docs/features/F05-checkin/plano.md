# Plano F05: Check-in

## Pré-requisitos

- Features que precisam estar na `main`: F01 (harness com `login.sh`, `csrf.sh`, `post.sh` e o agregador `aceitacao.sh`; esquema com `tickets_code_key`, os triggers `tickets_checkin_once`, `tickets_checkin_requires_confirmed` e `tickets_status_transition`; entidades `Ticket` e `Event` com `@DynamicUpdate`; segurança web; seed; bean `Clock`; pacote `testsupport`), F02 (`ManagementSection`, `ManagementContext`, página de gestão, `OrganizerEvents.requireOwned`, `EventErrorAdvice`, `EventService`) e F03 (`PurchaseService`, `PurchaseCommand`, `PaymentWorker.processDueJobs(Instant)`, vitrine e Meus ingressos).
- A F04 e a F06 são implementadas em paralelo (W4) e **não** são pré-requisito.
- Branch: `feat/F05-checkin`, numa worktree própria.
- Antes da E1, confira na `main` que as interfaces que a spec usa da F01 (seção 4 e item 1 da seção 11: acessores de `Ticket`, `CurrentUser.id()`, constraints e triggers, assinaturas do `testsupport`, saída do `post.sh`) não mudaram desde a spec final da F01. Se algum nome mudou, use o novo sem mudar a semântica da spec.
- A F05 não cria migration, não adiciona dependência ao `pom.xml` e não edita arquivos da F01, da F02 nem da F03. Cria arquivos só em `src/main/java/br/com/catraca/checkin/`, `src/main/resources/templates/checkin/`, `src/test/java/br/com/catraca/checkin/` e `scripts/aceitacao/F05.sh`.

## Etapas

Etapas pequenas, em ordem. Cada uma termina com `./scripts/gates.sh` verde e um commit. Todos os testes são classes `*Test` (Surefire); os de integração estendem `IntegrationTestBase` e usam o `testsupport` da F01 sem editá-lo.

### E1: Regra pura de R10

- **Fazer:** `CheckinOutcome` (enum com as cinco mensagens exatas da seção 8 da spec); `CheckinCode.normalize` (`strip` + `toUpperCase(Locale.ROOT)`, `null` → `""`); `TicketCheckState` (record `id`, `eventId`, `status`, `checkedInAt`, `eventStatus`); `CheckinRules.evaluate(EventStatus, String eventId, TicketCheckState)` com a ordem de R10 (ingresso ausente ou de outro evento → cancelado → não confirmado → já usado → elegível).
- **Arquivos:** `src/main/java/br/com/catraca/checkin/{CheckinOutcome,CheckinCode,TicketCheckState,CheckinRules}.java`.
- **Testes adicionados:** `CheckinCodeTest`; `CheckinRulesTest` (tabela-verdade exaustiva e texto exato das mensagens).
- **Pronto quando:** toda combinação de ingresso ausente ou de outro evento × status do evento × status do ingresso × `checkedInAt` dá o resultado da primeira linha verdadeira de R10; as cinco mensagens batem caractere por caractere com o PRD; gates verdes.

### E2: Serviço de check-in

- **Fazer:** `CheckinTicketQueries extends Repository<Ticket, String>` (`findStateByCode` com projeção `TicketCheckState`, lendo ingresso e status do evento **numa só consulta** com `JOIN Event e ON e.id = t.eventId`; `markCheckedIn(id, agora)` com `@Modifying` e `WHERE status = CONFIRMED AND checkedInAt IS NULL`, devolvendo as linhas afetadas); `CheckinService.checkin` (`@Transactional`) na ordem da spec: `requireOwned` → normalização → busca (código vazio não consulta) → `evaluate` com o `eventStatus` da projeção, não o da guarda → atualização condicional com `clock.instant()` → reavaliação com leitura nova quando afeta 0 linha (defesa: `ADMITTED` na reavaliação vira `ALREADY_USED`) → log sem o código. O serviço nunca carrega a entidade `Ticket` nem chama `Ticket.checkIn(Instant)` (seção 5.2 da spec).
- **Arquivos:** `src/main/java/br/com/catraca/checkin/{CheckinTicketQueries,CheckinService}.java`. Se precisar, um ajudante local de testes `src/test/java/br/com/catraca/checkin/CheckinTestData.java` sobre `testUsers`, `fixtures` (`publishedEvent`, `cancel`, `ticket`, `storefrontTicket`, `checkedInTicket`, `refund`), o `EventService` da F02 e o `PurchaseService` da F03.
- **Testes adicionados:** `CheckinServiceIntegrationTest`: cada linha de R10; precedências (código de outro evento em evento cancelado → `INVALID`; evento cancelado com ingresso confirmado, já usado, pendente, estornado e cancelado → `EVENT_CANCELLED`); rascunho e evento com data passada; normalização; guarda de propriedade antes do código (B com código vazio → exceção) sem gravar nada; canal `PARTNER_API` pelo `PurchaseService`; pendente → `NOT_CONFIRMED` → confirmado pelo worker → `ADMITTED`; `checked_in_at` = relógio com `status` e `price_cents` intactos; restrições da F01 da seção 6 da spec.
- **Pronto quando:** cada linha de R10 e cada precedência listada na seção 8 da spec têm teste passando com PostgreSQL real; o organizador B recebe a exceção da F02 em vez de uma mensagem; gates verdes.

### E3: Prova de concorrência

- **Fazer:** teste de concorrência contra o PostgreSQL real. Nenhuma mudança de produção é esperada; se o teste falhar, corrija o serviço (condição do `UPDATE`, leitura nova na reavaliação), não o teste.
- **Arquivos:** `src/test/java/br/com/catraca/checkin/CheckinConcurrencyTest.java`.
- **Testes adicionados:** `CheckinConcurrencyTest`: (a) 10 rodadas × 20 threads com o mesmo código → exatamente 1 `ADMITTED`; (b) transação concorrente grava `checked_in_at` e comita → o check-in bloqueado termina `ALREADY_USED`; (c) a mesma transação desfaz → `ADMITTED`; (d) transação que simula a F07 (evento `CANCELLED`, ingresso `REFUNDED`) → `EVENT_CANCELLED` sem `checked_in_at`. Bloqueios verificados em `pg_stat_activity`, sem sleep fixo; timeout de 30 s por cenário.
- **Pronto quando:** o teste passa 10 vezes seguidas em container, como nos gates (`-Dsurefire.rerunFailingTestsCount=0`), e nos gates.

### E4: Seção da página de gestão e rota

- **Fazer:** `checkin.web.CheckinSection` (`@Component` de `ManagementSection`: key `checkin`, ordem `200`, template `checkin/secao`, `model()` com `eventId` e a mensagem do flash `checkinOutcome`, sem consulta ao banco); template `templates/checkin/secao.html` com os ganchos da spec (`checkin-mensagem`, `checkin-form`, `name="code"`, `th:action`) e os textos de D8; `checkin.web.CheckinController` com `POST /organizador/eventos/{id}/checkin` (`code` opcional, flash `checkinOutcome`, `redirect:/organizador/eventos/{id}`), deixando a `OrganizerEventNotFoundException` propagar para o advice da F02. Nenhum arquivo da F02 é editado.
- **Arquivos:** `src/main/java/br/com/catraca/checkin/web/{CheckinSection,CheckinController}.java`, `src/main/resources/templates/checkin/secao.html`.
- **Testes adicionados:** `web.CheckinSectionTest`; `web.CheckinPagesIntegrationTest` (seção nos três status do evento; `302` e a mensagem exata na carga seguinte para os cinco resultados; mensagem some na carga depois dela; campo ausente → inválido; B e evento inexistente → `404` sem dados e sem gravar; participante `403`; visitante `302 /entrar`; sem CSRF `403`).
- **Pronto quando:** a seção aparece dentro de `secao-checkin` na página de gestão de rascunho, publicado e cancelado; o fluxo POST → `302` → GET mostra cada mensagem uma vez; a subida do contexto não acusa key duplicada; gates verdes.

### E5: Fluxo de ponta a ponta, script de aceitação, contrato e documentação

- **Fazer:**
  - `CheckinFlowIntegrationTest` nos gates (MockMvc com `BrowserSession`, `AdjustableClock`, worker da F03): compra pela vitrine, resposta do gateway, check-in por HTTP do organizador A (confirmado, já usado, pendente, recusado, código de outro evento), organizador B na URL do evento de A, compra `PARTNER_API` pelo `PurchaseService`.
  - `scripts/aceitacao/F05.sh` conforme a seção 10 da spec: reproduz `CT-F05-01` a `CT-F05-09` com asserções, uma linha `ok`/`FALHA` por item, código de saída diferente de 0 se algum falhar; usa `scripts/login.sh`, `scripts/csrf.sh` e `scripts/post.sh` (sem extrair token de HTML); faz o check-in do ingresso `0003` nos primeiros segundos depois da compra. Bash, LF, Linux e macOS, commitado com `git add --chmod=+x`.
  - Num clone limpo em Linux (WSL): `./scripts/up.sh` no modo padrão, `./scripts/aceitacao/F05.sh` e todos os itens do `contrato.md`; corrigir o código até tudo bater (o contrato não muda sem revisão).
  - README: na seção "Decisões", o item "Como o check-in evita liberar a mesma entrada duas vezes" (atualização condicional da seção 9 da spec). Nenhuma rota nova de navegação: o check-in fica na página de gestão, já listada pela F02.
- **Arquivos:** `src/test/java/br/com/catraca/checkin/CheckinFlowIntegrationTest.java`, `scripts/aceitacao/F05.sh`, `README.md`.
- **Testes adicionados:** `CheckinFlowIntegrationTest`; `scripts/aceitacao/F05.sh`.
- **Pronto quando:** todos os itens `CT-F05-NN` dão o resultado esperado no clone limpo com o gateway no modo padrão; `./scripts/aceitacao/F05.sh` sai com 0; gates verdes; README atualizado.

## Definição de pronto da feature

- [ ] Todas as etapas concluídas
- [ ] `./scripts/gates.sh` verde, com as 7 classes da seção 10 da spec
- [ ] `./scripts/aceitacao/F05.sh` verde contra o ambiente subido por `./scripts/up.sh` no modo padrão
- [ ] Todo item do `contrato.md` executável no ambiente subido por `./scripts/up.sh`
- [ ] Nenhum arquivo da F01, F02 ou F03 alterado
- [ ] `AGENTS.md` e README atualizados, se a feature mudou comandos, rotas ou credenciais
