# Contrato F04: API de parceiros

Acordo entre quem implementa e quem avalia. O avaliador executa **cada item** abaixo; um item só é aprovado com evidência registrada no relatório.

## 1. Pré-requisitos de ambiente

- Clone limpo do commit avaliado, em Linux, com Docker, Git, bash e curl. Não é preciso `jq`: o JSON é conferido pelo PostgreSQL do próprio compose (`jsonb`), pela função `json` dos ajudantes.
- Ambiente subido com `./scripts/up.sh` **no modo padrão** (sem definir `GATEWAY_DELAY_SCALE` nem `PARTNER_API_KEY`), com a seed carregada automaticamente.
- Todos os comandos rodam em **bash**, na raiz do clone (o `docker compose exec` precisa do `compose.yaml`), no mesmo terminal e na ordem deste contrato: os itens reaproveitam variáveis dos anteriores.
- Contas da seed e chave de parceiro: seção Credenciais do README.
- Criação e publicação de eventos (F02) e compra na vitrine (F03) usam os scripts da F01: `scripts/login.sh <email> <senha> <cookiejar>` grava a sessão no cookie jar; `scripts/post.sh <cookiejar> <caminho> [campo=valor...]` faz o POST com o token CSRF e imprime `HTTP <código>`, depois `Location: <url>`, depois o corpo. O endereço vem de `BASE_URL` ou `http://localhost:${APP_PORT:-8080}`, nos scripts e nas variáveis `WEB` e `API` dos ajudantes.
- A F05 (check-in) é implementada em paralelo (W4) e a F07 (cancelamento) vem depois: o contrato não depende de nenhuma das duas. O CT-F04-07 e o CT-F04-08 simulam esses estados com `psql`, só com transições que os triggers da F01 aceitam: evento `PUBLISHED → CANCELLED` (com `cancelled_at`), ingresso `PENDING → CANCELLED`, `CONFIRMED → REFUNDED` e check-in (`checked_in_at`) em ingresso `CONFIRMED`. Nenhum ingresso é inserido direto no banco.
- A ordem das chaves dentro de um objeto JSON não faz parte do contrato. Onde o resultado esperado mostra um JSON de sucesso, valem as chaves e os valores, em qualquer ordem. Os corpos de erro são comparados como texto exato.
- Tempo total estimado: ~3 min, mais os gates (CT-F04-11) e o script de aceitação (CT-F04-12, ~90 s).

### 1.1 Ajudantes (cole uma vez)

