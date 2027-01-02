#!/usr/bin/env bash
# Aceitação da F06 no host: CT-F06-01 a CT-F06-07 do contrato, contra o ambiente no ar no modo
# padrão (tempos reais do gateway simulado). Uma linha "ok CT-F06-NN <título>" ou
# "FALHA CT-F06-NN: <detalhe>" por item; sai com código diferente de 0 se algum falhar.
# O painel é lido só na seção secao-painel da página de gestão, pelos ids da spec.
# Check-in, vendas da API e cancelamento são simulados com psql, só com transições que os triggers
# da F01 aceitam: vale com F04, F05 e F07 presentes ou não.
# A compra lenta do CT-F06-05 (cartão 0003, 31–38 s) roda enquanto os itens 02, 03 e 06 são
# verificados; total ~1 min. Pode rodar mais de uma vez contra o mesmo ambiente (sufixo único).
# Precisa de: ambiente subido com ./scripts/up.sh, bash, curl, awk, sed, grep e docker compose.
set -euo pipefail
cd "$(dirname "$0")/../.."

WEB=${BASE_URL:-http://localhost:${APP_PORT:-8080}}
BASE_URL=$WEB
export BASE_URL

RUN="$(date +%s)$$"                                # sufixo único desta execução
FUTURO="$(($(date +%Y) + 1))-12-05T21:00"          # sempre no futuro, sem date -d/-v

J=$(mktemp -d "${TMPDIR:-/tmp}/catraca-f06.XXXXXX")
trap 'rm -rf "$J"' EXIT
A=$J/a; B=$J/b; P=$J/p; V=$J/v                     # organizador A, organizador B, participante, visitante
: > "$V"                                           # o visitante nunca faz login

oks=0
falhas=0
ok() { echo "ok $1 $2"; oks=$((oks + 1)); }
falha() { echo "FALHA $1: $2"; falhas=$((falhas + 1)); }
resumo() { echo "F06: $oks ok, $falhas falhas"; }
uma_linha() { tr '\n' ' ' < "$1" | sed 's/  */ /g; s/ *$//'; }
juntar() { tr '\n' ' ' | sed 's/ *$//'; }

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

confere() { # confere RÓTULO OBTIDO ESPERADO
  [ "$2" = "$3" ] && return 0
  echo "$1: obtido '$2', esperado '$3'"
  return 1
}

# ---------------------------------------------------------------- ajudantes do contrato (seção 1.1)
login() { ./scripts/login.sh "$2" "$3" "$1" > /dev/null; } # login JAR EMAIL SENHA
# postar JAR CAMINHO [campo=valor ...] → "STATUS DESTINO" (DESTINO sem o prefixo $WEB; vazio sem redirect)
postar() {
  local jar=$1
  ./scripts/post.sh "$@" > "$jar.out" || true
  echo "$(sed -n '1s/^HTTP \([0-9]*\).*/\1/p' "$jar.out") $(sed -n '2s/^Location:[[:space:]]*//p' "$jar.out" \
    | tr -d '\r' | sed "s#^$WEB##")" | sed 's/ *$//'
}
# abrir JAR CAMINHO → "STATUS DESTINO"; corpo em JAR.html
abrir() {
  curl -s -o "$1.html" -b "$1" -c "$1" -w '%{http_code} %{redirect_url}\n' "$WEB$2" | sed "s#$WEB##; s/ *\$//"
}
# valor JAR ID: texto do elemento com esse id na última página aberta com o JAR
valor() { tr '\n' ' ' < "$1.html" | sed -n "s#.*id=\"$2\"[^>]*>\([^<]*\)<.*#\1#p" | sed 's/^ *//; s/ *$//'; }
# secao JAR: só a seção do painel da última página aberta com o JAR
secao() { sed -n '/id="secao-painel"/,/<\/section>/p' "$1.html"; }
# painel JAR EVT: abre a página de gestão e imprime o status HTTP e os seis valores do painel
painel() {
  local st
  st=$(abrir "$1" "/organizador/eventos/$2" | cut -d' ' -f1)
  secao "$1" > "$1.painel.html"                   # os valores vêm só da seção do painel
  echo "HTTP=$st confirmados=$(valor "$1.painel" painel-confirmados) pendentes=$(valor "$1.painel" painel-pendentes)" \
       "checkins=$(valor "$1.painel" painel-checkins) vagas=$(valor "$1.painel" painel-vagas-disponiveis)" \
       "receita=$(valor "$1.painel" painel-receita) estornados=$(valor "$1.painel" painel-estornados)"
}
# rotulos JAR: rótulos (<dt>) da seção do painel, na ordem, separados por |
rotulos() { secao "$1" | grep -o '<dt>[^<]*</dt>' | sed -e 's#<dt>##' -e 's#</dt>##' | paste -sd '|' -; }
conta() { grep -c -e "$@" || true; } # conta PADRÃO [-e PADRÃO ...] (lê stdin): linhas com algum padrão

criar_evento() { # criar_evento JAR NOME LOTACAO PRECO → evt_... (vazio se não for 302)
  postar "$1" /organizador/eventos "name=$2" "startsAt=$FUTURO" "venue=Bar do Painel" "capacity=$3" "price=$4" \
    | sed -n 's#^302 /organizador/eventos/\(evt_[a-z0-9]*\)$#\1#p'
}
publicar() { postar "$A" "/organizador/eventos/$1/publicar"; }
evento_a_venda() { # evento_a_venda NOME LOTACAO PRECO → evt_... publicado pelo organizador A (vazio se falhar)
  local evt
  evt=$(criar_evento "$A" "$@")
  [ -n "$evt" ] || return 0
  [ "$(publicar "$evt")" = "302 /organizador/eventos/$evt" ] && echo "$evt"
  return 0
}
editar_evento() { # editar_evento EVT NOME LOTACAO PRECO → "STATUS DESTINO"
  postar "$A" "/organizador/eventos/$1/editar" "name=$2" "startsAt=$FUTURO" "venue=Bar do Painel" \
    "capacity=$3" "price=$4"
}

comprar() { postar "$P" "/eventos/$1/comprar" "cardNumber=$2"; }          # comprar EVT CARTAO → "STATUS DESTINO"
tkt() { sed -n 's#.*[?&]compra=\(tkt_[A-Za-z0-9]*\).*#\1#p'; }            # id do ingresso no destino
linhas() { tr '\n' ' ' | awk '{ gsub(/<\/(li|tr)>/, "&\n"); print }'; }    # um <li>/<tr> por linha
vagas_vitrine() {
  curl -s "$WEB/" | linhas | grep "data-event-id=\"$1\"" \
    | sed -n 's#.*data-col="available-seats"[^>]*>\([^<]*\)<.*#\1#p' | sed 's/^ *//; s/ *$//'
}
na_vitrine() { curl -s "$WEB/" | linhas | conta "data-event-id=\"$1\""; }

sql() { docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At -c "$1"; }
# aguardar TKT STATUS [SEGUNDOS=10]: espera o ingresso chegar ao status; imprime "TKT STATUS_FINAL"
aguardar() {
  local i s=""
  for i in $(seq 1 "${3:-10}"); do
    s=$(sql "SELECT status FROM tickets WHERE id = '$1'" || true)
    [ "$s" = "$2" ] && break
    sleep 1
  done
  echo "$1 $s"
}
# estado EVT: ingressos do evento por status, canal, check-in e preço gravado (verdade do banco), numa linha
estado() {
  sql "SELECT status, channel, checked_in_at IS NOT NULL, price_cents, count(*) FROM tickets
       WHERE event_id = '$1' GROUP BY 1, 2, 3, 4 ORDER BY 1, 2, 3, 4" | juntar
}
# vagas_sql EVT: R05 calculada direto no banco
vagas_sql() {
  sql "SELECT CASE WHEN e.status = 'CANCELLED' THEN 0
              ELSE e.capacity - count(t.id) FILTER (WHERE t.status IN ('PENDING', 'CONFIRMED')) END
       FROM events e LEFT JOIN tickets t ON t.event_id = e.id WHERE e.id = '$1' GROUP BY e.id"
}
# checkin_sql TKT: simula o check-in da F05 (só em CONFIRMED)
checkin_sql() { sql "UPDATE tickets SET checked_in_at = now() WHERE id = '$1' AND status = 'CONFIRMED'"; }
# cancelar_sql EVT: simula o cancelamento da F07, numa transação; imprime as respostas numa linha
cancelar_sql() {
  sql "BEGIN;
       UPDATE events SET status = 'CANCELLED', cancelled_at = now() WHERE id = '$1' AND status = 'PUBLISHED';
       UPDATE tickets SET status = 'REFUNDED' WHERE event_id = '$1' AND status = 'CONFIRMED';
       UPDATE tickets SET status = 'CANCELLED' WHERE event_id = '$1' AND status = 'PENDING';
       COMMIT;" | juntar
}
# venda_api EVT STATUS PRECO_CENTAVOS CHECKIN(sim|nao): simula uma venda da F04 (canal PARTNER_API, sem conta).
# Id tkt_ + 8 [a-z0-9] e código no alfabeto de shared.Ids, como os ingressos reais.
aleatorio() { LC_ALL=C tr -dc "$1" < /dev/urandom 2> /dev/null | head -c "$2" || true; }
venda_api() {
  local id code ck=NULL
  id="tkt_$(aleatorio 'a-z0-9' 8)"
  code=$(aleatorio 'A-HJ-NP-Z2-9' 8)
  [ "$4" = sim ] && ck="now()"
  sql "INSERT INTO tickets (id, event_id, code, status, price_cents, channel, participant_id,
                            buyer_email, card_last4, checked_in_at, created_at)
       VALUES ('$id', '$1', '$code', '$2', $3, 'PARTNER_API', NULL, 'parceiro.$RUN@exemplo.test', '0001', $ck, now())"
}

