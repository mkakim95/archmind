-- Explicitly provisioned identities only. There is no first-login grant.
CREATE TABLE access_principal (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    issuer text NOT NULL CHECK (btrim(issuer) <> ''),
    subject text NOT NULL CHECK (btrim(subject) <> ''),
    enabled boolean NOT NULL DEFAULT false,
    UNIQUE (issuer, subject)
);

CREATE TABLE administrator_grant (
    principal_id uuid PRIMARY KEY REFERENCES access_principal(id) ON DELETE CASCADE
);

CREATE TABLE group_grant (
    principal_id uuid REFERENCES access_principal(id) ON DELETE CASCADE,
    group_id uuid REFERENCES service_group(id) ON DELETE CASCADE,
    permission text NOT NULL CHECK (permission IN ('READ','MAINTAIN')),
    PRIMARY KEY (principal_id, group_id, permission)
);
