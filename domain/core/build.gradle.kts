// 合并模块：由原 :domain:messaging / :domain:conversation / :domain:contacts / :domain:groups / :domain:calls 五个纯 JVM 模块收敛而来。
// 各包名（com.maodouchat.domain.messaging / .conversation / .contacts / .groups / .calls）保持不变，零行为变化。
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:platform"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.json:json:20261213")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5:2.5.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.junit.jupiter:junit-jupiter-api:6.1.3")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:6.1.3")
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine:6.1.3")
}

tasks.test {
    useJUnitPlatform()
    // 继承原 :domain:messaging 的约定：随机 oracle 以 +08:00 墙钟建模（周报周一窗口、导出时间行、日期分桶），
    // 而 CI 的 JVM 默认时区是 UTC：不钉住就会本地绿、CI 红。必须在 worker JVM 启动时
    // 就生效，生产侧 formatAiTaskDue/ChatDateDisplay 的 SimpleDateFormat 按 locale
    // 缓存在 ThreadLocal 里，测试内临时 setDefault 不会让已建好的 formatter 重建。
    systemProperty("user.timezone", "Asia/Shanghai")
}
