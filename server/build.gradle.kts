import java.util.zip.ZipFile

plugins {
    kotlin("jvm") version "2.5.0"
    kotlin("plugin.serialization") version "2.5.0"
    id("application")
}

application {
    mainClass.set("com.maodouchat.server.ApplicationKt")
}

kotlin {
    jvmToolchain(21)
}

repositories {
    mavenCentral()
}

val ktorVersion = "2.3.7"
val exposedVersion = "0.46.0"

// 9.303：仅用于提取 WebRTC .so 的独立配置（不进运行时 classpath）
val webrtcNative = configurations.create("webrtcNative") { isTransitive = false }

dependencies {
    // Ktor Server
    implementation("io.ktor:ktor-server-core:$ktorVersion")
    implementation("io.ktor:ktor-server-netty:$ktorVersion")
    implementation("io.ktor:ktor-server-content-negotiation:$ktorVersion")
    implementation("io.ktor:ktor-serialization-kotlinx-json:$ktorVersion")
    implementation("io.ktor:ktor-server-websockets:$ktorVersion")
    implementation("io.ktor:ktor-server-auth:$ktorVersion")
    implementation("io.ktor:ktor-server-auth-jwt:$ktorVersion")
    implementation("io.ktor:ktor-server-status-pages:$ktorVersion")
    implementation("io.ktor:ktor-server-compression:$ktorVersion")
    implementation("io.ktor:ktor-server-cors:$ktorVersion")
    implementation("io.ktor:ktor-server-call-logging:$ktorVersion")

    // Ktor Client for AI Gateway
    implementation("io.ktor:ktor-client-core:$ktorVersion")
    implementation("io.ktor:ktor-client-cio:$ktorVersion")
    implementation("io.ktor:ktor-client-content-negotiation:$ktorVersion")

    // Exposed ORM
    implementation("org.jetbrains.exposed:exposed-core:$exposedVersion")
    implementation("org.jetbrains.exposed:exposed-dao:$exposedVersion")
    implementation("org.jetbrains.exposed:exposed-jdbc:$exposedVersion")
    implementation("org.jetbrains.exposed:exposed-java-time:$exposedVersion")

    // H2 Database
    implementation("com.h2database:h2:2.5.252")
    // PostgreSQL driver for Docker/production deployments
    implementation("org.postgresql:postgresql:42.7.15")

    // 8.31 运维修复 CRITICAL：数据库连接池（Exposed 0.46 的 Database.connect(url, driver)
    // 不再自动建池，每次事务裸连 DB；HikariCP 提供复用、超时与泄漏检测）
    implementation("com.zaxxer:HikariCP:7.1.0")

    // JWT
    implementation("com.auth0:java-jwt:4.6.2")

    // Verify device-approval signatures made by Signal identity keys.
    implementation("org.signal:libsignal-client:0.41.0")

    // 9.303：WebRTC 原生库仅用于构建期提取 .so（GET /api/webrtc/lib/{abi} 自服下载）。
    // 此前 .so 靠 scripts/webrtc-sync-native.sh 手工同步到 resources 且被 gitignore/dockerignore
    // 双重排除 → 生产镜像永远缺库 → 通话首次拉库 503，语音/视频通话全挂。
    // 现改为构建期从 Maven 依赖自动提取，Docker 构建自足。
    "webrtcNative"("io.getstream:stream-webrtc-android:1.3.10")

    // BCrypt
    implementation("at.favre.lib:bcrypt:0.10.2")

    // Linear-time regular expressions for user-configurable moderation rules.
    implementation("com.google.re2j:re2j:1.9")

    // JavaMail
    implementation("com.sun.mail:jakarta.mail:2.0.2")

    // Logging
    implementation("ch.qos.logback:logback-classic:1.6.8")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")

    // B08：跨节点实时 fanout（Redis pub/sub）。单机部署不配置 REDIS_URL 时不建立连接。
    // 6.x 与 Ktor 2.3.7 的 Netty 4.1 对齐；7.x 会把 Netty 拉到 4.2，风险更大。
    implementation("io.lettuce:lettuce-core:6.9.0.RELEASE")

    // Serialization
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    // Test
    testImplementation("io.ktor:ktor-server-test-host:$ktorVersion")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5:2.5.0")
    testImplementation("org.junit.jupiter:junit-jupiter-api:6.1.3")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:6.1.3")
    testImplementation("io.ktor:ktor-client-core:$ktorVersion")
}

