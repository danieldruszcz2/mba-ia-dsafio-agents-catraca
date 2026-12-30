# Contrato F06: Painel

Acordo entre quem implementa e quem avalia. O avaliador executa **cada item** abaixo; um item só é aprovado com evidência registrada no relatório.

## 1. Pré-requisitos de ambiente

- Clone limpo do commit avaliado, em Linux, com Docker, Git, bash e curl.
- Ambiente subido com `./scripts/up.sh` **no modo padrão** (sem definir `GATEWAY_DELAY_SCALE`), seed carregada automaticamente.
- Todos os comandos rodam em **bash**, na raiz do clone, no mesmo terminal e na ordem deste contrato (os itens reaproveitam as variáveis e funções abaixo). Cole cada bloco de passos inteiro de uma vez: alguns itens dependem de um cartão `0003` ainda pendente, e cada bloco termina bem antes dos 30 s que ele leva no gateway.
- Contas da seed: ver seção Credenciais do README.
- Sessão e POST pelos scripts da F01: `scripts/login.sh <email> <senha> <cookiejar>` grava a sessão autenticada no cookie jar; `scripts/post.sh <cookiejar> <caminho> [campo=valor...]` faz o POST com o token CSRF da sessão e imprime `HTTP <código>`, depois `Location: <url>`, depois o corpo. O endereço vem de `BASE_URL` ou `http://localhost:${APP_PORT:-8080}`.
- **W4 paralela:** a API de parceiros (F04), o check-in (F05) e o cancelamento (F07) não existem nesta branch. As compras são reais, pela vitrine (F03). Check-in, vendas da API e cancelamento são simulados com `psql` no serviço `db`, só com as transições que os triggers da F01 aceitam: check-in em ingresso `CONFIRMED`; evento `PUBLISHED → CANCELLED`; ingresso `CONFIRMED → REFUNDED` e `PENDING → CANCELLED`; `INSERT` de ingresso. Os caminhos reais chegam ao painel no contrato da F07 (seção 4).
- Tempo total estimado: ~2 min de itens manuais (o CT-F06-05 espera ~40 s), mais os gates (CT-F06-08) e o script de aceitação (CT-F06-09, ~2 min).

### 1.1 Ajudantes (cole uma vez)

