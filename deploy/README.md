# Public demo deployment (Stage 13)

The intended low-traffic demo uses Cloudflare Workers Static Assets for `frontend`, one Azure Container App with the gateway, AI engine, and controlled demo server, and a Supabase PostgreSQL database. Docker Compose remains the self-hosted installation. This deployment has not been published or measured yet.

## Required account details

- An active Azure for Students subscription, its subscription ID, a supported Container Apps region, and remaining credit. Use a `WorkloadProfiles` environment with its built-in Consumption profile; keep the replica minimum at zero and maximum at one. Check actual Azure billing and quotas before publishing.
- A Supabase project. Copy the **session pooler** host, port, database name, and username from its Connect dialog. Use TLS. The JDBC URL should have the form `jdbc:postgresql://POOLER_HOST:5432/postgres?sslmode=require`. Keep the database password in an Azure Container Apps secret.
- Supabase's `public` schema contains platform objects. The Azure gateway sets Flyway's default and managed schema to `aegistrace`, so its history table and migrations stay in the application's schema. Do not baseline or clean Supabase's `public` schema.
- A Cloudflare Worker named `aegistrace` connected to this repository with `frontend` as root, `npm ci && npm run build` as the build command, and `npx wrangler@4 deploy` as the deploy command. The `frontend/wrangler.jsonc` file uploads the built `dist` assets. Set `API_ORIGIN` to the Azure Container App HTTPS origin and `AEGISTRACE_EDGE_TOKEN` as an encrypted Worker secret with the same random value as the Azure secret. Do not publish the source `frontend` directory as static assets.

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

The renderer looks up the existing Container Apps environment, prompts for the Supabase database password without echoing it, and creates a manifest and two token files with owner-only permissions. It refuses to overwrite them. Keep the token files private. In Cloudflare Worker settings, set `API_ORIGIN` to `https://` followed by the reported Azure FQDN, and set `AEGISTRACE_EDGE_TOKEN` as an encrypted secret with the exact contents of `deploy/azure/edge-token.txt`. After checking the deployment, remove the local manifest and token files from Cloud Shell.

If an Express deployment failed before creating an app, use `git pull` in the existing checkout instead of cloning again. Remove the three ignored rendered files from that failed attempt, create `aegistrace-standard-env` with the command above, and rerun the renderer. Verify `properties.environmentMode` is `WorkloadProfiles` before rendering. Check `az containerapp list -g aegistrace-demo -o table` first; an existing app needs inspection before reusing its name.

If the existing Supabase deployment crashes with Flyway's `Found non-empty schema(s) "public"` error, update only the gateway container's environment variables with `az containerapp update -g aegistrace-demo -n aegistrace-demo --container-name gateway --set-env-vars SPRING_FLYWAY_DEFAULT_SCHEMA=aegistrace SPRING_FLYWAY_SCHEMAS=aegistrace`. This creates a new revision and retains the existing Azure secrets. The source template includes these values for future renders.

Verify the Azure health endpoint, then run `python3 benchmarks/guest_smoke.py --base https://aegistrace.ideepakchauhan7.workers.dev` and check all six playground scenarios, tenant isolation, and replay. Check Azure usage, Supabase storage, and Cloudflare Worker requests after deployment. Do not claim production uptime, production throughput, user adoption, or attack prevention metrics from the synthetic Stage 12 tests. Record genuine deployed measurements separately once the service is live.

Free-tier limits can cause cold starts, database pauses, request failures, or credit exhaustion. Keep the Azure replica cap and verify the subscription spending limit before accepting public traffic. Supabase Free may pause after inactivity and has no production availability commitment.
