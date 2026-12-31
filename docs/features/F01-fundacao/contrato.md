# Contrato F01: Fundação e identidade

Acordo entre quem implementa e quem avalia. O avaliador executa **cada item** abaixo; um item só é aprovado com evidência registrada no relatório.

## 1. Pré-requisitos de ambiente

- Clone limpo do commit avaliado, em Linux, com Docker (Compose v2 2.20 ou mais novo), Git, bash e curl. Sem JDK.
- A pasta do clone tem **nome único** (ex.: `catraca-f01-<timestamp>`), porque o nome do projeto Compose vem da pasta. A porta `8080` está livre.
- **Não** suba o ambiente antes: a subida é o item CT-F01-01.
- Todos os comandos rodam em bash, na **raiz do clone**, no mesmo terminal e na ordem deste contrato. Os itens reaproveitam variáveis dos anteriores (`PROJ`, `EMAIL`, cookie jars).
- Contas da seed: ver seção Credenciais do README (todas com a senha `catraca123`).
- Sessão, CSRF e POST usam os scripts da F01:
  - `scripts/login.sh <email> <senha> <cookiejar>` recria o cookie jar com a sessão autenticada;
  - `scripts/csrf.sh <cookiejar>` imprime o token CSRF da sessão (`GET /csrf`);
  - `scripts/post.sh <cookiejar> <caminho> [campo=valor...]` faz o POST com o token e imprime `HTTP <código>`, depois `Location: <url>` (vazio sem redirect), depois o corpo.

  Os scripts usam `BASE_URL` ou, sem ela, `http://localhost:${APP_PORT:-8080}`.
- Banco: serviço `db` do compose, usuário e banco `catraca`.
- Tempo estimado: ~10 min, mais duas execuções dos gates (CT-F01-10) e o script de aceitação (CT-F01-14), que derruba e sobe o ambiente.

```bash
export WEB=http://localhost:8080
export API=http://localhost:8080
export KEY=catraca-parceiro-demo

RUN=$(date +%s)                               # sufixo único desta execução
N=$(printf '%07d' $((RUN % 10000000)))        # 7 dígitos para ids de teste no banco
TMP=$(mktemp -d)
CORPO=$TMP/corpo.html                         # corpo da última resposta de abrir
V=$TMP/visitante.jar; : > "$V"                # visitante: cookie jar que nunca faz login

# GET com cookie jar: abrir <jar> <caminho>. Imprime "<status> <redirect_url>"; corpo em $CORPO.
abrir() { curl -s -o "$CORPO" -w '%{http_code} %{redirect_url}\n' -b "$1" -c "$1" "$WEB$2"; }

# SQL no serviço db do compose (usuário e banco catraca); para no primeiro erro.
sql() { docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At -c "$1"; }

# Tenta um comando SQL: imprime "aceito" ou "rejeitado: <linha ERROR do psql>".
tenta() {
  if sql "$1" > /dev/null 2> "$TMP/sql.err"; then echo "aceito"
  else echo "rejeitado: $(grep -m1 'ERROR' "$TMP/sql.err")"; fi
}

# Ids da navegação presentes no último corpo, em ordem alfabética, numa linha.
nav() { grep -o 'id="nav-[a-z-]*"' "$CORPO" | sort | tr '\n' ' '; echo; }
```

## 2. Itens verificáveis

### CT-F01-01: Subida num clone limpo, sem outro passo

- **Verifica:** CA-F01-01 (RA-02)
- **Passos:**
  ```bash
  git status --porcelain | wc -l
  ls -a | grep -c '^\.env$'
  time ./scripts/up.sh; echo "exit=$?"
  docker compose ps --format '{{.Service}}: {{.Status}}'
  PROJ=$(docker inspect -f '{{ index .Config.Labels "com.docker.compose.project" }}' "$(docker compose ps -q app)"); echo "PROJ=$PROJ"
  curl -s "$WEB/actuator/health"; echo
  abrir "$V" /entrar; grep -c 'name="email"' "$CORPO"; grep -c 'type="password"' "$CORPO"
  abrir "$V" /
  ```
- **Resultado esperado:**
  - `0` (clone limpo) e `0` (nenhum `.env`);
  - `up.sh` termina com `Catraca no ar em http://localhost:8080` e `exit=0`;
  - `app: Up … (healthy)` e `db: Up … (healthy)`;
  - `PROJ=` com o nome do projeto (derivado da pasta);
  - `{"status":"UP"}`;
  - `/entrar` → `200`, com contagem ≥ 1 para cada campo;
  - `/` → `200`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F01-02: Seed carregada e credenciais funcionando

