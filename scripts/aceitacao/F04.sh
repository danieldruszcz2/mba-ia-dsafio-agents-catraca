#!/usr/bin/env bash
# Aceitação da F04 no host: CT-F04-01 a CT-F04-10 do contrato, contra o ambiente no ar no modo
# padrão (tempos reais do gateway simulado). Uma linha "ok CT-F04-NN <título>" ou
# "FALHA CT-F04-NN: <detalhe>" por item (todos rodam, mesmo depois de uma falha); termina com
# "F04: N ok, M falhas" e sai com código diferente de 0 se algum falhar.
# A compra lenta do CT-F04-09 (cartão 0004, recusa em 31–38 s) é disparada primeiro; total ~1 min.
# Precisa de: ambiente subido com ./scripts/up.sh, bash, curl, awk, sed e docker compose (JSON lido
# pelo PostgreSQL do serviço db, sem jq). Cria os próprios eventos: pode rodar mais de uma vez.
set -euo pipefail
cd "$(dirname "$0")/../.."

WEB=${BASE_URL:-http://localhost:${APP_PORT:-8080}}
API=$WEB
BASE_URL=$WEB
export BASE_URL
KEY=catraca-parceiro-demo

RUN="$(date +%s)$$"                                # sufixo único desta execução
ANO=$(($(date +%Y) + 4))                           # datas sempre no futuro, sem date -d/-v

J=$(mktemp -d "${TMPDIR:-/tmp}/catraca-f04.XXXXXX")
trap 'rm -rf "$J"' EXIT

oks=0
falhas=0
ok() { echo "ok $1 $2"; oks=$((oks + 1)); }
falha() { echo "FALHA $1: $2"; falhas=$((falhas + 1)); }
resumo_final() { echo "F04: $oks ok, $falhas falhas"; }
uma_linha() { tr '\n' ' ' < "$1" | sed 's/  */ /g; s/ *$//'; }

# roda ID TÍTULO FUNÇÃO: a função imprime o motivo e retorna 1 na primeira divergência.
roda() {
  local id=$1 titulo=$2
  shift 2
  if "$@" > "$J/detalhe" 2>&1; then
    ok "$id" "$titulo"
  else
    falha "$id" "$(uma_linha "$J/detalhe")"
  fi
}

# ---------------------------------------------------------------- conferências
confere() { # confere RÓTULO OBTIDO ESPERADO
  [ "$2" = "$3" ] && return 0
  echo "$1: obtido '$2', esperado '$3'"
  return 1
}
comeca() { # comeca RÓTULO TEXTO PREFIXO
  case "$2" in "$3"*) return 0 ;; esac
  echo "$1: obtido '$(printf '%s' "$2" | cut -c1-300)', esperado começando com '$3'"
  return 1
}
entre() { # entre RÓTULO VALOR MIN MAX (decimais com ponto)
  if awk -v x="$2" -v a="$3" -v b="$4" 'BEGIN { exit !(x != "" && x + 0 >= a + 0 && x + 0 <= b + 0) }'; then
    return 0
  fi
  echo "$1: '$2' fora de [$3, $4]"
  return 1
}

# ---------------------------------------------------------------- ajudantes do contrato (seção 1.1)
login() { ./scripts/login.sh "$2" "$3" "$1" > /dev/null; } # login JAR EMAIL SENHA
# postar JAR CAMINHO [campo=valor ...] → "STATUS DESTINO" (DESTINO sem o prefixo $WEB; vazio sem redirect)
postar() {
  local jar=$1
  ./scripts/post.sh "$@" | tr -d '\r' > "$jar.out" || true
  echo "$(sed -n '1s/^HTTP //p' "$jar.out") $(sed -n '2s/^Location:[[:space:]]*//p' "$jar.out" \
    | sed "s#^$WEB##")" | sed 's/ *$//'
}
# criar_evento NOME INICIO LOTACAO PRECO → evt_... (vazio se a resposta não for 302 para a gestão)
criar_evento() {
  postar "$J/org" /organizador/eventos "name=$1" "startsAt=$2" "venue=Bar da API" "capacity=$3" "price=$4" \
    | sed -n 's#^302 .*/organizador/eventos/\(evt_[a-z0-9]\{8\}\)$#\1#p'
}
publicar() { postar "$J/org" "/organizador/eventos/$1/publicar"; }
# evento_a_venda NOME INICIO LOTACAO PRECO → evt_... publicado (vazio se falhar)
evento_a_venda() {
  local evt
  evt=$(criar_evento "$@")
  [ -n "$evt" ] || return 0
  [ "$(publicar "$evt")" = "302 /organizador/eventos/$evt" ] && echo "$evt"
  return 0
}

