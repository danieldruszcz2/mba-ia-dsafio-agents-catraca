# Contrato F03: Vitrine e compra

Acordo entre quem implementa e quem avalia. O avaliador executa **cada item** abaixo; um item só é aprovado com evidência registrada no relatório.

## 1. Pré-requisitos de ambiente

- Clone limpo do commit avaliado, em Linux, com Docker, Git, bash e curl.
- Ambiente subido com `./scripts/up.sh` **no modo padrão** (sem definir `GATEWAY_DELAY_SCALE`), seed carregada automaticamente.
- Todos os comandos rodam em **bash**, na raiz do clone, no mesmo terminal e na ordem deste contrato (os itens reaproveitam variáveis dos anteriores).
- Contas da seed: ver seção Credenciais do README.
- Sessão, CSRF e POST usam os scripts da F01: `scripts/login.sh <email> <senha> <cookiejar>` grava a sessão autenticada no cookie jar; `scripts/csrf.sh <cookiejar>` imprime o token CSRF da sessão (obtido em `GET /csrf`); `scripts/post.sh <cookiejar> <caminho> [campo=valor...]` faz o POST com o token e imprime `HTTP <código>`, depois `Location: <url>`, depois o corpo. O contrato não extrai token de HTML.
- Destinos de redirecionamento aparecem como caminho (`/entrar`, `/meus-ingressos?compra=…`): os ajudantes tiram o prefixo `http://localhost:8080`, se vier.
- Tempo total estimado: ~6 min, mais os gates (CT-F03-16) e o script de aceitação (CT-F03-17, ~2 min).

### 1.1 Ajudantes (cole uma vez)

```bash
export WEB=http://localhost:8080
RUN=$(date +%s)                                   # sufixo único desta execução
FUTURO=$(date -d '+30 days' '+%Y-%m-%dT20:00' 2>/dev/null || date -v+30d '+%Y-%m-%dT20:00')
J=$(mktemp -d)                                    # cookie jars e respostas
: > "$J/v"                                        # visitante: cookie jar que nunca faz login

# ---------- F01: sessão, CSRF e POST (scripts do harness) ----------
login() { ./scripts/login.sh "$2" "$3" "$1"; }    # login JAR EMAIL SENHA
token() { ./scripts/csrf.sh "$1"; }               # token CSRF da sessão do JAR
# postar JAR CAMINHO [campo=valor ...]: POST por scripts/post.sh; imprime "STATUS DESTINO"
# (DESTINO vazio sem redirecionamento); a saída inteira do post.sh fica em JAR.out
postar() {
  local jar=$1; ./scripts/post.sh "$@" > "$jar.out"
  echo "$(sed -n '1s/^HTTP \([0-9]*\).*/\1/p' "$jar.out") $(sed -n '2s/^Location:[[:space:]]*//p' "$jar.out" | tr -d '\r' | sed "s#^$WEB##")"
}
corpo() { sed '1,2d' "$1.out" | tr '\n' ' '; }    # corpo da última resposta do postar, numa linha
# abrir JAR CAMINHO: GET com a sessão do JAR; imprime "STATUS DESTINO"; corpo em JAR.html
abrir() { curl -s -o "$1.html" -b "$1" -c "$1" -w '%{http_code} %{redirect_url}\n' "$WEB$2" | sed "s#$WEB##"; }

# ---------- Leitura do HTML pelos ganchos data-* ----------
linhas() { tr '\n' ' ' | awk '{ gsub(/<\/(li|tr)>/, "&\n"); print }'; }      # um <li>/<tr> por linha
col()    { sed -n "s#.*data-col=\"$1\"[^>]*>\([^<]*\)<.*#\1#p"  | sed 's/^ *//; s/ *$//'; }
role()   { sed -n "s#.*data-role=\"$1\"[^>]*>\([^<]*\)<.*#\1#p" | sed 's/^ *//; s/ *$//'; }
texto()  { sed 's/<[^>]*>/ /g' | tr -s ' '; }                                  # texto visível

# ---------- F02: eventos do organizador A (rotas e campos da spec da F02) ----------
criar_evento() {                                  # criar_evento NOME LOTACAO PRECO → imprime evt_... (vazio se não for 302)
  postar "$J/org" /organizador/eventos "name=$1" "startsAt=$FUTURO" "venue=Bar do Contrato" \
    "capacity=$2" "price=$3" | sed -n 's#^302 /organizador/eventos/\(evt_[A-Za-z0-9]*\)$#\1#p'; }
publicar()      { postar "$J/org" "/organizador/eventos/$1/publicar"; }
editar_evento() {                                 # editar_evento EVT NOME LOTACAO PRECO → "STATUS DESTINO"
  postar "$J/org" "/organizador/eventos/$1/editar" "name=$2" "startsAt=$FUTURO" "venue=Bar do Contrato" \
    "capacity=$3" "price=$4"; }

# ---------- Banco (serviço db do compose; usuário e banco: ver spec, seção 11) ----------
sql() { docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At -c "$1"; }

# ---------- Vitrine e Meus ingressos (F03) ----------
comprar() { postar "$1" "/eventos/$2/comprar" "cardNumber=$3"; }               # comprar JAR EVT CARTAO
# comprar_cronometrado JAR EVT CARTAO: a mesma compra por curl direto (token do csrf.sh) → "STATUS DESTINO TEMPO"
comprar_cronometrado() {
  curl -s -o /dev/null -b "$1" -c "$1" -w '%{http_code} %{redirect_url} %{time_total}\n' \
    --data-urlencode "_csrf=$(token "$1")" --data-urlencode "cardNumber=$3" "$WEB/eventos/$2/comprar" \
    | sed "s#$WEB##"; }
tkt()           { sed -n 's#.*[?&]compra=\(tkt_[A-Za-z0-9]*\).*#\1#p'; }       # id do ingresso no destino
ingresso()      { curl -s -b "$1" "$WEB/meus-ingressos" | linhas | grep "data-ticket-id=\"$2\"" | col "$3"; }
na_vitrine()    { curl -s "$WEB/" | linhas | grep -c "data-event-id=\"$1\""; }
vagas_vitrine() { curl -s "$WEB/" | linhas | grep "data-event-id=\"$1\"" | col available-seats; }
vagas_evento()  { curl -s "$WEB/eventos/$1" | tr '\n' ' ' | col available-seats; }
```

