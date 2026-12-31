# Public demo deployment (Stage 13)

The low-traffic demo uses Cloudflare Workers Static Assets for `frontend`, one Azure Container App with the gateway, AI engine, and controlled demo server, and a Supabase PostgreSQL database. Docker Compose remains the self-hosted installation. The public demo was first verified on 2026-12-31; ongoing availability and usage are not established by that check.

## Required account details

- An active Azure for Students subscription, its subscription ID, a supported Container Apps region, and remaining credit. Use a `WorkloadProfiles` environment with its built-in Consumption profile; keep the replica minimum at zero and maximum at one. Check actual Azure billing and quotas before publishing.
- A Supabase project. Copy the **session pooler** host, port, database name, and username from its Connect dialog. Use TLS. The JDBC URL should have the form `jdbc:postgresql://POOLER_HOST:5432/postgres?sslmode=require`. Keep the database password in an Azure Container Apps secret.
- Supabase's `public` schema contains platform objects. The Azure gateway sets Flyway's default and managed schema to `aegistrace`, so its history table and migrations stay in the application's schema. Do not baseline or clean Supabase's `public` schema.
- A Cloudflare Worker named `aegistrace` connected to this repository with `frontend` as root, `npm ci && npm run build` as the build command, and `npx wrangler@4 deploy` as the deploy command. The `frontend/wrangler.jsonc` file uploads the built `dist` assets and sets the nonsecret `API_ORIGIN` runtime variable to the Azure Container App HTTPS origin. Set `AEGISTRACE_EDGE_TOKEN` as an encrypted Worker secret with the same random value as the Azure secret. Update the origin in Wrangler if the Azure hostname changes. Do not publish the source `frontend` directory as static assets.

Do not commit account credentials, rendered manifests, or tokens. Use different random values of at least 32 characters for the bootstrap, replay, and edge tokens. The Azure manifest template is `deploy/azure/containerapp.yaml.template`; its rendered `containerapp.yaml` is ignored by Git. Replace every `AEGISTRACE_*` placeholder with account-specific values before applying it. The public MCP host must match the Azure ingress hostname. Do not set it to a wildcard.

## Release and verification

Publishing a GitHub release with a version tag triggers `.github/workflows/release.yml` to publish versioned images to GHCR. Make the three packages readable by Azure or configure authenticated registry pull. Deploy the images from the same release tag using the Azure template. The Cloudflare Worker forwards only `/api/*` and `/mcp`; the gateway rejects requests without the shared edge token when `AEGISTRACE_EDGE_TOKEN` is configured.

For the Central India demo, create a standard workload profiles environment. The built-in Consumption profile supports the three containers in the manifest; Express environments do not support sidecars. First install or update the Container Apps CLI extension and confirm that `az containerapp env create --help` lists `--environment-mode`. In Azure Cloud Shell (Bash), run:

```bash
az account set --subscription eb5c5a9c-5cb8-4548-bb7c-a64e5f6a78de
az extension add --name containerapp --upgrade --allow-preview true
az containerapp env create \
  --name aegistrace-standard-env \
  --resource-group aegistrace-demo \
  --location centralindia \
  --environment-mode WorkloadProfiles \
  --logs-destination none
git clone https://github.com/ideepakchauhan7/aegistrace.git
cd aegistrace
python3 deploy/azure/render.py \
  --db-host aws-1-eu-west-1.pooler.supabase.com \
  --db-user postgres.rcdhyjkujnhffeximpau
az containerapp create \
  --resource-group aegistrace-demo \
  --name aegistrace-demo \
  --yaml deploy/azure/containerapp.yaml \
  --query properties.configuration.ingress.fqdn \
  --output tsv
```

The renderer looks up the existing Container Apps environment, prompts for the Supabase database password without echoing it, and creates a manifest and two token files with owner-only permissions. It refuses to overwrite them. Keep the token files private. In Cloudflare Worker settings, set `AEGISTRACE_EDGE_TOKEN` as an encrypted secret with the exact contents of `deploy/azure/edge-token.txt`. Wrangler redeploys replace dashboard plaintext variables that are not declared in its source configuration; the nonsecret `API_ORIGIN` is therefore tracked in `frontend/wrangler.jsonc`. After checking the deployment, remove the local manifest and token files from Cloud Shell.

If an Express deployment failed before creating an app, use `git pull` in the existing checkout instead of cloning again. Remove the three ignored rendered files from that failed attempt, create `aegistrace-standard-env` with the command above, and rerun the renderer. Verify `properties.environmentMode` is `WorkloadProfiles` before rendering. Check `az containerapp list -g aegistrace-demo -o table` first; an existing app needs inspection before reusing its name.

If the existing Supabase deployment crashes with Flyway's `Found non-empty schema(s) "public"` error, update only the gateway container's environment variables with `az containerapp update -g aegistrace-demo -n aegistrace-demo --container-name gateway --set-env-vars SPRING_FLYWAY_DEFAULT_SCHEMA=aegistrace SPRING_FLYWAY_SCHEMAS=aegistrace`. This creates a new revision and retains the existing Azure secrets. The source template includes these values for future renders.

Verify the Azure health endpoint, then run `python3 benchmarks/guest_smoke.py --base https://aegistrace.ideepakchauhan7.workers.dev` and check all six playground scenarios, tenant isolation, and replay. Check Azure usage, Supabase storage, and Cloudflare Worker requests after deployment. Do not claim production uptime, production throughput, user adoption, or attack prevention metrics from the synthetic Stage 12 tests. Record genuine deployed measurements separately once the service is live.

### First public verification (2026-12-31)

- GitHub prerelease `v0.1.0-rc.1` published three publicly pullable GHCR images; the Azure Container App deployed that tag in a `WorkloadProfiles` environment in Central India.
- Azure `/actuator/health` returned HTTP 200 with `status: UP` after Flyway was configured to use the `aegistrace` schema. The Cloudflare Worker served the frontend and `/api/v1/status` returned HTTP 200 through the proxy.
- One run of `benchmarks/guest_smoke.py` against the public Worker passed seven checks: allowed call, policy denial, redaction, approval request and retry, ledger trace, and recorded replay. All seven responses were HTTP 200. This is a single functional check, not a throughput or uptime measurement.
- A separate live isolation check created two distinct guest workspaces, invoked a tool in the first, and queried each workspace's ledger with its own reviewer token. The first returned three events and the second returned none; both ledger requests returned HTTP 200. This is one observed isolation check, not a general security proof.
- A direct guest-session request to the Azure origin without the edge token returned HTTP 401. Cloudflare's Browser Integrity Check blocked Python's default `urllib` User-Agent with error 1010; the smoke client now identifies itself explicitly.

Azure usage, Supabase storage, Cloudflare request counts, and browser UI scenarios remain to be measured or verified separately before making claims about them. The free demo showed intermittent 502/503 responses during scale-up; the smoke check passed only after the gateway became ready.

Free-tier limits can cause cold starts, database pauses, request failures, or credit exhaustion. Keep the Azure replica cap and verify the subscription spending limit before accepting public traffic. Supabase Free may pause after inactivity and has no production availability commitment.
