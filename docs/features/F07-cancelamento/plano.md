# Plano F07: Cancelamento

## Pré-requisitos

- Features que precisam estar na `main`: F01, F02 e F03, e as três da W4: F04 (API de parceiros), F05 (check-in) e F06 (painel).
- Branch: `feat/F07-cancelamento`.
- Antes da E1, confira na `main` os pontos da seção 11 da spec: construtor público de `EventCancelledException(String)` (se não for, siga o item 2 da seção 11); `Event.cancel(Instant)`, `CurrentUserAdvice.MODEL_ATTRIBUTE`, `shared.DateTimes.format` e os nomes do `testsupport` da F01; os ganchos da F05 (`secao-checkin`, `checkin-form`, `name="code"`, `checkin-mensagem`, PRG) e o `CheckinService.checkin`; os ids `painel-*` da F06; as rotas e o JSON da F04; a interface do agregador `scripts/aceitacao.sh`. Use esses nomes sem mudar a semântica da spec.
- A F07 não cria migration, não adiciona dependência ao `pom.xml` e não edita arquivos de outra feature, nem o `testsupport`. Arquivos novos só em `br.com.catraca.cancellation`, `templates/cancellation/` e `scripts/aceitacao/F07.sh`.

## Etapas

Etapas pequenas, em ordem. Cada uma termina com `./scripts/gates.sh` verde e um commit. Todos os testes são classes `*Test` (Surefire); os de integração estendem `IntegrationTestBase`.

### E1: Serviço de cancelamento

- **Fazer:** `CancellationTicketQueries` (`updateStatus` em JPQL, `@Modifying` sem `clearAutomatically`; `cancelPending` e `refundConfirmed`); `EventNotPublishedException`; `CancellationResult`; `CancellationService.cancel` na ordem da spec: `requireOwnedForUpdate` (primeira carga) → status (`DRAFT` → `EventNotPublishedException`, `CANCELLED` → `EventCancelledException`) → `event.cancel(clock.instant())` → `flush` → `cancelPending` → `refundConfirmed` → log → resultado. Tudo numa transação (invariante I1); os ingressos só por `UPDATE` condicional, sem `Ticket.cancel()`/`refund()` e sem tocar em `checked_in_at` (I2, I3).
- **Arquivos:** `src/main/java/br/com/catraca/cancellation/{CancellationService,CancellationResult,EventNotPublishedException,CancellationTicketQueries}.java`.
- **Testes adicionados:** `CancellationServiceIntegrationTest` (todos os casos da seção 10.1 da spec); `CancellationGuardsIntegrationTest` (guardas da F01 da seção 6 da spec).
- **Pronto quando:** cancelar evento publicado muda o evento e só os ingressos `PENDING` e `CONFIRMED`, com as contagens certas e `checked_in_at` mantido; rascunho, cancelado, outro organizador e id inexistente lançam a exceção certa sem gravar nada; o evento cancelado tem zero vagas e a compra pelos dois canais dá `EventNotAvailable`; as guardas da F01 estão confirmadas; gates verdes.

### E2: Concorrência e resposta tardia do gateway

