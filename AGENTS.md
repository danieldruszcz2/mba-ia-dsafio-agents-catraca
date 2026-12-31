# AGENTS.md: Catraca

Porta de entrada de qualquer agente neste repositório: implementador, avaliador ou revisor. Leia este arquivo inteiro antes de começar.

## O projeto

MVP de venda de ingressos para eventos pequenos: vitrine pública, compra com gateway de pagamento simulado, área do organizador (eventos, check-in, painel, cancelamento) e API de parceiros com contrato fixo.

**A fonte da verdade é o [`docs/prd.md`](docs/prd.md):** regras R01–R13, contrato da API, modelo de domínio, features, dependências, waves e critérios de aceite. Trabalhe só com os artefatos deste repositório. Se algo não estiver no PRD, na spec ou no contrato da feature, pergunte em vez de inventar.

## Stack

- Java 21 · Spring Boot 4.2.1 (Web MVC, Thymeleaf, Security, Data JPA, Validation, Actuator, Flyway)
- PostgreSQL 17 · Maven (wrapper `mvnw`) · Docker Compose
- **Tudo roda em container.** Quem avalia só tem Docker, Git e bash (Linux ou macOS), sem JDK.

## Comandos

| Ação            | Comando                       | Observação                                                      |
| --------------- | ----------------------------- | --------------------------------------------------------------- |
| Subir           | `./scripts/up.sh`             | Builda e sobe app + banco, roda migrations e seed, espera ficar saudável |
| Derrubar        | `./scripts/down.sh`           | Encerra tudo que a subida iniciou                               |
| Gates           | `./scripts/gates.sh`          | Testes automatizados em container (unitários, integração com PostgreSQL real, concorrência) |
| Aceitação       | `./scripts/aceitacao.sh`      | Roda do host contra o ambiente no ar (bash + curl): critérios que exigem o produto subido, um script por feature em `scripts/aceitacao/F0X.sh` |
| Logs            | `docker compose logs -f app`  |                                                                 |
| Seed            | automática a cada subida      | Idempotente                                                     |
| Login           | `./scripts/login.sh <email> <senha> <cookiejar>` | Recria o cookie jar com a sessão autenticada; imprime `login ok: <email> -> <Location>` |
| Token CSRF      | `./scripts/csrf.sh <cookiejar>` | Imprime o token CSRF da sessão (`GET /csrf`); funciona com jar de visitante |
| POST com CSRF   | `./scripts/post.sh <cookiejar> <caminho> [campo=valor ...]` | Imprime `HTTP <código>`, `Location: <url>` (vazio sem redirect) e o corpo |
| SQL             | `docker compose exec -T db psql -U catraca -d catraca -c "…"` | Banco do produto (serviço `db`); `-v ON_ERROR_STOP=1 -At` para saída sem cabeçalho |

- Endereço do produto e da API: `http://localhost:8080` (porta via `APP_PORT`).
- Credenciais da seed e chave de parceiro: seção **Credenciais** do [README](README.md).

## Regras do projeto

1. **Fluxo por feature:** spec → plano → implementação → gates verdes → avaliação independente → PR → merge. Features entram na ordem das waves do PRD; uma feature só começa com tudo que ela consome já na `main`.
2. **Quem implementa não avalia.** A avaliação roda em outra sessão ou num subagente novo (`.claude/agents/avaliador.md`), a partir de um clone limpo do commit avaliado, em Linux.
3. **Relatórios de avaliação são imutáveis.** Cada avaliação cria um arquivo novo em `docs/features/<feature>/avaliacoes/`. Nunca edite, renomeie ou apague um relatório commitado. Nada de `--amend`, rebase ou force-push sobre commits de relatório.
4. **Estado do projeto:** `docs/estado.json` é atualizado a cada mudança de status de feature, sempre com o caminho do relatório mais recente.
5. **Contrato fixo da API de parceiros** (PRD, seção 6): campos, status HTTP e códigos de erro não mudam.
6. **Textos exatos da interface** conforme o PRD: mensagens de check-in, `Ingressos esgotados`, rótulos de status e nomes dos indicadores do painel.
7. **O modo padrão usa o gateway simulado.** Nenhuma chave real, nenhum segredo versionado. O atraso só é reduzido em testes, via `GATEWAY_DELAY_SCALE`.
8. **Branches e commits:** `feat/F0X-nome`, commits pequenos e frequentes, merge na `main` por PR com merge commit (sem squash).
9. **Isolamento entre features:** cada feature trabalha no próprio pacote (`br.com.catraca.<pacote>`, ver PRD 8.1). Seções da página de gestão entram pelo ponto de extensão `ManagementSection`; não edite arquivos de outra feature. Consultas novas ficam no pacote da própria feature.
10. **Migrations:** o esquema completo é da F01. Se uma feature precisar de migration nova, use a faixa de versão dela (F02 → `V200`–`V299`, F03 → `V300`–`V399`, e assim por diante).
11. **Testes:** todo critério da feature tem teste automatizado, nos gates (container) ou, quando exige o produto no ar (harness, tempos reais do gateway), num script de aceitação em `scripts/aceitacao/`. Testes de integração usam PostgreSQL real (perfil de gates do compose), nunca banco em memória. A F01 entrega o pacote de apoio `testsupport`, usado pelas demais sem editá-lo.
12. **Scripts:** bash, fim de linha LF, com bit de execução commitado (`git add --chmod=+x`). Devem rodar em Linux e macOS.

