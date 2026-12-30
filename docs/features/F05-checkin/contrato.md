# Contrato F05: Check-in

Acordo entre quem implementa e quem avalia. O avaliador executa **cada item** abaixo; um item só é aprovado com evidência registrada no relatório.

## 1. Pré-requisitos de ambiente

- Clone limpo do commit avaliado, em Linux, com Docker, Git, bash e curl. F01, F02 e F03 já estão na `main`; a F04 e a F06 (paralelas na W4) não são necessárias.
- Ambiente subido com `./scripts/up.sh` **no modo padrão** (sem definir `GATEWAY_DELAY_SCALE`), seed carregada automaticamente.
- Todos os comandos rodam em **bash**, na raiz do clone, no mesmo terminal e na ordem deste contrato (os itens reaproveitam variáveis dos anteriores).
- Contas da seed: ver seção Credenciais do README.
- Sessão, CSRF e POST usam os scripts da F01: `scripts/login.sh <email> <senha> <cookiejar>` grava a sessão autenticada no cookie jar; `scripts/csrf.sh <cookiejar>` imprime o token CSRF da sessão; `scripts/post.sh <cookiejar> <caminho> [campo=valor...]` faz o POST com o token e imprime `HTTP <código>`, depois `Location: <url>`, depois o corpo. A URL vem de `BASE_URL` ou `http://localhost:${APP_PORT:-8080}`. O contrato não extrai token de HTML.
- Os ingressos vêm de **compras reais pela vitrine** (F03): cartão final `0001` para confirmado, `0002` para recusado, `0003` para pendente (fica pendente por pelo menos 30 s). Os ingressos de canal `PARTNER_API` são inseridos no banco (a F04 ainda não está na `main`; ver seção 4), respeitando as `CHECK` da F01: sem `participant_id` e código `[A-Z0-9]{8}`. O cancelamento do evento é simulado no banco (a F07 é da W5), com a transição `PUBLISHED → CANCELLED` que os triggers da F01 permitem e o `cancelled_at` que a `CHECK` `events_cancelled_at_check` exige.
- O check-in só grava `checked_in_at`; não muda o status. Os triggers da F01 recusam com SQLSTATE `23514` qualquer gravação de `checked_in_at` fora das regras; um `500` em qualquer POST de check-in reprova o item, porque indica que a aplicação deixou a recusa chegar ao banco.
- O check-in responde por PRG: o POST devolve `302` para a página de gestão e a mensagem aparece na carga seguinte dessa página, com o mesmo cookie jar. O ajudante `checkin` faz as duas coisas.
- Tempo total estimado: ~2 min, mais os gates (CT-F05-10) e o script de aceitação (CT-F05-11, menos de 1 min).

### 1.1 Ajudantes (cole uma vez)

