#!/usr/bin/env bash
# Coxswain Deluxe: run dbt every night in Google Cloud, as a Cloud Run job.
#
#   bash warehouse/dbt_job.sh <PROJECT_ID> [--time HH:MM] [--time-zone ZONE] [--run-now]
#
# Run it in Google Cloud Shell from a checkout of the repository, after warehouse/setup.sh.
# Safe to run again: every step checks first, and a second run rebuilds and redeploys the job
# (do that after changing the dbt models).
#
#   --time HH:MM      when to run each day (default 03:17)
#   --time-zone ZONE  IANA time zone for --time, e.g. America/New_York (default Etc/UTC)
#   --run-now         also run the job once now and wait for it (2-4 minutes)
#
# What it does:
#   1. Selects the project and enables the APIs
#   2. Creates the datasets coxswain_staging and coxswain_marts
#   3. Creates the service account coxswain-dbt: reads coxswain_raw, writes the two dbt
#      datasets, runs queries. Nothing else.
#   4. Builds warehouse/dbt into an image and deploys the Cloud Run job coxswain-dbt
#   5. Schedules it with Cloud Scheduler, once a day
#   6. (--run-now) Runs it once

set -euo pipefail

RAW="coxswain_raw"
DBT_DATASETS=("coxswain_staging" "coxswain_marts")
LOCATION="US"
REGION="us-central1"
JOB="coxswain-dbt"
SA_NAME="coxswain-dbt"
SCHEDULE_NAME="coxswain-dbt-nightly"

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DBT_DIR="$HERE/dbt"

usage() {
  echo "Usage: bash warehouse/dbt_job.sh <PROJECT_ID> [--time HH:MM] [--time-zone ZONE] [--run-now]" >&2
  exit 2
}

step() { printf '\n\033[1m== %s\033[0m\n' "$*"; }
info() { printf '   %s\n' "$*"; }
fail() { printf '\n\033[31mERROR:\033[0m %s\n' "$*" >&2; exit 1; }

PROJECT=""
TIME="03:17"
TIME_ZONE="Etc/UTC"
RUN_NOW=false
while [[ $# -gt 0 ]]; do
  case "$1" in
    --time) [[ $# -ge 2 ]] || usage; TIME="$2"; shift ;;
    --time-zone) [[ $# -ge 2 ]] || usage; TIME_ZONE="$2"; shift ;;
    --run-now) RUN_NOW=true ;;
    -h|--help) usage ;;
    -*) echo "Unknown option: $1" >&2; usage ;;
    *) [[ -z "$PROJECT" ]] || usage; PROJECT="$1" ;;
  esac
  shift
done
[[ -n "$PROJECT" ]] || usage
[[ "$PROJECT" =~ ^[a-z][a-z0-9-]{4,28}[a-z0-9]$ ]] \
  || fail "'$PROJECT' is not a project ID (lowercase letters, digits and hyphens, e.g. coxswain-demo)."
[[ "$TIME" =~ ^([01][0-9]|2[0-3]):([0-5][0-9])$ ]] || fail "--time must be HH:MM, e.g. 03:17."
HOUR="$((10#${BASH_REMATCH[1]}))"
MINUTE="$((10#${BASH_REMATCH[2]}))"
CRON="$MINUTE $HOUR * * *"

for tool in gcloud bq; do
  command -v "$tool" >/dev/null || fail "$tool not found. Run this in Google Cloud Shell."
done
[[ -f "$DBT_DIR/dbt_project.yml" && -f "$DBT_DIR/Dockerfile" ]] \
  || fail "Run this from a checkout of the repository."

SA_EMAIL="$SA_NAME@$PROJECT.iam.gserviceaccount.com"

# Grants a role on one dataset with SQL (works for a dataset-level role, unlike gcloud).
# Retries while a new service account is not yet visible to BigQuery.
grant_dataset() {
  local role="$1" dataset="$2" sql attempt
  sql="GRANT \`$role\` ON SCHEMA \`$PROJECT\`.$dataset TO \"serviceAccount:$SA_EMAIL\""
  for attempt in 1 2 3 4 5 6; do
    if bq --project_id="$PROJECT" --location="$LOCATION" query --use_legacy_sql=false --quiet \
        "$sql" >/dev/null 2>&1; then
      info "Granted $role on $dataset."
      return 0
    fi
    [[ "$attempt" -lt 6 ]] || fail "Could not grant $role on $dataset. Run: bq query --use_legacy_sql=false '$sql'"
    info "Waiting for the service account to be visible ($attempt/5) ..."
    sleep 10
  done
}

# --- 1 ------------------------------------------------------------------------------------
step "1/6 Project $PROJECT and APIs (takes a minute the first time)"
gcloud config set project "$PROJECT" --quiet >/dev/null 2>&1 \
  || fail "Cannot select project $PROJECT."
bq --project_id="$PROJECT" show --dataset "$PROJECT:$RAW" >/dev/null 2>&1 \
  || fail "Dataset $RAW not found. Run warehouse/setup.sh first."
gcloud services enable \
  bigquery.googleapis.com \
  run.googleapis.com \
  cloudbuild.googleapis.com \
  artifactregistry.googleapis.com \
  cloudscheduler.googleapis.com \
  iam.googleapis.com \
  --quiet