`ingresso JAR TKT COLUNA` lê uma coluna (`event`, `starts-at`, `status`, `code`, `price`) da linha do ingresso em Meus ingressos. As funções `na_vitrine`, `vagas_vitrine` e `vagas_evento` consultam sem cookie (visitante).

### 1.2 Preparação

```bash
login "$J/org" organizador.a@catraca.test catraca123 && echo "organizador A ok"
login "$J/s" participante@catraca.test catraca123 && echo "participante da seed ok"
BASE=$(criar_evento "Base $RUN" 50 10,00); echo "publicar: $(publicar "$BASE")"; echo "BASE=$BASE"
```

**Esperado:** `organizador A ok`, `participante da seed ok`, `publicar: 302 /organizador/eventos/<BASE>`, `BASE=evt_…`. Se a preparação falhar, todos os itens ficam reprovados com essa evidência.

## 2. Itens verificáveis

### CT-F03-01: Rascunho fica fora da vitrine; publicado aparece com vagas = lotação

- **Verifica:** CX-03, CA-F03-01 (R02, R05)
- **Passos:**
  ```bash
  E1=$(criar_evento "Rascunho $RUN" 5 100,00); echo "E1=$E1"
  echo "rascunho na vitrine: $(na_vitrine "$E1")"
  echo "página do rascunho: $(abrir "$J/v" "/eventos/$E1")"
  echo "publicar: $(publicar "$E1")"
  echo "publicado na vitrine: $(na_vitrine "$E1") | vagas: $(vagas_vitrine "$E1")"
  curl -s "$WEB/" | linhas | grep "data-event-id=\"$E1\"" | texto
  echo "página do evento: $(abrir "$J/v" "/eventos/$E1")"
  echo "vagas na página: $(tr '\n' ' ' < "$J/v.html" | col available-seats) | formulário de compra: $(grep -c 'data-role="purchase-form"' "$J/v.html")"
  ```
- **Resultado esperado:** `E1=evt_…`; `rascunho na vitrine: 0`; `página do rascunho: 404`; `publicar: 302 /organizador/eventos/<E1>`; `publicado na vitrine: 1 | vagas: 5`; o texto do item contém `Rascunho <RUN>`, `R$ 100,00` e `Vagas disponíveis: 5`; `página do evento: 200`; `vagas na página: 5 | formulário de compra: 1`. Todas as consultas à vitrine sem login (visitante).
- **Evidência a registrar:** saída completa dos comandos.

### CT-F03-02: Evento cancelado sai da vitrine e não vende

