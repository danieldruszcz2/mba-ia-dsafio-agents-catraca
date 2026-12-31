#!/usr/bin/env bash
# POST de formulário com o cookie jar e um token CSRF novo; não segue redirect.
# Uso: scripts/post.sh <cookiejar> <caminho> [campo=valor ...]
# Saída, sempre nesta ordem: "HTTP <código>", "Location: <url>" (vazio sem redirect), o corpo.
# Código: 0 se houve resposta HTTP (qualquer status); 1 falha de conexão ou de token; 2 uso errado.
set -euo pipefail

if [ "$#" -lt 2 ] || [ -z "$1" ] || [ -z "$2" ]; then
  echo "uso: $0 <cookiejar> <caminho> [campo=valor ...]" >&2
  exit 2
fi

jar=$1
caminho=$2
shift 2
base_url=${BASE_URL:-http://localhost:${APP_PORT:-8080}}
dir=$(cd "$(dirname "$0")" && pwd)

for campo in ${1+"$@"}; do
  case "$campo" in
    *=*) ;;
    *)
      echo "uso: campo sem '=': $campo" >&2
      exit 2
      ;;
  esac
done

if ! token=$("$dir/csrf.sh" "$jar"); then
  echo "post falhou: sem token CSRF" >&2
  exit 1
fi

dados=(--data-urlencode "_csrf=$token")
for campo in ${1+"$@"}; do
  dados+=(--data-urlencode "$campo")
done

corpo=$(mktemp "${TMPDIR:-/tmp}/catraca-post.XXXXXX")
trap 'rm -f "$corpo"' EXIT

if ! resposta=$(curl -s -o "$corpo" -w '%{http_code} %{redirect_url}' -b "$jar" -c "$jar" \
    "${dados[@]}" "$base_url$caminho"); then
  echo "post falhou: sem conexão com $base_url" >&2
  exit 1
fi

printf 'HTTP %s\n' "${resposta%% *}"
printf 'Location: %s\n' "${resposta#* }"
cat "$corpo"