info "Enabled: bigquery, run, cloudbuild, artifactregistry, cloudscheduler, iam."

# --- 2 ------------------------------------------------------------------------------------
step "2/6 Datasets for dbt"
# Created here, so the job needs no right to create datasets in the project.
for dataset in "${DBT_DATASETS[@]}"; do
  if bq --project_id="$PROJECT" show --dataset "$PROJECT:$dataset" >/dev/null 2>&1; then
    info "Dataset $dataset already exists."
  else
    bq --project_id="$PROJECT" --location="$LOCATION" mk --dataset \
      --description "Coxswain Deluxe, built by dbt" "$PROJECT:$dataset" >/dev/null
    info "Created dataset $dataset in $LOCATION."
  fi
done

# --- 3 ------------------------------------------------------------------------------------
step "3/6 Service account $SA_NAME"
if gcloud iam service-accounts describe "$SA_EMAIL" >/dev/null 2>&1; then
  info "Service account already exists."
else
  gcloud iam service-accounts create "$SA_NAME" \
    --display-name "Coxswain dbt job" --quiet >/dev/null
  info "Created $SA_EMAIL."
fi
# jobUser: may run queries (billed to this project). It grants no access to any data.
gcloud projects add-iam-policy-binding "$PROJECT" \
  --member="serviceAccount:$SA_EMAIL" --role=roles/bigquery.jobUser \
  --condition=None --quiet >/dev/null
info "Granted roles/bigquery.jobUser on the project (run queries, no data access)."
grant_dataset roles/bigquery.dataViewer "$RAW"
for dataset in "${DBT_DATASETS[@]}"; do
  grant_dataset roles/bigquery.dataEditor "$dataset"
done

# --- 4 ------------------------------------------------------------------------------------
step "4/6 Build and deploy the Cloud Run job $JOB (takes 3-5 minutes)"
# Newer projects build `--source` deploys as the Compute Engine default service account, which
# needs the Cloud Run Builder role to build and push the image.
PROJECT_NUMBER="$(gcloud projects describe "$PROJECT" --format='value(projectNumber)')"
BUILD_SA="$PROJECT_NUMBER-compute@developer.gserviceaccount.com"
if gcloud iam service-accounts describe "$BUILD_SA" >/dev/null 2>&1; then
  gcloud projects add-iam-policy-binding "$PROJECT" \
    --member="serviceAccount:$BUILD_SA" --role=roles/run.builder \
    --condition=None --quiet >/dev/null
  info "Build service account can build the image."
fi
gcloud run jobs deploy "$JOB" \
  --source "$DBT_DIR" \
  --region "$REGION" \
  --service-account "$SA_EMAIL" \
  --set-env-vars "COXSWAIN_GCP_PROJECT=$PROJECT" \
  --tasks 1 \
  --max-retries 1 \
  --task-timeout 30m \
  --memory 1Gi \
  --quiet \
  || fail "Deploy failed. See the build log link above."
info "Deployed job $JOB."

# --- 5 ------------------------------------------------------------------------------------
step "5/6 Schedule: every day at $TIME ($TIME_ZONE)"
# Cloud Scheduler starts the job as coxswain-dbt, which may start this job and no other.
gcloud run jobs add-iam-policy-binding "$JOB" --region "$REGION" \
  --member="serviceAccount:$SA_EMAIL" --role=roles/run.invoker --quiet >/dev/null
RUN_URI="https://run.googleapis.com/v2/projects/$PROJECT/locations/$REGION/jobs/$JOB:run"
if gcloud scheduler jobs describe "$SCHEDULE_NAME" --location "$REGION" >/dev/null 2>&1; then
  ACTION=update
else
  ACTION=create
fi
gcloud scheduler jobs "$ACTION" http "$SCHEDULE_NAME" \
  --location "$REGION" \
  --schedule "$CRON" \
  --time-zone "$TIME_ZONE" \
  --uri "$RUN_URI" \
  --http-method POST \
  --oauth-service-account-email "$SA_EMAIL" \
  --quiet >/dev/null \
  || fail "Could not $ACTION the schedule. Is '$TIME_ZONE' a valid time zone (e.g. America/New_York)?"
info "Schedule $SCHEDULE_NAME: '$CRON' in $TIME_ZONE (${ACTION}d)."

# --- 6 ------------------------------------------------------------------------------------
step "6/6 Run now"
if [[ "$RUN_NOW" == true ]]; then
  if gcloud run jobs execute "$JOB" --region "$REGION" --wait --quiet; then
    info "The job ran: dbt build passed."
  else
    fail "The job failed. Logs: gcloud beta run jobs logs read $JOB --region $REGION"
  fi
else
  info "Skipped (add --run-now to run it once now)."
fi

cat <<EOF

Done. dbt now runs every day at $TIME ($TIME_ZONE).

  Run it now:     gcloud run jobs execute $JOB --region $REGION --wait
  See past runs:  https://console.cloud.google.com/run/jobs/details/$REGION/$JOB/executions?project=$PROJECT
  Pause it:       gcloud scheduler jobs pause $SCHEDULE_NAME --location $REGION

After changing the dbt models, run this script again to rebuild the job.
EOF
