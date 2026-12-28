#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT_DIR="${1:?Usage: build_ciadpi.sh <out-dir> [--host-only]}"
MODE="${2:-android}"

BYEDPI_COMMIT="306b65d4acb3d9b1bb253974867287fb677b13be"
BYEDPI_SHORT="${BYEDPI_COMMIT:0:12}"
TARBALL_URL="https://github.com/hufrea/byedpi/archive/${BYEDPI_COMMIT}.tar.gz"
SRC_CACHE="$OUT_DIR/src"
TARBALL="$OUT_DIR/byedpi-${BYEDPI_SHORT}.tar.gz"
SRC_DIR="$SRC_CACHE/byedpi-${BYEDPI_COMMIT}"

mkdir -p "$SRC_CACHE"
if [ ! -f "$TARBALL" ]; then
  echo "[ciadpi] Downloading hufrea/byedpi @ ${BYEDPI_SHORT}..."
  curl -fsSL -o "$TARBALL" "$TARBALL_URL"
fi

rm -rf "$SRC_CACHE"/byedpi-*
tar -xzf "$TARBALL" -C "$SRC_CACHE"
SRC_DIR="$(find "$SRC_CACHE" -maxdepth 1 -type d -name 'byedpi-*' | head -n 1)"
if [ -z "$SRC_DIR" ] || [ ! -d "$SRC_DIR" ]; then
  echo "ERROR: Could not locate extracted byedpi directory under $SRC_CACHE" >&2
  exit 1
fi

echo "[ciadpi] Patching main.c and proxy.c for JNI embedding ($SRC_DIR)..."
python3 - "$SRC_DIR" <<'PY'
import os, re, sys

src_dir = sys.argv[1]

# 1. Patch main.c: rename main() to ciadpi_cli_main() so JNI calls parse_args()/init()/clear_params() directly.
main_path = os.path.join(src_dir, "main.c")
with open(main_path, "r", encoding="utf-8") as f:
    main_src = f.read()

main_src, n1 = re.subn(
    r"\bint\s+main\s*\(\s*int\s+argc\s*,\s*char\s*\*\*argv\s*\)",
    "int ciadpi_cli_main(int argc, char **argv)",
    main_src,
    count=1,
)
assert n1 == 1, f"Failed to rename main() in main.c (n1={n1})"

# Ensure non-static visibility for parse_args, init, and clear_params (already non-static in 306b65d4).
assert "int parse_args(int argc, char **argv)" in main_src, "parse_args signature changed!"
assert "int init(void)" in main_src, "init signature changed!"
assert "void clear_params(char *line, char **argv)" in main_src, "clear_params signature changed!"

with open(main_path, "w", encoding="utf-8") as f:
    f.write(main_src)

# 2. Patch conev.h: track per-connection post-connect MSS/WCLAMP release flags.
conev_path = os.path.join(src_dir, "conev.h")
with open(conev_path, "r", encoding="utf-8") as f:
    conev_src = f.read()

mark_line = "    bool mark; //"
assert conev_src.count(mark_line) == 1, "Could not find unique mark field in conev.h"
conev_src = conev_src.replace(
    mark_line,
    mark_line + "\n    bool tubr_wclamp_released;\n    bool tubr_mss_restored;",
    1,
)
with open(conev_path, "w", encoding="utf-8") as f:
    f.write(conev_src)

# 3. Patch proxy.c: guard SIGINT/SIGTERM handlers under #ifndef ANDROID_JNI and wire post-connect MSS/WCLAMP.
proxy_path = os.path.join(src_dir, "proxy.c")
with open(proxy_path, "r", encoding="utf-8") as f:
    proxy_src = f.read()

sig_block = "    signal(SIGINT, on_cancel);\n    signal(SIGTERM, on_cancel);"
assert proxy_src.count(sig_block) == 1, "Could not find unique SIGINT/SIGTERM block in proxy.c"
proxy_src = proxy_src.replace(
    sig_block,
    "#ifndef ANDROID_JNI\n" + sig_block + "\n#endif",
    1,
)

