# Contrato F02: Gestão de eventos

Acordo entre quem implementa e quem avalia. O avaliador executa **cada item** abaixo; um item só é aprovado com evidência registrada no relatório.

## 1. Pré-requisitos de ambiente

- Clone limpo do commit avaliado, em Linux, com Docker, Git, bash e curl.
- Ambiente subido com `./scripts/up.sh` (seed carregada automaticamente).
- Todos os comandos rodam na **raiz do clone**, numa mesma sessão de bash. Os itens reaproveitam as variáveis e funções abaixo, e cada item cria os próprios eventos.
- Contas da seed: ver seção Credenciais do README.
- Login e POST pelos scripts da F01: `scripts/login.sh <email> <senha> <cookiejar>` recria o cookie jar com a sessão autenticada; `scripts/post.sh <cookiejar> <caminho> [campo=valor...]` faz o POST com o token CSRF da sessão (obtido por `scripts/csrf.sh` em `GET /csrf`) e imprime `HTTP <código>`, depois `Location: <url>`, depois o corpo.
- Ainda não existe compra na W2: os itens que precisam de ingressos os inserem direto no banco (`docker compose exec db psql`), com as colunas do PRD, seção 7, em snake_case. O cancelamento é da F07 e é simulado por SQL. Os triggers de guarda do banco (F01) só aceitam `PUBLISHED → CANCELLED`, por isso o evento é publicado pela interface antes do UPDATE.

```bash
export WEB=http://localhost:8080
export API=http://localhost:8080
export KEY=catraca-parceiro-demo

RUN=$(date +%s)                       # sufixo para nomes únicos nesta execução
TMP=$(mktemp -d)
A=$TMP/a.jar; B=$TMP/b.jar; P=$TMP/p.jar; V=$TMP/v.jar   # V = visitante, nunca faz login
: > "$V"
CORPO=$TMP/corpo.html                 # corpo da última resposta de abrir/enviar
FUTURO=2030-12-05T21:00               # datetime-local, interpretado em America/Sao_Paulo
FUTURO_EPOCH=1922745600               # = 2030-12-06T00:00:00Z
PASSADO=2020-01-10T20:00

# Login (F01.P1): recria o cookie jar com a sessão autenticada; status 0 em caso de sucesso.
./scripts/login.sh organizador.a@catraca.test catraca123 "$A" && echo "login A ok"
./scripts/login.sh organizador.b@catraca.test catraca123 "$B" && echo "login B ok"
./scripts/login.sh participante@catraca.test  catraca123 "$P" && echo "login P ok"

# GET com sessão: abrir <jar> <caminho>.
# Imprime "HTTP <código>" e "Location: <url>" (vazio sem redirect) e grava o corpo em $CORPO.
abrir() {
  curl -s -o "$CORPO" -w 'HTTP %{http_code}\nLocation: %{redirect_url}\n' -b "$1" -c "$1" "$WEB$2"
}

# POST de formulário com token CSRF (F01.P1): enviar <jar> <caminho> [campo=valor ...].
# Imprime as linhas "HTTP <código>" e "Location: <url>" do post.sh e grava o corpo em $CORPO.
enviar() {
  ./scripts/post.sh "$@" | tr -d '\r' > "$TMP/post.txt"
  awk 'NR <= 2 && /^(HTTP |Location:)/' "$TMP/post.txt"
  awk '(NR == 1 && /^HTTP /) || (NR == 2 && /^Location:/) {next} {print}' "$TMP/post.txt" > "$CORPO"
}

# Uma linha só, para evidência compacta: ... | linha
linha() { tr '\n' ' '; echo; }

# Cria evento e imprime o id (vazio se não respondeu 302 para a página de gestão):
# criar <jar> <nome> <inicio> <local> <lotacao> <preco>
criar() {
  enviar "$1" /organizador/eventos "name=$2" "startsAt=$3" "venue=$4" "capacity=$5" "price=$6" > "$TMP/criar.txt"
  grep -qx 'HTTP 302' "$TMP/criar.txt" &&
    sed -n 's#^Location: .*/organizador/eventos/\(evt_[a-z0-9]\{8\}\)$#\1#p' "$TMP/criar.txt"
}

# Edita com o formulário completo: editar <jar> <id> <nome> <inicio> <local> <lotacao> <preco>
editar() {
  enviar "$1" "/organizador/eventos/$2/editar" "name=$3" "startsAt=$4" "venue=$5" "capacity=$6" "price=$7"
}

# Publica: publicar <jar> <id>
publicar() { enviar "$1" "/organizador/eventos/$2/publicar"; }

# Texto do elemento com o id informado, no último corpo salvo: campo evento-status
campo() { sed -n "s/.*id=\"$1\">\([^<]*\)<.*/\1/p" "$CORPO" | head -n 1; }

# SQL no banco do compose (serviço db), com as credenciais do próprio container.
sql() {
  printf '%s\n' "$1" | docker compose exec -T db \
    sh -c 'psql -v ON_ERROR_STOP=1 -tA -U "$POSTGRES_USER" -d "${POSTGRES_DB:-$POSTGRES_USER}"'
}

# Insere ingressos direto no banco, um por status: ingressos <evento> <preco_centavos> <STATUS> [STATUS ...]
# Colunas do PRD, seção 7; compra de "parceiro" (participant_id nulo), sem check-in.
ingressos() {
  local evt=$1 preco=$2 lista; shift 2
  lista=$(printf "'%s'," "$@"); lista=${lista%,}
  sql "insert into tickets (id, event_id, code, status, price_cents, channel, participant_id,
                            buyer_email, card_last4, checked_in_at, created_at)
       select 'tkt_' || substr(md5(random()::text), 1, 8), '$evt', upper(substr(md5(random()::text), 1, 8)),
              s, $preco, 'PARTNER_API', null, 'contrato@example.com', '0001', null, now()
       from unnest(array[$lista]) as s;"
}
```

