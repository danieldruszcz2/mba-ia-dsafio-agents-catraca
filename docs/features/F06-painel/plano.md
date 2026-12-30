# Plano F06: Painel

## Pré-requisitos

- Features que precisam estar na `main`: F01 (Fundação e identidade), F02 (Gestão de eventos) e F03 (Vitrine e compra). F04 e F05 são da mesma wave (W4), implementadas em paralelo, e **não** são pré-requisito: a F06 não usa nada delas.
- Branch: `feat/F06-painel`, numa worktree própria (W4 paralela).
- Antes da E1, confira na `main` os nomes que a spec da F06 assume da F01 (seção 4 e seção 11 da spec): método de formatação de `shared.Money`, pacote e nome de `EventRepository` e de `TicketStatus`, API de `DomainFixtures` (se marca check-in e leva ingresso a `REFUNDED`), `IntegrationTestBase`, usuário e banco do serviço `db` (`catraca`) e a interface de `scripts/login.sh` e `scripts/post.sh`. Use esses nomes sem mudar a semântica da spec.
- A F06 não cria migration, não adiciona dependência ao `pom.xml` e não edita arquivos de outra feature (inclusive `testsupport` e templates da F02). Tudo fica em `br.com.catraca.dashboard`, `templates/dashboard/` e `scripts/aceitacao/F06.sh`.

## Etapas

Etapas pequenas, em ordem. Cada uma termina com `./scripts/gates.sh` verde e um commit. Todos os testes são classes `*Test`; os de integração estendem `IntegrationTestBase` e usam o `testsupport` da F01 sem editá-lo.

### E1: Consulta agregada dos ingressos

- **Fazer:** `TicketTotals` (projeção com `getConfirmed`, `getPending`, `getCheckins`, `getRevenue`, `getRefunded`, todos `Long`) e `DashboardQueries extends Repository<Ticket, String>` com o `@Query(nativeQuery = true)` da seção 3 da spec: `COUNT(*) FILTER (WHERE …)` por indicador, `COALESCE(SUM(price_cents) FILTER (WHERE status = 'CONFIRMED'), 0)`, `CAST(... AS bigint)` e aliases minúsculos de uma palavra. Se precisar, o ajudante local `src/test/java/br/com/catraca/dashboard/DashboardTestData.java` (marca `checked_in_at` e leva o ingresso a `REFUNDED` pelas transições que os triggers aceitam), só se `DomainFixtures` não oferecer isso.
- **Arquivos:** `src/main/java/br/com/catraca/dashboard/{TicketTotals,DashboardQueries}.java`; opcional `src/test/java/br/com/catraca/dashboard/DashboardTestData.java`.
- **Testes adicionados:** `DashboardQueriesIntegrationTest`: um evento com ingressos em todos os status (`PENDING`, `CONFIRMED`, `CONFIRMED` com check-in, `DECLINED`, `CANCELLED`, `REFUNDED`, `REFUNDED` com check-in), com preços diferentes e dos canais `STOREFRONT` e `PARTNER_API` → cada total bate com a tabela de definições da spec; evento sem ingressos → uma linha com zeros (não nulo); ingressos de outro evento não entram.
- **Pronto quando:** a consulta roda contra o PostgreSQL real dos gates (nomes físicos conferidos), devolve sempre uma linha e cada definição de R12 tem um caso de teste.

### E2: `DashboardService` e `DashboardSummary`

- **Fazer:** `DashboardSummary` (record da seção 3 da spec) e `DashboardService.summary(String eventId)` (`@Transactional(readOnly = true)`): `EventRepository.findById` → `IllegalArgumentException` se não existir; `DashboardQueries.totals`; `SeatService.availableSeats(event)` da F02; conversão com `Math.toIntExact`. Sem checagem de dono.
- **Arquivos:** `src/main/java/br/com/catraca/dashboard/{DashboardSummary,DashboardService}.java`.
- **Testes adicionados:** `DashboardServiceIntegrationTest`, com eventos do `EventService` real da F02 e ingressos do `PurchaseService` real da F03, pagamentos resolvidos por `PaymentWorker.processDueJobs(Instant)` com o `AdjustableClock` parado: `revenueUsesRecordedPrice` (compra a R$ 100,00, `EventService.update` para R$ 150,00, nova compra; receita = 25000, não 30000), `checkinCountsOnlyConfirmed`, `refundedWithCheckinIsOnlyRefunded` (evento `PUBLISHED → CANCELLED`, ingresso com check-in `CONFIRMED → REFUNDED`: Confirmados 0, Check-ins 0, Estornados 1, fora da receita), `declinedAndCancelledInNoNumber`, `pendingNotInRevenue` (compra `0003` sem processar), `countsBothChannels` (`PurchaseCommand.storefront` e `PurchaseCommand.partner` misturados), `availableSeatsMatchesSeatService` (publicado com ingressos, rascunho = lotação, cancelado = 0, sempre igual a `seatService.availableSeats(event)`), `unknownEventFails`.
- **Pronto quando:** os seis números de R12 batem nos cenários acima, inclusive com preço alterado entre compras e com vitrine e API misturadas.

### E3: Seção `painel` na página de gestão

