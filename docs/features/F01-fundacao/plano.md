# Plano F01: Fundação e identidade

## Pré-requisitos

- Features que precisam estar na `main`: nenhuma (W1). A `main` já tem PRD 1.1, `AGENTS.md`, templates e as specs finais da F02 e da F03, que consomem esta feature.
- Branch: `feat/F01-fundacao`.
- Ferramentas: Docker com Compose v2 (2.20 ou mais novo), Git e bash. JDK no host não é necessário: build e testes rodam em container.
- Siga as assinaturas da seção 3 da spec ao pé da letra. A F02 e a F03 já programam contra elas.

## Etapas

Etapas pequenas, em ordem. Cada uma termina com `./scripts/gates.sh` verde e um commit. A partir da E1, todo teste termina em `Test`; a partir da E3, os de integração estendem `IntegrationTestBase`.

### E1: Esqueleto e harness

- **Fazer:**
  - Projeto Maven com wrapper (`mvnw`, `.mvn/wrapper/maven-wrapper.properties`), `spring-boot-starter-parent` 4.2.1, Java 21 e os starters da seção 5 da spec.
  - No `pom.xml`: `<finalName>catraca</finalName>`; Surefire com `<includes>**/*Test.java</includes>` e `<systemPropertyVariables>` repassando `catraca.gates.falhar` (padrão `false` nas properties).
  - `CatracaApplication` e o `application.properties` da spec.
  - `Dockerfile` (stages `source`, `build`, `gates`, `app`), `.dockerignore` (lista de permissão) e `compose.yaml` com `db`, `app`, `db-test` e `gates`, como na spec.
  - Scripts `up.sh`, `down.sh` e `gates.sh`.
  - Nesta etapa, a segurança padrão do Boot já libera `/actuator/health`, o que basta para o healthcheck.
- **Arquivos:** `pom.xml`, `mvnw`, `.mvn/wrapper/maven-wrapper.properties`, `src/main/java/br/com/catraca/CatracaApplication.java`, `src/main/resources/application.properties`, `Dockerfile`, `.dockerignore`, `compose.yaml`, `scripts/{up,down,gates}.sh`.
- **Testes adicionados:** `GatesSentinelTest`; `HealthIntegrationTest` (com `@SpringBootTest` direto; passa a estender a base na E3).
- **Pronto quando:**
  - `./scripts/up.sh` sai com `0` e `docker compose ps` mostra `app` e `db` `(healthy)`;
  - `curl localhost:8080/actuator/health` → `{"status":"UP"}`;
  - `./scripts/down.sh` não deixa container com o rótulo do projeto;
  - `./scripts/gates.sh` sai com `0` e mostra as linhas `Tests run: … in br.com.catraca.GatesSentinelTest` e `… HealthIntegrationTest`;
  - `./scripts/gates.sh -Dtest=GatesSentinelTest -Dcatraca.gates.falhar=true` sai com código diferente de `0`;
  - os scripts estão com LF e bit de execução (`git add --chmod=+x`).

### E2: Utilitários compartilhados

- **Fazer:** `shared.Money` (`format`/`parse`, montado à mão com espaço comum), `shared.Ids` (estático, `SecureRandom`, alfabeto do código), `shared.Emails` (`normalize`, `isValid` com regex `algo@dominio.tld`, limite de 254 e `@Email` via `Validator.validateValue`), `shared.DateTimes` (`ZONE`, `format`, `toOffsetDateTime`), `shared.ClockConfig` (bean `Clock` em `America/Sao_Paulo`) e `shared.ViewFormatters` (bean `fmt`).
- **Arquivos:** `src/main/java/br/com/catraca/shared/{Money,Ids,Emails,DateTimes,ClockConfig,ViewFormatters}.java`.
- **Testes adicionados:** `shared.MoneyTest`, `shared.IdsTest`, `shared.EmailsTest`, `shared.DateTimesTest` (unitários).
- **Pronto quando:**
  - `Money.format(35000)` é `R$ 350,00`, sem nenhum U+00A0;
  - 10 000 ids e códigos casam os formatos da spec;
  - todo e-mail aceito por `isValid` também passa no `@Email`;
  - `2030-12-06T00:00:00Z` formata como `05/12/2030 21:00`.

### E3: Esquema V1, triggers e base de testes