sql() { docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At -c "$1"; }
# json ARQUIVO "CONSULTA": roda a CONSULTA com o JSON do ARQUIVO disponível como j (jsonb) na CTE doc
json() {
  { printf 'with doc as (select $json$'; cat "$1"; printf '$json$::jsonb as j)\n'; printf '%s;\n' "$2"; } \
    | docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At
}
# chaves ARQUIVO: chaves do objeto JSON do arquivo, em ordem alfabética, separadas por vírgula
chaves() { json "$1" "select string_agg(k, ',' order by k collate \"C\") from doc, jsonb_object_keys(j) k"; }

# chamar CHAVE MÉTODO CAMINHO [opções do curl ...]: CHAVE "-" = sem o cabeçalho X-Api-Key.
# Imprime o status; corpo em $J/r.json e cabeçalhos em $J/r.h.
chamar() {
  local k=$1 m=$2 p=$3
  shift 3
  if [ "$k" = - ]; then
    curl -s -D "$J/r.h" -o "$J/r.json" -w '%{http_code}' -X "$m" ${1+"$@"} "$API$p"
  else
    curl -s -D "$J/r.h" -o "$J/r.json" -w '%{http_code}' -X "$m" -H "X-Api-Key: $k" ${1+"$@"} "$API$p"
  fi
}
# Content-Type da última chamada; um ";charset=UTF-8" (aceito pelo contrato) é normalizado
tipo() {
  grep -i '^content-type:' "$J/r.h" | tr -d '\r' | sed 's/^[^:]*:[[:space:]]*//' \
    | sed 's/;[[:space:]]*[Cc][Hh][Aa][Rr][Ss][Ee][Tt]=[Uu][Tt][Ff]-8$//'
}
cab() { grep -ci "^$1:" "$J/r.h" || true; }       # quantas vezes o cabeçalho veio
# resumo STATUS: "STATUS CORPO(até 120 bytes) | CONTENT-TYPE | set-cookie=N location=N" da última chamada
resumo() { echo "$1 $(head -c 120 "$J/r.json") | $(tipo) | set-cookie=$(cab set-cookie) location=$(cab location)"; }
# comprar_api EVT EMAIL CARTAO [CHAVE]: compra pela API com corpo JSON; imprime o status
comprar_api() {
  chamar "${4:-$KEY}" POST "/api/partner/events/$1/purchases" -H 'Content-Type: application/json' \
    --data "{\"buyerEmail\":\"$2\",\"cardNumber\":\"$3\"}"
}
# pedir EVT CORPO [CHAVE]: compra com o corpo JSON dado; imprime "STATUS CORPO_DA_RESPOSTA"
pedir() {
  echo "$(chamar "${3:-$KEY}" POST "/api/partner/events/$1/purchases" -H 'Content-Type: application/json' \
    --data "$2") $(cat "$J/r.json")"
}
tid() { sed -n 's/.*"ticketId":"\([^"]*\)".*/\1/p' "$J/r.json"; }   # ticketId da última resposta
code() { sed -n 's/.*"code":"\([^"]*\)".*/\1/p' "$J/r.json"; }       # code da última resposta
lista() { curl -s -o "$J/lista.json" -w '%{http_code}' -H "X-Api-Key: $KEY" "$API/api/partner/events"; }
na_lista() {
  lista > /dev/null
  json "$J/lista.json" "select count(*) from doc, jsonb_array_elements(j) e where e->>'id' = '$1'"
}
vagas_api() {
  lista > /dev/null
  json "$J/lista.json" "select e->>'availableSeats' from doc, jsonb_array_elements(j) e where e->>'id' = '$1'"
}
ingresso_api() { curl -s -o "$J/t.json" -w '%{http_code}' -H "X-Api-Key: $KEY" "$API/api/partner/tickets/$1"; }
status_api() { ingresso_api "$1" > /dev/null; sed -n 's/.*"status":"\([^"]*\)".*/\1/p' "$J/t.json"; }
checkin_api() { sed -n 's/.*"checkedIn":\([a-z]*\).*/\1/p' "$J/t.json"; }

# Vitrine (ganchos data-* da F03)
linhas() { tr '\n' ' ' | awk '{ gsub(/<\/(li|tr)>/, "&\n"); print }'; }
col() { sed -n "s#.*data-col=\"$1\"[^>]*>\([^<]*\)<.*#\1#p" | sed 's/^ *//; s/ *$//'; }
role() { sed -n "s#.*data-role=\"$1\"[^>]*>\([^<]*\)<.*#\1#p" | sed 's/^ *//; s/ *$//'; }
conta() { grep -c "$1" || true; }                  # conta PADRÃO (lê stdin): linhas com o padrão, 0 sem erro

# espera_ate INICIO SEGUNDOS: dorme até INICIO + SEGUNDOS (INICIO em segundos desde a época)
espera_ate() {
  local s=$(($1 + $2 - $(date +%s)))
  if [ "$s" -gt 0 ]; then sleep "$s"; fi
}

