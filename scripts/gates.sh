#!/usr/bin/env bash
# Gates: testes automatizados em container (./mvnw -B -ntp verify <args>),
# com PostgreSQL real (db-test, em tmpfs). Sai com o código do Maven.
# Exemplos: ./scripts/gates.sh -Dtest=MoneyTest
#           ./scripts/gates.sh -Dtest=GatesSentinelTest -Dcatraca.gates.falhar=true
set -uo pipefail
cd "$(dirname "$0")/.."

docker compose --profile gates build gates || exit $?

docker compose --profile gates run --rm -T gates "$@"
codigo=$?

docker compose --profile gates rm -sfv db-test > /dev/null 2>&1 || true

exit "$codigo"
