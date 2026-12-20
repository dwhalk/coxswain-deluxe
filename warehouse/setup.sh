#!/usr/bin/env bash
# Coxswain Deluxe: every Google Cloud step for the warehouse, in one script.
#
#   bash warehouse/setup.sh <PROJECT_ID> [--samples]
#
# Run it in Google Cloud Shell (it has gcloud, bq, openssl and curl) from the repository root,
# or from anywhere: paths are relative to this script. Safe to run again: every step checks
# first and only creates what is missing. A second run redeploys the collector.
#
#   --samples   also load warehouse/samples/*.ndjson (skipped if they are already loaded)
#
# What it does:
#   1. Selects the project and checks that billing is enabled
#   2. Enables the APIs
#   3. Creates the dataset coxswain_raw (US) and the raw tables
#   4. (--samples) Loads the sample data
#   5. Creates the service account coxswain-collector, with write access to the dataset only
#   6. Creates the ingest token in Secret Manager (once)
#   7. Deploys the collector to Cloud Run
#   8. Checks the collector and prints the two values to enter in the app

set -euo pipefail

DATASET="coxswain_raw"
LOCATION="US"
REGION="us-central1"
SERVICE="coxswain-collector"
SA_NAME="coxswain-collector"
SECRET="coxswain-ingest-token"

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
COLLECTOR_DIR="$HERE/collector"
DDL="$HERE/bigquery/001_raw_tables.sql"
SAMPLES_DIR="$HERE/samples"

usage() {
  echo "Usage: bash warehouse/setup.sh <PROJECT_ID> [--samples]" >&2
  exit 2
}

step() { printf '\n\033[1m== %s\033[0m\n' "$*"; }
info() { printf '   %s\n' "$*"; }
fail() { printf '\n\033[31mERROR:\033[0m %s\n' "$*" >&2; exit 1; }

PROJECT=""
SAMPLES=false
for arg in "$@"; do
  case "$arg" in
    --samples) SAMPLES=true ;;
    -h|--help) usage ;;
    -*) echo "Unknown option: $arg" >&2; usage ;;
    *) [[ -z "$PROJECT" ]] || usage; PROJECT="$arg" ;;
  esac
done
[[ -n "$PROJECT" ]] || usage
[[ "$PROJECT" =~ ^[a-z][a-z0-9-]{4,28}[a-z0-9]$ ]] \
  || fail "'$PROJECT' is not a project ID (lowercase letters, digits and hyphens, e.g. coxswain-demo)."

for tool in gcloud bq openssl curl; do
  command -v "$tool" >/dev/null || fail "$tool not found. Run this in Google Cloud Shell."
done
[[ -f "$DDL" && -f "$COLLECTOR_DIR/main.py" ]] || fail "Run this from a checkout of the repository."

SA_EMAIL="$SA_NAME@$PROJECT.iam.gserviceaccount.com"

# --- 1 ------------------------------------------------------------------------------------
step "1/8 Project $PROJECT and billing"
gcloud config set project "$PROJECT" --quiet >/dev/null 2>&1 \
  || fail "Cannot select project $PROJECT. Create it at https://console.cloud.google.com/projectcreate"
gcloud projects describe "$PROJECT" --format='value(projectId)' >/dev/null 2>&1 \
  || fail "Project $PROJECT not found, or you have no access. Create it at https://console.cloud.google.com/projectcreate"
# The billing check needs the Cloud Billing API, which can be enabled without billing.
gcloud services enable cloudbilling.googleapis.com --quiet >/dev/null 2>&1 || true
BILLING="$(gcloud billing projects describe "$PROJECT" --format='value(billingEnabled)' 2>/dev/null || true)"
if [[ "${BILLING,,}" != "true" ]]; then
  fail "Billing is not enabled for $PROJECT (Cloud Run and BigQuery streaming need it;
       one user stays inside the free tier). Link a billing account here, then run this again:
       https://console.cloud.google.com/billing/linkedaccount?project=$PROJECT"
fi
info "Billing is enabled."

# --- 2 ------------------------------------------------------------------------------------
step "2/8 APIs (takes a minute the first time)"
gcloud services enable \
  bigquery.googleapis.com \
  run.googleapis.com \
  cloudbuild.googleapis.com \
  artifactregistry.googleapis.com \
  secretmanager.googleapis.com \
  iam.googleapis.com \
  --quiet
info "Enabled: bigquery, run, cloudbuild, artifactregistry, secretmanager, iam."

# --- 3 ------------------------------------------------------------------------------------
step "3/8 Dataset $DATASET and raw tables"
if bq --project_id="$PROJECT" show --dataset "$PROJECT:$DATASET" >/dev/null 2>&1; then
  info "Dataset $DATASET already exists."
else
  bq --project_id="$PROJECT" --location="$LOCATION" mk --dataset \
    --description "Coxswain Deluxe raw events, workouts and strokes" "$PROJECT:$DATASET" >/dev/null
  info "Created dataset $DATASET in $LOCATION."
fi
# CREATE TABLE IF NOT EXISTS: running it again changes nothing.
bq --project_id="$PROJECT" --location="$LOCATION" query --use_legacy_sql=false --quiet < "$DDL" >/dev/null
info "Tables events, workouts, strokes are in place."