```bash
export WEB="${BASE_URL:-http://localhost:${APP_PORT:-8080}}"
RUN=$(date +%s)                                   # sufixo único desta execução
FUTURO=$(date -d '+30 days' '+%Y-%m-%dT20:00' 2>/dev/null || date -v+30d '+%Y-%m-%dT20:00')
J=$(mktemp -d)                                    # cookie jars e respostas
: > "$J/v"                                        # visitante: cookie jar que nunca faz login

# ---------- F01: sessão, CSRF e POST (scripts do harness) ----------
login() { ./scripts/login.sh "$2" "$3" "$1"; }    # login JAR EMAIL SENHA
token() { ./scripts/csrf.sh "$1"; }               # token CSRF da sessão do JAR
# postar JAR CAMINHO [campo=valor ...] → "STATUS DESTINO" (DESTINO vazio sem redirecionamento);
# a saída inteira do post.sh fica em JAR.out
postar() {
  local jar=$1; ./scripts/post.sh "$@" | tr -d '\r' > "$jar.out"
  printf '%s %s\n' "$(sed -n '1s/^HTTP \([0-9]*\).*/\1/p' "$jar.out")" \
    "$(sed -n '2s/^Location:[[:space:]]*//p' "$jar.out" | sed "s#^$WEB##")" | sed 's/ *$//'
}
corpo() { sed '1,2d' "$1.out" | tr '\n' ' '; }    # corpo da última resposta do postar, numa linha
# abrir JAR CAMINHO → "STATUS DESTINO"; corpo em JAR.html
abrir() { curl -s -o "$1.html" -b "$1" -c "$1" -w '%{http_code} %{redirect_url}\n' "$WEB$2" | sed "s#$WEB##; s/ *$//"; }

# ---------- Leitura do HTML ----------
linhas()   { tr '\n' ' ' | awk '{ gsub(/<\/(li|tr)>/, "&\n"); print }'; }   # um <li>/<tr> por linha
col()      { sed -n "s#.*data-col=\"$1\"[^>]*>\([^<]*\)<.*#\1#p" | sed 's/^ *//; s/ *$//'; }
secao()    { tr '\n' ' ' < "$1.html" | sed -n 's#.*\(<section[^>]*id="secao-checkin".*\)#\1#p' | sed 's#</section>.*#</section>#'; }
tem()      { secao "$1" | grep -c -- "$2"; }      # tem JAR TRECHO → 1 se o trecho está na seção de check-in da última página aberta
mensagem() { tr '\n' ' ' < "$1.html" | sed -n 's#.*id="checkin-mensagem"[^>]*>\([^<]*\)<.*#\1#p' | sed 's/^ *//; s/ *$//'; }

# ---------- F02: eventos (rotas e campos da spec da F02) ----------
criar_evento() {                                  # criar_evento JAR NOME LOTACAO → evt_... (vazio se não respondeu 302)
  postar "$1" /organizador/eventos "name=$2" "startsAt=$FUTURO" "venue=Bar do Contrato" "capacity=$3" "price=50,00" \
    | sed -n 's#^302 /organizador/eventos/\(evt_[A-Za-z0-9]*\)$#\1#p'; }
evento() {                                        # evento JAR NOME LOTACAO → evt_... já publicado
  local e; e=$(criar_evento "$1" "$2" "$3")
  [ -n "$e" ] && postar "$1" "/organizador/eventos/$e/publicar" > /dev/null; echo "$e"; }

# ---------- F03: compra pela vitrine e Meus ingressos do participante da seed ----------
comprar()  { postar "$J/p" "/eventos/$1/comprar" "cardNumber=$2" | sed -n 's#.*[?&]compra=\(tkt_[A-Za-z0-9]*\).*#\1#p'; }  # comprar EVT CARTAO → tkt_...
ingresso() { curl -s -b "$J/p" "$WEB/meus-ingressos" | linhas | grep "data-ticket-id=\"$1\"" | col "$2"; }      # ingresso TKT status|code
codigo()   { ingresso "$1" code; }
esperar()  { local i s=; for i in $(seq 30); do s=$(ingresso "$1" status); [ "$s" = "$2" ] && break; sleep 0.5; done; echo "$s"; }  # até ~15 s

# ---------- Banco (serviço db do compose, usuário e banco catraca) ----------
sql()    { docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At -c "$1"; }
estado() { sql "SELECT channel, status, checked_in_at IS NOT NULL FROM tickets WHERE id = '$1'"; }   # → CANAL|STATUS|t ou f
# ingresso_api EVT STATUS → "tkt_... CODIGO": ingresso de canal PARTNER_API, sem participante, preço vigente do evento.
# Nasce PENDING e vai ao STATUS pela transição que os triggers da F01 permitem, como faria o gateway.
ingresso_api() {
  local id code
  id="tkt_$(LC_ALL=C tr -dc 'a-z0-9' < /dev/urandom | head -c 8)"
  code=$(LC_ALL=C tr -dc 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789' < /dev/urandom | head -c 8)
  sql "INSERT INTO tickets (id, event_id, code, status, price_cents, channel, participant_id,
                            buyer_email, card_last4, checked_in_at, created_at)
       SELECT '$id', id, '$code', 'PENDING', price_cents, 'PARTNER_API', NULL,
              'parceiro.$RUN@exemplo.test', '0001', NULL, now()
       FROM events WHERE id = '$1'" > /dev/null
  [ "$2" = PENDING ] || sql "UPDATE tickets SET status = '$2' WHERE id = '$id' AND status = 'PENDING'" > /dev/null
  echo "$id $code"
}

# ---------- F05: check-in ----------
# checkin JAR EVT CODIGO: POST do check-in e GET da página de gestão (PRG) → "STATUS DESTINO | mensagem"
checkin() {
  local r; r=$(postar "$1" "/organizador/eventos/$2/checkin" "code=$3")
  abrir "$1" "/organizador/eventos/$2" > /dev/null
  echo "$r | $(mensagem "$1")"
}
```

### 1.2 Preparação