```bash
export WEB=${BASE_URL:-http://localhost:${APP_PORT:-8080}}
RUN=$(date +%s)                                   # sufixo único desta execução
FUTURO=2030-12-05T21:00                           # datetime-local, interpretado em America/Sao_Paulo
J=$(mktemp -d)                                    # cookie jars e respostas
A=$J/a; B=$J/b; P=$J/p; V=$J/v                    # organizador A, organizador B, participante, visitante
: > "$V"                                          # o visitante nunca faz login

# ---------- F01: sessão e POST (scripts do harness) ----------
login() { ./scripts/login.sh "$2" "$3" "$1"; }    # login JAR EMAIL SENHA
# postar JAR CAMINHO [campo=valor ...] → "STATUS DESTINO" (DESTINO sem o prefixo $WEB; vazio sem redirect)
postar() {
  local jar=$1; ./scripts/post.sh "$@" | tr -d '\r' > "$jar.out"
  echo "$(sed -n '1s/^HTTP \([0-9]*\).*/\1/p' "$jar.out") $(sed -n '2s/^Location:[[:space:]]*//p' "$jar.out" | sed "s#^$WEB##")"
}
# abrir JAR CAMINHO → "STATUS DESTINO"; corpo em JAR.html
abrir() { curl -s -o "$1.html" -b "$1" -c "$1" -w '%{http_code} %{redirect_url}\n' "$WEB$2" | sed "s#$WEB##"; }

# ---------- Leitura da página de gestão pelos ids ----------
# valor JAR ID: texto do elemento com esse id na última página aberta com o JAR
valor() { tr '\n' ' ' < "$1.html" | sed -n "s#.*id=\"$2\"[^>]*>\([^<]*\)<.*#\1#p" | sed 's/^ *//; s/ *$//'; }
# painel JAR EVT: abre a página de gestão e imprime o status HTTP e os seis valores do painel
painel() {
  local st; st=$(abrir "$1" "/organizador/eventos/$2" | cut -d' ' -f1)
  echo "HTTP=$st confirmados=$(valor "$1" painel-confirmados) pendentes=$(valor "$1" painel-pendentes)" \
       "checkins=$(valor "$1" painel-checkins) vagas=$(valor "$1" painel-vagas-disponiveis)" \
       "receita=$(valor "$1" painel-receita) estornados=$(valor "$1" painel-estornados)"
}
# rotulos JAR: rótulos (<dt>) da seção do painel, na ordem, separados por |
rotulos() { sed -n '/id="secao-painel"/,/<\/section>/p' "$1.html" | grep -o '<dt>[^<]*</dt>' | sed -e 's#<dt>##' -e 's#</dt>##' | paste -sd '|' -; }

# ---------- F02: eventos (rotas e campos da spec da F02) ----------
criar_evento() {                                  # criar_evento JAR NOME LOTACAO PRECO → evt_... (vazio se não for 302)
  postar "$1" /organizador/eventos "name=$2" "startsAt=$FUTURO" "venue=Bar do Painel" "capacity=$3" "price=$4" \
    | sed -n 's#^302 /organizador/eventos/\(evt_[a-z0-9]*\)$#\1#p'; }
publicar()      { postar "$A" "/organizador/eventos/$1/publicar"; }
editar_evento() {                                 # editar_evento EVT NOME LOTACAO PRECO → "STATUS DESTINO"
  postar "$A" "/organizador/eventos/$1/editar" "name=$2" "startsAt=$FUTURO" "venue=Bar do Painel" "capacity=$3" "price=$4"; }

# ---------- F03: compra pela vitrine (participante da seed) ----------
comprar() { postar "$P" "/eventos/$1/comprar" "cardNumber=$2"; }               # comprar EVT CARTAO → "STATUS DESTINO"
tkt()     { sed -n 's#.*[?&]compra=\(tkt_[A-Za-z0-9]*\).*#\1#p'; }             # id do ingresso no destino
linhas()  { tr '\n' ' ' | awk '{ gsub(/<\/(li|tr)>/, "&\n"); print }'; }       # um <li>/<tr> por linha
vagas_vitrine() { curl -s "$WEB/" | linhas | grep "data-event-id=\"$1\"" \
                    | sed -n 's#.*data-col="available-seats"[^>]*>\([^<]*\)<.*#\1#p' | sed 's/^ *//; s/ *$//'; }
na_vitrine()    { curl -s "$WEB/" | linhas | grep -c "data-event-id=\"$1\""; }

# ---------- Banco (serviço db do compose, usuário e banco catraca) ----------
sql() { docker compose exec -T db psql -U catraca -d catraca -v ON_ERROR_STOP=1 -At -c "$1"; }
# aguardar TKT STATUS [SEGUNDOS=10]: espera o ingresso chegar ao status; imprime "TKT STATUS_FINAL"
aguardar() {
  local i s=""
  for i in $(seq 1 "${3:-10}"); do
    s=$(sql "SELECT status FROM tickets WHERE id = '$1'"); [ "$s" = "$2" ] && break; sleep 1
  done; echo "$1 $s"; }
# estado EVT: ingressos do evento por status, canal, check-in e preço gravado (verdade do banco)
estado() { sql "SELECT status, channel, checked_in_at IS NOT NULL, price_cents, count(*) FROM tickets
                WHERE event_id = '$1' GROUP BY 1, 2, 3, 4 ORDER BY 1, 2, 3, 4"; }
# vagas_sql EVT: R05 calculada direto no banco
vagas_sql() { sql "SELECT CASE WHEN e.status = 'CANCELLED' THEN 0
                    ELSE e.capacity - count(t.id) FILTER (WHERE t.status IN ('PENDING', 'CONFIRMED')) END
                   FROM events e LEFT JOIN tickets t ON t.event_id = e.id WHERE e.id = '$1' GROUP BY e.id"; }
# checkin_sql TKT: simula o check-in da F05 (só em CONFIRMED)
checkin_sql() { sql "UPDATE tickets SET checked_in_at = now() WHERE id = '$1' AND status = 'CONFIRMED'"; }
# cancelar_sql EVT: simula o cancelamento da F07, numa transação
cancelar_sql() {
  sql "BEGIN;
       UPDATE events SET status = 'CANCELLED', cancelled_at = now() WHERE id = '$1' AND status = 'PUBLISHED';
       UPDATE tickets SET status = 'REFUNDED' WHERE event_id = '$1' AND status = 'CONFIRMED';
       UPDATE tickets SET status = 'CANCELLED' WHERE event_id = '$1' AND status = 'PENDING';
       COMMIT;"; }
# venda_api EVT STATUS PRECO_CENTAVOS CHECKIN(sim|nao): simula uma venda da F04 (canal PARTNER_API, sem conta)
# id tkt_ + 8 [a-z0-9] e código no alfabeto de shared.Ids, como os ingressos reais
venda_api() {
  local id code ck=NULL
  id="tkt_$(LC_ALL=C tr -dc 'a-z0-9' < /dev/urandom | head -c 8)"
  code=$(LC_ALL=C tr -dc 'A-HJ-NP-Z2-9' < /dev/urandom | head -c 8)
  [ "$4" = sim ] && ck="now()"
  sql "INSERT INTO tickets (id, event_id, code, status, price_cents, channel, participant_id,
                            buyer_email, card_last4, checked_in_at, created_at)
       VALUES ('$id', '$1', '$code', '$2', $3, 'PARTNER_API', NULL, 'parceiro.$RUN@exemplo.test', '0001', $ck, now())"; }
```

