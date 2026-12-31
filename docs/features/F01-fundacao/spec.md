# Spec F01: Fundação e identidade

| Campo     | Valor                                                        |
| --------- | ------------------------------------------------------------ |
| Feature   | F01                                                          |
| Wave      | W1                                                           |
| PRD       | `docs/prd.md` (versão 1.1), seções 7, 8.2, 11 (F01) e 14     |
| Status    | aprovada                                                     |

## 1. Objetivo

A F01 entrega o que todas as outras features pressupõem: o harness (subir, derrubar, gates em container, scripts de login e de aceitação), o esquema completo do banco com triggers de guarda, as entidades e os repositórios, a identidade (cadastro de participante, login, logout, papéis e regras de rota), a seed idempotente, o layout das páginas e os utilitários compartilhados (relógio, IDs, dinheiro, e-mail). Entrega também o pacote `br.com.catraca.testsupport`, que as features seguintes usam nos próprios testes sem editá-lo. A F01 não implementa regra de eventos nem de vendas, mas já deixa prontas as regras de rota que F02 a F07 vão usar.

## 2. Critérios cobertos

| Critério  | Resumo                                                                                              | Regras |
| --------- | --------------------------------------------------------------------------------------------------- | ------ |
| CA-F01-01 | Num clone limpo, o comando de subida deixa o produto acessível, com a seed carregada, sem outro passo | RA-02  |
| CA-F01-02 | O comando de derrubar encerra tudo o que a subida iniciou: nenhuma porta responde e nenhum container do projeto continua rodando | RA-03 |
| CA-F01-03 | Depois de derrubar, subir de novo funciona sem erro, inclusive a seed, e as credenciais da seed continuam valendo | RA-02, RA-05 |
| CA-F01-04 | O comando de gates roda testes automatizados e passa                                                | RA-04  |
| CA-F01-05 | O produto sobe no modo padrão sem nenhuma chave de pagamento configurada                            | RA-06  |
| CA-F01-06 | O visitante cria conta de participante (nome, e-mail, senha), entra e sai; e-mail já cadastrado é rejeitado | -      |
| CA-F01-07 | A seed cria organizador A, organizador B e participante, e pode rodar de novo sem erro             | RA-05  |
| CA-F01-08 | Visitante e participante não acessam a área de organizador: visitante vai ao login, participante recebe `403` | R13    |
| CA-F01-09 | O `AGENTS.md` tem os comandos de subir, derrubar e gates, as regras e o mapa dos artefatos; o `CLAUDE.md` aponta para ele | RA-07 |

A F01 não consome nenhuma feature, então não tem critério cross-feature próprio. As arestas que saem dela (CX-01 para a F02, CX-02 para a F03) são verificadas nos contratos das consumidoras, sobre o que esta spec provê.

## 3. Provides (o que esta feature entrega para as outras)

Convenções desta seção:

- Pacote base `br.com.catraca`. Subpacotes da F01:
  - `shared`: utilitários;
  - `shared.web`: vitrine provisória;
  - `domain`: entidades, enums e repositórios;
  - `identity`: usuário logado, segurança, cadastro e seed;
  - `identity.web`: controllers e advice.

  Apoio a testes: `br.com.catraca.testsupport`, em `src/test/java`.
- Ids: usuário `Long`; evento e ingresso `String` (`evt_` ou `tkt_` + 8 caracteres `[a-z0-9]`); job de pagamento `Long`.
- Datas: `Instant` no domínio, `timestamptz` no banco, exibição em `America/Sao_Paulo`. Dinheiro: centavos em `long`.
- Entidades usam getters JavaBean (`getId()`). `CurrentUser` usa acessores no estilo record (`id()`), como as specs da F02 e da F03 já supõem.
- Tudo o que está nesta seção é interface: as outras features programam contra esses nomes e esse comportamento. Mudança exige revisão desta spec.

### F01.P1: Harness

#### Comandos

| Comando | Faz | Código de saída |
| ------- | --- | --------------- |
| `./scripts/up.sh` | `docker compose up -d --build --wait --wait-timeout 300`. Builda a imagem, sobe `db` e `app` e espera os dois ficarem saudáveis. As migrations do Flyway e a seed rodam na subida da app. No fim imprime `Catraca no ar em http://localhost:<porta>`. Se falhar, mostra as últimas 200 linhas de `docker compose logs app` | `0` com o produto no ar; diferente de `0` se o build ou o healthcheck falhar |
| `./scripts/down.sh` | `docker compose --profile gates down --remove-orphans`. Remove os containers e a rede do projeto, inclusive os de gates, se sobrou algum. Mantém os volumes (`db-data`, `maven-cache`) | `0` |
| `./scripts/gates.sh [args do Maven]` | Builda o stage `gates`, roda `./mvnw -B -ntp verify <args>` no serviço `gates` (perfil `gates`, banco `db-test` em tmpfs) e no fim remove o `db-test` | O código de saída do Maven |
| `./scripts/aceitacao.sh [F0X ...]` | Roda, do host, os scripts de aceitação por feature (ver "Aceitação" abaixo) | `0` se todos passarem; senão, o código do primeiro script que falhou |
| `./scripts/login.sh`, `csrf.sh`, `post.sh` | Utilitários de sessão para contratos e scripts de aceitação (ver abaixo) | ver abaixo |

Todos os scripts são bash (`#!/usr/bin/env bash`), com fim de linha LF e bit de execução commitado. São compatíveis com o bash 3.2 do macOS: sem arrays associativos, sem `${var,,}`, sem `mapfile`, sem `grep -P` e sem `sed -i`. Cada um começa com `cd "$(dirname "$0")/.."` quando precisa do `compose.yaml`, então pode ser chamado de qualquer pasta.

Pré-requisito do host: Docker com Compose v2 (2.20 ou mais novo, por causa do `--wait-timeout`), Git, bash e curl.

#### `compose.yaml`

O arquivo não fixa `name:`. O nome do projeto Compose sai do nome da pasta, o que isola clones e worktrees no mesmo Docker (W4 paralela). Os nomes de serviço, volume, usuário e banco abaixo são interface: contratos e scripts os usam.

```yaml
services:
  db:
    image: postgres:17-alpine
    environment:
      POSTGRES_DB: catraca
      POSTGRES_USER: catraca
      POSTGRES_PASSWORD: catraca
    volumes:
      - db-data:/var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U catraca -d catraca"]
      interval: 2s
      timeout: 3s
      retries: 30

  app:
    build:
      context: .
      target: app
    depends_on:
      db:
        condition: service_healthy
    ports:
      - "${APP_PORT:-8080}:8080"
    environment:
      SPRING_DATASOURCE_URL: jdbc:postgresql://db:5432/catraca
      SPRING_DATASOURCE_USERNAME: catraca
      SPRING_DATASOURCE_PASSWORD: catraca
      TZ: America/Sao_Paulo
    mem_limit: 1g
    healthcheck:
      test: ["CMD", "bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/8080 && printf 'GET /actuator/health HTTP/1.0\\r\\nHost: localhost\\r\\n\\r\\n' >&3 && grep -q '\"status\":\"UP\"' <&3"]
      interval: 3s
      timeout: 5s
      retries: 40
      start_period: 30s

  db-test:
    image: postgres:17-alpine
    profiles: ["gates"]
    environment:
      POSTGRES_DB: catraca_test
      POSTGRES_USER: catraca
      POSTGRES_PASSWORD: catraca
    tmpfs:
      - /var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U catraca -d catraca_test"]
      interval: 2s
      timeout: 3s
      retries: 30

  gates:
    profiles: ["gates"]
    build:
      context: .
      target: gates
    depends_on:
      db-test:
        condition: service_healthy
    environment:
      SPRING_DATASOURCE_URL: jdbc:postgresql://db-test:5432/catraca_test
      SPRING_DATASOURCE_USERNAME: catraca
      SPRING_DATASOURCE_PASSWORD: catraca
      GATEWAY_DELAY_SCALE: "0.01"
      TZ: America/Sao_Paulo
      LOGGING_LEVEL_ROOT: WARN
      LOGGING_LEVEL_BR_COM_CATRACA: INFO
    volumes:
      - maven-cache:/root/.m2

volumes:
  db-data:
  maven-cache:
```

Garantias para contratos e scripts:

| Item | Valor |
| ---- | ----- |
| Serviço do banco do produto | `db`, sem porta publicada no host |
| Usuário / banco / senha do Postgres | `catraca` / `catraca` / `catraca`. Também ficam em `POSTGRES_USER` e `POSTGRES_DB` dentro do container. A senha é de um banco local sem porta exposta, não um segredo |
| Comando de SQL nos contratos | `docker compose exec -T db psql -U catraca -d catraca -c "<sql>"`. Para saída sem cabeçalho e parar no primeiro erro: `docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At -c "<sql>"` |
| Serviço da aplicação | `app`, porta `${APP_PORT:-8080}` do host → `8080` do container |
| Logs da aplicação | `docker compose logs app` |
| Endereço do produto e da API | `http://localhost:${APP_PORT:-8080}` (RA-08) |
| Fuso | `TZ=America/Sao_Paulo` no container; o bean `Clock` também usa esse fuso |
| Heap | `mem_limit: 1g` com `-XX:MaxRAMPercentage=75.0` no `ENTRYPOINT` |
| Chaves de pagamento | Nenhuma variável de pagamento no serviço `app`. `GATEWAY_DELAY_SCALE` só existe no serviço `gates` |

O banco de gates (`db-test`) tem o mesmo usuário e senha e o banco `catraca_test`. Ele roda em tmpfs: cada `gates.sh` começa de banco vazio.

#### `Dockerfile` e `.dockerignore`

Multi-stage, com os stages `source`, `build`, `gates` e `app`:

```dockerfile
FROM eclipse-temurin:21-jdk AS source
WORKDIR /workspace
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -B -ntp -q dependency:go-offline
COPY src src

FROM source AS build
RUN ./mvnw -B -ntp -q package -Dmaven.test.skip=true

FROM source AS gates
ENTRYPOINT ["./mvnw", "-B", "-ntp", "verify"]

FROM eclipse-temurin:21-jre AS app
RUN groupadd --system catraca && useradd --system --gid catraca --no-create-home catraca
WORKDIR /app
COPY --from=build /workspace/target/catraca.jar /app/app.jar
USER catraca
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
```

- O stage `gates` **copia** o código (sem bind mount): os gates testam exatamente os arquivos do build context, como o avaliador vê.
- O `.dockerignore` é uma lista de permissão: `*`, `!pom.xml`, `!mvnw`, `!.mvn`, `!src`. Nada mais entra no contexto (nem `target/`, `.git`, `.env` ou `docs/`).
- O `pom.xml` usa `<finalName>catraca</finalName>`, então o jar é sempre `target/catraca.jar`.

#### Configuração da aplicação (`src/main/resources/application.properties`)

```properties
spring.application.name=catraca
spring.jpa.hibernate.ddl-auto=validate
spring.jpa.open-in-view=false
spring.flyway.out-of-order=true
server.servlet.session.tracking-modes=cookie
server.servlet.session.cookie.same-site=lax
management.endpoints.web.exposure.include=health
server.error.whitelabel.enabled=false
```

A conexão com o banco vem só das variáveis `SPRING_DATASOURCE_*` do compose. Outras features não editam este arquivo. Se precisarem de propriedades, usam um `.properties` próprio carregado por `@PropertySource` no próprio pacote (como a F03 faz com `GATEWAY_DELAY_SCALE`).

