--liquibase formatted sql

--changeset mangesh:identity-001
CREATE TABLE users (
    id uuid PRIMARY KEY,
    google_sub text NOT NULL UNIQUE,
    email text NOT NULL
);

CREATE TABLE sessions (
    refresh_hash bytea PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id),
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz
);

GRANT SELECT, INSERT, UPDATE (email) ON users TO identity_runtime;
GRANT SELECT, INSERT, UPDATE (revoked_at) ON sessions TO identity_runtime;

--changeset shiudkar9673:identity-002
ALTER TABLE users ADD COLUMN display_name text NOT NULL DEFAULT '';
GRANT UPDATE (display_name) ON users TO identity_runtime;
