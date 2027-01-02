#!/usr/bin/env bash
# Builda a imagem, sobe db e app e espera os dois ficarem saudáveis.
# Migrations (Flyway) e seed rodam na subida da app.
set -euo pipefail
cd "$(dirname "$0")/.."

PORTA="${APP_PORT:-8080}"

if ! docker compose up -d --build --wait --wait-timeout 300; then
  echo "Falha na subida. Últimas 200 linhas de 'docker compose logs app':" >&2
  docker compose logs --no-color --tail 200 app >&2 || true
  exit 1
fi

echo "Catraca no ar em http://localhost:${PORTA}"
