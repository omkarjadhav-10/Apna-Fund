#!/usr/bin/env bash
set -euo pipefail

services=(identity fund financial notification)
for service in "${services[@]}"; do
  for kind in runtime migration; do
    role="${service}_${kind}"
    password_var="${role^^}_PASSWORD"
    export PGPASSWORD="${!password_var}"
    sql=(psql -X -h 127.0.0.1 -U "$role" -Atq -v ON_ERROR_STOP=1)
    db="${service}_db"
    access=$("${sql[@]}" -d "$db" -c "SELECT has_schema_privilege('public','USAGE'), has_schema_privilege('public','CREATE'), has_database_privilege(current_database(),'CREATE')")
    expected='t|f|f'
    if [[ "$kind" == migration ]]; then
      expected='t|t|t'
    fi
    if [[ "$access" != "$expected" ]]; then
      echo "Unexpected privileges for $role: $access" >&2
      exit 1
    fi
    for other in identity_db fund_db financial_db notification_db postgres template1; do
      [[ "$other" == "$db" ]] && continue
      if result=$("${sql[@]}" -d "$other" -c 'SELECT 1' 2>&1) || [[ "$result" != *'permission denied for database'* ]]; then
        echo "Expected CONNECT denial for $role on $other: $result" >&2
        exit 1
      fi
    done
    echo "$role: $db OK, five other databases denied"
  done
done
