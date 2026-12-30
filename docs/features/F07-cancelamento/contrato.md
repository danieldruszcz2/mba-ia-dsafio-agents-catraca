# Contrato F07: Cancelamento

Acordo entre quem implementa e quem avalia. O avaliador executa **cada item** abaixo; um item só é aprovado com evidência registrada no relatório.

## 1. Pré-requisitos de ambiente

- Clone limpo do commit avaliado, em Linux, com Docker, Git, bash e curl, numa pasta de nome único (o nome do projeto Compose vem da pasta). F01 a F06 já estão na `main`, e a branch da F07 contém a `main` atual. Não é preciso `jq`: a listagem da API é conferida pelo PostgreSQL do compose (`jsonb`), como no contrato da F04.
- Ambiente subido com `./scripts/up.sh` **no modo padrão** (sem definir `GATEWAY_DELAY_SCALE` nem `PARTNER_API_KEY`), seed carregada automaticamente.
- Todos os comandos rodam em **bash**, na raiz do clone, no mesmo terminal e na ordem deste contrato: os itens reaproveitam variáveis dos anteriores.
- **CT-F07-03, CT-F07-04 e CT-F07-05 rodam em sequência, sem pausa:** o cancelamento precisa acontecer antes de 30 s da compra com o cartão lento `0003` (que responde entre 31 e 38 s), e o CT-F07-05 mede os 10 s de R11 a partir do cancelamento.
- Contas da seed e chave de parceiro: seção Credenciais do README.
- Sessão, CSRF e POST pelos scripts da F01: `scripts/login.sh <email> <senha> <cookiejar>` grava a sessão autenticada no cookie jar; `scripts/post.sh <cookiejar> <caminho> [campo=valor...]` pede um token CSRF novo (`scripts/csrf.sh`), faz o POST e imprime `HTTP <código>`, depois `Location: <url>`, depois o corpo. O endereço vem de `BASE_URL` ou `http://localhost:${APP_PORT:-8080}`. O contrato não extrai token de HTML.
- Interfaces das outras features usadas aqui: vitrine e Meus ingressos com os ganchos `data-*` da F03; API da F04 com `X-Api-Key` (a ordem das chaves de um objeto JSON não importa; corpos de erro comparados como texto exato); check-in da F05 na seção `secao-checkin` (formulário `checkin-form`, campo `code`, `302` para a página de gestão e mensagem em `<p id="checkin-mensagem">` na carga seguinte); painel da F06 nos ids `painel-confirmados`, `painel-pendentes`, `painel-checkins`, `painel-vagas-disponiveis`, `painel-receita` e `painel-estornados`, com o valor como texto direto do elemento.
- Destinos de redirecionamento aparecem como caminho (`/entrar`, `/organizador/eventos/…`): os ajudantes tiram o prefixo do endereço base.
- Tempo estimado: ~6 min nos itens CT-F07-01 a CT-F07-10, mais os gates (CT-F07-11), ~3 min do `F07.sh` (CT-F07-12), ~15 min do fluxo completo num clone novo (CT-F07-13) e ~3 min do derrubar e subir (CT-F07-14).
- **CI-01 depois do merge.** Na avaliação da PR, o CT-F07-13 roda com `REF` igual ao commit avaliado. Depois do merge da F07 na `main` (merge commit, sem squash), uma avaliação nova repete o CT-F07-13 e o CT-F07-14 com `REF=main`, num relatório próprio. Só esse resultado fecha o CI-01.

### 1.1 Ajudantes (cole uma vez)

