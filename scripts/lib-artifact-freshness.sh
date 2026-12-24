# 产物新鲜度判定（被 lite-compose-e2e.sh / smoke-app-image.sh source）。
#
# 为什么不能简单比较 "产物 mtime vs 源文件 mtime"：**touch 一个文件只改 mtime 不改内容**，
# 于是刚重建过的产物也会被判"比源码旧"，警告变成噪音（本会话实测：一条只被 touch 过的
# PollCreation.kt 让 lite 脚本每次都 WARN，即使 installDist 刚跑过）。噪音化的警告等于没有警告。
#
# 改用两条更准的判据：
#   1) 产物 mtime < HEAD 提交时间  → 已提交的改动肯定不在产物里，**确定陈旧**；
#   2) `git status` 里**内容有改动**的受管文件 mtime > 产物 mtime → 未提交改动没进产物。
# 只被 touch（内容未变）的文件不会出现在 git status 里，因此不会再误报。
#
# 用法：artifact_is_stale <产物路径> <关注目录...>；返回 0=陈旧，1=新鲜
artifact_is_stale() {
  local artifact="$1"; shift
  [[ -e "$artifact" ]] || return 0

  # 只和**动过这些路径的最近一次提交**比：文档提交不该让服务端产物变"陈旧"（否则每写一行文档都会误报）。
  local head_ts artifact_ts
  head_ts=$(git log -1 --format=%ct -- "$@" 2>/dev/null || echo 0)
  artifact_ts=$(stat -f %m "$artifact" 2>/dev/null || stat -c %Y "$artifact" 2>/dev/null || echo 0)
  if [[ "$head_ts" =~ ^[0-9]+$ && "$artifact_ts" -lt "$head_ts" ]]; then
    echo "产物早于最近一次相关提交（$(date -r "$artifact_ts" '+%m-%d %H:%M' 2>/dev/null || echo "?") < $(date -r "$head_ts" '+%m-%d %H:%M' 2>/dev/null || echo "?")）"
    return 0
  fi

  # 未提交的内容改动：只看 git 报告为 modified 的受管文件
  local dirty_file dirty_ts
  while IFS= read -r dirty_file; do
    [[ -n "$dirty_file" && -f "$dirty_file" ]] || continue
    # git status 输出的是**仓库相对路径**，而调用方传的多是绝对路径 —— 必须先归一化，
    # 否则"未提交改动"这条判据永远不触发（本会话实测：lite/smoke 传的是 $ROOT/... 绝对路径）。
    local dominated=0 dir dir_rel
    for dir in "$@"; do
      dir_rel="${dir#$PWD/}"
      [[ "$dirty_file" == "$dir"* || "$dirty_file" == "$dir_rel"* ]] && dominated=1 && break
    done
    [[ "$dominated" -eq 1 ]] || continue
    dirty_ts=$(stat -f %m "$dirty_file" 2>/dev/null || stat -c %Y "$dirty_file" 2>/dev/null || echo 0)
    if [[ "$dirty_ts" -gt "$artifact_ts" ]]; then
      echo "有未提交改动晚于产物：$dirty_file"
      return 0
    fi
  done < <(git status --porcelain 2>/dev/null | awk '$1 ~ /M/ {print $2}')
  return 1
}
