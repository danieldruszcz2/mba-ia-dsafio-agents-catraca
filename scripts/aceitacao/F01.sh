#!/usr/bin/env bash
# Aceitação da F01 no host: CA-F01-01, 05, 09, 02 e 03 (spec F01, seção 3).
# Precisa do ambiente no ar no início; derruba e sobe no meio; termina com o ambiente no ar.
set -euo pipefail
cd "$(dirname "$0")/../.."

BASE_URL=${BASE_URL:-http://localhost:${APP_PORT:-8080}}
export BASE_URL

tmp=$(mktemp -d "${TMPDIR:-/tmp}/catraca-f01.XXXXXX")
limpar() {
  rm -f "$tmp"/* 2> /dev/null || true
  rmdir "$tmp" 2> /dev/null || true
}
trap limpar EXIT

oks=0
falhas=0
ok() { echo "ok $1 $2"; oks=$((oks + 1)); }
falha() { echo "FALHA $1: $2"; falhas=$((falhas + 1)); }
resumo() { echo "F01: $oks ok, $falhas falhas"; }

contas_seed="organizador.a@catraca.test organizador.b@catraca.test participante@catraca.test"

no_ar() {
  curl -s --max-time 5 "$BASE_URL/actuator/health" 2> /dev/null | grep -q '"status":"UP"'
}

# Login com as três contas da seed; em falha, imprime a mensagem do login.sh e retorna 1.
logins_seed() {
  local conta
  for conta in $contas_seed; do
    if ! scripts/login.sh "$conta" catraca123 "$tmp/$1-$conta.jar" > /dev/null 2> "$tmp/login.err"; then
      cat "$tmp/login.err"
      return 1
    fi
  done
}

# ---------------------------------------------------------------- 0: pré-condição
if ! no_ar; then
  falha CA-F01-01 "ambiente fora do ar (rode ./scripts/up.sh)"
  resumo
  exit 1
fi

# ---------------------------------------------------------------- 1: CA-F01-01
item_01() {
  local codigo detalhe
  codigo=$(curl -s -o "$tmp/entrar.html" -w '%{http_code}' "$BASE_URL/entrar" || true)
  if [ "$codigo" != "200" ]; then
    echo "GET /entrar respondeu $codigo"; return 1
  fi
  if ! grep -q 'name="email"' "$tmp/entrar.html" || ! grep -q 'type="password"' "$tmp/entrar.html"; then
    echo "GET /entrar sem os campos de e-mail e senha"; return 1
  fi
  if ! docker compose logs --no-color app 2> /dev/null | grep -qF 'Seed concluída: 3 contas'; then
    echo "log da app sem 'Seed concluída: 3 contas'"; return 1
  fi
  if ! detalhe=$(logins_seed subida); then
    echo "$detalhe"; return 1
  fi
}
if detalhe=$(item_01); then
  ok CA-F01-01 "produto no ar com a seed: /entrar 200, log da seed e login das 3 contas"
else
  falha CA-F01-01 "$detalhe"
fi

# ---------------------------------------------------------------- 2: CA-F01-05
item_05() {
  local nomes suspeitas
  if ! nomes=$(docker compose exec -T app env 2> /dev/null | cut -d= -f1); then
    echo "não foi possível ler o ambiente do container app"; return 1
  fi
  suspeitas=$(printf '%s\n' "$nomes" | grep -iE 'PAYMENT|PAGAMENTO|GATEWAY' | grep -iE 'KEY|SECRET|TOKEN|CHAVE' || true)
  if [ -n "$suspeitas" ]; then
    echo "variáveis de chave de pagamento no container app: $(printf '%s' "$suspeitas" | tr '\n' ' ')"; return 1
  fi
  if ! no_ar; then
    echo "produto fora do ar"; return 1
  fi
}
if detalhe=$(item_05); then
  ok CA-F01-05 "modo padrão no ar sem variável de chave de pagamento"
else
  falha CA-F01-05 "$detalhe"
fi

# ---------------------------------------------------------------- 3: CA-F01-09
item_09() {
  local texto
  for texto in './scripts/up.sh' './scripts/down.sh' './scripts/gates.sh' '## Regras do projeto' '## Mapa dos artefatos'; do
    if ! grep -qF -- "$texto" AGENTS.md; then
      echo "AGENTS.md sem '$texto'"; return 1
    fi
  done
  if ! grep -qF '@AGENTS.md' CLAUDE.md; then
    echo "CLAUDE.md sem '@AGENTS.md'"; return 1
  fi
}
if detalhe=$(item_09); then
  ok CA-F01-09 "AGENTS.md com comandos, regras e mapa; CLAUDE.md aponta para ele"
else
  falha CA-F01-09 "$detalhe"
fi

# ---------------------------------------------------------------- 4: CA-F01-02
item_02() {
  local app projeto restantes
  app=$(docker compose ps -q app 2> /dev/null || true)
  if [ -z "$app" ]; then
    echo "container app não encontrado"; return 1
  fi
  projeto=$(docker inspect -f '{{ index .Config.Labels "com.docker.compose.project" }}' "$app")
  if ! scripts/down.sh > "$tmp/down.log" 2>&1; then
    echo "./scripts/down.sh falhou: $(tail -n 3 "$tmp/down.log" | tr '\n' ' ')"; return 1
  fi
  restantes=$(docker ps -a --filter "label=com.docker.compose.project=$projeto" -q | wc -l | tr -d ' ')
  if [ "$restantes" != "0" ]; then
    echo "$restantes containers do projeto $projeto continuam depois do down"; return 1
  fi
  if curl -s -o /dev/null --max-time 5 "$BASE_URL/actuator/health" 2> /dev/null; then
    echo "$BASE_URL ainda responde depois do down"; return 1
  fi
}
if detalhe=$(item_02); then
  ok CA-F01-02 "./scripts/down.sh encerra containers e porta"
else
  falha CA-F01-02 "$detalhe"
fi

# ---------------------------------------------------------------- 5: CA-F01-03
item_03() {
  local detalhe
  if ! scripts/up.sh > "$tmp/up.log" 2>&1; then
    echo "./scripts/up.sh falhou: $(tail -n 5 "$tmp/up.log" | tr '\n' ' ')"; return 1
  fi
  if ! no_ar; then
    echo "health sem UP depois da nova subida"; return 1
  fi
  if ! docker compose logs --no-color app 2> /dev/null \
      | grep -qF 'Seed concluída: 3 contas (criadas: 0, já existentes: 3)'; then
    echo "log da nova subida sem 'Seed concluída: 3 contas (criadas: 0, já existentes: 3)'"; return 1
  fi
  if ! detalhe=$(logins_seed resubida); then
    echo "$detalhe"; return 1
  fi
}
if detalhe=$(item_03); then
  ok CA-F01-03 "nova subida sem erro, seed idempotente e credenciais valendo"
else
  falha CA-F01-03 "$detalhe"
fi

resumo
[ "$falhas" -eq 0 ]
