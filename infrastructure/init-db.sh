#!/bin/sh
set -eu
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
\getenv app_password FLOWLAB_APP_PASSWORD
CREATE ROLE flowlab_app LOGIN PASSWORD :'app_password';
SQL
