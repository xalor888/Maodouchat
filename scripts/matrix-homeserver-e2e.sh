#!/usr/bin/env bash
# Matrix **真 homeserver** E2EE 端到端：起真 Synapse → 反向端口进模拟器 → 跑 live 用例。
#
# 复核意见曾把 Matrix 侧判成「需真实 homeserver，本机没有」。实测本机两条断言都不成立：
#   - `docker` 命令存在，`colima` 可启动（macOS Virtualization.Framework，aarch64）；
#   - Synapse 镜像 `matrixdotorg/synapse` 可跑，开注册后 `/_matrix/client/v3/register` 正常发 token。
#
# 关键一步是 `adb reverse`：live 用例里 homeserver 写死 `http://127.0.0.1:18008`，
# 而模拟器里的 127.0.0.1 是模拟器自己——必须把该端口反向映射到宿主机。
#
# 用法：bash scripts/matrix-homeserver-e2e.sh
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"; cd "$ROOT"

PORT="${MATRIX_HS_PORT:-18008}"
IMG="matrixdotorg/synapse:latest"
NAME="synapse-e2e"
FAIL=0
ok()  { printf '  ok   %s\n' "$1"; }
bad() { printf '  FAIL %s\n' "$1"; FAIL=$((FAIL+1)); }

command -v docker >/dev/null || { echo "[matrix-e2e] 没有 docker"; exit 2; }
if ! docker info >/dev/null 2>&1; then
  echo "[matrix-e2e] docker daemon 未就绪，尝试 colima start ..."
  colima start --cpu 2 --memory 4 --disk 20 >/dev/null 2>&1 || true
fi
docker info >/dev/null 2>&1 && ok "docker daemon 就绪" || { bad "docker daemon 起不来（环境不具备）"; exit 3; }

if ! docker image inspect "$IMG" >/dev/null 2>&1; then
  echo "[matrix-e2e] 拉取 $IMG ..."; docker pull "$IMG" >/dev/null 2>&1 || { bad "镜像拉取失败"; exit 2; }
fi
ok "镜像就绪：$IMG"

VOL="maodou-synapse-data"
if ! docker ps --format '{{.Names}}' | grep -qx "$NAME"; then
  docker rm -f "$NAME" >/dev/null 2>&1 || true
  # 关键：**配置必须用镜像自带的 `generate` 子命令产出**。
  # 早先我在这只里用 `python3 -m synapse.app.homeserver --generate-config`，该镜像的入口不这么走，
  # 结果 homeserver.yaml 根本没生成，容器起来后直接退出（日志：Config file does not exist）。
  # 配置与数据放在**具名卷**里，generate 容器与运行容器共享同一份。
  docker volume create "$VOL" >/dev/null 2>&1 || true
  docker run --rm -v "$VOL":/data -e SYNAPSE_SERVER_NAME=localhost -e SYNAPSE_REPORT_STATS=no "$IMG" generate >/dev/null 2>&1 \
    || { bad "Synapse 配置生成失败"; exit 2; }
  docker run -d --name "$NAME" -v "$VOL":/data -p "$PORT":8008 "$IMG" >/dev/null 2>&1 || { bad "容器启动失败"; exit 2; }
  # 打开注册：生成器默认 enable_registration: false，且文件末尾无换行，追加前必须先补 \n
  docker exec "$NAME" sh -c 'sed -i "s/^enable_registration:.*/enable_registration: true/" /data/homeserver.yaml; printf "\nenable_registration: true\nenable_registration_without_verification: true\n" >> /data/homeserver.yaml' >/dev/null 2>&1
  docker restart "$NAME" >/dev/null 2>&1
fi
for _ in $(seq 1 45); do
  code=$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$PORT/_matrix/client/versions" || true)
  [[ "$code" == "200" ]] && break; sleep 2
done
[[ "$code" == "200" ]] && ok "Synapse 在 127.0.0.1:$PORT 就绪" || { bad "Synapse 未就绪"; exit 2; }

# 用户名必须**每次唯一**：容器数据存在具名卷里，固定名字第二次跑就会 `M_USER_IN_USE`，
# 于是"注册开放"这条检查会假失败（本轮真实踩到）。
PROBE="e2e_probe_$(date +%s)_$$"
REG=$(curl -s -X POST -H 'Content-Type: application/json' \
  -d "{\"username\":\"$PROBE\",\"password\":\"e2e_probe_pass\",\"auth\":{\"type\":\"m.login.dummy\"}}" \
  "http://127.0.0.1:$PORT/_matrix/client/v3/register" || true)
if grep -q access_token <<<"$REG"; then ok "注册开放（拿到 access_token）"; else bad "注册被拒绝：${REG:0:120}"; fi

# `adb wait-for-device` 在没有设备时会**永久阻塞**，必须加超时（否则脚本看起来"还在跑"实际挂死）
timeout 15 adb wait-for-device >/dev/null 2>&1 || { bad "SKIP 没有可用模拟器（环境不具备）"; exit 3; }
for _ in $(seq 1 40); do b=$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r'); [[ "$b" == "1" ]] && break; sleep 5; done
[[ "$b" == "1" ]] && ok "模拟器就绪" || { bad "SKIP 模拟器未启动（环境不具备）"; exit 3; }

adb reverse "tcp:$PORT" "tcp:$PORT" >/dev/null 2>&1 && ok "adb reverse $PORT 已建立" || bad "adb reverse 失败"

echo "[matrix-e2e] 跑 :feature:matrix:connectedDebugAndroidTest ..."
if ./gradlew :feature:matrix:connectedDebugAndroidTest --console=plain > build/matrix-e2e-gradle.log 2>&1; then
  ok "gradle 任务通过"
else
  bad "gradle 任务失败（见 build/matrix-e2e-gradle.log）"
fi

python3 - <<'PYRES'
import glob, xml.etree.ElementTree as ET
ps = glob.glob('feature/matrix/build/outputs/androidTest-results/connected/**/*.xml', recursive=True)
t = f = s = 0
for p in ps:
    r = ET.parse(p).getroot()
    t += int(r.get('tests', 0)); f += int(r.get('failures', 0)); s += int(r.get('skipped', 0))
print(f'  info 用例 {t} / 失败 {f} / 跳过 {s}')
PYRES

echo
[[ "$FAIL" -eq 0 ]] && echo "[matrix-e2e] PASS" || echo "[matrix-e2e] FAIL ($FAIL)"
[[ "$FAIL" -eq 0 ]]