U401='401 {"error":"unauthorized"} | application/json | set-cookie=0 location=0'
VALIDO='{"buyerEmail":"ana@example.com","cardNumber":"4000000000000001"}'

# ---------------------------------------------------------------- 0: pré-condições e preparação (seção 1.2)
if ! curl -s --max-time 5 "$WEB/actuator/health" 2> /dev/null | grep -q '"status":"UP"'; then
  falha CT-F04-01 "ambiente fora do ar em $WEB (rode ./scripts/up.sh)"
  resumo_final
  exit 1
fi
preparar() {
  login "$J/org" organizador.a@catraca.test catraca123 || { echo "login do organizador A falhou"; return 1; }
  login "$J/s" participante@catraca.test catraca123 || { echo "login do participante da seed falhou"; return 1; }
  EV=$(evento_a_venda "Jazz no Porão $RUN" "$ANO-03-10T21:00" 3 123,45)
  [ -n "$EV" ] || { echo "não foi possível criar e publicar o evento EV"; return 1; }
}
if ! preparar > "$J/detalhe" 2>&1; then
  falha CT-F04-01 "preparação: $(uma_linha "$J/detalhe")"
  resumo_final
  exit 1
fi

# ---------------------------------------------------------------- CT-F04-09 (início): compra lenta primeiro
D09=""
T0=$(date +%s)
inicio_09() {
  local r
  E9=$(evento_a_venda "Recusa lenta API $RUN" "$ANO-04-08T20:00" 1 80,00)
  [ -n "$E9" ] || { echo "evento E9 não publicado"; return 1; }
  confere "availableSeats antes" "$(vagas_api "$E9")" 1 || return 1
  r=$(comprar_api "$E9" "lenta.$RUN@exemplo.test" 4000000000000004)
  T0=$(date +%s)
  T9=$(tid)
  confere "compra 0004: status" "$r" 202 || return 1
  confere "compra 0004: chaves" "$(chaves "$J/r.json")" "code,status,ticketId" || return 1
  confere "compra 0004: status do corpo" "$(json "$J/r.json" "select j->>'status' from doc")" pending || return 1
  confere "availableSeats depois | ingresso" "$(vagas_api "$E9") | $(status_api "$T9")" "0 | pending" || return 1
  confere "outra compra, evento esgotado" "$(pedir "$E9" "{\"buyerEmail\":\"outra.$RUN@exemplo.test\",\"cardNumber\":\"4000000000000001\"}")" \
    '409 {"error":"sold_out"}' || return 1
  curl -s "$WEB/eventos/$E9" | tr '\n' ' ' > "$J/e9.html"
  confere "vitrine, página do evento" "$(role sold-out < "$J/e9.html") | formulário: $(conta 'data-role="purchase-form"' < "$J/e9.html")" \
    "Ingressos esgotados | formulário: 0" || return 1
  confere "vitrine, item da lista" "$(curl -s "$WEB/" | linhas | grep "data-event-id=\"$E9\"" | role sold-out)" \
    "Ingressos esgotados" || return 1
}
inicio_09 > "$J/detalhe" 2>&1 || D09=$(uma_linha "$J/detalhe")

# ---------------------------------------------------------------- CT-F04-01
item_01() {
  local antes k c x
  antes=$(sql "select count(*) from tickets where event_id = '$EV'")
  for k in - VAZIA errada CATRACA-PARCEIRO-DEMO catraca-parceiro-dem catraca-parceiro-demo0; do
    if [ "$k" = VAZIA ]; then c=-; x='-HX-Api-Key;'; else c=$k; x=; fi # VAZIA = cabeçalho presente e vazio
    confere "[chave: $k] GET events" "$(resumo "$(chamar "$c" GET /api/partner/events $x)")" "$U401" || return 1
    confere "[chave: $k] POST purchases" "$(resumo "$(chamar "$c" POST "/api/partner/events/$EV/purchases" $x \
      -H 'Content-Type: application/json' --data "$VALIDO")")" "$U401" || return 1
    confere "[chave: $k] GET tickets" "$(resumo "$(chamar "$c" GET /api/partner/tickets/tkt_naoexis $x)")" \
      "$U401" || return 1
    confere "[chave: $k] rota inexistente" "$(resumo "$(chamar "$c" GET /api/partner/rota-inexistente $x)")" \
      "$U401" || return 1
  done
  confere "sem chave, corpo inválido, evento inexistente" "$(resumo "$(chamar - POST \
    /api/partner/events/evt_00000000/purchases -H 'Content-Type: text/plain' --data 'x')")" "$U401" || return 1
  confere "ingressos criados em EV" "$(($(sql "select count(*) from tickets where event_id = '$EV'") - antes))" 0 \
    || return 1
}
roda CT-F04-01 "sem chave ou com chave inválida, toda rota responde 401, antes de qualquer outra verificação" item_01