```bash
login "$J/a" organizador.a@catraca.test catraca123 && echo "organizador A ok"
login "$J/b" organizador.b@catraca.test catraca123 && echo "organizador B ok"
login "$J/p" participante@catraca.test  catraca123 && echo "participante ok"
EA=$(evento "$J/a" "Check-in A $RUN" 20); EA2=$(evento "$J/a" "Check-in A2 $RUN" 5)
EC=$(evento "$J/a" "Check-in cancelado $RUN" 5); EB=$(evento "$J/b" "Check-in B $RUN" 5)
echo "EA=$EA EA2=$EA2 EC=$EC EB=$EB"
T1=$(comprar "$EA" 4000000000000001); T5=$(comprar "$EA" 4000000000000001); T6=$(comprar "$EA" 4000000000000001)
K1=$(comprar "$EA" 4000000000000001); K2=$(comprar "$EA" 4000000000000001); K3=$(comprar "$EA" 4000000000000001)
T2=$(comprar "$EA" 4000000000000002); T4=$(comprar "$EA2" 4000000000000001)
TC1=$(comprar "$EC" 4000000000000001); TC2=$(comprar "$EC" 4000000000000001)
for t in "$T1" "$T5" "$T6" "$K1" "$K2" "$K3" "$T4" "$TC1" "$TC2"; do echo "$t: $(esperar "$t" confirmado)"; done
echo "$T2: $(esperar "$T2" recusado)"
```

| Variável | O quê | Usada em |
| -------- | ----- | -------- |
| `EA`, `EA2`, `EC` | eventos publicados do organizador A (`EC` será cancelado no CT-F05-07) | todos |
| `EB` | evento publicado do organizador B | CT-F05-05 |
| `T1`, `T5`, `T6` | ingressos confirmados de `EA` | CT-F05-02, 03, 06 |
| `T2` | ingresso recusado de `EA` | CT-F05-04 |
| `T4` | ingresso confirmado de `EA2` | CT-F05-05 |
| `K1`, `K2`, `K3` | ingressos confirmados de `EA` | CT-F05-09 |
| `TC1`, `TC2` | ingressos confirmados de `EC` | CT-F05-07 |

**Esperado:** para cada conta, a linha `login ok: <email> -> <destino>` do `login.sh` seguida de `organizador A ok`, `organizador B ok` e `participante ok`; os quatro ids no formato `evt_…`; nove linhas `tkt_…: confirmado` e uma `tkt_…: recusado`. Se a preparação falhar, todos os itens ficam reprovados com essa evidência.

## 2. Itens verificáveis

### CT-F05-01: A página de gestão do evento tem o campo de check-in por código

- **Verifica:** CA-F05-01 (R04, R10), CX-08 (o check-in fica na página de gestão do próprio evento); decisão D4 da spec
- **Passos:**
  ```bash
  echo "página de gestão de EA: $(abrir "$J/a" "/organizador/eventos/$EA")"
  echo "seção: $(tem "$J/a" 'id="secao-checkin"') | formulário: $(tem "$J/a" 'id="checkin-form"') | ação: $(tem "$J/a" "action=\"/organizador/eventos/$EA/checkin\"") | campo: $(tem "$J/a" 'name="code"') | token: $(tem "$J/a" 'name="_csrf"') | mensagem: $(tem "$J/a" 'id="checkin-mensagem"')"
  secao "$J/a" | sed 's/<[^>]*>/ /g' | tr -s ' '; echo
  ED=$(criar_evento "$J/a" "Check-in rascunho $RUN" 5); echo "ED=$ED"
  echo "rascunho: $(abrir "$J/a" "/organizador/eventos/$ED") | seção: $(tem "$J/a" 'id="secao-checkin"') | ação: $(tem "$J/a" "action=\"/organizador/eventos/$ED/checkin\"") | campo: $(tem "$J/a" 'name="code"')"
  echo "código de EA no rascunho: $(checkin "$J/a" "$ED" "$(codigo "$T5")")"
  ```
- **Resultado esperado:** `página de gestão de EA: 200`; `seção: 1 | formulário: 1 | ação: 1 | campo: 1 | token: 1 | mensagem: 0` (o formulário aponta para o próprio evento e ainda não há mensagem); o texto da seção contém `Check-in`, `Código do ingresso` e `Validar entrada`; `ED=evt_…`; `rascunho: 200 | seção: 1 | ação: 1 | campo: 1`; `código de EA no rascunho: 302 /organizador/eventos/<ED> | Ingresso inválido para este evento`.
- **Evidência a registrar:** saída completa.

