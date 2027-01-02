#!/usr/bin/env bash
# Aceitação da F03 no host: CT-F03-01 a CT-F03-15 do contrato, contra o ambiente no ar no modo
# padrão (tempos reais do gateway simulado). Uma linha "ok CT-F03-NN <título>" ou
# "FALHA CT-F03-NN: <detalhe>" por item; sai com código diferente de 0 se algum falhar.
# As compras lentas (cartões 0003/0004, 31–38 s) são disparadas primeiro; total ~1 min.
# Precisa de: ambiente subido com ./scripts/up.sh, bash, curl, awk, sed e docker compose.
set -euo pipefail
cd "$(dirname "$0")/../.."

WEB=${BASE_URL:-http://localhost:${APP_PORT:-8080}}
BASE_URL=$WEB
export BASE_URL

RUN="$(date +%s)$$"                                # sufixo único desta execução
FUTURO="$(($(date +%Y) + 1))-06-15T20:00"          # sempre no futuro, sem date -d/-v
ESPERA_LENTA=41                                    # s depois das compras lentas (atraso máximo 38 s)

J=$(mktemp -d "${TMPDIR:-/tmp}/catraca-f03.XXXXXX")
trap 'rm -rf "$J"' EXIT
: > "$J/v"                                         # visitante: cookie jar que nunca faz login

oks=0
falhas=0
ok() { echo "ok $1 $2"; oks=$((oks + 1)); }
falha() { echo "FALHA $1: $2"; falhas=$((falhas + 1)); }
resumo() { echo "F03: $oks ok, $falhas falhas"; }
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
contem() { # contem RÓTULO TEXTO TRECHO
  case "$2" in *"$3"*) return 0 ;; esac
  echo "$1: sem '$3' em '$(printf '%s' "$2" | cut -c1-300)'"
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
token() { ./scripts/csrf.sh "$1"; }
# postar JAR CAMINHO [campo=valor ...] → "STATUS DESTINO"; saída inteira do post.sh em JAR.out
postar() {
  local jar=$1
  ./scripts/post.sh "$@" > "$jar.out" || true
  echo "$(sed -n '1s/^HTTP \([0-9]*\).*/\1/p' "$jar.out") $(sed -n '2s/^Location:[[:space:]]*//p' "$jar.out" \
    | tr -d '\r' | sed "s#^$WEB##")" | sed 's/ *$//'
}
corpo() { sed '1,2d' "$1.out" | tr '\n' ' '; }
# abrir JAR CAMINHO → "STATUS DESTINO"; corpo em JAR.html
abrir() {
  curl -s -o "$1.html" -b "$1" -c "$1" -w '%{http_code} %{redirect_url}\n' "$WEB$2" | sed "s#$WEB##; s/ *\$//"
}
linhas() { tr '\n' ' ' | awk '{ gsub(/<\/(li|tr)>/, "&\n"); print }'; }
col() { sed -n "s#.*data-col=\"$1\"[^>]*>\([^<]*\)<.*#\1#p" | sed 's/^ *//; s/ *$//'; }
role() { sed -n "s#.*data-role=\"$1\"[^>]*>\([^<]*\)<.*#\1#p" | sed 's/^ *//; s/ *$//'; }
texto() { sed 's/<[^>]*>/ /g' | tr -s ' '; }
conta() { grep -c "$1" || true; } # conta PADRÃO (lê stdin): linhas com o padrão, 0 sem erro

criar_evento() { # criar_evento NOME LOTACAO PRECO → evt_... (vazio se não for 302)
  postar "$J/org" /organizador/eventos "name=$1" "startsAt=$FUTURO" "venue=Bar do Contrato" \
    "capacity=$2" "price=$3" | sed -n 's#^302 /organizador/eventos/\(evt_[A-Za-z0-9]*\)$#\1#p'
}
publicar() { postar "$J/org" "/organizador/eventos/$1/publicar"; }
evento_a_venda() { # evento_a_venda NOME LOTACAO PRECO → evt_... publicado (vazio se falhar)
  local evt
  evt=$(criar_evento "$@")
  [ -n "$evt" ] || return 0
  [ "$(publicar "$evt")" = "302 /organizador/eventos/$evt" ] && echo "$evt"
  return 0
}
editar_evento() {
  postar "$J/org" "/organizador/eventos/$1/editar" "name=$2" "startsAt=$FUTURO" "venue=Bar do Contrato" \
    "capacity=$3" "price=$4"
}
sql() { docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At -c "$1"; }

comprar() { postar "$1" "/eventos/$2/comprar" "cardNumber=$3"; }
status_http() { cut -d' ' -f1; }
comprar_cronometrado() {
  curl -s -o /dev/null -b "$1" -c "$1" -w '%{http_code} %{redirect_url} %{time_total}\n' \
    --data-urlencode "_csrf=$(token "$1")" --data-urlencode "cardNumber=$3" "$WEB/eventos/$2/comprar" \
    | sed "s#$WEB##"
}
tkt() { sed -n 's#.*[?&]compra=\(tkt_[A-Za-z0-9]*\).*#\1#p'; }
ingresso() { curl -s -b "$1" "$WEB/meus-ingressos" | linhas | grep "data-ticket-id=\"$2\"" | col "$3"; }
na_vitrine() { curl -s "$WEB/" | linhas | conta "data-event-id=\"$1\""; }
vagas_vitrine() { curl -s "$WEB/" | linhas | grep "data-event-id=\"$1\"" | col available-seats; }
vagas_evento() { curl -s "$WEB/eventos/$1" | tr '\n' ' ' | col available-seats; }
tempos() { # tempos EVT → "final|STATUS|segundos" por ingresso, em ordem de compra
  sql "SELECT t.card_last4, t.status, round(EXTRACT(EPOCH FROM (j.processed_at - t.created_at))::numeric, 2)
       FROM tickets t JOIN payment_jobs j ON j.ticket_id = t.id WHERE t.event_id = '$1' ORDER BY t.created_at"
}
confere_tempos() { # confere_tempos EVT MIN MAX FINAL|STATUS ... (um por ingresso, na ordem)
  local evt=$1 min=$2 max=$3 linha esperado n=0
  shift 3
  tempos "$evt" > "$J/tempos" || true
  confere "ingressos com resposta em $evt" "$(wc -l < "$J/tempos" | tr -d ' ')" "$#" || return 1
  while IFS= read -r linha; do
    n=$((n + 1))
    eval "esperado=\${$n}"
    confere "final/status $n" "${linha%|*}" "$esperado" || return 1
    entre "segundos até a resposta de ${linha%%|*}" "${linha##*|}" "$min" "$max" || return 1
  done < "$J/tempos"
}

# ---------------------------------------------------------------- 0: pré-condições
if ! curl -s --max-time 5 "$WEB/actuator/health" 2> /dev/null | grep -q '"status":"UP"'; then
  falha CT-F03-01 "ambiente fora do ar em $WEB (rode ./scripts/up.sh)"
  resumo
  exit 1
fi
preparar() {
  login "$J/org" organizador.a@catraca.test catraca123 || { echo "login do organizador A falhou"; return 1; }
  login "$J/s" participante@catraca.test catraca123 || { echo "login do participante da seed falhou"; return 1; }
  BASE=$(evento_a_venda "Base $RUN" 50 10,00)
  [ -n "$BASE" ] || { echo "não foi possível criar e publicar o evento base"; return 1; }
}
if ! preparar > "$J/detalhe" 2>&1; then
  falha CT-F03-01 "preparação: $(uma_linha "$J/detalhe")"
  resumo
  exit 1
fi

# ---------------------------------------------------------------- compras lentas primeiro
D06=""
D15=""
inicio_06() {
  E6=$(evento_a_venda "Gateway lento $RUN" 10 100,00)
  [ -n "$E6" ] || { echo "evento do item não publicado"; return 1; }
  L3=$(comprar "$J/s" "$E6" 4000000000000003 | tkt)
  L4=$(comprar "$J/s" "$E6" 4000000000000004 | tkt)
  [ -n "$L3" ] && [ -n "$L4" ] || { echo "compras 0003/0004 não aceitas"; return 1; }
  confere "0003 logo após" "$(ingresso "$J/s" "$L3" status)" pendente || return 1
  confere "0004 logo após" "$(ingresso "$J/s" "$L4" status)" pendente || return 1
}
inicio_15() {
  E15=$(evento_a_venda "So pendente $RUN" 5 100,00)
  [ -n "$E15" ] || { echo "evento do item não publicado"; return 1; }
  T15=$(comprar "$J/s" "$E15" 4000000000000003 | tkt)
  [ -n "$T15" ] || { echo "compra 0003 não aceita"; return 1; }
  sql "UPDATE tickets SET status = 'CANCELLED' WHERE id = '$T15' AND status = 'PENDING'" > /dev/null
  confere "status depois de simular o cancelamento" "$(sql "SELECT status FROM tickets WHERE id = '$T15'")" \
    CANCELLED || return 1
}
inicio_06 > "$J/detalhe" 2>&1 || D06=$(uma_linha "$J/detalhe")
inicio_15 > "$J/detalhe" 2>&1 || D15=$(uma_linha "$J/detalhe")
LENTAS_T0=$(date +%s)                              # depois da última compra lenta

# ---------------------------------------------------------------- CT-F03-01
item_01() {
  local e1 r
  e1=$(criar_evento "Rascunho $RUN" 5 100,00)
  [ -n "$e1" ] || { echo "criação do rascunho não respondeu 302"; return 1; }
  confere "rascunho na vitrine" "$(na_vitrine "$e1")" 0 || return 1
  confere "página do rascunho" "$(abrir "$J/v" "/eventos/$e1")" 404 || return 1
  confere "publicar" "$(publicar "$e1")" "302 /organizador/eventos/$e1" || return 1
  confere "publicado na vitrine" "$(na_vitrine "$e1")" 1 || return 1
  confere "vagas na vitrine" "$(vagas_vitrine "$e1")" 5 || return 1
  r=$(curl -s "$WEB/" | linhas | grep "data-event-id=\"$e1\"" | texto)
  contem "item da vitrine" "$r" "Rascunho $RUN" || return 1
  contem "item da vitrine" "$r" 'R$ 100,00' || return 1
  contem "item da vitrine" "$r" "Vagas disponíveis: 5" || return 1
  confere "página do evento" "$(abrir "$J/v" "/eventos/$e1")" 200 || return 1
  confere "vagas na página" "$(tr '\n' ' ' < "$J/v.html" | col available-seats)" 5 || return 1
  confere "formulário de compra" "$(conta 'data-role="purchase-form"' < "$J/v.html")" 1 || return 1
}
roda CT-F03-01 "rascunho fora da vitrine; publicado aparece com vagas = lotação" item_01

# ---------------------------------------------------------------- CT-F03-02
item_02() {
  E2=$(evento_a_venda "Cancelado $RUN" 5 100,00)
  [ -n "$E2" ] || { echo "evento do item não publicado"; return 1; }
  confere "publicado na vitrine" "$(na_vitrine "$E2")" 1 || return 1
  sql "UPDATE events SET status = 'CANCELLED', cancelled_at = now() WHERE id = '$E2'" > /dev/null
  confere "status no banco" "$(sql "SELECT status FROM events WHERE id = '$E2'")" CANCELLED || return 1
  confere "cancelado na vitrine" "$(na_vitrine "$E2")" 0 || return 1
  confere "página do cancelado" "$(abrir "$J/v" "/eventos/$E2")" 404 || return 1
  confere "dados do evento na página" "$(conta "Cancelado $RUN" < "$J/v.html")" 0 || return 1
  confere "compra no cancelado" "$(comprar "$J/s" "$E2" 4000000000000001)" 404 || return 1
  confere "ingressos" "$(sql "SELECT count(*) FROM tickets WHERE event_id = '$E2'")" 0 || return 1
}
roda CT-F03-02 "evento cancelado sai da vitrine e não vende" item_02

# ---------------------------------------------------------------- CT-F03-03
item_03() {
  local antes
  : > "$J/vc"
  confere "vitrine sem login" "$(abrir "$J/v" /)" 200 || return 1
  confere "página do evento" "$(abrir "$J/vc" "/eventos/$BASE")" 200 || return 1
  confere "formulário para o visitante" "$(conta 'data-role="purchase-form"' < "$J/vc.html")" 1 || return 1
  confere "meus ingressos do visitante" "$(abrir "$J/v" /meus-ingressos)" "302 /entrar" || return 1
  antes=$(sql "SELECT count(*) FROM tickets WHERE event_id = '$BASE'")
  confere "compra do visitante" "$(comprar "$J/vc" "$BASE" 4000000000000001)" "302 /entrar" || return 1
  login "$J/vc" participante@catraca.test catraca123 || { echo "login do visitante falhou"; return 1; }
  confere "ingressos depois do login" "$(sql "SELECT count(*) FROM tickets WHERE event_id = '$BASE'")" \
    "$antes" || return 1
  confere "organizador na página do evento" "$(abrir "$J/org" "/eventos/$BASE")" 200 || return 1
  confere "formulário para o organizador" "$(conta 'data-role="purchase-form"' < "$J/org.html")" 0 || return 1
  confere "aviso" "$(tr '\n' ' ' < "$J/org.html" | role organizer-notice)" \
    "Compras são feitas com uma conta de participante." || return 1
  confere "compra do organizador" "$(comprar "$J/org" "$BASE" 4000000000000001)" 403 || return 1
  confere "meus ingressos do organizador" "$(abrir "$J/org" /meus-ingressos)" 403 || return 1
  confere "ingressos" "$(sql "SELECT count(*) FROM tickets WHERE event_id = '$BASE'")" "$antes" || return 1
}
roda CT-F03-03 "visitante vai para o login ao comprar; organizador não compra" item_03

# ---------------------------------------------------------------- CT-F03-04
item_04() {
  local email_p="comprador.$RUN@exemplo.test" e4 r tempo linha
  : > "$J/cad"
  confere "cadastro" "$(postar "$J/cad" /cadastro "name=Comprador $RUN" "email=$email_p" "password=segredo123")" \
    "302 /entrar?cadastrado" || return 1
  login "$J/p" "$email_p" segredo123 || { echo "login do novo participante falhou"; return 1; }
  e4=$(evento_a_venda "Compra $RUN" 3 100,00)
  [ -n "$e4" ] || { echo "evento do item não publicado"; return 1; }
  confere "vagas antes" "$(vagas_evento "$e4")" 3 || return 1
  r=$(comprar_cronometrado "$J/p" "$e4" 4000000000000003)
  TP=$(echo "$r" | tkt)
  case "$r" in "302 /meus-ingressos?compra=tkt_"*) ;; *) echo "resposta da compra: '$r'"; return 1 ;; esac
  tempo=${r##* }
  entre "tempo da resposta (s)" "$tempo" 0 1.999 || return 1
  confere "status logo após" "$(ingresso "$J/p" "$TP" status)" pendente || return 1
  confere "vagas na página depois" "$(vagas_evento "$e4")" 2 || return 1
  confere "vagas na vitrine depois" "$(vagas_vitrine "$e4")" 2 || return 1
  linha=$(curl -s -b "$J/p" "$WEB/meus-ingressos" | linhas | grep "data-ticket-id=\"$TP\"" | texto)
  contem "linha em Meus ingressos" "$linha" "Compra $RUN" || return 1
  contem "linha em Meus ingressos" "$linha" "15/06/$(($(date +%Y) + 1)) 20:00" || return 1
  contem "linha em Meus ingressos" "$linha" 'R$ 100,00' || return 1
  confere "evento" "$(ingresso "$J/p" "$TP" event)" "Compra $RUN" || return 1
  confere "código" "$(ingresso "$J/p" "$TP" code | conta '^[A-HJ-NP-Z2-9]\{8\}$')" 1 || return 1
}
roda CT-F03-04 "participante do cadastro compra; pendente, ocupa vaga e aparece em Meus ingressos" item_04