- **Verifica:** CA-F03-01 (R02, R05)
- **Passos:** (a F07 ainda não existe; o cancelamento é simulado direto no banco, com a transição `PUBLISHED → CANCELLED` que os triggers da F01 permitem)
  ```bash
  E2=$(criar_evento "Cancelado $RUN" 5 100,00); publicar "$E2" >/dev/null
  echo "publicado na vitrine: $(na_vitrine "$E2")"
  sql "UPDATE events SET status = 'CANCELLED', cancelled_at = now() WHERE id = '$E2'" >/dev/null
  echo "status no banco: $(sql "SELECT status FROM events WHERE id = '$E2'")"
  echo "cancelado na vitrine: $(na_vitrine "$E2")"
  echo "página do cancelado: $(abrir "$J/v" "/eventos/$E2") | dados do evento na página: $(grep -c "Cancelado $RUN" "$J/v.html")"
  echo "compra no cancelado: $(comprar "$J/s" "$E2" 4000000000000001)"
  echo "ingressos: $(sql "SELECT count(*) FROM tickets WHERE event_id = '$E2'")"
  ```
- **Resultado esperado:** `publicado na vitrine: 1`; `status no banco: CANCELLED`; `cancelado na vitrine: 0`; `página do cancelado: 404 | dados do evento na página: 0`; `compra no cancelado: 404`; `ingressos: 0`.
- **Evidência a registrar:** saída completa.

### CT-F03-03: Visitante vê a vitrine e, ao tentar comprar, vai para o login; organizador não compra

- **Verifica:** CX-02 (parte do visitante), CA-F03-01 (R06); decisões D3 e D4 da spec
- **Passos:**
  ```bash
  : > "$J/vc"                                     # visitante que tenta comprar e depois entra
  echo "vitrine sem login: $(abrir "$J/v" /)"
  echo "página do evento: $(abrir "$J/vc" "/eventos/$BASE") | formulário: $(grep -c 'data-role="purchase-form"' "$J/vc.html")"
  echo "meus ingressos do visitante: $(abrir "$J/v" /meus-ingressos)"
  ANTES=$(sql "SELECT count(*) FROM tickets WHERE event_id = '$BASE'")
  echo "compra do visitante: $(comprar "$J/vc" "$BASE" 4000000000000001)"
  login "$J/vc" participante@catraca.test catraca123 && echo "o mesmo visitante entrou como participante"
  echo "ingressos: antes=$ANTES depois=$(sql "SELECT count(*) FROM tickets WHERE event_id = '$BASE'")"
  echo "organizador na página do evento: $(abrir "$J/org" "/eventos/$BASE") | formulário: $(grep -c 'data-role="purchase-form"' "$J/org.html")"
  echo "aviso: $(tr '\n' ' ' < "$J/org.html" | role organizer-notice)"
  echo "compra do organizador: $(comprar "$J/org" "$BASE" 4000000000000001)"
  echo "meus ingressos do organizador: $(abrir "$J/org" /meus-ingressos)"
  echo "ingressos: $(sql "SELECT count(*) FROM tickets WHERE event_id = '$BASE'")"
  ```
- **Resultado esperado:** `vitrine sem login: 200`; `página do evento: 200 | formulário: 1`; `meus ingressos do visitante: 302 /entrar`; `compra do visitante: 302 /entrar` (página de login da F01; o POST de compra não é guardado para depois do login); `o mesmo visitante entrou como participante`; `ingressos: antes=N depois=N`, com o mesmo N (nada foi criado, nem depois do login); `organizador na página do evento: 200 | formulário: 0`; `aviso: Compras são feitas com uma conta de participante.`; `compra do organizador: 403`; `meus ingressos do organizador: 403`; `ingressos: N`.
- **Evidência a registrar:** saída completa.

### CT-F03-04: Participante criado pelo cadastro compra; o ingresso nasce pendente, ocupa vaga e aparece em Meus ingressos

- **Verifica:** CX-02, CA-F03-02, CA-F03-08 (R06, R09)
- **Passos:**
  ```bash
  EMAIL_P="comprador.$RUN@exemplo.test"
  : > "$J/cad"
  echo "cadastro: $(postar "$J/cad" /cadastro "name=Comprador $RUN" "email=$EMAIL_P" "password=segredo123")"
  login "$J/p" "$EMAIL_P" segredo123 && echo "login do novo participante ok"
  E4=$(criar_evento "Compra $RUN" 3 100,00); publicar "$E4" >/dev/null
  echo "vagas antes: $(vagas_evento "$E4")"
  R=$(comprar_cronometrado "$J/p" "$E4" 4000000000000003); echo "resposta: $R"; TP=$(echo "$R" | tkt); echo "TP=$TP"
  echo "status logo após: $(ingresso "$J/p" "$TP" status)"
  echo "vagas depois: página=$(vagas_evento "$E4") vitrine=$(vagas_vitrine "$E4")"
  curl -s -b "$J/p" "$WEB/meus-ingressos" | linhas | grep "data-ticket-id=\"$TP\"" | texto
  echo "evento=$(ingresso "$J/p" "$TP" event) | status=$(ingresso "$J/p" "$TP" status) | código=$(ingresso "$J/p" "$TP" code)"
  ```