- **Fazer:** `dashboard.web.DashboardSection` (`@Component`, implementa `ManagementSection` da F02): key `painel`, ordem `100`, template `dashboard/secao`, fragmento padrão `secao`, `appliesTo` padrão (todos os status); `model()` chama `summary(ctx.event().getId())` e devolve os números crus e a receita já formatada por `shared.Money`. Template `templates/dashboard/secao.html` exatamente com a marcação da seção 3 da spec (título `Painel`, seis `<dt>` sem atributos na ordem de R12, seis `<dd>` só com o `id`, texto direto).
- **Arquivos:** `src/main/java/br/com/catraca/dashboard/web/DashboardSection.java`, `src/main/resources/templates/dashboard/secao.html`.
- **Testes adicionados:** `web.DashboardSectionTest` (unitário, `DashboardService` simulado com Mockito): key, ordem, template, fragmento, `appliesTo` verdadeiro em `DRAFT`, `PUBLISHED` e `CANCELLED`, valores do `model()`, receita `R$ 350,00`, `R$ 0,00` e `R$ 1.234,56` com espaço comum (nenhum byte `0xC2 0xA0`). `web.DashboardPageIntegrationTest` (MockMvc + `BrowserSession`): dono vê `id="secao-painel"`, os seis rótulos na ordem e os seis ids com os valores exatos em rascunho (zeros, vagas = lotação), publicado (com ingressos) e cancelado (Estornados); organizador B na URL do evento de A recebe `404` sem `secao-painel`, sem `painel-` e sem os valores; participante `403`; visitante `302` para `/entrar`.
- **Pronto quando:** a página de gestão da F02 mostra o painel sem nenhuma edição em arquivos da F02, e a aplicação sobe com a key `painel` validada pelo `ManagementSections`.

### E4: Fluxo de ponta a ponta nos gates (CX-10 e CX-11)

- **Fazer:** teste de fluxo pelas rotas HTTP reais, sem atalhos de serviço: o organizador A cria e publica pelas rotas da F02, o participante compra por `POST /eventos/{id}/comprar` (F03), os pagamentos são resolvidos com `processDueJobs(Instant)` e o painel é lido no HTML da página de gestão pelos ids. Nenhuma mudança de produção é esperada; se o teste falhar, corrija o código da F06, não o teste.
- **Arquivos:** `src/test/java/br/com/catraca/dashboard/DashboardFlowIntegrationTest.java`.
- **Testes adicionados:** `DashboardFlowIntegrationTest`: `cx11RevenueWithCurrentPrice` (lotação 2 a `100,00`; compras `0001`, `0002`, `0001`; edição para `150,00` e lotação 3; compra `0001` → Confirmados 3, Pendentes 0, Check-ins 0, Vagas disponíveis 0, Receita `R$ 350,00`, Estornados 0; nova lotação 4 e compra `0003` não processada → Pendentes 1 e Receita ainda `R$ 350,00`); `cx10SeatsMatchEverywhere` (vagas do painel = `evento-vagas-disponiveis` do resumo = `data-col="available-seats"` da vitrine, antes e depois de cancelar o evento pelo caminho dos triggers, quando o painel mostra 0); `cx10OtherOrganizerSeesNothing` (B: `404` sem números).
- **Pronto quando:** CX-10 e CX-11 passam nos gates com as features F02 e F03 reais.

### E5: Script de aceitação, contrato e documentação

- **Fazer:**
  - `scripts/aceitacao/F06.sh` conforme a seção 10 da spec: reproduz `CT-F06-01` a `CT-F06-07` com asserções, imprime `ok CT-F06-NN <título>` ou `FALHA CT-F06-NN: <detalhe>` por item e sai com código diferente de 0 se algum falhar. URL de `BASE_URL` ou `http://localhost:${APP_PORT:-8080}`; sessão e POST por `scripts/login.sh` e `scripts/post.sh`; banco por `docker compose exec -T db psql -U catraca -d catraca`; códigos de ingresso inseridos no alfabeto de `shared.Ids`; nomes de evento com sufixo único. Bash, LF, Linux e macOS, commitado com `git add --chmod=+x`.
  - Num clone limpo em Linux (WSL): `./scripts/up.sh` no modo padrão, `./scripts/aceitacao/F06.sh` e todos os itens do `contrato.md`; corrigir o código até tudo bater (o contrato não muda sem revisão).
  - README: na seção "Decisões", o item "Como o painel calcula os indicadores" (uma consulta agregada nos ingressos, receita pelo preço gravado em cada ingresso confirmado, estorno fora da receita, vagas pelo `SeatService`). Nenhum comando, rota ou credencial muda, então o `AGENTS.md` fica igual.
- **Arquivos:** `scripts/aceitacao/F06.sh`, `README.md`.
- **Testes adicionados:** `scripts/aceitacao/F06.sh`.
- **Pronto quando:** todos os itens `CT-F06-NN` passam no clone limpo com os atrasos reais do gateway; `./scripts/aceitacao/F06.sh` sai com 0 duas vezes seguidas contra o mesmo ambiente; gates verdes.

## Definição de pronto da feature

- [ ] Todas as etapas concluídas
- [ ] `./scripts/gates.sh` verde
- [ ] `./scripts/aceitacao/F06.sh` verde contra o ambiente subido por `./scripts/up.sh` no modo padrão
- [ ] Todo item do `contrato.md` executável no ambiente subido por `./scripts/up.sh`
- [ ] `AGENTS.md` e README atualizados, se a feature mudou comandos, rotas ou credenciais
