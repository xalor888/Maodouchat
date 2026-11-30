#!/usr/bin/env bash
set -Eeuo pipefail

# test-release-prev-tag.sh — release-prev-tag.sh 的回归测试。
#
# 两部分：
#   1) 选择器用例：给几组 tag 组合，对比**老写法**（sort -version:refname 取第 2 个）
#      与**新写法**的结果。
#   2) 端到端用例：把 release.yml 里「Generate release notes」这一步的 run 脚本
#      原样抽出来，在一个临时 git 仓库里真跑一遍，检查 RELEASE_NOTES.md 的
#      「### 本次变更」段**非空**且内容正确（老实现在这个场景下是空的）。
#
# 用法：scripts/test-release-prev-tag.sh
# 退出码：0 = 全部通过；1 = 有用例失败。

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SELECTOR="$REPO_ROOT/scripts/release-prev-tag.sh"
WORKFLOW="$REPO_ROOT/.github/workflows/release.yml"

PASS=0
FAIL=0
CASE_NO=0

TMP_ROOT="$(mktemp -d)"
cleanup() { rm -rf "$TMP_ROOT"; }
trap cleanup EXIT

# 老写法：release.yml 里原来的 `git tag --sort=-version:refname | grep '^v' | sed -n '2p'`
legacy_pick() {
  git -C "$1" tag --sort=-version:refname | grep '^v' | sed -n '2p' || true
}

# 新写法：scripts/release-prev-tag.sh
new_pick() {
  ( cd "$1" && bash "$SELECTOR" "$2" )
}

make_repo() {
  local dir="$1"
  shift
  mkdir -p "$dir"
  git -C "$dir" init -q
  git -C "$dir" -c user.name=test -c user.email=test@example.com \
    commit -q --allow-empty -m "init commit"
  local tag
  for tag in "$@"; do
    git -C "$dir" tag "$tag"
  done
}

commit_as() {
  # commit_as <dir> <message> [tag...]
  local dir="$1" msg="$2"
  shift 2
  git -C "$dir" -c user.name=test -c user.email=test@example.com \
    commit -q --allow-empty -m "$msg"
  local tag
  for tag in "$@"; do
    git -C "$dir" tag "$tag"
  done
}

run_case() {
  # run_case <描述> <当前 tag> <期望选中的 tag> [tag...]
  local desc="$1" current="$2" expected="$3"
  shift 3
  CASE_NO=$((CASE_NO + 1))
  local dir="$TMP_ROOT/case$CASE_NO"
  make_repo "$dir" "$@"
  local legacy actual result
  legacy="$(legacy_pick "$dir")"
  actual="$(new_pick "$dir" "$current")"
  result="PASS"
  if [ "$actual" != "$expected" ]; then
    result="FAIL"
    FAIL=$((FAIL + 1))
  else
    PASS=$((PASS + 1))
  fi
  printf '%-3s %-38s %-10s %-14s %-14s %-14s %s\n' \
    "$CASE_NO" "$desc" "$current" \
    "${legacy:-(empty)}" "${actual:-(empty)}" "${expected:-(empty)}" "$result"
}

echo "== 1) 选择器用例（OLD = 老写法，NEW = 新写法）=="
printf '%-3s %-38s %-10s %-14s %-14s %-14s %s\n' \
  "NO" "CASE" "CURRENT" "OLD" "NEW" "EXPECTED" "RESULT"

# 上一个正式版 + 上一个版本的 rc 并存 → 必须选正式版 v1.4.0，不能选 v1.4.0-rc1
run_case "prev release + rc of prev release" v1.5.0 v1.4.0 \
  v1.5.0 v1.4.0 v1.4.0-rc1 v1.3.0
# 当前版本的 rc 也存在 → 必须跳过 v1.5.0-rc1，选 v1.4.0
run_case "rc of current release exists" v1.5.0 v1.4.0 \
  v1.5.0 v1.5.0-rc1 v1.4.0 v1.3.0
# 只有一个 tag → 没有上一版 → 空（调用方回退到最近 30 条提交）
run_case "only one tag (fallback to -30)" v1.0.0 "" \
  v1.0.0
# 老实现的翻车现场：发 v1.4.0 时仓库里有 v1.4.0-rc1 → 老写法选到自己 → 变更日志为空
run_case "the historical bug: v1.4.0 release" v1.4.0 v1.3.0 \
  v1.4.0 v1.4.0-rc1 v1.3.0
# 当前 tag 自己带预发布后缀（发 rc 时）→ 选最近一个正式版
run_case "current tag is a prerelease" v1.6.0-rc1 v1.5.0 \
  v1.5.0 v1.4.0
