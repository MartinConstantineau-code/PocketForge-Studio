#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."

if [[ "${1:-}" == "--probe-only" ]]; then
  python3 tools/offline_network_isolation_test.py offline
  exit $?
fi

python3 tools/offline_network_isolation_test.py baseline

if unshare -n true >/dev/null 2>&1; then
  unshare -n python3 tools/offline_network_isolation_test.py offline
elif sudo -n unshare -n true >/dev/null 2>&1; then
  sudo -n unshare -n python3 tools/offline_network_isolation_test.py offline
else
  echo "SKIP: Linux network namespaces are not permitted in this environment; no offline result is claimed" >&2
  exit 77
fi