```bash
export WEB=${BASE_URL:-http://localhost:${APP_PORT:-8080}}
export API=$WEB
export KEY=catraca-parceiro-demo
RUN=$(date +%s)                                   # sufixo único desta execução
FUTURO=$(date -d '+30 days' '+%Y-%m-%dT20:00' 2>/dev/null || date -v+30d '+%Y-%m-%dT20:00')
J=$(mktemp -d)                                    # cookie jars e respostas
: > "$J/v"                                        # visitante: cookie jar que nunca faz login

# ---------- F01: sessão, CSRF e POST (scripts do harness) ----------
login() { ./scripts/login.sh "$2" "$3" "$1"; }    # login JAR EMAIL SENHA
# postar JAR CAMINHO [campo=valor ...] → "STATUS DESTINO" (DESTINO sem o endereço base; vazio sem redirect)
# a saída inteira do post.sh fica em JAR.out
postar() {
  local jar=$1; ./scripts/post.sh "$@" | tr -d '\r' > "$jar.out"
  echo "$(sed -n '1s/^HTTP \([0-9]*\).*/\1/p' "$jar.out") $(sed -n '2s/^Location:[[:space:]]*//p' "$jar.out" | sed "s#^$WEB##")"
}
corpo() { sed '1,2d' "$1.out" | tr '\n' ' '; }    # corpo da última resposta do postar, numa linha
# abrir JAR CAMINHO → "STATUS DESTINO"; corpo em JAR.html
abrir() { curl -s -o "$1.html" -b "$1" -c "$1" -w '%{http_code} %{redirect_url}\n' "$WEB$2" | sed "s#$WEB##"; }

# ---------- Leitura do HTML ----------
linhas()  { tr '\n' ' ' | awk '{ gsub(/<\/(li|tr)>/, "&\n"); print }'; }     # um <li>/<tr> por linha
col()     { sed -n "s#.*data-col=\"$1\"[^>]*>\([^<]*\)<.*#\1#p" | sed 's/^ *//; s/ *$//'; }
idtexto() { tr '\n' ' ' < "$2" | sed -n "s#.*id=\"$1\"[^>]*>\([^<]*\)<.*#\1#p" | sed 's/^ *//; s/ *$//'; }  # idtexto ID ARQUIVO
# secao ARQUIVO KEY: só o trecho da página a partir de id="secao-KEY" até o </section> seguinte
secao()   { tr '\n' ' ' < "$1" | sed -n "s#.*\(id=\"secao-$2\".*\)#\1#p" | sed 's#</section>.*##'; }

# ---------- F02: eventos do organizador A ----------
criar_evento() {                                  # criar_evento NOME LOTACAO PRECO → evt_... (vazio se não for 302)
  postar "$J/org" /organizador/eventos "name=$1" "startsAt=$FUTURO" "venue=Bar do Contrato" \
    "capacity=$2" "price=$3" | sed -n 's#^302 /organizador/eventos/\(evt_[A-Za-z0-9]*\)$#\1#p'; }
publicar()      { postar "$J/org" "/organizador/eventos/$1/publicar"; }
editar_evento() {                                 # editar_evento EVT NOME LOTACAO PRECO → "STATUS DESTINO"
  postar "$J/org" "/organizador/eventos/$1/editar" "name=$2" "startsAt=$FUTURO" "venue=Bar do Contrato" \
    "capacity=$3" "price=$4"; }

# ---------- Banco e JSON (serviço db do compose, usuário e banco catraca) ----------
sql() { docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At -c "$1"; }
# json ARQUIVO "CONSULTA": a CONSULTA vê o JSON do ARQUIVO como j (jsonb) na CTE doc (ajudante do contrato da F04)
json() {
  { printf 'with doc as (select $json$'; cat "$1"; printf '$json$::jsonb as j)\n'; printf '%s;\n' "$2"; } \
    | docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At
}

# ---------- F03: vitrine e Meus ingressos ----------
comprar()       { postar "$1" "/eventos/$2/comprar" "cardNumber=$3"; }           # comprar JAR EVT CARTAO
tkt()           { sed -n 's#.*[?&]compra=\(tkt_[A-Za-z0-9]*\).*#\1#p'; }         # id do ingresso no destino
ingresso()      { curl -s -b "$1" "$WEB/meus-ingressos" | linhas | grep "data-ticket-id=\"$2\"" | col "$3"; }
na_vitrine()    { curl -s "$WEB/" | linhas | grep -c "data-event-id=\"$1\""; }
vagas_vitrine() { curl -s "$WEB/" | linhas | grep "data-event-id=\"$1\"" | col available-seats; }

# ---------- F04: API de parceiros ----------
lista()     { curl -s -o "$J/lista.json" -w '%{http_code}' -H "X-Api-Key: $KEY" "$API/api/partner/events"; }
na_api()    { lista > /dev/null; json "$J/lista.json" "select count(*) from doc, jsonb_array_elements(j) e where e->>'id' = '$1'"; }
api_vagas() { lista > /dev/null; json "$J/lista.json" "select e->>'availableSeats' from doc, jsonb_array_elements(j) e where e->>'id' = '$1'"; }
# api_comprar EVT CARTAO → "STATUS TICKET_ID" (TICKET_ID vazio se não for 202); corpo em $J/api.out
api_comprar() {
  local s; s=$(curl -s -o "$J/api.out" -w '%{http_code}' -X POST -H "X-Api-Key: $KEY" \
    -H 'Content-Type: application/json' \
    --data "{\"buyerEmail\":\"parceiro.$RUN@exemplo.test\",\"cardNumber\":\"$2\"}" \
    "$API/api/partner/events/$1/purchases")
  echo "$s $(sed -n 's/.*"ticketId":"\(tkt_[A-Za-z0-9]*\)".*/\1/p' "$J/api.out")"
}
# campos de GET /api/partner/tickets/{id} (objeto plano, chaves únicas)
api_ticket()    { curl -s -H "X-Api-Key: $KEY" "$API/api/partner/tickets/$1"; }
api_status()    { api_ticket "$1" | sed -n 's/.*"status":"\([a-z]*\)".*/\1/p'; }
api_checkedin() { api_ticket "$1" | sed -n 's/.*"checkedIn":\([a-z]*\).*/\1/p'; }
api_codigo()    { api_ticket "$1" | sed -n 's/.*"code":"\([A-Z0-9]*\)".*/\1/p'; }

# ---------- F05 e F06: check-in e painel, como organizador A ----------
# checkin EVT CODIGO → "STATUS DESTINO | mensagem" (resposta do POST e mensagem da carga seguinte)
checkin() {
  local r; r=$(postar "$J/org" "/organizador/eventos/$1/checkin" "code=$2")
  abrir "$J/org" "/organizador/eventos/$1" > /dev/null; echo "$r | $(idtexto checkin-mensagem "$J/org.html")"; }
painel() {                                        # painel EVT → os seis valores do painel
  abrir "$J/org" "/organizador/eventos/$1" > /dev/null
  for k in confirmados pendentes checkins vagas-disponiveis receita estornados; do
    printf '%s=%s ' "$k" "$(idtexto "painel-$k" "$J/org.html")"; done; echo; }

# ---------- F07 ----------
cancelar() { postar "$1" "/organizador/eventos/$2/cancelar"; }                    # cancelar JAR EVT
```

### 1.2 Preparação

