#!/usr/bin/env bash
# 把 jpackage 的 app-image 打成**一个可执行文件**（自解压），供 selfhost 分发。
#
# 先构建 app-image：
#   cd server && ../gradlew jpackageImage        # 产出 server/build/jpackage/maodouchat-server.app
# 再打包：
#   bash scripts/package-single-file.sh
# 产出：
#   dist/maodouchat-server-<ver>-<os>.run       （单文件，`chmod +x` 已有）
#
# 前置：bash、tar、python3（用于按字节精确拼接）。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APP_NAME="maodouchat-server"
VERSION="${APP_VERSION:-$(cd "$ROOT" && git rev-parse --short HEAD 2>/dev/null || echo dev)}"
OS="$(uname -s | tr '[:upper:]' '[:lower:]')"
# 允许显式指定 app-image 目录：既方便跨平台打包（把别的机器上构建好的镜像拿过来打），
# 也让"Linux 布局分支"可以在 macOS 上用一棵假目录树验证（本会话就是这么验的）。
if [[ -n "${APP_IMAGE_SRC:-}" ]]; then
  SRC="$APP_IMAGE_SRC"
else
  SRC="$ROOT/server/build/jpackage/$APP_NAME.app"
  [[ -d "$SRC" ]] || SRC="$ROOT/server/build/jpackage/$APP_NAME"
fi
if [[ ! -d "$SRC" ]]; then
  echo "[single-file] 缺少 app-image，请先跑： ( cd server && ../gradlew jpackageImage )" >&2
  exit 2
fi
if [[ "$(basename "$SRC")" == "$APP_NAME.app" ]]; then
  LAUNCHER_REL="$APP_NAME.app/Contents/MacOS/$APP_NAME"
  TAR_MEMBER="$APP_NAME.app"
else
  LAUNCHER_REL="$APP_NAME/bin/$APP_NAME"
  TAR_MEMBER="$APP_NAME"
fi

mkdir -p "$ROOT/dist"
OUT="$ROOT/dist/$APP_NAME-$VERSION-$OS.run"
STUB_SRC="$ROOT/scripts/templates/single-file-stub.sh"
TMP_STUB="$(mktemp)"
TMP_PAYLOAD="$(mktemp)"
trap 'rm -f "$TMP_STUB" "$TMP_PAYLOAD"' EXIT

python3 - "$STUB_SRC" "$TMP_STUB" "$APP_NAME" "$VERSION" "$LAUNCHER_REL" <<'PY'
import sys
src, out, app, ver, launcher = sys.argv[1:6]
body = open(src, encoding="utf-8").read()
body = body.replace("__APP_NAME__", app).replace("__APP_VERSION__", ver).replace("__LAUNCHER_REL__", launcher)
# 偏移占位必须保持 12 位定长，替换后长度不变
body = body.replace("__PAYLOAD_OFFSET__", "000000000000")
open(out, "w", encoding="utf-8").write(body)
PY

tar -czf "$TMP_PAYLOAD" -C "$(dirname "$SRC")" "$TAR_MEMBER"
STUB_LEN=$(wc -c < "$TMP_STUB" | tr -d ' ')
python3 - "$TMP_STUB" "$TMP_PAYLOAD" "$OUT" "$STUB_LEN" <<'PY'
import sys
stub_path, payload_path, out_path, stub_len = sys.argv[1:5]
stub = open(stub_path, "r", encoding="utf-8").read()
# 定长替换：把 12 位占位换成同样 12 位的实际偏移
stub = stub.replace("000000000000", f"{int(stub_len):012d}")
assert len(stub.encode()) == int(stub_len), "替换改变了 stub 长度，偏移会算错"
with open(out_path, "wb") as f:
    f.write(stub.encode())
    f.write(open(payload_path, "rb").read())
PY
chmod +x "$OUT"
echo "[single-file] 产出：${OUT}（$(du -h "${OUT}" | cut -f1)）"
echo "[single-file] 用法： $OUT --extract-only   /   $OUT --where   /   $OUT"