## 2. Itens verificáveis

### CT-F02-01: Acesso à área de organizador

- **Verifica:** CX-01 (R13)
- **Passos:**
  ```bash
  # organizador A: página inicial da área (F01) e, por ela, a própria lista de eventos
  abrir "$A" /organizador | linha
  grep -c 'href="/organizador/eventos"' "$CORPO"
  abrir "$A" /organizador/eventos | linha
  grep -c 'Meus eventos' "$CORPO"
  EVT=$(criar "$A" "CT01 $RUN" "$FUTURO" "Bar do Teste" 10 100); echo "EVT=$EVT"
  abrir "$A" /organizador/eventos | linha; grep -c "data-evento-id=\"$EVT\"" "$CORPO"

  # participante da seed: nenhuma rota da área (POST com token CSRF válido da própria sessão)
  for r in /organizador /organizador/eventos /organizador/eventos/novo \
           "/organizador/eventos/$EVT" "/organizador/eventos/$EVT/editar"; do
    echo "P GET $r -> $(abrir "$P" "$r" | linha)"
  done
  grep -c 'Acesso negado' "$CORPO"
  for r in /organizador/eventos "/organizador/eventos/$EVT/editar" "/organizador/eventos/$EVT/publicar"; do
    echo "P POST $r -> $(enviar "$P" "$r" "name=Invasor $RUN" "startsAt=$FUTURO" "venue=X" "capacity=1" "price=1" | linha)"
  done

  # visitante (sem login)
  for r in /organizador /organizador/eventos /organizador/eventos/novo \
           "/organizador/eventos/$EVT" "/organizador/eventos/$EVT/editar"; do
    echo "V GET $r -> $(abrir "$V" "$r" | linha)"
  done
  curl -s -L -b "$V" -c "$V" "$WEB/organizador/eventos" | grep -c 'type="password"'
  for r in /organizador/eventos "/organizador/eventos/$EVT/editar" "/organizador/eventos/$EVT/publicar"; do
    echo "V POST $r -> $(enviar "$V" "$r" "name=Invasor $RUN" "startsAt=$FUTURO" "venue=X" "capacity=1" "price=1" | linha)"
  done

  sql "select name, status, capacity from events where id = '$EVT'"
  sql "select count(*) from events where name = 'Invasor $RUN'"
  ```
