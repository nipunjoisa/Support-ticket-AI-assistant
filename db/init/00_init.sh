#!/bin/bash
# Runs once, on the first start of the gvenzl/oracle-free container, after
# APP_USER has been created in FREEPDB1. Creates the schema as that user.
set -euo pipefail

for f in /opt/ticket-sql/*.sql; do
  echo "== running $f as ${APP_USER}"
  sqlplus -s "${APP_USER}/${APP_USER_PASSWORD}@//localhost:1521/FREEPDB1" @"$f" <<'EOF'
exit
EOF
done
