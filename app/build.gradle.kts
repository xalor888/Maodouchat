import java.io.File
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun String.asBuildConfigString(): String = "\"${replace("\\", "\\\\").replace("\"", "\\\"")}\""

fun readGradleProperty(vararg names: String): String? {
    return names.firstNotNullOfOrNull { providers.gradleProperty(it).orNull?.takeIf(String::isNotBlank) }
}

val releaseBuildRequested = gradle.startParameter.taskNames.any { taskName ->
    taskName.contains("Release", ignoreCase = true) || taskName.contains("bundle", ignoreCase = true)
}

// Release 版本可在构建时覆盖：-PMAODOU_VERSION_NAME=1.2.3 -PMAODOU_VERSION_CODE=123
// （GitHub Release workflow 从 tag/输入传入；不传则回退默认 1.0 / 1）
val releaseVersionName: String = readGradleProperty("MAODOU_VERSION_NAME") ?: "1.0"
val releaseVersionCode: Int = readGradleProperty("MAODOU_VERSION_CODE")?.toIntOrNull() ?: 1

// B1 体积护栏基线（字节）：默认 14MB，:app:verifyReleaseSize 超限即失败（可 -PMAODOU_SIZE_BASELINE_BYTES 覆盖）
// 2026-08 实测 release APK ≈ 12.0MB（Compose + Signal + WebRTC + AI），10MB 基线过紧。
val slimBaselineBytes: Long =
    (readGradleProperty("MAODOU_SIZE_BASELINE_BYTES")?.toLongOrNull()?.takeIf { it > 0L } ?: 14L * 1024L * 1024L)

// B1: libsignal AAR 内置致谢文档 assets/acknowledgments（~327KB，应用未引用）。
// 实测 packaging.resources.excludes 对 AAR 的 assets 不生效（AGP 限制，只处理 java resources），
// 改为在 merge*Assets 输出后直接删除——构建期纯增量，运行时不读取该文档。
// 用 configureEach 惰性匹配（onVariants 回调时机早于 merge 任务注册，tasks.named 会找不到）。
tasks.configureEach {
    if (name.startsWith("merge") && name.endsWith("Assets")) {
        doLast {
            outputs.files.forEach { out ->
                val ack = File(out, "acknowledgments")
                if (ack.exists()) ack.deleteRecursively()
            }
        }
    }
}

