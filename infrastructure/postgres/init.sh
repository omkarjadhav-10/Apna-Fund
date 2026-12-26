#!/usr/bin/env bash
set -euo pipefail
sql=(psql -X -v ON_ERROR_STOP=1 --username "$POSTGRES_USER")
"${sql[@]}" -d postgres <<'SQL'
REVOKE ALL ON DATABASE postgres, template1, template0 FROM PUBLIC;
SQL

for service in identity fund financial notification; do
  db="${service}_db"
  runtime="${service}_runtime"
  migration="${service}_migration"
  "${sql[@]}" -d postgres <<SQL
\getenv runtime_password ${service^^}_RUNTIME_PASSWORD
\getenv migration_password ${service^^}_MIGRATION_PASSWORD
CREATE ROLE $migration LOGIN PASSWORD :'migration_password';
CREATE ROLE $runtime LOGIN PASSWORD :'runtime_password';
CREATE DATABASE $db OWNER $migration;
REVOKE ALL ON DATABASE $db FROM PUBLIC;
GRANT CONNECT ON DATABASE $db TO $runtime;
SQL

  # Service Liquibase changesets grant only the table operations they need.
  "${sql[@]}" -d "$db" <<SQL
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO $runtime;
SQL
done
