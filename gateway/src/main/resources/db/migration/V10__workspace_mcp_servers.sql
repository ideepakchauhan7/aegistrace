CREATE TABLE aegistrace.workspace_mcp_server (
    tenant_id UUID NOT NULL,
    workspace_id UUID NOT NULL,
    name VARCHAR(40) NOT NULL CHECK (name ~ '^[a-z0-9][a-z0-9-]{0,39}$'),
    endpoint_url VARCHAR(2048) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, workspace_id, name),
    FOREIGN KEY (tenant_id, workspace_id)
        REFERENCES aegistrace.workspace(tenant_id, id)
);
