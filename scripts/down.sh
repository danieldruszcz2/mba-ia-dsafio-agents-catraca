#!/usr/bin/env bash
# Remove os containers e a rede do projeto (inclusive os de gates, se sobrou algum).
# Mantém os volumes (db-data, maven-cache). Para apagar os dados: docker compose down -v
set -euo pipefail
cd "$(dirname "$0")/.."

docker compose --profile gates down --remove-orphans