```bash
export WEB=${BASE_URL:-http://localhost:${APP_PORT:-8080}}   # mesmo endereço dos scripts da F01
export API=$WEB
export KEY=catraca-parceiro-demo
RUN=$(date +%s)                                   # sufixo único desta execução
J=$(mktemp -d)                                    # cookie jars, respostas e cabeçalhos

# ---------- F01: sessão e POST de formulário (scripts do harness) ----------
login() { ./scripts/login.sh "$2" "$3" "$1"; }    # login JAR EMAIL SENHA
# postar JAR CAMINHO [campo=valor ...]: imprime "STATUS DESTINO" (DESTINO sem o prefixo $WEB; vazio sem redirect)
postar() {
  ./scripts/post.sh "$@" | tr -d '\r' > "$J/post.out"
  echo "$(sed -n '1s/^HTTP //p' "$J/post.out") $(sed -n '2s/^Location:[[:space:]]*//p' "$J/post.out" | sed "s#^$WEB##")"
}

# ---------- F02: eventos do organizador A ----------
# criar_evento NOME INICIO LOTACAO PRECO → imprime evt_... (vazio se a resposta não for 302 para a página de gestão)
criar_evento() {
  postar "$J/org" /organizador/eventos "name=$1" "startsAt=$2" "venue=Bar da API" "capacity=$3" "price=$4" \
    | sed -n 's#^302 .*/organizador/eventos/\(evt_[a-z0-9]\{8\}\)$#\1#p'; }
publicar() { postar "$J/org" "/organizador/eventos/$1/publicar"; }

# ---------- Banco e JSON (serviço db do compose) ----------
sql() { docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At -c "$1"; }
# json ARQUIVO "CONSULTA": roda a CONSULTA com o JSON do ARQUIVO disponível como j (jsonb) na CTE doc
json() {
  { printf 'with doc as (select $json$'; cat "$1"; printf '$json$::jsonb as j)\n'; printf '%s;\n' "$2"; } \
    | docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At
}
# chaves ARQUIVO: chaves do objeto JSON do arquivo, em ordem alfabética, separadas por vírgula
chaves() { json "$1" "select string_agg(k, ',' order by k collate \"C\") from doc, jsonb_object_keys(j) k"; }

# ---------- API de parceiros ----------
# chamar CHAVE MÉTODO CAMINHO [opções do curl ...]: CHAVE "-" = sem o cabeçalho X-Api-Key.
# Imprime o status; corpo em $J/r.json e cabeçalhos em $J/r.h.
chamar() {
  local k=$1 m=$2 p=$3; shift 3
  if [ "$k" = - ]; then
    curl -s -D "$J/r.h" -o "$J/r.json" -w '%{http_code}' -X "$m" "$@" "$API$p"
  else
    curl -s -D "$J/r.h" -o "$J/r.json" -w '%{http_code}' -X "$m" -H "X-Api-Key: $k" "$@" "$API$p"
  fi
}
tipo() { grep -i '^content-type:' "$J/r.h" | tr -d '\r' | sed 's/^[^:]*:[[:space:]]*//'; }   # Content-Type da última chamada
cab()  { grep -ci "^$1:" "$J/r.h"; }                                                          # quantas vezes o cabeçalho veio
# resumo STATUS: "STATUS CORPO(até 120 bytes) | CONTENT-TYPE | set-cookie=N location=N" da última chamada
resumo() { echo "$1 $(head -c 120 "$J/r.json") | $(tipo) | set-cookie=$(cab set-cookie) location=$(cab location)"; }
# comprar_api EVT EMAIL CARTAO [CHAVE]: compra pela API com corpo JSON; imprime o status
comprar_api() {
  chamar "${4:-$KEY}" POST "/api/partner/events/$1/purchases" -H 'Content-Type: application/json' \
    --data "{\"buyerEmail\":\"$2\",\"cardNumber\":\"$3\"}"; }
# pedir EVT CORPO [CHAVE]: compra com o corpo JSON dado; imprime "STATUS CORPO_DA_RESPOSTA"
pedir() { echo "$(chamar "${3:-$KEY}" POST "/api/partner/events/$1/purchases" -H 'Content-Type: application/json' --data "$2") $(cat "$J/r.json")"; }
tid()  { sed -n 's/.*"ticketId":"\([^"]*\)".*/\1/p' "$J/r.json"; }   # ticketId da última resposta
code() { sed -n 's/.*"code":"\([^"]*\)".*/\1/p' "$J/r.json"; }       # code da última resposta
# lista: GET /api/partner/events com a chave; corpo em $J/lista.json; imprime o status
lista()     { curl -s -o "$J/lista.json" -w '%{http_code}' -H "X-Api-Key: $KEY" "$API/api/partner/events"; }
na_lista()  { lista >/dev/null; json "$J/lista.json" "select count(*) from doc, jsonb_array_elements(j) e where e->>'id' = '$1'"; }
vagas_api() { lista >/dev/null; json "$J/lista.json" "select e->>'availableSeats' from doc, jsonb_array_elements(j) e where e->>'id' = '$1'"; }
# ingresso_api TKT: GET /api/partner/tickets/TKT com a chave; corpo em $J/t.json; imprime o status
ingresso_api() { curl -s -o "$J/t.json" -w '%{http_code}' -H "X-Api-Key: $KEY" "$API/api/partner/tickets/$1"; }
status_api()   { ingresso_api "$1" >/dev/null; sed -n 's/.*"status":"\([^"]*\)".*/\1/p' "$J/t.json"; }

# ---------- Vitrine (ganchos data-* da F03) ----------
linhas() { tr '\n' ' ' | awk '{ gsub(/<\/(li|tr)>/, "&\n"); print }'; }      # um <li>/<tr> por linha
col()    { sed -n "s#.*data-col=\"$1\"[^>]*>\([^<]*\)<.*#\1#p"  | sed 's/^ *//; s/ *$//'; }
role()   { sed -n "s#.*data-role=\"$1\"[^>]*>\([^<]*\)<.*#\1#p" | sed 's/^ *//; s/ *$//'; }

# espera_ate INICIO SEGUNDOS: dorme até INICIO + SEGUNDOS (INICIO em segundos desde a época)
espera_ate() { local s=$(( $1 + $2 - $(date +%s) )); if [ "$s" -gt 0 ]; then sleep "$s"; fi; }
```

### 1.2 Preparação

```bash
login "$J/org" organizador.a@catraca.test catraca123 && echo "organizador A ok"
login "$J/s" participante@catraca.test catraca123 && echo "participante da seed ok"
EV=$(criar_evento "Jazz no Porão $RUN" 2031-03-10T21:00 3 123,45); echo "EV=$EV"; echo "publicar: $(publicar "$EV")"
```

**Esperado:** `login ok: …` e `organizador A ok`; `login ok: …` e `participante da seed ok`; `EV=evt_…`; `publicar: 302 /organizador/eventos/<EV>`. Se a preparação falhar, todos os itens ficam reprovados com essa evidência.

## 2. Itens verificáveis

### CT-F04-01: Sem chave ou com chave inválida, toda rota responde 401, antes de qualquer outra verificação

- **Verifica:** CA-F04-05; CA-F04-03 (o `401` vem antes do `422`, do `404` e do `409`)
- **Passos:**
  ```bash
  ANTES=$(sql "select count(*) from tickets where event_id = '$EV'")
  VALIDO='{"buyerEmail":"ana@example.com","cardNumber":"4000000000000001"}'
  for k in - VAZIA errada CATRACA-PARCEIRO-DEMO catraca-parceiro-dem catraca-parceiro-demo0; do
    if [ "$k" = VAZIA ]; then c=-; x='-HX-Api-Key;'; else c=$k; x=; fi     # VAZIA = cabeçalho presente e vazio
    echo "[chave: $k]"
    echo "  GET events:         $(resumo "$(chamar "$c" GET /api/partner/events $x)")"
    echo "  POST purchases:     $(resumo "$(chamar "$c" POST "/api/partner/events/$EV/purchases" $x -H 'Content-Type: application/json' --data "$VALIDO")")"
    echo "  GET tickets:        $(resumo "$(chamar "$c" GET /api/partner/tickets/tkt_naoexis $x)")"
    echo "  rota inexistente:   $(resumo "$(chamar "$c" GET /api/partner/rota-inexistente $x)")"
  done
  echo "sem chave, corpo inválido, evento inexistente: $(resumo "$(chamar - POST /api/partner/events/evt_00000000/purchases -H 'Content-Type: text/plain' --data 'x')")"
  echo "ingressos criados em EV: $(( $(sql "select count(*) from tickets where event_id = '$EV'") - ANTES ))"
  ```