`painel JAR EVT` imprime uma linha como `HTTP=200 confirmados=3 pendentes=0 checkins=0 vagas=0 receita=R$ 350,00 estornados=0`. Os valores saem dos ids da spec (`painel-confirmados`, `painel-pendentes`, `painel-checkins`, `painel-vagas-disponiveis`, `painel-receita`, `painel-estornados`); a comparação com `R$ 350,00` digitado com espaço comum prova que não há espaço não separável.

### 1.2 Preparação

```bash
login "$A" organizador.a@catraca.test catraca123 && echo "login A ok"
login "$B" organizador.b@catraca.test catraca123 && echo "login B ok"
login "$P" participante@catraca.test catraca123 && echo "login P ok"
```

**Esperado:** `login A ok`, `login B ok`, `login P ok`. Se a preparação falhar, todos os itens ficam reprovados com essa evidência.

## 2. Itens verificáveis

### CT-F06-01: O painel aparece na página de gestão do próprio evento, com os seis indicadores

- **Verifica:** CA-F06-01 (R12), CX-10 (R12)
- **Passos:**
  ```bash
  E1=$(criar_evento "$A" "Painel vazio $RUN" 4 50,00); echo "E1=$E1"
  painel "$A" "$E1"
  echo "seção: $(grep -c 'id="secao-painel"' "$A.html") | título: $(sed -n '/id="secao-painel"/,/<\/section>/p' "$A.html" | grep -c '<h2>Painel</h2>')"
  echo "rótulos: $(rotulos "$A")"
  for id in confirmados pendentes checkins vagas-disponiveis receita estornados; do
    printf '%s ' "painel-$id=$(grep -c "id=\"painel-$id\"" "$A.html")"
  done; echo
  echo "publicar: $(publicar "$E1")"
  painel "$A" "$E1"
  echo "resumo da F02: vagas=$(valor "$A" evento-vagas-disponiveis) preço=$(valor "$A" evento-preco)"
  ```
- **Resultado esperado:** `E1=evt_…`; no rascunho, `HTTP=200 confirmados=0 pendentes=0 checkins=0 vagas=4 receita=R$ 0,00 estornados=0`; `seção: 1 | título: 1`; `rótulos: Confirmados|Pendentes|Check-ins|Vagas disponíveis|Receita|Estornados` (texto exato e nesta ordem); cada um dos seis ids com contagem `1`; `publicar: 302 /organizador/eventos/<E1>`; depois de publicado, a mesma linha do painel (`vagas=4`, `receita=R$ 0,00`); `resumo da F02: vagas=4 preço=R$ 50,00`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F06-02: Definições de R12 com ingressos em todos os status, antes e depois do estorno