# ---------------------------------------------------------------- 0: pré-condições
if ! curl -s --max-time 5 "$WEB/actuator/health" 2> /dev/null | grep -q '"status":"UP"'; then
  falha CT-F06-01 "ambiente fora do ar em $WEB (rode ./scripts/up.sh)"
  resumo
  exit 1
fi
preparar() {
  login "$A" organizador.a@catraca.test catraca123 || { echo "login do organizador A falhou"; return 1; }
  login "$B" organizador.b@catraca.test catraca123 || { echo "login do organizador B falhou"; return 1; }
  login "$P" participante@catraca.test catraca123 || { echo "login do participante falhou"; return 1; }
}
if ! preparar > "$J/detalhe" 2>&1; then
  falha CT-F06-01 "preparação: $(uma_linha "$J/detalhe")"
  resumo
  exit 1
fi

# ---------------------------------------------------------------- CT-F06-01
item_01() {
  local id vazio="confirmados=0 pendentes=0 checkins=0 vagas=4 receita=R\$ 0,00 estornados=0"
  E1=$(criar_evento "$A" "Painel vazio $RUN" 4 50,00)
  [ -n "$E1" ] || { echo "criação do evento não respondeu 302"; return 1; }
  confere "painel do rascunho" "$(painel "$A" "$E1")" "HTTP=200 $vazio" || return 1
  confere "seções do painel" "$(conta 'id="secao-painel"' < "$A.html")" 1 || return 1
  confere "título" "$(secao "$A" | conta '<h2>Painel</h2>')" 1 || return 1
  confere "rótulos" "$(rotulos "$A")" "Confirmados|Pendentes|Check-ins|Vagas disponíveis|Receita|Estornados" \
    || return 1
  for id in confirmados pendentes checkins vagas-disponiveis receita estornados; do
    confere "painel-$id" "$(conta "id=\"painel-$id\"" < "$A.html")" 1 || return 1
  done
  confere "publicar" "$(publicar "$E1")" "302 /organizador/eventos/$E1" || return 1
  confere "painel do publicado" "$(painel "$A" "$E1")" "HTTP=200 $vazio" || return 1
  confere "resumo da F02" "vagas=$(valor "$A" evento-vagas-disponiveis) preço=$(valor "$A" evento-preco)" \
    "vagas=4 preço=R\$ 50,00" || return 1
}
roda CT-F06-01 "painel na página de gestão do próprio evento, com os seis indicadores" item_01