### CT-F05-02: Ingresso confirmado: `Entrada liberada`, depois `Ingresso já utilizado`, sem mudar o status

- **Verifica:** CX-09, CA-F05-02 (linhas 4 e 5 de R10), CA-F05-03 (R10)
- **Passos:**
  ```bash
  C1=$(codigo "$T1"); echo "T1=$T1 código=$C1 | antes: $(estado "$T1")"
  echo "1º check-in: $(checkin "$J/a" "$EA" "$C1")"
  H1=$(sql "SELECT checked_in_at FROM tickets WHERE id = '$T1'")
  echo "depois: $(estado "$T1") | Meus ingressos: $(ingresso "$T1" status)"
  echo "recarregar a página: $(abrir "$J/a" "/organizador/eventos/$EA") | mensagem: [$(mensagem "$J/a")]"
  echo "2º check-in: $(checkin "$J/a" "$EA" "$C1")"
  echo "depois: $(estado "$T1") | checked_in_at mantido: $([ "$(sql "SELECT checked_in_at FROM tickets WHERE id = '$T1'")" = "$H1" ] && echo sim || echo não)"
  echo "check-ins no evento: $(sql "SELECT count(*) FROM tickets WHERE event_id = '$EA' AND checked_in_at IS NOT NULL")"
  ```
- **Resultado esperado:** `antes: STOREFRONT|CONFIRMED|f`; `1º check-in: 302 /organizador/eventos/<EA> | Entrada liberada`; `depois: STOREFRONT|CONFIRMED|t | Meus ingressos: confirmado` (marcado como usado, status igual); `recarregar a página: 200 | mensagem: []` (a mensagem aparece uma vez e recarregar não repete o check-in); `2º check-in: 302 /organizador/eventos/<EA> | Ingresso já utilizado`; `depois: STOREFRONT|CONFIRMED|t | checked_in_at mantido: sim`; `check-ins no evento: 1`.
- **Evidência a registrar:** saída completa.

### CT-F05-03: O código é normalizado (espaços nas pontas e minúsculas); código vazio ou inexistente é inválido

- **Verifica:** CA-F05-02 (linha 1 de R10); decisão D2 da spec
- **Passos:**
  ```bash
  C5=$(codigo "$T5"); C5MIN=$(printf '%s' "$C5" | tr 'A-Z' 'a-z'); echo "T5=$T5 código=$C5"
  echo "[  $C5MIN  ]: $(checkin "$J/a" "$EA" "  $C5MIN  ") | $(estado "$T5")"
  echo "[$C5]: $(checkin "$J/a" "$EA" "$C5")"
  for c in "" "   " INEXIST1 "$C5$C5" "$(printf '%s' "$C5" | cut -c1-4) $(printf '%s' "$C5" | cut -c5-8)"; do
    echo "[$c]: $(checkin "$J/a" "$EA" "$c")"
  done
  R=$(postar "$J/a" "/organizador/eventos/$EA/checkin"); abrir "$J/a" "/organizador/eventos/$EA" > /dev/null
  echo "sem o campo code: $R | $(mensagem "$J/a")"
  ```
- **Resultado esperado:** `[  <código em minúsculas>  ]: 302 /organizador/eventos/<EA> | Entrada liberada | STOREFRONT|CONFIRMED|t`; `[<código>]: 302 … | Ingresso já utilizado`; as cinco linhas seguintes (vazio, só espaços, `INEXIST1`, código repetido duas vezes, código com espaço no meio) terminam em `| Ingresso inválido para este evento`; `sem o campo code: 302 /organizador/eventos/<EA> | Ingresso inválido para este evento`.
- **Evidência a registrar:** saída completa.

### CT-F05-04: Ingresso pendente ou recusado: `Ingresso não confirmado`, sem marcar o ingresso

- **Verifica:** CX-09, CA-F05-02 (linha 3 de R10)
- **Passos:** (o check-in do ingresso pendente roda logo depois da compra, antes dos 30 s do gateway)
  ```bash
  T3=$(comprar "$EA" 4000000000000003); C3=$(codigo "$T3")
  echo "T3=$T3 status: $(ingresso "$T3" status) | check-in: $(checkin "$J/a" "$EA" "$C3") | depois: $(estado "$T3")"
  C2=$(codigo "$T2")
  echo "T2=$T2 status: $(ingresso "$T2" status) | check-in: $(checkin "$J/a" "$EA" "$C2") | depois: $(estado "$T2")"
  echo "T2 de novo: $(checkin "$J/a" "$EA" "$C2") | T3 de novo: $(checkin "$J/a" "$EA" "$C3")"
  ```