- **Resultado esperado:** `cadastro: 302 /entrar?cadastrado` (cadastro da F01, sem login automático); `login do novo participante ok`; `vagas antes: 3`; `resposta: 302 /meus-ingressos?compra=tkt_… <tempo>`, com **tempo < 2,0 s** (o cartão `0003` leva no mínimo 30 s no gateway, então a resposta não esperou por ele); `TP=tkt_…`; `status logo após: pendente`; `vagas depois: página=2 vitrine=2`; a linha em Meus ingressos mostra `Compra <RUN>`, a data do evento, `pendente`, um código de 8 caracteres e `R$ 100,00`; a última linha repete evento, `pendente` e o código.
- **Evidência a registrar:** saída completa.

### CT-F03-05: Gateway rápido: `0001` confirmado em até 5 s; `0002` e outro final recusados entre 2 e 5 s

- **Verifica:** CA-F03-03 (R08)
- **Passos:**
  ```bash
  docker compose exec -T app printenv GATEWAY_DELAY_SCALE; echo "(linha vazia acima = variável não definida)"
  docker compose logs app | grep 'Gateway simulado ativo' | tail -n 1
  E5=$(criar_evento "Gateway rapido $RUN" 10 100,00); publicar "$E5" >/dev/null
  for final in 0001 0002 9999; do
    T=$(comprar "$J/s" "$E5" "400000000000$final" | tkt)
    sleep 1; A=$(ingresso "$J/s" "$T" status)
    sleep 4; B=$(ingresso "$J/s" "$T" status)
    echo "final $final ($T): 1s=$A 5s=$B"
  done
  sql "SELECT t.card_last4, t.status, round(EXTRACT(EPOCH FROM (j.processed_at - t.created_at))::numeric, 2)
       FROM tickets t JOIN payment_jobs j ON j.ticket_id = t.id WHERE t.event_id = '$E5' ORDER BY t.created_at"
  ```
- **Resultado esperado:** a variável não está definida (ou vale `1`); o log mostra `Gateway simulado ativo: fator de atraso 1.0`; `final 0001 (…): 1s=pendente 5s=confirmado`; `final 0002 (…): 1s=pendente 5s=recusado`; `final 9999 (…): 1s=pendente 5s=recusado`; na consulta, `0001|CONFIRMED|x`, `0002|DECLINED|x`, `9999|DECLINED|x`, com cada `x` (segundos entre a compra e a resposta aplicada) **entre 2,0 e 5,0**.
- **Evidência a registrar:** saída completa.

### CT-F03-06: Gateway lento: `0003` e `0004` respondem entre 30 e 40 s

- **Verifica:** CA-F03-03 (R08)
- **Passos:** (~40 s)
  ```bash
  E6=$(criar_evento "Gateway lento $RUN" 10 100,00); publicar "$E6" >/dev/null
  L3=$(comprar "$J/s" "$E6" 4000000000000003 | tkt); L4=$(comprar "$J/s" "$E6" 4000000000000004 | tkt)
  sleep 30; echo "30s: 0003=$(ingresso "$J/s" "$L3" status) 0004=$(ingresso "$J/s" "$L4" status)"
  sleep 10; echo "40s: 0003=$(ingresso "$J/s" "$L3" status) 0004=$(ingresso "$J/s" "$L4" status)"
  sql "SELECT t.card_last4, t.status, round(EXTRACT(EPOCH FROM (j.processed_at - t.created_at))::numeric, 2)
       FROM tickets t JOIN payment_jobs j ON j.ticket_id = t.id WHERE t.event_id = '$E6' ORDER BY t.created_at"
  ```
- **Resultado esperado:** `30s: 0003=pendente 0004=pendente`; `40s: 0003=confirmado 0004=recusado`; na consulta, `0003|CONFIRMED|x` e `0004|DECLINED|x`, com cada `x` **entre 30,0 e 40,0**.
- **Evidência a registrar:** saída completa.

### CT-F03-07: Cartão sem 16 dígitos é rejeitado antes de criar o ingresso

