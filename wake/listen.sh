#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
export LC_ALL=C
NOVA_SOURCE=$(timeout 4 pactl list short sources | awk 'tolower($2) ~ /brio/ && $2 !~ /monitor/ {print $2}')
[[ -n $NOVA_SOURCE && $NOVA_SOURCE != *$'\n'* && -f enabled ]]
export NOVA_SOURCE
[[ $(timeout 4 pactl get-source-mute "$NOVA_SOURCE") == "Mute: no" ]]
exec /usr/bin/python3 -IB wake.py listen