- **Resultado esperado:** `T3=tkt_… status: pendente | check-in: 302 /organizador/eventos/<EA> | Ingresso não confirmado | depois: STOREFRONT|PENDING|f`; `T2=tkt_… status: recusado | check-in: 302 … | Ingresso não confirmado | depois: STOREFRONT|DECLINED|f`; na última linha, as duas mensagens continuam `Ingresso não confirmado` (nunca `Ingresso já utilizado`).
- **Evidência a registrar:** saída completa.

### CT-F05-05: Código de ingresso de outro evento: `Ingresso inválido para este evento`

- **Verifica:** CX-08, CA-F05-02 (linha 1 de R10 e precedência sobre a linha 4), CA-F05-04 (R10, R13)
- **Passos:**
  ```bash
  C4=$(codigo "$T4"); echo "T4=$T4 (de EA2) código=$C4 | antes: $(estado "$T4")"
  echo "em EA, outro evento do mesmo organizador: $(checkin "$J/a" "$EA" "$C4")"
  echo "em EB, evento do organizador B: $(checkin "$J/b" "$EB" "$C4")"
  echo "depois das tentativas: $(estado "$T4")"
  echo "no próprio evento EA2: $(checkin "$J/a" "$EA2" "$C4")"
  echo "código já usado de EA (T1) em EA2: $(checkin "$J/a" "$EA2" "$C1")"
  ```
- **Resultado esperado:** `antes: STOREFRONT|CONFIRMED|f`; `em EA, …: 302 /organizador/eventos/<EA> | Ingresso inválido para este evento`; `em EB, …: 302 /organizador/eventos/<EB> | Ingresso inválido para este evento` (o organizador B não descobre nada sobre o ingresso de A); `depois das tentativas: STOREFRONT|CONFIRMED|f`; `no próprio evento EA2: 302 /organizador/eventos/<EA2> | Entrada liberada`; `código já usado de EA (T1) em EA2: 302 … | Ingresso inválido para este evento`.
- **Evidência a registrar:** saída completa.

### CT-F05-06: O organizador B não faz check-in num evento de A pela URL direta; participante e visitante não acessam

- **Verifica:** CA-F05-04, CX-08 (R13)
- **Passos:**
  ```bash
  C6=$(codigo "$T6"); echo "T6=$T6 | antes: $(estado "$T6")"
  echo "B POST no evento de A: $(postar "$J/b" "/organizador/eventos/$EA/checkin" "code=$C6")"
  echo "  'Evento não encontrado.': $(corpo "$J/b" | grep -cF 'Evento não encontrado.') | dados do evento ou do ingresso: $(corpo "$J/b" | grep -c -e "$EA" -e "Check-in A $RUN" -e "$C6")"
  echo "B POST sem código: $(postar "$J/b" "/organizador/eventos/$EA/checkin" "code=")"
  echo "B GET da página de A: $(abrir "$J/b" "/organizador/eventos/$EA") | seção de check-in: $(grep -c 'secao-checkin' "$J/b.html")"
  echo "B POST em evento inexistente: $(postar "$J/b" /organizador/eventos/evt_zzzzzzzz/checkin "code=$C6") | 'Evento não encontrado.': $(corpo "$J/b" | grep -cF 'Evento não encontrado.')"
  echo "participante: $(postar "$J/p" "/organizador/eventos/$EA/checkin" "code=$C6")"
  echo "visitante: $(postar "$J/v" "/organizador/eventos/$EA/checkin" "code=$C6")"
  echo "depois das tentativas: $(estado "$T6")"
  echo "A no próprio evento: $(checkin "$J/a" "$EA" "$C6")"
  ```