- **Verifica:** CA-F06-01, CA-F06-02 (R03, R12)
- **Passos:** (cole o bloco inteiro: leva ~10 s, e o cartão `0003` precisa continuar pendente até o cancelamento simulado)
  ```bash
  E2=$(criar_evento "$A" "Painel status $RUN" 5 80,00); publicar "$E2" >/dev/null; echo "E2=$E2"
  C1=$(comprar "$E2" 4000000000000001 | tkt); C2=$(comprar "$E2" 4000000000000001 | tkt)
  C3=$(comprar "$E2" 4000000000000001 | tkt); R1=$(comprar "$E2" 4000000000000002 | tkt)
  L1=$(comprar "$E2" 4000000000000003 | tkt); echo "compras: $C1 $C2 $C3 $R1 $L1"
  aguardar "$C1" CONFIRMED; aguardar "$C2" CONFIRMED; aguardar "$C3" CONFIRMED; aguardar "$R1" DECLINED
  echo "check-in de C1: $(checkin_sql "$C1")"
  estado "$E2"
  painel "$A" "$E2"
  cancelar_sql "$E2"
  estado "$E2"
  painel "$A" "$E2"
  ```
- **Resultado esperado:**
  - Cinco ids `tkt_…`; `<C1> CONFIRMED`, `<C2> CONFIRMED`, `<C3> CONFIRMED`, `<R1> DECLINED`; `check-in de C1: UPDATE 1`.
  - Banco antes do estorno, nesta ordem: `CONFIRMED|STOREFRONT|f|8000|2`, `CONFIRMED|STOREFRONT|t|8000|1`, `DECLINED|STOREFRONT|f|8000|1`, `PENDING|STOREFRONT|f|8000|1`.
  - Painel antes do estorno: `HTTP=200 confirmados=3 pendentes=1 checkins=1 vagas=1 receita=R$ 240,00 estornados=0`. Confirmados inclui o ingresso com check-in; o recusado não aparece em nenhum número e libera a vaga (5 − 3 − 1 = 1); o pendente não entra na receita (3 × R$ 80,00).
  - Cancelamento simulado: `BEGIN`, `UPDATE 1`, `UPDATE 3`, `UPDATE 1`, `COMMIT`.
  - Banco depois: `CANCELLED|STOREFRONT|f|8000|1`, `DECLINED|STOREFRONT|f|8000|1`, `REFUNDED|STOREFRONT|f|8000|2`, `REFUNDED|STOREFRONT|t|8000|1`.
  - Painel depois: `HTTP=200 confirmados=0 pendentes=0 checkins=0 vagas=0 receita=R$ 0,00 estornados=3`. O estornado que tinha check-in conta só em Estornados (não em Check-ins); estornados, cancelados e recusados ficam fora da receita; evento cancelado tem 0 vagas.
- **Evidência a registrar:** saída completa.

### CT-F06-03: O painel soma as vendas da vitrine e da API

- **Verifica:** CA-F06-03, CA-F06-01 (R12)
- **Passos:** (as duas vendas da API são inseridas no banco com o canal `PARTNER_API` e sem conta de participante, como a F04 grava; a do pendente não tem pagamento agendado e continua pendente)
  ```bash
  E3=$(criar_evento "$A" "Painel canais $RUN" 6 100,00); publicar "$E3" >/dev/null; echo "E3=$E3"
  S1=$(comprar "$E3" 4000000000000001 | tkt); S2=$(comprar "$E3" 4000000000000001 | tkt)
  aguardar "$S1" CONFIRMED; aguardar "$S2" CONFIRMED
  venda_api "$E3" CONFIRMED 10000 sim
  venda_api "$E3" PENDING 10000 nao
  estado "$E3"
  painel "$A" "$E3"
  ```
- **Resultado esperado:** `<S1> CONFIRMED`, `<S2> CONFIRMED`; duas vezes `INSERT 0 1`; banco, nesta ordem: `CONFIRMED|PARTNER_API|t|10000|1`, `CONFIRMED|STOREFRONT|f|10000|2`, `PENDING|PARTNER_API|f|10000|1`; painel `HTTP=200 confirmados=3 pendentes=1 checkins=1 vagas=2 receita=R$ 300,00 estornados=0` (os dois canais somados em todos os indicadores).
- **Evidência a registrar:** saída completa.