```bash
login "$J/org" organizador.a@catraca.test catraca123 && echo "organizador A ok"
login "$J/b"   organizador.b@catraca.test catraca123 && echo "organizador B ok"
login "$J/s"   participante@catraca.test  catraca123 && echo "participante ok"
echo "API: $(lista)"
docker compose exec -T app printenv GATEWAY_DELAY_SCALE; echo "(linha vazia acima = modo padrão)"
F07_COMMIT=$(git rev-parse HEAD); echo "commit avaliado: $F07_COMMIT"
```

**Esperado:** as três linhas `login ok: …` do `login.sh`, cada uma seguida de `organizador A ok`, `organizador B ok` e `participante ok`; `API: 200`; a variável vazia (ou `1`); o hash do commit avaliado. Se a preparação falhar, todos os itens ficam reprovados com essa evidência.

## 2. Itens verificáveis

### CT-F07-01: A seção de cancelamento aparece só no evento publicado, por último, e só para o dono

- **Verifica:** CA-F07-01 (R11, R04); decisão D4 da spec (seção ausente em rascunho)
- **Passos:**
  ```bash
  E1=$(criar_evento "Secao $RUN" 5 100,00); echo "E1=$E1"
  echo "rascunho: $(abrir "$J/org" "/organizador/eventos/$E1") | seção: $(grep -c 'id="secao-cancelamento"' "$J/org.html")"
  echo "publicar: $(publicar "$E1")"
  echo "publicado: $(abrir "$J/org" "/organizador/eventos/$E1") | seção: $(grep -c 'id="secao-cancelamento"' "$J/org.html")"
  S=$(secao "$J/org.html" cancelamento)
  echo "título: $(echo "$S" | grep -c '<h2>Cancelamento</h2>') | formulário: $(echo "$S" | grep -c 'id="acao-cancelar"') | action: $(echo "$S" | grep -c "action=\"/organizador/eventos/$E1/cancelar\"") | csrf: $(echo "$S" | grep -c 'name="_csrf"') | botão: $(echo "$S" | grep -c 'Cancelar evento')"
  echo "aviso: $(idtexto cancelamento-aviso "$J/org.html")"
  echo "ordem das seções: $(grep -o 'id="secao-\(painel\|checkin\|cancelamento\)"' "$J/org.html" | tr '\n' ' ')"
  echo "B: $(abrir "$J/b" "/organizador/eventos/$E1") | seção: $(grep -c 'secao-cancelamento' "$J/b.html") | dados: $(grep -c -e "$E1" -e "Secao $RUN" "$J/b.html")"
  sql "SELECT status, cancelled_at IS NULL FROM events WHERE id = '$E1'"
  ```
- **Resultado esperado:** `E1=evt_…`; `rascunho: 200 | seção: 0`; `publicar: 302 /organizador/eventos/<E1>`; `publicado: 200 | seção: 1`; `título: 1 | formulário: 1 | action: 1 | csrf: 1 | botão: 1`; `aviso: O cancelamento é irreversível: o evento sai da vitrine e da API de parceiros, para de vender e não pode mais ser editado nem publicado. Ingressos confirmados passam a estornados e pendentes, a cancelados.`; `ordem das seções: id="secao-painel" id="secao-checkin" id="secao-cancelamento"` (cancelamento por último); `B: 404 | seção: 0 | dados: 0`; banco `PUBLISHED|t` (abrir a página não cancela nada).
- **Evidência a registrar:** saída completa dos comandos.

### CT-F07-02: Rascunho, evento alheio, participante, visitante e POST sem CSRF não cancelam

- **Verifica:** CA-F07-01 (R11, R13); decisão D4 da spec
- **Passos:**
  ```bash
  ER=$(criar_evento "Rascunho cancelar $RUN" 5 100,00); echo "ER=$ER"
  echo "cancelar rascunho: $(cancelar "$J/org" "$ER") | mensagem: $(corpo "$J/org" | grep -cF 'Só eventos publicados podem ser cancelados.') | layout do organizador: $(corpo "$J/org" | grep -c 'nav-sair')"
  EA=$(criar_evento "Alheio $RUN" 5 123,45); publicar "$EA" > /dev/null; echo "EA=$EA"
  echo "B cancela evento de A: $(cancelar "$J/b" "$EA") | não encontrado: $(corpo "$J/b" | grep -cF 'Evento não encontrado.') | dados: $(corpo "$J/b" | grep -c -e "$EA" -e "Alheio $RUN" -e '123,45')"
  echo "inexistente: $(cancelar "$J/org" evt_zzzzzzzz) | não encontrado: $(corpo "$J/org" | grep -cF 'Evento não encontrado.')"
  echo "participante: $(cancelar "$J/s" "$EA")"
  echo "visitante: $(cancelar "$J/v" "$EA")"
  echo "sem CSRF: $(curl -s -o /dev/null -w '%{http_code}' -b "$J/org" -X POST "$WEB/organizador/eventos/$EA/cancelar")"
  echo "GET na rota: $(curl -s -o /dev/null -w '%{http_code}' -b "$J/org" "$WEB/organizador/eventos/$EA/cancelar")"
  sql "SELECT name, status, cancelled_at IS NULL FROM events WHERE id IN ('$ER','$EA') ORDER BY name"
  ```
- **Resultado esperado:** `cancelar rascunho: 409` (sem destino) `| mensagem: 1 | layout do organizador: 1` (o formulário `nav-sair` da navegação da F01 aparece: a view de erro recebeu o `currentUser`); `B cancela evento de A: 404 | não encontrado: 1 | dados: 0`; `inexistente: 404 | não encontrado: 1`; `participante: 403`; `visitante: 302 /entrar`; `sem CSRF: 403`; `GET na rota: 405`; banco `Alheio <RUN>|PUBLISHED|t` e `Rascunho cancelar <RUN>|DRAFT|t` (nada mudou). Um `500` em qualquer POST reprova o item.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F07-03: Cenário antes do cancelamento: ingressos em todos os status, pela vitrine e pela API