- **Resultado esperado:** para cada uma das seis chaves (ausente, vazia, `errada`, maiúsculas, um caractere a menos, um caractere a mais), as quatro linhas são exatamente `401 {"error":"unauthorized"} | application/json | set-cookie=0 location=0`. A linha "sem chave, corpo inválido, evento inexistente" é igual (`401` antes de `422` e `404`). `ingressos criados em EV: 0`. Um `;charset=UTF-8` depois de `application/json` é aceito; qualquer outro tipo, um `302`, um `403` ou um corpo diferente reprova.
- **Evidência a registrar:** saída completa.

### CT-F04-02: A API tem cadeia própria: sem CSRF, sem sessão, sem redirecionamento e sem efeito fora de `/api/partner/**`

- **Verifica:** CA-F04-05 (F04.P2), CA-F04-02
- **Passos:**
  ```bash
  echo "lista com chave: $(resumo "$(chamar "$KEY" GET /api/partner/events)")"
  echo "compra com chave, sem cookie e sem CSRF: $(resumo "$(comprar_api "$EV" cadeia.$RUN@exemplo.test 4000000000000001)")"
  echo "rota inexistente com chave: $(resumo "$(chamar "$KEY" GET /api/partner/rota-inexistente)")"
  echo "método não suportado com chave: $(resumo "$(chamar "$KEY" DELETE /api/partner/events)")"
  echo "lista pedindo HTML: $(resumo "$(chamar "$KEY" GET /api/partner/events -H 'Accept: text/html')")"
  echo "área do organizador com X-Api-Key: $(curl -s -o /dev/null -w '%{http_code} %{redirect_url}' -H "X-Api-Key: $KEY" "$WEB/organizador/eventos" | sed "s#$WEB##")"
  echo "Meus ingressos com X-Api-Key: $(curl -s -o /dev/null -w '%{http_code} %{redirect_url}' -H "X-Api-Key: $KEY" "$WEB/meus-ingressos" | sed "s#$WEB##")"
  echo "vitrine sem chave: $(curl -s -o /dev/null -w '%{http_code}' "$WEB/")"
  ```
- **Resultado esperado:**
  - `lista com chave: 200 [{…` com `| application/json | set-cookie=0 location=0`;
  - `compra com chave, sem cookie e sem CSRF: 202 {"ticketId":"tkt_…","code":"…","status":"pending"}` (chaves em qualquer ordem) com `| application/json | set-cookie=0 location=0`;
  - `rota inexistente com chave: 404 {"error":"not_found"} | application/json | set-cookie=0 location=0`;
  - `método não suportado com chave: 404 {"error":"not_found"} | application/json | set-cookie=0 location=0`;
  - `lista pedindo HTML: 200 [{…` com `| application/json` (o `Accept` não muda o formato);
  - `área do organizador com X-Api-Key: 302 /entrar` e `Meus ingressos com X-Api-Key: 302 /entrar` (a chave não dá acesso a nada da cadeia web);
  - `vitrine sem chave: 200`.
- **Evidência a registrar:** saída completa.

### CT-F04-03: `GET /api/partner/events` lista os eventos à venda com exatamente os campos do contrato, `startsAt` com fuso e em ordem

- **Verifica:** CA-F04-01 (R02, R05)
- **Passos:**
  ```bash
  E3A=$(criar_evento "Ordem B $RUN" 2031-03-10T22:00 7 80,00); publicar "$E3A" >/dev/null
  E3B=$(criar_evento "Ordem A $RUN" 2031-03-09T19:30 4 50,00); publicar "$E3B" >/dev/null
  echo "E3A=$E3A E3B=$E3B"
  echo "GET: $(chamar "$KEY" GET /api/partner/events) | $(tipo)"
  echo "tipo do documento | itens = eventos publicados no banco:"
  json "$J/r.json" "select jsonb_typeof(j), jsonb_array_length(j) = (select count(*) from events where status = 'PUBLISHED') from doc"
  echo "itens com chaves fora do contrato | com tipo errado | startsAt fora do formato | id fora do formato:"
  json "$J/r.json" "select
      count(*) filter (where (select string_agg(k, ',' order by k collate \"C\") from jsonb_object_keys(e) k) <> 'availableSeats,id,name,priceCents,startsAt'),
      count(*) filter (where jsonb_typeof(e->'id') <> 'string' or jsonb_typeof(e->'name') <> 'string' or jsonb_typeof(e->'startsAt') <> 'string'
                          or jsonb_typeof(e->'priceCents') <> 'number' or jsonb_typeof(e->'availableSeats') <> 'number'),
      count(*) filter (where e->>'startsAt' !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}[+-][0-9]{2}:[0-9]{2}$'),
      count(*) filter (where e->>'id' !~ '^evt_[a-z0-9]{8}$')
    from doc, jsonb_array_elements(j) e"
  echo "itens fora de ordem de startsAt:"
  json "$J/r.json" "select count(*) from (select (e->>'startsAt')::timestamptz s, lag((e->>'startsAt')::timestamptz) over (order by n) p
                    from doc, jsonb_array_elements(j) with ordinality x(e, n)) t where p > s"
  echo "eventos deste item, na ordem da lista (é E3B? | name | startsAt | priceCents | availableSeats):"
  json "$J/r.json" "select e->>'id' = '$E3B', e->>'name', e->>'startsAt', e->>'priceCents', e->>'availableSeats'
                    from doc, jsonb_array_elements(j) with ordinality x(e, n) where e->>'id' in ('$E3A', '$E3B') order by n"
  echo "eventos desta execução com priceCents, name ou availableSeats diferente do banco (R05):"
  json "$J/r.json" "select count(*) from doc, jsonb_array_elements(j) e, events ev
                    where ev.id = e->>'id' and ev.name like '% $RUN%' and ((e->>'priceCents')::bigint <> ev.price_cents or e->>'name' <> ev.name
                      or (e->>'availableSeats')::int <> ev.capacity - (select count(*) from tickets t where t.event_id = ev.id and t.status in ('PENDING', 'CONFIRMED')))"
  echo "EV (3 lugares, 1 compra no CT-F04-02): $(vagas_api "$EV")"
  ```