- **Resultado esperado:**
  - A: `/organizador` responde `HTTP 200` e tem o link para `/organizador/eventos` (contagem ≥ 1); a lista responde `HTTP 200` com `Meus eventos` (contagem ≥ 1); `EVT=evt_` seguido de 8 caracteres `[a-z0-9]`; a lista contém o evento (contagem `1`).
  - Participante: as 8 requisições (5 GET, 3 POST) respondem `HTTP 403`, e a página do último GET tem `Acesso negado` (contagem ≥ 1).
  - Visitante: os 5 GET respondem `HTTP 302` com `Location` terminando em `/entrar`. Seguindo o redirect, a página tem o formulário de login (contagem de `type="password"` ≥ 1). Os 3 POST, com token CSRF válido da sessão do visitante, respondem `HTTP 302` com `Location` terminando em `/entrar`.
  - Banco: `CT01 <RUN>|DRAFT|10` (inalterado) e `0` eventos `Invasor`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F02-02: Criar evento com dados válidos e formatos de preço

- **Verifica:** CA-F02-01 (R01)
- **Passos:**
  ```bash
  E1=$(criar "$A" "CT02a $RUN" "$FUTURO" "Porao Central" 5 100);    echo "E1=$E1"
  E2=$(criar "$A" "CT02b $RUN" "$FUTURO" "Porao Central" 5 100,00); echo "E2=$E2"
  E3=$(criar "$A" "CT02c $RUN" "$FUTURO" "Porao Central" 5 100.00); echo "E3=$E3"
  E4=$(criar "$A" "CT02d $RUN" "$FUTURO" "Porao Central" 5 99,9);   echo "E4=$E4"
  sql "select name, status, capacity, price_cents, extract(epoch from starts_at)::bigint, published_at is null
       from events where id in ('$E1','$E2','$E3','$E4') order by name"
  abrir "$A" "/organizador/eventos/$E1" | linha
  for c in evento-nome evento-status evento-inicio evento-local evento-lotacao evento-preco; do echo "$c=$(campo $c)"; done
  ```
- **Resultado esperado:**
  - Os quatro ids estão preenchidos, cada um com `evt_` seguido de 8 caracteres `[a-z0-9]`: cada POST respondeu `HTTP 302` para `/organizador/eventos/<id>`.
  - Banco, nesta ordem:
    `CT02a <RUN>|DRAFT|5|10000|1922745600|t`,
    `CT02b <RUN>|DRAFT|5|10000|1922745600|t`,
    `CT02c <RUN>|DRAFT|5|10000|1922745600|t`,
    `CT02d <RUN>|DRAFT|5|9990|1922745600|t`.
  - Página: `HTTP 200`, `evento-nome=CT02a <RUN>`, `evento-status=rascunho`, `evento-inicio=05/12/2030 21:00`, `evento-local=Porao Central`, `evento-lotacao=5`, `evento-preco=R$ 100,00`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F02-03: Lotação e preço inválidos são rejeitados

- **Verifica:** CA-F02-01 (R01)
- **Passos:**
  ```bash
  for cap in 2.5 0 -1 abc; do
    echo "lotacao=$cap -> $(enviar "$A" /organizador/eventos "name=CT03 $RUN" "startsAt=$FUTURO" "venue=Porao" "capacity=$cap" "price=100" | linha)"
    grep -cF 'A lotação deve ser um número inteiro maior ou igual a 1.' "$CORPO"
  done
  for preco in 0 0,00 -10; do
    echo "preco=$preco -> $(enviar "$A" /organizador/eventos "name=CT03 $RUN" "startsAt=$FUTURO" "venue=Porao" "capacity=5" "price=$preco" | linha)"
    grep -cF 'O preço deve ser maior que zero.' "$CORPO"
  done
  grep -cF "value=\"CT03 $RUN\"" "$CORPO"            # valores digitados preservados no formulário

  # limites e formato definidos na spec (decisão D4)
  echo "lotacao=1000001 -> $(enviar "$A" /organizador/eventos "name=CT03 $RUN" "startsAt=$FUTURO" "venue=Porao" "capacity=1000001" "price=100" | linha)"
  grep -cF 'A lotação deve ser no máximo 1.000.000.' "$CORPO"
  echo "preco=1.000,00 -> $(enviar "$A" /organizador/eventos "name=CT03 $RUN" "startsAt=$FUTURO" "venue=Porao" "capacity=5" "price=1.000,00" | linha)"
  grep -cF 'Informe o preço em reais, como 100, 100,00 ou 100.00.' "$CORPO"
  echo "preco=1000000,01 -> $(enviar "$A" /organizador/eventos "name=CT03 $RUN" "startsAt=$FUTURO" "venue=Porao" "capacity=5" "price=1000000,01" | linha)"
  grep -cF 'O preço deve ser no máximo R$ 1.000.000,00.' "$CORPO"

  sql "select count(*) from events where name = 'CT03 $RUN'"
  ```