# ---------------------------------------------------------------- CT-F04-02
item_02() {
  local r
  r=$(resumo "$(chamar "$KEY" GET /api/partner/events)")
  comeca "lista com chave" "$r" '200 [{' || return 1
  confere "lista com chave: cabeçalhos" "${r##* | }" "set-cookie=0 location=0" || return 1
  confere "lista com chave: tipo" "$(tipo)" application/json || return 1
  r=$(comprar_api "$EV" "cadeia.$RUN@exemplo.test" 4000000000000001)
  confere "compra com chave, sem cookie e sem CSRF: status" "$r" 202 || return 1
  confere "compra: chaves" "$(chaves "$J/r.json")" "code,status,ticketId" || return 1
  confere "compra: status|ticketId|code" "$(json "$J/r.json" "select j->>'status', j->>'ticketId' ~ '^tkt_[a-z0-9]{8}\$',
    j->>'code' ~ '^[A-HJ-NP-Z2-9]{8}\$' from doc")" "pending|t|t" || return 1
  confere "compra: tipo e cabeçalhos" "$(tipo) set-cookie=$(cab set-cookie) location=$(cab location)" \
    "application/json set-cookie=0 location=0" || return 1
  confere "rota inexistente com chave" "$(resumo "$(chamar "$KEY" GET /api/partner/rota-inexistente)")" \
    '404 {"error":"not_found"} | application/json | set-cookie=0 location=0' || return 1
  confere "método não suportado com chave" "$(resumo "$(chamar "$KEY" DELETE /api/partner/events)")" \
    '404 {"error":"not_found"} | application/json | set-cookie=0 location=0' || return 1
  r=$(resumo "$(chamar "$KEY" GET /api/partner/events -H 'Accept: text/html')")
  comeca "lista pedindo HTML" "$r" '200 [{' || return 1
  confere "lista pedindo HTML: tipo" "$(tipo)" application/json || return 1
  confere "área do organizador com X-Api-Key" "$(curl -s -o /dev/null -w '%{http_code} %{redirect_url}' \
    -H "X-Api-Key: $KEY" "$WEB/organizador/eventos" | sed "s#$WEB##")" "302 /entrar" || return 1
  confere "Meus ingressos com X-Api-Key" "$(curl -s -o /dev/null -w '%{http_code} %{redirect_url}' \
    -H "X-Api-Key: $KEY" "$WEB/meus-ingressos" | sed "s#$WEB##")" "302 /entrar" || return 1
  confere "vitrine sem chave" "$(curl -s -o /dev/null -w '%{http_code}' "$WEB/")" 200 || return 1
}
roda CT-F04-02 "cadeia própria: sem CSRF, sem sessão, sem redirecionamento e sem efeito fora de /api/partner/**" item_02