# ---------------------------------------------------------------- CT-F06-04 (antes: o CT-F06-05 continua nele)
item_04() {
  E4=$(evento_a_venda "Painel CX11 $RUN" 2 100,00)
  [ -n "$E4" ] || { echo "evento do item não publicado"; return 1; }
  K1=$(comprar "$E4" 4000000000000001 | tkt)
  K2=$(comprar "$E4" 4000000000000002 | tkt)
  [ -n "$K1" ] && [ -n "$K2" ] || { echo "compras 0001/0002 não aceitas"; return 1; }
  confere "K1" "$(aguardar "$K1" CONFIRMED)" "$K1 CONFIRMED" || return 1
  confere "K2" "$(aguardar "$K2" DECLINED)" "$K2 DECLINED" || return 1
  confere "painel 1" "$(painel "$A" "$E4")" \
    "HTTP=200 confirmados=1 pendentes=0 checkins=0 vagas=1 receita=R\$ 100,00 estornados=0" || return 1
  K3=$(comprar "$E4" 4000000000000001 | tkt)
  [ -n "$K3" ] || { echo "compra K3 não aceita"; return 1; }
  confere "K3" "$(aguardar "$K3" CONFIRMED)" "$K3 CONFIRMED" || return 1
  confere "painel 2" "$(painel "$A" "$E4")" \
    "HTTP=200 confirmados=2 pendentes=0 checkins=0 vagas=0 receita=R\$ 200,00 estornados=0" || return 1
  confere "editar (150,00 e lotação 3)" "$(editar_evento "$E4" "Painel CX11 $RUN" 3 150,00)" \
    "302 /organizador/eventos/$E4" || return 1
  confere "painel depois da edição" "$(painel "$A" "$E4")" \
    "HTTP=200 confirmados=2 pendentes=0 checkins=0 vagas=1 receita=R\$ 200,00 estornados=0" || return 1
  K4=$(comprar "$E4" 4000000000000001 | tkt)
  [ -n "$K4" ] || { echo "compra K4 não aceita"; return 1; }
  confere "K4" "$(aguardar "$K4" CONFIRMED)" "$K4 CONFIRMED" || return 1
  confere "painel final" "$(painel "$A" "$E4")" \
    "HTTP=200 confirmados=3 pendentes=0 checkins=0 vagas=0 receita=R\$ 350,00 estornados=0" || return 1
  confere "preço atual do evento" "$(valor "$A" evento-preco)" "R\$ 150,00" || return 1
  confere "banco" "$(sql "SELECT status, price_cents, count(*) FROM tickets WHERE event_id = '$E4'
                          GROUP BY 1, 2 ORDER BY 1, 2" | juntar)" \
    "CONFIRMED|10000|2 CONFIRMED|15000|1 DECLINED|10000|1" || return 1
}
E4=""
roda CT-F06-04 "receita com o preço vigente em cada compra (CX-11)" item_04