# ---------------------------------------------------------------- CT-F03-05
item_05() {
  local e5 final t escala log
  escala=$(docker compose exec -T app printenv GATEWAY_DELAY_SCALE 2> /dev/null || true)
  case "$escala" in "" | 1 | 1.0) ;; *) echo "GATEWAY_DELAY_SCALE=$escala no app (esperado indefinido ou 1)"; return 1 ;; esac
  log=$(docker compose logs --no-color app 2> /dev/null | grep 'Gateway simulado ativo' | tail -n 1 || true)
  contem "log do gateway" "$log" "Gateway simulado ativo: fator de atraso 1.0" || return 1
  e5=$(evento_a_venda "Gateway rapido $RUN" 10 100,00)
  [ -n "$e5" ] || { echo "evento do item não publicado"; return 1; }
  for final in 0001 0002 9999; do
    t=$(comprar "$J/s" "$e5" "400000000000$final" | tkt)
    [ -n "$t" ] || { echo "compra $final não aceita"; return 1; }
    eval "T05_$final=$t"
    confere "final $final logo após" "$(ingresso "$J/s" "$t" status)" pendente || return 1
  done
  sleep 5
  confere "final 0001 em 5 s" "$(ingresso "$J/s" "$T05_0001" status)" confirmado || return 1
  confere "final 0002 em 5 s" "$(ingresso "$J/s" "$T05_0002" status)" recusado || return 1
  confere "final 9999 em 5 s" "$(ingresso "$J/s" "$T05_9999" status)" recusado || return 1
  confere_tempos "$e5" 2.0 5.0 "0001|CONFIRMED" "0002|DECLINED" "9999|DECLINED" || return 1
}
roda CT-F03-05 "gateway rápido: 0001 confirmado, 0002 e outro final recusados entre 2 e 5 s" item_05