- **Verifica:** CA-F03-04 (PRD, seção 5)
- **Passos:**
  ```bash
  E7=$(criar_evento "Cartao invalido $RUN" 1 100,00); publicar "$E7" >/dev/null
  for c in 400000000000001 40000000000000011 400000000000000A "4000 0000 0000 0001" ""; do
    S=$(comprar "$J/s" "$E7" "$c" | cut -d' ' -f1)
    echo "[$c] $S | $(corpo "$J/s" | role purchase-error)"
  done
  echo "ingressos: $(sql "SELECT count(*) FROM tickets WHERE event_id = '$E7'") | vagas: $(vagas_evento "$E7")"
  # a validação vem antes da disponibilidade do evento e da lotação
  echo "cartão inválido em evento cancelado: $(comprar "$J/s" "$E2" 123 | cut -d' ' -f1)"
  echo "ocupa a única vaga: $(comprar "$J/s" "$E7" 4000000000000003 | cut -d' ' -f1)"
  echo "cartão inválido em evento esgotado: $(comprar "$J/s" "$E7" 400000000000001 | cut -d' ' -f1)"
  echo "cartão válido em evento esgotado: $(comprar "$J/s" "$E7" 4000000000000001 | cut -d' ' -f1)"
  echo "ingressos: $(sql "SELECT count(*) FROM tickets WHERE event_id = '$E7'")"
  ```
- **Resultado esperado:** as cinco tentativas respondem `422`, cada uma com `Informe os 16 dígitos do número do cartão, sem espaços.`; `ingressos: 0 | vagas: 1`; `cartão inválido em evento cancelado: 422`; `ocupa a única vaga: 302`; `cartão inválido em evento esgotado: 422`; `cartão válido em evento esgotado: 409`; `ingressos: 1`.
- **Evidência a registrar:** saída completa.

### CT-F03-08: Ingresso recusado libera a vaga

- **Verifica:** CA-F03-05 (R05, R08)
- **Passos:**
  ```bash
  E8=$(criar_evento "Recusa $RUN" 1 100,00); publicar "$E8" >/dev/null
  T8=$(comprar "$J/s" "$E8" 4000000000000002 | tkt)
  echo "logo após: vagas=$(vagas_evento "$E8") esgotado=$(curl -s "$WEB/eventos/$E8" | grep -c 'data-role="sold-out"')"
  sleep 5
  echo "5s: status=$(ingresso "$J/s" "$T8" status) vagas=$(vagas_evento "$E8") formulário=$(curl -s "$WEB/eventos/$E8" | grep -c 'data-role="purchase-form"')"
  echo "nova compra na vaga liberada: $(comprar "$J/s" "$E8" 4000000000000001 | cut -d' ' -f1)"
  ```
- **Resultado esperado:** `logo após: vagas=0 esgotado=1`; `5s: status=recusado vagas=1 formulário=1`; `nova compra na vaga liberada: 302`.
- **Evidência a registrar:** saída completa.

### CT-F03-09: Sem vaga, a vitrine exibe "Ingressos esgotados" no lugar da compra e como resposta à tentativa

- **Verifica:** CA-F03-06 (R07)
- **Passos:**
  ```bash
  E9=$(criar_evento "Esgota $RUN" 1 100,00); publicar "$E9" >/dev/null
  echo "P vê o formulário: $(curl -s -b "$J/p" "$WEB/eventos/$E9" | grep -c 'data-role="purchase-form"')"
  echo "S compra a última vaga: $(comprar "$J/s" "$E9" 4000000000000001 | cut -d' ' -f1)"
  echo "página: $(curl -s "$WEB/eventos/$E9" | tr '\n' ' ' | role sold-out) | campo do cartão: $(curl -s "$WEB/eventos/$E9" | grep -c 'name="cardNumber"')"
  curl -s "$WEB/" | linhas | grep "data-event-id=\"$E9\"" | texto
  echo "P tenta comprar: $(comprar "$J/p" "$E9" 4000000000000001 | cut -d' ' -f1)"
  echo "resposta da tentativa: $(corpo "$J/p" | role sold-out)"
  echo "ingressos: $(sql "SELECT count(*) FROM tickets WHERE event_id = '$E9'")"
  ```
- **Resultado esperado:** `P vê o formulário: 1`; `S compra a última vaga: 302`; `página: Ingressos esgotados | campo do cartão: 0`; o item da vitrine contém `Vagas disponíveis: 0` e `Ingressos esgotados`; `P tenta comprar: 409`; `resposta da tentativa: Ingressos esgotados`; `ingressos: 1`.
- **Evidência a registrar:** saída completa.

### CT-F03-10: 30 compras simultâneas num evento de lotação 5 → exatamente 5 aceitas (duas rodadas)

