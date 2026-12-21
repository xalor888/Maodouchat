// 合并模块：由原 :core:network / :core:realtime / :core:crypto / :core:session 四个纯 JVM 模块收敛而来。
// 各包名（com.maodouchat.core.network / .realtime / .crypto / .session）保持不变，零行为变化。
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    // 沿用原 :core:crypto 的 api 可见性，确保下游仍可传递访问 :core:model 类型。
    api(project(":core:model"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    // app 用同版本 libsignal-android AAR（含同一批 org.signal 类），implementation 会重复类。
    compileOnly("org.signal:libsignal-client:0.41.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test:2.5.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.json:json:20261213")
    testImplementation("org.signal:libsignal-client:0.41.0")
}
