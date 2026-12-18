# Built by Cloud Build when you run `gcloud run deploy --source warehouse/collector`
# (gcloud uses this Dockerfile when one is present, instead of buildpacks).
FROM python:3.12-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PORT=8080

WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY main.py schema.py ./

RUN useradd --system --uid 10001 collector
USER collector

# One worker with threads: the work is waiting on BigQuery, and Cloud Run scales instances.
# --timeout 0 leaves request timeouts to Cloud Run.
CMD exec gunicorn --bind ":${PORT}" --workers 1 --threads 8 --timeout 0 main:app