#### Gates

- `./scripts/gates.sh` faz `docker compose --profile gates build gates` e depois `docker compose --profile gates run --rm -T gates "$@"`. O `run` sobe o `db-test` e espera ele ficar saudável. No fim, `docker compose --profile gates rm -sfv db-test` remove o banco de teste. O script sai com o código do `run`, que é o código do Maven.
- Os argumentos vão direto para o Maven, depois de `verify`. Exemplos: `./scripts/gates.sh -Dtest=MoneyTest` e `./scripts/gates.sh -Dcatraca.gates.falhar=true`.
- O cache do Maven fica no volume `maven-cache`, montado em `/root/.m2`.
- Saída: o log do Maven em modo batch (`-B`, sem cores, sem progresso de download). O Surefire imprime uma linha por classe, no formato `Tests run: N, Failures: F, Errors: E, Skipped: S, Time elapsed: … -- in br.com.catraca.<pacote>.<Classe>`. Os contratos fazem `grep` nessas linhas.
- Surefire: só `**/*Test.java` (`<includes>` explícito). Não há Failsafe; tudo roda no `verify`. A execução é sequencial, numa JVM, sem paralelismo de testes, porque os testes de integração compartilham o banco e o limpam antes de cada teste.
- Teste-sentinela: `br.com.catraca.GatesSentinelTest` falha só quando a propriedade `catraca.gates.falhar` é `true`. O `pom.xml` declara `<catraca.gates.falhar>false</catraca.gates.falhar>` nas properties e repassa o valor ao Surefire em `<systemPropertyVariables>`. `./scripts/gates.sh -Dtest=GatesSentinelTest -Dcatraca.gates.falhar=true` termina com código diferente de `0`, o que prova que uma falha de teste chega ao código de saída.
- Ambiente dos testes: `db-test`, `GATEWAY_DELAY_SCALE=0.01`, log `WARN` (com `INFO` para `br.com.catraca`).

#### Scripts de sessão para contratos (`scripts/login.sh`, `scripts/csrf.sh`, `scripts/post.sh`)

URL base dos três: `BASE_URL`, se definida; senão, `http://localhost:${APP_PORT:-8080}`. A variável `WEB` dos contratos não é lida pelos scripts.

| Script | Uso | Comportamento | Saída | Código |
| ------ | --- | ------------- | ----- | ------ |
| `login.sh` | `scripts/login.sh <email> <senha> <cookiejar>` | Apaga e recria o cookie jar, obtém o token com `csrf.sh` e faz `POST /entrar` com `email`, `password` e `_csrf` (url-encoded). Sucesso: `302` com `Location` sem `/entrar` | Sucesso, em stdout: `login ok: <email> -> <Location>`. Falha, em stderr: `login falhou: <email> (HTTP <código>, Location: <url>)` | `0` sucesso; `1` falha de login ou de conexão; `2` uso errado |
| `csrf.sh` | `scripts/csrf.sh <cookiejar>` | Cria o arquivo do jar se não existir e faz `GET /csrf` com o jar (`-b`/`-c`). Funciona com jar de visitante sem login: a sessão é criada e gravada no jar | O token, numa linha | `0` com token; `1` se a resposta não for `200` ou vier vazia; `2` uso errado |
| `post.sh` | `scripts/post.sh <cookiejar> <caminho> [campo=valor ...]` | Obtém um token novo com `csrf.sh` e faz o POST de formulário com o jar, `--data-urlencode "_csrf=<token>"` e `--data-urlencode` para cada `campo=valor` (só o valor é codificado). Sem campos, envia só o `_csrf`. Não segue redirect | **Sempre três partes, nesta ordem:** linha 1 `HTTP <código>`; linha 2 `Location: <url>` (absoluta, como o curl informa em `%{redirect_url}`; sem redirect, a linha é `Location: ` sem valor); da linha 3 em diante, o corpo da resposta, como veio | `0` se houve resposta HTTP (qualquer status); `1` falha de conexão ou de token; `2` uso errado |

Exemplos de saída do `post.sh`:

```text
HTTP 302
Location: http://localhost:8080/entrar?cadastrado
```

```text
HTTP 422
Location: 
<!DOCTYPE html>
<html lang="pt-BR">…
```

**Rota de apoio `GET /csrf`** (servida pela app, permitida a visitantes):

- Resposta `200`, `Content-Type: text/plain;charset=UTF-8`, corpo só com o token, sem HTML.
- O valor vem do atributo `CsrfToken` da requisição (`CsrfToken token` como argumento do controller, `token.getToken()`). Com o `XorCsrfTokenRequestAttributeHandler`, padrão do Spring Security 7, esse valor é mascarado e muda a cada chamada, e qualquer um deles é aceito no POST da mesma sessão. O token cru do `CsrfTokenRepository` **não** pode ser devolvido, porque o handler o rejeitaria.
- Para visitante, o primeiro acesso cria a sessão (cookie `JSESSIONID`). Depois do login, o Spring Security troca o token. Por isso o `post.sh` pede um token novo a cada chamada.
- Não há CORS configurado, então outra origem não lê a resposta.

#### Aceitação (`scripts/aceitacao.sh` e `scripts/aceitacao/F0X.sh`)

Interface para todas as features:

- Cada feature que tem critérios que exigem o produto no ar cria `scripts/aceitacao/F0X.sh`, executável, que roda do host contra o ambiente subido por `./scripts/up.sh`.
- Cada item verificado imprime uma linha: `ok <ID> <título>` em caso de sucesso, ou `FALHA <ID>: <detalhe>`. `<ID>` é o critério ou o item de contrato, por exemplo `CA-F01-02` ou `CT-F03-05`. O script sai com `0` se todos os itens passarem e com valor diferente de `0` se algum falhar.
- O script usa os utilitários da F01 (`login.sh`, `csrf.sh`, `post.sh`), `curl` e `docker compose exec -T db psql -U catraca -d catraca`. Lê `BASE_URL`/`APP_PORT` do ambiente, como os utilitários.
- O agregador `./scripts/aceitacao.sh` roda, em ordem crescente de nome, todos os `scripts/aceitacao/F0*.sh` **executáveis** existentes, repassando o ambiente (`BASE_URL`, `APP_PORT`). Antes de cada script imprime `== F0X ==`. Para no primeiro script que sair com código diferente de `0` e sai com esse código. Se todos passarem, imprime `aceitação: N scripts ok` e sai com `0`. Com argumentos (`./scripts/aceitacao.sh F01 F03`), roda só os scripts indicados, na ordem dada.
- Os scripts de aceitação continuam valendo depois das features seguintes (o CI-01 roda todos contra a `main`). Por isso não dependem de conteúdo provisório, como o placeholder de `GET /`.

**`scripts/aceitacao/F01.sh`** automatiza os critérios de harness que não cabem no container de gates (CA-F01-01, 02, 03, 05 e 09). Ele precisa do ambiente no ar no início, derruba e sobe o ambiente no meio e termina com o ambiente no ar:

| Ordem | Item | Verificação |
| ----- | ---- | ----------- |
| 0 | pré-condição | `GET /actuator/health` responde `"status":"UP"`. Se não responder, imprime `FALHA CA-F01-01: ambiente fora do ar (rode ./scripts/up.sh)` e sai |
| 1 | `CA-F01-01` | `GET /entrar` → `200` com `name="email"` e `type="password"`; `docker compose logs app` contém `Seed concluída: 3 contas`; `login.sh` funciona para as três contas da seed |
| 2 | `CA-F01-05` | Nenhuma variável do container `app` tem no nome `PAYMENT`, `PAGAMENTO` ou `GATEWAY` junto com `KEY`, `SECRET`, `TOKEN` ou `CHAVE` (`docker compose exec -T app env`); o produto está no ar sem essas variáveis. A regra é mais estreita que a do CT-F01-03 de propósito: continua valendo quando a F04 configurar a chave de parceiro, que não é chave de pagamento |
| 3 | `CA-F01-09` | `AGENTS.md` contém `./scripts/up.sh`, `./scripts/down.sh`, `./scripts/gates.sh`, `## Regras do projeto` e `## Mapa dos artefatos`; `CLAUDE.md` contém `@AGENTS.md` |
| 4 | `CA-F01-02` | Guarda o nome do projeto (rótulo `com.docker.compose.project` do container `app`); `./scripts/down.sh` sai com `0`; `docker ps -a --filter label=com.docker.compose.project=<projeto>` não lista nenhum container; `curl` em `/actuator/health` não conecta |
| 5 | `CA-F01-03` | `./scripts/up.sh` sai com `0`; health `UP`; o log mostra `Seed concluída: 3 contas (criadas: 0, já existentes: 3)`; `login.sh` funciona para as três contas da seed |

No fim imprime `F01: N ok, M falhas`.

#### Apoio a testes (`br.com.catraca.testsupport`, em `src/test/java`)

Usado pelas outras features **sem edição** (AGENTS, regra 11). Nenhuma classe do pacote tem `@Component`: os beans entram pelo `@Import(TestSupportConfiguration.class)` da `IntegrationTestBase`, que é uma `@TestConfiguration`. Assim nada vaza para outros contextos de teste, e todos os testes que estendem a base compartilham um contexto em cache.