- **Verifica:** CA-F01-07, CA-F01-01 (RA-05)
- **Passos:**
  ```bash
  docker compose logs app | grep -o 'Seed concluída: .*'
  sql "select name, email, role, left(password_hash, 4) from users where email like '%@catraca.test' order by email"
  for c in organizador.a organizador.b participante; do
    ./scripts/login.sh "$c@catraca.test" catraca123 "$TMP/$c.jar"; echo "exit=$?"
  done
  abrir "$TMP/organizador.a.jar" /organizador; grep -o 'Olá, [^<]*' "$CORPO"
  abrir "$TMP/organizador.b.jar" /organizador; grep -o 'Olá, [^<]*' "$CORPO"
  ```
- **Resultado esperado:**
  - Log: `Seed concluída: 3 contas (criadas: 3, já existentes: 0)`. Num Docker que já tinha o volume desse projeto, `criadas: 0, já existentes: 3` também é aceito: o total é 3 nos dois casos.
  - Banco, nesta ordem:
    - `Organizador A|organizador.a@catraca.test|ORGANIZER|$2a$`
    - `Organizador B|organizador.b@catraca.test|ORGANIZER|$2a$`
    - `Participante|participante@catraca.test|PARTICIPANT|$2a$`
  - Logins:
    - `login ok: organizador.a@catraca.test -> http://localhost:8080/organizador`, `exit=0`;
    - o mesmo para `organizador.b`;
    - `login ok: participante@catraca.test -> http://localhost:8080/`, `exit=0`.
  - `/organizador` → `200` com `Olá, Organizador A` e, para B, `200` com `Olá, Organizador B`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F01-03: Modo padrão sem chave de pagamento

- **Verifica:** CA-F01-05 (RA-06)
- **Passos:**
  ```bash
  docker compose exec -T app env | cut -d= -f1 | sort | tr '\n' ' '; echo
  docker compose exec -T app env | grep -ciE '^[^=]*(key|secret|token|chave|payment|pagamento|gateway)[^=]*='
  git ls-files | grep -cE '(^|/)\.env'
  grep -rliE '(payment|pagamento|gateway)[-_.a-z]*(key|secret|token|chave)' src/main/resources --include='*.properties' --include='*.yml' --include='*.yaml' | wc -l
  curl -s "$WEB/actuator/health"; echo
  ```
- **Resultado esperado:**
  - A lista de variáveis tem só as da imagem (`PATH`, `JAVA_HOME`, `LANG`…), `HOSTNAME`, `HOME`, `TZ` e `SPRING_DATASOURCE_PASSWORD`, `SPRING_DATASOURCE_URL` e `SPRING_DATASOURCE_USERNAME`.
  - Contagem de variáveis de chave ou de pagamento: `0`. Arquivos `.env` versionados: `0`. Arquivos de configuração (`.properties`/`.yml`) com chave de pagamento: `0`. A tabela `payment_jobs` da migration é a fila do gateway simulado, não uma chave, e por isso a busca olha só os arquivos de configuração.
  - `{"status":"UP"}`: o produto está no ar (desde o CT-F01-01) sem nenhuma chave.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F01-04: Utilitários de login, CSRF e POST

- **Verifica:** F01.P1 (utilitários dos contratos); apoio a CA-F01-06 e CA-F01-08
- **Passos:**
  ```bash
  U=$TMP/util.jar
  ./scripts/login.sh organizador.a@catraca.test senha-errada "$U"; echo "exit=$?"
  ./scripts/login.sh organizador.a@catraca.test catraca123 "$U"; echo "exit=$?"
  T=$(./scripts/csrf.sh "$U"); echo "token com ${#T} caracteres"
  curl -s -o /dev/null -w 'sem token: %{http_code}\n' -b "$U" -c "$U" -X POST "$WEB/sair"
  curl -s -o /dev/null -w 'token inválido: %{http_code}\n' -b "$U" -c "$U" --data-urlencode "_csrf=invalido" "$WEB/sair"
  abrir "$U" /organizador
  ./scripts/post.sh "$U" /sair > "$TMP/post.txt"; echo "exit=$?"; head -n 2 "$TMP/post.txt"
  abrir "$U" /organizador
  # csrf.sh e post.sh com o jar de um visitante; Location vazio quando não há redirect
  JV=$TMP/visitante-util.jar; rm -f "$JV"
  ./scripts/csrf.sh "$JV" > /dev/null; echo "csrf visitante exit=$?"
  ./scripts/post.sh "$JV" /cadastro "name=" | head -n 2 | cat -A | cut -c1-40
  abrir "$V" "/entrar?erro"; grep -cF 'E-mail ou senha inválidos' "$CORPO"
  ```