# ---------------------------------------------------------------- CT-F06-05, primeira parte: compra lenta
D05=""
inicio_05() {
  [ -n "${K4:-}" ] && [ "$(sql "SELECT count(*) FROM tickets WHERE event_id = '$E4' AND status = 'CONFIRMED'")" = 3 ] \
    || { echo "depende do CT-F06-04 (evento com 3 confirmados)"; return 1; }
  confere "lotação 4" "$(editar_evento "$E4" "Painel CX11 $RUN" 4 150,00)" "302 /organizador/eventos/$E4" || return 1
  L2=$(comprar "$E4" 4000000000000003 | tkt)
  [ -n "$L2" ] || { echo "compra 0003 não aceita"; return 1; }
  confere "L2 logo após a compra" "$(sql "SELECT status FROM tickets WHERE id = '$L2'")" PENDING || return 1
  confere "painel com o cartão lento em andamento" "$(painel "$A" "$E4")" \
    "HTTP=200 confirmados=3 pendentes=1 checkins=0 vagas=0 receita=R\$ 350,00 estornados=0" || return 1
}
inicio_05 > "$J/detalhe" 2>&1 || D05=$(uma_linha "$J/detalhe")

# ---------------------------------------------------------------- CT-F06-02
item_02() {
  E2=$(evento_a_venda "Painel status $RUN" 5 80,00)
  [ -n "$E2" ] || { echo "evento do item não publicado"; return 1; }
  C1=$(comprar "$E2" 4000000000000001 | tkt)
  C2=$(comprar "$E2" 4000000000000001 | tkt)
  C3=$(comprar "$E2" 4000000000000001 | tkt)
  R1=$(comprar "$E2" 4000000000000002 | tkt)
  L1=$(comprar "$E2" 4000000000000003 | tkt)
  [ -n "$C1" ] && [ -n "$C2" ] && [ -n "$C3" ] && [ -n "$R1" ] && [ -n "$L1" ] \
    || { echo "compras não aceitas: '$C1' '$C2' '$C3' '$R1' '$L1'"; return 1; }
  confere "C1" "$(aguardar "$C1" CONFIRMED)" "$C1 CONFIRMED" || return 1
  confere "C2" "$(aguardar "$C2" CONFIRMED)" "$C2 CONFIRMED" || return 1
  confere "C3" "$(aguardar "$C3" CONFIRMED)" "$C3 CONFIRMED" || return 1
  confere "R1" "$(aguardar "$R1" DECLINED)" "$R1 DECLINED" || return 1
  confere "check-in de C1" "$(checkin_sql "$C1")" "UPDATE 1" || return 1
  confere "banco antes do estorno" "$(estado "$E2")" \
    "CONFIRMED|STOREFRONT|f|8000|2 CONFIRMED|STOREFRONT|t|8000|1 DECLINED|STOREFRONT|f|8000|1 PENDING|STOREFRONT|f|8000|1" \
    || return 1
  confere "painel antes do estorno" "$(painel "$A" "$E2")" \
    "HTTP=200 confirmados=3 pendentes=1 checkins=1 vagas=1 receita=R\$ 240,00 estornados=0" || return 1
  confere "cancelamento simulado" "$(cancelar_sql "$E2")" "BEGIN UPDATE 1 UPDATE 3 UPDATE 1 COMMIT" || return 1
  confere "banco depois do estorno" "$(estado "$E2")" \
    "CANCELLED|STOREFRONT|f|8000|1 DECLINED|STOREFRONT|f|8000|1 REFUNDED|STOREFRONT|f|8000|2 REFUNDED|STOREFRONT|t|8000|1" \
    || return 1
  confere "painel depois do estorno" "$(painel "$A" "$E2")" \
    "HTTP=200 confirmados=0 pendentes=0 checkins=0 vagas=0 receita=R\$ 0,00 estornados=3" || return 1
}
roda CT-F06-02 "definições de R12 com ingressos em todos os status, antes e depois do estorno" item_02