- **Resultado esperado:** cada um dos 10 POST responde `HTTP 422` com `Location` vazio, e a contagem da mensagem correspondente é `1` em cada um. O formulário re-renderizado mantém o nome digitado (contagem ≥ 1). Banco: `0` eventos `CT03`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F02-04: Data de início no passado é rejeitada ao criar

- **Verifica:** CA-F02-02 (R01)
- **Passos:**
  ```bash
  enviar "$A" /organizador/eventos "name=CT04 $RUN" "startsAt=$PASSADO" "venue=Porao" "capacity=5" "price=100" | linha
  grep -cF 'A data de início precisa estar no futuro.' "$CORPO"
  sql "select count(*) from events where name = 'CT04 $RUN'"
  ```
- **Resultado esperado:** `HTTP 422` com `Location` vazio; contagem da mensagem `1`; banco `0`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F02-05: Data de início no passado é rejeitada ao editar

- **Verifica:** CA-F02-02 (R01)
- **Passos:**
  ```bash
  E=$(criar "$A" "CT05 $RUN" "$FUTURO" "Porao" 5 100); echo "E=$E"
  editar "$A" "$E" "CT05 editado $RUN" "$PASSADO" "Porao" 5 100 | linha        # rascunho
  grep -cF 'A data de início precisa estar no futuro.' "$CORPO"
  publicar "$A" "$E" | linha
  editar "$A" "$E" "CT05 editado $RUN" "$PASSADO" "Porao" 5 100 | linha        # publicado
  grep -cF 'A data de início precisa estar no futuro.' "$CORPO"
  sql "select name, status, extract(epoch from starts_at)::bigint from events where id = '$E'"

  # evento cuja data já passou: nenhuma edição é aceita, nem mantendo a data gravada (decisão D1)
  sql "update events set starts_at = timestamptz '2020-01-10 20:00:00-03' where id = '$E'"   # simula a passagem do tempo
  abrir "$A" "/organizador/eventos/$E/editar" | linha
  grep -cF "value=\"$PASSADO\"" "$CORPO"
  editar "$A" "$E" "CT05 $RUN" "$PASSADO" "Porao" 6 150 | linha
  grep -cF 'A data de início precisa estar no futuro.' "$CORPO"
  sql "select capacity, price_cents from events where id = '$E'"
  ```
- **Resultado esperado:** primeira edição (rascunho): `HTTP 422` e contagem `1`; publicação: `HTTP 302` para `/organizador/eventos/<E>`; segunda edição (publicado): `HTTP 422` e contagem `1`. Banco: `CT05 <RUN>|PUBLISHED|1922745600` (nome e data inalterados). Depois do `UPDATE 1`: a página de edição responde `HTTP 200` com a data gravada pré-preenchida (contagem `1`); a edição que mantém essa data e muda lotação e preço responde `HTTP 422` com a mensagem (contagem `1`); banco `5|10000` (inalterado).
- **Evidência a registrar:** saída completa dos comandos.

### CT-F02-06: Rascunho vira publicado

