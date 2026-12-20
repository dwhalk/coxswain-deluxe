#!/usr/bin/env bash
# What the Cloud Run job does each night. Exits non-zero if a model or a test fails, so the
# failed execution shows in Cloud Run (and in its logs).
set -euo pipefail
: "${COXSWAIN_GCP_PROJECT:?COXSWAIN_GCP_PROJECT is not set}"

# Old raw data is a warning in the log, not a failure: no rowing for a week is allowed.
dbt source freshness || echo "Source freshness: see the warnings above."
dbt build
