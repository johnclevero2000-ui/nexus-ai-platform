#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${DATABASE_URL:?Define DATABASE_URL con una base de datos VACÍA y desechable}"
psql -q -v ON_ERROR_STOP=1 "$DATABASE_URL" -o /dev/null -f stub.sql \
  -f ../migrations/0001_init.sql -f ../migrations/0002_reconciliation.sql -f security.sql -f recovery.sql -f limits.sql
bash concurrency.sh