### CT-F06-04: Receita com o preço vigente em cada compra (cenário do CX-11)

- **Verifica:** CX-11, CA-F06-02 (R03, R05, R12)
- **Passos:** (~15 s)
  ```bash
  E4=$(criar_evento "$A" "Painel CX11 $RUN" 2 100,00); publicar "$E4" >/dev/null; echo "E4=$E4"
  K1=$(comprar "$E4" 4000000000000001 | tkt); K2=$(comprar "$E4" 4000000000000002 | tkt)
  aguardar "$K1" CONFIRMED; aguardar "$K2" DECLINED
  painel "$A" "$E4"
  K3=$(comprar "$E4" 4000000000000001 | tkt); aguardar "$K3" CONFIRMED
  painel "$A" "$E4"
  echo "editar (150,00 e lotação 3): $(editar_evento "$E4" "Painel CX11 $RUN" 3 150,00)"
  painel "$A" "$E4"
  K4=$(comprar "$E4" 4000000000000001 | tkt); aguardar "$K4" CONFIRMED
  painel "$A" "$E4"
  echo "preço atual do evento: $(valor "$A" evento-preco)"
  sql "SELECT status, price_cents, count(*) FROM tickets WHERE event_id = '$E4' GROUP BY 1, 2 ORDER BY 1, 2"
  ```
- **Resultado esperado:**
  - `<K1> CONFIRMED`, `<K2> DECLINED`; painel `HTTP=200 confirmados=1 pendentes=0 checkins=0 vagas=1 receita=R$ 100,00 estornados=0`.
  - `<K3> CONFIRMED`; painel `HTTP=200 confirmados=2 pendentes=0 checkins=0 vagas=0 receita=R$ 200,00 estornados=0`.
  - `editar (150,00 e lotação 3): 302 /organizador/eventos/<E4>`; painel `HTTP=200 confirmados=2 pendentes=0 checkins=0 vagas=1 receita=R$ 200,00 estornados=0` (mudar o preço não altera a receita já contada).
  - `<K4> CONFIRMED`; painel final **`HTTP=200 confirmados=3 pendentes=0 checkins=0 vagas=0 receita=R$ 350,00 estornados=0`**.
  - `preço atual do evento: R$ 150,00` (a receita não é 3 × R$ 150,00).
  - Banco: `CONFIRMED|10000|2`, `CONFIRMED|15000|1`, `DECLINED|10000|1`.
- **Evidência a registrar:** saída completa.

### CT-F06-05: Com um cartão lento em andamento, Pendentes conta 1 (cenário do CX-11)

- **Verifica:** CX-11, CA-F06-02 (R05, R12)
- **Passos:** (~40 s; continua no evento do CT-F06-04)
  ```bash
  echo "lotação 4: $(editar_evento "$E4" "Painel CX11 $RUN" 4 150,00)"
  L2=$(comprar "$E4" 4000000000000003 | tkt); echo "L2=$L2 status=$(sql "SELECT status FROM tickets WHERE id = '$L2'")"
  painel "$A" "$E4"
  aguardar "$L2" CONFIRMED 45
  painel "$A" "$E4"
  ```
- **Resultado esperado:** `lotação 4: 302 /organizador/eventos/<E4>`; `L2=tkt_… status=PENDING`; com o cartão lento em andamento, `HTTP=200 confirmados=3 pendentes=1 checkins=0 vagas=0 receita=R$ 350,00 estornados=0` (o pendente ocupa a vaga e não entra na receita); depois de 30 a 40 s, `<L2> CONFIRMED` e `HTTP=200 confirmados=4 pendentes=0 checkins=0 vagas=0 receita=R$ 500,00 estornados=0`.
- **Evidência a registrar:** saída completa.

### CT-F06-06: Vagas disponíveis do painel batem com o cálculo de vagas

