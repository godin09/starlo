#!/bin/bash
set -eu
cd "$(dirname "$0")"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/visteon-pbap"
echo '{"mac":"00:11:22:33:44:55","contact_list":[{"name":"Test","number":"1001"},{"name":"Test","number":"1002"},{"name":"Unique","number":"1003"}]}' > "$tmp/visteon-pbap/phonebook.json"
XDG_RUNTIME_DIR="$tmp" VISTEON_PLACES="$tmp/no.csv" timeout 120 "${1:-./worker}" replay < test.jsonl > "$tmp/out"
test "$(wc -l < "$tmp/out")" = "$(wc -l < test.jsonl)"
echo "$(wc -l <test.jsonl) native replay cases passed"