- **Resultado esperado:** `E3A=evt_… E3B=evt_…`; `GET: 200 | application/json`; `array|t`; `0|0|0|0`; `0` itens fora de ordem; duas linhas, nesta ordem: `t|Ordem A <RUN>|2031-03-09T19:30:00-03:00|5000|4` e `f|Ordem B <RUN>|2031-03-10T22:00:00-03:00|8000|7`; `0` divergências com o banco; `EV (…): 2`.
- **Evidência a registrar:** saída completa.

### CT-F04-04: Rascunho fica fora da listagem e não vende; publicado aparece com `priceCents` = preço × 100 e `availableSeats` = lotação

- **Verifica:** CX-05 (R02, R05), CA-F04-01, CA-F04-03 (rascunho → `404`)
- **Passos:**
  ```bash
  E4=$(criar_evento "Rascunho API $RUN" 2031-04-01T20:00 6 99,90); echo "E4=$E4"
  echo "rascunho na lista: $(na_lista "$E4")"
  echo "compra no rascunho: $(resumo "$(comprar_api "$E4" rascunho.$RUN@exemplo.test 4000000000000001)")"
  echo "publicar: $(publicar "$E4")"
  echo "publicado na lista: $(na_lista "$E4")"
  json "$J/lista.json" "select e->>'name', e->>'startsAt', e->>'priceCents', e->>'availableSeats' from doc, jsonb_array_elements(j) e where e->>'id' = '$E4'"
  echo "ingressos de E4: $(sql "select count(*) from tickets where event_id = '$E4'")"
  ```
- **Resultado esperado:** `E4=evt_…`; `rascunho na lista: 0`; `compra no rascunho: 404 {"error":"event_not_available"} | application/json | set-cookie=0 location=0`; `publicar: 302 /organizador/eventos/<E4>`; `publicado na lista: 1`; `Rascunho API <RUN>|2031-04-01T20:00:00-03:00|9990|6` (R$ 99,90 × 100 e lotação 6); `ingressos de E4: 0`.
- **Evidência a registrar:** saída completa.

### CT-F04-05: Compra válida responde `202` pendente sem esperar o gateway e não fica ligada a conta de participante

- **Verifica:** CA-F04-02 (R06, R09), CA-F04-06
- **Passos:**
  ```bash
  E5=$(criar_evento "Compra API $RUN" 2031-04-02T20:00 3 100,00); publicar "$E5" >/dev/null
  echo "vagas antes: $(vagas_api "$E5")"
  R5=$(curl -s -D "$J/r.h" -o "$J/r.json" -w '%{http_code} %{time_total}' -H "X-Api-Key: $KEY" -H 'Content-Type: application/json' \
       --data '{"buyerEmail":"participante@catraca.test","cardNumber":"4000000000000003","origem":"parceiro-x"}' \
       "$API/api/partner/events/$E5/purchases")
  echo "resposta: $R5 | $(cat "$J/r.json") | $(tipo)"; T5=$(tid); C5=$(code); echo "T5=$T5 C5=$C5"
  echo "chaves: $(chaves "$J/r.json")"
  json "$J/r.json" "select j->>'status', j->>'ticketId' ~ '^tkt_[a-z0-9]{8}$', j->>'code' ~ '^[A-HJ-NP-Z2-9]{8}$' from doc"
  echo "vagas depois: $(vagas_api "$E5")"
  sql "select status, channel, participant_id is null, buyer_email, card_last4, code = '$C5', price_cents from tickets where id = '$T5'"
  echo "Meus ingressos do participante da seed: $(curl -s -o "$J/mi.html" -w '%{http_code}' -b "$J/s" -c "$J/s" "$WEB/meus-ingressos") | linhas com T5: $(grep -c "$T5" "$J/mi.html")"
  echo "compras da API ligadas a participante: $(sql "select count(*) from tickets where channel = 'PARTNER_API' and participant_id is not null")"
  ```
- **Resultado esperado:**
  - `vagas antes: 3`;
  - `resposta: 202 <tempo>` com **tempo < 2,0 s** (o cartão `0003` só responde no gateway depois de 30 s), corpo `{"ticketId":"<T5>","code":"<C5>","status":"pending"}` em qualquer ordem e `application/json`. O campo extra `origem` foi ignorado;
  - `chaves: code,status,ticketId` (exatamente essas três);
  - `pending|t|t`;
  - `vagas depois: 2`;
  - `PENDING|PARTNER_API|t|participante@catraca.test|0003|t|10000`;
  - `Meus ingressos do participante da seed: 200 | linhas com T5: 0` (o e-mail é o da conta, mas a compra da API não aparece para ela);
  - `compras da API ligadas a participante: 0`.
- **Evidência a registrar:** saída completa.

### CT-F04-06: Corpo inválido responde `422 invalid_request` sem criar ingresso