# ---------------------------------------------------------------- CT-F04-03
item_03() {
  local e3a e3b
  e3a=$(evento_a_venda "Ordem B $RUN" "$ANO-03-10T22:00" 7 80,00)
  e3b=$(evento_a_venda "Ordem A $RUN" "$ANO-03-09T19:30" 4 50,00)
  [ -n "$e3a" ] && [ -n "$e3b" ] || { echo "eventos do item não publicados (E3A=$e3a E3B=$e3b)"; return 1; }
  confere "GET" "$(chamar "$KEY" GET /api/partner/events) | $(tipo)" "200 | application/json" || return 1
  confere "tipo do documento | itens = publicados no banco" "$(json "$J/r.json" "select jsonb_typeof(j),
    jsonb_array_length(j) = (select count(*) from events where status = 'PUBLISHED') from doc")" "array|t" || return 1
  confere "chaves fora do contrato | tipo errado | startsAt fora do formato | id fora do formato" \
    "$(json "$J/r.json" "select
      count(*) filter (where (select string_agg(k, ',' order by k collate \"C\") from jsonb_object_keys(e) k)
                             <> 'availableSeats,id,name,priceCents,startsAt'),
      count(*) filter (where jsonb_typeof(e->'id') <> 'string' or jsonb_typeof(e->'name') <> 'string'
                          or jsonb_typeof(e->'startsAt') <> 'string' or jsonb_typeof(e->'priceCents') <> 'number'
                          or jsonb_typeof(e->'availableSeats') <> 'number'),
      count(*) filter (where e->>'startsAt' !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}[+-][0-9]{2}:[0-9]{2}\$'),
      count(*) filter (where e->>'id' !~ '^evt_[a-z0-9]{8}\$')
    from doc, jsonb_array_elements(j) e")" "0|0|0|0" || return 1
  confere "itens fora de ordem de startsAt" "$(json "$J/r.json" "select count(*) from (select (e->>'startsAt')::timestamptz s,
    lag((e->>'startsAt')::timestamptz) over (order by n) p from doc, jsonb_array_elements(j) with ordinality x(e, n)) t
    where p > s")" 0 || return 1
  confere "eventos do item, na ordem da lista" "$(json "$J/r.json" "select e->>'id' = '$e3b', e->>'name', e->>'startsAt',
    e->>'priceCents', e->>'availableSeats' from doc, jsonb_array_elements(j) with ordinality x(e, n)
    where e->>'id' in ('$e3a', '$e3b') order by n" | tr '\n' ';')" \
    "t|Ordem A $RUN|$ANO-03-09T19:30:00-03:00|5000|4;f|Ordem B $RUN|$ANO-03-10T22:00:00-03:00|8000|7;" || return 1
  confere "eventos desta execução diferentes do banco (R05)" "$(json "$J/r.json" "select count(*)
    from doc, jsonb_array_elements(j) e, events ev
    where ev.id = e->>'id' and ev.name like '% $RUN%' and ((e->>'priceCents')::bigint <> ev.price_cents
      or e->>'name' <> ev.name or (e->>'availableSeats')::int <> ev.capacity - (select count(*) from tickets t
      where t.event_id = ev.id and t.status in ('PENDING', 'CONFIRMED')))")" 0 || return 1
  confere "EV (3 lugares, 1 compra no CT-F04-02)" "$(vagas_api "$EV")" 2 || return 1
}
roda CT-F04-03 "GET /api/partner/events lista os eventos à venda com os campos do contrato, startsAt com fuso e em ordem" item_03

# ---------------------------------------------------------------- CT-F04-04
item_04() {
  local e4
  e4=$(criar_evento "Rascunho API $RUN" "$ANO-04-01T20:00" 6 99,90)
  [ -n "$e4" ] || { echo "criação do rascunho não respondeu 302"; return 1; }
  confere "rascunho na lista" "$(na_lista "$e4")" 0 || return 1
  confere "compra no rascunho" "$(resumo "$(comprar_api "$e4" "rascunho.$RUN@exemplo.test" 4000000000000001)")" \
    '404 {"error":"event_not_available"} | application/json | set-cookie=0 location=0' || return 1
  confere "publicar" "$(publicar "$e4")" "302 /organizador/eventos/$e4" || return 1
  confere "publicado na lista" "$(na_lista "$e4")" 1 || return 1
  confere "item publicado" "$(json "$J/lista.json" "select e->>'name', e->>'startsAt', e->>'priceCents',
    e->>'availableSeats' from doc, jsonb_array_elements(j) e where e->>'id' = '$e4'")" \
    "Rascunho API $RUN|$ANO-04-01T20:00:00-03:00|9990|6" || return 1
  confere "ingressos de E4" "$(sql "select count(*) from tickets where event_id = '$e4'")" 0 || return 1
}
roda CT-F04-04 "rascunho fora da listagem e sem venda; publicado com priceCents = preço × 100 e vagas = lotação" item_04

# ---------------------------------------------------------------- CT-F04-05
item_05() {
  local e5 r t5 c5 tempo
  e5=$(evento_a_venda "Compra API $RUN" "$ANO-04-02T20:00" 3 100,00)
  [ -n "$e5" ] || { echo "evento do item não publicado"; return 1; }
  confere "vagas antes" "$(vagas_api "$e5")" 3 || return 1
  r=$(curl -s -D "$J/r.h" -o "$J/r.json" -w '%{http_code} %{time_total}' -H "X-Api-Key: $KEY" \
    -H 'Content-Type: application/json' \
    --data '{"buyerEmail":"participante@catraca.test","cardNumber":"4000000000000003","origem":"parceiro-x"}' \
    "$API/api/partner/events/$e5/purchases")
  confere "resposta: status" "${r%% *}" 202 || return 1
  tempo=${r#* }
  entre "resposta: tempo (s)" "$tempo" 0 1.999 || return 1
  confere "resposta: tipo" "$(tipo)" application/json || return 1
  t5=$(tid)
  c5=$(code)
  confere "chaves" "$(chaves "$J/r.json")" "code,status,ticketId" || return 1
  confere "status|ticketId|code" "$(json "$J/r.json" "select j->>'status', j->>'ticketId' ~ '^tkt_[a-z0-9]{8}\$',
    j->>'code' ~ '^[A-HJ-NP-Z2-9]{8}\$' from doc")" "pending|t|t" || return 1
  confere "vagas depois" "$(vagas_api "$e5")" 2 || return 1
  confere "ingresso no banco" "$(sql "select status, channel, participant_id is null, buyer_email, card_last4,
    code = '$c5', price_cents from tickets where id = '$t5'")" \
    "PENDING|PARTNER_API|t|participante@catraca.test|0003|t|10000" || return 1
  confere "Meus ingressos do participante da seed" "$(curl -s -o "$J/mi.html" -w '%{http_code}' -b "$J/s" -c "$J/s" \
    "$WEB/meus-ingressos") | linhas com T5: $(conta "$t5" < "$J/mi.html")" "200 | linhas com T5: 0" || return 1
  confere "compras da API ligadas a participante" "$(sql "select count(*) from tickets where channel = 'PARTNER_API'
    and participant_id is not null")" 0 || return 1
}
roda CT-F04-05 "compra válida responde 202 pendente sem esperar o gateway e não fica ligada a conta de participante" item_05

# ---------------------------------------------------------------- CT-F04-09 (meio): ainda pendente aos 25 s
M09=""
meio_09() {
  local passados
  [ -z "$D09" ] || return 0
  passados=$(($(date +%s) - T0))
  if [ "$passados" -gt 29 ]; then
    echo "verificação dos 25 s chegou atrasada ($passados s depois da compra)"
    return 1
  fi
  espera_ate "$T0" 25
  confere "25 s: ingresso | availableSeats" "$(status_api "$T9") | $(vagas_api "$E9")" "pending | 0" || return 1
}
meio_09 > "$J/detalhe" 2>&1 || M09=$(uma_linha "$J/detalhe")

# ---------------------------------------------------------------- CT-F04-06
item_06() {
  local e6 caso fmt corpo ct
  e6=$(evento_a_venda "Corpo invalido $RUN" "$ANO-04-03T20:00" 5 100,00)
  [ -n "$e6" ] || { echo "evento do item não publicado"; return 1; }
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
      json) ct='Content-Type: application/json' ;;
      texto) ct='Content-Type: text/plain' ;;
      form) ct='Content-Type: application/x-www-form-urlencoded' ;;
      nenhum) ct='Content-Type:' ;; # remove o cabeçalho que o curl poria
    esac
    confere "$caso" "$(chamar "$KEY" POST "/api/partner/events/$e6/purchases" -H "$ct" --data-binary "$corpo") \
$(cat "$J/r.json") | $(tipo)" '422 {"error":"invalid_request"} | application/json' || return 1
  done < "$J/casos.txt"
  confere "casos conferidos" "$(wc -l < "$J/casos.txt" | tr -d ' ')" 18 || return 1
  confere "ingressos de E6 | vagas" "$(sql "select count(*) from tickets where event_id = '$e6'") | $(vagas_api "$e6")" \
    "0 | 5" || return 1
  confere "controle, corpo válido no mesmo evento" "$(comprar_api "$e6" "controle.$RUN@exemplo.test" \
    4000000000000001)" 202 || return 1
}
roda CT-F04-06 "corpo inválido responde 422 invalid_request sem criar ingresso" item_06