# ---------------------------------------------------------------- CT-F06-03
item_03() {
  E3=$(evento_a_venda "Painel canais $RUN" 6 100,00)
  [ -n "$E3" ] || { echo "evento do item não publicado"; return 1; }
  S1=$(comprar "$E3" 4000000000000001 | tkt)
  S2=$(comprar "$E3" 4000000000000001 | tkt)
  [ -n "$S1" ] && [ -n "$S2" ] || { echo "compras da vitrine não aceitas"; return 1; }
  confere "S1" "$(aguardar "$S1" CONFIRMED)" "$S1 CONFIRMED" || return 1
  confere "S2" "$(aguardar "$S2" CONFIRMED)" "$S2 CONFIRMED" || return 1
  confere "venda da API confirmada com check-in" "$(venda_api "$E3" CONFIRMED 10000 sim)" "INSERT 0 1" || return 1
  confere "venda da API pendente" "$(venda_api "$E3" PENDING 10000 nao)" "INSERT 0 1" || return 1
  confere "banco" "$(estado "$E3")" \
    "CONFIRMED|PARTNER_API|t|10000|1 CONFIRMED|STOREFRONT|f|10000|2 PENDING|PARTNER_API|f|10000|1" || return 1
  confere "painel" "$(painel "$A" "$E3")" \
    "HTTP=200 confirmados=3 pendentes=1 checkins=1 vagas=2 receita=R\$ 300,00 estornados=0" || return 1
}
roda CT-F06-03 "o painel soma as vendas da vitrine e da API" item_03