- **Fazer:**
  - `V1__schema.sql` exatamente como a seção 6.1 da spec: tabelas, `CHECK`, índices, `users_email_key`, `tickets_code_key`, `payment_jobs_ticket_key` e índice parcial.
  - Funções `events_guard()` e `tickets_guard()` com triggers `BEFORE UPDATE FOR EACH ROW`, na ordem de verificação da seção 6.2, com `ERRCODE = 'check_violation'`, `CONSTRAINT` e mensagens ASCII.
  - Primeira versão do `testsupport`: `TestSupportConfiguration` (`@TestConfiguration`), `IntegrationTestBase`, `DatabaseCleaner` e `AdjustableClock` (`@Primary`).
  - `HealthIntegrationTest` passa a estender a base.
- **Arquivos:** `src/main/resources/db/migration/V1__schema.sql`; `src/test/java/br/com/catraca/testsupport/{TestSupportConfiguration,IntegrationTestBase,DatabaseCleaner,AdjustableClock}.java`.
- **Testes adicionados:**
  - `domain.SchemaIntegrationTest` (cada `CHECK`, unicidade, índices, INSERT nos 5 status);
  - `domain.EventGuardIntegrationTest` e `domain.TicketGuardIntegrationTest` (todas as células das tabelas da seção 6.2, via `JdbcTemplate`, parametrizados; SQLSTATE `23514` e nome da constraint).
- **Pronto quando:**
  - as tabelas de transição da spec batem célula a célula com os testes;
  - edição de evento `DRAFT`/`PUBLISHED` que mantém o status e o UPDATE sem mudança em `PUBLISHED` são aceitos;
  - qualquer UPDATE em `CANCELLED` é recusado;
  - INSERT de ingresso em qualquer status é aceito.

### E4: Entidades, repositórios e fixtures

- **Fazer:**
  - Enums `Role`, `EventStatus` (`label`), `TicketStatus` (`label`, `apiValue`), `TicketChannel` e `PaymentOutcome`.
  - Entidades `User`, `Event`, `Ticket` e `PaymentJob` com as fábricas e os métodos de domínio da spec, sem associações; `@DynamicUpdate` em `Event` e `Ticket`.
  - Repositórios `UserRepository`, `EventRepository` (`findByIdForUpdate` com `@Lock(PESSIMISTIC_WRITE)` e `MANDATORY`), `TicketRepository` e `PaymentJobRepository`.
  - `testsupport.DomainFixtures` com todas as assinaturas da spec, levando eventos e ingressos aos status pelas transições permitidas: evento em qualquer status e `cancel`; ingresso em qualquer status, canal e preço, com ou sem check-in; `checkIn` e `refund` (este mantém o `checkedInAt`).
- **Arquivos:** `src/main/java/br/com/catraca/domain/{Role,EventStatus,TicketStatus,TicketChannel,PaymentOutcome,User,Event,Ticket,PaymentJob,UserRepository,EventRepository,TicketRepository,PaymentJobRepository}.java`; `src/test/java/br/com/catraca/testsupport/DomainFixtures.java`.
- **Testes adicionados:**
  - `domain.DomainTransitionsTest` (unitário);
  - `domain.DomainMappingIntegrationTest`;
  - `domain.EventLockConcurrencyTest` (bloqueio visto em `pg_stat_activity`, sem sleep fixo; sem transação → `IllegalTransactionStateException`);
  - nos dois testes de guarda, os casos pela JPA (`DataIntegrityViolationException`);
  - `testsupport.TestSupportIntegrationTest`, parte 1: cleaner, relógio e fixtures.
- **Pronto quando:**
  - a aplicação sobe com `ddl-auto=validate` (se o validador recusar `timestamptz` ou `varchar`, ajustar com `@JdbcTypeCode` na entidade, sem mudar o SQL);
  - `@DynamicUpdate` comprovado (UPDATE de status não toca `checked_in_at`);
  - fixtures chegam aos 5 status de ingresso e aos 3 de evento sem erro de trigger;
  - um ingresso `REFUNDED` com check-in sai de `ticket(..., REFUNDED, ..., true)` com `checkedInAt` preenchido.

### E5: Segurança, login, logout, `/csrf` e páginas de erro