- **Verifica:** CX-10 (R05, R12)
- **Passos:** (cole o bloco inteiro: o cartão `0003` precisa continuar pendente até o cancelamento simulado)
  ```bash
  E6=$(criar_evento "$A" "Painel vagas $RUN" 3 20,00); publicar "$E6" >/dev/null; echo "E6=$E6"
  V1=$(comprar "$E6" 4000000000000001 | tkt); V2=$(comprar "$E6" 4000000000000003 | tkt)
  aguardar "$V1" CONFIRMED
  painel "$A" "$E6"
  echo "vagas: painel=$(valor "$A" painel-vagas-disponiveis) resumo=$(valor "$A" evento-vagas-disponiveis) vitrine=$(vagas_vitrine "$E6") banco=$(vagas_sql "$E6")"
  cancelar_sql "$E6"
  painel "$A" "$E6"
  echo "vagas: painel=$(valor "$A" painel-vagas-disponiveis) resumo=$(valor "$A" evento-vagas-disponiveis) banco=$(vagas_sql "$E6") | na vitrine: $(na_vitrine "$E6")"
  ```
- **Resultado esperado:** `<V1> CONFIRMED`; painel `HTTP=200 confirmados=1 pendentes=1 checkins=0 vagas=1 receita=R$ 20,00 estornados=0`; `vagas: painel=1 resumo=1 vitrine=1 banco=1`; cancelamento simulado `BEGIN`, `UPDATE 1`, `UPDATE 1`, `UPDATE 1`, `COMMIT`; painel `HTTP=200 confirmados=0 pendentes=0 checkins=0 vagas=0 receita=R$ 0,00 estornados=1`; `vagas: painel=0 resumo=0 banco=0 | na vitrine: 0`.
- **Evidência a registrar:** saída completa.

### CT-F06-07: Só o organizador dono vê o painel do evento

- **Verifica:** CA-F06-04, CX-10 (R13)
- **Passos:** (usa o evento do CT-F06-04 e CT-F06-05)
  ```bash
  painel "$A" "$E4"; echo "A: seção=$(grep -c 'id="secao-painel"' "$A.html")"
  echo "B: $(abrir "$B" "/organizador/eventos/$E4")"
  echo "B vê: não encontrado=$(grep -cF 'Evento não encontrado.' "$B.html") painel=$(grep -c -e 'painel-' -e 'secao-painel' -e '<dt>Receita</dt>' -e '500,00' -e 'Painel CX11' "$B.html")"
  EB=$(criar_evento "$B" "Painel de B $RUN" 2 10,00); echo "EB=$EB"
  painel "$B" "$EB"
  echo "P: $(abrir "$P" "/organizador/eventos/$E4") | painel=$(grep -c -e 'painel-' -e 'secao-painel' "$P.html")"
  echo "V: $(abrir "$V" "/organizador/eventos/$E4") | painel=$(grep -c -e 'painel-' -e 'secao-painel' "$V.html")"
  ```
- **Resultado esperado:** A: `HTTP=200 confirmados=4 pendentes=0 checkins=0 vagas=0 receita=R$ 500,00 estornados=0` (estado final do CT-F06-05) e `seção=1`; `B: 404`; `B vê: não encontrado=1 painel=0` (nenhum número, rótulo ou dado do evento de A); `EB=evt_…` e o painel do evento de B com `HTTP=200 confirmados=0 pendentes=0 checkins=0 vagas=2 receita=R$ 0,00 estornados=0` (os números de A não vazam para outro evento); `P: 403 | painel=0`; `V: 302 /entrar | painel=0`.
- **Evidência a registrar:** saída completa.

### CT-F06-08: Gates verdes com os testes automatizados da F06

- **Verifica:** CA-F06-01 a CA-F06-04, CX-10, CX-11 (cobertura automatizada; ver seção 10 da spec)
- **Passos:**
  ```bash
  ./scripts/gates.sh 2>&1 | tee "$J/gates.log"; echo "exit=${PIPESTATUS[0]}"
  ESC=$(printf '\033'); sed "s/${ESC}\[[0-9;]*m//g" "$J/gates.log" > "$J/gates.txt"   # remove cores ANSI
  for t in DashboardQueriesIntegrationTest DashboardServiceIntegrationTest DashboardSectionTest \
           DashboardPageIntegrationTest DashboardFlowIntegrationTest; do
    printf '%s: ' "$t"
    grep -E "Tests run: [1-9][0-9]*, Failures: 0, Errors: 0, Skipped: 0.*in br\.com\.catraca\.dashboard\.(web\.)?${t}([^A-Za-z0-9_]|$)" \
      "$J/gates.txt" | wc -l
  done
  ```
