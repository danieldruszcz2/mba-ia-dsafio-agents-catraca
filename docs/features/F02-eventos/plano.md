# Plano F02: Gestão de eventos

## Pré-requisitos

- Features que precisam estar na `main`: F01 (harness, esquema, entidades, `EventRepository.findByIdForUpdate`, segurança web, seed, `layout.html`, `shared.Ids`, `shared.Money`, bean `Clock`).
- Antes da E1, confira os pontos de alinhamento da seção 11 da spec com a spec da F01 já aprovada.
- Branch: `feat/F02-eventos`.
- A F02 não cria migration nem adiciona dependência ao `pom.xml`.

## Etapas

Etapas pequenas, em ordem. Cada uma termina com `./scripts/gates.sh` verde e um commit.

### E1: Consultas, cálculo de vagas e catálogo

- **Fazer:** criar `events.TicketCountQueries` (contagem por evento e status, e versão agrupada por evento) e `events.OrganizerEventQueries` (por organizador ordenado; por status ordenado; por id e status), como `Repository<…>` no pacote da F02. Implementar `SeatService` (`occupiedSeats`, `availableSeats(Event)`, `availableSeats(Collection<Event>)`) e `EventCatalog` (`listOnSale`, `findOnSale`, `findOnSaleForUpdate`, `isOnSale`).
- **Arquivos:** `src/main/java/br/com/catraca/events/{TicketCountQueries,OrganizerEventQueries,SeatService,EventCatalog}.java`.
- **Testes adicionados:** `SeatServiceIntegrationTest`, `EventCatalogIntegrationTest`.
- **Pronto quando:** só `PENDING` e `CONFIRMED` contam como ocupadas; cancelado dá 0 disponíveis; o catálogo deixa rascunho e cancelado de fora e ordena por `startsAt`; `findOnSaleForUpdate` sem transação falha.

### E2: Entrada do formulário e R01

- **Fazer:** `EventForm` (JavaBean, com `of(Event)`), `EventData`, `FieldViolation`, `EventValidationException`, `PriceInput` (texto ↔ centavos), `EventInput` (formulário → `EventData` + violações, R01 contra o `Clock`, limites) e a constante `EventService.ZONE`. Mensagens exatamente como na seção 8 da spec.
- **Arquivos:** `src/main/java/br/com/catraca/events/{EventForm,EventData,FieldViolation,EventValidationException,PriceInput,EventInput}.java`.
- **Testes adicionados:** `PriceInputTest`, `EventInputTest` (unitários, Clock fixo).
- **Pronto quando:** `100`, `100,00` e `100.00` viram 10000; cada mensagem da seção 8 tem caso de teste; "agora" é rejeitado e "agora + 1 min" aceito; `2030-12-05T21:00` vira `2030-12-06T00:00Z`.

### E3: Guarda de propriedade e páginas de erro

- **Fazer:** `OrganizerEvents` (`requireOwned`, `requireOwnedForUpdate`), `OrganizerEventNotFoundException`, `EventCancelledException`, `events.web.EventErrorAdvice` (`404` e `409`) e os templates `events/nao-encontrado.html` e `events/cancelado.html` sobre o `layout.html`.
- **Arquivos:** `src/main/java/br/com/catraca/events/{OrganizerEvents,OrganizerEventNotFoundException,EventCancelledException}.java`, `src/main/java/br/com/catraca/events/web/EventErrorAdvice.java`, `src/main/resources/templates/events/{nao-encontrado,cancelado}.html`.
- **Testes adicionados:** `OrganizerEventsIntegrationTest`; `EventErrorAdviceIntegrationTest` (com um controller só de teste em `src/test`).
- **Pronto quando:** outro organizador e id inexistente dão a mesma exceção; a resposta `404` não contém nenhum dado do evento nem o id; a `409` traz `Evento cancelado não pode ser editado nem publicado.`

### E4: `EventService` com lock (criar, editar, publicar)