- **Resultado esperado:** `antes: STOREFRONT|CONFIRMED|f`; `B POST no evento de A: 404` (sem destino); `'Evento não encontrado.': 1 | dados do evento ou do ingresso: 0`; `B POST sem código: 404` (a guarda de propriedade vem antes do código); `B GET da página de A: 404 | seção de check-in: 0`; `B POST em evento inexistente: 404 | 'Evento não encontrado.': 1` (mesma resposta do evento alheio); `participante: 403`; `visitante: 302 /entrar`; `depois das tentativas: STOREFRONT|CONFIRMED|f` (nada foi gravado); `A no próprio evento: 302 /organizador/eventos/<EA> | Entrada liberada`.
- **Evidência a registrar:** saída completa.

### CT-F05-07: Evento cancelado: o campo continua; código do evento → `Evento cancelado`; código de outro evento → inválido

- **Verifica:** CA-F05-02 (linha 2 de R10 e precedências 1 > 2 e 2 > 3, 4, 5), CA-F05-01 (campo em evento cancelado); decisão D1 da spec
- **Passos:** (o cancelamento é simulado no banco; a F07 é da W5)
  ```bash
  TC3=$(comprar "$EC" 4000000000000003)
  C_TC1=$(codigo "$TC1"); C_TC2=$(codigo "$TC2"); C_TC3=$(codigo "$TC3")
  echo "antes de cancelar, TC2: $(checkin "$J/a" "$EC" "$C_TC2")"
  sql "UPDATE events SET status = 'CANCELLED', cancelled_at = now() WHERE id = '$EC' AND status = 'PUBLISHED'" > /dev/null
  echo "status no banco: $(sql "SELECT status FROM events WHERE id = '$EC'")"
  echo "página: $(abrir "$J/a" "/organizador/eventos/$EC") | status: $(tr '\n' ' ' < "$J/a.html" | sed -n 's#.*id="evento-status"[^>]*>\([^<]*\)<.*#\1#p') | seção: $(tem "$J/a" 'id="secao-checkin"') | ação: $(tem "$J/a" "action=\"/organizador/eventos/$EC/checkin\"") | campo: $(tem "$J/a" 'name="code"')"
  echo "confirmado sem check-in (TC1, $(estado "$TC1")): $(checkin "$J/a" "$EC" "$C_TC1")"
  echo "confirmado já usado (TC2, $(estado "$TC2")): $(checkin "$J/a" "$EC" "$C_TC2")"
  echo "pendente (TC3, $(estado "$TC3")): $(checkin "$J/a" "$EC" "$C_TC3")"
  echo "código de outro evento (T5, de EA): $(checkin "$J/a" "$EC" "$C5")"
  echo "código inexistente: $(checkin "$J/a" "$EC" INEXIST1)"
  echo "depois: TC1 $(estado "$TC1") | TC3 $(estado "$TC3")"
  ```
- **Resultado esperado:** `antes de cancelar, TC2: 302 /organizador/eventos/<EC> | Entrada liberada`; `status no banco: CANCELLED`; `página: 200 | status: cancelado | seção: 1 | ação: 1 | campo: 1`; `confirmado sem check-in (TC1, STOREFRONT|CONFIRMED|f): 302 … | Evento cancelado`; `confirmado já usado (TC2, STOREFRONT|CONFIRMED|t): 302 … | Evento cancelado`; `pendente (TC3, STOREFRONT|PENDING|f): 302 … | Evento cancelado`; `código de outro evento (T5, de EA): 302 … | Ingresso inválido para este evento`; `código inexistente: 302 … | Ingresso inválido para este evento`; `depois: TC1 STOREFRONT|CONFIRMED|f | TC3 STOREFRONT|PENDING|f` (nenhum ingresso do evento cancelado foi marcado). Se o item demorar mais de 30 s desde a compra de `TC3`, o status dele pode já aparecer como `CONFIRMED`; a mensagem continua `Evento cancelado` e `checked_in_at` continua `f`.
- **Evidência a registrar:** saída completa.

### CT-F05-08: Ingressos de canal `PARTNER_API`, sem participante, recebem o mesmo tratamento

