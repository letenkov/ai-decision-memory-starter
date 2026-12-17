#!/bin/sh
set -eu
psql -v ON_ERROR_STOP=1 -U postgres -d memory <<'SQL'
\getenv migrator DM_MIGRATOR_PASSWORD
\getenv app DM_APP_PASSWORD
CREATE ROLE dm_migrator LOGIN PASSWORD :'migrator';
CREATE ROLE dm_app LOGIN PASSWORD :'app';
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT CREATE ON SCHEMA public TO dm_migrator;
ALTER DATABASE memory SET timezone TO 'UTC';
SQL
