#!/usr/bin/env bash
# Roda, do host, os scripts de aceitação por feature contra o ambiente no ar.
# Sem argumentos: todos os scripts/aceitacao/F0*.sh executáveis, em ordem de nome.
# Com argumentos (ex.: F01 F03): só os indicados, na ordem dada.
# Para no primeiro script que falhar e sai com o código dele.
set -euo pipefail
cd "$(dirname "$0")/.."

if [ "$#" -eq 0 ]; then
  for script in scripts/aceitacao/F0*.sh; do
    if [ -f "$script" ] && [ -x "$script" ]; then
      set -- ${1+"$@"} "$(basename "$script" .sh)"
    fi
  done
fi

total=0
for feature in ${1+"$@"}; do
  script="scripts/aceitacao/$feature.sh"
  if [ ! -f "$script" ] || [ ! -x "$script" ]; then
    echo "aceitação: $script não existe ou não é executável" >&2
    exit 2
  fi
  echo "== $feature =="
  codigo=0
  "./$script" || codigo=$?
  if [ "$codigo" -ne 0 ]; then
    exit "$codigo"
  fi
  total=$((total + 1))
done

echo "aceitação: $total scripts ok"
