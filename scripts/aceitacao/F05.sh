#!/usr/bin/env bash
# Aceitação da F05 no host: CT-F05-01 a CT-F05-09 do contrato, contra o ambiente no ar no modo
# padrão (tempos reais do gateway simulado). Uma linha "ok CT-F05-NN <título>" ou
# "FALHA CT-F05-NN: <detalhe>" por item; sai com código diferente de 0 se algum falhar.
# Lê só a seção secao-checkin da página de gestão (outras features também entram nela), cria
# ingressos de API pelo banco e simula o cancelamento pelo banco (transições que os triggers aceitam).
# Precisa de: ambiente subido com ./scripts/up.sh, bash, curl, awk, sed, xargs e docker compose.
set -euo pipefail
cd "$(dirname "$0")/../.."
export LC_ALL=C                                    # comparações byte a byte (mensagens com acento)

WEB=${BASE_URL:-http://localhost:${APP_PORT:-8080}}
BASE_URL=$WEB
export BASE_URL

RUN="$(date +%s)$$"                                # sufixo único desta execução
FUTURO="$(($(date +%Y) + 1))-06-15T20:00"          # sempre no futuro, sem date -d/-v
OK_A=4000000000000001                              # aprova em 2–4 s
RECUSA=4000000000000002                            # recusa em 2–4 s
LENTO=4000000000000003                             # aprova em 31–38 s (fica pendente)

J=$(mktemp -d "${TMPDIR:-/tmp}/catraca-f05.XXXXXX")
trap 'rm -rf "$J"' EXIT
: > "$J/v"                                         # visitante: cookie jar que nunca faz login

oks=0
falhas=0
ok() { echo "ok $1 $2"; oks=$((oks + 1)); }
falha() { echo "FALHA $1: $2"; falhas=$((falhas + 1)); }
resumo() { echo "F05: $oks ok, $falhas falhas"; }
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

confere() { # confere RÓTULO OBTIDO ESPERADO
  [ "$2" = "$3" ] && return 0
  echo "$1: obtido '$2', esperado '$3'"
  return 1
}
contem() { # contem RÓTULO TEXTO TRECHO
  case "$2" in *"$3"*) return 0 ;; esac
  echo "$1: sem '$3' em '$(printf '%s' "$2" | cut -c1-300)'"
  return 1
}

# ---------------------------------------------------------------- ajudantes do contrato (seção 1.1)
login() { ./scripts/login.sh "$2" "$3" "$1" > /dev/null; } # login JAR EMAIL SENHA
token() { ./scripts/csrf.sh "$1"; }
# postar JAR CAMINHO [campo=valor ...] → "STATUS DESTINO"; saída inteira do post.sh em JAR.out
postar() {
  local jar=$1
  ./scripts/post.sh "$@" | tr -d '\r' > "$jar.out" || true
  printf '%s %s\n' "$(sed -n '1s/^HTTP \([0-9]*\).*/\1/p' "$jar.out")" \
    "$(sed -n '2s/^Location:[[:space:]]*//p' "$jar.out" | sed "s#^$WEB##")" | sed 's/ *$//'
}
corpo() { sed '1,2d' "$1.out" | tr '\n' ' '; }
# abrir JAR CAMINHO → "STATUS DESTINO"; corpo em JAR.html
abrir() {
  curl -s -o "$1.html" -b "$1" -c "$1" -w '%{http_code} %{redirect_url}\n' "$WEB$2" | sed "s#$WEB##; s/ *\$//"
}
linhas() { tr '\n' ' ' | awk '{ gsub(/<\/(li|tr)>/, "&\n"); print }'; }
col() { sed -n "s#.*data-col=\"$1\"[^>]*>\([^<]*\)<.*#\1#p" | sed 's/^ *//; s/ *$//'; }
secao() {
  tr '\n' ' ' < "$1.html" | sed -n 's#.*\(<section[^>]*id="secao-checkin".*\)#\1#p' | sed 's#</section>.*#</section>#'
}
tem() { secao "$1" | grep -c -- "$2" || true; }    # tem JAR TRECHO → 1 se está na seção de check-in
mensagem() {
  tr '\n' ' ' < "$1.html" | sed -n 's#.*id="checkin-mensagem"[^>]*>\([^<]*\)<.*#\1#p' | sed 's/^ *//; s/ *$//'
}
texto_secao() { secao "$1" | sed 's/<[^>]*>/ /g' | tr -s ' '; }

