#!/usr/bin/env bash
# Maodouchat 服务端 · **自解压单文件分发**
#
# 这是一个"单文件"，但**不是** native 单二进制：它把 jpackage 的 app-image（含内置 JRE）
# 用 tar.gz 附在自己后面，首次运行时展开到用户目录再启动。目标机无需安装 JDK。
# 真正无需解压的单二进制需要 GraalVM native-image（见 docs/single-artifact.md 的差距记录）。
#
# 用法：
#   ./maodouchat-server-<ver>-<os>.run                 # 展开（若未展开）并启动
#   ./maodouchat-server-<ver>-<os>.run --extract-only  # 只展开，打印安装目录
#   ./maodouchat-server-<ver>-<os>.run --where         # 打印安装目录
set -euo pipefail

APP_NAME="__APP_NAME__"
APP_VERSION="__APP_VERSION__"
PAYLOAD_OFFSET=$((10#__PAYLOAD_OFFSET__))   # `10#` 强制十进制：前导零会被 bash 当成八进制

BASE_DIR="${MAODOUCHAT_HOME:-$HOME/.maodouchat}"
INSTALL_DIR="$BASE_DIR/$APP_NAME-$APP_VERSION"
MARKER="$INSTALL_DIR/.extracted"
LOCK_DIR="$INSTALL_DIR.lock"

extract() {
  if [[ -f "$MARKER" ]]; then
    return 0
  fi
  mkdir -p "$BASE_DIR"
  # **并发保护**：双击两次、或脚本里并行调用时，两个进程会同时往同一目录解压 → 文件交错损坏。
  # 用 mkdir 的原子性做锁（POSIX 语义，不依赖 flock）；抢不到锁就等对方写完 MARKER。
  # 用全局变量而不是 local：`trap … EXIT` 在函数返回后执行，local 那时已不在作用域
  if ! mkdir "$LOCK_DIR" 2>/dev/null; then
    for _ in $(seq 1 120); do
      [[ -f "$MARKER" ]] && return 0
      sleep 1
    done
    echo "[run] 另一个进程正在展开且 120s 未完成，请稍后重试（锁目录：${LOCK_DIR}）" >&2
    return 5
  fi
  trap 'rmdir "$LOCK_DIR" 2>/dev/null || true' EXIT
  if [[ -f "$MARKER" ]]; then   # 抢到锁后再确认一次
    rmdir "$LOCK_DIR" 2>/dev/null || true
    return 0
  fi
  echo "[run] 首次运行，展开到 ${INSTALL_DIR}（约 $(du -m "$0" 2>/dev/null | cut -f1)MB 的解压量）" >&2
  mkdir -p "$INSTALL_DIR"
  tail -c +$((PAYLOAD_OFFSET + 1)) "$0" | tar -xzf - -C "$INSTALL_DIR"
  : > "$MARKER"
  rmdir "$LOCK_DIR" 2>/dev/null || true
}

case "${1:-}" in
  --where) echo "$INSTALL_DIR"; exit 0 ;;
  --extract-only) extract; echo "$INSTALL_DIR"; exit 0 ;;
esac

extract
LAUNCHER="$INSTALL_DIR/__LAUNCHER_REL__"
if [[ ! -x "$LAUNCHER" ]]; then
  echo "[run] 展开后找不到启动器：$LAUNCHER" >&2
  exit 4
fi
exec "$LAUNCHER" "$@"
