FROM python:3.12-slim

WORKDIR /app
COPY ai-engine/requirements.lock .
RUN pip install --no-cache-dir -r requirements.lock
COPY ai-engine/ai_engine ./ai_engine

USER 65532:65532
EXPOSE 8000
CMD ["uvicorn", "ai_engine.app:app", "--host", "0.0.0.0", "--port", "8000"]