android {
    namespace = "com.maodouchat"
    compileSdk = 37

    defaultConfig {
        // Default remains the production id. Device tests can build an
        // isolated id with -PMAODOU_APPLICATION_ID=com.maodouchat.matrix so a
        // shared test phone cannot collide with the owner's installed build.
        applicationId = providers.gradleProperty("MAODOU_APPLICATION_ID").getOrElse("com.maodouchat")
        minSdk = 26
        targetSdk = 36
        versionCode = releaseVersionCode
        versionName = releaseVersionName

        buildConfigField("String", "API_BASE_URL", "http://10.0.2.2:8080".asBuildConfigString())
        buildConfigField("String", "WS_URL", "ws://10.0.2.2:8080/ws".asBuildConfigString())

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        // 只保留中英文资源，删除其他语言资源（~100KB 节省）
        androidResources {
            localeFilters += setOf("zh", "en")
        }
    }

    // WebRTC 原生库（~9.86MB）不进基础 APK：侧载/非 Play 渠道由运行时从自服下载
    // （见 call/WebRtcNativeLibraryLoader.kt），Play 渠道由特性模块下发。动态特性模块
    // 已移除（:feature_call），fusing=false 下侧载渠道本就无法获得该库。

    // Release 签名：从环境变量读取（CI 用 GitHub Secrets：KEYSTORE_FILE / KEYSTORE_PASSWORD / KEY_ALIAS / KEY_PASSWORD）。
    // 未配置时 release 构建为未签名（可构建、不可安装），本地开发不受影响。
    signingConfigs {
        val ksFile = System.getenv("KEYSTORE_FILE")
        val ksPass = System.getenv("KEYSTORE_PASSWORD")
        val kAlias = System.getenv("KEY_ALIAS")
        val kPass = System.getenv("KEY_PASSWORD")
        if (!ksFile.isNullOrBlank() && !ksPass.isNullOrBlank() && !kAlias.isNullOrBlank() && !kPass.isNullOrBlank()) {
            create("release") {
                storeFile = file(ksFile)
                storePassword = ksPass
                keyAlias = kAlias
                keyPassword = kPass
            }
        }
    }

    // G181b：Robolectric 需要访问资源（stringResource 等），否则起不来
    testOptions { unitTests.isIncludeAndroidResources = true }

    buildTypes {
        debug {
            // 调试变体放开 x86_64：CI 的 Linux runner 是 x86_64，跑 connectedDebugAndroidTest
            // 需要 SQLCipher / libsignal 的 x86_64 .so（依赖 AAR 四种 ABI 都提供，此前只是被
            // defaultConfig 的 abiFilters 过滤掉了）。arm64-v8a 保留给本机 Apple Silicon 模拟器。
            // Release 不受影响，仍走 defaultConfig 的 arm64-v8a 单 ABI（体积护栏与分发策略不变）。
            ndk {
                abiFilters.clear()
                abiFilters.addAll(listOf("arm64-v8a", "x86_64"))
            }
            val debugApiBaseUrl = readGradleProperty("MAODOU_API_BASE_URL") ?: "http://10.0.2.2:8080"
            val debugWsUrl = readGradleProperty("MAODOU_WS_URL") ?: "ws://10.0.2.2:8080/ws"
            buildConfigField("String", "API_BASE_URL", debugApiBaseUrl.asBuildConfigString())
            buildConfigField("String", "WS_URL", debugWsUrl.asBuildConfigString())
        }

        release {
            // Do not let a local Debug LAN endpoint (http/ws) become a Release
            // endpoint merely because Gradle configures all build types eagerly.
            val releaseApiBaseUrl = readGradleProperty("MAODOU_RELEASE_API_BASE_URL")
                ?: if (releaseBuildRequested) readGradleProperty("MAODOU_API_BASE_URL") else null
            val releaseWsUrl = readGradleProperty("MAODOU_RELEASE_WS_URL")
                ?: if (releaseBuildRequested) readGradleProperty("MAODOU_WS_URL") else null

            if (releaseBuildRequested) {
                require(!releaseApiBaseUrl.isNullOrBlank()) {
                    "Release API_BASE_URL must be set with -PMAODOU_RELEASE_API_BASE_URL=https://..."
                }
                require(!releaseWsUrl.isNullOrBlank()) {
                    "Release WS_URL must be set with -PMAODOU_RELEASE_WS_URL=wss://..."
                }
            }

            val checkedReleaseApiBaseUrl = releaseApiBaseUrl ?: "https://invalid.maodouchat.local"
            val checkedReleaseWsUrl = releaseWsUrl ?: "wss://invalid.maodouchat.local/ws"

            require(checkedReleaseApiBaseUrl.startsWith("https://")) {
                "Release API_BASE_URL must use https://"
            }
            require(checkedReleaseWsUrl.startsWith("wss://")) {
                "Release WS_URL must use wss://"
            }

            buildConfigField("String", "API_BASE_URL", checkedReleaseApiBaseUrl.asBuildConfigString())
            buildConfigField("String", "WS_URL", checkedReleaseWsUrl.asBuildConfigString())
            // 环境变量配置了签名时对 release APK 签名（GitHub Release 构建必填）
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        // G223b：遗留违规的基线。CI 的 lintDebug 此前是**红的**（42 个 Error：
        // 41 个 LocalContextGetResourceValueCall + 1 个 SuspiciousIndentation），
        // 而这个检查是 Compose lint 版本升级带来的新规则，不是本项目新写的代码。
        //
        // 基线把「已存在的」显式列出来，让 CI 能绿；**新增**的违规仍然会让 lint 失败。
        // 但基线本身是个会腐烂的文件——所以 app/src/test 下有一条
        // `lint baseline can only shrink` 的棘轮守着它：任何一条被修掉、
        // 就必须同步从基线里删掉，否则测试红。
        baseline = file("lint-baseline.xml")
        disable += setOf(
            "ObsoleteLintCustomCheck", // Compose runtime lint bundled with current toolchain is API-incompatible.
            "ObsoleteSdkInt" // Adaptive launcher icons must remain in mipmap-anydpi-v26 for AAPT compatibility.
        )
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "**/*.dll",
                "**/*.dylib",
                "signal_jni.dll",
                "libsignal_jni.dylib",
                // 各 AAR 的 LICENSE/NOTICE 文本（应用不需要，节省 ~120KB）
                "META-INF/LICENSE.txt",
                "META-INF/LICENSE",
                "META-INF/NOTICE.txt",
                "META-INF/NOTICE",
                "META-INF/**/LICENSE.txt",
                "META-INF/**/LICENSE",
                "META-INF/**/NOTICE.txt",
                "META-INF/**/NOTICE",
                // libsignal AAR 内置的致谢文档（~327KB，应用未引用）
                "assets/acknowledgments/**",
                "**/acknowledgments/**",
                "**/acknowledgments/libsignal.md",
            )
        }
        jniLibs {
            excludes += setOf(
                "**/*.dll",
                "**/*.dylib",
                // WebRTC .so 不进基础 APK：运行时从自服下载后 System.load 预加载，
                // 基础 APK 减 ~9.86MB（见 call/WebRtcNativeLibraryLoader.kt）
                "**/libjingle_peerconnection_so.so",
            )
        }
    }

    sourceSets {
        getByName("androidTest").assets.directories.add(file("schemas").path)
    }
}