- **Resultado esperado:**
  - Login com senha errada: em stderr, `login falhou: organizador.a@catraca.test (HTTP 302, Location: http://localhost:8080/entrar?erro)`, e `exit=1`.
  - Login certo: `exit=0`.
  - Token com mais de `0` caracteres.
  - `sem token: 403` e `token inválido: 403`. Depois disso, `/organizador` continua `200`: a sessão não caiu.
  - `post.sh`: `exit=0`, com as linhas `HTTP 302` e `Location: http://localhost:8080/entrar?saiu`. Depois do logout, `/organizador` → `302 http://localhost:8080/entrar`.
  - `csrf visitante exit=0`. O POST do visitante mostra `HTTP 422$` e `Location: $`: a segunda linha existe, vazia depois de `Location: `.
  - A mensagem de falha de login aparece (`1`).
- **Evidência a registrar:** saída completa dos comandos.

### CT-F01-05: Cadastro, entrar e sair

- **Verifica:** CA-F01-06
- **Passos:**
  ```bash
  EMAIL="ana.$RUN@example.com"
  JC=$TMP/cadastro.jar; : > "$JC"
  abrir "$JC" /cadastro; for f in name email password; do printf '%s: ' "$f"; grep -c "name=\"$f\"" "$CORPO"; done
  ./scripts/post.sh "$JC" /cadastro "name=Ana $RUN" "email=$EMAIL" "password=segredo1" | head -n 2
  abrir "$JC" "/entrar?cadastrado"; grep -cF 'Conta criada. Entre com seu e-mail e senha' "$CORPO"
  abrir "$JC" /organizador
  sql "select name, email, role, left(password_hash, 4) from users where email = '$EMAIL'"
  J=$TMP/ana.jar
  ./scripts/login.sh "$EMAIL" segredo1 "$J"; echo "exit=$?"
  abrir "$J" /organizador; grep -cF 'Acesso negado' "$CORPO"
  ./scripts/post.sh "$J" /sair | head -n 2
  abrir "$J" "/entrar?saiu"; grep -cF 'Você saiu da sua conta' "$CORPO"
  abrir "$J" /organizador
  ./scripts/login.sh "  ANA.$RUN@Example.COM " segredo1 "$TMP/ana2.jar"; echo "exit=$?"
  ./scripts/login.sh "$EMAIL" segredo-errado "$TMP/ana3.jar"; echo "exit=$?"
  ```
- **Resultado esperado:**
  - O formulário tem os três campos (`1` em cada).
  - Cadastro: `HTTP 302` e `Location: http://localhost:8080/entrar?cadastrado`; a mensagem aparece (`1`).
  - Sem login automático: `/organizador` com o mesmo jar → `302 http://localhost:8080/entrar`.
  - Banco: `Ana <RUN>|ana.<RUN>@example.com|PARTICIPANT|$2a$`.
  - Login da conta nova: `login ok: ana.<RUN>@example.com -> http://localhost:8080/` e `exit=0`. Em `/organizador`: `403`, com `Acesso negado` (`1`).
  - Sair: `HTTP 302` e `Location: http://localhost:8080/entrar?saiu`; a mensagem aparece (`1`). Depois, `/organizador` → `302 http://localhost:8080/entrar`.
  - Login com o e-mail em maiúsculas e com espaços: `exit=0`. Senha errada: `exit=1`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F01-06: Validações do cadastro e e-mail já cadastrado

