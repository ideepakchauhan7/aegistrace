# Hosted Google sign-in

Hosted sign-in is disabled until the gateway is configured. The public demo and existing bearer-token API continue to work without it.

## Google OAuth client

Create a Google OAuth **Web application** client with:

- Authorized JavaScript origin: `https://aegistrace.ideepakchauhan7.workers.dev`
- Authorized redirect URI: `https://aegistrace.ideepakchauhan7.workers.dev/login/oauth2/code/google`

Set the Google OAuth consent screen audience and test-user list as appropriate for the people who should be allowed to sign in. AegisTrace requires a verified Google email. It keys accounts by Google's subject ID, so email changes do not create a new workspace.

## Gateway configuration

Deploy a gateway image containing migrations V12 and V13, then set:

| Variable | Value |
| --- | --- |
| `AEGISTRACE_GOOGLE_LOGIN_ENABLED` | `true` |
| `AEGISTRACE_PUBLIC_URL` | `https://aegistrace.ideepakchauhan7.workers.dev` |
| `AEGISTRACE_GOOGLE_CLIENT_ID` | OAuth Web application client ID |
| `AEGISTRACE_GOOGLE_CLIENT_SECRET` | OAuth client secret, stored as a deployment secret |

For the current Azure Container App, run the following in Azure Cloud Shell. Enter the client ID when prompted and the secret at the hidden prompt; do not paste the secret into chat or commit it.

```bash
az containerapp update --resource-group aegistrace-demo --name aegistrace-demo \
  --container-name gateway \
  --image ghcr.io/ideepakchauhan7/aegistrace-gateway:v0.1.0-rc.6
read -rp 'Google OAuth client ID: ' GOOGLE_CLIENT_ID
read -rsp 'Google OAuth client secret: ' GOOGLE_CLIENT_SECRET
echo
az containerapp secret set --resource-group aegistrace-demo --name aegistrace-demo \
  --secrets google-client-secret="$GOOGLE_CLIENT_SECRET"
unset GOOGLE_CLIENT_SECRET
az containerapp update --resource-group aegistrace-demo --name aegistrace-demo \
  --container-name gateway \
  --set-env-vars \
  AEGISTRACE_GOOGLE_LOGIN_ENABLED=true \
  AEGISTRACE_PUBLIC_URL=https://aegistrace.ideepakchauhan7.workers.dev \
  AEGISTRACE_GOOGLE_CLIENT_ID="$GOOGLE_CLIENT_ID" \
  AEGISTRACE_GOOGLE_CLIENT_SECRET=secretref:google-client-secret
unset GOOGLE_CLIENT_ID
```

The Cloudflare Worker must proxy `/oauth2/*` and `/login/oauth2/*` to this gateway. The browser session is stored in PostgreSQL, so a signed-in user can continue after the Azure Container App scales to zero and restarts. The session cookie is HttpOnly, Secure, SameSite=Lax, and expires after eight hours of inactivity.

## User flow

Open **Sign in**, continue with Google, then open **Console**. AegisTrace creates one private tenant and workspace on first sign-in. Generate an **AGENT** credential and copy it immediately. Set it as `AEGISTRACE_TOKEN` in the agent process, add the MCP connector shown in Console, register the downstream MCP tools, and publish an allow policy. The generated token is shown once; its hash is stored in the database.

Sign-out invalidates only the browser session. Existing agent credentials remain active until they are revoked.