# beta / alpha 预发布同样要排除
run_case "beta/alpha prereleases excluded" v1.5.0 v1.4.0 \
  v1.5.0 v1.4.0 v1.4.0-beta2 v1.4.0-alpha1 v1.3.0

echo
echo "== 2) 端到端用例：真跑 release.yml 的「Generate release notes」步骤 =="

extract_step_script() {
  # extract_step_script <输出文件> <当前 tag> <当前版本号>
  python3 - "$WORKFLOW" "$1" "$2" "$3" <<'PY'
import sys, yaml

workflow_path, out_path, tag, version = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
doc = yaml.safe_load(open(workflow_path, encoding="utf-8"))
step = None
for candidate in doc["jobs"]["release"]["steps"]:
    if candidate.get("name") == "Generate release notes":
        step = candidate
        break
if step is None:
    sys.exit("release.yml 里找不到 'Generate release notes' 步骤")
run = step["run"]
run = run.replace("${{ steps.version.outputs.tag }}", tag)
run = run.replace("${{ steps.version.outputs.version }}", version)
run = run.replace("${{ github.sha }}", "0" * 40)
open(out_path, "w", encoding="utf-8").write(run)
PY
}

changes_section() {
  # 打印 RELEASE_NOTES.md 里「### 本次变更」之后的全部内容
  awk '/^### 本次变更$/ { found = 1; next } found' "$1"
}

e2e_result="PASS"

e2e_historical_bug() {
  local dir="$TMP_ROOT/e2e-bug"
  mkdir -p "$dir/scripts"
  cp "$SELECTOR" "$dir/scripts/release-prev-tag.sh"
  git -C "$dir" init -q
  commit_as "$dir" "chore: 早期提交" v1.3.0
  commit_as "$dir" "feat: 某某功能" v1.4.0-rc1
  commit_as "$dir" "fix: 某某 bug" v1.4.0
  extract_step_script "$dir/step.sh" v1.4.0 1.4.0
  ( cd "$dir" && \
    CURRENT_TAG=v1.4.0 \
    GITHUB_SHA="$(printf '0%.0s' {1..40})" \
    bash step.sh )
  local changes
  changes="$(changes_section "$dir/RELEASE_NOTES.md")"
  local ok="yes"
  if [ -z "${changes//[[:space:]]/}" ]; then
    ok="no"
  fi
  if ! printf '%s' "$changes" | grep -q "feat: 某某功能"; then
    ok="no"
  fi
  if ! printf '%s' "$changes" | grep -q "fix: 某某 bug"; then
    ok="no"
  fi
  if printf '%s' "$changes" | grep -q "chore: 早期提交"; then
    ok="no"
  fi
  if [ "$ok" != "yes" ]; then
    e2e_result="FAIL"
    FAIL=$((FAIL + 1))
  else
    PASS=$((PASS + 1))
  fi
  echo "E2E-1 发 v1.4.0（仓库里同时有 v1.4.0-rc1）: 变更段非空=$([ "$ok" = yes ] && echo yes || echo no) -> $e2e_result"
  printf '%s\n' "$changes" | sed 's/^/      | /'
}

e2e_fallback() {
  local dir="$TMP_ROOT/e2e-fallback"
  mkdir -p "$dir/scripts"
  cp "$SELECTOR" "$dir/scripts/release-prev-tag.sh"
  git -C "$dir" init -q
  commit_as "$dir" "feat: 第一个版本" v1.0.0
  extract_step_script "$dir/step.sh" v1.0.0 1.0.0
  ( cd "$dir" && \
    CURRENT_TAG=v1.0.0 \
    GITHUB_SHA="$(printf '0%.0s' {1..40})" \
    bash step.sh )
  local changes
  changes="$(changes_section "$dir/RELEASE_NOTES.md")"
  local ok="yes"
  if [ -z "${changes//[[:space:]]/}" ]; then
    ok="no"
  fi
  if ! printf '%s' "$changes" | grep -q "feat: 第一个版本"; then
    ok="no"
  fi
  if [ "$ok" != "yes" ]; then
    e2e_result="FAIL"
    FAIL=$((FAIL + 1))
  else
    PASS=$((PASS + 1))
  fi
  echo "E2E-2 只有 v1.0.0（无上一版 -> 回退 -30）: 变更段非空=$([ "$ok" = yes ] && echo yes || echo no) -> $e2e_result"
  printf '%s\n' "$changes" | sed 's/^/      | /'
}

e2e_historical_bug
e2e_fallback

echo
echo "PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ]
