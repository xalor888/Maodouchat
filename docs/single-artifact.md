# 自包含单产物部署（jpackage app-image）

> 目标：回应复核意见「selfhost 仍为 Caddy+PostgreSQL+server 三容器，无单二进制、SQLite 或 lite profile」。
> 现状：**lite 档（单容器）+ 嵌入式 H2 文件库** 已在 Round 41 落地；本轮补上**自带 JRE 的自包含产物**，
> 目标机**无需安装 JDK**。真正的「单文件二进制」仍需要 GraalVM `native-image`（本机未安装，见文末差距）。

## 产物与构建

```bash
cd server && ../gradlew jpackageImage
# 产物（macOS）：server/build/jpackage/maodouchat-server.app
#   launcher: server/build/jpackage/maodouchat-server.app/Contents/MacOS/maodouchat-server
#   内置 runtime: server/build/jpackage/maodouchat-server.app/Contents/runtime/
# 其它平台：jpackage --type app-image 产出 server/build/jpackage/maodouchat-server/{bin,lib,runtime…}
```

- Gradle 任务：`server/build.gradle.kts` 的 `jpackageImage`（`dependsOn(installDist)`，`--input build/install/maodouchat-server/lib`、`--main-jar maodouchat-server.jar`、`--main-class com.maodouchat.server.ApplicationKt`、`-Xmx512m`、`-Dfile.encoding=UTF-8`）。
- 实测体积：**236 MB**（launcher + 裁剪后的 JRE + 依赖 jar）。

## 一键冒烟（脚本 + 真实输出）

```bash
bash scripts/smoke-app-image.sh
```

实测输出（2026-12-23，HEAD 见 `git log`）：

```text
[app-image] launcher=/Users/xalor/Documents/Maodouchat/server/build/jpackage/maodouchat-server.app/Contents/MacOS/maodouchat-server size=236M port=50250
PASS: /health/ready -> 200 (poll #5)
PASS: lite 档 /admin/stats -> 404
PASS: lite 档 /api/bot/health -> 404
PASS: 嵌入式 H2 文件库已创建 (204K)
[app-image] DONE: 自包含产物可用（自带 JRE，无需目标机安装 JDK）
```

脚本做的事：构建（可 `E2E_REBUILD=1` 强制重建）→ 以 `SERVER_PROFILE=lite` + `LITE_EMBEDDED_H2=true` + 临时目录 H2 文件库启动 → 轮询 `/health/ready`（200）→ 断言 lite 档下 `/admin/stats` 与 `/api/bot/health` 均为 404（路由面确实未注册）→ 断言 `maodou.mv.db` 生成 → 清理进程与临时目录。

## 单进程自托管的完整命令（等价于 lite compose，但不需 Docker）

```bash
SERVER_PROFILE=lite \
LITE_EMBEDDED_H2=true \
DATABASE_URL="jdbc:h2:file:/var/lib/maodouchat/maodou" \
DATABASE_DRIVER=org.h2.Driver \
HOST=0.0.0.0 PORT=8080 \
JWT_SECRET=<至少 32 字符随机串> \
server/build/jpackage/maodouchat-server.app/Contents/MacOS/maodouchat-server
```

- 单实例、单进程、单目录；SQLite 的等价物是 H2 嵌入式文件库（`LITE_EMBEDDED_H2=true` 是**显式 opt-in**，full 档或未 opt-in 时 `jdbc:h2:file:` 仍被拒绝，`jdbc:h2:mem:` 永远拒绝）。
- 实时总线走 `LocalRealtimeBus`（`REDIS_URL` 留空），因此多实例水平扩展不适用——这是 lite 档的设计边界。

## 打成**一个文件**（自解压 `.run`）

```bash
( cd server && ../gradlew jpackageImage )     # 3–5 分钟，产出 server/build/jpackage/maodouchat-server.app
bash scripts/package-single-file.sh           # 产出 dist/maodouchat-server-<ver>-<os>.run（约 114MB）
```

`<os>.run` 是一个**可执行文件**：`bash` 存根 + 内嵌 `tar.gz` 载荷（按字节偏移切分，`tail -c` 取值）。
首次运行展开到 `$HOME/.maodouchat/<name>-<ver>/`（约 224MB），之后直接 exec 启动器：

```bash
./maodouchat-server-<ver>-<os>.run                 # 展开（若未展开）并启动
./maodouchat-server-<ver>-<os>.run --extract-only  # 只展开，打印安装目录
./maodouchat-server-<ver>-<os>.run --where         # 打印安装目录
MAODOUCHAT_HOME=/opt/maodouchat ./….run            # 自定义展开位置
```

冒烟：`bash scripts/smoke-single-file.sh`（打包 → 自解压 → 启动 → `/health/ready` 200 → 校验 `features` 存在，确保验的是**当前构建**而不是旧产物）。该阶段已接进 `verify-all`。

**跨平台说明（如实）**：打包脚本对 macOS（`…/Contents/MacOS/<name>`）与 Linux/Windows
（`<name>/bin/<name>`）两种 app-image 布局都做了分支，并支持用 `APP_IMAGE_SRC=<目录>` 指定任意镜像。
本会话**只在本机 macOS 上真实构建并运行过**；Linux 布局分支是用一棵**假目录树**
（`APP_IMAGE_SRC=/tmp/fake-linux/maodouchat-server`）验证的——打包 → 展开 → 执行，确认启动器路径解析正确。
真机 Linux 的 `jpackageImage` 产物未验证（需要一台 Linux 机器或容器内构建）。

**踩过的两个坑（都留在这里，别再踩）**：
1. 存根里 `$VAR` 紧跟全角括号会被 bash 当成变量名的一部分 → `set -u` 下 `unbound variable`。本仓库有闸门 `scripts/check-shell-var-braces.py`，但它最初只扫 `scripts/*.sh` 顶层、**漏了 `scripts/templates/`**；现已改为递归扫描并跳过纯注释行。
2. 偏移量写成**前导零**的数字时，`$((OFFSET + 1))` 会被当作**八进制**（`000000001544` → 十进制 868），于是 `tail` 从错误位置切包 → `tar: Unrecognized archive format`。存根里用 `$((10#…))` 强制十进制。

## 与「真正单文件二进制」的差距（如实记录）

- jpackage `app-image` 是**目录**（launcher + runtime + lib），不是单文件；需要打包成压缩包或 `.dmg`/`.msi`/`.deb` 分发。
- 真单文件需要 **GraalVM `native-image`**：本机未安装（`which native-image` 为空），且 Micronaut/Ktor + Exposed + HikariCP 的反射/资源需要额外 reachability metadata，属于独立工作项，未在本轮实施。

## 复核方式

1. `cd server && ../gradlew jpackageImage` → 确认产物目录与 launcher；
2. `bash scripts/smoke-app-image.sh` → 四行 PASS；
3. 断网环境下运行该产物（不安装 JDK）→ `/health/ready` 200、`/admin/stats` 404。