- **Verifica:** CA-F02-03 (R02), CA-F02-07 (R04)
- **Passos:**
  ```bash
  E=$(criar "$A" "CT06 $RUN" "$FUTURO" "Porao" 5 100); echo "E=$E"
  sql "select status, published_at is null from events where id = '$E'"
  abrir "$A" "/organizador/eventos/$E" | linha; campo evento-status
  grep -c "action=\"/organizador/eventos/$E/publicar\"" "$CORPO"
  publicar "$A" "$E" | linha
  sql "select status, published_at is not null from events where id = '$E'"
  PUB1=$(sql "select published_at from events where id = '$E'")
  abrir "$A" "/organizador/eventos/$E" | linha; campo evento-status
  grep -c "action=\"/organizador/eventos/$E/publicar\"" "$CORPO"
  publicar "$A" "$E" | linha                           # segunda vez: sem efeito
  PUB2=$(sql "select published_at from events where id = '$E'")
  sql "select status from events where id = '$E'"; [ "$PUB1" = "$PUB2" ] && echo "publishedAt mantido"
  ```
- **Resultado esperado:** `DRAFT|t`; página `HTTP 200` com `rascunho` e formulário de publicar presente (contagem `1`); publicação `HTTP 302` para `/organizador/eventos/<E>`; `PUBLISHED|t`; página com `publicado` e sem formulário de publicar (contagem `0`); segunda publicação `HTTP 302`; `PUBLISHED` e `publishedAt mantido`. A presença no catálogo de eventos à venda é provada pelo `EventCatalogIntegrationTest` (CT-F02-13), pela vitrine (CX-03, F03) e pela API (CX-05, F04).
- **Evidência a registrar:** saída completa dos comandos.

### CT-F02-07: Lotação versus vagas ocupadas

- **Verifica:** CA-F02-04 (R03, R05), CA-F02-06 (R05)
- **Passos:**
  ```bash
  E=$(criar "$A" "CT07 $RUN" "$FUTURO" "Porao" 5 100); publicar "$A" "$E" | linha; echo "E=$E"
  ingressos "$E" 10000 PENDING CONFIRMED CONFIRMED DECLINED        # ocupadas = 3
  abrir "$A" "/organizador/eventos/$E" | linha
  echo "ocupadas=$(campo evento-vagas-ocupadas) disponiveis=$(campo evento-vagas-disponiveis)"

  editar "$A" "$E" "CT07 $RUN" "$FUTURO" "Porao" 2 100 | linha     # abaixo das ocupadas
  grep -cF 'A lotação não pode ficar menor que as vagas ocupadas (3).' "$CORPO"
  sql "select capacity from events where id = '$E'"

  editar "$A" "$E" "CT07 $RUN" "$FUTURO" "Porao" 3 100 | linha     # igual às ocupadas
  sql "select capacity from events where id = '$E'"
  abrir "$A" "/organizador/eventos/$E" | linha; echo "disponiveis=$(campo evento-vagas-disponiveis)"

  editar "$A" "$E" "CT07 $RUN" "$FUTURO" "Porao" 8 100 | linha     # aumento
  sql "select capacity from events where id = '$E'"
  abrir "$A" "/organizador/eventos/$E" | linha; echo "disponiveis=$(campo evento-vagas-disponiveis)"
  ```
- **Resultado esperado:** publicação `HTTP 302`; inserção `INSERT 0 4`; `ocupadas=3 disponiveis=2`; edição para 2: `HTTP 422`, contagem `1` e lotação `5` no banco; edição para 3: `HTTP 302` para `/organizador/eventos/<E>`, lotação `3` e `disponiveis=0`; edição para 8: `HTTP 302`, lotação `8` e `disponiveis=5`. Edição concorrente com compra: `CapacityLockConcurrencyTest` (CT-F02-13).
- **Evidência a registrar:** saída completa dos comandos.

### CT-F02-08: Mudança de preço não altera ingressos existentes

