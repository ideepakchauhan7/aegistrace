"""Authenticated internal API for recorded, side-effect-free replay."""

from contextlib import asynccontextmanager
import os
import secrets

from fastapi import Depends, FastAPI, HTTPException
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from .replay import ReplayInput, replay_recorded


def create_app(token: str | None = None) -> FastAPI:
    configured = token if token is not None else os.getenv("AEGISTRACE_REPLAY_INTERNAL_TOKEN", "")

    @asynccontextmanager
    async def lifespan(_: FastAPI):
        if len(configured) < 32:
            raise RuntimeError("AEGISTRACE_REPLAY_INTERNAL_TOKEN must contain at least 32 characters")
        yield

    app = FastAPI(title="AegisTrace Replay", docs_url=None, redoc_url=None, lifespan=lifespan)
    bearer = HTTPBearer(auto_error=False)

    def require_token(credentials: HTTPAuthorizationCredentials | None = Depends(bearer)) -> None:
        if credentials is None or not secrets.compare_digest(credentials.credentials, configured):
            raise HTTPException(status_code=401, detail="Authentication required")

    @app.get("/health")
    def health() -> dict[str, str]:
        return {"status": "UP"}

    @app.post("/internal/v1/replays", dependencies=[Depends(require_token)])
    def replay(request: ReplayInput) -> dict:
        return replay_recorded(request)

    return app


app = create_app()
