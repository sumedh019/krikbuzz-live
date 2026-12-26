-- Executed once by the official Postgres image, on an empty volume.
-- Quote identifiers and literals with psql. Never echo credentials.
\getenv app_user APP_USER
\getenv app_password APP_PASSWORD
\getenv db_name POSTGRES_DB
CREATE ROLE :"app_user" LOGIN PASSWORD :'app_password' NOSUPERUSER NOCREATEDB NOCREATEROLE;
GRANT CONNECT, CREATE ON DATABASE :"db_name" TO :"app_user";
GRANT USAGE, CREATE ON SCHEMA public TO :"app_user";