- **Verifica:** CX-13, CX-14, CX-16 (estado de partida: compras da API valem igual às da vitrine; painel antes) (R05, R06, R10, R12)
- **Passos:** (rode CT-F07-03, CT-F07-04 e CT-F07-05 em sequência, sem pausa)
  ```bash
  EK=$(criar_evento "Cancelamento $RUN" 6 100,00); echo "publicar: $(publicar "$EK")"; echo "EK=$EK"
  T1=$(comprar "$J/s" "$EK" 4000000000000001 | tkt)                  # vitrine, aprovado em 2–4 s
  read -r S2 T2 <<< "$(api_comprar "$EK" 4000000000000001)"         # API, aprovado em 2–4 s
  T5=$(comprar "$J/s" "$EK" 4000000000000002 | tkt)                  # vitrine, recusado em 2–4 s
  T3=$(comprar "$J/s" "$EK" 4000000000000003 | tkt); LENTA=$SECONDS  # vitrine, aprovado em 31–38 s
  read -r S4 T4 <<< "$(api_comprar "$EK" 4000000000000004)"         # API, recusado em 31–38 s
  echo "T1=$T1 T2=$T2 ($S2) T3=$T3 T4=$T4 ($S4) T5=$T5"
  sleep 6
  echo "antes: T1=$(api_status "$T1") T2=$(api_status "$T2") T3=$(api_status "$T3") T4=$(api_status "$T4") T5=$(api_status "$T5")"
  C1=$(ingresso "$J/s" "$T1" code); echo "check-in de T1: $(checkin "$EK" "$C1")"
  echo "painel antes: $(painel "$EK")"
  echo "vitrine: $(na_vitrine "$EK") vagas=$(vagas_vitrine "$EK") | API: $(na_api "$EK") availableSeats=$(api_vagas "$EK")"
  echo "segundos desde a compra lenta: $((SECONDS - LENTA))"
  ```
- **Resultado esperado:** `publicar: 302 /organizador/eventos/<EK>`; os cinco ids `tkt_…` preenchidos, com `(202)` nas duas compras da API; `antes: T1=confirmed T2=confirmed T3=pending T4=pending T5=declined`; `check-in de T1: 302 /organizador/eventos/<EK> | Entrada liberada`; `painel antes: confirmados=2 pendentes=2 checkins=1 vagas-disponiveis=2 receita=R$ 200,00 estornados=0`; `vitrine: 1 vagas=2 | API: 1 availableSeats=2`; `segundos desde a compra lenta` menor que 20.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F07-04: O organizador cancela o evento publicado pela página de gestão

- **Verifica:** CA-F07-01 (R11, R04), CX-13 (cancelamento antes da resposta do cartão lento)
- **Passos:**
  ```bash
  abrir "$J/org" "/organizador/eventos/$EK" > /dev/null
  echo "formulário antes: $(grep -c "action=\"/organizador/eventos/$EK/cancelar\"" "$J/org.html")"
  T_CANCEL=$SECONDS
  echo "cancelar: $(cancelar "$J/org" "$EK") | segundos desde a compra lenta: $((T_CANCEL - LENTA))"
  echo "página: $(abrir "$J/org" "/organizador/eventos/$EK")"
  echo "mensagem: $(idtexto cancelamento-mensagem "$J/org.html")"
  echo "data: $(idtexto cancelamento-data "$J/org.html")"
  echo "status: $(idtexto evento-status "$J/org.html") | formulário: $(grep -c "/organizador/eventos/$EK/cancelar" "$J/org.html") | aviso: $(grep -c 'id="cancelamento-aviso"' "$J/org.html")"
  sql "SELECT status, 'Evento cancelado em ' || to_char(cancelled_at AT TIME ZONE 'America/Sao_Paulo', 'DD/MM/YYYY HH24:MI'), published_at IS NOT NULL FROM events WHERE id = '$EK'"
  echo "recarregada: $(abrir "$J/org" "/organizador/eventos/$EK") | mensagem de novo: $(grep -c 'id="cancelamento-mensagem"' "$J/org.html")"
  ```
- **Resultado esperado:** `formulário antes: 1`; `cancelar: 302 /organizador/eventos/<EK>`, com `segundos desde a compra lenta` **menor que 30** (se passar, repita CT-F07-03 e CT-F07-04); `página: 200`; `mensagem: Evento cancelado.`; `data: Evento cancelado em DD/MM/AAAA HH:MM`; `status: cancelado | formulário: 0 | aviso: 0`; banco `CANCELLED|Evento cancelado em DD/MM/AAAA HH:MM|t`, com o mesmo texto da linha `data:`; `recarregada: 200 | mensagem de novo: 0` (o flash aparece uma vez).
- **Evidência a registrar:** saída completa dos comandos.

### CT-F07-05: Em até 10 segundos, confirmados ficam estornados e pendentes, cancelados, nos dois canais