criar_evento() { # criar_evento JAR NOME LOTACAO → evt_... (vazio se não respondeu 302)
  postar "$1" /organizador/eventos "name=$2" "startsAt=$FUTURO" "venue=Bar do Contrato" "capacity=$3" "price=50,00" \
    | sed -n 's#^302 /organizador/eventos/\(evt_[A-Za-z0-9]*\)$#\1#p'
}
evento() { # evento JAR NOME LOTACAO → evt_... já publicado (vazio se falhar)
  local e
  e=$(criar_evento "$1" "$2" "$3")
  [ -n "$e" ] || return 0
  [ "$(postar "$1" "/organizador/eventos/$e/publicar")" = "302 /organizador/eventos/$e" ] && echo "$e"
  return 0
}

comprar() { # comprar EVT CARTAO → tkt_... (participante da seed)
  postar "$J/p" "/eventos/$1/comprar" "cardNumber=$2" | sed -n 's#.*[?&]compra=\(tkt_[A-Za-z0-9]*\).*#\1#p'
}
ingresso() { curl -s -b "$J/p" "$WEB/meus-ingressos" | linhas | grep "data-ticket-id=\"$1\"" | col "$2" || true; }
codigo() { ingresso "$1" code; }
esperar() { # esperar TKT STATUS → status final (até ~15 s)
  local i s=
  for i in $(seq 30); do
    s=$(ingresso "$1" status)
    [ "$s" = "$2" ] && break
    sleep 0.5
  done
  echo "$s"
}

sql() { docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At -c "$1"; }
estado() { sql "SELECT channel, status, checked_in_at IS NOT NULL FROM tickets WHERE id = '$1'"; }
aleatorio() { # aleatorio ALFABETO → 8 caracteres do alfabeto (sem SIGPIPE com pipefail)
  head -c 1024 /dev/urandom | tr -dc "$1" | cut -c1-8
}
# ingresso_api EVT STATUS → "tkt_... CODIGO": canal PARTNER_API, sem participante, preço vigente do evento.
# Nasce PENDING e vai ao STATUS pela transição que os triggers da F01 permitem, como faria o gateway.
ingresso_api() {
  local id code
  id="tkt_$(aleatorio 'a-z0-9')"
  code=$(aleatorio 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789')
  sql "INSERT INTO tickets (id, event_id, code, status, price_cents, channel, participant_id,
                            buyer_email, card_last4, checked_in_at, created_at)
       SELECT '$id', id, '$code', 'PENDING', price_cents, 'PARTNER_API', NULL,
              'parceiro.$RUN@exemplo.test', '0001', NULL, now()
       FROM events WHERE id = '$1'" > /dev/null
  [ "$2" = PENDING ] || sql "UPDATE tickets SET status = '$2' WHERE id = '$id' AND status = 'PENDING'" > /dev/null
  echo "$id $code"
}

# checkin JAR EVT [CODIGO]: POST do check-in e GET da página de gestão (PRG) → "STATUS DESTINO | mensagem".
# Sem o terceiro argumento, o POST vai sem o campo code.
checkin() {
  local r
  if [ "$#" -ge 3 ]; then
    r=$(postar "$1" "/organizador/eventos/$2/checkin" "code=$3")
  else
    r=$(postar "$1" "/organizador/eventos/$2/checkin")
  fi
  abrir "$1" "/organizador/eventos/$2" > /dev/null
  echo "$r | $(mensagem "$1")"
}

INVALIDO="Ingresso inválido para este evento"
CANCELADO="Evento cancelado"
NAO_CONFIRMADO="Ingresso não confirmado"
JA_UTILIZADO="Ingresso já utilizado"
LIBERADA="Entrada liberada"

# ---------------------------------------------------------------- 1.2: preparação
if ! curl -s --max-time 5 "$WEB/actuator/health" 2> /dev/null | grep -q '"status":"UP"'; then
  falha CT-F05-01 "ambiente fora do ar em $WEB (rode ./scripts/up.sh)"
  resumo
  exit 1