- **Verifica:** CA-F04-03 (primeira condição da ordem)
- **Passos:**
  ```bash
  E6=$(criar_evento "Corpo invalido $RUN" 2031-04-03T20:00 5 100,00); publicar "$E6" >/dev/null
  # um caso por linha: descrição|formato do Content-Type|corpo enviado
  printf '%s\n' \
    'sem buyerEmail|json|{"cardNumber":"4000000000000001"}' \
    'sem cardNumber|json|{"buyerEmail":"ana@example.com"}' \
    'objeto vazio|json|{}' \
    'buyerEmail null|json|{"buyerEmail":null,"cardNumber":"4000000000000001"}' \
    'e-mail sem arroba|json|{"buyerEmail":"ana.example.com","cardNumber":"4000000000000001"}' \
    'e-mail sem domínio|json|{"buyerEmail":"ana@","cardNumber":"4000000000000001"}' \
    'e-mail vazio|json|{"buyerEmail":"","cardNumber":"4000000000000001"}' \
    'cartão com 15 dígitos|json|{"buyerEmail":"ana@example.com","cardNumber":"400000000000001"}' \
    'cartão com 17 dígitos|json|{"buyerEmail":"ana@example.com","cardNumber":"40000000000000011"}' \
    'cartão com letra|json|{"buyerEmail":"ana@example.com","cardNumber":"400000000000000A"}' \
    'cartão com espaços|json|{"buyerEmail":"ana@example.com","cardNumber":"4000 0000 0000 0001"}' \
    'cartão como número JSON|json|{"buyerEmail":"ana@example.com","cardNumber":4000000000000001}' \
    'array|json|[]' \
    'JSON malformado|json|{"buyerEmail":"ana@example.com",' \
    'corpo vazio|json|' \
    'Content-Type text/plain|texto|{"buyerEmail":"ana@example.com","cardNumber":"4000000000000001"}' \
    'Content-Type de formulário|form|{"buyerEmail":"ana@example.com","cardNumber":"4000000000000001"}' \
    'sem Content-Type|nenhum|{"buyerEmail":"ana@example.com","cardNumber":"4000000000000001"}' \
    > "$J/casos.txt"
  while IFS='|' read -r caso fmt corpo; do
    case "$fmt" in
      json)   ct='Content-Type: application/json' ;;
      texto)  ct='Content-Type: text/plain' ;;
      form)   ct='Content-Type: application/x-www-form-urlencoded' ;;
      nenhum) ct='Content-Type:' ;;                      # remove o cabeçalho que o curl poria
    esac
    echo "$caso: $(chamar "$KEY" POST "/api/partner/events/$E6/purchases" -H "$ct" --data-binary "$corpo") $(cat "$J/r.json") | $(tipo)"
  done < "$J/casos.txt"
  echo "ingressos de E6: $(sql "select count(*) from tickets where event_id = '$E6'") | vagas: $(vagas_api "$E6")"
  echo "controle, corpo válido no mesmo evento: $(comprar_api "$E6" controle.$RUN@exemplo.test 4000000000000001)"
  ```
- **Resultado esperado:** as 18 linhas terminam exatamente em `422 {"error":"invalid_request"} | application/json`; `ingressos de E6: 0 | vagas: 5`; `controle, corpo válido no mesmo evento: 202`.
- **Evidência a registrar:** saída completa.

### CT-F04-07: Ordem dos erros da compra: `401` → `422` → `404` → `409`

- **Verifica:** CA-F04-03 (R02, R07), CA-F04-05
- **Passos:** (o contrato não depende da F07: o cancelamento é simulado no banco com a transição `PUBLISHED → CANCELLED` que os triggers da F01 aceitam)
  ```bash
  ES=$(criar_evento "Esgotado API $RUN" 2031-04-04T20:00 1 100,00); publicar "$ES" >/dev/null
  echo "ocupa a única vaga de ES: $(comprar_api "$ES" unica.$RUN@exemplo.test 4000000000000001)"
  EC=$(criar_evento "Cancelado API $RUN" 2031-04-05T20:00 5 100,00); publicar "$EC" >/dev/null
  sql "update events set status = 'CANCELLED', cancelled_at = now() where id = '$EC'"
  ED=$(criar_evento "Rascunho ordem $RUN" 2031-04-06T20:00 5 100,00)
  echo "ES=$ES EC=$EC ED=$ED | status: $(sql "select string_agg(status, ',' order by id = '$ES' desc, id = '$EC' desc) from events where id in ('$ES', '$EC', '$ED')")"
  INV='{"buyerEmail":"ana@example.com","cardNumber":"123"}'
  VAL='{"buyerEmail":"ana@example.com","cardNumber":"4000000000000001"}'
  for alvo in "evt_00000000 inexistente" "$ED rascunho" "$EC cancelado" "$ES esgotado"; do
    e=${alvo%% *}; nome=${alvo#* }
    echo "$nome: sem chave=[$(pedir "$e" "$INV" -)] corpo inválido=[$(pedir "$e" "$INV")] corpo válido=[$(pedir "$e" "$VAL")]"
  done
  echo "ingressos ES|EC|ED: $(sql "select (select count(*) from tickets where event_id = '$ES'), (select count(*) from tickets where event_id = '$EC'), (select count(*) from tickets where event_id = '$ED')")"
  ```