- **Verifica:** CA-F03-07 (R07)
- **Passos:** (mesmo participante e mesmo cookie jar, só leitura; o token vem de `scripts/csrf.sh`; `xargs -P 30` dispara as 30 requisições juntas)
  ```bash
  TOKEN=$(token "$J/s")
  for rodada in 1 2; do
    EV=$(criar_evento "Pico $RUN-$rodada" 5 50,00); publicar "$EV" >/dev/null
    echo "rodada $rodada ($EV):"
    seq 30 | xargs -P 30 -I{} curl -s -o /dev/null -w '%{http_code}\n' -b "$J/s" \
        --data-urlencode "_csrf=$TOKEN" --data-urlencode "cardNumber=4000000000000001" \
        "$WEB/eventos/$EV/comprar" | sort | uniq -c
    sql "SELECT count(*), count(*) FILTER (WHERE status IN ('PENDING','CONFIRMED')) FROM tickets WHERE event_id = '$EV'"
    echo "vagas na vitrine: $(vagas_vitrine "$EV")"
  done
  ```
- **Resultado esperado:** em **cada** rodada, `5 302` e `25 409` (compra aceita redireciona; esgotado responde 409), nenhum outro status; consulta `5|5` (só 5 ingressos criados no total, todos ocupando vaga); `vagas na vitrine: 0`.
- **Evidência a registrar:** saída completa das duas rodadas.

### CT-F03-11: Código único de 8 caracteres; Meus ingressos mostra só os próprios ingressos, com evento, rótulo e código

- **Verifica:** CA-F03-08 (R09)
- **Passos:**
  ```bash
  curl -s -b "$J/s" "$WEB/meus-ingressos" | linhas | grep 'data-ticket-id=' > "$J/s-ing.txt"
  echo "linhas: $(wc -l < "$J/s-ing.txt")"
  echo "códigos fora do formato: $(col code < "$J/s-ing.txt" | grep -cvE '^[A-HJ-NP-Z2-9]{8}$')"
  echo "códigos repetidos: $(col code < "$J/s-ing.txt" | sort | uniq -d | wc -l)"
  echo "linhas com evento/status/código: $(col event < "$J/s-ing.txt" | grep -c .)/$(col status < "$J/s-ing.txt" | grep -c .)/$(col code < "$J/s-ing.txt" | grep -c .)"
  col status < "$J/s-ing.txt" | sort | uniq -c
  echo "ingresso de P na lista de S: $(grep -c "$TP" "$J/s-ing.txt") | na lista de P: $(curl -s -b "$J/p" "$WEB/meus-ingressos" | grep -c "$TP")"
  sql "SELECT count(*), count(DISTINCT code), count(*) FILTER (WHERE code !~ '^[A-HJ-NP-Z2-9]{8}$') FROM tickets"
  sql "SELECT indexdef FROM pg_indexes WHERE tablename = 'tickets' AND indexdef ILIKE 'CREATE UNIQUE%(code)%'"
  ```
- **Resultado esperado:** `linhas` > 0 (ingressos de S comprados nos itens anteriores); `códigos fora do formato: 0`; `códigos repetidos: 0`; `linhas com evento/status/código: N/N/N`, com N igual a `linhas`; a contagem de status só tem rótulos do PRD (`pendente`, `confirmado`, `recusado`, `cancelado`, `estornado`), nada em inglês; `ingresso de P na lista de S: 0 | na lista de P: 1` ou mais; consulta `N|N|0` (total = distintos, nenhum fora do formato); uma linha com o índice único em `code`.
- **Evidência a registrar:** saída completa.

### CT-F03-12: O ingresso grava o preço vigente na compra

- **Verifica:** CA-F03-09 (R03)
- **Passos:**
  ```bash
  E12=$(criar_evento "Preco $RUN" 5 123,45); publicar "$E12" >/dev/null
  T12=$(comprar "$J/s" "$E12" 4000000000000001 | tkt)
  sql "SELECT t.price_cents, e.price_cents FROM tickets t JOIN events e ON e.id = t.event_id WHERE t.id = '$T12'"
  echo "Meus ingressos: $(ingresso "$J/s" "$T12" price)"
  ```
- **Resultado esperado:** `12345|12345`; `Meus ingressos: R$ 123,45`.
- **Evidência a registrar:** saída completa.

### CT-F03-13: Com vagas ocupadas, reduzir a lotação abaixo delas é rejeitado e aumentar é aceito