- **Verifica:** CA-F02-05 (R03)
- **Passos:**
  ```bash
  E=$(criar "$A" "CT08 $RUN" "$FUTURO" "Porao" 5 100); publicar "$A" "$E" | linha; echo "E=$E"
  ingressos "$E" 10000 CONFIRMED PENDING
  editar "$A" "$E" "CT08 $RUN" "$FUTURO" "Porao" 5 150,00 | linha
  sql "select price_cents from events where id = '$E'"
  sql "select status, price_cents from tickets where event_id = '$E' order by status"
  abrir "$A" "/organizador/eventos/$E" | linha; campo evento-preco
  ```
- **Resultado esperado:** publicação `HTTP 302`; `INSERT 0 2`; edição `HTTP 302`; preço do evento `15000`; ingressos `CONFIRMED|10000` e `PENDING|10000`; página com `R$ 150,00`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F02-09: Cálculo de vagas, inclusive em evento cancelado

- **Verifica:** CA-F02-06 (R05)
- **Passos:**
  ```bash
  E=$(criar "$A" "CT09 $RUN" "$FUTURO" "Porao" 10 100); publicar "$A" "$E" | linha; echo "E=$E"
  ingressos "$E" 10000 PENDING PENDING CONFIRMED CONFIRMED CONFIRMED DECLINED CANCELLED REFUNDED
  abrir "$A" "/organizador/eventos/$E" | linha
  echo "lotacao=$(campo evento-lotacao) ocupadas=$(campo evento-vagas-ocupadas) disponiveis=$(campo evento-vagas-disponiveis)"
  sql "select status from events where id = '$E'"                                        # PUBLISHED: o trigger aceita cancelar
  sql "update events set status = 'CANCELLED', cancelled_at = now() where id = '$E'"     # simula a F07
  abrir "$A" "/organizador/eventos/$E" | linha
  echo "status=$(campo evento-status) disponiveis=$(campo evento-vagas-disponiveis)"
  ```
- **Resultado esperado:** publicação `HTTP 302`; `INSERT 0 8`; `lotacao=10 ocupadas=5 disponiveis=5` (só pendentes e confirmados contam); `PUBLISHED`; `UPDATE 1`; depois do cancelamento, página `HTTP 200` com `status=cancelado disponiveis=0`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F02-10: Página de gestão com URL própria, edição e publicação

- **Verifica:** CA-F02-07 (R04)
- **Passos:**
  ```bash
  E=$(criar "$A" "CT10 $RUN" "$FUTURO" "Porao" 5 100); echo "E=$E"
  abrir "$A" /organizador/eventos | linha; grep -c "href=\"/organizador/eventos/$E\"" "$CORPO"
  abrir "$A" "/organizador/eventos/$E" | linha
  grep -c "href=\"/organizador/eventos/$E/editar\"" "$CORPO"
  grep -c "action=\"/organizador/eventos/$E/publicar\"" "$CORPO"
  abrir "$A" "/organizador/eventos/$E/editar" | linha
  for v in "value=\"CT10 $RUN\"" 'value="2030-12-05T21:00"' 'value="Porao"' 'value="5"' 'value="100,00"'; do
    printf '%s: ' "$v"; grep -cF "$v" "$CORPO"
  done
  editar "$A" "$E" "CT10 novo $RUN" "2031-01-15T19:00" "Teatro Novo" 7 120,50 | linha
  publicar "$A" "$E" | linha
  abrir "$A" "/organizador/eventos/$E" | linha
  for c in evento-nome evento-inicio evento-local evento-lotacao evento-preco evento-status; do echo "$c=$(campo $c)"; done
  ```
- **Resultado esperado:** a lista tem o link para a página do evento (`1`); página `HTTP 200` com link de edição (`1`) e formulário de publicar (`1`); página de edição `HTTP 200` com os cinco valores pré-preenchidos (cada contagem ≥ 1); edição `HTTP 302` e publicação `HTTP 302`, ambas para `/organizador/eventos/<E>`; página final: `evento-nome=CT10 novo <RUN>`, `evento-inicio=15/01/2031 19:00`, `evento-local=Teatro Novo`, `evento-lotacao=7`, `evento-preco=R$ 120,50`, `evento-status=publicado`.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F02-11: Cada organizador só vê e opera os próprios eventos

