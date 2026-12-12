# Cloud Run deployment Dockerfile (build context: repo root so /planner is bundled).
# Local docker-compose continues to use server/Dockerfile with ../planner mounted read-only.
FROM python:3.12-slim

WORKDIR /srv

COPY server/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt \
    && adduser --disabled-password --gecos "" app \
    && mkdir -p /srv/logs \
    && chown app:app /srv/logs

COPY server/providers.toml .
COPY server/app app
COPY planner /planner

USER app
EXPOSE 8000

CMD ["sh", "-c", "exec uvicorn app.main:app --host 0.0.0.0 --port ${PORT:-8000}"]
