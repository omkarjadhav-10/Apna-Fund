--liquibase formatted sql

--changeset mangesh:fund-001
CREATE TABLE funds (
    id uuid PRIMARY KEY,
    name text NOT NULL,
    status text NOT NULL,
    roster_version bigint NOT NULL CHECK (roster_version > 0)
);
CREATE TABLE memberships (
    id uuid PRIMARY KEY,
    fund_id uuid NOT NULL REFERENCES funds(id),
    user_id uuid NOT NULL,
    role text NOT NULL CHECK (role IN ('MEMBER', 'ADMIN', 'VICE_ADMIN')),
    active_from date NOT NULL,
    ended_on date CHECK (ended_on > active_from),
    UNIQUE (fund_id, user_id)
);
GRANT SELECT ON funds, memberships TO fund_runtime;

--changeset mangesh:fund-002 context:@local
INSERT INTO funds VALUES ('00000000-0000-0000-0000-000000000001', 'Demo Fund', 'LIVE', 1);
INSERT INTO memberships (id, fund_id, user_id, role, active_from) VALUES
('00000000-0000-0000-0000-000000000012', '00000000-0000-0000-0000-000000000001',
 '00000000-0000-0000-0000-000000000002', 'MEMBER', '2026-12-01'),
('00000000-0000-0000-0000-000000000013', '00000000-0000-0000-0000-000000000001',
 '00000000-0000-0000-0000-000000000003', 'ADMIN', '2026-12-01');

--changeset shiudkar9673:fund-003
-- The request reserves the key before creating the fund in the same transaction.
CREATE TABLE setup_requests (
    actor_id uuid NOT NULL,
    request_key uuid NOT NULL,
    fund_id uuid NOT NULL UNIQUE REFERENCES funds(id) DEFERRABLE INITIALLY DEFERRED,
    payload jsonb NOT NULL,
    PRIMARY KEY (actor_id, request_key)
);
GRANT SELECT, INSERT ON setup_requests TO fund_runtime;
GRANT INSERT ON funds, memberships TO fund_runtime;