- **Verifica:** CA-F01-06
- **Passos:**
  ```bash
  JC=$TMP/validacao.jar; : > "$JC"
  cadastrar() { ./scripts/post.sh "$JC" /cadastro "$@" > "$TMP/r.txt"; head -n 1 "$TMP/r.txt"; }
  conta() { grep -cF -- "$1" "$TMP/r.txt"; }
  NOME101=$(head -c 101 /dev/zero | tr '\0' n); NOME100=$(head -c 100 /dev/zero | tr '\0' n)
  SENHA73=$(head -c 73 /dev/zero | tr '\0' s);  SENHA72=$(head -c 72 /dev/zero | tr '\0' s)

  cadastrar "name=" "email=v1.$RUN@example.com" "password=segredo1";              conta 'Informe o nome'
  cadastrar "name=$NOME101" "email=v2.$RUN@example.com" "password=segredo1";      conta 'O nome deve ter até 100 caracteres'
  cadastrar "name=Bia" "email=" "password=segredo1";                              conta 'Informe o e-mail'
  cadastrar "name=Bia" "email=bia-sem-arroba" "password=segredo1";                conta 'E-mail inválido'
  cadastrar "name=Bia" "email=bia@semtld" "password=segredo1";                    conta 'E-mail inválido'
  cadastrar "name=Bia" "email=v3.$RUN@example.com" "password=12345";              conta 'A senha deve ter entre 6 e 72 caracteres'
  cadastrar "name=Bia" "email=v4.$RUN@example.com" "password=$SENHA73";           conta 'A senha deve ter entre 6 e 72 caracteres'
  cadastrar "name=Ana outra" "email=$EMAIL" "password=segredo1";                  conta 'E-mail já cadastrado'
  cadastrar "name=Ana outra" "email= ANA.$RUN@EXAMPLE.COM " "password=segredo1";  conta 'E-mail já cadastrado'
  cadastrar "name=Intrusa" "email=organizador.a@catraca.test" "password=segredo1"; conta 'E-mail já cadastrado'

  # valores digitados voltam no formulário; a senha, não
  cadastrar "name=Bia $RUN" "email=bia-sem-arroba" "password=segredo1"
  conta "value=\"Bia $RUN\""; conta 'value="bia-sem-arroba"'; conta 'value="segredo1"'

  sql "select count(*) from users where email like 'v_.$RUN@example.com' or email = 'bia-sem-arroba' or name = 'Intrusa'"
  sql "select count(*) from users where email = '$EMAIL'"

  # limites aceitos: nome com 100 caracteres, senha com 72 e com 6, e-mail com maiúsculas e espaços
  cadastrar "name=$NOME100" "email=  Limite.$RUN@Example.com " "password=$SENHA72"
  cadastrar "name=Seis" "email=seis.$RUN@example.com" "password=123456"
  sql "select email, length(name) from users where email in ('limite.$RUN@example.com', 'seis.$RUN@example.com') order by email"
  ./scripts/login.sh "limite.$RUN@example.com" "$SENHA72" "$TMP/limite.jar"; echo "exit=$?"
  ```
- **Resultado esperado:**
  - Cada uma das 10 primeiras tentativas responde `HTTP 422`, com contagem `1` da mensagem correspondente.
  - Valores preservados: `HTTP 422`, depois `1`, `1` e `0` (a senha não volta).
  - Banco: `0` contas criadas pelas tentativas inválidas; `1` conta com `$EMAIL`.
  - Limites: `HTTP 302` duas vezes. Banco: `limite.<RUN>@example.com|100` e `seis.<RUN>@example.com|4`. Login com a senha de 72 caracteres: `exit=0`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F01-07: Área do organizador fechada para visitante e participante

- **Verifica:** CA-F01-08 (R13)
- **Passos:**
  ```bash
  P=$TMP/participante.jar; A=$TMP/organizador.a.jar
  for r in /organizador /organizador/eventos /organizador/eventos/novo /organizador/qualquer/coisa; do
    echo "visitante GET $r -> $(abrir "$V" "$r")"
  done
  for r in /organizador /organizador/eventos /organizador/eventos/novo /organizador/qualquer/coisa; do
    echo "participante GET $r -> $(abrir "$P" "$r") acesso-negado=$(grep -cF 'Acesso negado' "$CORPO")"
  done
  echo "participante POST -> $(./scripts/post.sh "$P" /organizador/eventos "name=Invasor $RUN" | head -n 1)"
  JV=$TMP/visitante-post.jar; : > "$JV"
  ./scripts/post.sh "$JV" /organizador/eventos "name=Invasor $RUN" | head -n 2
  abrir "$A" /organizador
  grep -cF 'Área do organizador' "$CORPO"; grep -c 'href="/organizador/eventos"' "$CORPO"; grep -cF '>Meus eventos<' "$CORPO"
  # depois do login, o visitante volta à página que pediu
  JR=$TMP/retorno.jar; : > "$JR"
  abrir "$JR" /organizador
  curl -s -o /dev/null -w '%{http_code} %{redirect_url}\n' -b "$JR" -c "$JR" \
    --data-urlencode "email=organizador.b@catraca.test" --data-urlencode "password=catraca123" \
    --data-urlencode "_csrf=$(./scripts/csrf.sh "$JR")" "$WEB/entrar"
  ```
- **Resultado esperado:**
  - Visitante: as 4 rotas respondem `302 http://localhost:8080/entrar`.
  - Participante: as 4 rotas respondem `403`, com `acesso-negado=1`. O POST do participante: `HTTP 403`.
  - POST do visitante com token válido: `HTTP 302` e `Location: http://localhost:8080/entrar`.
  - Organizador: `200`; contagens ≥ 1 para `Área do organizador`, para o link `href="/organizador/eventos"` e para `>Meus eventos<`.
  - Retorno: `302 http://localhost:8080/entrar` e depois `302 http://localhost:8080/organizador` (a página pedida, sem `?continue`).