- **Verifica:** CX-09 ("o mesmo vale para ingressos comprados pela API"), CA-F05-02, CA-F05-03 (R10)
- **Passos:** (a F04 ainda não está na `main`: os ingressos da API são inseridos no banco com as colunas do PRD, seção 7; a compra HTTP pela API é verificada no contrato da F07)
  ```bash
  read -r TA1 CA1 <<< "$(ingresso_api "$EA" CONFIRMED)"
  read -r TA2 CA2 <<< "$(ingresso_api "$EA" PENDING)"
  read -r TA3 CA3 <<< "$(ingresso_api "$EA" DECLINED)"
  for t in "$TA1" "$TA2" "$TA3"; do
    echo "$t: $(sql "SELECT channel, participant_id IS NULL, status, checked_in_at IS NOT NULL FROM tickets WHERE id = '$t'")"
  done
  echo "API confirmado: $(checkin "$J/a" "$EA" "$CA1")"
  echo "API confirmado de novo: $(checkin "$J/a" "$EA" "$CA1")"
  echo "API pendente: $(checkin "$J/a" "$EA" "$CA2")"
  echo "API recusado: $(checkin "$J/a" "$EA" "$CA3")"
  echo "API confirmado em outro evento (EA2): $(checkin "$J/a" "$EA2" "$CA1")"
  for t in "$TA1" "$TA2" "$TA3"; do echo "$t: $(estado "$t")"; done
  ```
- **Resultado esperado:** `PARTNER_API|t|CONFIRMED|f`, `PARTNER_API|t|PENDING|f` e `PARTNER_API|t|DECLINED|f`; `API confirmado: 302 /organizador/eventos/<EA> | Entrada liberada`; `API confirmado de novo: 302 … | Ingresso já utilizado`; `API pendente: 302 … | Ingresso não confirmado`; `API recusado: 302 … | Ingresso não confirmado`; `API confirmado em outro evento (EA2): 302 /organizador/eventos/<EA2> | Ingresso inválido para este evento`; ao final, `PARTNER_API|CONFIRMED|t`, `PARTNER_API|PENDING|f` e `PARTNER_API|DECLINED|f`.
- **Evidência a registrar:** saída completa.

### CT-F05-09: Check-ins simultâneos do mesmo código liberam a entrada uma vez só (três rodadas)

- **Verifica:** CA-F05-03, CA-F05-02 (linhas 4 e 5 de R10 sob concorrência)
- **Passos:** (dez sessões do organizador A, uma por requisição, para que cada uma receba a própria mensagem; `xargs -P 10` dispara os dez POSTs juntos)
  ```bash
  for i in 1 2 3 4 5 6 7 8 9 10; do
    login "$J/c$i" organizador.a@catraca.test catraca123 > /dev/null && token "$J/c$i" > "$J/c$i.tok" || echo "sessão $i falhou"
  done
  for T in "$K1" "$K2" "$K3"; do
    C=$(codigo "$T"); echo "rodada $T ($C):"
    seq 10 | xargs -P 10 -I{} sh -c 'curl -s -o /dev/null -w "%{http_code}\n" -b "$1/c$2" -c "$1/c$2" \
        --data-urlencode "_csrf=$(cat "$1/c$2.tok")" --data-urlencode "code=$3" "$4/organizador/eventos/$5/checkin"' \
        _ "$J" {} "$C" "$WEB" "$EA" | sort | uniq -c
    for i in 1 2 3 4 5 6 7 8 9 10; do abrir "$J/c$i" "/organizador/eventos/$EA" > /dev/null; mensagem "$J/c$i"; done | sort | uniq -c
    echo "banco: $(sql "SELECT status, count(checked_in_at) FROM tickets WHERE id = '$T' GROUP BY status")"
  done
  ```
- **Resultado esperado:** nenhuma linha `sessão N falhou`; em **cada** rodada: `10 302` (nenhum outro status); mensagens `1 Entrada liberada` e `9 Ingresso já utilizado`; `banco: CONFIRMED|1`.
- **Evidência a registrar:** saída completa das três rodadas.

### CT-F05-10: Gates verdes com os testes automatizados da F05

- **Verifica:** CA-F05-01 a CA-F05-04, CX-08, CX-09 (cobertura automatizada: tabela-verdade de R10, cada linha e precedência com PostgreSQL real, corridas determinísticas de check-in duplo e de check-in com cancelamento, guarda de propriedade; seção 10 da spec)
- **Passos:**
  ```bash
  ./scripts/gates.sh 2>&1 | tee "$J/gates.log"; echo "exit=${PIPESTATUS[0]}"
  ESC=$(printf '\033'); sed "s/${ESC}\[[0-9;]*m//g" "$J/gates.log" > "$J/gates.txt"   # remove cores ANSI
  for t in CheckinCodeTest CheckinRulesTest CheckinServiceIntegrationTest CheckinConcurrencyTest \
           CheckinFlowIntegrationTest web.CheckinSectionTest web.CheckinPagesIntegrationTest; do
    printf '%s: ' "$t"
    grep -E "Tests run: [1-9][0-9]*, Failures: 0, Errors: 0, Skipped: 0.*in br\.com\.catraca\.checkin\.${t}([^A-Za-z0-9_]|$)" \
      "$J/gates.txt" | wc -l
  done
  ```
