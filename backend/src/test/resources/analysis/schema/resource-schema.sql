-- Comments must never contribute a table: CREATE TABLE app.ghost (id BIGINT);
CREATE SCHEMA IF NOT EXISTS app;

CREATE TABLE IF NOT EXISTS app.resource (
    id            BIGSERIAL,
    reference     VARCHAR(64) NOT NULL,
    status        VARCHAR(16) NOT NULL DEFAULT 'NEW',
    CONSTRAINT pk_resource PRIMARY KEY (id),
    CONSTRAINT chk_resource_status
        CHECK (status IN ('NEW', 'DONE'))
);

CREATE TABLE app.resource_item (
    id          BIGSERIAL PRIMARY KEY,
    resource_id BIGINT NOT NULL,
    description VARCHAR(64) NOT NULL,
    CONSTRAINT fk_resource_item_resource
        FOREIGN KEY (resource_id)
        REFERENCES app.resource (id)
);

CREATE TABLE app.resource_audit (
    id          BIGSERIAL PRIMARY KEY,
    resource_id BIGINT NOT NULL REFERENCES app.resource (id)
);

ALTER TABLE app.resource_item
    ADD CONSTRAINT fk_resource_item_audit
    FOREIGN KEY (id) REFERENCES app.resource_audit (id);

INSERT INTO app.resource (reference, status)
VALUES ('a; not a statement break', 'NEW');
