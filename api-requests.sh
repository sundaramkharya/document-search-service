#!/usr/bin/env bash

set -euo pipefail

BASE_URL="${BASE_URL:-http://localhost:8080}"
TENANT_ID="${TENANT_ID:-acme-corp}"

echo "Health check"
curl -s "${BASE_URL}/health"
echo
echo

echo "Create document"
CREATE_RESPONSE="$(curl -s -X POST "${BASE_URL}/documents" \
  -H "Content-Type: application/json" \
  -H "X-Tenant-ID: ${TENANT_ID}" \
  -d '{
    "title": "Introduction to Distributed Systems",
    "content": "A distributed system is a system whose components communicate over a network.",
    "contentType": "text/plain",
    "metadata": {
      "author": "Jane Doe",
      "category": "engineering"
    }
  }')"
printf '%s\n\n' "${CREATE_RESPONSE}"

DOC_ID="$(printf '%s' "${CREATE_RESPONSE}" | sed -n 's/.*"id":"\([^"]*\)".*/\1/p')"

echo "Search document"
curl -s "${BASE_URL}/search?q=distributed%20systems&page=0&size=10" \
  -H "X-Tenant-ID: ${TENANT_ID}"
echo
echo

if [ -n "${DOC_ID}" ]; then
  echo "Fetch document ${DOC_ID}"
  curl -s "${BASE_URL}/documents/${DOC_ID}" -H "X-Tenant-ID: ${TENANT_ID}"
  echo
  echo

  echo "Delete document ${DOC_ID}"
  curl -s -X DELETE "${BASE_URL}/documents/${DOC_ID}" -H "X-Tenant-ID: ${TENANT_ID}"
  echo
else
  echo "Unable to extract document id from create response"
fi