## Convenções técnicas

| Tema                | Convenção                                                                                              |
| ------------------- | ------------------------------------------------------------------------------------------------------ |
| IDs                 | Usuário: `Long` (identity). Evento e ingresso: `String` com prefixo (`evt_`, `tkt_` + 8 caracteres), gerados na aplicação por `shared.Ids` |
| Banco               | Tabelas e colunas em snake_case (`users`, `events`, `tickets`, `payment_jobs`); enums gravados como texto; datas em `timestamptz` |
| Lock do evento      | `EventRepository.findByIdForUpdate(id)` retorna `Optional<Event>`; na transação, deve ser a **primeira** carga do evento (cache do Hibernate). Obrigatório em compra, edição, publicação e cancelamento |
| Dinheiro            | Centavos (`int`/`long`) no domínio; `shared.Money` formata `R$ 1.234,56` com **espaço comum** (não o espaço não separável do pt-BR) |
| Fuso                | `America/Sao_Paulo`; `startsAt` sai na API em ISO-8601 com offset                                       |
| Sessão              | Só por cookie (sem `;jsessionid` na URL)                                                               |
| Acesso negado       | Visitante em rota protegida → `302` para `/entrar`; usuário logado sem o papel → `403`                 |
| Testes              | Classes `*Test`, rodadas pelo Surefire no `./mvnw verify`                                              |

## Mapa dos artefatos

| Artefato                | Caminho                                                       |
| ----------------------- | ------------------------------------------------------------- |
| PRD                     | `docs/prd.md`                                                 |
| Estado do projeto       | `docs/estado.json`                                            |
| Pasta de cada feature   | `docs/features/F0X-<nome>/`: `spec.md`, `plano.md`, `contrato.md`, `avaliacoes/` |
| Templates               | `docs/templates/` (spec, plano, contrato, relatório)          |
| Subagente avaliador     | `.claude/agents/avaliador.md`                                 |
| Harness                 | `scripts/`, `compose.yaml`, `Dockerfile`                      |
| Código                  | `src/main/java/br/com/catraca/`                               |
| Testes                  | `src/test/java/br/com/catraca/`                               |

| Feature | Pasta                                |
| ------- | ------------------------------------ |
| F01     | `docs/features/F01-fundacao/`        |
| F02     | `docs/features/F02-eventos/`         |
| F03     | `docs/features/F03-vitrine-compra/`  |
| F04     | `docs/features/F04-api-parceiros/`   |
| F05     | `docs/features/F05-checkin/`         |
| F06     | `docs/features/F06-painel/`          |
| F07     | `docs/features/F07-cancelamento/`    |

## Para quem implementa

1. Leia o PRD, a `spec.md` e o `plano.md` da feature.
2. Siga o plano etapa por etapa, com commits pequenos.
3. Rode `./scripts/gates.sh` e deixe verde.
4. Não escreva relatório de avaliação nem marque a feature como concluída.

## Para quem avalia

1. Clone limpo do commit indicado, em Linux; suba com `./scripts/up.sh`.
2. Execute **cada item** do `contrato.md` da feature, registrando a evidência (saída de comando, resposta HTTP, HTML ou screenshot).
3. Crie um relatório novo a partir de `docs/templates/relatorio.md` e commite só esse arquivo.
4. Não corrija código. Item reprovado volta para quem implementou.
