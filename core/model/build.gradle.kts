// 合并模块：`:core`（目录复用 `core/model`）由原 `:core:model`、`:core:platform`
// （network / realtime / crypto / session / watermark）与 `:core:testing`（ArchUnit A01 门禁）收敛而来。
// 各包名（com.maodouchat.core.{model,network,realtime,crypto,session,watermark,testing}）保持不变，零行为变化。
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.json:json:20261213")
    // app 用同版本 libsignal-android AAR（含同一批 org.signal 类），implementation 会重复类。
    compileOnly("org.signal:libsignal-client:0.41.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5:2.5.0")
    testImplementation("org.junit.jupiter:junit-jupiter-api:6.1.3")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:6.1.3")
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine:6.1.3")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.json:json:20261213")
    testImplementation("org.signal:libsignal-client:0.41.0")

    // 架构测试（原 :core:testing 的 ArchitectureTest）需要扫描其它 core/domain 模块的已编译类。
    //
    // 注意：G222b 查实的覆盖面（结构性限制，不是疏忽）：
    // 本模块是纯 JVM（org.jetbrains.kotlin.jvm），只能依赖同平台的模块。
    // 原 core/crypto、core/network、core/realtime、core/session 曾为 Android library，
    // G222c 改为 org.jetbrains.kotlin.jvm 纳入 ArchUnit 扫描范围；
    // 现已与 :core:model、:core:testing 收敛合并为单一纯 JVM 模块 :core（各包名保持不变）。
    testImplementation(project(":domain:core"))
}

tasks.test {
    // 既有测试含 JUnit 4（junit-vintage-engine）与 kotlin-test-junit5，
    // 以及需要 JUnit 5 Platform 的 ArchUnit @ArchTest，统一走 JUnit Platform。
    useJUnitPlatform()

    // 原 ClientHotspotRatchetTest 在运行期扫描 app 源码（热点行数、UI 直连持久层的次数）。
    // 不把这些路径声明成输入的话，Gradle 会认为 test 是 UP-TO-DATE：
    // 实测踩过（合并前在 :core:testing:test）：往热点文件里加了一行、又给 UI 加了一处 `database.`，
    // `gradlew :core:testing:test` 660ms「BUILD SUCCESSFUL」，两个棘轮一个都没跑。
    // 合并入 :core 后继续把这些路径挂在 :core 的 test 任务上，确保改源码会立刻重跑。
    inputs.dir(rootProject.file("app/src/main/java/com/maodouchat/ui"))
        .withPropertyName("uiSourcesForRatchet")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    listOf(
        "app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailRoute.kt",
        "app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailViewModel.kt",
        "domain/core/src/main/kotlin/com/maodouchat/domain/groups/GroupPlayPolicy.kt",
    ).forEach { relative ->
        inputs.file(rootProject.file(relative))
            .withPropertyName("hotspot:" + relative.substringAfterLast('/'))
            .withPathSensitivity(PathSensitivity.RELATIVE)
    }
}