// 9.303：构建期从 stream-webrtc-android AAR 提取 arm64-v8a/x86_64 的 libjingle_peerconnection_so.so
// 到生成的资源目录（服务端 WebRtcBinaryService 从 classpath /webrtc/... 惰性解压提供下载）。
// 输出到 build/generated/resources，不污染 src/main/resources 源码树。
val extractWebRtcNativeLib = tasks.register("extractWebRtcNativeLib") {
    val destDir = layout.buildDirectory.dir("generated/resources/webrtc")
    val abis = listOf("arm64-v8a", "x86_64")
    outputs.files(abis.map { destDir.get().file("$it/libjingle_peerconnection_so.so") })
    doLast {
        val aar = webrtcNative.singleFile
        ZipFile(aar).use { zip ->
            for (abi in abis) {
                val dest = destDir.get().file("$abi/libjingle_peerconnection_so.so").asFile
                if (dest.isFile) continue
                dest.parentFile.mkdirs()
                val entry = zip.getEntry("jni/$abi/libjingle_peerconnection_so.so")
                    ?: error("webrtc aar missing jni/$abi/libjingle_peerconnection_so.so")
                zip.getInputStream(entry).use { input -> dest.outputStream().use { input.copyTo(it) } }
                logger.lifecycle("extracted WebRTC native lib ($abi) to $dest")
            }
        }
    }
}

sourceSets["main"].resources.srcDir(layout.buildDirectory.dir("generated/resources"))
tasks.named("processResources") { dependsOn(extractWebRtcNativeLib) }

tasks.withType<Test> {
    useJUnitPlatform()
    // MessagingInvariantTraceabilityTest（M3 追溯门禁）在运行期读这份文档做解析。
    // 不声明成输入的话，只改文档时 Gradle 会认为 test 是 UP-TO-DATE 而不重跑门禁——
    // 实测踩过：改坏了文档里的测试引用，`gradlew test` 1 秒「BUILD SUCCESSFUL」什么都没跑。
    inputs.file(project.file("../docs/messaging-v2-architecture.md"))
        .withPropertyName("messagingV2InvariantDoc")
        .optional()
    // Ktor 2.3.7 + H2 in-memory + Exposed TransactionManager 在多个 testApplication
    // 同进程下互相串台；强制每个测试方法跑在独立 JVM 进程 → 消除 flake。
    forkEvery = 1
    maxParallelForks = 1
    // 测试不需要后台维护循环：MaintenanceRunner 两个循环启动即跑（`delay()` 之前没有
    // 挂起点），而同一 JVM 内各测试方法共用 Exposed 的进程级默认库，「取消」与「下一个
    // 方法 connect 新库」存在时间窗——遗留清理 SQL 会打到新库上报 `Table ... not found`
    // （CI 偶发 1632/1633）。这里统一关闭；生产默认开启，行为不变。
    systemProperty("MAINTENANCE_RUNNER_ENABLED", "false")
    // 9.218：测试环境隔离——开发者 shell 中导出的服务器 env（如 E2E 起服务时 export 的
    // JWT_SECRET/MASTER_ADMINS/DATABASE_URL）会泄漏进测试 JVM：ServerConfig.env() 优先取真实
    // 环境变量，压过测试的 System.setProperty 覆盖，导致 secret 切换/角色断言等用例失败。
    // 这里统一剥离已知干扰键（2026-08-20 实测复现并验证修复）。
    listOf(
        "JWT_SECRET", "MASTER_ADMINS", "MODERATOR_EMAILS", "DATABASE_URL", "DATABASE_DRIVER",
        "REDIS_URL", "REDIS_CHANNEL",
        "APP_ENV", "BASE_URL", "SEED_DEMO_USERS", "HOST", "PORT", "SMTP_HOST",
        "ADMIN_E2E_BASE_URL", "SERVER_NAME", "PUBLIC_SITE", "ALLOW_REGISTRATION",
        // STORAGE_DIR 同样会被 ServerConfig.env() 优先读到，压过测试的 System.setProperty
        // 覆盖——贴纸路由的软链/普通路径用例需要精确控制存储根。
        "STORAGE_DIR",
        // 同上：真实环境变量优先于系统属性，不能让外部导出的开关意外把维护循环放回测试里。
        "MAINTENANCE_RUNNER_ENABLED",
    ).forEach { environment.remove(it) }
}