# ---------------------------------------------------------------- CT-F03-07
item_07() {
  local e7 c s
  e7=$(evento_a_venda "Cartao invalido $RUN" 1 100,00)
  [ -n "$e7" ] || { echo "evento do item não publicado"; return 1; }
  for c in 400000000000001 40000000000000011 400000000000000A "4000 0000 0000 0001" ""; do
    s=$(comprar "$J/s" "$e7" "$c" | status_http)
    confere "[$c] status" "$s" 422 || return 1
    confere "[$c] mensagem" "$(corpo "$J/s" | role purchase-error)" \
      "Informe os 16 dígitos do número do cartão, sem espaços." || return 1
  done
  confere "ingressos" "$(sql "SELECT count(*) FROM tickets WHERE event_id = '$e7'")" 0 || return 1
  confere "vagas" "$(vagas_evento "$e7")" 1 || return 1
  confere "cartão inválido em evento cancelado" "$(comprar "$J/s" "$E2" 123 | status_http)" 422 || return 1
  confere "ocupa a única vaga" "$(comprar "$J/s" "$e7" 4000000000000003 | status_http)" 302 || return 1
  confere "cartão inválido em evento esgotado" "$(comprar "$J/s" "$e7" 400000000000001 | status_http)" 422 || return 1
  confere "cartão válido em evento esgotado" "$(comprar "$J/s" "$e7" 4000000000000001 | status_http)" 409 || return 1
  confere "ingressos no fim" "$(sql "SELECT count(*) FROM tickets WHERE event_id = '$e7'")" 1 || return 1
}
roda CT-F03-07 "cartão sem 16 dígitos é rejeitado antes de criar o ingresso" item_07