# --- 4 ------------------------------------------------------------------------------------
step "4/8 Sample data"
if [[ "$SAMPLES" == true ]]; then
  SAMPLE_USER="$(head -n 1 "$SAMPLES_DIR/events.ndjson" | sed -E 's/.*"anonymous_id":"([^"]+)".*/\1/')"
  LOADED="$(bq --project_id="$PROJECT" --location="$LOCATION" query --use_legacy_sql=false --quiet \
    --format=csv "SELECT COUNT(*) FROM \`$PROJECT.$DATASET.events\` WHERE anonymous_id = '$SAMPLE_USER'" \
    | tail -n 1)"
  if [[ "$LOADED" =~ ^[0-9]+$ && "$LOADED" -gt 0 ]]; then
    info "Samples already loaded ($LOADED sample events), skipping."
  else
    for table in events workouts strokes; do
      bq --project_id="$PROJECT" --location="$LOCATION" load --quiet \
        --source_format=NEWLINE_DELIMITED_JSON "$PROJECT:$DATASET.$table" "$SAMPLES_DIR/$table.ndjson"
      info "Loaded samples into $table."
    done
  fi
else
  info "Skipped (add --samples to load the sample data)."
fi

# --- 5 ------------------------------------------------------------------------------------
step "5/8 Service account $SA_NAME"
if gcloud iam service-accounts describe "$SA_EMAIL" >/dev/null 2>&1; then
  info "Service account already exists."
else
  gcloud iam service-accounts create "$SA_NAME" \
    --display-name "Coxswain collector (writes to $DATASET)" --quiet
  info "Created $SA_EMAIL."
fi
# Least privilege: BigQuery Data Editor on this dataset only, not on the project. The collector
# only streams rows (tabledata.insertAll), which runs no BigQuery jobs, so it does not need
# roles/bigquery.jobUser. GRANT is idempotent. A new service account can take a few seconds to
# be visible to IAM, hence the retries.
GRANT="GRANT \`roles/bigquery.dataEditor\` ON SCHEMA \`$PROJECT\`.$DATASET TO \"serviceAccount:$SA_EMAIL\""
for attempt in 1 2 3 4 5 6; do
  if bq --project_id="$PROJECT" --location="$LOCATION" query --use_legacy_sql=false --quiet \
      "$GRANT" >/dev/null 2>&1; then
    break
  fi
  [[ "$attempt" -lt 6 ]] || fail "Could not grant dataset access to $SA_EMAIL. Run: bq query --use_legacy_sql=false '$GRANT'"
  info "Waiting for the service account to be visible ($attempt/5) ..."
  sleep 10
done
info "Granted roles/bigquery.dataEditor on dataset $DATASET."

# --- 6 ------------------------------------------------------------------------------------
step "6/8 Ingest token in Secret Manager"
if gcloud secrets describe "$SECRET" >/dev/null 2>&1; then
  info "Secret $SECRET already exists, keeping its token."
else
  # printf: no trailing newline in the secret.
  printf '%s' "$(openssl rand -hex 32)" \
    | gcloud secrets create "$SECRET" --replication-policy=automatic --data-file=- --quiet >/dev/null
  info "Created secret $SECRET with a new random token."
fi
gcloud secrets add-iam-policy-binding "$SECRET" \
  --member="serviceAccount:$SA_EMAIL" --role=roles/secretmanager.secretAccessor \
  --condition=None --quiet >/dev/null
info "$SA_NAME can read this secret (and no other)."

# --- 7 ------------------------------------------------------------------------------------
step "7/8 Deploy the collector to Cloud Run (takes 2-4 minutes)"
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
# --allow-unauthenticated: Cloud Run itself lets every request in, because the phone has no
# Google identity to present (and must never hold a Google key: the repository is public).
# The collector checks the ingest token on every batch instead; only /healthz is open.
gcloud run deploy "$SERVICE" \
  --source "$COLLECTOR_DIR" \
  --region "$REGION" \
  --service-account "$SA_EMAIL" \
  --set-secrets "INGEST_TOKEN=$SECRET:latest" \
  --set-env-vars "DATASET=$DATASET" \
  --allow-unauthenticated \
  --min-instances 0 \
  --max-instances 2 \
  --quiet \
  || fail "Deploy failed. If it says the policy does not allow allUsers, your organization blocks
       public services (Domain restricted sharing); use a project outside the organization."

# --- 8 ------------------------------------------------------------------------------------
step "8/8 Check"
URL="$(gcloud run services describe "$SERVICE" --region "$REGION" --format='value(status.url)')"
TOKEN="$(gcloud secrets versions access latest --secret "$SECRET")"
HEALTH="$(curl -sS -m 30 "$URL/healthz" || true)"
CHECK="$(curl -sS -m 60 -o /dev/null -w '%{http_code}' -X POST "$URL/v1/batch" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{}' || true)"
if [[ "$HEALTH" == "ok" ]]; then
  info "GET /healthz: ok"
else
  info "GET /healthz: unexpected answer '$HEALTH'"
fi
if [[ "$CHECK" == "200" ]]; then
  info "POST /v1/batch with the token: 200, token accepted."
else
  info "POST /v1/batch with the token: $CHECK (logs: gcloud run services logs read $SERVICE --region $REGION)"
fi

cat <<EOF

Done. In the app, Settings > Data > Send usage data, enter:

  Collector URL:  $URL
  Ingest token:   $TOKEN

Keep the token private: anyone with it can write rows into $DATASET.
To make a new one: gcloud secrets versions add $SECRET --data-file=<(printf '%s' "\$(openssl rand -hex 32)")
then run this script again (it redeploys) and enter the new token in the app.
EOF