- **Fazer:**
  - Em `identity`: `CurrentUser` (`UserDetails` + `CredentialsContainer`), `CatracaUserDetailsService` (normaliza o e-mail), `PasswordConfig` (BCrypt), `LoginSuccessHandler` (página guardada, ou `/organizador` / `/`) e `WebSecurityConfig`. Esta última tem `securityMatcher` negado para `/api/partner/**`, as 8 regras na ordem da spec, form login em `/entrar` com campos `email`/`password` e falha em `/entrar?erro`, logout `POST /sair` → `/entrar?saiu` (apaga `JSESSIONID`) e `RequestCache` com `setMatchingRequestParameterName(null)`.
  - Em `identity.web`: `CurrentUserAdvice` (atributo `currentUser`, constante `MODEL_ATTRIBUTE`), `LoginController` (`GET /entrar`, logado → `/`) e `CsrfController` (`GET /csrf`, `text/plain`, `token.getToken()` do argumento `CsrfToken`).
  - Templates: `layout.html` com a navegação completa da F01.P5, `identity/entrar.html`, `error/403.html`, `error/404.html` e `error.html`; `static/css/app.css`.
  - Login com senha de mais de 72 bytes resulta em falha comum, nunca `500`.
  - `testsupport`: `TestUsers` (contas da seed, contas novas, `as(...)`) e `BrowserSession`.
- **Arquivos:** `src/main/java/br/com/catraca/identity/{CurrentUser,CatracaUserDetailsService,PasswordConfig,LoginSuccessHandler,WebSecurityConfig}.java`, `src/main/java/br/com/catraca/identity/web/{CurrentUserAdvice,LoginController,CsrfController}.java`, `src/main/resources/templates/{layout,error}.html`, `src/main/resources/templates/identity/entrar.html`, `src/main/resources/templates/error/{403,404}.html`, `src/main/resources/static/css/app.css`; `src/test/java/br/com/catraca/testsupport/{TestUsers,BrowserSession}.java`.
- **Testes adicionados:**
  - `identity.CurrentUserTest`;
  - `identity.web.LoginLogoutIntegrationTest`, `identity.web.CsrfEndpointIntegrationTest` e `identity.web.AccessControlIntegrationTest` (só negações da cadeia e `GET /` sem redirect; nenhum status de rota de outra feature);
  - `identity.web.ErrorPagesIntegrationTest` (`GET /error` com o atributo de status e `Accept: text/html`; controller só de teste em `src/test` que lança exceção).
- **Pronto quando:**
  - visitante → `302 /entrar` e participante → `403` em `/organizador/**`;
  - organizador → `403` em `/meus-ingressos` e na compra;
  - `/api/partner/**` não é interceptado;
  - o token de `/csrf` é aceito no POST;
  - nenhum `Location` traz `;jsessionid` ou `?continue`.

### E6: Área do organizador, navegação e vitrine provisória

- **Fazer:** `identity.web.OrganizerHomeController` (`GET /organizador`) e `templates/identity/organizador.html` (`Área do organizador`, `Olá, <nome>`, link `Meus eventos` → `/organizador/eventos`). `shared.web.PlaceholderHomeController` (`GET /`) e `templates/inicio-provisorio.html` (repasse à F03). Em `src/test`, a página só de teste `/teste/layout` (controller e template) para o teste do layout.
- **Arquivos:** `src/main/java/br/com/catraca/identity/web/OrganizerHomeController.java`, `src/main/java/br/com/catraca/shared/web/PlaceholderHomeController.java`, `src/main/resources/templates/identity/organizador.html`, `src/main/resources/templates/inicio-provisorio.html`; `src/test/java/br/com/catraca/identity/web/LayoutTestPagesController.java`, `src/test/resources/templates/teste/layout.html`.
- **Testes adicionados:**
  - `identity.web.LayoutIntegrationTest` (ids e textos da navegação por papel, `currentUser` no model, `nav-sair` com `_csrf`);
  - `identity.web.OrganizerHomeIntegrationTest`;
  - `testsupport.TestSupportIntegrationTest`, parte 2: `TestUsers` e `BrowserSession` com login, POST e logout.
- **Pronto quando:** a navegação de cada papel tem exatamente os ids da tabela da F01.P5, e nenhum teste depende do texto do placeholder.

### E7: Cadastro de participante