- **Verifica:** CA-F07-03 (R11), CX-13 (estornado, cancelado e rótulos em Meus ingressos), CX-14 (`refunded` e `cancelled` em `GET /api/partner/tickets/{id}`)
- **Passos:**
  ```bash
  sql "SELECT status, count(*) FROM tickets WHERE event_id = '$EK' GROUP BY status ORDER BY status"
  echo "segundos desde o cancelamento: $((SECONDS - T_CANCEL))"
  sql "SELECT count(*) FROM tickets WHERE event_id = '$EK' AND status IN ('PENDING','CONFIRMED')"
  echo "API: T1=$(api_status "$T1") T2=$(api_status "$T2") T3=$(api_status "$T3") T4=$(api_status "$T4") T5=$(api_status "$T5") | checkedIn T1=$(api_checkedin "$T1") T2=$(api_checkedin "$T2")"
  echo "Meus ingressos: T1=$(ingresso "$J/s" "$T1" status) T3=$(ingresso "$J/s" "$T3" status) T5=$(ingresso "$J/s" "$T5" status)"
  ```
- **Resultado esperado:** banco `CANCELLED|2`, `DECLINED|1`, `REFUNDED|2`, lido com `segundos desde o cancelamento` **no máximo 10**; `0`; `API: T1=refunded T2=refunded T3=cancelled T4=cancelled T5=declined | checkedIn T1=true T2=false` (o estorno mantém o registro de check-in, decisão D2); `Meus ingressos: T1=estornado T3=cancelado T5=recusado`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F07-06: Evento cancelado sai da vitrine e da API, tem zero vagas e não vende mais

- **Verifica:** CA-F07-05 (R05, R11), CX-13 (fora da vitrine), CX-14 (fora da listagem e compra `404 event_not_available`) (R02)
- **Passos:**
  ```bash
  echo "vitrine: $(na_vitrine "$EK") | página pública: $(abrir "$J/v" "/eventos/$EK") | nome na página: $(grep -c "Cancelamento $RUN" "$J/v.html")"
  echo "compra na vitrine: $(comprar "$J/s" "$EK" 4000000000000001)"
  echo "API lista: $(lista) | evento na lista: $(na_api "$EK")"
  echo "API compra: $(api_comprar "$EK" 4000000000000001) $(cat "$J/api.out")"
  abrir "$J/org" "/organizador/eventos/$EK" > /dev/null
  echo "vagas na gestão: $(idtexto evento-vagas-disponiveis "$J/org.html") | no painel: $(idtexto painel-vagas-disponiveis "$J/org.html")"
  sql "SELECT count(*) FROM tickets WHERE event_id = '$EK'"
  ```
- **Resultado esperado:** `vitrine: 0 | página pública: 404 | nome na página: 0`; `compra na vitrine: 404`; `API lista: 200 | evento na lista: 0`; `API compra: 404` seguido do corpo exato `{"error":"event_not_available"}`; `vagas na gestão: 0 | no painel: 0`; `5` (nenhum ingresso novo).
- **Evidência a registrar:** saída completa dos comandos.

### CT-F07-07: O cancelamento é irreversível: sem edição, publicação nem novo cancelamento, também no banco

- **Verifica:** CA-F07-02 (R11), CX-12 (R11)
- **Passos:**
  ```bash
  abrir "$J/org" "/organizador/eventos/$EK" > /dev/null
  echo "ações na página: editar=$(grep -c "/organizador/eventos/$EK/editar" "$J/org.html") publicar=$(grep -c "/organizador/eventos/$EK/publicar" "$J/org.html") cancelar=$(grep -c "/organizador/eventos/$EK/cancelar" "$J/org.html")"
  MSG='Evento cancelado não pode ser editado nem publicado.'
  echo "GET editar: $(abrir "$J/org" "/organizador/eventos/$EK/editar") | mensagem: $(grep -cF "$MSG" "$J/org.html") | formulário: $(grep -c 'name="capacity"' "$J/org.html")"
  echo "POST editar: $(editar_evento "$EK" "Reaberto $RUN" 10 50,00) | mensagem: $(corpo "$J/org" | grep -cF "$MSG")"
  echo "POST publicar: $(publicar "$EK") | mensagem: $(corpo "$J/org" | grep -cF "$MSG")"
  echo "POST cancelar de novo: $(cancelar "$J/org" "$EK") | mensagem: $(corpo "$J/org" | grep -cF "$MSG")"
  sql "SELECT name, status, capacity, price_cents, to_char(cancelled_at AT TIME ZONE 'America/Sao_Paulo', 'DD/MM/YYYY HH24:MI') FROM events WHERE id = '$EK'"
  echo "banco, voltar a publicado recusado: $(sql "UPDATE events SET status = 'PUBLISHED' WHERE id = '$EK'" 2>&1 | grep -c 'events_cancelled_frozen')"
  echo "banco, mudar lotação recusado: $(sql "UPDATE events SET capacity = 10 WHERE id = '$EK'" 2>&1 | grep -c 'events_cancelled_frozen')"
  sql "SELECT status, capacity FROM events WHERE id = '$EK'"
  ```
- **Resultado esperado:** `ações na página: editar=0 publicar=0 cancelar=0`; `GET editar: 409 | mensagem: 1 | formulário: 0`; `POST editar: 409 | mensagem: 1`; `POST publicar: 409 | mensagem: 1`; `POST cancelar de novo: 409 | mensagem: 1`; banco `Cancelamento <RUN>|CANCELLED|6|10000|<a mesma data do CT-F07-04>`; `banco, voltar a publicado recusado: 1` e `banco, mudar lotação recusado: 1` (o trigger da F01 recusa com `events_cancelled_frozen`, SQLSTATE `23514`); por fim `CANCELLED|6`. Um `500` em qualquer requisição HTTP reprova o item.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F07-08: Check-in em evento cancelado