- **Resultado esperado:** `exit=0`, e cada uma das 5 classes aparece com contagem `1` (rodou ao menos um teste, sem falha, erro ou teste pulado), todas no pacote `br.com.catraca.dashboard` (`DashboardSectionTest` e `DashboardPageIntegrationTest` em `br.com.catraca.dashboard.web`).
- **Evidência a registrar:** última parte do log dos gates e a saída do laço.

### CT-F06-09: O script de aceitação da F06 passa contra o ambiente no modo padrão

- **Verifica:** CA-F06-01 a CA-F06-04, CX-10, CX-11 (itens CT-F06-01 a CT-F06-07 automatizados em `scripts/aceitacao/F06.sh`; ver seção 10 da spec)
- **Passos:** (~2 min; o ambiente continua o mesmo subido por `./scripts/up.sh`)
  ```bash
  test -x scripts/aceitacao/F06.sh && echo "script executável"
  ./scripts/aceitacao/F06.sh 2>&1 | tee "$J/aceitacao.log"; echo "código de saída: ${PIPESTATUS[0]}"
  echo "itens ok: $(grep -cE '^ok CT-F06-0[1-7]' "$J/aceitacao.log") | falhas: $(grep -c '^FALHA' "$J/aceitacao.log")"
  ```
- **Resultado esperado:** `script executável`; `código de saída: 0`; `itens ok: 7 | falhas: 0` (uma linha `ok` para cada item de `CT-F06-01` a `CT-F06-07`).
- **Evidência a registrar:** saída completa do script e o código de saída.

Ao final: `rm -rf "$J"` e `./scripts/down.sh`.

## 3. Mapeamento critério → itens

| Critério do PRD | Itens do contrato |
| --------------- | ----------------- |
| CA-F06-01 | CT-F06-01, CT-F06-02, CT-F06-03, CT-F06-08, CT-F06-09 |
| CA-F06-02 | CT-F06-02, CT-F06-04, CT-F06-05, CT-F06-08, CT-F06-09 |
| CA-F06-03 | CT-F06-03, CT-F06-08, CT-F06-09 |
| CA-F06-04 | CT-F06-07, CT-F06-08, CT-F06-09 |
| CX-10     | CT-F06-01, CT-F06-06, CT-F06-07, CT-F06-08, CT-F06-09 |
| CX-11     | CT-F06-04, CT-F06-05, CT-F06-08, CT-F06-09 |

## 4. Fora deste contrato

- **Compras reais pela API de parceiros chegando ao painel:** a F04 é paralela e não existe nesta branch. Aqui, as vendas da API são inseridas no banco (CT-F06-03) e os gates usam `PurchaseCommand.partner` pelo serviço real da F03 (CT-F06-08). O caminho real é verificado no contrato da F07 (CX-14, CX-16) e no CI-01.
- **Check-in real pela página de gestão chegando ao painel:** a F05 é paralela. Aqui, o check-in é simulado com `UPDATE` de `checked_in_at` (CT-F06-02, CT-F06-03). O caminho real é verificado no contrato da F07 (CX-15, CX-16) e no CI-01.
- **Cancelamento real refletido no painel:** CX-16, no contrato da F07. Aqui, o cancelamento é simulado por SQL numa transação, com as transições que os triggers aceitam (CT-F06-02, CT-F06-06).
- **Página de gestão e guarda de propriedade em si** (rotas, `404` sem dados, `ManagementSection`): contrato da F02. Aqui, só o efeito no painel.
- **Tempos do gateway simulado e regras da compra:** contrato da F03. Aqui, só o efeito dos resultados no painel.
- **Diferença momentânea sob compras simultâneas** (spec, seção 9): não verificada; os itens leem o painel com o sistema parado.
- **Qualidade visual** (fora do escopo do MVP, PRD 15).