- **Verifica:** CX-04 (R03, R05)
- **Passos:**
  ```bash
  E13=$(criar_evento "Lotacao $RUN" 3 100,00); publicar "$E13" >/dev/null
  echo "compras: $(comprar "$J/s" "$E13" 4000000000000001 | cut -d' ' -f1) $(comprar "$J/s" "$E13" 4000000000000003 | cut -d' ' -f1)"
  echo "vagas: $(vagas_evento "$E13")"
  echo "reduzir para 1: $(editar_evento "$E13" "Lotacao $RUN" 1 100,00)"
  echo "depois: vagas=$(vagas_evento "$E13") lotação=$(sql "SELECT capacity FROM events WHERE id = '$E13'")"
  echo "aumentar para 4: $(editar_evento "$E13" "Lotacao $RUN" 4 100,00)"
  echo "depois: página=$(vagas_evento "$E13") vitrine=$(vagas_vitrine "$E13") lotação=$(sql "SELECT capacity FROM events WHERE id = '$E13'")"
  ```
- **Resultado esperado:** `compras: 302 302`; `vagas: 1`; `reduzir para 1: 422` (rejeição da F02) e depois `vagas=1 lotação=3`; `aumentar para 4: 302 /organizador/eventos/<E13>` e depois `página=2 vitrine=2 lotação=4`.
- **Evidência a registrar:** saída completa.

### CT-F03-14: Depois de mudar o preço, só as compras seguintes gravam o preço novo

- **Verifica:** CX-04, CA-F03-09 (R03)
- **Passos:** (continua no evento do CT-F03-13)
  ```bash
  echo "preço para 150,00: $(editar_evento "$E13" "Lotacao $RUN" 4 150,00)"
  T14=$(comprar "$J/s" "$E13" 4000000000000001 | tkt)
  sql "SELECT price_cents, count(*) FROM tickets WHERE event_id = '$E13' GROUP BY price_cents ORDER BY price_cents"
  echo "compra nova em Meus ingressos: $(ingresso "$J/s" "$T14" price)"
  echo "preço na página do evento: $(curl -s "$WEB/eventos/$E13" | tr '\n' ' ' | col price)"
  ```
- **Resultado esperado:** `preço para 150,00: 302 /organizador/eventos/<E13>`; consulta `10000|2` e `15000|1`; `compra nova em Meus ingressos: R$ 150,00`; `preço na página do evento: R$ 150,00`.
- **Evidência a registrar:** saída completa.

### CT-F03-15: A resposta do gateway só altera ingresso que ainda está pendente

- **Verifica:** CA-F03-10 (R08)
- **Passos:** (~40 s; a F07 ainda não existe, então o cancelamento do ingresso é simulado direto no banco, com a transição `PENDING → CANCELLED` que os triggers da F01 permitem)
  ```bash
  E15=$(criar_evento "So pendente $RUN" 5 100,00); publicar "$E15" >/dev/null
  T15=$(comprar "$J/s" "$E15" 4000000000000003 | tkt); echo "T15=$T15"
  sql "UPDATE tickets SET status = 'CANCELLED' WHERE id = '$T15' AND status = 'PENDING'" >/dev/null
  echo "status depois de simular o cancelamento: $(sql "SELECT status FROM tickets WHERE id = '$T15'")"
  sleep 40
  sql "SELECT t.status, j.outcome, j.processed_at IS NOT NULL FROM tickets t JOIN payment_jobs j ON j.ticket_id = t.id WHERE t.id = '$T15'"
  echo "Meus ingressos: $(ingresso "$J/s" "$T15" status)"
  docker compose logs app | grep "$T15" | grep 'Resposta do gateway'
  ```
- **Resultado esperado:** `T15=tkt_…`; `status depois de simular o cancelamento: CANCELLED`; depois de 40 s, `CANCELLED|APPROVE|t` (a resposta chegou e foi processada, mas não mudou o ingresso); `Meus ingressos: cancelado`; uma linha de log `Resposta do gateway ignorada: <T15> não está pendente (CANCELLED)`.
- **Evidência a registrar:** saída completa.

### CT-F03-16: Gates verdes com os testes automatizados da F03

- **Verifica:** CA-F03-01 a CA-F03-10, CX-02, CX-03, CX-04 (cobertura automatizada; ver seção 10 da spec)
- **Passos:**
  ```bash
  ./scripts/gates.sh 2>&1 | tee "$J/gates.log"; echo "código de saída: ${PIPESTATUS[0]}"
  grep -E 'Tests run:.*br\.com\.catraca\.sales\.' "$J/gates.log"
  ```