srv_decl = "int server_fd, res_fds[RFD_COUNT];"
assert proxy_src.count(srv_decl) == 1, "Could not find unique server_fd decl in proxy.c"
proxy_src = proxy_src.replace(
    srv_decl,
    srv_decl + "\nextern int g_tubr_post_mss;\nextern int g_tubr_post_wclamp;",
    1,
)

on_conn_anchor = "        val->cb = &on_tunnel;\n        val->pair->cb = &on_tunnel;"
assert proxy_src.count(on_conn_anchor) == 1, "Could not find unique on_connect cb anchor in proxy.c"
on_conn_hook = (
    "#ifdef ANDROID_JNI\n"
    "        if (g_tubr_post_mss > 0) {\n"
    "#ifdef TCP_MAXSEG\n"
    "            int tubr_mss = g_tubr_post_mss;\n"
    "            setsockopt(val->fd, IPPROTO_TCP, TCP_MAXSEG, (const char *)&tubr_mss, sizeof(tubr_mss));\n"
    "#endif\n"
    "        }\n"
    "        if (g_tubr_post_wclamp > 0) {\n"
    "#ifdef TCP_WINDOW_CLAMP\n"
    "            int tubr_wc = g_tubr_post_wclamp;\n"
    "            setsockopt(val->fd, IPPROTO_TCP, TCP_WINDOW_CLAMP, (const char *)&tubr_wc, sizeof(tubr_wc));\n"
    "#endif\n"
    "            int tubr_rbuf = g_tubr_post_wclamp * 2;\n"
    "            setsockopt(val->fd, SOL_SOCKET, SO_RCVBUF, (const char *)&tubr_rbuf, sizeof(tubr_rbuf));\n"
    "        }\n"
    "#endif\n"
    + on_conn_anchor
)
proxy_src = proxy_src.replace(on_conn_anchor, on_conn_hook, 1)

recv_anchor = "        n = tcp_recv_hook(pool, val, buff);\n        if (n == 0) break;\n        if (n < 0 ) return -1;"
assert proxy_src.count(recv_anchor) == 1, "Could not find unique tcp_recv_hook anchor in proxy.c"
recv_hook = (
    recv_anchor + "\n"
    "#ifdef ANDROID_JNI\n"
    "        if (val->flag == FLAG_CONN && g_tubr_post_wclamp > 0 && !val->tubr_wclamp_released && val->recv_count >= 20480) {\n"
    "#ifdef TCP_WINDOW_CLAMP\n"
    "            int tubr_big_wc = 262144;\n"
    "            setsockopt(val->fd, IPPROTO_TCP, TCP_WINDOW_CLAMP, (const char *)&tubr_big_wc, sizeof(tubr_big_wc));\n"
    "#endif\n"
    "            int tubr_big_rbuf = 262144;\n"
    "            setsockopt(val->fd, SOL_SOCKET, SO_RCVBUF, (const char *)&tubr_big_rbuf, sizeof(tubr_big_rbuf));\n"
    "            val->tubr_wclamp_released = true;\n"
    "        }\n"
    "#endif"
)
proxy_src = proxy_src.replace(recv_anchor, recv_hook, 1)

send_anchor = "        ssize_t sn = tcp_send_hook(pool, pair, buff, &n, &wait);\n        if (sn < 0) {\n            return -1;\n        }"
assert proxy_src.count(send_anchor) == 1, "Could not find unique tcp_send_hook anchor in proxy.c"
send_hook = (
    send_anchor + "\n"
    "#ifdef ANDROID_JNI\n"
    "        if (pair->flag == FLAG_CONN && g_tubr_post_mss > 0 && !pair->tubr_mss_restored && sn > 0) {\n"
    "#ifdef TCP_MAXSEG\n"
    "            int tubr_def_mss = 1460;\n"
    "            setsockopt(pair->fd, IPPROTO_TCP, TCP_MAXSEG, (const char *)&tubr_def_mss, sizeof(tubr_def_mss));\n"
    "#endif\n"
    "            pair->tubr_mss_restored = true;\n"
    "        }\n"
    "#endif"
)
proxy_src = proxy_src.replace(send_anchor, send_hook, 1)