# ---------------------------------------------------------------- CT-F03-08
item_08() {
  local e8 t8
  e8=$(evento_a_venda "Recusa $RUN" 1 100,00)
  [ -n "$e8" ] || { echo "evento do item não publicado"; return 1; }
  t8=$(comprar "$J/s" "$e8" 4000000000000002 | tkt)
  [ -n "$t8" ] || { echo "compra 0002 não aceita"; return 1; }
  confere "vagas logo após" "$(vagas_evento "$e8")" 0 || return 1
  confere "esgotado logo após" "$(curl -s "$WEB/eventos/$e8" | conta 'data-role="sold-out"')" 1 || return 1
  sleep 5
  confere "status em 5 s" "$(ingresso "$J/s" "$t8" status)" recusado || return 1
  confere "vagas em 5 s" "$(vagas_evento "$e8")" 1 || return 1
  confere "formulário em 5 s" "$(curl -s "$WEB/eventos/$e8" | conta 'data-role="purchase-form"')" 1 || return 1
  confere "nova compra na vaga liberada" "$(comprar "$J/s" "$e8" 4000000000000001 | status_http)" 302 || return 1
}
roda CT-F03-08 "ingresso recusado libera a vaga" item_08

# ---------------------------------------------------------------- CT-F03-09
item_09() {
  local e9 r
  e9=$(evento_a_venda "Esgota $RUN" 1 100,00)
  [ -n "$e9" ] || { echo "evento do item não publicado"; return 1; }
  confere "P vê o formulário" "$(curl -s -b "$J/p" "$WEB/eventos/$e9" | conta 'data-role="purchase-form"')" 1 || return 1
  confere "S compra a última vaga" "$(comprar "$J/s" "$e9" 4000000000000001 | status_http)" 302 || return 1
  confere "página" "$(curl -s "$WEB/eventos/$e9" | tr '\n' ' ' | role sold-out)" "Ingressos esgotados" || return 1
  confere "campo do cartão" "$(curl -s "$WEB/eventos/$e9" | conta 'name="cardNumber"')" 0 || return 1
  r=$(curl -s "$WEB/" | linhas | grep "data-event-id=\"$e9\"" | texto)
  contem "item da vitrine" "$r" "Vagas disponíveis: 0" || return 1
  contem "item da vitrine" "$r" "Ingressos esgotados" || return 1
  confere "P tenta comprar" "$(comprar "$J/p" "$e9" 4000000000000001 | status_http)" 409 || return 1
  confere "resposta da tentativa" "$(corpo "$J/p" | role sold-out)" "Ingressos esgotados" || return 1
  confere "ingressos" "$(sql "SELECT count(*) FROM tickets WHERE event_id = '$e9'")" 1 || return 1
}
roda CT-F03-09 "sem vaga, \"Ingressos esgotados\" no lugar da compra e como resposta à tentativa" item_09