# ---------------------------------------------------------------- CT-F04-07
item_07() {
  local es ec ed inv val alvo e nome esperado
  es=$(evento_a_venda "Esgotado API $RUN" "$ANO-04-04T20:00" 1 100,00)
  [ -n "$es" ] || { echo "evento esgotado não publicado"; return 1; }
  confere "ocupa a única vaga de ES" "$(comprar_api "$es" "unica.$RUN@exemplo.test" 4000000000000001)" 202 \
    || return 1
  ec=$(evento_a_venda "Cancelado API $RUN" "$ANO-04-05T20:00" 5 100,00)
  [ -n "$ec" ] || { echo "evento a cancelar não publicado"; return 1; }
  confere "cancelamento simulado" "$(sql "update events set status = 'CANCELLED', cancelled_at = now()
    where id = '$ec'")" "UPDATE 1" || return 1
  ed=$(criar_evento "Rascunho ordem $RUN" "$ANO-04-06T20:00" 5 100,00)
  [ -n "$ed" ] || { echo "rascunho não criado"; return 1; }
  confere "status" "$(sql "select string_agg(status, ',' order by id = '$es' desc, id = '$ec' desc) from events
    where id in ('$es', '$ec', '$ed')")" "PUBLISHED,CANCELLED,DRAFT" || return 1
  inv='{"buyerEmail":"ana@example.com","cardNumber":"123"}'
  val='{"buyerEmail":"ana@example.com","cardNumber":"4000000000000001"}'
  for alvo in "evt_00000000 inexistente" "$ed rascunho" "$ec cancelado" "$es esgotado"; do
    e=${alvo%% *}
    nome=${alvo#* }
    if [ "$nome" = esgotado ]; then esperado='409 {"error":"sold_out"}'; else esperado='404 {"error":"event_not_available"}'; fi
    confere "$nome" "sem chave=[$(pedir "$e" "$inv" -)] corpo inválido=[$(pedir "$e" "$inv")] corpo válido=[$(pedir "$e" "$val")]" \
      "sem chave=[401 {\"error\":\"unauthorized\"}] corpo inválido=[422 {\"error\":\"invalid_request\"}] corpo válido=[$esperado]" \
      || return 1
  done
  confere "ingressos ES|EC|ED" "$(sql "select (select count(*) from tickets where event_id = '$es'),
    (select count(*) from tickets where event_id = '$ec'), (select count(*) from tickets where event_id = '$ed')")" \
    "1|0|0" || return 1
}
roda CT-F04-07 "ordem dos erros da compra: 401 → 422 → 404 → 409" item_07

# ---------------------------------------------------------------- CT-F04-08
item_08() {
  local e8 t8c c8c t8d t8r t8x t8p t linha esperado
  e8=$(evento_a_venda "Consulta API $RUN" "$ANO-04-07T20:00" 10 100,00)
  [ -n "$e8" ] || { echo "evento do item não publicado"; return 1; }
  comprar_api "$e8" "conf.$RUN@exemplo.test" 4000000000000001 > /dev/null; t8c=$(tid); c8c=$(code)
  comprar_api "$e8" "recusa.$RUN@exemplo.test" 4000000000000002 > /dev/null; t8d=$(tid)
  comprar_api "$e8" "estorno.$RUN@exemplo.test" 4000000000000001 > /dev/null; t8r=$(tid)
  comprar_api "$e8" "cancela.$RUN@exemplo.test" 4000000000000003 > /dev/null; t8x=$(tid)
  comprar_api "$e8" "pende.$RUN@exemplo.test" 4000000000000003 > /dev/null; t8p=$(tid)
  [ -n "$t8c" ] && [ -n "$t8d" ] && [ -n "$t8r" ] && [ -n "$t8x" ] && [ -n "$t8p" ] \
    || { echo "compras do item não aceitas"; return 1; }
  confere "logo após a compra" "$(ingresso_api "$t8c")" 200 || return 1
  confere "chaves" "$(chaves "$J/t.json")" "checkedIn,code,eventId,status,ticketId" || return 1
  confere "campos" "$(json "$J/t.json" "select j->>'ticketId' = '$t8c', j->>'code' = '$c8c', j->>'eventId' = '$e8',
    j->>'status', jsonb_typeof(j->'checkedIn'), j->>'checkedIn' from doc")" "t|t|t|pending|boolean|false" || return 1
  sleep 6
  confere "6 s depois" "0001=$(status_api "$t8c") 0002=$(status_api "$t8d") 0003=$(status_api "$t8p")" \
    "0001=confirmed 0002=declined 0003=pending" || return 1
  confere "check-in simulado" "$(sql "update tickets set checked_in_at = now() where id = '$t8c'
    and status = 'CONFIRMED'")" "UPDATE 1" || return 1
  confere "estorno simulado" "$(sql "update tickets set status = 'REFUNDED' where id = '$t8r'
    and status = 'CONFIRMED'")" "UPDATE 1" || return 1
  confere "cancelamento simulado" "$(sql "update tickets set status = 'CANCELLED' where id = '$t8x'
    and status = 'PENDING'")" "UPDATE 1" || return 1
  for linha in "$t8c confirmed true" "$t8d declined false" "$t8r refunded false" "$t8x cancelled false" \
    "$t8p pending false"; do
    t=${linha%% *}
    esperado=${linha#* }
    confere "$t: HTTP" "$(ingresso_api "$t")" 200 || return 1
    confere "$t: ticketId|code|eventId|status|checkedIn" "$(json "$J/t.json" "select j->>'ticketId',
      j->>'code' = (select code from tickets where id = '$t'), j->>'eventId', j->>'status', j->>'checkedIn' from doc")" \
      "$t|t|$e8|${esperado% *}|${esperado#* }" || return 1
  done
  confere "inexistente" "$(resumo "$(chamar "$KEY" GET /api/partner/tickets/tkt_naoexis)")" \
    '404 {"error":"ticket_not_found"} | application/json | set-cookie=0 location=0' || return 1
  confere "id em formato qualquer" "$(resumo "$(chamar "$KEY" GET /api/partner/tickets/qualquer-coisa)")" \
    '404 {"error":"ticket_not_found"} | application/json | set-cookie=0 location=0' || return 1
}
roda CT-F04-08 "GET /api/partner/tickets/{ticketId} mostra os cinco status e o checkedIn; inexistente → 404" item_08

# ---------------------------------------------------------------- CT-F04-10
item_10() {
  local rodada e10 ev10 r10 tv cv maior
  for rodada in 1 2; do
    e10=$(evento_a_venda "Pico API $RUN-$rodada" "$ANO-04-09T20:00" 5 50,00)
    [ -n "$e10" ] || { echo "evento da rodada $rodada não publicado"; return 1; }
    seq 30 | xargs -P 30 -I{} curl -s -o /dev/null --max-time 30 -w '%{http_code} %{time_total}\n' \
      -H "X-Api-Key: $KEY" -H 'Content-Type: application/json' \
      --data '{"buyerEmail":"pico.{}@exemplo.test","cardNumber":"4000000000000001"}' \
      "$API/api/partner/events/$e10/purchases" > "$J/pico-$rodada.txt" || true
    confere "rodada $rodada: respostas" "$(wc -l < "$J/pico-$rodada.txt" | tr -d ' ')" 30 || return 1
    confere "rodada $rodada: status" "$(cut -d' ' -f1 "$J/pico-$rodada.txt" | sort | uniq -c \
      | awk '{ printf "%s×%s ", $1, $2 }' | sed 's/ *$//')" "5×202 25×409" || return 1
    maior=$(cut -d' ' -f2 "$J/pico-$rodada.txt" | sort -n | tail -n 1)
    entre "rodada $rodada: maior tempo de resposta (s)" "$maior" 0 9.999 || return 1
    confere "rodada $rodada: ingressos|ocupando|da API sem conta|códigos distintos" "$(sql "select count(*),
      count(*) filter (where status in ('PENDING', 'CONFIRMED')),
      count(*) filter (where channel = 'PARTNER_API' and participant_id is null), count(distinct code)
      from tickets where event_id = '$e10'")" "5|5|5|5" || return 1
    confere "rodada $rodada: availableSeats" "$(vagas_api "$e10")" 0 || return 1
  done
  ev10=$(evento_a_venda "Vitrine para API $RUN" "$ANO-04-10T20:00" 2 100,00)
  [ -n "$ev10" ] || { echo "evento da vitrine não publicado"; return 1; }
  r10=$(postar "$J/s" "/eventos/$ev10/comprar" cardNumber=4000000000000003)
  comeca "compra na vitrine" "$r10" "302 /meus-ingressos?compra=tkt_" || return 1
  tv=$(echo "$r10" | sed -n 's#.*[?&]compra=\(tkt_[a-z0-9]*\).*#\1#p')
  cv=$(curl -s -b "$J/s" "$WEB/meus-ingressos" | linhas | grep "data-ticket-id=\"$tv\"" | col code)
  confere "código em Meus ingressos (tamanho)" "${#cv}" 8 || return 1
  confere "API" "$(ingresso_api "$tv")" 200 || return 1
  confere "API: ticketId|code|eventId|status|checkedIn" "$(json "$J/t.json" "select j->>'ticketId' = '$tv',
    j->>'code' = '$cv', j->>'eventId' = '$ev10', j->>'status', j->>'checkedIn' from doc")" "t|t|t|pending|false" \
    || return 1
  confere "canal e conta" "$(sql "select channel, participant_id is not null from tickets where id = '$tv'")" \
    "STOREFRONT|t" || return 1
}
roda CT-F04-10 "30 compras simultâneas pela API em lotação 5: 5 × 202 e 25 × 409 (duas rodadas); ingresso da vitrine consultado" item_10

# ---------------------------------------------------------------- CT-F04-09 (fim): recusa entre 30 e 40 s
fim_09() {
  [ -z "$D09" ] || { echo "$D09"; return 1; }
  [ -z "$M09" ] || { echo "$M09"; return 1; }
  espera_ate "$T0" 45
  confere "45 s: ingresso | availableSeats" "$(status_api "$T9") | $(vagas_api "$E9")" "declined | 1" || return 1
  curl -s "$WEB/eventos/$E9" | tr '\n' ' ' > "$J/e9.html"
  confere "vitrine depois" "formulário=$(conta 'data-role="purchase-form"' < "$J/e9.html") \
esgotado=$(conta 'data-role="sold-out"' < "$J/e9.html") vagas=$(col available-seats < "$J/e9.html")" \
    "formulário=1 esgotado=0 vagas=1" || return 1
  confere "nova compra na vaga que voltou" "$(comprar_api "$E9" "volta.$RUN@exemplo.test" 4000000000000001)" 202 \
    || return 1
  resposta=$(sql "select t.card_last4, t.status, round(extract(epoch from (j.processed_at - t.created_at))::numeric, 2)
    from tickets t join payment_jobs j on j.ticket_id = t.id where t.id = '$T9'")
  confere "final|status" "${resposta%|*}" "0004|DECLINED" || return 1
  entre "segundos entre a compra e a resposta aplicada" "${resposta##*|}" 30.0 40.0 || return 1
}
restante=$((T0 + 45 - $(date +%s)))
if [ "$restante" -gt 0 ] && [ -z "$D09" ] && [ -z "$M09" ]; then
  echo "aguardando ${restante}s pela recusa lenta do gateway (CT-F04-09)"
fi
roda CT-F04-09 "compra 0004 pela API: 202 pendente, vaga ocupada, recusa entre 30 e 40 s e vaga de volta" fim_09

resumo_final
[ "$falhas" -eq 0 ]