- **Evidência a registrar:** saída completa dos comandos.

### CT-F01-08: Navegação e regras de rota por papel

- **Verifica:** F01.P3 e F01.P5 (regras de rota e navegação); apoio a CA-F01-08
- **Passos:**
  ```bash
  abrir "$V" /entrar; nav
  abrir "$P" /; nav
  abrir "$A" /organizador; nav
  for t in '>Vitrine<' '>Área do organizador<' '>Sair<' 'href="/organizador"'; do printf '%s: ' "$t"; grep -cF "$t" "$CORPO"; done
  abrir "$A" /meus-ingressos
  ./scripts/post.sh "$A" /eventos/evt_qualquer/comprar "cardNumber=4000000000000001" | head -n 1
  abrir "$V" /eventos/evt_qualquer
  ./scripts/post.sh "$JV" /eventos/evt_qualquer/comprar "cardNumber=4000000000000001" | head -n 2
  abrir "$A" /pagina-que-nao-existe; grep -cF 'Página não encontrada' "$CORPO"
  abrir "$V" /pagina-que-nao-existe
  abrir "$A" /entrar; abrir "$A" /cadastro
  curl -s -o /dev/null -w 'api sem chave: %{http_code} %{redirect_url}\n' "$WEB/api/partner/events"
  ```
- **Resultado esperado:**
  - Navegação:
    - visitante: `id="nav-cadastrar" id="nav-entrar" id="nav-vitrine"`;
    - participante: `id="nav-meus-ingressos" id="nav-sair" id="nav-vitrine"`;
    - organizador: `id="nav-organizador" id="nav-sair" id="nav-vitrine"`, com as quatro contagens ≥ 1.
  - O organizador não compra nem vê Meus ingressos: `/meus-ingressos` → `403`; a compra → `HTTP 403`.
  - Rota pública da vitrine: visitante em `/eventos/evt_qualquer` → `404`, sem redirect (a página do evento chega com a F03).
  - Visitante que tenta comprar: `HTTP 302` e `Location: http://localhost:8080/entrar`.
  - Rota inexistente: organizador → `404` com `Página não encontrada` (`1`); visitante → `302 http://localhost:8080/entrar`.
  - Logado em `/entrar` e em `/cadastro`: `302 http://localhost:8080/` nos dois.
  - `api sem chave: 404` sem `redirect_url`: a cadeia web não intercepta `/api/partner/**`, que é da F04 (não redireciona para o login).
- **Evidência a registrar:** saída completa dos comandos.

### CT-F01-09: Esquema completo e triggers de guarda no banco