# ---------------------------------------------------------------- CT-F03-10
item_10() {
  local tok rodada ev
  tok=$(token "$J/s")
  for rodada in 1 2; do
    ev=$(evento_a_venda "Pico $RUN-$rodada" 5 50,00)
    [ -n "$ev" ] || { echo "evento da rodada $rodada não publicado"; return 1; }
    seq 30 | xargs -P 30 -I{} curl -s -o /dev/null -w '%{http_code}\n' -b "$J/s" \
      --data-urlencode "_csrf=$tok" --data-urlencode "cardNumber=4000000000000001" \
      "$WEB/eventos/$ev/comprar" > "$J/pico" || true
    confere "rodada $rodada: respostas" "$(wc -l < "$J/pico" | tr -d ' ')" 30 || return 1
    confere "rodada $rodada: 302" "$(conta '^302$' < "$J/pico")" 5 || return 1
    confere "rodada $rodada: 409" "$(conta '^409$' < "$J/pico")" 25 || return 1
    confere "rodada $rodada: ingressos|ocupando" "$(sql "SELECT count(*), count(*) FILTER (WHERE status IN
      ('PENDING','CONFIRMED')) FROM tickets WHERE event_id = '$ev'")" "5|5" || return 1
    confere "rodada $rodada: vagas na vitrine" "$(vagas_vitrine "$ev")" 0 || return 1
  done
}
roda CT-F03-10 "30 compras simultâneas em lotação 5: exatamente 5 aceitas (duas rodadas)" item_10

