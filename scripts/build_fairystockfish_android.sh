#!/usr/bin/env bash
set -euo pipefail

NDK_HOME="${1:?Usage: $0 <ANDROID_NDK_HOME> <OUTPUT_JNILIBS_DIR>}"
OUT_DIR="${2:?Usage: $0 <ANDROID_NDK_HOME> <OUTPUT_JNILIBS_DIR>}"

NDK_BIN="$NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
if [ ! -d "$NDK_BIN" ]; then
  echo "NDK toolchain bin not found at: $NDK_BIN" >&2
  exit 1
fi

export PATH="$NDK_BIN:$PATH"

WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

echo "Cloning Fairy-Stockfish..."
git clone --depth 1 https://github.com/fairy-stockfish/Fairy-Stockfish.git "$WORK_DIR/Fairy-Stockfish"
SRC_DIR="$WORK_DIR/Fairy-Stockfish/src"

echo "Running host UCI smoke test (chess + makruk)..."
make -C "$SRC_DIR" -j"$(nproc)" build ARCH=x86-64 optimize=yes nnue=no largeboards=no
python3 - "$SRC_DIR/stockfish" <<'PY'
import subprocess
import sys

engine = subprocess.Popen(
    [sys.argv[1]],
    stdin=subprocess.PIPE,
    stdout=subprocess.PIPE,
    stderr=subprocess.STDOUT,
    text=True,
    bufsize=1,
)

def send(command):
    engine.stdin.write(command + "\n")
    engine.stdin.flush()

def read_until(marker):
    for line in engine.stdout:
        print(line, end="", flush=True)
        if line.strip() == marker or (marker == "bestmove" and line.startswith("bestmove ")):
            return
    raise RuntimeError(f"Fairy-Stockfish exited while waiting for {marker}")

try:
    send("uci")
    read_until("uciok")
    for variant in ("makruk", "chess"):
        send(f"setoption name UCI_Variant value {variant}")
        send("isready")
        read_until("readyok")
        send("position startpos")
        send("go depth 5")
        read_until("bestmove")
finally:
    if engine.poll() is None:
        send("quit")
        engine.wait(timeout=10)
PY
make -C "$SRC_DIR" clean

build_abi() {
  local abi="$1"
  local arch="$2"
  local compiler="$3"
  local extra_ldflags="${4:-}"

  echo "=== Building Fairy-Stockfish for $abi (ARCH=$arch) ==="
  make -C "$SRC_DIR" clean
  make -C "$SRC_DIR" -j"$(nproc)" build \
    ARCH="$arch" \
    COMP=ndk \
    CXX="$NDK_BIN/$compiler" \
    COMPCXX="$NDK_BIN/$compiler" \
    optimize=yes \
    debug=no \
    nnue=no \
    largeboards=no \
    EXTRALDFLAGS="$extra_ldflags"

  "$NDK_BIN/llvm-strip" "$SRC_DIR/stockfish"
  mkdir -p "$OUT_DIR/$abi"
  cp "$SRC_DIR/stockfish" "$OUT_DIR/$abi/libfairystockfish.so"
  chmod 755 "$OUT_DIR/$abi/libfairystockfish.so"
  file "$OUT_DIR/$abi/libfairystockfish.so"
}

build_abi "arm64-v8a" "armv8" "aarch64-linux-android24-clang++" "-Wl,-z,max-page-size=16384"
build_abi "armeabi-v7a" "armv7-neon" "armv7a-linux-androideabi24-clang++" ""
build_abi "x86_64" "x86-64" "x86_64-linux-android24-clang++" "-Wl,-z,max-page-size=16384"

echo "Fairy-Stockfish Android binaries ready in $OUT_DIR"
