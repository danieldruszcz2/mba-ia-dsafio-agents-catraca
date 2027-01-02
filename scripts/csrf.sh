#!/usr/bin/env bash
# Imprime o token CSRF da sessão guardada no cookie jar (GET /csrf).
# Funciona com jar de visitante: o primeiro acesso cria a sessão e a grava no jar.
# Uso: scripts/csrf.sh <cookiejar>
# Saída: o token, numa linha. Código: 0 com token; 1 sem 200 ou vazio; 2 uso errado.
set -euo pipefail

if [ "$#" -ne 1 ] || [ -z "$1" ]; then
  echo "uso: $0 <cookiejar>" >&2
  exit 2
fi

jar=$1
base_url=${BASE_URL:-http://localhost:${APP_PORT:-8080}}

[ -e "$jar" ] || : > "$jar"

if ! resposta=$(curl -s -w '\n%{http_code}' -b "$jar" -c "$jar" "$base_url/csrf"); then
  echo "csrf falhou: sem conexão com $base_url" >&2
  exit 1
fi

codigo=$(printf '%s\n' "$resposta" | tail -n 1)
token=$(printf '%s\n' "$resposta" | sed '$d')

if [ "$codigo" != "200" ] || [ -z "$token" ]; then
  echo "csrf falhou: HTTP $codigo em $base_url/csrf" >&2
  exit 1
fi

printf '%s\n' "$token"
