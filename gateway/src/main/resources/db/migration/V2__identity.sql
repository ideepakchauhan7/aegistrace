CREATE TABLE aegistrace.tenant (
    id UUID PRIMARY KEY,
    slug VARCHAR(80) NOT NULL UNIQUE,
    name VARCHAR(160) NOT NULL
);

CREATE TABLE aegistrace.workspace (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES aegistrace.tenant(id),
    slug VARCHAR(80) NOT NULL,
    name VARCHAR(160) NOT NULL,
    UNIQUE (tenant_id, id),
    UNIQUE (tenant_id, slug)
);

CREATE TABLE aegistrace.principal (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES aegistrace.tenant(id),
    name VARCHAR(160) NOT NULL,
    kind VARCHAR(16) NOT NULL CHECK (kind IN ('USER', 'AGENT')),
    UNIQUE (tenant_id, id),
    UNIQUE (tenant_id, name)
);

CREATE TABLE aegistrace.workspace_membership (
    tenant_id UUID NOT NULL,
    principal_id UUID NOT NULL,
    workspace_id UUID NOT NULL,
    role VARCHAR(24) NOT NULL CHECK (role IN ('ADMINISTRATOR', 'DEVELOPER', 'SECURITY_REVIEWER', 'AUDITOR')),
    PRIMARY KEY (tenant_id, principal_id, workspace_id),
    FOREIGN KEY (tenant_id, principal_id) REFERENCES aegistrace.principal(tenant_id, id),
    FOREIGN KEY (tenant_id, workspace_id) REFERENCES aegistrace.workspace(tenant_id, id)
);

CREATE TABLE aegistrace.api_credential (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    principal_id UUID NOT NULL,
    workspace_id UUID NOT NULL,
    token_hash CHAR(64) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    revoked_at TIMESTAMPTZ,
    FOREIGN KEY (tenant_id, principal_id, workspace_id)
        REFERENCES aegistrace.workspace_membership(tenant_id, principal_id, workspace_id)
);
