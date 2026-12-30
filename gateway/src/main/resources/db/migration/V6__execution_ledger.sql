CREATE TABLE aegistrace.ledger_head (
    tenant_id UUID NOT NULL,
    workspace_id UUID NOT NULL,
    last_sequence BIGINT NOT NULL DEFAULT 0 CHECK (last_sequence >= 0),
    last_hash CHAR(64) NOT NULL,
    PRIMARY KEY (tenant_id, workspace_id),
    FOREIGN KEY (tenant_id, workspace_id) REFERENCES aegistrace.workspace(tenant_id, id)
);

CREATE TABLE aegistrace.ledger_event (
    tenant_id UUID NOT NULL,
    workspace_id UUID NOT NULL,
    sequence BIGINT NOT NULL CHECK (sequence > 0),
    event_json TEXT NOT NULL,
    previous_hash CHAR(64) NOT NULL,
    event_hash CHAR(64) NOT NULL,
    PRIMARY KEY (tenant_id, workspace_id, sequence),
    FOREIGN KEY (tenant_id, workspace_id)
        REFERENCES aegistrace.ledger_head(tenant_id, workspace_id)
);