fi
preparar() {
  local t s
  login "$J/a" organizador.a@catraca.test catraca123 || { echo "login do organizador A falhou"; return 1; }
  login "$J/b" organizador.b@catraca.test catraca123 || { echo "login do organizador B falhou"; return 1; }
  login "$J/p" participante@catraca.test catraca123 || { echo "login do participante falhou"; return 1; }
  EA=$(evento "$J/a" "Check-in A $RUN" 20)
  EA2=$(evento "$J/a" "Check-in A2 $RUN" 5)
  EC=$(evento "$J/a" "Check-in cancelado $RUN" 5)
  EB=$(evento "$J/b" "Check-in B $RUN" 5)
  for e in "$EA" "$EA2" "$EC" "$EB"; do
    [ -n "$e" ] || { echo "evento não criado/publicado (EA=$EA EA2=$EA2 EC=$EC EB=$EB)"; return 1; }
  done
  T1=$(comprar "$EA" $OK_A); T5=$(comprar "$EA" $OK_A); T6=$(comprar "$EA" $OK_A)
  K1=$(comprar "$EA" $OK_A); K2=$(comprar "$EA" $OK_A); K3=$(comprar "$EA" $OK_A)
  T2=$(comprar "$EA" $RECUSA); T4=$(comprar "$EA2" $OK_A)
  TC1=$(comprar "$EC" $OK_A); TC2=$(comprar "$EC" $OK_A)
  for t in "$T1" "$T5" "$T6" "$K1" "$K2" "$K3" "$T4" "$TC1" "$TC2"; do
    [ -n "$t" ] || { echo "compra não aceita"; return 1; }
    s=$(esperar "$t" confirmado)
    confere "$t" "$s" confirmado || return 1
  done
  [ -n "$T2" ] || { echo "compra 0002 não aceita"; return 1; }
  confere "$T2" "$(esperar "$T2" recusado)" recusado || return 1
}
if ! preparar > "$J/detalhe" 2>&1; then
  falha CT-F05-01 "preparação: $(uma_linha "$J/detalhe")"
  resumo
  exit 1
fi

# ---------------------------------------------------------------- CT-F05-01
item_01() {
  local ed t
  confere "página de gestão de EA" "$(abrir "$J/a" "/organizador/eventos/$EA")" 200 || return 1
  confere "seção" "$(tem "$J/a" 'id="secao-checkin"')" 1 || return 1
  confere "formulário" "$(tem "$J/a" 'id="checkin-form"')" 1 || return 1
  confere "ação" "$(tem "$J/a" "action=\"/organizador/eventos/$EA/checkin\"")" 1 || return 1
  confere "campo" "$(tem "$J/a" 'name="code"')" 1 || return 1
  confere "token" "$(tem "$J/a" 'name="_csrf"')" 1 || return 1
  confere "mensagem antes do check-in" "$(tem "$J/a" 'id="checkin-mensagem"')" 0 || return 1
  t=$(texto_secao "$J/a")
  contem "texto da seção" "$t" "Check-in" || return 1
  contem "texto da seção" "$t" "Código do ingresso" || return 1
  contem "texto da seção" "$t" "Validar entrada" || return 1
  ed=$(criar_evento "$J/a" "Check-in rascunho $RUN" 5)
  [ -n "$ed" ] || { echo "rascunho não criado"; return 1; }
  confere "página do rascunho" "$(abrir "$J/a" "/organizador/eventos/$ed")" 200 || return 1
  confere "rascunho: seção" "$(tem "$J/a" 'id="secao-checkin"')" 1 || return 1
  confere "rascunho: ação" "$(tem "$J/a" "action=\"/organizador/eventos/$ed/checkin\"")" 1 || return 1
  confere "rascunho: campo" "$(tem "$J/a" 'name="code"')" 1 || return 1
  confere "código de EA no rascunho" "$(checkin "$J/a" "$ed" "$(codigo "$T5")")" \
    "302 /organizador/eventos/$ed | $INVALIDO" || return 1
}
roda CT-F05-01 "a página de gestão do evento tem o campo de check-in por código" item_01