- **Fazer:** `EventService.listOwned`, `create` (form e data), `update` (form e data) na ordem lock+dono → cancelado → validação (formatos, R01, R03 contada sob o lock) e `publish` (DRAFT → PUBLISHED com `publishedAt` do Clock; PUBLISHED sem efeito; CANCELLED → exceção).
- **Arquivos:** `src/main/java/br/com/catraca/events/EventService.java`.
- **Testes adicionados:** `EventServiceIntegrationTest`, `CapacityLockConcurrencyTest`.
- **Pronto quando:** R03 rejeita abaixo das ocupadas e aceita igual e acima; o preço muda sem tocar `tickets.price_cents`; update e publish em cancelado não alteram nada; os três cenários de concorrência passam sem sleep fixo (bloqueio verificado em `pg_stat_activity`).

### E5: Lista, novo evento e criação (web)

- **Fazer:** controller `events.web.OrganizerEventController` com `GET /organizador/eventos`, `GET /organizador/eventos/novo` e `POST /organizador/eventos` (`302` em sucesso; `422` re-renderizando o formulário, com `rejectValue` por violação). Templates `events/lista.html` e `events/form.html` com os ids da seção 7 da spec.
- **Arquivos:** `src/main/java/br/com/catraca/events/web/OrganizerEventController.java`, `src/main/resources/templates/events/{lista,form}.html`.
- **Testes adicionados:** `EventPagesIntegrationTest` (parte 1): lista só com os próprios eventos e texto de lista vazia; criação com `302` e `Location`; `422` com cada mensagem e valores preservados; CX-01 (participante `403` nas rotas, visitante para o login, POST sem CSRF `403`).
- **Pronto quando:** os testes passam com Spring Security ativo e o formulário tem o `_csrf` injetado pelo `th:action`.

### E6: Página de gestão, edição, publicação e `ManagementSection`

- **Fazer:** `ManagementSection`, `ManagementContext`, `RenderedSection`, `ManagementSections` (validação na subida e ordenação), `ManagementPage.render` e a view `ManagedEventView`. No controller: `GET /organizador/eventos/{id}`, `GET` e `POST /organizador/eventos/{id}/editar` e `POST /organizador/eventos/{id}/publicar`. Template `events/gestao.html` com resumo, ações por status e o laço de seções.
- **Arquivos:** `src/main/java/br/com/catraca/events/web/{ManagementSection,ManagementContext,RenderedSection,ManagementSections,ManagementPage,ManagedEventView}.java`, `OrganizerEventController.java`, `src/main/resources/templates/events/gestao.html`; em `src/test`, duas seções e um template só de teste.
- **Testes adicionados:** `ManagementSectionsTest`; `ManagementSectionIntegrationTest`; `EventPagesIntegrationTest` (parte 2): ids e valores do resumo, `Editar`/`Publicar` conforme o status, edição pré-preenchida, edição `302`/`422`/R03, publicação, cancelado sem ações e `409` em GET editar/POST editar/POST publicar, organizador B com `404` sem dados em todas as rotas.
- **Pronto quando:** as seções de teste aparecem em ordem dentro de `secao-{key}` e leem flash e atributos; uma key duplicada impede a subida do contexto.

### E7: Execução do contrato e documentação

- **Fazer:** num clone limpo, em Linux, subir com `./scripts/up.sh` e executar todos os itens do `contrato.md`, corrigindo o código até todos baterem (o contrato não muda sem revisão). Acrescentar a área do organizador (`/organizador/eventos`) à tabela "Endereços" do README.
- **Arquivos:** `README.md`.
- **Testes adicionados:** nenhum novo; gates completos.
- **Pronto quando:** todos os itens CT-F02-01 a CT-F02-13 dão o resultado esperado e `./scripts/gates.sh` passa.

## Definição de pronto da feature

- [ ] Todas as etapas concluídas
- [ ] `./scripts/gates.sh` verde
- [ ] Todo item do `contrato.md` executável no ambiente subido por `./scripts/up.sh`
- [ ] `AGENTS.md` e README atualizados, se a feature mudou comandos, rotas ou credenciais