- **Fazer:** `identity.RegistrationForm` (JavaBean com `name`, `email`, `password` e a validação manual da seção 8, uma mensagem por campo e na ordem), `identity.RegistrationService` (normaliza, checa duplicado, BCrypt, grava `PARTICIPANT` e traduz `DataIntegrityViolationException` de e-mail em `E-mail já cadastrado`) e `identity.web.RegistrationController` (`GET`/`POST /cadastro`; `422` com o formulário; sucesso `302 /entrar?cadastrado`; logado → `302 /`). Template `identity/cadastro.html` com `erro-{campo}`, valores de nome e e-mail preservados e senha sem `value`. Mensagens de `?cadastrado` e `?saiu` na página de login.
- **Arquivos:** `src/main/java/br/com/catraca/identity/{RegistrationForm,RegistrationService}.java`, `src/main/java/br/com/catraca/identity/web/RegistrationController.java`, `src/main/resources/templates/identity/cadastro.html`, ajuste em `identity/entrar.html`.
- **Testes adicionados:** `identity.RegistrationFormTest` (unitário, limites e bytes), `identity.web.RegistrationIntegrationTest`.
- **Pronto quando:**
  - cada mensagem da seção 8 sai com `422`;
  - e-mail duplicado (exato, com maiúsculas e espaços, ou da seed) é recusado;
  - o sucesso não faz login automático;
  - a conta criada entra pelo `BrowserSession` e cai em `/`.

### E8: Seed idempotente

- **Fazer:** `identity.SeedRunner` (`ApplicationRunner`, `@Transactional seed()`, `INSERT … ON CONFLICT (email) DO NOTHING` via `JdbcTemplate`, hash pelo `PasswordEncoder`, `SeedResult`), com o log `Seed concluída: 3 contas (criadas: N, já existentes: M)`. `TestUsers.organizerA()`, `organizerB()` e `participant()` passam a chamar `seed()`.
- **Arquivos:** `src/main/java/br/com/catraca/identity/{SeedRunner,SeedAccount,SeedResult}.java`; ajuste em `src/test/java/br/com/catraca/testsupport/TestUsers.java`.
- **Testes adicionados:** `identity.SeedRunnerIntegrationTest` (3 criadas, depois 0/3, conta existente intacta, linha de log capturada).
- **Pronto quando:**
  - na primeira subida, o log da app mostra `criadas: 3, já existentes: 0`;
  - depois de `down.sh` + `up.sh`, mostra `criadas: 0, já existentes: 3`;
  - as três contas entram com `catraca123`.

### E9: Scripts de contrato, aceitação e documentação

- **Fazer:**
  - `scripts/csrf.sh`, `scripts/login.sh` e `scripts/post.sh` com a interface e as saídas da spec. Os três usam `BASE_URL` ou `http://localhost:${APP_PORT:-8080}`; o `post.sh` imprime sempre três partes e envia os campos com `--data-urlencode`. Compatíveis com bash 3.2.
  - `scripts/aceitacao.sh`: agregador que roda em ordem os `scripts/aceitacao/F0*.sh` executáveis, repassa o ambiente, para no primeiro código diferente de `0` e aceita filtro por feature.
  - `scripts/aceitacao/F01.sh`, com os itens 0 a 5 da spec, uma linha `ok`/`FALHA` por item, terminando com o ambiente no ar.
  - No `AGENTS.md`: tirar a nota "Criados pela F01. Até ela ser entregue, ainda não existem." e acrescentar à tabela de comandos `login.sh`, `csrf.sh`, `post.sh` e o comando de SQL (`docker compose exec -T db psql -U catraca -d catraca -c "…"`).
  - No README: a área do organizador (`/organizador`) em "Endereços".
  - Executar o `contrato.md` inteiro num clone limpo em Linux (pasta de nome único) e corrigir o código até todos os itens baterem. O contrato não muda sem revisão da spec.
- **Arquivos:** `scripts/{csrf,login,post,aceitacao}.sh`, `scripts/aceitacao/F01.sh`, `AGENTS.md`, `README.md`.
- **Testes adicionados:** `scripts/aceitacao/F01.sh` (aceitação no host: CA-F01-01, 02, 03, 05 e 09).
- **Pronto quando:**
  - `./scripts/aceitacao.sh` sai com `0`, com só linhas `ok`, e deixa o ambiente no ar;
  - `post.sh` sem redirect imprime `Location: ` vazio;
  - `csrf.sh` funciona com jar de visitante;
  - os itens CT-F01-01 a CT-F01-14 dão o resultado esperado;
  - `./scripts/gates.sh` está verde.

## Definição de pronto da feature

- [ ] Todas as etapas concluídas
- [ ] `./scripts/gates.sh` verde
- [ ] `./scripts/aceitacao.sh` verde, terminando com o ambiente no ar
- [ ] Todo item do `contrato.md` executável no ambiente subido por `./scripts/up.sh`, num clone limpo em Linux
- [ ] `AGENTS.md` e README atualizados (comandos, utilitários de contrato, comando de SQL, área do organizador)
- [ ] Scripts com LF e bit de execução commitado