with open(proxy_path, "w", encoding="utf-8") as f:
    f.write(proxy_src)
PY

SRCS=(
  "$SRC_DIR/main.c"
  "$SRC_DIR/proxy.c"
  "$SRC_DIR/conev.c"
  "$SRC_DIR/desync.c"
  "$SRC_DIR/packets.c"
  "$SRC_DIR/extend.c"
  "$SRC_DIR/mpool.c"
  "$SCRIPT_DIR/ciadpi_jni.c"
)

if [ "$MODE" = "--host-only" ]; then
  if [ -z "${JAVA_HOME:-}" ]; then
    JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
  fi
  HOST_OUT="$OUT_DIR/host"
  mkdir -p "$HOST_OUT"
  CC_BIN="${CC:-gcc}"
  echo "[ciadpi] Compiling host libciadpi.so using $CC_BIN (JAVA_HOME=$JAVA_HOME)..."
  "$CC_BIN" -std=gnu99 -O2 -fPIC -shared -D_DEFAULT_SOURCE -DANDROID_JNI \
    -I"$SRC_DIR" -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
    "${SRCS[@]}" -lpthread -o "$HOST_OUT/libciadpi.so"
  ls -lh "$HOST_OUT/libciadpi.so"
  exit 0
fi

# Android NDK build for arm64-v8a, armeabi-v7a, and x86.
NDK_DIR="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:-}}"
if [ -z "$NDK_DIR" ] || [ ! -d "$NDK_DIR" ]; then
  ANDROID_SDK="${ANDROID_HOME:-/opt/android-sdk}"
  NDK_DIR="$(ls -d "$ANDROID_SDK"/ndk/* 2>/dev/null | sort -V | tail -n 1 || true)"
fi
if [ -z "$NDK_DIR" ] || [ ! -d "$NDK_DIR" ]; then
  echo "ERROR: Android NDK not found. Set ANDROID_NDK_HOME or install NDK under ANDROID_HOME/ndk/." >&2
  exit 1
fi

TOOLCHAIN="$NDK_DIR/toolchains/llvm/prebuilt/linux-x86_64/bin"
if [ ! -d "$TOOLCHAIN" ]; then
  echo "ERROR: NDK toolchain dir not found: $TOOLCHAIN" >&2
  exit 1
fi

echo "[ciadpi] Using NDK: $NDK_DIR"
mkdir -p "$OUT_DIR/jniLibs/arm64-v8a" "$OUT_DIR/jniLibs/armeabi-v7a" "$OUT_DIR/jniLibs/x86"

build_abi() {
  local ABI="$1"
  local CC_PATH="$2"
  local OUT_SO="$OUT_DIR/jniLibs/$ABI/libciadpi.so"
  echo "[ciadpi] Building $ABI..."
  "$CC_PATH" -std=gnu99 -O2 -s -fPIC -shared -D_DEFAULT_SOURCE -DANDROID_JNI \
    -I"$SRC_DIR" -Wl,-z,max-page-size=16384 \
    "${SRCS[@]}" -llog -o "$OUT_SO"
  local SZ
  SZ=$(stat -c%s "$OUT_SO")
  if [ "$SZ" -le 1024 ] || [ "$SZ" -ge 524288 ]; then
    echo "ERROR: Unexpected size for $OUT_SO: $SZ bytes" >&2
    exit 1
  fi
  echo "  -> $OUT_SO ($SZ bytes)"
}

build_abi "arm64-v8a"   "$TOOLCHAIN/aarch64-linux-android24-clang"
build_abi "armeabi-v7a" "$TOOLCHAIN/armv7a-linux-androideabi24-clang"
build_abi "x86"         "$TOOLCHAIN/i686-linux-android24-clang"

ls -lh "$OUT_DIR/jniLibs/"*/libciadpi.so