```java
package br.com.catraca.testsupport;

/**
 * Base de todo teste de integração: contexto completo da aplicação (Spring Security ativo),
 * PostgreSQL real do db-test, MockMvc. Os testes NÃO são @Transactional: cada requisição
 * e cada fixture comitam de verdade (necessário para concorrência e para o MockMvc).
 */
@SpringBootTest
@AutoConfigureMockMvc            // módulo spring-boot-webmvc-test (Boot 4)
@Import(TestSupportConfiguration.class)
public abstract class IntegrationTestBase {

    @Autowired protected MockMvcTester mvc;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected DatabaseCleaner databaseCleaner;
    @Autowired protected TestUsers testUsers;
    @Autowired protected DomainFixtures fixtures;
    @Autowired protected AdjustableClock clock;

    /** Antes de cada teste: databaseCleaner.clean() e clock.reset(). */
    @BeforeEach
    protected void resetSharedState();

    /** Nova sessão de navegador (cookies e CSRF reais) sobre o mvc. */
    protected BrowserSession newBrowser();
}

/** Beans de teste: AdjustableClock (@Primary, vence o Clock da aplicação), DatabaseCleaner,
 *  TestUsers, DomainFixtures. */
@TestConfiguration
public class TestSupportConfiguration { }

public class DatabaseCleaner {
    /** TRUNCATE payment_jobs, tickets, events, users RESTART IDENTITY CASCADE.
     *  TRUNCATE não dispara os triggers de UPDATE. Apaga também as contas da seed;
     *  quem precisa delas usa TestUsers (organizerA(), organizerB(), participant()). */
    public void clean();
}

/** Relógio de teste. Congelado por padrão; injetado em todo lugar que pede Clock. */
public class AdjustableClock extends Clock {
    /** 2026-12-30T12:00:00-03:00 (= 2026-12-30T15:00:00Z). */
    public static final Instant DEFAULT_INSTANT = Instant.parse("2026-12-30T15:00:00Z");

    /** Volta a DEFAULT_INSTANT, congelado. Chamado antes de cada teste pela base. */
    public void reset();
    /** Congela no instante dado. */
    public void setInstant(Instant instant);
    /** Avança o instante congelado (ou desloca o relógio do sistema, se estiver em useSystemTime). */
    public void advance(Duration duration);
    /** Passa a seguir o relógio do sistema, até o próximo reset()/setInstant(). */
    public void useSystemTime();

    @Override public ZoneId getZone();          // America/Sao_Paulo
    @Override public Instant instant();
    @Override public Clock withZone(ZoneId zone); // visão no outro fuso que lê o mesmo instante
}

public class TestUsers {
    /** Senha de todas as contas criadas aqui; igual à da seed, para os fluxos de login. */
    public static final String PASSWORD = "catraca123";

    /** Contas da seed (mesmos nomes, e-mails e papéis do SeedRunner), criadas se não existirem.
     *  Chamam SeedRunner.seed(), que é idempotente. */
    public CurrentUser organizerA();
    public CurrentUser organizerB();
    public CurrentUser participant();

    /** Conta nova com e-mail único (organizador.N@teste.catraca / participante.N@teste.catraca). */
    public CurrentUser newOrganizer();
    public CurrentUser newParticipant();

    /** Conta com dados explícitos; e-mail normalizado com Emails.normalize; senha com o PasswordEncoder. */
    public CurrentUser create(String name, String email, String rawPassword, Role role);

    /** MockMvc autenticado com o CurrentUser como principal:
     *  mvc.get().uri("/organizador").with(testUsers.as(user)).
     *  Para POST, combine com SecurityMockMvcRequestPostProcessors.csrf(). */
    public RequestPostProcessor as(CurrentUser user);
}

/** Dados de domínio direto no banco, comitados. Eventos e ingressos chegam ao status pedido
 *  pelas transições que os triggers aceitam (nada de UPDATE proibido). */
public class DomainFixtures {
    /** DRAFT, nome "Evento de teste", local "Local de teste", startsAt = clock + 30 dias,
     *  lotação 10, preço 10000. */
    public Event draftEvent(Long organizerId);
    public Event draftEvent(Long organizerId, int capacity, long priceCents);
    /** DRAFT → PUBLISHED (publishedAt = clock). */
    public Event publishedEvent(Long organizerId);
    public Event publishedEvent(Long organizerId, int capacity, long priceCents);
    /** DRAFT → PUBLISHED → CANCELLED (cancelledAt = clock), em transações separadas. */
    public Event cancelledEvent(Long organizerId, int capacity, long priceCents);
    /** Evento em qualquer status, pelo caminho acima (DRAFT; DRAFT → PUBLISHED; … → CANCELLED). */
    public Event event(Long organizerId, EventStatus status, int capacity, long priceCents);
    /** Evento existente PUBLISHED → CANCELLED (cancelledAt = clock). Só o evento: os ingressos
     *  ficam como estão (quem simula a F07 estorna/cancela cada um com refund/ticket). */
    public Event cancel(String eventId);

    /** Ingresso de parceiro (PARTNER_API, sem participante, buyerEmail "parceiro@teste.catraca",
     *  cardLast4 "0001", preço = preço atual do evento, código de Ids.newTicketCode()).
     *  Nasce PENDING e vai até o status pedido: CONFIRMED, DECLINED e CANCELLED a partir de
     *  PENDING; REFUNDED passando por CONFIRMED. */
    public Ticket ticket(String eventId, TicketStatus status);
    /** Igual, com preço explícito (ex.: ingresso comprado antes de uma mudança de preço). */
    public Ticket ticket(String eventId, TicketStatus status, long priceCents);
    /** Forma completa: qualquer status, canal e preço. participantId obrigatório em STOREFRONT
     *  (buyerEmail = e-mail da conta) e nulo em PARTNER_API. checkedIn = true exige CONFIRMED ou
     *  REFUNDED: o check-in é marcado em CONFIRMED e, para REFUNDED, o estorno vem depois,
     *  mantendo o checkedInAt (como no cancelamento real da F07). */
    public Ticket ticket(String eventId, TicketStatus status, TicketChannel channel,
                         Long participantId, long priceCents, boolean checkedIn);
    /** Ingresso da vitrine (STOREFRONT) do participante, buyerEmail = e-mail da conta. */
    public Ticket storefrontTicket(String eventId, Long participantId, TicketStatus status);
    /** CONFIRMED com checkedInAt = clock. */
    public Ticket checkedInTicket(String eventId);
    /** Marca o check-in (checkedInAt = clock) num ingresso existente CONFIRMED e sem check-in;
     *  senão IllegalStateException. */
    public Ticket checkIn(String ticketId);
    /** Ingresso existente CONFIRMED → REFUNDED, mantendo o checkedInAt, se houver. */
    public Ticket refund(String ticketId);
    /** Job de pagamento ainda não processado. */
    public PaymentJob paymentJob(String ticketId, PaymentOutcome outcome, Instant dueAt);
}

/** Navegador simulado sobre o MockMvc: guarda a sessão (MockHttpSession, trocada quando o
 *  servidor a invalida ou recria), obtém o token em GET /csrf e o envia como _csrf nos POSTs.
 *  Não segue redirects. */
public class BrowserSession {
    public MvcTestResult get(String path);
    /** POST de formulário; fields no formato "campo=valor"; inclui _csrf da sessão. */
    public MvcTestResult post(String path, String... fields);
    public MvcTestResult postWithoutCsrf(String path, String... fields);
    /** POST /entrar com email e password; devolve o 302 do Spring Security. */
    public MvcTestResult login(String email, String password);
    /** login(user.email(), TestUsers.PASSWORD). */
    public MvcTestResult loginAs(CurrentUser user);
    /** POST /sair com CSRF. */
    public MvcTestResult logout();
    /** Token atual da sessão (GET /csrf). */
    public String csrfToken();
}
```

Observações:

- No MockMvc, o redirect depois do login com requisição guardada vem com a URL completa (`http://localhost/organizador`), e o destino padrão vem como caminho (`/organizador`). Os testes comparam pelo caminho.
- O MockMvc não passa pelas páginas de erro do container: um `403` ou `404` vem sem corpo. O corpo das páginas de erro é testado chamando `GET /error` com o atributo `jakarta.servlet.error.status_code` e `Accept: text/html` (seção 10). Com a aplicação no ar, o contrato verifica o resultado completo.
- `AdjustableClock` congelado não move o worker agendado da F03. Quem precisa de tempo correndo chama `useSystemTime()` ou `advance(...)`.

### F01.P2: Esquema, entidades e repositórios

O esquema completo está na seção 6 (DDL, constraints e triggers). Entidades e repositórios ficam em `br.com.catraca.domain`. Não há associações JPA: as chaves estrangeiras são ids simples. As entidades usam `@DynamicUpdate`, então o UPDATE grava só as colunas alteradas. Os métodos de domínio repetem as transições dos triggers e lançam `IllegalStateException` antes de chegar ao banco.

```java
package br.com.catraca.domain;

public enum Role { PARTICIPANT, ORGANIZER }

public enum EventStatus {
    DRAFT("rascunho"), PUBLISHED("publicado"), CANCELLED("cancelado");
    public String label();
}

public enum TicketStatus {
    PENDING("pendente"), CONFIRMED("confirmado"), DECLINED("recusado"),
    CANCELLED("cancelado"), REFUNDED("estornado");
    public String label();      // rótulo da interface (PRD 3)
    public String apiValue();   // valor da API (PRD 3): "pending", "confirmed", ...
}

public enum TicketChannel { STOREFRONT, PARTNER_API }

public enum PaymentOutcome { APPROVE, DECLINE }

@Entity @Table(name = "users")
public class User {
    protected User() {}
    /** name já com trim; email já normalizado (Emails.normalize); passwordHash do PasswordEncoder. */
    public static User create(String name, String email, String passwordHash, Role role);
    public Long getId();
    public String getName();
    public String getEmail();
    public String getPasswordHash();
    public Role getRole();
}

@Entity @Table(name = "events") @DynamicUpdate
public class Event {
    protected Event() {}
    /** Novo rascunho: id = Ids.newEventId(), status DRAFT, publishedAt e cancelledAt nulos.
     *  Não valida R01/R03 (a F02 valida); nulos → NullPointerException. */
    public static Event draft(Long organizerId, String name, Instant startsAt, String venue,
                              int capacity, long priceCents);
    public String getId();
    public Long getOrganizerId();
    public String getName();
    public Instant getStartsAt();
    public String getVenue();
    public int getCapacity();
    public long getPriceCents();
    public EventStatus getStatus();
    public Instant getPublishedAt();
    public Instant getCancelledAt();
    public boolean isCancelled();
    /** Troca os cinco campos editáveis, sem mudar o status. Em CANCELLED → IllegalStateException. */
    public void edit(String name, Instant startsAt, String venue, int capacity, long priceCents);
    /** DRAFT → PUBLISHED, publishedAt = at. Outro status → IllegalStateException
     *  (quem quer "publicar de novo sem efeito" checa o status antes, como a F02). */
    public void publish(Instant at);
    /** PUBLISHED → CANCELLED, cancelledAt = at. Outro status → IllegalStateException. */
    public void cancel(Instant at);
}

@Entity @Table(name = "tickets") @DynamicUpdate
public class Ticket {
    protected Ticket() {}
    /** Ingresso novo PENDING, id = Ids.newTicketId(). participantId obrigatório em STOREFRONT
     *  e nulo em PARTNER_API (senão IllegalArgumentException). cardLast4 = 4 dígitos. */
    public static Ticket pending(String eventId, String code, long priceCents, TicketChannel channel,
                                 Long participantId, String buyerEmail, String cardLast4,
                                 Instant createdAt);
    public String getId();
    public String getEventId();
    public String getCode();
    public TicketStatus getStatus();
    public long getPriceCents();          // sem setter: imutável (R03, R12)
    public TicketChannel getChannel();
    public Long getParticipantId();
    public String getBuyerEmail();
    public String getCardLast4();
    public Instant getCheckedInAt();
    public Instant getCreatedAt();
    public boolean isCheckedIn();
    public void confirm();                // PENDING → CONFIRMED
    public void decline();                // PENDING → DECLINED
    public void cancel();                 // PENDING → CANCELLED
    public void refund();                 // CONFIRMED → REFUNDED
    public void checkIn(Instant at);      // exige CONFIRMED e checkedInAt nulo
    // qualquer outra transição → IllegalStateException
}

@Entity @Table(name = "payment_jobs")
public class PaymentJob {
    protected PaymentJob() {}
    public static PaymentJob schedule(String ticketId, PaymentOutcome outcome, Instant dueAt);
    public Long getId();
    public String getTicketId();
    public PaymentOutcome getOutcome();
    public Instant getDueAt();
    public Instant getProcessedAt();
    public boolean isProcessed();
    public void markProcessed(Instant at);  // já processado → IllegalStateException
}

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByEmail(String normalizedEmail);
    boolean existsByEmail(String normalizedEmail);
}

public interface EventRepository extends JpaRepository<Event, String> {
    /**
     * SELECT ... FOR UPDATE da linha do evento. Exige transação de escrita ativa
     * (MANDATORY: sem transação → IllegalTransactionStateException; numa transação readOnly
     * o PostgreSQL recusa o FOR UPDATE). Deve ser a PRIMEIRA carga do evento na transação:
     * se o evento já estiver no contexto de persistência, o Hibernate devolve a instância
     * antiga. O lock vale até o commit ou o rollback.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Event e where e.id = :id")
    @Transactional(propagation = Propagation.MANDATORY)
    Optional<Event> findByIdForUpdate(@Param("id") String id);
}

public interface TicketRepository extends JpaRepository<Ticket, String> { }

public interface PaymentJobRepository extends JpaRepository<PaymentJob, Long> { }
```