- **Verifica:** CA-F02-08 (R13)
- **Passos:**
  ```bash
  E=$(criar "$A" "CT11 secreto $RUN" "$FUTURO" "Local Secreto $RUN" 5 123,45); echo "E=$E"
  abrir "$A" /organizador/eventos | linha; grep -c "data-evento-id=\"$E\"" "$CORPO"
  abrir "$B" /organizador/eventos | linha; grep -c -e "$E" -e "CT11 secreto" "$CORPO"
  for r in "/organizador/eventos/$E" "/organizador/eventos/$E/editar"; do
    echo "B GET $r -> $(abrir "$B" "$r" | linha)"
    grep -cF 'Evento não encontrado.' "$CORPO"
    grep -c -e "$E" -e "CT11 secreto" -e "Local Secreto" -e "123,45" "$CORPO"
  done
  echo "B POST editar -> $(editar "$B" "$E" "Sequestrado $RUN" "$FUTURO" "Outro" 9 1 | linha)"
  grep -c -e "$E" -e "CT11 secreto" -e "Local Secreto" -e "123,45" "$CORPO"
  echo "B POST publicar -> $(publicar "$B" "$E" | linha)"
  grep -c -e "$E" -e "CT11 secreto" -e "Local Secreto" -e "123,45" "$CORPO"
  sql "select name, status, capacity, price_cents from events where id = '$E'"
  sql "select count(*) from events where id = 'evt_zzzzzzzz'"
  echo "B GET inexistente -> $(abrir "$B" /organizador/eventos/evt_zzzzzzzz | linha)"
  grep -cF 'Evento não encontrado.' "$CORPO"
  ```
- **Resultado esperado:** a lista de A contém o evento (`1`); a lista de B não (`0`). Os dois GET de B respondem `HTTP 404`, com `Evento não encontrado.` (`1`) e nenhum dado do evento (`0`). Os POST de editar e publicar de B respondem `HTTP 404`, sem dados (`0`). Banco: `CT11 secreto <RUN>|DRAFT|5|12345` (inalterado). Id inexistente (`0` no banco): `HTTP 404` com `Evento não encontrado.` (`1`), a mesma resposta do evento alheio.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F02-12: Evento cancelado não pode ser editado nem republicado

- **Verifica:** CA-F02-09 (R11)
- **Passos:**
  ```bash
  E=$(criar "$A" "CT12 $RUN" "$FUTURO" "Porao" 5 100); publicar "$A" "$E" | linha; echo "E=$E"
  sql "select status from events where id = '$E'"                                        # PUBLISHED: o trigger aceita cancelar
  sql "update events set status = 'CANCELLED', cancelled_at = now() where id = '$E'"     # simula a F07
  abrir "$A" "/organizador/eventos/$E" | linha; campo evento-status
  grep -c -e "/organizador/eventos/$E/editar" -e "/organizador/eventos/$E/publicar" "$CORPO"
  echo "GET editar -> $(abrir "$A" "/organizador/eventos/$E/editar" | linha)"
  grep -cF 'Evento cancelado não pode ser editado nem publicado.' "$CORPO"; grep -c 'name="capacity"' "$CORPO"
  echo "POST editar -> $(editar "$A" "$E" "CT12 editado $RUN" "$FUTURO" "Outro" 50 999 | linha)"
  grep -cF 'Evento cancelado não pode ser editado nem publicado.' "$CORPO"
  echo "POST publicar -> $(publicar "$A" "$E" | linha)"
  grep -cF 'Evento cancelado não pode ser editado nem publicado.' "$CORPO"
  sql "select name, status, capacity, price_cents from events where id = '$E'"
  ```
- **Resultado esperado:** publicação `HTTP 302`; `PUBLISHED`; `UPDATE 1`; página `HTTP 200` com `cancelado` e sem link de edição nem formulário de publicar (`0`); `GET editar` responde `HTTP 409`, com a mensagem (`1`) e sem formulário (`0`); `POST editar` responde `HTTP 409` com a mensagem (`1`); `POST publicar` responde `HTTP 409` com a mensagem (`1`). Banco: `CT12 <RUN>|CANCELLED|5|10000` (inalterado). Um `HTTP 500` em qualquer POST reprova o item: indica que a aplicação tentou gravar e foi barrada pelo trigger do banco, em vez de recusar antes.
- **Evidência a registrar:** saída completa dos comandos.

