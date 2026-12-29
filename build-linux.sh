#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
build=${BUILD_DIR:-"$PWD/out"}
mkdir -p "$build"
build=$(realpath "$build")
cmake -S gateway -B "$build/gateway" -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build "$build/gateway" -j "${JOBS:-2}"
for t in sync_test ble_schema_test ble_state_test bluetooth_manager_test telephony_state_test; do
    "$build/gateway/$t"
done
c++ -std=c++17 -fPIC -Ispeech/src -Ispeech -Ispeech/nova speech/voice-contact.cpp $(pkg-config --cflags --libs Qt6Core Qt6Network Qt6WebSockets) -o "$build/voice"
for check in --cabin-check --test2 --check-questions --silence30; do "$build/voice" "$check"; done
mkdir -p "$build/replay"
cp assistant/{*.py,test.sh,test.jsonl,india.bin} "$build/replay/"
c++ -std=c++17 -fPIC -DREPLAY_ONLY assistant/assistant.cpp $(pkg-config --cflags --libs Qt6Core Qt6Network Qt6WebSockets) -o "$build/replay/worker"
(cd "$build/replay"; bash test.sh; python3 answers.py --test; python3 replay.py; python3 checks.py)
if [[ ${1:-} == --replay-only ]];then exit 0;fi
pkg-config --exists libcrypto || { echo "Install libssl-dev";exit 1; }
"$(pkg-config --variable=libexecdir Qt6Core)/moc" assistant/relay.cpp -o "$build/relay.moc"
c++ -std=c++17 -fPIC -I"$build" assistant/relay.cpp $(pkg-config --cflags --libs Qt6Core Qt6Network Qt6WebSockets Qt6DBus libcrypto) -o "$build/relay"
"$build/relay" --test
if [[ -n ${LLAMA_SRC:-} ]];then
  libs=${LLAMA_BUILD:-"$LLAMA_SRC/build"}
  c++ -std=c++17 -O1 -fPIC -I"$LLAMA_SRC/include" -I"$LLAMA_SRC/ggml/include" assistant/assistant.cpp -o "$build/worker" -L"$libs/src" -L"$libs/ggml/src" -L"$libs/ggml/src/ggml-cpu" -lllama -lggml -lggml-cpu -lggml-base -pthread -ldl $(pkg-config --cflags --libs Qt6Core Qt6Network Qt6WebSockets)
  cp assistant/india.bin "$build/"
fi
cp maps/{places,style,night}.json "$build/"
if [[ -n ${STARLO_MAP_ROOT:-} ]]; then
  python3 - "$build" "$STARLO_MAP_ROOT" <<'PY'
from pathlib import Path
import json,sys
out,assets=map(Path,sys.argv[1:])
assets=assets.resolve(strict=True)
for folder in ('tiles','labels-v1/fonts'):
    if not (assets/folder).is_dir():raise SystemExit('Missing '+folder+' under STARLO_MAP_ROOT')
for filename in ['style.json','night.json']:
    path=out/filename
    data=json.loads(path.read_text(encoding='utf8'))
    data['sources']['local']['tiles']=[assets.as_uri()+'/tiles/{z}/{x}/{y}.pbf']
    data['glyphs']=assets.as_uri()+'/labels-v1/fonts/{fontstack}/{range}.pbf'
    path.write_text(json.dumps(data),encoding='utf8')
PY
fi
mkdir -p "$build/speech" "$build/standby"
cp "$build/voice" speech/mic.sh "$build/speech/"
cp wake/{listen.sh,wake.py,starlo.npz,*.onnx,sample.wav} "$build/standby/"
cmake -S ui -B "$build/ui" -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build "$build/ui" -j "${JOBS:-2}"
echo NATIVE_CHECKS_PASS