- **Resultado esperado:** `ocupa a única vaga de ES: 202`; `UPDATE 1`; `status: PUBLISHED,CANCELLED,DRAFT`; e as quatro linhas:
  - `inexistente: sem chave=[401 {"error":"unauthorized"}] corpo inválido=[422 {"error":"invalid_request"}] corpo válido=[404 {"error":"event_not_available"}]`
  - `rascunho:` igual à de cima;
  - `cancelado:` igual à de cima;
  - `esgotado: sem chave=[401 {"error":"unauthorized"}] corpo inválido=[422 {"error":"invalid_request"}] corpo válido=[409 {"error":"sold_out"}]`

  E `ingressos ES|EC|ED: 1|0|0`.
- **Evidência a registrar:** saída completa.

### CT-F04-08: `GET /api/partner/tickets/{ticketId}` mostra o ingresso com os cinco status da API e o `checkedIn`; inexistente → `404 ticket_not_found`

- **Verifica:** CA-F04-04 (R09)
- **Passos:** (~10 s; o contrato não depende da F05 nem da F07: check-in, estorno e cancelamento do ingresso são simulados no banco, com as transições que os triggers da F01 aceitam)
  ```bash
  E8=$(criar_evento "Consulta API $RUN" 2031-04-07T20:00 10 100,00); publicar "$E8" >/dev/null
  comprar_api "$E8" conf.$RUN@exemplo.test    4000000000000001 >/dev/null; T8C=$(tid); C8C=$(code)
  comprar_api "$E8" recusa.$RUN@exemplo.test  4000000000000002 >/dev/null; T8D=$(tid)
  comprar_api "$E8" estorno.$RUN@exemplo.test 4000000000000001 >/dev/null; T8R=$(tid)
  comprar_api "$E8" cancela.$RUN@exemplo.test 4000000000000003 >/dev/null; T8X=$(tid)
  comprar_api "$E8" pende.$RUN@exemplo.test   4000000000000003 >/dev/null; T8P=$(tid)
  echo "logo após a compra: $(ingresso_api "$T8C") $(cat "$J/t.json")"
  echo "chaves: $(chaves "$J/t.json")"
  json "$J/t.json" "select j->>'ticketId' = '$T8C', j->>'code' = '$C8C', j->>'eventId' = '$E8', j->>'status', jsonb_typeof(j->'checkedIn'), j->>'checkedIn' from doc"
  sleep 6
  echo "6 s depois: 0001=$(status_api "$T8C") 0002=$(status_api "$T8D") 0003=$(status_api "$T8P")"
  sql "update tickets set checked_in_at = now() where id = '$T8C' and status = 'CONFIRMED'"
  sql "update tickets set status = 'REFUNDED' where id = '$T8R' and status = 'CONFIRMED'"
  sql "update tickets set status = 'CANCELLED' where id = '$T8X' and status = 'PENDING'"
  for t in "$T8C" "$T8D" "$T8R" "$T8X" "$T8P"; do echo "$t: $(ingresso_api "$t") $(cat "$J/t.json")"; done
  echo "inexistente: $(resumo "$(chamar "$KEY" GET /api/partner/tickets/tkt_naoexis)")"
  echo "id em formato qualquer: $(resumo "$(chamar "$KEY" GET /api/partner/tickets/qualquer-coisa)")"
  ```
- **Resultado esperado:**
  - `logo após a compra: 200 {…}` e `chaves: checkedIn,code,eventId,status,ticketId` (exatamente essas cinco);
  - `t|t|t|pending|boolean|false`;
  - `6 s depois: 0001=confirmed 0002=declined 0003=pending`;
  - três vezes `UPDATE 1`;
  - nas cinco linhas, `200` e um JSON com o `ticketId` da linha, o `code` da compra, `eventId` = `<E8>` e, nesta ordem:
    - `<T8C>`: `"status":"confirmed"`, `"checkedIn":true` (o check-in não muda o status);
    - `<T8D>`: `"declined"`, `false`;
    - `<T8R>`: `"refunded"`, `false`;
    - `<T8X>`: `"cancelled"`, `false`;
    - `<T8P>`: `"pending"`, `false`;
  - `inexistente: 404 {"error":"ticket_not_found"} | application/json | set-cookie=0 location=0`;
  - `id em formato qualquer: 404 {"error":"ticket_not_found"} | application/json | set-cookie=0 location=0`.
- **Evidência a registrar:** saída completa.

### CT-F04-09: Compra pela API com cartão `0004`: `202 pending`, vaga ocupada, recusa entre 30 e 40 s e vaga de volta; esgotado → `409` na API e "Ingressos esgotados" na vitrine

