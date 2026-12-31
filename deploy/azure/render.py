"""Render the Azure Container App manifest without storing credentials in Git."""

import argparse
import getpass
import json
import os
import re
import secrets
import subprocess
from pathlib import Path
from urllib.parse import urlsplit


HERE = Path(__file__).resolve().parent


def azure_value(resource_group: str, environment: str, query: str, allow_empty: bool = False) -> str:
    result = subprocess.check_output(
        ["az", "containerapp", "env", "show", "--resource-group", resource_group,
         "--name", environment, "--query", query, "--output", "tsv"],
        text=True,
    ).strip()
    if not result and not allow_empty:
        raise SystemExit(f"Azure environment has no {query}")
    return result


def private_file(path: Path, content: str) -> None:
    with open(path, "x", opener=lambda name, flags: os.open(name, flags, 0o600)) as stream:
        stream.write(content)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--resource-group", default="aegistrace-demo")
    parser.add_argument("--environment", default="aegistrace-standard-env")
    parser.add_argument("--app-name", default="aegistrace-demo")
    parser.add_argument("--region", default="centralindia")
    parser.add_argument("--version", default="v0.1.0-rc.1")
    parser.add_argument("--db-host", required=True)
    parser.add_argument("--db-user", required=True)
    parser.add_argument("--public-origin", default="https://aegistrace.ideepakchauhan7.workers.dev")
    args = parser.parse_args()
    if not re.fullmatch(r"[a-z0-9-]+", args.app_name):
        parser.error("app name must contain only lowercase letters, digits and hyphens")
    if not re.fullmatch(r"v[0-9A-Za-z.-]+", args.version):
        parser.error("version must be a release tag")
    public_origin = urlsplit(args.public_origin)
    if (public_origin.scheme != "https" or not public_origin.hostname or public_origin.username
            or public_origin.password or public_origin.path or public_origin.query or public_origin.fragment):
        parser.error("public origin must be an HTTPS origin without a path, query, or fragment")
    paths = [HERE / "containerapp.yaml", HERE / "bootstrap-token.txt", HERE / "edge-token.txt"]
    if any(path.exists() for path in paths):
        raise SystemExit("Remove the previous ignored manifest and token files before rendering again")
    environment_id = azure_value(args.resource_group, args.environment, "id")
    mode = azure_value(args.resource_group, args.environment, "properties.environmentMode", allow_empty=True)
    if mode.lower() == "express":
        raise SystemExit("Express environments do not support the three-container deployment; create a WorkloadProfiles environment")
    domain = azure_value(args.resource_group, args.environment, "properties.defaultDomain")
    if not domain.endswith("azurecontainerapps.io"):
        raise SystemExit("Unexpected Azure Container Apps domain")
    password = getpass.getpass("Supabase database password (hidden): ")
    if not password:
        raise SystemExit("Database password is required")
    bootstrap = secrets.token_urlsafe(48)
    replay = secrets.token_urlsafe(48)
    edge = secrets.token_urlsafe(48)
    replacements = {
        "AEGISTRACE_APP_NAME": args.app_name,
        "AEGISTRACE_REGION": args.region,
        "AEGISTRACE_ENVIRONMENT_ID": environment_id,
        "AEGISTRACE_DATABASE_PASSWORD": password,
        "AEGISTRACE_BOOTSTRAP_TOKEN_VALUE": bootstrap,
        "AEGISTRACE_REPLAY_TOKEN_VALUE": replay,
        "AEGISTRACE_EDGE_TOKEN_VALUE": edge,
        "AEGISTRACE_JDBC_URL": f"jdbc:postgresql://{args.db_host}:5432/postgres?sslmode=require",
        "AEGISTRACE_DATABASE_USERNAME": args.db_user,
        "AEGISTRACE_PUBLIC_MCP_HOST": f"{args.app_name}.{domain}:*",
        "AEGISTRACE_PUBLIC_MCP_ORIGIN": args.public_origin,
    }
    rendered = (HERE / "containerapp.yaml.template").read_text()
    for marker, value in replacements.items():
        rendered = rendered.replace(marker, json.dumps(value))
    rendered = rendered.replace("AEGISTRACE_VERSION", args.version)
    private_file(paths[0], rendered)
    private_file(paths[1], bootstrap + "\n")
    private_file(paths[2], edge + "\n")
    print(f"Rendered {paths[0]} for https://{args.app_name}.{domain}")
    print("Store the bootstrap and edge tokens securely; never paste them into chat or commit them.")


if __name__ == "__main__":
    main()
