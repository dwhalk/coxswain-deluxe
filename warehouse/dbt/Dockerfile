# The nightly dbt job. Built by Cloud Build when warehouse/dbt_job.sh runs
# `gcloud run jobs deploy --source warehouse/dbt`.
FROM python:3.12-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    DBT_PROFILES_DIR=/app/profiles \
    DBT_SEND_ANONYMOUS_USAGE_STATS=false

WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY dbt_project.yml run_job.sh ./
COPY macros macros
COPY models models
COPY tests tests
# The example profile works as is: oauth picks up the job's service account, and the project
# comes from COXSWAIN_GCP_PROJECT. No key in the image.
COPY profiles.yml.example profiles/profiles.yml

RUN useradd --system --uid 10001 --home-dir /app dbt && chown -R dbt /app
USER dbt

CMD ["bash", "run_job.sh"]
