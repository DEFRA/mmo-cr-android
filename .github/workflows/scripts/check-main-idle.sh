#!/usr/bin/env bash
# Merging while a main run is active can reject its tag push or cancel a pending main run, losing its tag.
set -euo pipefail

# 45 min covers one running plus one pending main run (each ~10-14 min) with runner start-up headroom.
TIMEOUT_SECONDS="${IDLE_TIMEOUT_SECONDS:-2700}"
POLL_SECONDS="${IDLE_POLL_SECONDS:-30}"
DEADLINE=$(( SECONDS + TIMEOUT_SECONDS ))
QUEUE_RUN_CREATED="$(gh run view "${GITHUB_RUN_ID}" --repo "${GITHUB_REPOSITORY}" --json createdAt --jq '.createdAt')"

# Skip this group's own push run (same commit) and runs from later merges, which aren't ours to wait on.
active_runs() {
  gh run list --repo "${GITHUB_REPOSITORY}" --workflow "${CI_WORKFLOW_FILE}" --branch main --limit 20 \
    --json status,event,headSha,createdAt,url \
    --jq ".[] | select(.status != \"completed\" and .event != \"merge_group\" and .headSha != \"${GITHUB_SHA}\"
      and .createdAt < \"${QUEUE_RUN_CREATED}\") | .url"
}

while true; do
  ACTIVE_RUNS="$(active_runs)"
  if [[ -z "${ACTIVE_RUNS}" ]]; then
    echo "No other active Android CI runs on main; safe to merge."
    exit 0
  fi
  if (( SECONDS >= DEADLINE )); then
    while read -r RUN_URL; do
      echo "::error::Android CI is still running on main: ${RUN_URL}"
    done <<< "${ACTIVE_RUNS}"
    echo "::error::Main stayed busy for ${TIMEOUT_SECONDS}s. Re-queue this PR once that run finishes." >&2
    exit 1
  fi
  echo "Waiting for Android CI on main to finish: $(tr '\n' ' ' <<< "${ACTIVE_RUNS}")"
  sleep "${POLL_SECONDS}"
done
