#!/usr/bin/env bash
set -euo pipefail

# DroidMCP End-to-End Verification Script
# Usage:
#   MCP_TOKEN="<your-bearer-token-from-app>" ./scripts/verify_mcp_e2e.sh [port]

PORT="${1:-8765}"
TOKEN="${MCP_TOKEN:-}"

if [ -z "$TOKEN" ]; then
  echo "Usage: MCP_TOKEN=\"<bearer_token_copied_from_DroidMCP_dashboard>\" $0 [port]"
  exit 1
fi

echo "[1/6] Forwarding TCP port ${PORT} over ADB..."
adb forward "tcp:${PORT}" "tcp:${PORT}"

BASE_URL="http://127.0.0.1:${PORT}"

echo "[2/6] Checking unauthenticated GET /health..."
HEALTH_RESP="$(curl -sS -w '\n%{http_code}' "${BASE_URL}/health")"
HEALTH_CODE="$(echo "$HEALTH_RESP" | tail -n1)"
HEALTH_BODY="$(echo "$HEALTH_RESP" | sed '$d')"
echo "  HTTP ${HEALTH_CODE}: ${HEALTH_BODY}"
test "$HEALTH_CODE" -eq 200
echo "$HEALTH_BODY" | grep -q '"status":"ok"'

echo "[3/6] Verifying unauthorized POST /mcp returns 401..."
UNAUTH_CODE="$(curl -sS -o /dev/null -w '%{http_code}' -X POST "${BASE_URL}/mcp" \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":0,"method":"ping"}')"
echo "  HTTP ${UNAUTH_CODE}"
test "$UNAUTH_CODE" -eq 401

echo "[4/6] Sending MCP initialize to POST /mcp..."
INIT_RESP="$(curl -sS -w '\n%{http_code}' -X POST "${BASE_URL}/mcp" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"verify_mcp_e2e","version":"1.0.0"}}}')"
INIT_CODE="$(echo "$INIT_RESP" | tail -n1)"
INIT_BODY="$(echo "$INIT_RESP" | sed '$d')"
echo "  HTTP ${INIT_CODE}: ${INIT_BODY}"
test "$INIT_CODE" -eq 200
echo "$INIT_BODY" | grep -q '"DroidMCP"'

echo "[5/6] Listing MCP tools via tools/list..."
LIST_RESP="$(curl -sS -w '\n%{http_code}' -X POST "${BASE_URL}/mcp" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list"}')"
LIST_CODE="$(echo "$LIST_RESP" | tail -n1)"
LIST_BODY="$(echo "$LIST_RESP" | sed '$d')"
echo "  HTTP ${LIST_CODE} ($(echo "$LIST_BODY" | wc -c) bytes)"
test "$LIST_CODE" -eq 200
echo "$LIST_BODY" | grep -q '"get_device_state"'
echo "$LIST_BODY" | grep -q '"get_accessibility_tree"'

echo "[6/6] Invoking get_device_state and get_accessibility_tree..."
STATE_RESP="$(curl -sS -w '\n%{http_code}' -X POST "${BASE_URL}/mcp" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"get_device_state","arguments":{}}}')"
STATE_CODE="$(echo "$STATE_RESP" | tail -n1)"
STATE_BODY="$(echo "$STATE_RESP" | sed '$d')"
echo "  get_device_state HTTP ${STATE_CODE}: ${STATE_BODY}"
test "$STATE_CODE" -eq 200
echo "$STATE_BODY" | grep -q '"battery_percent"'

TREE_RESP="$(curl -sS -w '\n%{http_code}' -X POST "${BASE_URL}/mcp" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"get_accessibility_tree","arguments":{"interactive_only":true}}}')"
TREE_CODE="$(echo "$TREE_RESP" | tail -n1)"
TREE_BODY="$(echo "$TREE_RESP" | sed '$d')"
echo "  get_accessibility_tree HTTP ${TREE_CODE}: $(echo "$TREE_BODY" | head -c 260)..."
test "$TREE_CODE" -eq 200
echo "$TREE_BODY" | grep -q '"jsonrpc":"2.0"'

echo "PASS: DroidMCP E2E verification succeeded!"