# ---------------------------------------------------------------- CT-F05-02
item_02() {
  local h1
  C1=$(codigo "$T1")
  [ -n "$C1" ] || { echo "código de T1 não encontrado em Meus ingressos"; return 1; }
  confere "antes" "$(estado "$T1")" "STOREFRONT|CONFIRMED|f" || return 1
  confere "1º check-in" "$(checkin "$J/a" "$EA" "$C1")" "302 /organizador/eventos/$EA | $LIBERADA" || return 1
  h1=$(sql "SELECT checked_in_at FROM tickets WHERE id = '$T1'")
  confere "depois" "$(estado "$T1")" "STOREFRONT|CONFIRMED|t" || return 1
  confere "Meus ingressos" "$(ingresso "$T1" status)" confirmado || return 1
  confere "recarregar a página" "$(abrir "$J/a" "/organizador/eventos/$EA")" 200 || return 1
  confere "mensagem ao recarregar" "[$(mensagem "$J/a")]" "[]" || return 1
  confere "2º check-in" "$(checkin "$J/a" "$EA" "$C1")" "302 /organizador/eventos/$EA | $JA_UTILIZADO" || return 1
  confere "depois do 2º" "$(estado "$T1")" "STOREFRONT|CONFIRMED|t" || return 1
  confere "checked_in_at mantido" "$(sql "SELECT checked_in_at FROM tickets WHERE id = '$T1'")" "$h1" || return 1
  confere "check-ins no evento" \
    "$(sql "SELECT count(*) FROM tickets WHERE event_id = '$EA' AND checked_in_at IS NOT NULL")" 1 || return 1
}
roda CT-F05-02 "confirmado: Entrada liberada, depois Ingresso já utilizado, sem mudar o status" item_02

# ---------------------------------------------------------------- CT-F05-03
item_03() {
  local c5min c
  C5=$(codigo "$T5")
  [ -n "$C5" ] || { echo "código de T5 não encontrado"; return 1; }
  c5min=$(printf '%s' "$C5" | tr 'A-Z' 'a-z')
  confere "[  $c5min  ]" "$(checkin "$J/a" "$EA" "  $c5min  ")" "302 /organizador/eventos/$EA | $LIBERADA" || return 1
  confere "estado de T5" "$(estado "$T5")" "STOREFRONT|CONFIRMED|t" || return 1
  confere "[$C5]" "$(checkin "$J/a" "$EA" "$C5")" "302 /organizador/eventos/$EA | $JA_UTILIZADO" || return 1
  for c in "" "   " INEXIST1 "$C5$C5" "$(printf '%s' "$C5" | cut -c1-4) $(printf '%s' "$C5" | cut -c5-8)"; do
    confere "[$c]" "$(checkin "$J/a" "$EA" "$c")" "302 /organizador/eventos/$EA | $INVALIDO" || return 1
  done
  confere "sem o campo code" "$(checkin "$J/a" "$EA")" "302 /organizador/eventos/$EA | $INVALIDO" || return 1
}
roda CT-F05-03 "código normalizado (pontas e minúsculas); vazio ou inexistente é inválido" item_03

# ---------------------------------------------------------------- CT-F05-04
item_04() {
  local t3 c3 c2
  t3=$(comprar "$EA" $LENTO)
  [ -n "$t3" ] || { echo "compra 0003 não aceita"; return 1; }
  c3=$(codigo "$t3")
  confere "T3 status" "$(ingresso "$t3" status)" pendente || return 1
  confere "T3 check-in" "$(checkin "$J/a" "$EA" "$c3")" "302 /organizador/eventos/$EA | $NAO_CONFIRMADO" || return 1
  confere "T3 depois" "$(estado "$t3")" "STOREFRONT|PENDING|f" || return 1
  c2=$(codigo "$T2")
  confere "T2 status" "$(ingresso "$T2" status)" recusado || return 1
  confere "T2 check-in" "$(checkin "$J/a" "$EA" "$c2")" "302 /organizador/eventos/$EA | $NAO_CONFIRMADO" || return 1
  confere "T2 depois" "$(estado "$T2")" "STOREFRONT|DECLINED|f" || return 1
  confere "T2 de novo" "$(checkin "$J/a" "$EA" "$c2")" "302 /organizador/eventos/$EA | $NAO_CONFIRMADO" || return 1
  confere "T3 de novo" "$(checkin "$J/a" "$EA" "$c3")" "302 /organizador/eventos/$EA | $NAO_CONFIRMADO" || return 1
}
roda CT-F05-04 "pendente ou recusado: Ingresso não confirmado, sem marcar o ingresso" item_04

