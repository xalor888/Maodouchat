#!/usr/bin/env bash
# lite 档**真部署**冒烟：用仓库自带的 docker-compose.lite.yml 起单容器，断言档位承诺。
#
# 复核意见曾把自托管判成「仍为 Caddy+PostgreSQL+server 三容器，无单二进制、SQLite 或 lite profile」。
# lite 档（`SERVER_PROFILE=lite` + 嵌入式 H2 文件库，**单容器**）其实早已落地，
# 但此前只有"手工起过"的记录，没有可复跑的脚本。本脚本把它变成一条命令。
#
# 前置：docker 可用（macOS 上 `colima start` 即可）、且 **运行包已构建**：
#   ./gradlew :server:installDist   → server/build/install/maodouchat-server
# 注意：部署目录必须放在 colima **共享**的路径下（`$HOME` 内），`/tmp` 不被挂载，
#       否则容器里看不到 `./maodouchat-server`，表现为 `/app/bin/maodouchat-server: No such file`。
#
# 用法：bash scripts/lite-compose-e2e.sh
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"; cd "$ROOT"

PORT="${LITE_E2E_PORT:-18090}"
WORK="$HOME/.maodou-lite-e2e"
FAIL=0
ok()  { printf '  ok   %s\n' "$1"; }
bad() { printf '  FAIL %s\n' "$1"; FAIL=$((FAIL+1)); }

docker info >/dev/null 2>&1 || { echo "[lite-e2e] docker 未就绪（先 colima start）"; exit 2; }
ok "docker 就绪"

INSTALL="$ROOT/server/build/install/maodouchat-server"
[[ -x "$INSTALL/bin/maodouchat-server" ]] || { echo "[lite-e2e] 缺少运行包，先 ./gradlew :server:installDist"; exit 2; }
ok "运行包存在"
# **陈旧运行包警告**：脚本不负责重建，直接复用 server/build/install 下的产物。
# 若它早于 HEAD 提交、或被未提交改动超越，这里的 PASS 证明的是"某个旧构建能跑"，不是当前 HEAD。
# 判据见 scripts/lib-artifact-freshness.sh（不能简单比 mtime：touch 只改时间不改内容会造成误报）。
# shellcheck source=scripts/lib-artifact-freshness.sh
source "$ROOT/scripts/lib-artifact-freshness.sh"
# 比较**最新的 jar**而不是 launcher 脚本：installDist 命中 up-to-date 时不会重写 `bin/maodouchat-server`，
# 拿它的 mtime 判新鲜度会稳定误报（本会话实测：刚 installDist 完仍报"早于 HEAD 提交"）。
NEWEST_JAR="$(ls -t "$INSTALL"/lib/*.jar 2>/dev/null | head -1)"
if reason=$(artifact_is_stale "${NEWEST_JAR:-$INSTALL/bin/maodouchat-server}" "$ROOT/server/src/main" "$ROOT/server/build.gradle.kts"); then
  printf '  WARN  运行包陈旧（%s）——本次结论不代表当前代码\n' "$reason"
  printf '  WARN  要验证 HEAD 请先 ( cd server && ../gradlew installDist ) 再跑本脚本\n'
fi

rm -rf "$WORK"; mkdir -p "$WORK"
cp deploy/docker-compose.lite.yml "$WORK/"
cp -R "$INSTALL" "$WORK/maodouchat-server"
cat > "$WORK/.env" <<ENV
BASE_URL=https://localhost
JWT_SECRET=lite-e2e-secret-0123456789abcdef0123456789
PORT=$PORT
ALLOW_REGISTRATION=true
ENV
ok "部署目录就绪：$WORK"

cd "$WORK"
docker compose -f docker-compose.lite.yml up -d >/dev/null 2>&1 || { bad "compose up 失败"; exit 2; }
cleanup() { docker compose -f docker-compose.lite.yml down -v >/dev/null 2>&1 || true; }
trap cleanup EXIT

CODE=""
for _ in $(seq 1 40); do
  CODE=$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$PORT/health/ready" || true)
  [[ "$CODE" == "200" ]] && break; sleep 3
done
[[ "$CODE" == "200" ]] && ok "/health/ready 200（单容器起来了）" || bad "/health/ready 未就绪（${CODE}）"

for path in /admin/stats /admin /api/bot/health; do
  c=$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$PORT$path" || true)
  [[ "$c" == "404" ]] && ok "$path → 404（lite 档按承诺关闭该路由面）" || bad "$path 期望 404，实际 $c"
done
c=$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$PORT/api/health" || true)
[[ "$c" == "200" ]] && ok "/api/health 200（核心面仍开放）" || bad "/api/health 期望 200，实际 $c"

# 频道评论是**用户功能**，lite 必须保留（此前被 isFullProfile 误裁，导致整块 404）。
c=$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$PORT/api/channels/ch_x/posts/p_x/comments" || true)
[[ "$c" == "401" ]] && ok "频道评论路由在 lite 下已注册（401 需登录）" || bad "频道评论期望 401（路由存在），实际 $c"

if docker compose -f docker-compose.lite.yml exec -T server sh -c 'ls /data/maodouchat.mv.db' >/dev/null 2>&1; then
  ok "嵌入式 H2 文件库已创建（/data/maodouchat.mv.db，无 PostgreSQL/Redis）"
else
  bad "未找到 /data/maodouchat.mv.db"
fi

echo
[[ "$FAIL" -eq 0 ]] && echo "[lite-e2e] PASS" || echo "[lite-e2e] FAIL ($FAIL)"
[[ "$FAIL" -eq 0 ]]
