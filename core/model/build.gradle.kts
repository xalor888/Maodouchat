// 合并模块：`:core`（目录复用 `core/model`）由原 `:core:model` 与 `:core:platform`
// （network / realtime / crypto / session / watermark）收敛而来。
// 各包名（com.maodouchat.core.{model,network,realtime,crypto,session,watermark}）保持不变，零行为变化。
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
    testImplementation("org.jetbrains.kotlin:kotlin-test:2.5.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.json:json:20261213")
    testImplementation("org.signal:libsignal-client:0.41.0")
}
