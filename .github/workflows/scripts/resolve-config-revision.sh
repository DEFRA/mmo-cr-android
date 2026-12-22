#!/usr/bin/env bash
set -euo pipefail
# Resolves config revision R for this run (ADR 0032): earlier release runs at the tag's commit, or an override.

MAX_REVISION=99
: "${GITHUB_REPOSITORY:?}" "${GITHUB_RUN_ID:?}" "${GITHUB_SHA:?}" "${GITHUB_REF_NAME:?}" "${GITHUB_WORKFLOW_REF:?}" "${GITHUB_OUTPUT:?}"

workflow_path="${GITHUB_WORKFLOW_REF%@*}"
workflow_file="${workflow_path##*/}"

# Only older runs on this tag count, so every attempt of a run resolves the same R.
earlier_runs="$(gh api --paginate \
  "repos/${GITHUB_REPOSITORY}/actions/workflows/${workflow_file}/runs?head_sha=${GITHUB_SHA}&event=workflow_dispatch&per_page=100" \
  --jq "[.workflow_runs[] | select(.id < ${GITHUB_RUN_ID} and .head_branch == \"${GITHUB_REF_NAME}\" and ((.display_title // \"\") | startswith(\"BrowserStack only - \") | not))] | length" |
  awk '{ total += $1 } END { print total + 0 }')"

override="${CONFIG_REVISION_OVERRIDE:-}"
if [[ -n "${override}" ]]; then
  if [[ ! "${override}" =~ ^(0|[1-9][0-9]?)$ ]]; then
    echo "::error::config_revision '${override}' must be empty (automatic) or a whole number from 0 to ${MAX_REVISION}." >&2
    exit 1
  fi
  revision="${override}"
  echo "::warning::Config revision ${revision} set by override (automatic value would be ${earlier_runs})."
else
  revision="${earlier_runs}"
fi

if (( revision > MAX_REVISION )); then
  echo "::error::Config revision ${revision} exceeds ${MAX_REVISION}; raise VERSION_CODE and release a new tag." >&2
  exit 1
fi

echo "Config revision ${revision} for ${GITHUB_REF_NAME} (${earlier_runs} earlier release run(s) on this tag)."
echo "config_revision=${revision}" >> "${GITHUB_OUTPUT}"