- **Resultado esperado:** `exit=0`, e cada uma das 7 classes aparece com contagem `1` (rodou ao menos um teste, sem falha, erro ou teste pulado).
- **Evidência a registrar:** trecho do log com o resumo dos testes da F05 e o código de saída.

### CT-F05-11: O script de aceitação da F05 passa contra o ambiente no modo padrão

- **Verifica:** CA-F05-01 a CA-F05-04, CX-08, CX-09 (critérios com o produto no ar, automatizados em `scripts/aceitacao/F05.sh`; seção 10 da spec)
- **Passos:** (o ambiente continua o mesmo subido por `./scripts/up.sh`)
  ```bash
  test -x scripts/aceitacao/F05.sh && echo "script executável"
  ./scripts/aceitacao/F05.sh 2>&1 | tee "$J/aceitacao.log"; echo "código de saída: ${PIPESTATUS[0]}"
  echo "itens ok: $(grep -cE '^ok CT-F05-0[1-9]' "$J/aceitacao.log") | falhas: $(grep -c '^FALHA' "$J/aceitacao.log")"
  ```
- **Resultado esperado:** `script executável`; `código de saída: 0`; `itens ok: 9 | falhas: 0` (uma linha `ok` para cada item de `CT-F05-01` a `CT-F05-09`).
- **Evidência a registrar:** saída completa do script e o código de saída.

Ao final: `rm -rf "$J"` e `./scripts/down.sh`.

## 3. Mapeamento critério → itens

| Critério do PRD | Itens do contrato |
| --------------- | ----------------- |
| CA-F05-01 | CT-F05-01, CT-F05-07, CT-F05-10, CT-F05-11 |
| CA-F05-02 | CT-F05-02, CT-F05-03, CT-F05-04, CT-F05-05, CT-F05-07, CT-F05-08, CT-F05-09, CT-F05-10, CT-F05-11 |
| CA-F05-03 | CT-F05-02, CT-F05-08, CT-F05-09, CT-F05-10, CT-F05-11 |
| CA-F05-04 | CT-F05-05, CT-F05-06, CT-F05-10, CT-F05-11 |
| CX-08     | CT-F05-01, CT-F05-05, CT-F05-06, CT-F05-10, CT-F05-11 |
| CX-09     | CT-F05-02, CT-F05-04, CT-F05-08, CT-F05-10, CT-F05-11 |

Cada linha de R10 tem pelo menos um item: linha 1 (CT-F05-03, 05, 07, 08), linha 2 (CT-F05-07), linha 3 (CT-F05-04, 08), linha 4 (CT-F05-02, 03, 08, 09), linha 5 (CT-F05-02, 03, 05, 06, 08, 09).

## 4. Fora deste contrato

- **Compra HTTP pela API de parceiros e `checkedIn: true` em `GET /api/partner/tickets/{id}`:** a F04 é implementada em paralelo na W4 e não está na `main` desta avaliação. Aqui o canal `PARTNER_API` é provado com ingressos inseridos no banco (CT-F05-08) e, nos gates, com compras pelo `PurchaseService` que a F04 usa (CT-F05-10). O caminho HTTP real entra no contrato da F07 (W5) e no fluxo de aceitação completo (CI-01).
- **Cancelamento real do evento** (estorno e cancelamento dos ingressos) e o CX-15: no contrato da F07. Aqui o cancelamento é simulado no banco (CT-F05-07). A corrida entre check-in e cancelamento é provada nos gates (`CheckinConcurrencyTest`, CT-F05-10).
- **Indicador Check-ins do painel:** CX-11 e CX-16, nos contratos da F06 e da F07.
- **Interleavings determinísticos do check-in duplo** (transação concorrente que comita ou desfaz enquanto o check-in espera o lock): nos gates (`CheckinConcurrencyTest`, CT-F05-10). O CT-F05-09 prova a propriedade com requisições HTTP simultâneas reais.
- **Ingresso pendente que depois é confirmado e liberado:** nos gates (`CheckinServiceIntegrationTest`, CT-F05-10), para não esperar os 30 a 40 s do gateway aqui.
