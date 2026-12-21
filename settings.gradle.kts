pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // SchildiChat's Matrix Rust SDK fork. Scoped so this repository is never
        // consulted for anything except the SDK artifact.
        maven {
            url = uri("https://maven.spiritcroc.de")
            content {
                includeModule("chat.schildi.rustcomponents", "sdk-android")
            }
        }
    }
}

rootProject.name = "Maodouchat"

// 模块清单 = 真实架构，不是目标架构的占位。
//
// 此前这里列了 17 个模块，其中 8 个零主源码（feature:chat/contacts/explore/
// settings、core:database、domain:conversation/groups/calls），只有一份 build.gradle.kts，
// 没有任何模块依赖它们，却让清单看起来像「已经拆成多模块了」。审计把这条列为
// 「声明了却没用的架构」。空壳已删除；要继续走多模块，就从真的搬一个 feature 出去开始，
// 而不是先占位。
//
// core/util、core/serialization 零生产引用，已在 Phase 1 绿区清理中移除。
// :core 合并了原 core/model、core/platform（含 network、realtime、crypto、session、watermark）与 core/testing（ArchUnit A01 门禁）三个纯 JVM 模块（目录复用 core/model，包名保持不变，零行为变化）。
// domain/core 合并了原 domain/messaging、domain/conversation、domain/contacts、domain/groups、domain/calls 五个纯 JVM 模块（包名保持不变，零行为变化）。
// 要判断某个模块是不是真在用，跑 `grep -rn "com.maodouchat.core.<模块>" app/src core domain server/src`。
include(":app")
include(
    ":core",
    ":domain:core",
)
project(":core").projectDir = file("core/model")

// Matrix-first client work lives in its own feature module so the existing
// Maodouchat messaging stack and server remain untouched.
include(":feature:matrix")