Consultas específicas (contagem de vagas, Meus ingressos, busca por código, fila de jobs) **não** entram nesses repositórios. Cada feature as cria no próprio pacote (AGENTS, regra 9). Como as colunas são ids simples (`organizerId`, `eventId`, `participantId`, `ticketId`), as consultas derivadas não precisam de join.

### F01.P3: Identidade, sessão e regras de rota

**Usuário logado:** `identity.CurrentUser` é o principal do Spring Security. O mesmo objeto chega aos controllers e às views. Não há argument resolver próprio.

```java
package br.com.catraca.identity;

public final class CurrentUser implements UserDetails, CredentialsContainer {
    public static CurrentUser of(User user);

    public Long id();
    public String name();
    public String email();          // normalizado (minúsculas, sem espaços nas pontas)
    public Role role();
    public boolean isOrganizer();
    public boolean isParticipant();

    // UserDetails
    @Override public String getUsername();   // email
    @Override public String getPassword();   // hash BCrypt até eraseCredentials(); depois null
    @Override public Collection<? extends GrantedAuthority> getAuthorities(); // [ROLE_ORGANIZER] ou [ROLE_PARTICIPANT]
    @Override public void eraseCredentials();

    // equals e hashCode pelo id
}
```

- Controllers: `@AuthenticationPrincipal CurrentUser user`. Visitante → `null`. As regras de rota abaixo garantem que rotas protegidas nunca recebem `null`.
- Views: o `identity.web.CurrentUserAdvice` (`@ControllerAdvice`) põe o mesmo objeto no model com o nome `currentUser` (constante `CurrentUserAdvice.MODEL_ATTRIBUTE`), em toda requisição de controller. Visitante → `null`. Nas views: `${currentUser != null}`, `${currentUser.name()}`, `${currentUser.isOrganizer()}`. O nome `currentUser` é reservado: nenhuma feature o reutiliza.
- Views de `@ExceptionHandler` não passam pelos `@ModelAttribute` do advice. Quem renderiza uma view num `@ExceptionHandler` põe o `CurrentUser` no model com esse mesmo nome, como a F02 faz no `EventErrorAdvice`.
- A sessão guarda o `CurrentUser` de quando o login foi feito. O PRD não tem edição de perfil, então os dados não ficam desatualizados.

**Cadeia de segurança web** (`identity.WebSecurityConfig`, um `SecurityFilterChain`):

- `securityMatcher` = tudo **menos** `/api/partner/**` (`NegatedRequestMatcher` sobre `PathPatternRequestMatcher`). A F04 cria a cadeia dela com `securityMatcher("/api/partner/**")` sem disputar ordem: as duas cadeias não se sobrepõem, e o Spring Security não recusa a segunda (ele recusa cadeias depois de uma que casa qualquer requisição).
- Até a F04 existir, `/api/partner/**` não passa por cadeia nenhuma e responde `404`, sem redirecionar e sem exigir CSRF.
- Form login, CSRF ligado (padrão), sessão por cookie (`JSESSIONID`, `SameSite=Lax`), proteção de fixação de sessão (o id muda no login).
- `RequestCache` de sessão com `setMatchingRequestParameterName(null)`: depois do login, o redirect para a página guardada vem limpo, sem `?continue`. Só GET é guardado (padrão do Spring Security): um POST de visitante não é repetido depois do login.
- Acesso negado: visitante → entry point de form login (`302` para `/entrar`); logado sem o papel → `AccessDeniedHandlerImpl` padrão (`sendError(403)`), que o Spring Boot renderiza com `templates/error/403.html` ("Acesso negado"). Falha de CSRF também dá `403`.

Regras, na ordem em que são avaliadas:

| Regra | Rotas | Acesso | Dona da rota |
| ----- | ----- | ------ | ------------ |
| 1 | dispatch `ERROR` e `FORWARD`; `/error` | todos | F01 (páginas de erro) |
| 2 | `GET /actuator/health`, `/css/**`, `/favicon.ico` | todos | F01 |
| 3 | `/entrar`, `/cadastro`, `GET /csrf` | todos | F01 |
| 4 | `GET /`, `GET /eventos/**` | todos | F03 (placeholder da F01 em `/`) |
| 5 | `POST /eventos/*/comprar` | `PARTICIPANT` | F03 |
| 6 | `/meus-ingressos`, `/meus-ingressos/**` | `PARTICIPANT` | F03 |
| 7 | `/organizador`, `/organizador/**` | `ORGANIZER` | F01 (`/organizador`), F02, F05, F06, F07 |
| 8 | qualquer outra | autenticado | - |

- As features seguintes **não** criam regra web: as rotas delas já estão cobertas. Rota nova fora dessa tabela exige login (regra 8) e, se precisar de outro acesso, revisão desta spec.
- `POST /sair` (logout) é tratado pelo filtro de logout: exige sessão e CSRF, e não tem regra própria.

**Login, logout e cadastro:**

| Item | Valor |
| ---- | ----- |
| Página de login | `GET /entrar` (`identity.web.LoginController`) |
| Processamento | `POST /entrar` (Spring Security), campos `email` e `password` |
| Busca do usuário | `identity.CatracaUserDetailsService`, que normaliza o e-mail com `Emails.normalize` antes de buscar |
| Sucesso | `identity.LoginSuccessHandler` (subclasse de `SavedRequestAwareAuthenticationSuccessHandler`): volta à página guardada; sem página guardada, organizador → `/organizador` e participante → `/` |
| Falha | `302` para `/entrar?erro` |
| Logout | `POST /sair` → `302` para `/entrar?saiu`; invalida a sessão e apaga o cookie `JSESSIONID` |
| Cadastro | `GET`/`POST /cadastro` (`identity.web.RegistrationController` + `identity.RegistrationService`). Cria só `PARTICIPANT`, sem login automático. Sucesso: `302` para `/entrar?cadastrado` |
| Senhas | `PasswordEncoder` = `BCryptPasswordEncoder` (custo padrão 10), bean em `identity.PasswordConfig` |

Detalhes de telas, validações e mensagens: seções 7 e 8.

### F01.P4: Seed

```java
package br.com.catraca.identity;

@Component
public class SeedRunner implements ApplicationRunner {
    public static final String PASSWORD = "catraca123";
    public static final List<SeedAccount> ACCOUNTS = List.of(
        new SeedAccount("Organizador A", "organizador.a@catraca.test", Role.ORGANIZER),
        new SeedAccount("Organizador B", "organizador.b@catraca.test", Role.ORGANIZER),
        new SeedAccount("Participante",  "participante@catraca.test",  Role.PARTICIPANT));

    /** Idempotente. Para cada conta: INSERT ... ON CONFLICT (email) DO NOTHING, com o hash de
     *  PASSWORD gerado pelo PasswordEncoder. Conta já existente não é alterada (nem a senha).
     *  Loga, em INFO: "Seed concluída: 3 contas (criadas: N, já existentes: M)". */
    @Transactional
    public SeedResult seed();

    /** Na subida da aplicação: chama seed(). */
    @Override public void run(ApplicationArguments args);
}

public record SeedAccount(String name, String email, Role role) {}
public record SeedResult(int created, int existing) {}
```

- A seed roda a cada subida, depois das migrations do Flyway e antes de a app ficar saudável (o `ApplicationRunner` roda antes de a aplicação ficar pronta para receber tráfego).
- O log da seed é evidência de contrato: primeira subida num volume novo → `criadas: 3, já existentes: 0`; subidas seguintes → `criadas: 0, já existentes: 3`.
- A chave de parceiro `catraca-parceiro-demo` (README) é da F04, não da seed.

### F01.P5: Layout e navegação

**Como uma página usa o layout** (fragmento parametrizado do Thymeleaf, sem layout dialect):

```html
<!DOCTYPE html>
<html xmlns:th="http://www.thymeleaf.org"
      th:replace="~{layout :: layout(~{::title}, ~{::main})}">
<head>
  <title>Meus eventos · Catraca</title>
</head>
<body>
<main>
  <h1>Meus eventos</h1>
  …
</main>
</body>
</html>
```

`templates/layout.html`:

```html
<!DOCTYPE html>
<html lang="pt-BR" xmlns:th="http://www.thymeleaf.org" th:fragment="layout(title, content)">
<head>
  <meta charset="UTF-8">
  <title th:replace="${title}">Catraca</title>
  <link rel="stylesheet" th:href="@{/css/app.css}">
</head>
<body>
<header>
  <nav id="nav">…</nav>
</header>
<main th:replace="${content}"></main>
</body>
</html>
```

- Toda página tem um `<title>` (sugestão: `<Página> · Catraca`) e um único `<main>` com o conteúdo.
- O layout lê só `currentUser` do model e funciona com ele nulo (visitante).
- CSS mínimo em `static/css/app.css`. Qualidade visual está fora do escopo (PRD 15).

**Navegação** (`<nav id="nav">`; ids e textos exatos, nesta ordem no HTML):

| Id | Elemento | Texto | Destino | Visitante | Participante | Organizador |
| -- | -------- | ----- | ------- | --------- | ------------ | ----------- |
| `nav-vitrine` | `<a>` | `Vitrine` | `/` | sim | sim | sim |
| `nav-entrar` | `<a>` | `Entrar` | `/entrar` | sim | não | não |
| `nav-cadastrar` | `<a>` | `Cadastrar` | `/cadastro` | sim | não | não |
| `nav-meus-ingressos` | `<a>` | `Meus ingressos` | `/meus-ingressos` | não | sim | não |
| `nav-organizador` | `<a>` | `Área do organizador` | `/organizador` | não | não | sim |
| `nav-sair` | `<form method="post">` com botão | `Sair` | `POST /sair` (`th:action`, com `_csrf`) | não | sim | sim |

Os destinos `/` (vitrine), `/meus-ingressos` (F03) e `/organizador/eventos` (F02) chegam com as features donas. O contrato da F01 não verifica se esses destinos funcionam.

**Página `/organizador`** (F01; `identity.web.OrganizerHomeController`, `templates/identity/organizador.html`):

```html
<h1>Área do organizador</h1>
<p id="saudacao">Olá, Organizador A</p>
<a id="link-meus-eventos" href="/organizador/eventos">Meus eventos</a>
```

É o destino do link "Área do organizador" e do login do organizador. O link "Meus eventos" leva à lista da F02.

**Vitrine provisória em `GET /` (repasse explícito à F03):**

- Arquivos: `src/main/java/br/com/catraca/shared/web/PlaceholderHomeController.java` (`@GetMapping("/")`) e `src/main/resources/templates/inicio-provisorio.html` (layout + `<h1>Catraca</h1><p id="vitrine-provisoria">A vitrine de eventos chega em breve.</p>`).
- A F03 **apaga esses dois arquivos** e mapeia a vitrine em `GET /`. É a única edição de arquivo da F01 autorizada a outra feature. Se o placeholder ficar, a subida falha por mapeamento ambíguo.
- Nenhum teste da F01 e nenhum script de aceitação depende do texto do placeholder. Os testes só afirmam que `GET /` é público e responde `200`, o que continua valendo com a vitrine.