# ---------------------------------------------------------------- CT-F03-11
item_11() {
  local n r
  curl -s -b "$J/s" "$WEB/meus-ingressos" | linhas | grep 'data-ticket-id=' > "$J/s-ing.txt" || true
  n=$(wc -l < "$J/s-ing.txt" | tr -d ' ')
  [ "$n" -gt 0 ] || { echo "Meus ingressos de S sem linhas"; return 1; }
  confere "códigos fora do formato" "$(col code < "$J/s-ing.txt" | grep -cvE '^[A-HJ-NP-Z2-9]{8}$' || true)" 0 || return 1
  confere "códigos repetidos" "$(col code < "$J/s-ing.txt" | sort | uniq -d | wc -l | tr -d ' ')" 0 || return 1
  confere "linhas com evento/status/código" \
    "$(col event < "$J/s-ing.txt" | conta .)/$(col status < "$J/s-ing.txt" | conta .)/$(col code < "$J/s-ing.txt" | conta .)" \
    "$n/$n/$n" || return 1
  r=$(col status < "$J/s-ing.txt" | grep -cvE '^(pendente|confirmado|recusado|cancelado|estornado)$' || true)
  confere "rótulos fora do PRD" "$r" 0 || return 1
  confere "ingresso de P na lista de S" "$(conta "$TP" < "$J/s-ing.txt")" 0 || return 1
  r=$(curl -s -b "$J/p" "$WEB/meus-ingressos" | conta "$TP")
  [ "$r" -ge 1 ] || { echo "ingresso de P ausente da lista de P"; return 1; }
  r=$(sql "SELECT count(*), count(DISTINCT code), count(*) FILTER (WHERE code !~ '^[A-HJ-NP-Z2-9]{8}\$') FROM tickets")
  confere "total = distintos, nenhum fora do formato" "${r#*|}" "${r%%|*}|0" || return 1
  r=$(sql "SELECT count(*) FROM pg_indexes WHERE tablename = 'tickets' AND indexdef ILIKE 'CREATE UNIQUE%(code)%'")
  confere "índice único em code" "$r" 1 || return 1
}
roda CT-F03-11 "código único de 8 caracteres; Meus ingressos só com os próprios, evento, rótulo e código" item_11

