CREATE TABLE krikbuzz.users (
    id UUID PRIMARY KEY,
    email VARCHAR(254) NOT NULL UNIQUE CHECK (email <> '' AND email = lower(btrim(email))),
    name VARCHAR(100) NOT NULL CHECK (btrim(name) <> ''),
    password_hash VARCHAR(60) NOT NULL,
    role VARCHAR(5) NOT NULL CHECK (role IN ('FAN', 'ADMIN')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