### F01.P6: Utilitários compartilhados

```java
package br.com.catraca.shared;

public final class Money {
    /** Centavos → "R$ 1.234,56", montado à mão com espaço comum (U+0020) depois de "R$",
     *  ponto de milhar e vírgula decimal. 0 → "R$ 0,00"; 35000 → "R$ 350,00";
     *  123456789 → "R$ 1.234.567,89". Negativo → IllegalArgumentException. */
    public static String format(long cents);
    /** Inverso de format: "R$ 1.234,56" ou "1.234,56" → 123456. Outro formato → IllegalArgumentException. */
    public static long parse(String text);
}

public final class Ids {
    public static final String EVENT_PREFIX = "evt_";
    public static final String TICKET_PREFIX = "tkt_";
    public static final String TICKET_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    public static final int TICKET_CODE_LENGTH = 8;

    /** "evt_" + 8 caracteres de [a-z0-9] (SecureRandom). */
    public static String newEventId();
    /** "tkt_" + 8 caracteres de [a-z0-9] (SecureRandom). */
    public static String newTicketId();
    /** 8 caracteres de TICKET_CODE_ALPHABET (SecureRandom). Não garante unicidade:
     *  quem grava trata a colisão (F03: checagem prévia + índice único). */
    public static String newTicketCode();
}

public final class Emails {
    public static final int MAX_LENGTH = 254;
    /** trim + toLowerCase(Locale.ROOT); null → "". */
    public static String normalize(String raw);
    /** Para e-mail já normalizado: até 254 caracteres, formato algo@dominio.tld
     *  (^[^@\s]+@[^@\s]+\.[^@\s]+$) E aceito pelo @Email do Bean Validation
     *  (Validator.validateValue). Todo e-mail aceito aqui passa no @Email da F03 e da F04. */
    public static boolean isValid(String email);
}

public final class DateTimes {
    public static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    /** "05/12/2030 21:00" (dd/MM/yyyy HH:mm, em ZONE). */
    public static String format(Instant instant);
    /** Instant em ZONE com offset (ex.: 2030-12-05T21:00-03:00), para a API da F04. */
    public static OffsetDateTime toOffsetDateTime(Instant instant);
}

@Configuration
public class ClockConfig {
    /** Clock.system(DateTimes.ZONE). Nos testes, AdjustableClock (@Primary) vence. */
    @Bean public Clock clock();
}

/** Formatadores para as views: ${@fmt.money(event.priceCents)}, ${@fmt.dateTime(event.startsAt)}. */
@Component("fmt")
public class ViewFormatters {
    public String money(long cents);          // Money.format
    public String dateTime(Instant instant);  // DateTimes.format
}
```

- Formatação de dinheiro: o nome exato é `Money.format(long cents)`, **estático**, que devolve `"R$ 1.234,56"`. Nas views, o mesmo resultado sai de `${@fmt.money(cents)}`.
- Os métodos de `Ids` são **estáticos**, sem bean. Quem precisa trocar o gerador num teste cria um adaptador no próprio pacote, como o `sales.TicketCodeSource` da F03, que só repassa a chamada a `Ids.newTicketCode()`.
- O nome de bean `fmt` é reservado.
- Todo código que precisa de "agora" injeta `Clock` (nunca `Instant.now()`), para os testes controlarem o tempo.

## 4. Consumes (o que esta feature usa das outras)

Nenhum item. A F01 é a primeira feature (PRD 8.2: "Consome: nada").

## 5. Decisões técnicas

| Decisão | Alternativas consideradas | Motivo |
| ------- | ------------------------- | ------ |
| Java 21, Spring Boot 4.2.1 (`spring-boot-starter-parent`), Maven com wrapper. Starters: `webmvc`, `thymeleaf`, `security`, `data-jpa`, `validation`, `actuator`, `flyway` + `flyway-database-postgresql` + `postgresql`. Testes: `starter-test`, `webmvc-test`, `security-test`, `data-jpa-test` | Gradle; Quarkus | Stack fixada no AGENTS. Ecossistema Spring com versões gerenciadas pelo Boot; sem versão avulsa no `pom.xml` |
| Sem `thymeleaf-extras-springsecurity`; navegação por `currentUser` no model | Usar o dialeto `sec:` | Não há versão do extras para o Spring Security 7. Um atributo no model resolve a navegação, e o `th:action` já insere o `_csrf` pelo `RequestDataValueProcessor` do Spring Security |
| Tudo em container: build, app e testes (`eclipse-temurin:21-jdk` para build e gates, `21-jre` para a app, usuário não root) | Exigir JDK no host | Quem avalia só tem Docker, Git, bash e curl (RA-01) |
| Projeto Compose com o nome da pasta (sem `name:`) | Nome fixo | Clones e worktrees no mesmo Docker ficam isolados (containers, rede, volumes). Na W4, três worktrees rodam gates ao mesmo tempo |
| `db` sem porta publicada; SQL por `docker compose exec -T db psql` | Publicar a 5432 | Sem conflito de porta entre clones e com Postgres local; os contratos só precisam do `exec` |
| Healthcheck da app em bash com `/dev/tcp`, conferindo `"status":"UP"` | `curl` ou `wget` na imagem | A imagem JRE não garante `curl`; bash existe na base Ubuntu do Temurin, e não é preciso instalar pacote |
| Migrations e seed na subida da app; `up.sh` usa `--wait` | Passo separado no `up.sh` | CA-F01-01 pede "sem nenhum outro passo". A seed idempotente torna a nova subida segura (CA-F01-03) |
| `down.sh` mantém os volumes | `down -v` | CA-F01-02 pede encerrar o que roda (containers e portas). Manter os dados prova que a seed roda de novo sobre dados existentes (CA-F01-03). Quem quiser apagar usa `docker compose down -v` |
| Gates com o banco `db-test` do compose, em tmpfs | Testcontainers; H2 | Testcontainers exigiria acesso ao Docker de dentro do container de gates; banco em memória é proibido (AGENTS, regra 11). Tmpfs é rápido e começa vazio |
| Stage `gates` copia o código | Bind mount do projeto | Reprodutível (testa o que o avaliador clonou), sem `target/` de root no host e sem a lentidão de bind mount no Docker Desktop |
| Surefire só com `**/*Test.java`, sem Failsafe | Padrão do Surefire; `*IT` com Failsafe | O padrão também pegaria `Test*.java` (`TestUsers`, `TestSupportConfiguration`). Um comando só (`verify`) e uma convenção só (AGENTS) |
| Teste-sentinela com `-Dcatraca.gates.falhar=true`, repassado ao Surefire por `systemPropertyVariables` | Confiar no código de saída sem prova | O contrato prova que uma falha chega ao código de saída do `gates.sh`. O repasse explícito não depende de o Surefire propagar `-D` sozinho |
| Esquema completo em `V1__schema.sql` | Migrations por feature | PRD 7: as features seguintes, inclusive as paralelas, não disputam migrations. A faixa da F01 é `V1`–`V199` |
| `spring.flyway.out-of-order=true` | Ordem estrita | Na W4, PRs com `V4xx`, `V5xx` e `V6xx` podem entrar fora de ordem num banco de desenvolvimento já migrado. As faixas são disjuntas, então a ordem não importa |
| Enums como texto com `CHECK` | Tipos enum do PostgreSQL | Legível no `psql` dos contratos. O `@Enumerated(STRING)` do Hibernate mapeia para `varchar` e passa no `validate` |
| Triggers de guarda (`BEFORE UPDATE`) em `events` e `tickets` | Só checagem na aplicação | As invariantes do PRD 7 (status sai de `PENDING` uma vez, preço imutável, cancelamento irreversível, check-in único) ficam protegidas mesmo contra bug de uma feature paralela. Erro com SQLSTATE `23514` (`check_violation`) e nome de constraint, que o Spring traduz em `DataIntegrityViolationException` |
| Triggers só em UPDATE | Guardar também INSERT | Contratos e fixtures inserem ingressos de teste em qualquer status via `psql` (contrato da F02). A coerência de cada linha inserida fica com as `CHECK` |
| Entidades sem associações, com `@DynamicUpdate` | `@ManyToOne`; UPDATE de todas as colunas | Features em pacotes separados, sem carga preguiçosa com `open-in-view=false`. Gravar só as colunas alteradas evita que uma entidade carregada antes (ex.: sem o `checked_in_at` novo) sobrescreva o que outra transação gravou e esbarre nos triggers |
| `findByIdForUpdate` com `@Lock(PESSIMISTIC_WRITE)` e `Propagation.MANDATORY` | Sem exigência de transação | O lock só vale dentro da transação de quem decide. Fora dela, a transação readOnly padrão do Spring Data recusaria o `FOR UPDATE` no PostgreSQL. Falhar cedo é melhor |
| Uma cadeia web com `securityMatcher` negado para `/api/partner/**` | Duas cadeias com `@Order`; cadeia web que casa tudo | A F04 cria a cadeia dela sem mexer na da F01 e sem disputar ordem |
| Regras de rota da F03 (`/`, `/eventos/**`, compra, Meus ingressos) já na cadeia da F01 | Cada feature editar a cadeia | Uma dona só do `SecurityFilterChain`. A F03 não edita arquivo da F01 para isso |
| `CurrentUser` como principal (`UserDetails`) + `@ControllerAdvice` para as views | Argument resolver próprio; buscar o usuário a cada requisição | Um mecanismo só: `@AuthenticationPrincipal` funciona nativamente e o advice entrega o mesmo objeto às views |
| CSRF ligado, com token em `GET /csrf` (texto puro) para scripts | Desligar CSRF; raspar o token do HTML | Segurança padrão. Os scripts ficam estáveis a mudanças de HTML e o token mascarado (Xor) é aceito no POST |
| Rota desconhecida exige login (regra 8) | `permitAll` no resto | Seguro por padrão: uma rota nova esquecida não fica pública |
| Logout só por POST (botão "Sair") | `GET /sair` | Padrão do Spring Security com CSRF; evita logout forçado por link |
| Cadastro validado em código próprio (`identity.RegistrationForm`) e não por anotações no formulário | Bean Validation no formulário | As mensagens são exatas, uma por campo, na ordem da seção 8, e há o limite de 72 bytes do BCrypt. Mesma abordagem da F02. O `@Email` entra só dentro de `Emails.isValid` |
| Rejeição do cadastro = `422` com o formulário de volta | `200` com erros; redirect | Verificável por curl e igual à F02 |
| `Money` formatado à mão | `NumberFormat` pt-BR | O pt-BR do Java usa espaço não separável depois de `R$`, o que quebraria buscas por `R$ 350,00` |
| `Ids` estático com `SecureRandom` | Bean injetável | Nada a configurar. Colisão de id (36⁸) é desprezível; a do código (32⁸) é tratada pela F03 |
| Pacote `testsupport` registrado por `@Import` de uma `@TestConfiguration` | `@Component` com varredura | Os beans de teste não vazam para todo contexto e há um contexto em cache para todos os testes de integração |
| `AdjustableClock` congelado em `2026-12-30T12:00:00-03:00` por padrão | Relógio do sistema | Testes determinísticos. É o instante que as specs da F02 e da F03 supõem |
| Páginas de erro por `/error` com os templates `templates/error/403.html`, `error/404.html` e `error.html`, servidos por `identity.web.ErrorPageController` (estende `AbstractErrorController` e substitui o `BasicErrorController`): responde HTML, e JSON só quando o cliente pede `application/json` explicitamente | `BasicErrorController` padrão; `@ControllerAdvice` próprio para 403/404 | O `403` do Spring Security (`sendError`) e o `404` do MVC já passam por `/error`. O controller padrão devolve JSON para o `Accept: */*` do curl, e os contratos procuram `Acesso negado` e `Página não encontrada` no HTML |
| `management.endpoint.health.probes.enabled=false` | Probes ligadas (padrão do Boot 4) | Com as probes, o health responde `{"groups":[…],"status":"UP"}`; o healthcheck e os contratos esperam exatamente `{"status":"UP"}` |
| `mem_limit: 1g` e `-XX:MaxRAMPercentage=75.0` | JVM sem limite | A JVM respeita o limite do container; a heap fica abaixo de 768 MB |
| Testes da F01 não afirmam status de rotas entregues por outras features (só as negações da cadeia e `GET /` → `200`) | Testar o placeholder e os `404` de hoje | Os testes da F01 continuam verdes depois da F02 e da F03, sem que elas editem testes da F01 |