- **Verifica:** CX-06 (R05, R06, R07, R08)
- **Passos:** (~50 s; a vitrine é consultada sem login, como visitante)
  ```bash
  E9=$(criar_evento "Recusa lenta API $RUN" 2031-04-08T20:00 1 80,00); publicar "$E9" >/dev/null; echo "E9=$E9"
  echo "availableSeats antes: $(vagas_api "$E9")"
  echo "compra 0004: $(comprar_api "$E9" lenta.$RUN@exemplo.test 4000000000000004) $(cat "$J/r.json")"; T0=$(date +%s); T9=$(tid)
  echo "availableSeats depois: $(vagas_api "$E9") | ingresso: $(status_api "$T9")"
  echo "outra compra, evento esgotado: $(comprar_api "$E9" outra.$RUN@exemplo.test 4000000000000001) $(cat "$J/r.json")"
  curl -s "$WEB/eventos/$E9" | tr '\n' ' ' > "$J/e9.html"
  echo "vitrine, página do evento: $(role sold-out < "$J/e9.html") | formulário: $(grep -c 'data-role="purchase-form"' "$J/e9.html")"
  echo "vitrine, item da lista: $(curl -s "$WEB/" | linhas | grep "data-event-id=\"$E9\"" | role sold-out)"
  espera_ate "$T0" 25; echo "25 s: ingresso=$(status_api "$T9") availableSeats=$(vagas_api "$E9")"
  espera_ate "$T0" 45; echo "45 s: ingresso=$(status_api "$T9") availableSeats=$(vagas_api "$E9")"
  curl -s "$WEB/eventos/$E9" | tr '\n' ' ' > "$J/e9.html"
  echo "vitrine depois: formulário=$(grep -c 'data-role="purchase-form"' "$J/e9.html") esgotado=$(grep -c 'data-role="sold-out"' "$J/e9.html") vagas=$(col available-seats < "$J/e9.html")"
  echo "nova compra na vaga que voltou: $(comprar_api "$E9" volta.$RUN@exemplo.test 4000000000000001)"
  sql "select t.card_last4, t.status, round(extract(epoch from (j.processed_at - t.created_at))::numeric, 2)
       from tickets t join payment_jobs j on j.ticket_id = t.id where t.id = '$T9'"
  ```
- **Resultado esperado:**
  - `availableSeats antes: 1`;
  - `compra 0004: 202 {"ticketId":"tkt_…","code":"…","status":"pending"}` (chaves em qualquer ordem);
  - `availableSeats depois: 0 | ingresso: pending`;
  - `outra compra, evento esgotado: 409 {"error":"sold_out"}`;
  - `vitrine, página do evento: Ingressos esgotados | formulário: 0` e `vitrine, item da lista: Ingressos esgotados`;
  - `25 s: ingresso=pending availableSeats=0`;
  - `45 s: ingresso=declined availableSeats=1`;
  - `vitrine depois: formulário=1 esgotado=0 vagas=1`;
  - `nova compra na vaga que voltou: 202`;
  - na consulta, `0004|DECLINED|x`, com `x` (segundos entre a compra e a resposta aplicada) **entre 30,0 e 40,0**.
- **Evidência a registrar:** saída completa.

### CT-F04-10: 30 compras simultâneas pela API num evento de lotação 5 → exatamente 5 × `202` e 25 × `409` (duas rodadas); ingresso da vitrine consultado pela API

- **Verifica:** CX-07 (R07, R09), CA-F04-04
- **Passos:** (`xargs -P 30` dispara as 30 requisições juntas; `--max-time 30` faz uma requisição presa aparecer como `000`)
  ```bash
  for rodada in 1 2; do
    E10=$(criar_evento "Pico API $RUN-$rodada" 2031-04-09T20:00 5 50,00); publicar "$E10" >/dev/null
    echo "rodada $rodada ($E10):"
    seq 30 | xargs -P 30 -I{} curl -s -o /dev/null --max-time 30 -w '%{http_code} %{time_total}\n' \
        -H "X-Api-Key: $KEY" -H 'Content-Type: application/json' \
        --data '{"buyerEmail":"pico.{}@exemplo.test","cardNumber":"4000000000000001"}' \
        "$API/api/partner/events/$E10/purchases" > "$J/pico-$rodada.txt"
    cut -d' ' -f1 "$J/pico-$rodada.txt" | sort | uniq -c
    echo "maior tempo de resposta: $(cut -d' ' -f2 "$J/pico-$rodada.txt" | sort -n | tail -n 1) s"
    sql "select count(*), count(*) filter (where status in ('PENDING', 'CONFIRMED')),
                count(*) filter (where channel = 'PARTNER_API' and participant_id is null), count(distinct code)
         from tickets where event_id = '$E10'"
    echo "availableSeats: $(vagas_api "$E10")"
  done
  EV10=$(criar_evento "Vitrine para API $RUN" 2031-04-10T20:00 2 100,00); publicar "$EV10" >/dev/null
  R10=$(postar "$J/s" "/eventos/$EV10/comprar" cardNumber=4000000000000003); echo "compra na vitrine: $R10"
  TV=$(echo "$R10" | sed -n 's#.*[?&]compra=\(tkt_[a-z0-9]*\).*#\1#p'); echo "TV=$TV"
  CV=$(curl -s -b "$J/s" "$WEB/meus-ingressos" | linhas | grep "data-ticket-id=\"$TV\"" | col code); echo "código em Meus ingressos: $CV"
  echo "API: $(ingresso_api "$TV") $(cat "$J/t.json")"
  json "$J/t.json" "select j->>'ticketId' = '$TV', j->>'code' = '$CV', j->>'eventId' = '$EV10', j->>'status', j->>'checkedIn' from doc"
  sql "select channel, participant_id is not null from tickets where id = '$TV'"
  ```
- **Resultado esperado:**
  - em **cada** rodada: `5 202` e `25 409`, nenhum outro status (nenhum `000`, `5xx` ou `401`);
  - `maior tempo de resposta` abaixo de 10 s (as 30 requisições resolvem em segundos, sem timeout);
  - consulta `5|5|5|5` (só 5 ingressos criados, todos ocupando vaga, todos da API sem conta, códigos distintos);
  - `availableSeats: 0`;
  - `compra na vitrine: 302 /meus-ingressos?compra=tkt_…`; `TV=tkt_…`; `código em Meus ingressos:` com 8 caracteres;
  - `API: 200 {…}` com o `ticketId` `<TV>`, o mesmo código, `eventId` `<EV10>`, `"status":"pending"` e `"checkedIn":false`;
  - `t|t|t|pending|false`;
  - `STOREFRONT|t` (é um ingresso da vitrine, de conta de participante, consultado pela API).
