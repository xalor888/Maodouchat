#!/usr/bin/env bash
set -Eeuo pipefail

# release-prev-tag.sh — 选出「上一个正式版 tag」，给 release.yml 生成变更日志用。
#
# 为什么不能按 tag 顺序取第 2 个：
#   `git tag --sort=-version:refname` 是按**版本串**降序，而预发布后缀让版本串变大
#   （1.4.0-rc1 > 1.4.0），所以**预发布排在正式版前面**。仓库里同时存在
#   vX.Y.Z 和 vX.Y.Z-rcN 时，第 2 行常常就是**正在发布的那个 tag 自己**，
#   `git log vX.Y.Z..HEAD` 为空 —— GitHub Release 的「### 本次变更」是空的
#   （实测：v1.4.0 的 Release 正文只有 399 字节）。
#
# 规则：候选 tag 必须同时满足
#   1. 以 v 开头；
#   2. 不是预发布（-rc / -beta / -alpha / -pre / -dev / -snapshot / -nightly / -canary / -next）；
#   3. 版本号**严格小于**当前版本（当前版本自己也必须被排除）。
# 取满足条件里版本号最大的那个；一个都没有则不输出（调用方回退到最近 30 条提交）。
#
# 用法：scripts/release-prev-tag.sh <当前 tag 或版本号>
#   例：scripts/release-prev-tag.sh v1.5.0   →  v1.4.0
# 退出码：0 = 正常（没有上一版时无输出）；2 = 用法错误。
#
# 只用 bash + sort -V，不引入任何新依赖。

export LC_ALL=C

usage() {
  echo "用法: $0 <当前 tag 或版本号>" >&2
  exit 2
}

CURRENT_RAW="${1:-}"
[ -n "$CURRENT_RAW" ] || usage
CURRENT_VERSION="${CURRENT_RAW#v}"

# 预发布后缀关键词（大小写不敏感）。命中即视为预发布，排除出候选。
PRERELEASE_RE='-(rc|beta|alpha|pre|preview|dev|snapshot|nightly|canary|next)[0-9a-z.-]*$'

is_prerelease() {
  printf '%s\n' "$1" | grep -Ei -- "$PRERELEASE_RE" > /dev/null 2>&1
}

# version_lt A B —— A 在 sort -V 序下是否**严格小于** B。
version_lt() {
  [ "$1" != "$2" ] || return 1
  first="$(printf '%s\n%s\n' "$1" "$2" | sort -V | sed -n '1p')"
  [ "$first" = "$1" ]
}

candidates="$(
  git tag --list 'v*' |
  while IFS= read -r tag; do
    [ -n "$tag" ] || continue
    version="${tag#v}"
    if is_prerelease "$version"; then
      continue
    fi
    if ! version_lt "$version" "$CURRENT_VERSION"; then
      continue
    fi
    printf '%s\n' "$version"
  done
)"

# 一个候选都没有 = 没有上一版正式 release：调用方回退到最近 30 条提交。
[ -n "$candidates" ] || exit 0

# 升序排序后取最后一个 = 版本号最大的那个候选。
printf 'v%s\n' "$(printf '%s\n' "$candidates" | sort -V | tail -n1)"