- **Verifica:** CX-15 (R10, R11)
- **Passos:**
  ```bash
  EO=$(criar_evento "Outro $RUN" 5 100,00); publicar "$EO" > /dev/null; echo "EO=$EO"
  read -r SO TO <<< "$(api_comprar "$EO" 4000000000000001)"; CO=$(sed -n 's/.*"code":"\([A-Z0-9]*\)".*/\1/p' "$J/api.out")
  echo "ingresso de outro evento: $TO ($SO) código=$CO"
  C2=$(api_codigo "$T2"); C3=$(ingresso "$J/s" "$T3" code); C4=$(api_codigo "$T4"); C5=$(ingresso "$J/s" "$T5" code)
  abrir "$J/org" "/organizador/eventos/$EK" > /dev/null; S=$(secao "$J/org.html" checkin)
  echo "seção de check-in: $(echo "$S" | grep -c 'id="checkin-form"') | campo: $(echo "$S" | grep -c 'name="code"') | action: $(echo "$S" | grep -c "action=\"/organizador/eventos/$EK/checkin\"")"
  for par in "T1:$C1" "T2:$C2" "T3:$C3" "T4:$C4" "T5:$C5" "outro evento:$CO" "inexistente:INVALIDO"; do
    echo "[${par%%:*}] $(checkin "$EK" "${par#*:}")"
  done
  sql "SELECT card_last4, status, checked_in_at IS NOT NULL FROM tickets WHERE event_id = '$EK' ORDER BY created_at"
  ```
- **Resultado esperado:** `EO=evt_…`; ingresso de outro evento com `(202)` e código de 8 caracteres; `seção de check-in: 1 | campo: 1 | action: 1` (a F05 mantém o formulário em evento cancelado); `[T1] 302 /organizador/eventos/<EK> | Evento cancelado`, e o mesmo para `[T2]`, `[T3]`, `[T4]` e `[T5]`; `[outro evento] 302 /organizador/eventos/<EK> | Ingresso inválido para este evento`; `[inexistente] 302 /organizador/eventos/<EK> | Ingresso inválido para este evento` (`INVALIDO` tem `I` e `O`, que o gerador de códigos não usa); banco, na ordem das compras: `0001|REFUNDED|t`, `0001|REFUNDED|f`, `0002|DECLINED|f`, `0003|CANCELLED|f`, `0004|CANCELLED|f` (nenhum check-in novo).
- **Evidência a registrar:** saída completa dos comandos.

### CT-F07-09: Painel depois do cancelamento

- **Verifica:** CX-16 (R05, R11, R12), CA-F07-05 (vagas 0)
- **Passos:**
  ```bash
  echo "painel depois: $(painel "$EK")"
  sql "SELECT count(*) FILTER (WHERE status = 'CONFIRMED'), count(*) FILTER (WHERE status = 'PENDING'),
              count(*) FILTER (WHERE status = 'REFUNDED'), coalesce(sum(price_cents) FILTER (WHERE status = 'CONFIRMED'), 0)
       FROM tickets WHERE event_id = '$EK'"
  ```
- **Resultado esperado:** `painel depois: confirmados=0 pendentes=0 checkins=0 vagas-disponiveis=0 receita=R$ 0,00 estornados=2`. Estornados = 2, os dois confirmados de antes (T1 da vitrine e T2 da API); Check-ins = 0, embora T1 tenha entrado, porque ele não está mais confirmado (R12). Banco `0|0|2|0`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F07-10: A resposta tardia do gateway não muda os ingressos (45 s depois da compra lenta)

- **Verifica:** CA-F07-04 (R08, R11), CX-13 (continua cancelado passados 45 s da compra lenta)
- **Passos:** (espera até completar 45 s desde a compra com `0003`)
  ```bash
  ESPERA=$((LENTA + 45 - SECONDS)); [ "$ESPERA" -gt 0 ] && sleep "$ESPERA"
  echo "segundos desde a compra lenta: $((SECONDS - LENTA))"
  echo "API: T3=$(api_status "$T3") T4=$(api_status "$T4") | Meus ingressos: T3=$(ingresso "$J/s" "$T3" status)"
  sql "SELECT t.card_last4, t.status, j.outcome, j.processed_at IS NOT NULL, j.processed_at > e.cancelled_at
       FROM tickets t JOIN payment_jobs j ON j.ticket_id = t.id JOIN events e ON e.id = t.event_id
       WHERE t.id IN ('$T3','$T4') ORDER BY t.card_last4"
  docker compose logs app | grep -e "$T3" -e "$T4" | grep 'Resposta do gateway'
  echo "painel: $(painel "$EK")"
  ```
- **Resultado esperado:** `segundos desde a compra lenta` ≥ 45; `API: T3=cancelled T4=cancelled | Meus ingressos: T3=cancelado`; banco `0003|CANCELLED|APPROVE|t|t` e `0004|CANCELLED|DECLINE|t|t` (as respostas chegaram depois do cancelamento e foram processadas sem efeito); duas linhas de log, `Resposta do gateway ignorada: <T3> não está pendente (CANCELLED)` e a mesma para `<T4>`, e nenhuma `aplicada` para eles; painel igual ao do CT-F07-09.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F07-11: Gates verdes com os testes da F07

