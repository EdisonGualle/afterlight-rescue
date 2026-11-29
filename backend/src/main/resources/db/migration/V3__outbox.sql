-- Transactional outbox: an event is written in the same transaction as the envelope it describes,
-- then published to Kafka by OutboxRelay. If Kafka is down, events wait here instead of being lost.
CREATE TABLE outbox_events (
    id            BIGSERIAL     PRIMARY KEY,
    topic         VARCHAR(128)  NOT NULL,
    event_key     VARCHAR(64)   NOT NULL,
    payload       BYTEA         NOT NULL,
    created_at    TIMESTAMPTZ   NOT NULL,
    published_at  TIMESTAMPTZ
);

CREATE INDEX outbox_events_unpublished_idx ON outbox_events (id) WHERE published_at IS NULL;
CREATE INDEX outbox_events_published_idx ON outbox_events (published_at) WHERE published_at IS NOT NULL;