- **Fazer:** provar contra o PostgreSQL real a análise da seção 9 da spec. Nenhuma mudança de produção é esperada; se um teste falhar, corrija o serviço (ordem dos comandos, primeira carga com lock), não o teste.
- **Arquivos:** `src/test/java/br/com/catraca/cancellation/{LateGatewayResponseIntegrationTest,CancellationConcurrencyTest}.java`.
- **Testes adicionados:** `LateGatewayResponseIntegrationTest` (`lateResponsesDoNotChangeTickets`, `repeatedProcessingIsNoOp`, com `AdjustableClock` parado e `processDueJobs(Instant)`); `CancellationConcurrencyTest` (cenários a, b, c, c', d, e, f1 e f2 da spec; o estresse inclui check-ins pelo `CheckinService` da F05). Bloqueio verificado em `pg_stat_activity`, sem sleep fixo; timeout de 60 s por rodada no estresse.
- **Pronto quando:** compra concorrente termina em `EventNotAvailable` ou tem o ingresso cancelado; ingresso confirmado pelo worker durante o cancelamento termina estornado; check-in bloqueado pelo cancelamento termina `EVENT_CANCELLED`, e check-in gravado antes termina estornado com `checked_in_at`; resposta tardia nunca muda ingresso; o estresse passa sem deadlock (`40P01`) nem erro de trigger; o teste passa 10 vezes seguidas em container, como nos gates (`-Dsurefire.rerunFailingTestsCount=0`), e nos gates.

### E3: Seção na página de gestão e rota de cancelamento

- **Fazer:** `CancellationSection` (key `cancelamento`, ordem 900, `appliesTo` falso em `DRAFT`, `model` com dados prontos e a data por `DateTimes.format`); `CancellationController` (`POST /organizador/eventos/{id}/cancelar`, PRG com flash `cancelamentoMessage`, `@ExceptionHandler` de `EventNotPublishedException` → `409` com o `CurrentUser` no model em `CurrentUserAdvice.MODEL_ATTRIBUTE`); templates `cancellation/secao.html` e `cancellation/nao-publicado.html`, com os ids e textos exatos das seções 3, 7 e 8 da spec.
- **Arquivos:** `src/main/java/br/com/catraca/cancellation/web/{CancellationSection,CancellationController}.java`, `src/main/resources/templates/cancellation/{secao,nao-publicado}.html`.
- **Testes adicionados:** `web.CancellationSectionTest`; `web.CancellationPagesIntegrationTest` (todos os casos da seção 10.1 da spec, inclusive CX-12).
- **Pronto quando:** a seção aparece só em publicado e cancelado, por último na página; o POST do dono cancela e mostra o flash uma vez; `404`, `409`, `403`, `302 /entrar` e `405` como na tabela da seção 3 da spec, sem mudar nada nos casos de erro; gates verdes.

### E4: Critérios cross-feature nos gates

- **Fazer:** teste de fluxo pelas rotas HTTP das outras features (vitrine e Meus ingressos da F03, API da F04, check-in da F05, painel da F06), com `BrowserSession`, `X-Api-Key`, `AdjustableClock` e `processDueJobs(Instant)`. Nenhuma mudança de produção esperada; se algo falhar por comportamento de outra feature, reporte em vez de editar o código dela.
- **Arquivos:** `src/test/java/br/com/catraca/cancellation/CancellationFlowIntegrationTest.java`.
- **Testes adicionados:** `CancellationFlowIntegrationTest` (CX-13, CX-14, CX-15, CX-16 e CA-F07-04, como na seção 10.1 da spec).
- **Pronto quando:** os quatro critérios cross-feature e a resposta tardia passam nos gates; gates verdes.

### E5: Fluxo integrado `scripts/aceitacao/F07.sh` (CI-01)

- **Fazer:** o script da seção 3 (F07.P1 d) e da seção 10.2 da spec: os 10 passos, na ordem, uma linha `ok F07-E2E-NN <título>` ou `FALHA F07-E2E-NN: <detalhe>` por passo, resumo final e código de saída ≠ 0 se algum falhar. Bash portátil (Linux e macOS), LF, `git add --chmod=+x`. Sessão, CSRF e POST pelos scripts da F01; `psql` no serviço `db`; esperas por polling com prazo. Num clone limpo em Linux (WSL), com `./scripts/up.sh` no modo padrão: rodar o `F07.sh` várias vezes seguidas sem derrubar o ambiente e depois o agregador `./scripts/aceitacao.sh` inteiro.
- **Arquivos:** `scripts/aceitacao/F07.sh`.
- **Testes adicionados:** `scripts/aceitacao/F07.sh`.
- **Pronto quando:** `F07.sh` dá 10 `ok` em até 3 min, de forma repetível; o agregador sai com 0 com os scripts de todas as features; um defeito forçado de propósito (por exemplo, apontar o passo 8 para um evento não cancelado) faz o passo certo imprimir `FALHA` com detalhe e o script sair com código ≠ 0 (verificação manual, não commitada).

### E6: Contrato num clone limpo e documentação

- **Fazer:** atualizar a branch com a `main` (merge, sem rebase). Num clone limpo da branch, em Linux (WSL), executar todos os itens do `contrato.md`, com o CT-F07-13 usando `REF` = commit da branch (antes do merge a `main` ainda não tem a F07); corrigir o código até tudo bater (o contrato não muda sem revisão). README, seção "Decisões": item "Cancelamento, check-in e respostas tardias do gateway" (transação única, ordem dos `UPDATE`, por que não há deadlock com o worker e o check-in) e item "Fluxo de aceitação integrado (CI-01)" (o que o `F07.sh` cobre e como rodar `./scripts/aceitacao.sh`). Se a F01 ainda não listou, a linha `Aceitação` na tabela "Como rodar".
- **Arquivos:** `README.md`.
- **Testes adicionados:** nenhum novo; gates completos e agregador completo.
- **Pronto quando:** CT-F07-01 a CT-F07-14 dão o resultado esperado no clone limpo; gates verdes; README atualizado.

## Definição de pronto da feature

- [ ] Todas as etapas concluídas
- [ ] `./scripts/gates.sh` verde
- [ ] `./scripts/aceitacao/F07.sh` e `./scripts/aceitacao.sh` verdes contra o ambiente subido por `./scripts/up.sh` no modo padrão
- [ ] Todo item do `contrato.md` executável no ambiente subido por `./scripts/up.sh`
- [ ] `AGENTS.md` e README atualizados, se a feature mudou comandos, rotas ou credenciais
- [ ] Depois do merge: CT-F07-13 e CT-F07-14 repetidos com `REF=main` por uma avaliação nova (fecha o CI-01; não é tarefa de quem implementa)
