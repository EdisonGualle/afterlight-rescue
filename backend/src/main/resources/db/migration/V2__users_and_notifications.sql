-- Registered users and their emergency contacts (security-privacy R8).
-- Contact names and phone numbers are encrypted by the application (AES-256-GCM) before they
-- reach the database, so a database dump alone does not reveal them.
CREATE TABLE users (
    id                UUID         PRIMARY KEY,
    signing_key       BYTEA        NOT NULL UNIQUE,
    display_name_enc  BYTEA        NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL,
    updated_at        TIMESTAMPTZ  NOT NULL,
    CONSTRAINT users_signing_key_size CHECK (octet_length(signing_key) = 32)
);

CREATE TABLE contacts (
    user_id    UUID      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    position   SMALLINT  NOT NULL,
    name_enc   BYTEA     NOT NULL,
    phone_enc  BYTEA     NOT NULL,
    PRIMARY KEY (user_id, position)
);

-- One row per SOS: the primary key guarantees a single notification even when many phones
-- upload the same SOS at the same time (sos-management R8.6).
CREATE TABLE sos_notifications (
    sos_id      UUID         PRIMARY KEY,
    user_id     UUID         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    status      VARCHAR(16)  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL
);

CREATE INDEX sos_notifications_user_time_idx ON sos_notifications (user_id, created_at);
