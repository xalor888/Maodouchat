#!/bin/bash
# 隔离验证服务端：独立端口 18087 + H2 内存库，绝不触碰共享 localhost:8080。
set -euo pipefail

export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
REPO_ROOT="$(cd "$(dirname "$0")/../../.." && pwd)"
EVIDENCE_DIR="$(cd "$(dirname "$0")" && pwd)"

cd "$REPO_ROOT"
export PORT="${PORT:-18087}"
export HOST=127.0.0.1
export DATABASE_URL="${DATABASE_URL:-jdbc:h2:mem:group_admin_verify;DB_CLOSE_DELAY=-1}"
export DEV_LOG_CODES=true
export JWT_SECRET="${JWT_SECRET:-local-group-admin-verify-secret-0123456789}"
export STORAGE_DIR="${STORAGE_DIR:-/tmp/md/group-admin-verify/uploads}"
export APP_ENV=development
export SEED_DEMO_USERS=true
export AUTH_RATE_LIMIT_PER_MINUTE=1000

mkdir -p "$STORAGE_DIR"
exec ./gradlew -p server run --offline -q 2>&1 | tee "$EVIDENCE_DIR/isolated-server.log"
