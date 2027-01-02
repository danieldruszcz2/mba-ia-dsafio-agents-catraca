#!/usr/bin/env bash
# Recria o cookie jar com uma sessão autenticada (POST /entrar com CSRF).
# Uso: scripts/login.sh <email> <senha> <cookiejar>
# Sucesso (stdout): login ok: <email> -> <Location>
# Falha (stderr):   login falhou: <email> (HTTP <código>, Location: <url>)
# Código: 0 sucesso; 1 falha de login ou de conexão; 2 uso errado.
set -euo pipefail

if [ "$#" -ne 3 ] || [ -z "$3" ]; then
  echo "uso: $0 <email> <senha> <cookiejar>" >&2
  exit 2
fi

email=$1
senha=$2
jar=$3
base_url=${BASE_URL:-http://localhost:${APP_PORT:-8080}}
dir=$(cd "$(dirname "$0")" && pwd)

rm -f "$jar"
: > "$jar"

if ! token=$("$dir/csrf.sh" "$jar"); then
  echo "login falhou: $email (sem token CSRF)" >&2
  exit 1
fi

if ! resposta=$(curl -s -o /dev/null -w '%{http_code} %{redirect_url}' -b "$jar" -c "$jar" \
    --data-urlencode "email=$email" \
    --data-urlencode "password=$senha" \
    --data-urlencode "_csrf=$token" \
    "$base_url/entrar"); then
  echo "login falhou: $email (sem conexão com $base_url)" >&2
  exit 1
fi

codigo=${resposta%% *}
location=${resposta#* }

if [ "$codigo" = "302" ] && [ -n "$location" ]; then
  case "$location" in
    */entrar*) ;;
    *)
      echo "login ok: $email -> $location"
      exit 0
      ;;
  esac
fi

echo "login falhou: $email (HTTP $codigo, Location: $location)" >&2
exit 1