# ---------------------------------------------------------------- CT-F03-12
item_12() {
  local e12 t12
  e12=$(evento_a_venda "Preco $RUN" 5 123,45)
  [ -n "$e12" ] || { echo "evento do item não publicado"; return 1; }
  t12=$(comprar "$J/s" "$e12" 4000000000000001 | tkt)
  [ -n "$t12" ] || { echo "compra não aceita"; return 1; }
  confere "preço do ingresso|do evento" "$(sql "SELECT t.price_cents, e.price_cents FROM tickets t JOIN events e
    ON e.id = t.event_id WHERE t.id = '$t12'")" "12345|12345" || return 1
  confere "Meus ingressos" "$(ingresso "$J/s" "$t12" price)" 'R$ 123,45' || return 1
}
roda CT-F03-12 "o ingresso grava o preço vigente na compra" item_12

# ---------------------------------------------------------------- CT-F03-13
item_13() {
  E13=$(evento_a_venda "Lotacao $RUN" 3 100,00)
  [ -n "$E13" ] || { echo "evento do item não publicado"; return 1; }
  confere "compras" "$(comprar "$J/s" "$E13" 4000000000000001 | status_http) $(comprar "$J/s" "$E13" \
    4000000000000003 | status_http)" "302 302" || return 1
  confere "vagas" "$(vagas_evento "$E13")" 1 || return 1
  confere "reduzir para 1" "$(editar_evento "$E13" "Lotacao $RUN" 1 100,00)" 422 || return 1
  confere "vagas depois de reduzir" "$(vagas_evento "$E13")" 1 || return 1
  confere "lotação depois de reduzir" "$(sql "SELECT capacity FROM events WHERE id = '$E13'")" 3 || return 1
  confere "aumentar para 4" "$(editar_evento "$E13" "Lotacao $RUN" 4 100,00)" "302 /organizador/eventos/$E13" \
    || return 1
  confere "vagas na página" "$(vagas_evento "$E13")" 2 || return 1
  confere "vagas na vitrine" "$(vagas_vitrine "$E13")" 2 || return 1
  confere "lotação" "$(sql "SELECT capacity FROM events WHERE id = '$E13'")" 4 || return 1
}
roda CT-F03-13 "com vagas ocupadas, reduzir abaixo delas é rejeitado e aumentar é aceito" item_13

