-- Envelopes uploaded by devices. The server stores only routing metadata and the
-- opaque encrypted payload; it cannot read location, notes or contact data.
CREATE TABLE envelopes (
    id                UUID         PRIMARY KEY,
    message_type      SMALLINT     NOT NULL,
    recipient_key_id  BYTEA        NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL,
    expires_at        TIMESTAMPTZ  NOT NULL,
    priority          SMALLINT     NOT NULL,
    max_hops          SMALLINT     NOT NULL,
    hop_count         SMALLINT     NOT NULL,
    ack_for           UUID,
    header_bytes      BYTEA        NOT NULL,
    encrypted_payload BYTEA        NOT NULL,
    signature         BYTEA        NOT NULL,
    received_at       TIMESTAMPTZ  NOT NULL,
    CONSTRAINT envelopes_expiry_after_creation CHECK (expires_at > created_at),
    CONSTRAINT envelopes_hops_within_limit CHECK (hop_count BETWEEN 0 AND max_hops)
);

CREATE INDEX envelopes_expires_at_idx ON envelopes (expires_at);
CREATE INDEX envelopes_recipient_idx ON envelopes (recipient_key_id, expires_at);
CREATE INDEX envelopes_ack_for_idx ON envelopes (ack_for) WHERE ack_for IS NOT NULL;