- **Resultado esperado:** `código de saída: 0`; há linhas `Tests run: …, Failures: 0, Errors: 0` para, no mínimo, `PurchaseServiceIntegrationTest`, `PurchaseConcurrencyTest`, `PaymentWorkerIntegrationTest`, `SimulatedPaymentGatewayTest`, `web.StorefrontPagesIntegrationTest`, `web.StorefrontPurchaseIntegrationTest`, `web.MyTicketsIntegrationTest` e `SalesFlowIntegrationTest`, todas do pacote `br.com.catraca.sales`.
- **Evidência a registrar:** trecho do log com o resumo dos testes da F03 e o código de saída.

### CT-F03-17: O script de aceitação da F03 passa contra o ambiente no modo padrão

- **Verifica:** CA-F03-01 a CA-F03-10, CX-02, CX-03, CX-04 (critérios com o produto no ar e tempos reais, automatizados em `scripts/aceitacao/F03.sh`; ver seção 10 da spec)
- **Passos:** (~2 min; o ambiente continua o mesmo subido por `./scripts/up.sh`)
  ```bash
  test -x scripts/aceitacao/F03.sh && echo "script executável"
  ./scripts/aceitacao/F03.sh 2>&1 | tee "$J/aceitacao.log"; echo "código de saída: ${PIPESTATUS[0]}"
  echo "itens ok: $(grep -cE '^ok CT-F03-(0[1-9]|1[0-5])' "$J/aceitacao.log") | falhas: $(grep -c '^FALHA' "$J/aceitacao.log")"
  ```
- **Resultado esperado:** `script executável`; `código de saída: 0`; `itens ok: 15 | falhas: 0` (uma linha `ok` para cada item de `CT-F03-01` a `CT-F03-15`).
- **Evidência a registrar:** saída completa do script e o código de saída.

Ao final: `rm -rf "$J"` e `./scripts/down.sh`.

## 3. Mapeamento critério → itens

| Critério do PRD | Itens do contrato |
| --------------- | ----------------- |
| CA-F03-01 | CT-F03-01, CT-F03-02, CT-F03-03, CT-F03-16, CT-F03-17 |
| CA-F03-02 | CT-F03-04, CT-F03-16, CT-F03-17 |
| CA-F03-03 | CT-F03-05, CT-F03-06, CT-F03-16, CT-F03-17 |
| CA-F03-04 | CT-F03-07, CT-F03-16, CT-F03-17 |
| CA-F03-05 | CT-F03-08, CT-F03-16, CT-F03-17 |
| CA-F03-06 | CT-F03-09, CT-F03-08, CT-F03-16, CT-F03-17 |
| CA-F03-07 | CT-F03-10, CT-F03-16, CT-F03-17 |
| CA-F03-08 | CT-F03-04, CT-F03-11, CT-F03-16, CT-F03-17 |
| CA-F03-09 | CT-F03-12, CT-F03-14, CT-F03-16, CT-F03-17 |
| CA-F03-10 | CT-F03-15, CT-F03-16, CT-F03-17 |
| CX-02     | CT-F03-03, CT-F03-04, CT-F03-16, CT-F03-17 |
| CX-03     | CT-F03-01, CT-F03-16, CT-F03-17 |
| CX-04     | CT-F03-13, CT-F03-14, CT-F03-16, CT-F03-17 |

## 4. Fora deste contrato

- **API de parceiros** (compra pela API, `sold_out`, consulta de ingresso da vitrine pela API): CX-06 e CX-07, no contrato da F04.
- **Check-in** de ingressos confirmados, pendentes e recusados: CX-09, no contrato da F05.
- **Painel** (contagem de pendentes, confirmados e receita com preço gravado): CX-11, no contrato da F06.
- **Cancelamento real** do evento (estorno, cancelamento dos pendentes e resposta tardia do gateway depois do cancelamento): CX-13, no contrato da F07. Aqui o cancelamento só é simulado pelo banco (CT-F03-02 e CT-F03-15).
- **Destino depois do login** de quem tentou comprar sem conta (D3: destino padrão da F01, `/`): coberto nos gates (`web.StorefrontPurchaseIntegrationTest.visitorPurchaseIsNotReplayedAfterLogin`, CT-F03-16). Aqui só se verifica que nenhum ingresso é criado (CT-F03-03).
- **Durabilidade do job num reinício do app:** coberta nos gates (`PaymentWorkerIntegrationTest.overdueJobsAfterRestart`, CT-F03-16), não reexecutada à mão para não depender do tempo de subida.
- **Fluxo de aceitação completo** (`scripts/aceitacao.sh`, CI-01): no contrato da F07.