### CT-F02-13: Gates verdes com os testes da F02

- **Verifica:** CA-F02-03 (catálogo), CA-F02-04 (lock contra compras simultâneas), CA-F02-06 (cálculo de vagas), CA-F02-07 (ponto de extensão da página de gestão), além das demais classes da estratégia de testes da spec
- **Passos:**
  ```bash
  ./scripts/gates.sh 2>&1 | tee "$TMP/gates.log"; echo "exit=${PIPESTATUS[0]}"
  ESC=$(printf '\033'); sed "s/${ESC}\[[0-9;]*m//g" "$TMP/gates.log" > "$TMP/gates.txt"   # remove cores ANSI
  for t in PriceInputTest EventInputTest SeatServiceIntegrationTest EventCatalogIntegrationTest \
           OrganizerEventsIntegrationTest EventServiceIntegrationTest CapacityLockConcurrencyTest \
           ManagementSectionsTest ManagementSectionIntegrationTest EventErrorAdviceIntegrationTest \
           EventPagesIntegrationTest; do
    printf '%s: ' "$t"
    grep -E "Tests run: [1-9][0-9]*, Failures: 0, Errors: 0, Skipped: 0.*in br\.com\.catraca\.events\.(web\.)?${t}([^A-Za-z0-9_]|$)" \
      "$TMP/gates.txt" | wc -l
  done
  ```
- **Resultado esperado:** `exit=0`, e cada uma das 11 classes aparece com contagem `1` (rodou ao menos um teste, sem falha, erro ou teste pulado).
- **Evidência a registrar:** última parte do log dos gates e a saída do laço.

## 3. Mapeamento critério → itens

Todo critério da feature no PRD (e todo critério cross-feature atribuído a ela) aparece aqui com pelo menos um item.

| Critério do PRD | Itens do contrato |
| --------------- | ----------------- |
| CA-F02-01       | CT-F02-02, CT-F02-03 |
| CA-F02-02       | CT-F02-04, CT-F02-05 |
| CA-F02-03       | CT-F02-06, CT-F02-13 |
| CA-F02-04       | CT-F02-07, CT-F02-13 |
| CA-F02-05       | CT-F02-08 |
| CA-F02-06       | CT-F02-07, CT-F02-09, CT-F02-13 |
| CA-F02-07       | CT-F02-06, CT-F02-10, CT-F02-13 |
| CA-F02-08       | CT-F02-11 |
| CA-F02-09       | CT-F02-12 |
| CX-01           | CT-F02-01 |

## 4. Fora deste contrato

- **Catálogo visto pela vitrine e pela API:** CX-03 (contrato da F03) e CX-05 (contrato da F04). Aqui, o catálogo é provado pelo estado do evento e pelo `EventCatalogIntegrationTest`, que também cobre a decisão de manter à venda eventos publicados com data passada.
- **R03 com compras reais** (redução de lotação com ingressos comprados, preço novo só nas compras seguintes): CX-04 e CA-F03-09 (contrato da F03). Aqui, os ingressos são inseridos no banco.
- **Seções de outras features na página de gestão e a guarda de propriedade nas rotas delas:** CX-08 (F05), CX-10 (F06) e CX-12 (F07).
- **Cancelamento de verdade:** F07 (CA-F07-01, CX-12). Aqui, o cancelamento é simulado por SQL para provar o bloqueio da F02.
- **Compras simultâneas sem estourar a lotação:** CA-F03-07 e CX-07. Aqui, só a edição concorrente com compra, por teste automatizado (CT-F02-13).
- **Login, volta à página pedida depois do login e a página "Acesso negado" em si:** contrato da F01 (CA-F01-06, CA-F01-08). Aqui, só o efeito nas rotas da F02.
- **Qualidade visual** (fora do escopo do MVP, PRD 15).
