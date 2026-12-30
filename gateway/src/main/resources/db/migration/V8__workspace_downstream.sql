CREATE TABLE aegistrace.workspace_downstream (
    tenant_id UUID NOT NULL,
    workspace_id UUID NOT NULL,
    endpoint_url VARCHAR(2048) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, workspace_id),
    FOREIGN KEY (tenant_id, workspace_id)
        REFERENCES aegistrace.workspace(tenant_id, id)
);
