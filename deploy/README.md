# Deploy AegisTrace

The gateway, Python service, demo MCP server, and frontend are separate containers. The gateway applies Flyway migrations when it starts. Deploy a gateway image containing migration `V15__hosted_account_recovery.sql` before testing password recovery.

## Local Compose

1. Copy `.env.example` to `.env` and replace the database password and both token placeholders with distinct random secrets of at least 32 characters.
2. To enable hosted signup, set the `AEGISTRACE_SMTP_*` values in `.env` for a reachable SMTP server and set `AEGISTRACE_MAIL_FROM` to its verified sender address. Keep `.env` private; it is ignored by Git. The SMTP password is passed only to the gateway container.
3. Run `docker compose up -d --build` from the repository root. Open `http://localhost:3000` and use Sign up. The guest demo does not need SMTP; hosted signup and recovery do.
4. Check `docker compose ps` and `curl -f http://localhost:8080/actuator/health`. Use a mailbox you control to verify signup, password login, and password reset. Never paste verification codes into logs or issue reports.

For a local mail server in another Compose service, use its service name as `AEGISTRACE_SMTP_HOST`. `localhost` inside the gateway container refers to that container, not the host computer.

## Azure Container Apps

The [Azure manifest template](azure/containerapp.yaml.template) and [renderer](azure/render.py) create the three backend containers. The public frontend or edge proxy must forward `/api` and `/mcp` to the gateway over HTTPS. The rendered manifest and token files contain secrets and must stay outside Git.

1. Publish a release so `.github/workflows/release.yml` builds the gateway image with migration V15. Check that the image tag exists before updating the app.
2. In the Container App's **Secrets** settings, create a secret named `smtp-password` with the SMTP credential. Do not put that credential in the manifest template, Git, or a shell history entry.
3. In the gateway container's environment settings, set `AEGISTRACE_SMTP_HOST`, `AEGISTRACE_SMTP_PORT`, `AEGISTRACE_SMTP_USERNAME`, `AEGISTRACE_SMTP_AUTH`, `AEGISTRACE_SMTP_STARTTLS`, and `AEGISTRACE_MAIL_FROM`. Set `AEGISTRACE_SMTP_PASSWORD` to reference `smtp-password`. Use a verified sender and your provider's required TLS mode. Keep `AEGISTRACE_SESSION_COOKIE_SECURE=true` behind HTTPS.
4. Update only the gateway container image to the published tag, preserving existing database, edge, replay, and bootstrap secrets. Wait for the new revision to become healthy and confirm Flyway applied V15.
5. From the public frontend, request a signup code in a mailbox you control; create an account; sign out and sign in; request a password reset code; set a new password; then sign in with it. Confirm the previous password fails. Check gateway mail errors if a code is not delivered.

The default gateway mail target is `localhost:1025`, which is for local development. A public deployment needs an actual SMTP provider and a verified sender. The repository does not contain those credentials or prove that the live app is configured.