- **Verifica:** CA-F07-01 a CA-F07-05, CX-12 a CX-16 (cobertura automatizada, inclusive concorrência entre compra, worker, check-in e cancelamento; seção 10.1 da spec)
- **Passos:**
  ```bash
  ./scripts/gates.sh 2>&1 | tee "$J/gates.log"; echo "exit=${PIPESTATUS[0]}"
  ESC=$(printf '\033'); sed "s/${ESC}\[[0-9;]*m//g" "$J/gates.log" > "$J/gates.txt"   # remove cores ANSI, se houver
  for t in CancellationServiceIntegrationTest CancellationGuardsIntegrationTest LateGatewayResponseIntegrationTest \
           CancellationConcurrencyTest web.CancellationSectionTest web.CancellationPagesIntegrationTest \
           CancellationFlowIntegrationTest; do
    printf '%s: ' "$t"
    grep -E "Tests run: [1-9][0-9]*, Failures: 0, Errors: 0, Skipped: 0.*in br\.com\.catraca\.cancellation\.${t//./\\.}([^A-Za-z0-9_]|$)" \
      "$J/gates.txt" | wc -l
  done
  ```
- **Resultado esperado:** `exit=0`, e cada uma das 7 classes aparece com contagem `1` (rodou ao menos um teste, sem falha, erro ou teste pulado).
- **Evidência a registrar:** última parte do log dos gates e a saída do laço.

### CT-F07-12: O fluxo integrado da F07 passa contra o ambiente no modo padrão

- **Verifica:** CI-01 (fluxo de ponta a ponta com vitrine e API juntas), CA-F07-01 a CA-F07-05, CX-12 a CX-16 (com tempos reais; seção 10.2 da spec)
- **Passos:** (~3 min; o ambiente continua o mesmo subido por `./scripts/up.sh`)
  ```bash
  test -x scripts/aceitacao/F07.sh && echo "script executável"
  echo "modo no git: $(git ls-files -s scripts/aceitacao/F07.sh | cut -d' ' -f1) | CR no arquivo: $(grep -c $'\r' scripts/aceitacao/F07.sh)"
  INI=$SECONDS
  ./scripts/aceitacao/F07.sh 2>&1 | tee "$J/f07.log"; echo "código de saída: ${PIPESTATUS[0]}"
  echo "duração: $((SECONDS - INI)) s"
  echo "passos ok: $(grep -cE '^ok F07-E2E-(0[1-9]|10) ' "$J/f07.log") | falhas: $(grep -c '^FALHA' "$J/f07.log")"
  echo "ordem: $(grep -E '^ok F07-E2E-' "$J/f07.log" | cut -d' ' -f2 | tr '\n' ' ')"
  tail -n 1 "$J/f07.log"
  ```
- **Resultado esperado:** `script executável`; `modo no git: 100755 | CR no arquivo: 0`; `código de saída: 0`; a duração fica registrada (alvo da spec: até 3 min); `passos ok: 10 | falhas: 0`; `ordem: F07-E2E-01 F07-E2E-02 … F07-E2E-10`; última linha `F07: 10 ok, 0 falhas`.
- **Evidência a registrar:** saída completa do script, a duração e o código de saída.

### CT-F07-13: CI-01: o fluxo de aceitação completo passa a partir de um clone limpo da `main`

- **Verifica:** CI-01 (todas as regras, vitrine e API juntas, `scripts/aceitacao.sh` sem argumentos, modo padrão)
- **Passos:** (~15 min; derruba o ambiente do clone avaliado e sobe um clone novo, de nome único, na mesma porta. Na avaliação da PR, defina antes `REF=$F07_COMMIT`; depois do merge, `REF=main`, seção 1)
  ```bash
  REPO=${REPO:-$(git remote get-url origin)}; REF=${REF:-main}; echo "REPO=$REPO REF=$REF"
  ./scripts/down.sh
  CI=$(mktemp -d)/catraca-ci-$RUN
  git clone -q "$REPO" "$CI" && git -C "$CI" checkout -q --detach "$REF"
  git -C "$CI" log -1 --format='%H %s'
  git -C "$CI" merge-base --is-ancestor "$F07_COMMIT" HEAD && echo "contém o commit avaliado da F07"
  echo "arquivos alterados no clone: $(git -C "$CI" status --porcelain | wc -l | tr -d ' ')"
  NSCRIPTS=$(find "$CI/scripts/aceitacao" -name 'F0*.sh' -perm -u+x | wc -l | tr -d ' ')
  ls "$CI/scripts/aceitacao/"; echo "scripts executáveis: $NSCRIPTS"
  cd "$CI"
  ./scripts/up.sh; echo "up: $?"
  docker compose exec -T app printenv GATEWAY_DELAY_SCALE; echo "(linha vazia acima = modo padrão)"
  docker compose logs app | grep -e 'Gateway simulado ativo' -e 'Seed concluída' | tail -n 2
  ./scripts/aceitacao.sh 2>&1 | tee "$J/ci01.log"; echo "código de saída: ${PIPESTATUS[0]}"
  echo "cabeçalhos: $(grep -cE '^== F0[0-9] ==$' "$J/ci01.log") | falhas: $(grep -cE '(^|[[:space:]])FALHA' "$J/ci01.log") | F07: $(grep -cE '^ok F07-E2E-' "$J/ci01.log")"
  grep -E '^== F0[0-9] ==$|^aceitação: ' "$J/ci01.log"
  ```