# ---------------------------------------------------------------- CT-F05-05
item_05() {
  local c4
  c4=$(codigo "$T4")
  [ -n "$c4" ] || { echo "código de T4 não encontrado"; return 1; }
  confere "T4 antes" "$(estado "$T4")" "STOREFRONT|CONFIRMED|f" || return 1
  confere "em EA (mesmo organizador)" "$(checkin "$J/a" "$EA" "$c4")" \
    "302 /organizador/eventos/$EA | $INVALIDO" || return 1
  confere "em EB (organizador B)" "$(checkin "$J/b" "$EB" "$c4")" "302 /organizador/eventos/$EB | $INVALIDO" || return 1
  confere "T4 depois das tentativas" "$(estado "$T4")" "STOREFRONT|CONFIRMED|f" || return 1
  confere "no próprio evento EA2" "$(checkin "$J/a" "$EA2" "$c4")" "302 /organizador/eventos/$EA2 | $LIBERADA" || return 1
  [ -n "${C1:-}" ] || { echo "sem o código de T1 (CT-F05-02)"; return 1; }
  confere "código já usado de EA em EA2" "$(checkin "$J/a" "$EA2" "$C1")" \
    "302 /organizador/eventos/$EA2 | $INVALIDO" || return 1
}
roda CT-F05-05 "código de outro evento: Ingresso inválido para este evento" item_05

# ---------------------------------------------------------------- CT-F05-06
item_06() {
  local c6
  c6=$(codigo "$T6")
  [ -n "$c6" ] || { echo "código de T6 não encontrado"; return 1; }
  confere "T6 antes" "$(estado "$T6")" "STOREFRONT|CONFIRMED|f" || return 1
  confere "B POST no evento de A" "$(postar "$J/b" "/organizador/eventos/$EA/checkin" "code=$c6")" 404 || return 1
  confere "'Evento não encontrado.'" "$(corpo "$J/b" | grep -cF 'Evento não encontrado.' || true)" 1 || return 1
  confere "dados do evento ou do ingresso" \
    "$(corpo "$J/b" | grep -c -e "$EA" -e "Check-in A $RUN" -e "$c6" || true)" 0 || return 1
  confere "B POST sem código" "$(postar "$J/b" "/organizador/eventos/$EA/checkin" "code=")" 404 || return 1
  confere "B GET da página de A" "$(abrir "$J/b" "/organizador/eventos/$EA")" 404 || return 1
  confere "seção de check-in para B" "$(grep -c 'secao-checkin' "$J/b.html" || true)" 0 || return 1
  confere "B POST em evento inexistente" \
    "$(postar "$J/b" /organizador/eventos/evt_zzzzzzzz/checkin "code=$c6")" 404 || return 1
  confere "'Evento não encontrado.' (inexistente)" "$(corpo "$J/b" | grep -cF 'Evento não encontrado.' || true)" 1 \
    || return 1
  confere "participante" "$(postar "$J/p" "/organizador/eventos/$EA/checkin" "code=$c6")" 403 || return 1
  confere "visitante" "$(postar "$J/v" "/organizador/eventos/$EA/checkin" "code=$c6")" "302 /entrar" || return 1
  confere "T6 depois das tentativas" "$(estado "$T6")" "STOREFRONT|CONFIRMED|f" || return 1
  confere "A no próprio evento" "$(checkin "$J/a" "$EA" "$c6")" "302 /organizador/eventos/$EA | $LIBERADA" || return 1
}
roda CT-F05-06 "organizador B não faz check-in num evento de A; participante e visitante não acessam" item_06