- **Evidência a registrar:** saída completa das duas rodadas e da consulta.

### CT-F04-11: Gates verdes com os testes automatizados da F04

- **Verifica:** CA-F04-01 a CA-F04-06, CX-05, CX-06, CX-07 (cobertura automatizada; ver seção 10 da spec)
- **Passos:**
  ```bash
  ./scripts/gates.sh 2>&1 | tee "$J/gates.log"; echo "código de saída: ${PIPESTATUS[0]}"
  grep -E 'Tests run:.*br\.com\.catraca\.partner\.' "$J/gates.log"
  ```
- **Resultado esperado:** `código de saída: 0`; há linhas `Tests run: …, Failures: 0, Errors: 0` para, no mínimo, estas classes do pacote `br.com.catraca.partner`: `PartnerPropertiesTest`, `PartnerApiKeyFilterTest`, `PartnerEventResponseTest`, `PartnerPurchaseRequestTest`, `PartnerTicketResponseTest`, `web.PartnerSecurityIntegrationTest`, `web.PartnerEventsApiIntegrationTest`, `web.PartnerPurchaseApiIntegrationTest`, `web.PartnerTicketsApiIntegrationTest`, `web.PartnerApiErrorsIntegrationTest` e `web.PartnerPurchaseHttpConcurrencyTest`.
- **Evidência a registrar:** trecho do log com o resumo dos testes da F04 e o código de saída.

### CT-F04-12: O script de aceitação da F04 passa pelo agregador, contra o ambiente no modo padrão

- **Verifica:** CA-F04-01 a CA-F04-06, CX-05, CX-06, CX-07 (critérios com o produto no ar e tempos reais, automatizados em `scripts/aceitacao/F04.sh`; ver seção 10 da spec)
- **Passos:** (~90 s; o ambiente continua o mesmo subido por `./scripts/up.sh`)
  ```bash
  git ls-files -s scripts/aceitacao/F04.sh
  ./scripts/aceitacao.sh F04 2>&1 | tee "$J/aceitacao.log"; echo "código de saída: ${PIPESTATUS[0]}"
  echo "itens ok: $(grep -cE '^ok CT-F04-(0[1-9]|10) ' "$J/aceitacao.log") | falhas: $(grep -c '^FALHA' "$J/aceitacao.log")"
  ```
- **Resultado esperado:** a linha do `git ls-files` começa com `100755` (bit de execução commitado); a saída tem `== F04 ==`, uma linha `ok` para cada item de `CT-F04-01` a `CT-F04-10`, `F04: 10 ok, 0 falhas` e `aceitação: 1 scripts ok`; `código de saída: 0`; `itens ok: 10 | falhas: 0`.
- **Evidência a registrar:** saída completa do agregador e o código de saída.

Ao final: `rm -rf "$J"` e `./scripts/down.sh`.

## 3. Mapeamento critério → itens

| Critério do PRD | Itens do contrato |
| --------------- | ----------------- |
| CA-F04-01 | CT-F04-03, CT-F04-04, CT-F04-11, CT-F04-12 |
| CA-F04-02 | CT-F04-05, CT-F04-02, CT-F04-11, CT-F04-12 |
| CA-F04-03 | CT-F04-06, CT-F04-07, CT-F04-04, CT-F04-01, CT-F04-11, CT-F04-12 |
| CA-F04-04 | CT-F04-08, CT-F04-10, CT-F04-11, CT-F04-12 |
| CA-F04-05 | CT-F04-01, CT-F04-02, CT-F04-07, CT-F04-11, CT-F04-12 |
| CA-F04-06 | CT-F04-05, CT-F04-11, CT-F04-12 |
| CX-05     | CT-F04-04, CT-F04-11, CT-F04-12 |
| CX-06     | CT-F04-09, CT-F04-11, CT-F04-12 |
| CX-07     | CT-F04-10, CT-F04-11, CT-F04-12 |

## 4. Fora deste contrato

- **Cancelamento real** do evento e seus efeitos na API (o evento some da listagem, a compra responde `404 event_not_available`, a consulta mostra `refunded` e `cancelled`): CX-14, no contrato da F07. Aqui o cancelamento só é simulado pelo banco (CT-F04-07 e CT-F04-08).
- **Check-in real** de ingressos comprados pela API: CX-09, no contrato da F05. Aqui o check-in só é simulado pelo banco (CT-F04-08).
- **Vendas da API no painel:** CX-11 e CA-F06-03, no contrato da F06; caminho real no contrato da F07 (CX-16).
- **Troca da chave por `PARTNER_API_KEY`** e recusa de chave vazia na subida: cobertas nos gates (`PartnerPropertiesTest`, CT-F04-11). O compose da F01 não repassa a variável, e o contrato roda no modo padrão, com a chave do README.
- **Resposta `500 internal_error`** a erro inesperado e precedência do advice da API sobre advices globais: cobertas nos gates (`web.PartnerApiErrorsIntegrationTest`, CT-F04-11), porque exigem provocar uma falha interna.
- **Premissa de dimensionamento** (pool Hikari, timeout de conexão e threads do Tomcat lidos da configuração efetiva): coberta nos gates (`web.PartnerPurchaseHttpConcurrencyTest`, CT-F04-11). Aqui o efeito é medido pelo tempo das rodadas do CT-F04-10.
- **Fluxo de aceitação completo** (`scripts/aceitacao.sh` com todos os scripts, CI-01): no contrato da F07.