# ---------------------------------------------------------------- CT-F03-14
item_14() {
  local t14
  [ -n "${E13:-}" ] || { echo "sem o evento do CT-F03-13"; return 1; }
  confere "preço para 150,00" "$(editar_evento "$E13" "Lotacao $RUN" 4 150,00)" "302 /organizador/eventos/$E13" \
    || return 1
  t14=$(comprar "$J/s" "$E13" 4000000000000001 | tkt)
  [ -n "$t14" ] || { echo "compra depois do preço novo não aceita"; return 1; }
  confere "preços gravados" "$(sql "SELECT price_cents, count(*) FROM tickets WHERE event_id = '$E13'
    GROUP BY price_cents ORDER BY price_cents" | tr '\n' ' ' | sed 's/ *$//')" "10000|2 15000|1" || return 1
  confere "compra nova em Meus ingressos" "$(ingresso "$J/s" "$t14" price)" 'R$ 150,00' || return 1
  confere "preço na página do evento" "$(curl -s "$WEB/eventos/$E13" | tr '\n' ' ' | col price)" 'R$ 150,00' \
    || return 1
}
roda CT-F03-14 "depois de mudar o preço, só as compras seguintes gravam o preço novo" item_14

# ---------------------------------------------------------------- respostas lentas (CT-F03-06 e CT-F03-15)
restante=$((LENTAS_T0 + ESPERA_LENTA - $(date +%s)))
if [ "$restante" -gt 0 ]; then
  echo "aguardando ${restante}s pelas respostas lentas do gateway (CT-F03-06 e CT-F03-15)"
  sleep "$restante"
fi

fim_06() {
  [ -z "$D06" ] || { echo "$D06"; return 1; }
  confere "0003 depois de ${ESPERA_LENTA}s" "$(ingresso "$J/s" "$L3" status)" confirmado || return 1
  confere "0004 depois de ${ESPERA_LENTA}s" "$(ingresso "$J/s" "$L4" status)" recusado || return 1
  confere_tempos "$E6" 30.0 40.0 "0003|CONFIRMED" "0004|DECLINED" || return 1
}
roda CT-F03-06 "gateway lento: 0003 e 0004 respondem entre 30 e 40 s" fim_06

fim_15() {
  local log
  [ -z "$D15" ] || { echo "$D15"; return 1; }
  confere "status|resultado|processado" "$(sql "SELECT t.status, j.outcome, j.processed_at IS NOT NULL FROM tickets t
    JOIN payment_jobs j ON j.ticket_id = t.id WHERE t.id = '$T15'")" "CANCELLED|APPROVE|t" || return 1
  confere "Meus ingressos" "$(ingresso "$J/s" "$T15" status)" cancelado || return 1
  log=$(docker compose logs --no-color app 2> /dev/null | grep -F "$T15" | grep -F 'Resposta do gateway' || true)
  contem "log da app" "$log" "Resposta do gateway ignorada: $T15 não está pendente (CANCELLED)" || return 1
}
roda CT-F03-15 "a resposta do gateway só altera ingresso que ainda está pendente" fim_15

resumo
[ "$falhas" -eq 0 ]