### 5.1 Decisões de produto

1. **Redirecionamentos:**
   - depois de entrar: volta à página protegida que levou ao login, se houver; senão, organizador → `/organizador` e participante → `/`;
   - depois de sair: `/entrar?saiu`, com `Você saiu da sua conta`;
   - depois do cadastro: sem login automático; vai para `/entrar?cadastrado`, com `Conta criada. Entre com seu e-mail e senha`;
   - usuário logado que abre `/entrar` ou `/cadastro` (GET ou POST do cadastro) → `302` para `/`.
2. **E-mail:** normalizado (trim + minúsculas) no cadastro e no login. E-mail que já existe com outra combinação de maiúsculas e minúsculas é rejeitado como já cadastrado. O e-mail aceito no cadastro também passa no `@Email` do Bean Validation, para a conta nunca ser recusada na compra da F03.
3. **Cadastro:**
   - nome obrigatório, até 100 caracteres depois do trim (contados como caracteres Unicode, não como unidades UTF-16);
   - e-mail no formato `algo@dominio.tld`, até 254 caracteres;
   - senha de 6 a 72 caracteres, sem regra de complexidade e sem trim. Além disso, no máximo 72 bytes em UTF-8 (limite do BCrypt), com a mesma mensagem: uma senha de 40 caracteres acentuados pode passar de 72 bytes;
   - erro de validação → `422` com o formulário, os valores de nome e e-mail como foram digitados (nunca a senha) e uma mensagem por campo.
4. **Textos exatos:** seção 8.
5. **Organizador** não compra nem vê Meus ingressos: `403` em `POST /eventos/*/comprar` e em `/meus-ingressos`, e sem o link na navegação.
6. **Falha de login** não distingue e-mail inexistente de senha errada (`E-mail ou senha inválidos`). Senha com mais de 72 bytes no login é uma falha comum (`/entrar?erro`), nunca `500`.
7. **Rotas desconhecidas:** o visitante vai para o login; o usuário logado vê `404` ("Página não encontrada").
8. **Navegação por papel:** a da tabela da F01.P5. Não há nome do usuário na navegação; a saudação fica na página `/organizador`.
9. **Visitante que tenta comprar** (POST com token válido) vai para o login. Depois do login segue o destino padrão, porque o POST não é guardado (alinhado com a decisão D3 da F03).

## 6. Modelo de dados

### 6.1 Tabelas (`src/main/resources/db/migration/V1__schema.sql`)

```sql
create table users (
  id            bigint generated by default as identity primary key,
  name          varchar(100) not null,
  email         varchar(254) not null,
  password_hash varchar(100) not null,
  role          varchar(20)  not null check (role in ('PARTICIPANT', 'ORGANIZER')),
  constraint users_email_key unique (email)
);

create table events (
  id           varchar(12)  primary key,
  organizer_id bigint       not null references users (id),
  name         varchar(120) not null,
  starts_at    timestamptz  not null,
  venue        varchar(120) not null,
  capacity     integer      not null check (capacity >= 1),
  price_cents  bigint       not null check (price_cents > 0),
  status       varchar(20)  not null default 'DRAFT'
               check (status in ('DRAFT', 'PUBLISHED', 'CANCELLED')),
  published_at timestamptz,
  cancelled_at timestamptz,
  constraint events_published_at_check check ((status = 'DRAFT') = (published_at is null)),
  constraint events_cancelled_at_check check ((status = 'CANCELLED') = (cancelled_at is not null))
);
create index events_organizer_idx on events (organizer_id);

create table tickets (
  id             varchar(12)  primary key,
  event_id       varchar(12)  not null references events (id),
  code           varchar(8)   not null,
  status         varchar(20)  not null
                 check (status in ('PENDING', 'CONFIRMED', 'DECLINED', 'CANCELLED', 'REFUNDED')),
  price_cents    bigint       not null check (price_cents > 0),
  channel        varchar(20)  not null check (channel in ('STOREFRONT', 'PARTNER_API')),
  participant_id bigint       references users (id),
  buyer_email    varchar(254) not null,
  card_last4     varchar(4)   not null check (card_last4 ~ '^[0-9]{4}$'),
  checked_in_at  timestamptz,
  created_at     timestamptz  not null default now(),
  constraint tickets_code_key unique (code),
  constraint tickets_code_format check (code ~ '^[A-Z0-9]{8}$'),
  constraint tickets_channel_participant_check check ((channel = 'STOREFRONT') = (participant_id is not null)),
  constraint tickets_checked_in_status_check check (checked_in_at is null or status in ('CONFIRMED', 'REFUNDED'))
);
create index tickets_event_status_idx on tickets (event_id, status);
create index tickets_participant_idx on tickets (participant_id);

create table payment_jobs (
  id           bigint generated by default as identity primary key,
  ticket_id    varchar(12) not null references tickets (id),
  outcome      varchar(10) not null check (outcome in ('APPROVE', 'DECLINE')),
  due_at       timestamptz not null,
  processed_at timestamptz,
  constraint payment_jobs_ticket_key unique (ticket_id)
);
create index payment_jobs_pending_due_idx on payment_jobs (due_at) where processed_at is null;
```

Notas:

- `events.name` e `events.venue` aceitam 120 caracteres (limite da F02). `users.name`, 100 (limite do cadastro).
- `tickets.code` aceita qualquer `[A-Z0-9]{8}` no banco, para inserts de teste. O gerador da aplicação usa só o alfabeto de `Ids`.
- `payment_jobs.ticket_id` é único: cada compra agenda um pagamento só.
- Um evento só tem `published_at` fora de `DRAFT` e só tem `cancelled_at` em `CANCELLED`. Simular o cancelamento por SQL exige `cancelled_at`: `update events set status = 'CANCELLED', cancelled_at = now() where id = '…'` (em evento `PUBLISHED`).

**INSERT de teste via `psql`** (permitido em qualquer status; respeita as `CHECK`):

```sql
insert into tickets (id, event_id, code, status, price_cents, channel, participant_id,
                     buyer_email, card_last4, checked_in_at, created_at)
values ('tkt_abcd1234', 'evt_xxxxxxxx', 'K7Q2M9XA', 'CONFIRMED', 10000, 'PARTNER_API', null,
        'contrato@example.com', '0001', null, now());
```

### 6.2 Triggers de guarda

Funções `events_guard()` e `tickets_guard()` em PL/pgSQL, ligadas como `BEFORE UPDATE ... FOR EACH ROW`. **Não** há trigger de INSERT nem de DELETE. O `TRUNCATE` (usado pelo `DatabaseCleaner`) não dispara trigger de linha. Toda recusa é `RAISE EXCEPTION ... USING ERRCODE = 'check_violation', CONSTRAINT = '<nome>'`, com mensagem em ASCII.

**Eventos** (`events_guard`), nesta ordem:

1. Se `OLD.status = 'CANCELLED'`: recusa **qualquer** UPDATE, mesmo um que não mude nada. Constraint `events_cancelled_frozen`, mensagem `events_cancelled_frozen: <id>`.
2. Se `NEW.status <> OLD.status` e o par não está na tabela abaixo: recusa. Constraint `events_status_transition`, mensagem `events_status_transition: <OLD> -> <NEW>`.
3. Nos outros casos, aceita. Isso inclui editar nome, data, local, lotação e preço de evento `DRAFT` ou `PUBLISHED`, e o UPDATE que não muda nada num `PUBLISHED` (publicação repetida).

| De \ Para   | `DRAFT` | `PUBLISHED` | `CANCELLED` |
| ----------- | ------- | ----------- | ----------- |
| `DRAFT`     | aceita (edição) | aceita | **recusa** (rascunho não é cancelável) |
| `PUBLISHED` | **recusa** | aceita (edição, publicação repetida) | aceita |
| `CANCELLED` | **recusa** | **recusa** | **recusa** (qualquer UPDATE) |

**Ingressos** (`tickets_guard`), nesta ordem:

1. `NEW.price_cents <> OLD.price_cents`: recusa. Constraint `tickets_price_immutable`, mensagem `tickets_price_immutable: <OLD> -> <NEW>`.
2. Se `NEW.status <> OLD.status` e o par não está na tabela abaixo: recusa. Constraint `tickets_status_transition`, mensagem `tickets_status_transition: <OLD> -> <NEW>`.
3. `OLD.checked_in_at` preenchido e `NEW.checked_in_at` diferente (inclusive nulo): recusa. Constraint `tickets_checkin_once`, mensagem `tickets_checkin_once: <id>`.
4. `OLD.checked_in_at` nulo, `NEW.checked_in_at` preenchido e não (`OLD.status = 'CONFIRMED'` e `NEW.status = 'CONFIRMED'`): recusa. Constraint `tickets_checkin_requires_confirmed`, mensagem `tickets_checkin_requires_confirmed: <OLD.status>`.
5. Nos outros casos, aceita. Isso inclui o UPDATE que mantém o status e o estorno (`CONFIRMED → REFUNDED`) de ingresso que já passou pelo check-in, que mantém o `checked_in_at`.

**Garantia para a F06 e a F07:** `CONFIRMED → REFUNDED` num ingresso com `checked_in_at` preenchido é **aceito** e mantém o valor de `checked_in_at` (o cancelamento estorna ingressos que já entraram). Só há duas recusas ligadas ao check-in: **alterar** um `checked_in_at` já preenchido (inclusive para nulo), e preenchê-lo com status diferente de `CONFIRMED`. A `CHECK` `tickets_checked_in_status_check` aceita `checked_in_at` em `CONFIRMED` e em `REFUNDED`.

| De \ Para   | `PENDING` | `CONFIRMED` | `DECLINED` | `CANCELLED` | `REFUNDED` |
| ----------- | --------- | ----------- | ---------- | ----------- | ---------- |
| `PENDING`   | aceita | aceita | aceita | aceita | recusa |
| `CONFIRMED` | recusa | aceita | recusa | recusa | aceita |
| `DECLINED`  | recusa | recusa | aceita | recusa | recusa |
| `CANCELLED` | recusa | recusa | recusa | aceita | recusa |
| `REFUNDED`  | recusa | recusa | recusa | recusa | aceita |

("aceita" na diagonal = UPDATE que mantém o status.)