# ---------------------------------------------------------------- CT-F06-06
item_06() {
  E6=$(evento_a_venda "Painel vagas $RUN" 3 20,00)
  [ -n "$E6" ] || { echo "evento do item não publicado"; return 1; }
  V1=$(comprar "$E6" 4000000000000001 | tkt)
  V2=$(comprar "$E6" 4000000000000003 | tkt)
  [ -n "$V1" ] && [ -n "$V2" ] || { echo "compras 0001/0003 não aceitas"; return 1; }
  confere "V1" "$(aguardar "$V1" CONFIRMED)" "$V1 CONFIRMED" || return 1
  confere "painel" "$(painel "$A" "$E6")" \
    "HTTP=200 confirmados=1 pendentes=1 checkins=0 vagas=1 receita=R\$ 20,00 estornados=0" || return 1
  confere "vagas" "painel=$(valor "$A" painel-vagas-disponiveis) resumo=$(valor "$A" evento-vagas-disponiveis) vitrine=$(vagas_vitrine "$E6") banco=$(vagas_sql "$E6")" \
    "painel=1 resumo=1 vitrine=1 banco=1" || return 1
  confere "cancelamento simulado" "$(cancelar_sql "$E6")" "BEGIN UPDATE 1 UPDATE 1 UPDATE 1 COMMIT" || return 1
  confere "painel do cancelado" "$(painel "$A" "$E6")" \
    "HTTP=200 confirmados=0 pendentes=0 checkins=0 vagas=0 receita=R\$ 0,00 estornados=1" || return 1
  confere "vagas do cancelado" "painel=$(valor "$A" painel-vagas-disponiveis) resumo=$(valor "$A" evento-vagas-disponiveis) banco=$(vagas_sql "$E6") | na vitrine: $(na_vitrine "$E6")" \
    "painel=0 resumo=0 banco=0 | na vitrine: 0" || return 1
}
roda CT-F06-06 "vagas disponíveis do painel batem com o cálculo de vagas" item_06

# ---------------------------------------------------------------- CT-F06-05, segunda parte
item_05() {
  confere "L2" "$(aguardar "$L2" CONFIRMED 45)" "$L2 CONFIRMED" || return 1
  confere "painel depois da resposta" "$(painel "$A" "$E4")" \
    "HTTP=200 confirmados=4 pendentes=0 checkins=0 vagas=0 receita=R\$ 500,00 estornados=0" || return 1
}
if [ -n "$D05" ]; then
  falha CT-F06-05 "$D05"
else
  roda CT-F06-05 "com um cartão lento em andamento, Pendentes conta 1 (CX-11)" item_05
fi

# ---------------------------------------------------------------- CT-F06-07
item_07() {
  [ -n "$E4" ] || { echo "depende do evento do CT-F06-04"; return 1; }
  confere "A" "$(painel "$A" "$E4")" \
    "HTTP=200 confirmados=4 pendentes=0 checkins=0 vagas=0 receita=R\$ 500,00 estornados=0" || return 1
  confere "A: seção" "$(conta 'id="secao-painel"' < "$A.html")" 1 || return 1
  confere "B" "$(abrir "$B" "/organizador/eventos/$E4")" 404 || return 1
  confere "B vê" "não encontrado=$(grep -cF 'Evento não encontrado.' "$B.html" || true) painel=$(conta 'painel-' -e 'secao-painel' -e '<dt>Receita</dt>' -e '500,00' -e 'Painel CX11' < "$B.html")" \
    "não encontrado=1 painel=0" || return 1
  EB=$(criar_evento "$B" "Painel de B $RUN" 2 10,00)
  [ -n "$EB" ] || { echo "criação do evento de B não respondeu 302"; return 1; }
  confere "painel de B" "$(painel "$B" "$EB")" \
    "HTTP=200 confirmados=0 pendentes=0 checkins=0 vagas=2 receita=R\$ 0,00 estornados=0" || return 1
  confere "P" "$(abrir "$P" "/organizador/eventos/$E4") | painel=$(conta 'painel-' -e 'secao-painel' < "$P.html")" \
    "403 | painel=0" || return 1
  confere "V" "$(abrir "$V" "/organizador/eventos/$E4") | painel=$(conta 'painel-' -e 'secao-painel' < "$V.html")" \
    "302 /entrar | painel=0" || return 1
}
roda CT-F06-07 "só o organizador dono vê o painel do evento" item_07

resumo
[ "$falhas" -eq 0 ]