# ---------------------------------------------------------------- CT-F05-07
item_07() {
  local tc3 c_tc1 c_tc2 c_tc3 st
  tc3=$(comprar "$EC" $LENTO)
  [ -n "$tc3" ] || { echo "compra 0003 em EC não aceita"; return 1; }
  c_tc1=$(codigo "$TC1"); c_tc2=$(codigo "$TC2"); c_tc3=$(codigo "$tc3")
  confere "antes de cancelar, TC2" "$(checkin "$J/a" "$EC" "$c_tc2")" "302 /organizador/eventos/$EC | $LIBERADA" \
    || return 1
  sql "UPDATE events SET status = 'CANCELLED', cancelled_at = now() WHERE id = '$EC' AND status = 'PUBLISHED'" \
    > /dev/null
  confere "status no banco" "$(sql "SELECT status FROM events WHERE id = '$EC'")" CANCELLED || return 1
  confere "página do cancelado" "$(abrir "$J/a" "/organizador/eventos/$EC")" 200 || return 1
  confere "status na página" \
    "$(tr '\n' ' ' < "$J/a.html" | sed -n 's#.*id="evento-status"[^>]*>\([^<]*\)<.*#\1#p')" cancelado || return 1
  confere "seção" "$(tem "$J/a" 'id="secao-checkin"')" 1 || return 1
  confere "ação" "$(tem "$J/a" "action=\"/organizador/eventos/$EC/checkin\"")" 1 || return 1
  confere "campo" "$(tem "$J/a" 'name="code"')" 1 || return 1
  confere "TC1 antes" "$(estado "$TC1")" "STOREFRONT|CONFIRMED|f" || return 1
  confere "confirmado sem check-in (TC1)" "$(checkin "$J/a" "$EC" "$c_tc1")" \
    "302 /organizador/eventos/$EC | $CANCELADO" || return 1
  confere "TC2 antes" "$(estado "$TC2")" "STOREFRONT|CONFIRMED|t" || return 1
  confere "confirmado já usado (TC2)" "$(checkin "$J/a" "$EC" "$c_tc2")" \
    "302 /organizador/eventos/$EC | $CANCELADO" || return 1
  confere "pendente (TC3)" "$(checkin "$J/a" "$EC" "$c_tc3")" "302 /organizador/eventos/$EC | $CANCELADO" || return 1
  [ -n "${C5:-}" ] || { echo "sem o código de T5 (CT-F05-03)"; return 1; }
  confere "código de outro evento (T5, de EA)" "$(checkin "$J/a" "$EC" "$C5")" \
    "302 /organizador/eventos/$EC | $INVALIDO" || return 1
  confere "código inexistente" "$(checkin "$J/a" "$EC" INEXIST1)" "302 /organizador/eventos/$EC | $INVALIDO" || return 1
  confere "TC1 depois" "$(estado "$TC1")" "STOREFRONT|CONFIRMED|f" || return 1
  st=$(estado "$tc3")                              # depois de ~30 s o gateway pode ter confirmado
  case "$st" in "STOREFRONT|PENDING|f" | "STOREFRONT|CONFIRMED|f") ;; *) echo "TC3 depois: '$st'"; return 1 ;; esac
}
roda CT-F05-07 "evento cancelado: o campo continua; código do evento dá Evento cancelado" item_07