`payment_jobs` e `users` não têm trigger.

### 6.3 Mapeamento JPA

| Tabela | Entidade | Observações |
| ------ | -------- | ----------- |
| `users` | `User` | `id` com `@GeneratedValue(strategy = IDENTITY)`; `role` com `@Enumerated(STRING)` |
| `events` | `Event` | `id` atribuído por `Ids.newEventId()` em `draft`; `organizerId` como `Long` |
| `tickets` | `Ticket` | `id` atribuído por `Ids.newTicketId()` em `pending`; `eventId` `String`, `participantId` `Long` |
| `payment_jobs` | `PaymentJob` | `id` com `IDENTITY`; `ticketId` `String` |

`ddl-auto=validate` confere o mapeamento na subida. Colunas `timestamptz` ↔ `Instant`.

## 7. Rotas e telas

| Método | Rota | Quem acessa | Comportamento |
| ------ | ---- | ----------- | ------------- |
| GET | `/actuator/health` | todos | `200` `{"status":"UP"}` (com o banco no ar) |
| GET | `/csrf` | todos | `200` `text/plain` com o token CSRF da sessão (cria a sessão se preciso) |
| GET | `/entrar` | visitante | `200`, formulário de login; mensagens por `?erro`, `?saiu` e `?cadastrado`. Logado → `302` para `/` |
| POST | `/entrar` | todos | Spring Security: sucesso → `302` (página guardada, ou `/organizador` / `/`); falha → `302` para `/entrar?erro`. Sem token CSRF → `403` |
| POST | `/sair` | logado | `302` para `/entrar?saiu`. Sem token CSRF → `403` e a sessão continua |
| GET | `/cadastro` | visitante | `200`, formulário vazio. Logado → `302` para `/` |
| POST | `/cadastro` | visitante | Válido: cria `PARTICIPANT`, `302` para `/entrar?cadastrado`. Inválido: `422` com o formulário. Logado → `302` para `/`. Sem token CSRF → `403` |
| GET | `/organizador` | `ORGANIZER` | `200`, área do organizador. Visitante → `302` para `/entrar`; participante → `403` |
| GET | `/` | todos | Placeholder da F01 (`200`), substituído pela vitrine da F03 |
| qualquer | rota sem handler | logado | `404` "Página não encontrada" (visitante vai antes para o login, pela regra 8) |

Templates da F01 (`src/main/resources/templates/`): `layout.html`, `inicio-provisorio.html`, `identity/entrar.html`, `identity/cadastro.html`, `identity/organizador.html`, `error/403.html`, `error/404.html`, `error.html`. Todos usam o layout.

**Login** (`identity/entrar.html`):

```html
<h1>Entrar</h1>
<p id="mensagem">Conta criada. Entre com seu e-mail e senha</p>    <!-- só com ?cadastrado -->
<p id="mensagem">Você saiu da sua conta</p>                         <!-- só com ?saiu -->
<p id="erro-login" class="erro">E-mail ou senha inválidos</p>       <!-- só com ?erro -->
<form id="form-entrar" method="post" action="/entrar">              <!-- th:action: inclui _csrf -->
  <label>E-mail <input type="email" name="email" required></label>
  <label>Senha <input type="password" name="password" required></label>
  <button type="submit">Entrar</button>
</form>
<a href="/cadastro">Criar conta</a>
```

**Cadastro** (`identity/cadastro.html`):

```html
<h1>Criar conta</h1>
<form id="form-cadastro" method="post" action="/cadastro">           <!-- th:action: inclui _csrf -->
  <label>Nome <input type="text" name="name" value="…"></label>
  <p class="erro" id="erro-name">…</p>                               <!-- só com erro no campo -->
  <label>E-mail <input type="email" name="email" value="…"></label>
  <p class="erro" id="erro-email">…</p>
  <label>Senha <input type="password" name="password"></label>     <!-- nunca recebe value -->
  <p class="erro" id="erro-password">…</p>
  <button type="submit">Criar conta</button>
</form>
<a href="/entrar">Já tenho conta</a>
```

Os inputs não têm `maxlength` nem `pattern`: a validação é do servidor, para o contrato provar as regras por curl.

**Página 403** (`error/403.html`): `<h1>Acesso negado</h1>` e `<p>Você não tem permissão para acessar esta página</p>`. **Página 404** (`error/404.html`): `<h1>Página não encontrada</h1>` e link para `/`. **Erro genérico** (`error.html`): `<h1>Algo deu errado</h1>`, sem stack trace nem mensagem da exceção.

## 8. Erros, validações e mensagens exatas

**Cadastro.** Normalização: `name` com trim; `email` com `Emails.normalize`; `password` como veio. Todas as violações aparecem de uma vez, no máximo uma por campo: a da primeira regra que falhar, na ordem da tabela.

| Campo | Regra (em ordem) | Mensagem exata |
| ----- | ---------------- | -------------- |
| `name` | vazio depois do trim | `Informe o nome` |
| `name` | mais de 100 caracteres depois do trim | `O nome deve ter até 100 caracteres` |
| `email` | vazio depois de normalizar | `Informe o e-mail` |
| `email` | `Emails.isValid` falso (formato ou mais de 254 caracteres) | `E-mail inválido` |
| `email` | já existe conta com o e-mail normalizado (checado só se o formato for válido) | `E-mail já cadastrado` |
| `password` | menos de 6 ou mais de 72 caracteres, ou mais de 72 bytes em UTF-8 | `A senha deve ter entre 6 e 72 caracteres` |

Se duas requisições cadastram o mesmo e-mail ao mesmo tempo, a segunda esbarra no índice único `users_email_key`. O `RegistrationService` traduz a `DataIntegrityViolationException` na mesma resposta `422` com `E-mail já cadastrado`.

**Demais textos:**

| Situação | Status | Texto exato |
| -------- | ------ | ----------- |
| Login com e-mail ou senha errados | `302` → `/entrar?erro` (`200`) | `E-mail ou senha inválidos` |
| Depois de sair | `302` → `/entrar?saiu` (`200`) | `Você saiu da sua conta` |
| Depois do cadastro | `302` → `/entrar?cadastrado` (`200`) | `Conta criada. Entre com seu e-mail e senha` |
| Logado sem o papel; POST sem CSRF ou com token inválido | `403` | `Acesso negado` / `Você não tem permissão para acessar esta página` |
| Rota sem handler (logado) | `404` | `Página não encontrada` |
| Exceção não tratada | `500` | `Algo deu errado` |
| Área do organizador | `200` | `Área do organizador`, `Olá, <nome>`, link `Meus eventos` |

O Thymeleaf (`th:text`) escapa só `& < > " '`, então acentos saem em UTF-8 e as mensagens são encontradas por `grep -F`. As mensagens não têm aspas nem apóstrofos.

**Banco:** violação de `CHECK`, de unicidade ou de trigger chega à aplicação como `DataIntegrityViolationException` (SQLSTATE `23514` ou `23505`). Uma violação que escape da validação da feature vira `500` ("Algo deu errado"). Isso é defeito da feature que deixou passar, nunca regra de negócio.

## 9. Concorrência e consistência

- **Lock do evento** (`findByIdForUpdate`): `SELECT … FOR UPDATE` na linha de `events`, dentro de uma transação de escrita (o método é `MANDATORY`). O lock é solto no commit ou no rollback. É a primeira carga do evento na transação (cache de primeiro nível do Hibernate). Pelo PRD 1.1, compra, edição, publicação e cancelamento travam o evento antes de decidir. Para outras operações que mudam ingressos de um evento (por exemplo, o check-in da F05), travar o evento antes é a forma recomendada de serializar com o cancelamento.
- **Triggers são a segunda barreira, não o mecanismo.** Uma transição recusada é um erro com rollback, não um "sem efeito". Atualizações que podem perder corrida usam UPDATE condicional, como o worker da F03 (`… where status = 'PENDING'`). No `READ COMMITTED` do PostgreSQL, um UPDATE que esperou o lock da linha reavalia o `WHERE` sobre a versão nova e afeta 0 linhas, sem disparar o trigger.
- **`@DynamicUpdate`:** só as colunas alteradas vão no UPDATE. Uma entidade carregada antes de outra transação gravar o `checked_in_at` não o sobrescreve com nulo ao mudar o status.
- **Seed:** `INSERT … ON CONFLICT (email) DO NOTHING` é idempotente mesmo com duas subidas simultâneas sobre o mesmo banco.
- **Cadastro simultâneo do mesmo e-mail:** o índice único decide; a segunda requisição recebe `422` com `E-mail já cadastrado` (seção 8).
- **Código do ingresso:** `tickets_code_key` é a última barreira de unicidade. A checagem prévia e a nova tentativa ficam com a F03.
- **Sessão:** em memória no Tomcat da app (uma instância). Derrubar e subir encerra as sessões; os scripts de contrato sempre recriam o cookie jar com `login.sh`.

## 10. Estratégia de testes

Infraestrutura: os testes de integração estendem `IntegrationTestBase` (PostgreSQL real do `db-test`, Spring Security ativo, `DatabaseCleaner` e `AdjustableClock` reiniciados antes de cada teste). Os testes unitários não sobem contexto. Todas as classes terminam em `Test`. Os testes não afirmam o status de rotas que outras features vão entregar.