- **Verifica:** F01.P2 (esquema, constraints e triggers que as outras features usam)
- **Passos:**
  ```bash
  sql "select table_name from information_schema.tables where table_schema = 'public' order by 1" | tr '\n' ' '; echo
  sql "select version || ' ' || success from flyway_schema_history where version is not null order by installed_rank"
  sql "select indexname from pg_indexes where schemaname = 'public' and indexname in
       ('tickets_code_key', 'tickets_event_status_idx', 'payment_jobs_pending_due_idx') order by 1" | tr '\n' ' '; echo
  sql "select indexdef from pg_indexes where indexname = 'payment_jobs_pending_due_idx'"

  ORG=$(sql "select id from users where email = 'organizador.a@catraca.test'")
  E="evt_c$N"; C=$(printf '%s' "$N" | tr '01' 'XY')          # códigos só com o alfabeto do produto
  sql "insert into events (id, organizer_id, name, starts_at, venue, capacity, price_cents, status)
       values ('$E', $ORG, 'CT09 $RUN', now() + interval '30 days', 'Porao', 5, 10000, 'DRAFT')"
  ins() {  # ins <letra> <STATUS>: ingresso de teste direto no banco, no status pedido
    tenta "insert into tickets (id, event_id, code, status, price_cents, channel, buyer_email, card_last4)
           values ('tkt_$1$N', '$E', upper('$1')||'$C', '$2', 10000, 'PARTNER_API', 'contrato@example.com', '0001')"
  }
  for p in p:PENDING c:CONFIRMED d:DECLINED x:CANCELLED r:REFUNDED; do echo "insere ${p#*:}: $(ins "${p%%:*}" "${p#*:}")"; done
  echo "código duplicado:        $(tenta "insert into tickets (id, event_id, code, status, price_cents, channel, buyer_email, card_last4)
                                   values ('tkt_z$N', '$E', 'P$C', 'PENDING', 10000, 'PARTNER_API', 'contrato@example.com', '0001')")"
  echo "rascunho -> cancelado:   $(tenta "update events set status = 'CANCELLED', cancelled_at = now() where id = '$E'")"
  echo "rascunho: editar:        $(tenta "update events set name = 'CT09 rascunho $RUN', capacity = 6 where id = '$E'")"
  echo "rascunho -> publicado:   $(tenta "update events set status = 'PUBLISHED', published_at = now() where id = '$E'")"
  echo "publicado: editar:       $(tenta "update events set name = 'CT09 $RUN', venue = 'Porao 2', capacity = 7, price_cents = 12000 where id = '$E'")"
  echo "publicado: republicar:   $(tenta "update events set status = 'PUBLISHED' where id = '$E'")"
  echo "publicado -> rascunho:   $(tenta "update events set status = 'DRAFT', published_at = null where id = '$E'")"
  echo "pendente -> confirmado:  $(tenta "update tickets set status = 'CONFIRMED' where id = 'tkt_p$N'")"
  echo "confirmado -> pendente:  $(tenta "update tickets set status = 'PENDING' where id = 'tkt_p$N'")"
  echo "recusado -> confirmado:  $(tenta "update tickets set status = 'CONFIRMED' where id = 'tkt_d$N'")"
  echo "alterar preço:           $(tenta "update tickets set price_cents = 1 where id = 'tkt_c$N'")"
  echo "check-in em recusado:    $(tenta "update tickets set checked_in_at = now() where id = 'tkt_d$N'")"
  echo "check-in em confirmado:  $(tenta "update tickets set checked_in_at = now() where id = 'tkt_c$N'")"
  echo "segundo check-in:        $(tenta "update tickets set checked_in_at = now() + interval '1 minute' where id = 'tkt_c$N'")"
  echo "confirmado -> estornado: $(tenta "update tickets set status = 'REFUNDED' where id = 'tkt_c$N'")"
  echo "publicado -> cancelado:  $(tenta "update events set status = 'CANCELLED', cancelled_at = now() where id = '$E'")"
  echo "cancelado: editar:       $(tenta "update events set name = 'CT09 editado' where id = '$E'")"
  echo "cancelado -> publicado:  $(tenta "update events set status = 'PUBLISHED', cancelled_at = null where id = '$E'")"
  sql "select id, status, price_cents, checked_in_at is not null from tickets where event_id = '$E' order by id"
  sql "select name, venue, capacity, price_cents, status from events where id = '$E'"
  ```
- **Resultado esperado:**
  - Tabelas: `events flyway_schema_history payment_jobs tickets users`. Flyway: `1 true` (a concatenação converte o booleano `success` em texto como `true`).
  - Índices: `payment_jobs_pending_due_idx tickets_code_key tickets_event_status_idx`. A definição do índice parcial termina em `WHERE (processed_at IS NULL)`.
  - Os 5 INSERTs (um por status): `aceito`. Os triggers não impedem INSERT de ingressos de teste.
  - Código duplicado: `rejeitado: …` com `tickets_code_key`.
  - Eventos:
    - rascunho → cancelado: `rejeitado: …` com `events_status_transition: DRAFT -> CANCELLED`;
    - editar rascunho: `aceito`;
    - rascunho → publicado: `aceito`;
    - editar publicado: `aceito`;
    - republicar: `aceito`;
    - publicado → rascunho: `rejeitado: …` com `events_status_transition: PUBLISHED -> DRAFT`.
  - Ingressos:
    - pendente → confirmado: `aceito`;
    - confirmado → pendente: `rejeitado: …` com `tickets_status_transition: CONFIRMED -> PENDING`;
    - recusado → confirmado: `rejeitado: …` com `tickets_status_transition: DECLINED -> CONFIRMED`;
    - alterar preço: `rejeitado: …` com `tickets_price_immutable`;
    - check-in em recusado: `rejeitado: …` com `tickets_checkin_requires_confirmed`;
    - check-in em confirmado: `aceito`;
    - segundo check-in: `rejeitado: …` com `tickets_checkin_once`;
    - confirmado → estornado: `aceito`, num ingresso que já tinha passado pelo check-in. O `checked_in_at` é mantido: `t` na linha de `tkt_c<N>` abaixo.
  - Cancelamento:
    - publicado → cancelado: `aceito`;
    - editar cancelado: `rejeitado: …` com `events_cancelled_frozen`;
    - cancelado → publicado: `rejeitado: …` com `events_cancelled_frozen`.
  - Ingressos no fim, nesta ordem:
    - `tkt_c<N>|REFUNDED|10000|t`
    - `tkt_d<N>|DECLINED|10000|f`
    - `tkt_p<N>|CONFIRMED|10000|f`
    - `tkt_r<N>|REFUNDED|10000|f`
    - `tkt_x<N>|CANCELLED|10000|f`
  - Evento: `CT09 <RUN>|Porao 2|7|12000|CANCELLED`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F01-10: Gates verdes, com falha chegando ao código de saída