// ---------------------------------------------------------------------------
// 测试分桶：纯逻辑类共用一个 JVM，连库/起 testApplication 的类保持每类一个 JVM。
//
// `forkEvery = 1` 的初衷是「Ktor 2.3.7 + H2 + Exposed 在多个 testApplication 同进程下
// 互相串台」，但这条约束只对**真的连库/起应用**的类成立。*FuzzTest / *PolicyTest /
// *ParseTest 这类纯函数测试既不开事务也不起 Ktor，各起一个 JVM 只是白付 190 次 JVM 启动
// （实测每次 ~0.6-1.2s，占 CI 32 分钟里的 2-4 分钟）。
//
// 分桶规则（文本口径，和 TestPartitionPolicyTest 完全一致，两边任何一处改动都会红）：
//   1) 类名以 PURE_TEST_SUFFIXES 之一结尾；
//   2) 类体里不出现 DB / 应用宿主 / 进程级可变状态的标记。
// 只要有一条不满足就留在隔离桶——拿不准就隔离，绝不为了省时间放宽隔离。
// ---------------------------------------------------------------------------
val pureTestSuffixes = listOf(
    "FuzzTest", "PolicyTest", "ParseTest", "CodecTest", "NormalizationTest", "ValidatorsTest", "ValidatorTest"
)

/** 出现在类体里就说明这个类需要独立 JVM（连库 / 起 Ktor / 改进程级状态）。 */
val isolationMarkers = listOf(
    "testApplication",
    "initDatabase",
    "Database.connect",
    "serverTransaction",
    "newSuspendedTransaction",
    "org.jetbrains.exposed",
    "TransactionManager",
    "MaintenanceRunner",
    "runDatabaseMigrations",
    "System.setProperty",
    "System.clearProperty",
)

val pureTestClassNames: List<String> = run {
    val testRoot = file("src/test/kotlin")
    if (!testRoot.isDirectory) return@run emptyList()
    val classNameChunk = Regex("""^(?=(?:internal |private |open |abstract )*class\s+\w+)""", RegexOption.MULTILINE)
    val declaration = Regex("""^(?:internal |private |open |abstract )*class\s+(\w+)""", RegexOption.MULTILINE)
    val packageName = Regex("""^package\s+([\w.]+)""", RegexOption.MULTILINE)
    val names = sortedSetOf<String>()
    testRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
        val text = file.readText()
        if ("@Test" !in text) return@forEach
        val pkg = packageName.find(text)?.groupValues?.get(1) ?: return@forEach
        text.split(classNameChunk).forEach { chunk ->
            val name = declaration.find(chunk)?.groupValues?.get(1) ?: return@forEach
            if (pureTestSuffixes.none { name.endsWith(it) }) return@forEach
            if ("@Test" !in chunk) return@forEach
            if (isolationMarkers.any { it in chunk }) return@forEach
            names += "$pkg.$name"
        }
    }
    names.toList()
}

/**
 * 纯逻辑测试：不连库、不起 testApplication、不改进程级状态 → 可以共用一个 JVM。
 *
 * `forkEvery = 0` 只在这一个任务上成立，且这个任务的类集由上面的规则从源码算出来。
 * **不要**把这个设置挪到 `test` 上——那会让连库的类回到同进程，把 401/空列表的随机红
 * 重新引回来。
 */
tasks.register<Test>("testSharedJvm") {
    description = "Runs pure-logic server tests in a single shared JVM."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform { excludeTags("postgres", "redis") }
    filter {
        isFailOnNoMatchingTests = true
        pureTestClassNames.forEach { includeTestsMatching(it) }
    }
    forkEvery = 0
    maxParallelForks = 1
}

tasks.named<Test>("test") {
    useJUnitPlatform { excludeTags("postgres", "redis") }
    // 纯逻辑类交给 testSharedJvm（同一 JVM 顺序跑）；这里排除的就是那边包含的，
    // 两边共用 pureTestClassNames，不会出现「两边都跑」或「两边都没跑」。
    filter {
        pureTestClassNames.forEach { excludeTestsMatching(it) }
    }
    dependsOn(tasks.named("testSharedJvm"))
}

tasks.register<Test>("postgresIntegrationTest") {
    description = "Runs isolated integration tests against POSTGRES_TEST_DATABASE_URL."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform { includeTags("postgres") }
    maxParallelForks = 1
    forkEvery = 0
    shouldRunAfter(tasks.named("test"))
}

tasks.register<Test>("redisIntegrationTest") {
    description = "Runs realtime fanout integration tests against REDIS_TEST_URL (or a local Docker Redis)."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform { includeTags("redis") }
    maxParallelForks = 1
    forkEvery = 0
    shouldRunAfter(tasks.named("test"))
}