| Classe (`br.com.catraca…`) | Tipo | O que prova |
| -------------------------- | ---- | ----------- |
| `GatesSentinelTest` | unitário | Passa por padrão; falha com `-Dcatraca.gates.falhar=true` |
| `HealthIntegrationTest` | integração | `GET /actuator/health` anônimo → `200` `{"status":"UP"}`; a subida aplica o `V1` e passa no `ddl-auto=validate` |
| `shared.MoneyTest` | unitário | `0`, `1`, `99`, `100`, `35000`, `123456`, `123456789`; espaço comum (nenhum U+00A0); negativo → exceção; `parse` inverte `format`; `parse` recusa outros formatos |
| `shared.IdsTest` | unitário | 10 000 ids casam `^evt_[a-z0-9]{8}$` e `^tkt_[a-z0-9]{8}$`; 10 000 códigos casam `^[A-HJ-NP-Z2-9]{8}$`; amostra sem repetição |
| `shared.EmailsTest` | unitário | Normalização (espaços, maiúsculas, `null`); válidos (`a@b.co`, `ana.silva+x@exemplo.com.br`); inválidos (`sem-arroba`, `a@semtld`, `a@b.`, com espaço, 255 caracteres); todo válido também passa no `@Email` |
| `shared.DateTimesTest` | unitário | `2030-12-06T00:00:00Z` → `05/12/2030 21:00` e `2030-12-05T21:00-03:00` |
| `domain.DomainTransitionsTest` | unitário | Métodos de `Event` e `Ticket`: cada transição permitida e cada recusada (`IllegalStateException`); `Ticket.pending` exige participante só em `STOREFRONT`; `Event.draft` gera id `evt_` |
| `domain.SchemaIntegrationTest` | integração | Tabelas, colunas e tipos; cada `CHECK` recusa um INSERT inválido (lotação 0, preço 0, status desconhecido, código minúsculo ou de 7 caracteres, canal × participante, `card_last4`, `published_at`/`cancelled_at` incoerentes); código duplicado → `23505`; índices `tickets_event_status_idx` e `payment_jobs_pending_due_idx` (este com `WHERE processed_at IS NULL`); INSERT de ingresso em cada um dos 5 status é aceito |
| `domain.EventGuardIntegrationTest` | integração | Os 9 pares da tabela de eventos (parametrizado, via `JdbcTemplate`); edição de cada campo em `DRAFT` e em `PUBLISHED` aceita; UPDATE sem mudança em `PUBLISHED` aceito; evento `CANCELLED` recusa UPDATE de cada coluna; SQLSTATE `23514` e nome da constraint; pela JPA, a recusa vira `DataIntegrityViolationException` |
| `domain.TicketGuardIntegrationTest` | integração | Os 25 pares da tabela de ingressos; `price_cents` imutável; check-in só em `CONFIRMED`, uma vez; `CONFIRMED → REFUNDED` com `checked_in_at` preenchido aceito e `checked_in_at` mantido (garantia da F06 e da F07); alterar um `checked_in_at` preenchido, inclusive para nulo, recusado; pela JPA, mesma tradução de exceção |
| `domain.DomainMappingIntegrationTest` | integração | Salva e relê cada entidade com todos os campos; enums gravados como texto; `Instant` ida e volta sem perda; `@DynamicUpdate` (o UPDATE de status não toca `checked_in_at`) |
| `domain.EventLockConcurrencyTest` | concorrência | Com uma transação segurando `findByIdForUpdate`, a segunda fica bloqueada (espera vista em `pg_stat_activity`, sem sleep fixo) e segue depois do commit; sem transação → `IllegalTransactionStateException` |
| `identity.CurrentUserTest` | unitário | `of(User)`; authorities `ROLE_<papel>`; `getUsername()` = e-mail; `eraseCredentials()` apaga o hash; igualdade por id |
| `identity.RegistrationFormTest` | unitário | Cada mensagem da seção 8; uma por campo e a ordem; trim do nome e não da senha; limites 100/101 do nome, 6/72/73 da senha, 254/255 do e-mail; senha de 72 caracteres com mais de 72 bytes recusada |
| `identity.SeedRunnerIntegrationTest` | integração | Banco vazio → 3 contas criadas com os papéis certos e senha `catraca123` (conferida no `PasswordEncoder`); segunda execução → `0` criadas e `3` existentes, sem erro; conta existente não é alterada; linha de log exata (saída capturada) |
| `identity.web.LoginLogoutIntegrationTest` | integração web | Organizador → `/organizador`; participante → `/`; volta à página guardada, sem `?continue`; falha → `/entrar?erro` e a mensagem; e-mail com maiúsculas e espaços entra; senha de mais de 72 bytes → falha comum (não `500`); id de sessão muda no login; nenhum `Location` com `;jsessionid`; logout → `/entrar?saiu`, mensagem, e depois `/organizador` → `302 /entrar`; logout sem CSRF → `403` e a sessão continua; logado em `GET /entrar` → `302 /` |
| `identity.web.RegistrationIntegrationTest` | integração web | Sucesso → `302 /entrar?cadastrado`, `PARTICIPANT`, hash BCrypt, sem login automático; cada mensagem com `422`, valores de nome e e-mail preservados e sem a senha; duplicado exato, com maiúsculas/espaços e com e-mail da seed; logado em `GET` e `POST /cadastro` → `302 /`; POST sem CSRF → `403` |
| `identity.web.AccessControlIntegrationTest` | integração web | Visitante → `302 /entrar` em `/organizador`, `/organizador/eventos`, `/organizador/x/y`, `/meus-ingressos` e `POST /eventos/evt_x/comprar` (com CSRF); participante → `403` em `/organizador/**` (GET e POST); organizador → `403` em `/meus-ingressos` e `POST /eventos/evt_x/comprar`; `GET /` → `200` e `GET /eventos/evt_inexistente` → sem redirect para o login, para qualquer papel; `GET /api/partner/events` sem redirect para `/entrar` e `POST /api/partner/x` sem `403` de CSRF (hoje `404`; com a F04, `401`, e o teste continua valendo); `GET /csrf` público |
| `identity.web.CsrfEndpointIntegrationTest` | integração web | `text/plain` não vazio para visitante; o token aceito num POST da mesma sessão; token de outra sessão → `403`; duas chamadas dão valores diferentes e os dois são aceitos |
| `identity.web.LayoutIntegrationTest` | integração web | Página só de teste (`/teste/layout`, controller e template em `src/test`) e `/entrar`: ids e textos da navegação para visitante, participante e organizador; `currentUser` no model; formulário `nav-sair` com `_csrf` |
| `identity.web.OrganizerHomeIntegrationTest` | integração web | Título, `Olá, <nome>` e link `Meus eventos` para `/organizador/eventos` |
| `identity.web.ErrorPagesIntegrationTest` | integração web | `GET /error` com status 403, 404 e 500 (`Accept: text/html`) renderiza os textos exatos com o layout, sem stack trace; um controller só de teste que lança exceção resulta em `500` |
| `testsupport.TestSupportIntegrationTest` | integração | `DatabaseCleaner` esvazia as 4 tabelas; `AdjustableClock` é o `Clock` injetado, reinicia em `2026-12-30T12:00-03:00` e avança; `TestUsers` (contas da seed, contas novas, `as(...)` autentica); `DomainFixtures` chega a cada status de evento e de ingresso pelos triggers, nos dois canais e com preço explícito; `checkIn` em `CONFIRMED` funciona e em outro status lança `IllegalStateException`; `refund` de ingresso com check-in mantém o `checkedInAt`; `BrowserSession` faz login, POST com CSRF e logout |

**Aceitação no host** (`scripts/aceitacao/F01.sh`, seção 3): CA-F01-01, 02, 03, 05 e 09.

Critério → testes:

| Critério  | Gates | Aceitação (host) |
| --------- | ----- | ---------------- |
| CA-F01-01 | `HealthIntegrationTest`, `SeedRunnerIntegrationTest` | `F01.sh` itens 0 e 1 |
| CA-F01-02 | - | `F01.sh` item 4 |
| CA-F01-03 | `SeedRunnerIntegrationTest` (segunda execução) | `F01.sh` item 5 |
| CA-F01-04 | o próprio `gates.sh`; `GatesSentinelTest` | - |
| CA-F01-05 | - | `F01.sh` item 2 |
| CA-F01-06 | `RegistrationFormTest`, `RegistrationIntegrationTest`, `LoginLogoutIntegrationTest` | - |
| CA-F01-07 | `SeedRunnerIntegrationTest` | `F01.sh` itens 1 e 5 |
| CA-F01-08 | `AccessControlIntegrationTest`, `ErrorPagesIntegrationTest` | - |
| CA-F01-09 | - | `F01.sh` item 3 |

Provides sem critério próprio, cobertos para as consumidoras: F01.P2 (`SchemaIntegrationTest`, `EventGuardIntegrationTest`, `TicketGuardIntegrationTest`, `DomainMappingIntegrationTest`, `EventLockConcurrencyTest`, `DomainTransitionsTest`), F01.P3 (`CurrentUserTest`, `CsrfEndpointIntegrationTest`), F01.P5 (`LayoutIntegrationTest`, `OrganizerHomeIntegrationTest`), F01.P6 (`MoneyTest`, `IdsTest`, `EmailsTest`, `DateTimesTest`) e `testsupport` (`TestSupportIntegrationTest`).

## 11. Riscos e pontos de integração

1. **Módulos do Spring Boot 4.** Starters e anotações de teste mudaram de módulo (`spring-boot-starter-webmvc`, `spring-boot-webmvc-test` para `@AutoConfigureMockMvc`, `spring-boot-starter-flyway`). A etapa E1 do plano valida o esqueleto antes de qualquer regra.
2. **`ddl-auto=validate` com `timestamptz` e enums como `varchar`.** O Hibernate 7 mapeia `Instant` para `timestamp with time zone` e `@Enumerated(STRING)` para `varchar`, o que deve casar com o esquema. Se o validador reclamar, o ajuste é na entidade (`@JdbcTypeCode`), sem mudar o SQL. O `HealthIntegrationTest` pega isso na E4.
3. **Limite de 72 bytes do BCrypt.** O Spring Security recusa senhas com mais de 72 bytes. O cadastro valida antes, e o login trata como falha comum. Os dois casos têm teste.
4. **Acentos no log da seed.** A evidência `Seed concluída: … já existentes: …` depende de stdout em UTF-8. A imagem Temurin define `LANG=en_US.UTF-8`, e o `F01.sh` e o contrato conferem a linha.
5. **Nome do projeto Compose.** Dois clones em pastas com o mesmo nome compartilham containers e volumes. Os contratos pedem uma pasta de nome único. Duas stacks no ar ao mesmo tempo precisam de `APP_PORT` diferente.
6. **Triggers e corridas.** Uma feature que muda status carregando a entidade sem lock ou sem UPDATE condicional pode tomar um erro do trigger numa corrida (seção 9). F03 (worker com `WHERE status = 'PENDING'`), F05 (check-in) e F07 (cancelamento sob o lock do evento) seguem a seção 9.
7. **`CHECK` de coerência em INSERT e UPDATE diretos.** Scripts que inserem ou alteram linhas por `psql` respeitam as `CHECK` da seção 6.1: participante só em `STOREFRONT`, `published_at` fora de `DRAFT`, `cancelled_at` só em `CANCELLED`, código `[A-Z0-9]{8}`. Os contratos finais da F02 e da F03 já seguem essas regras.
8. **Placeholder de `GET /`.** A F03 apaga `PlaceholderHomeController.java` e `inicio-provisorio.html` (F01.P5). Nenhum teste da F01 depende deles.
9. **Páginas de erro no MockMvc.** O MockMvc não encaminha para `/error`. Os testes renderizam `/error` diretamente; o fluxo completo (`403` com a página) é verificado pelo contrato com a app no ar.
10. **Dispatch de erro liberado.** A regra 1 libera `ERROR`/`FORWARD` e `/error`. Sem ela, um visitante que recebesse um `404` seria mandado ao login.
11. **Alinhamentos com F02, F03 e F06 (já nas specs delas):**
    - `CONFIRMED → REFUNDED` aceito em ingresso com check-in, mantendo `checked_in_at` (F06 e F07);
    - `DomainFixtures.checkIn(ticketId)`, `refund(ticketId)`, `cancel(eventId)` e a forma completa de `ticket(...)` (F06);
    - `Money.format(long cents)` estático (F06);
    - `CurrentUser` com `id()`, `name()`, `email()` e `role()` (`domain.Role`), e atributo `currentUser` no model;
    - fábrica `Event.draft(...)` e métodos `edit`, `publish`, `cancel`;
    - enum `TicketChannel`;
    - `Ids.newTicketId()` e `Ids.newTicketCode()` estáticos;
    - Postgres `catraca`/`catraca` no serviço `db`;
    - saída do `post.sh` em três partes e `BASE_URL`;
    - interface do agregador de aceitação;
    - triggers que aceitam UPDATE mantendo o status;
    - `AdjustableClock` em `2026-12-30T12:00:00-03:00`;
    - `testsupport` com as assinaturas da seção 3.
12. **Worker agendado da F03 e `DatabaseCleaner`.** O `TRUNCATE` antes de cada teste pode correr com um worker agendado no mesmo contexto. Com o relógio congelado, o worker não acha jobs vencidos de outro teste. Se a F03 precisar, ela desliga o agendamento no próprio teste, sem editar o `testsupport`.

## 12. Questões em aberto

Nenhuma.