- **Verifica:** CA-F01-04 (RA-04)
- **Passos:**
  ```bash
  ./scripts/gates.sh > "$TMP/gates.log" 2>&1; echo "exit=$?"
  grep -E 'BUILD (SUCCESS|FAILURE)' "$TMP/gates.log"
  for t in GatesSentinelTest HealthIntegrationTest \
           shared.MoneyTest shared.IdsTest shared.EmailsTest shared.DateTimesTest \
           domain.DomainTransitionsTest domain.SchemaIntegrationTest domain.EventGuardIntegrationTest \
           domain.TicketGuardIntegrationTest domain.DomainMappingIntegrationTest domain.EventLockConcurrencyTest \
           identity.CurrentUserTest identity.RegistrationFormTest identity.SeedRunnerIntegrationTest \
           identity.web.LoginLogoutIntegrationTest identity.web.RegistrationIntegrationTest \
           identity.web.AccessControlIntegrationTest identity.web.CsrfEndpointIntegrationTest \
           identity.web.LayoutIntegrationTest identity.web.OrganizerHomeIntegrationTest \
           identity.web.ErrorPagesIntegrationTest testsupport.TestSupportIntegrationTest; do
    printf '%s: ' "$t"
    grep -cE "Tests run: [1-9][0-9]*, Failures: 0, Errors: 0, Skipped: 0.* in br\.com\.catraca\.$t\$" "$TMP/gates.log"
  done
  ./scripts/gates.sh -Dtest=GatesSentinelTest -Dcatraca.gates.falhar=true > "$TMP/sentinela.log" 2>&1; echo "exit=$?"
  grep -cE 'Tests run: 1, Failures: 1.* in br\.com\.catraca\.GatesSentinelTest' "$TMP/sentinela.log"
  docker ps -a --filter "label=com.docker.compose.project=$PROJ" --format '{{.Label "com.docker.compose.service"}}' | sort | tr '\n' ' '; echo
  ```
- **Resultado esperado:**
  - Primeira execução: `exit=0` e `BUILD SUCCESS`. Cada uma das 23 classes com contagem `1` (rodou ao menos um teste, sem falha, erro ou teste pulado).
  - Execução com a sentinela forçada a falhar: `exit=` diferente de `0`, e a linha de falha da `GatesSentinelTest` aparece (`1`).
  - Containers do projeto depois dos gates: só `app db` (os gates não deixam `gates` nem `db-test` para trás).
- **Evidência a registrar:** últimas 40 linhas de `$TMP/gates.log`, a saída do laço e as linhas da sentinela.

### CT-F01-11: Derrubar encerra tudo

- **Verifica:** CA-F01-02 (RA-03)
- **Passos:**
  ```bash
  ./scripts/down.sh; echo "exit=$?"
  docker ps -a --filter "label=com.docker.compose.project=$PROJ" -q | wc -l
  curl -s -o /dev/null -w '%{http_code}' --max-time 5 "$WEB/actuator/health"; echo " curl_exit=$?"
  docker volume ls --filter "label=com.docker.compose.project=$PROJ" --format '{{.Name}}'
  ```
- **Resultado esperado:**
  - `exit=0`.
  - `0` containers do projeto (nem parados).
  - `000 curl_exit=` com valor diferente de `0` (`7`, conexão recusada): a porta não responde.
  - Os volumes `<PROJ>_db-data` (e `<PROJ>_maven-cache`, se os gates rodaram) continuam: são dados, não processos.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F01-12: Subir de novo, com a seed e as credenciais

- **Verifica:** CA-F01-03, CA-F01-07
- **Passos:**
  ```bash
  ./scripts/up.sh; echo "exit=$?"
  docker compose logs app | grep -o 'Seed concluída: .*'
  sql "select count(*) from users where email like '%@catraca.test'"
  sql "select count(*) from users where email = '$EMAIL'"
  for c in organizador.a organizador.b participante; do
    ./scripts/login.sh "$c@catraca.test" catraca123 "$TMP/re-$c.jar"; echo "exit=$?"
  done
  ./scripts/login.sh "$EMAIL" segredo1 "$TMP/re-ana.jar"; echo "exit=$?"
  ```