- **Resultado esperado:** `REPO` e `REF` impressos; o clone está no commit pedido (com `REF=main`, o merge mais recente da `main`); `contém o commit avaliado da F07`; `arquivos alterados no clone: 0`; a pasta lista os scripts de aceitação das features (`F01.sh`, `F03.sh`, `F04.sh`, `F05.sh`, `F06.sh` e `F07.sh`; a F02 não tem script próprio, e o `F07.sh` repete no fluxo integrado os critérios dela que pedem o produto no ar) e `scripts executáveis` igual ao número listado (6); `up: 0`; variável vazia (ou `1`); logs `Gateway simulado ativo: fator de atraso 1.0` e `Seed concluída: 3 contas (criadas: 3, já existentes: 0)` (banco novo: o clone tem projeto e volumes próprios); `código de saída: 0`; `cabeçalhos` igual a `scripts executáveis`, `falhas: 0`, `F07: 10`; um `== F0X ==` por script, em ordem crescente, e a linha final `aceitação: <scripts executáveis> scripts ok`.
- **Evidência a registrar:** saída completa (hash do commit, listagem, log completo do agregador e código de saída).

### CT-F07-14: Derrubar encerra tudo; subir de novo funciona, com a seed

- **Verifica:** CI-01 (ambiente reproduzível a partir do clone limpo, junto com CA-F01-02 e CA-F01-03 na `main` integrada)
- **Passos:** (no clone do CT-F07-13, que continua como diretório atual)
  ```bash
  PROJ=$(docker inspect -f '{{ index .Config.Labels "com.docker.compose.project" }}' "$(docker compose ps -q app)"); echo "projeto: $PROJ"
  ./scripts/down.sh; echo "down: $?"
  echo "containers do projeto: $(docker ps -a -q --filter "label=com.docker.compose.project=$PROJ" | wc -l | tr -d ' ')"
  echo "porta: $(curl -s -o /dev/null -w '%{http_code}' --max-time 3 "$WEB/")"
  ./scripts/up.sh; echo "up: $?"
  echo "containers do projeto rodando: $(docker ps -q --filter "label=com.docker.compose.project=$PROJ" | wc -l | tr -d ' ')"
  docker compose logs app | grep 'Seed concluída' | tail -n 1
  login "$J/org" organizador.a@catraca.test catraca123 && echo "login organizador A ok"
  login "$J/b"   organizador.b@catraca.test catraca123 && echo "login organizador B ok"
  login "$J/s"   participante@catraca.test  catraca123 && echo "login participante ok"
  echo "área do organizador: $(abrir "$J/org" /organizador/eventos) | meus ingressos: $(abrir "$J/s" /meus-ingressos)"
  echo "API: $(lista)"
  sql "SELECT email, role FROM users WHERE email IN ('organizador.a@catraca.test','organizador.b@catraca.test','participante@catraca.test') ORDER BY email"
  ```
- **Resultado esperado:** `projeto: catraca-ci-<RUN>`; `down: 0`; `containers do projeto: 0`; `porta: 000` (nada responde); `up: 0`; containers rodando ≥ 2 (app e banco); log `Seed concluída: 3 contas (criadas: 0, já existentes: 3)`; os três logins `ok`; `área do organizador: 200 | meus ingressos: 200`; `API: 200`; banco com uma linha por conta: `organizador.a@catraca.test|ORGANIZER`, `organizador.b@catraca.test|ORGANIZER`, `participante@catraca.test|PARTICIPANT`.
- **Evidência a registrar:** saída completa dos comandos.

Ao final: `docker compose --profile gates down -v --remove-orphans` (remove containers e volumes do projeto do clone novo), `cd -` e `rm -rf "$J" "$(dirname "$CI")"`. O ambiente do clone avaliado fica derrubado desde o CT-F07-13.

## 3. Mapeamento critério → itens

| Critério do PRD | Itens do contrato |
| --------------- | ----------------- |
| CA-F07-01 | CT-F07-01, CT-F07-02, CT-F07-04, CT-F07-11, CT-F07-12 |
| CA-F07-02 | CT-F07-07, CT-F07-11, CT-F07-12 |
| CA-F07-03 | CT-F07-05, CT-F07-11, CT-F07-12 |
| CA-F07-04 | CT-F07-10, CT-F07-11, CT-F07-12 |
| CA-F07-05 | CT-F07-06, CT-F07-09, CT-F07-11, CT-F07-12 |
| CX-12     | CT-F07-07, CT-F07-11, CT-F07-12 |
| CX-13     | CT-F07-03, CT-F07-04, CT-F07-05, CT-F07-06, CT-F07-10, CT-F07-11, CT-F07-12 |
| CX-14     | CT-F07-03, CT-F07-05, CT-F07-06, CT-F07-11, CT-F07-12 |
| CX-15     | CT-F07-08, CT-F07-11, CT-F07-12 |
| CX-16     | CT-F07-03, CT-F07-09, CT-F07-11, CT-F07-12 |
| CI-01     | CT-F07-12, CT-F07-13, CT-F07-14 |

## 4. Fora deste contrato

- **Critérios próprios de F01 a F06** (cadastro e login, eventos, compra, gateway, API, check-in, painel): avaliados nos contratos de cada feature. Aqui eles só aparecem como parte do fluxo integrado (CT-F07-12 e CT-F07-13), que precisa passar inteiro na `main`.
- **Concorrência entre compra, worker, check-in e cancelamento** (compra que espera o lock e vê o evento indisponível, confirmação do worker no meio do cancelamento, check-in bloqueado pelo estorno, ausência de deadlock): coberta nos gates, `CancellationConcurrencyTest` (CT-F07-11). Não dá para reproduzir com curl de forma determinística.
- **Resposta tardia forçada com relógio ajustável** (`processDueJobs` com `AdjustableClock`): nos gates (CT-F07-11). Aqui a resposta tardia é a real, com os tempos do modo padrão (CT-F07-10).
- **Qualidade visual** (fora do escopo do MVP, PRD 15).