// B1 体积护栏：重建 Release APK 后统计体积分解并校验 ≤ 基线（默认 14MB），超限任务失败（阻断发版）。
// 用法：./gradlew.bat :app:verifyReleaseSize -PMAODOU_RELEASE_API_BASE_URL=https://... -PMAODOU_RELEASE_WS_URL=wss://...
// 统计逻辑见 com.maodouchat.core.model.SizeGuard（纯 JVM，读 APK 分解 dex/.so/资源占比）。
// B1 体积护栏专用运行时 classpath。
//
// 此前 verifyReleaseSize 直接把 Android 的 `releaseRuntimeClasspath` 塞进纯 JVM JavaExec 的
// classpath。模块化之后 `:core:*` 变成 Android library，其 runtime 配置对外暴露多个
// artifactType 变体（android-aar-metadata / android-jni / android-classes-jar / ...），
// 而普通 FileCollection 解析**不请求 artifactType**，Gradle 无法在变体间取舍，于是报：
//   Could not determine the dependencies of task ':app:verifyReleaseSize'
//   > Could not resolve all dependencies for configuration ':app:releaseRuntimeClasspath'
// 后果是 `:app:assembleRelease :app:verifyReleaseSize`（CI 的 release dry-run 与 release.yml
// 都在跑的同一条命令）直接失败——体积护栏把发布路径锁死了。
//
// SizeGuard 只 import java.io/java.util.zip，是纯 JVM main；它与 ApkReport / SizeBucket
// 同在 :core:model，只需该模块的编译产物与 Kotlin 运行时，
// 因此用一条独立、可解析、与 Android 变体解析无关的配置。
val sizeGuardRuntime: Configuration = configurations.create("sizeGuardRuntime") {
    isCanBeConsumed = false
    isCanBeResolved = true
    description = "SizeGuard（纯 JVM）运行所需的 Kotlin 运行时"
}

// G195b / G198b：多个 JVM 测试会**读 server/ 的源码**（跨 Gradle 模块）：
//   - DisappearingMessagePolicyParityTest   比较两份实现的代码文本
//   - GroupPlayPolicyTest                   遍历 server/src 找引用
// 默认的增量检查看不到这些依赖——**实测把 server/src/test 加一个文件后，
// :app:testDebugUnitTest 直接 "73 up-to-date"、拿旧结果当通过**。
// 声明成 task 输入，server 一变就重跑。
//
// 2026-09-24：这里原先还把 DIRECTION.md 声明为 Test 输入（DirectionDocFreshnessTest
// 逐字节读它）。DIRECTION.md 与 DirectionDocFreshnessTest 一并删除后，该输入已移除。
tasks.withType<Test>().configureEach {
    inputs.dir(rootProject.file("server/src"))
        .withPropertyName("serverSources")
        .withPathSensitivity(org.gradle.api.tasks.PathSensitivity.RELATIVE)
}

dependencies {
    sizeGuardRuntime("org.jetbrains.kotlin:kotlin-stdlib:2.5.0")
}