# ---------------------------------------------------------------- CT-F05-08
item_08() {
  local ta1 ca1 ta2 ca2 ta3 ca3
  read -r ta1 ca1 <<< "$(ingresso_api "$EA" CONFIRMED)"
  read -r ta2 ca2 <<< "$(ingresso_api "$EA" PENDING)"
  read -r ta3 ca3 <<< "$(ingresso_api "$EA" DECLINED)"
  confere "ingresso de API confirmado" \
    "$(sql "SELECT channel, participant_id IS NULL, status, checked_in_at IS NOT NULL FROM tickets WHERE id = '$ta1'")" \
    "PARTNER_API|t|CONFIRMED|f" || return 1
  confere "ingresso de API pendente" \
    "$(sql "SELECT channel, participant_id IS NULL, status, checked_in_at IS NOT NULL FROM tickets WHERE id = '$ta2'")" \
    "PARTNER_API|t|PENDING|f" || return 1
  confere "ingresso de API recusado" \
    "$(sql "SELECT channel, participant_id IS NULL, status, checked_in_at IS NOT NULL FROM tickets WHERE id = '$ta3'")" \
    "PARTNER_API|t|DECLINED|f" || return 1
  confere "API confirmado" "$(checkin "$J/a" "$EA" "$ca1")" "302 /organizador/eventos/$EA | $LIBERADA" || return 1
  confere "API confirmado de novo" "$(checkin "$J/a" "$EA" "$ca1")" "302 /organizador/eventos/$EA | $JA_UTILIZADO" \
    || return 1
  confere "API pendente" "$(checkin "$J/a" "$EA" "$ca2")" "302 /organizador/eventos/$EA | $NAO_CONFIRMADO" || return 1
  confere "API recusado" "$(checkin "$J/a" "$EA" "$ca3")" "302 /organizador/eventos/$EA | $NAO_CONFIRMADO" || return 1
  confere "API confirmado em EA2" "$(checkin "$J/a" "$EA2" "$ca1")" "302 /organizador/eventos/$EA2 | $INVALIDO" \
    || return 1
  confere "$ta1 ao final" "$(estado "$ta1")" "PARTNER_API|CONFIRMED|t" || return 1
  confere "$ta2 ao final" "$(estado "$ta2")" "PARTNER_API|PENDING|f" || return 1
  confere "$ta3 ao final" "$(estado "$ta3")" "PARTNER_API|DECLINED|f" || return 1
}
roda CT-F05-08 "ingressos de canal PARTNER_API, sem participante, recebem o mesmo tratamento" item_08

# ---------------------------------------------------------------- CT-F05-09
item_09() {
  local i t c
  for i in 1 2 3 4 5 6 7 8 9 10; do
    login "$J/c$i" organizador.a@catraca.test catraca123 || { echo "sessão $i falhou"; return 1; }
    token "$J/c$i" > "$J/c$i.tok" || { echo "token da sessão $i falhou"; return 1; }
  done
  for t in "$K1" "$K2" "$K3"; do
    c=$(codigo "$t")
    [ -n "$c" ] || { echo "código de $t não encontrado"; return 1; }
    seq 10 | xargs -P 10 -I{} sh -c 'curl -s -o /dev/null -w "%{http_code}\n" -b "$1/c$2" -c "$1/c$2" \
        --data-urlencode "_csrf=$(cat "$1/c$2.tok")" --data-urlencode "code=$3" "$4/organizador/eventos/$5/checkin"' \
        _ "$J" {} "$c" "$WEB" "$EA" > "$J/http-$t" || true
    confere "rodada $t: respostas" "$(wc -l < "$J/http-$t" | tr -d ' ')" 10 || return 1
    confere "rodada $t: 302" "$(grep -cx 302 "$J/http-$t" || true)" 10 || return 1
    for i in 1 2 3 4 5 6 7 8 9 10; do
      abrir "$J/c$i" "/organizador/eventos/$EA" > /dev/null
      printf '%s\n' "$(mensagem "$J/c$i")"       # uma por linha (o sed do GNU não repõe o \n final)
    done > "$J/msg-$t"
    if [ "$(grep -cxF "$LIBERADA" "$J/msg-$t" || true)/$(grep -cxF "$JA_UTILIZADO" "$J/msg-$t" || true)" != 1/9 ]; then
      echo "rodada $t ($c): mensagens obtidas [$(sort "$J/msg-$t" | uniq -c | sed 's/^ *//' | tr '\n' ';')]," \
        "esperado 1 '$LIBERADA' e 9 '$JA_UTILIZADO'; banco: $(estado "$t")"
      return 1
    fi
    confere "rodada $t: banco" \
      "$(sql "SELECT status, count(checked_in_at) FROM tickets WHERE id = '$t' GROUP BY status")" "CONFIRMED|1" \
      || return 1
  done
}
roda CT-F05-09 "check-ins simultâneos do mesmo código liberam a entrada uma vez só (três rodadas)" item_09

resumo
[ "$falhas" -eq 0 ]