- **Resultado esperado:**
  - `exit=0`.
  - `Seed concluída: 3 contas (criadas: 0, já existentes: 3)`.
  - `3` contas da seed (sem duplicar) e `1` conta criada no CT-F01-05 (dados mantidos).
  - Os quatro logins com `exit=0`: organizadores → `/organizador`; participante da seed e conta nova → `/`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F01-13: AGENTS.md e CLAUDE.md

- **Verifica:** CA-F01-09 (RA-07)
- **Passos:**
  ```bash
  for s in './scripts/up.sh' './scripts/down.sh' './scripts/gates.sh' '## Regras do projeto' '## Mapa dos artefatos'; do
    printf '%s: ' "$s"; grep -cF -- "$s" AGENTS.md
  done
  grep -c '@AGENTS.md' CLAUDE.md
  ```
- **Resultado esperado:** cada contagem do `AGENTS.md` ≥ 1, e `CLAUDE.md` com `1`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F01-14: Script de aceitação da F01 pelo agregador

- **Verifica:** CA-F01-01, CA-F01-02, CA-F01-03, CA-F01-05, CA-F01-09 (automatizados em `scripts/aceitacao/F01.sh`)
- **Passos:**
  ```bash
  test -x scripts/aceitacao.sh && test -x scripts/aceitacao/F01.sh && echo "scripts executáveis"
  ./scripts/aceitacao.sh > "$TMP/aceitacao.log" 2>&1; echo "exit=$?"
  grep -E '^(== |ok |FALHA |F01: |aceitação: )' "$TMP/aceitacao.log"
  curl -s "$WEB/actuator/health"; echo
  ```
- **Resultado esperado:**
  - `scripts executáveis`, `exit=0`.
  - O log tem `== F01 ==`, linhas `ok CA-F01-01 …`, `ok CA-F01-05 …`, `ok CA-F01-09 …`, `ok CA-F01-02 …` e `ok CA-F01-03 …`, nenhuma linha `FALHA`, `F01: <n> ok, 0 falhas` e `aceitação: 1 scripts ok`.
  - No fim, o ambiente está no ar: `{"status":"UP"}`.
- **Evidência a registrar:** o log completo do agregador e o health.

## 3. Mapeamento critério → itens

| Critério do PRD | Itens do contrato |
| --------------- | ----------------- |
| CA-F01-01       | CT-F01-01, CT-F01-02, CT-F01-14 |
| CA-F01-02       | CT-F01-11, CT-F01-14 |
| CA-F01-03       | CT-F01-12, CT-F01-14 |
| CA-F01-04       | CT-F01-10 |
| CA-F01-05       | CT-F01-03, CT-F01-14 |
| CA-F01-06       | CT-F01-04, CT-F01-05, CT-F01-06 |
| CA-F01-07       | CT-F01-02, CT-F01-12 |
| CA-F01-08       | CT-F01-07, CT-F01-08 |
| CA-F01-09       | CT-F01-13, CT-F01-14 |

Provides sem critério próprio, verificados para as consumidoras:

| Provide | Itens |
| ------- | ----- |
| F01.P1 (utilitários de contrato, `GET /csrf`, gates, aceitação) | CT-F01-04, CT-F01-10, CT-F01-14 |
| F01.P2 (esquema, constraints e triggers) | CT-F01-09, CT-F01-10 |
| F01.P3 e F01.P5 (regras de rota e navegação) | CT-F01-07, CT-F01-08 |

## 4. Fora deste contrato

- **Aresta F01 → F02** (organizador da seed chega à própria lista; participante e visitante fora da área): CX-01, no contrato da F02.
- **Aresta F01 → F03** (participante cadastrado compra e vê o ingresso; visitante que tenta comprar vai ao login): CX-02, no contrato da F03. Aqui só a regra de rota é verificada (CT-F01-08), porque a compra ainda não existe.
- **Destinos dos links da navegação** (`/`, `/meus-ingressos`, `/organizador/eventos`): chegam com a F02 e a F03. Este contrato verifica os links e as regras de acesso, não as páginas de destino.
- **Cadeia de segurança da API de parceiros** (`X-Api-Key`, `401`): F04. Aqui só se verifica que a cadeia web não intercepta `/api/partner/**`.
- **Lock do evento sob concorrência e entidades JPA:** provados nos gates (`EventLockConcurrencyTest`, `DomainMappingIntegrationTest`, `DomainTransitionsTest`, no CT-F01-10). O uso real do lock é verificado nos contratos da F02 (edição) e da F03 (compras simultâneas).
- **Fluxo de aceitação completo** (`scripts/aceitacao.sh` com todas as features, CI-01): no contrato da F07.
- **Qualidade visual:** fora do escopo do MVP (PRD 15).