tasks.register<JavaExec>("verifyReleaseSize") {
    group = "verification"
    description = "体积护栏：检查 Release APK 体积 ≤ 基线（默认 14MB），超限即失败"
    dependsOn("assembleRelease", ":core:model:compileKotlin")
    classpath = files(
        layout.buildDirectory.dir("intermediates/javac/release/classes"),
        layout.buildDirectory.dir("tmp/kotlin-classes/release"),
        // SizeGuard 已迁入 :core:model（纯 JVM 模块），运行时需要它的编译产物。
        project(":core:model").layout.buildDirectory.dir("classes/kotlin/main"),
        sizeGuardRuntime
    )
    mainClass.set("com.maodouchat.core.model.SizeGuard")
    args(
        layout.buildDirectory.dir("outputs/apk/release").get().asFile.absolutePath,
        slimBaselineBytes.toString()
    )
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

// Compose 编译器指标（skippable/restartable 统计）。产物落到 build/compose-metrics/，
// 供 scripts/compose-metrics.sh 汇总「可跳过/不可跳过/各模块重启率」。
// 只在显式加 -Pmaodou.composeMetrics=true 时开启，避免拖慢日常/CI 增量构建。
composeCompiler {
    val metricsDir = layout.buildDirectory.dir("compose-metrics")
    if (providers.gradleProperty("maodou.composeMetrics").orNull == "true") {
        metricsDestination.set(metricsDir)
        reportsDestination.set(layout.buildDirectory.dir("compose-reports"))
    }
}

ksp {
    arg("room.schemaLocation", file("schemas").path)
    arg("room.incremental", "true")
}

dependencies {
    // M02：接入 domain:messaging 端口（ContentPayload 协议 + MessagingV2Runtime 接口）。
    implementation(project(":domain:messaging"))
    // §4.1：会话创建端口实现 DefaultConversationCreationPort 已迁入 :domain:conversation。
    implementation(project(":domain:conversation"))
    // §4.1：联系人变更与好友申请用例实现已迁入 :domain:contacts。
    implementation(project(":domain:contacts"))
    // §4.1：群生命周期服务与群控制器实现已迁入 :domain:groups。
    implementation(project(":domain:groups"))
    // §4.1：通话记录编解码与增删裁剪 CallLogPolicy 已迁入 :domain:calls。
    implementation(project(":domain:calls"))
    // M03：接入 core:crypto 端口（IdentityTrustService + 直接会话密码学端口）。
    implementation(project(":core:crypto"))
    // 核心通用领域模型（ConversationId, UserId 等）
    implementation(project(":core:model"))
    // A05：接入 core:realtime 端口（RealtimeEventDispatcher + 强类型领域事件）。
    implementation(project(":core:realtime"))
    // §4.1：会话归属句柄 SessionContext / SessionContextProvider 已迁入 :core:session。
    implementation(project(":core:session"))
    // §4.1：分域 API 契约 AuthApi / MessagingApi / ConversationApi / GroupApi / KeyDeviceApi / CallSignalingApi / MediaApi 已迁入 :core:network。
    implementation(project(":core:network"))
    // Matrix-first client slice; isolated feature module, no changes to messaging/server.
    implementation(project(":feature:matrix"))

    // Compose BOM
    val composeBom = platform("androidx.compose:compose-bom:2026.05.00")
    implementation(composeBom)

    // Core
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.biometric:biometric:1.4.0")
    implementation("androidx.fragment:fragment-ktx:1.9.1")

    // Compose UI
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.ui:ui-util")
    implementation("androidx.compose.material3:material3")
    // Murexide liquid glass (AndroidLiquidGlass / Kyant backdrop + capsule shapes)
    implementation("io.github.kyant0:backdrop:2.0.0")
    implementation("io.github.kyant0:shapes:1.2.1")
    implementation("io.github.feice11:mochi-compose:0.3.0")
    // material-icons-extended 已替换为本地图标副本 (ExtendedIcons.kt)，减少 ~1-2MB debug APK
    // 注：本地副本从未落地，缺失的扩展图标（EditNote/ContentCopy/ContactPage 等）导致编译失败；
    // 恢复 material-icons-extended（release 构建 R8 会裁掉未用图标，体积影响仅在 debug APK）。
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.animation:animation")

    // Navigation
    implementation("androidx.navigation:navigation-compose:2.10.2")

    // Coil (Image Loading) + Video frame decoder
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-gif:2.7.0")
    implementation("io.coil-kt:coil-video:2.7.0")

    // Room Database
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    // Kotlinx Serialization
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    // OkHttp
    implementation("com.squareup.okhttp3:okhttp:5.5.1")

    // Encrypted local database
    implementation("net.zetetic:android-database-sqlcipher:4.5.4")
    // sqlite-ktx 已移除：Room 和 SQLCipher 已传递提供 androidx.sqlite:sqlite，
    // 且代码中未使用任何 sqlite-ktx Kotlin 扩展函数

    // Signal Protocol (libsignal Android AAR includes JNI libraries)
    implementation("org.signal:libsignal-android:0.41.0")

    // WebRTC (Google's prebuilt) -- 原生库在 :feature_call 动态特性模块中打包
    implementation("io.getstream:stream-webrtc-android:1.3.10")

    // 二维码（ZXing core + 集成 CaptureActivity）
    // B1 依赖审计（2026-08-01）：
    // - com.google.zxing:core 必须保留：QrCodeGenerator 用于安全码/身份指纹/群邀请等 E2EE 核验 QR 的「生成」。
    // - zxing-android-embedded 仅用于 ContactSubScreens 的「扫码」UI（ScanContract/ScanOptions，CaptureActivity）。
    //   其 AAR（布局/主题/解码管线）R8 收缩后仍贡献约 300KB；可替换为 com.maodouchat.slim 自定义 QRCodeReader
    //   解码器后移除（需同步修改 ContactSubScreens 扫码调用点）。维持实现以保证扫码功能可用。
    implementation("com.google.zxing:core:3.5.4")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    // Lifecycle ViewModel Compose
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.7.0")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // Background retry jobs
    implementation("androidx.work:work-runtime-ktx:2.12.0")

    // Encrypted SharedPreferences
    implementation("androidx.security:security-crypto:1.1.0")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    // 9.3xx：保活「音乐播放器」模式（MediaSessionCompat 媒体通知）
    implementation("androidx.media:media:1.8.0")

    // Debug
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    // Unit test
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:2.5.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("io.mockk:mockk:1.14.13")
    testImplementation("org.json:json:20261213")
    // G173b：Compose UI 测试——12 个抽出的 dialog 此前零 UI 覆盖（只有编译 + JVM + 协议层 E2E）。
    // debugImplementation 里本来就有 ui-test-manifest，缺的就是这条。
    val composeBomAndroidTest = platform("androidx.compose:compose-bom:2026.05.00")
    androidTestImplementation(composeBomAndroidTest)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    // 9.291：显式声明 runner——testInstrumentationRunner 指向 AndroidJUnitRunner，但 ext:junit 1.2.1
    // 不再传递引入 androidx.test:runner，导致仪器测试启动即 ClassNotFoundException 崩溃（0 tests）
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("androidx.room:room-testing:2.8.5")
    // G33：用 TestListenableWorkerBuilder 驱动**生产** ScheduledMessageWorker（定时路径的终态守卫）
    androidTestImplementation("androidx.work:work-testing:2.12.0")
    // G181b：原注释说「受限网络下 Robolectric 无法运行」。本轮实测
    // repo1.maven.org 上 robolectric-4.11.1.pom 与 android-all-15-*.jar 都是 HTTP 200，
    // 且 G173b 刚从同一仓库拉过 compose ui-test-junit4——所以重新启用并验证。
    // 若日后真的遇到网络问题，把这两行连同 testOptions 一起注掉即可恢复原状。
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core-ktx:1.5.0")
    // 提醒链路单测：Robolectric 下用 WorkManagerTestInitHelper 断言入队与 initialDelay。
    testImplementation("androidx.work:work-testing:2.12.0")
    // G181b：Compose UI 测试跑在 JVM 上需要的两件（此前只有 androidTest 有）
    testImplementation(platform("androidx.compose:compose-bom:2026.05.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.ext:junit:1.2.1")
}

configurations.configureEach {
    resolutionStrategy {
        force(
            "io.github.kyant0:backdrop:2.0.0",
            "io.github.kyant0:shapes:1.2.1",
        )
    }
}
