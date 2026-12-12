// v1.19.47：构建链升级 —— AGP 9.4.1 内建 Kotlin，kotlin-android 插件移除，
// kotlinOptions block 一并删除（jvmTarget 由 compileOptions 自动对齐）。
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "org.eu.dinghongyu.autolyrics"
    // v1.19.47：compileSdk 34 → 37.1。
    // Glasmio 0.1.6 的 aar-metadata 写死 minCompileSdk=37 / minor=1，
    // 旧的 `compileSdk = 34` 写法编不过去。AGP 9 的新 DSL 用
    // `release(37) { minorApiLevel = 1 }` 表达"37.1"这个新式 minor SDK。
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "org.eu.dinghongyu.autolyrics"
        minSdk = 26

        // v1.19.70：Instrumentation 测试的入口。
        //
        // 此前项目**没有这一行**，意味着即使写了 androidTest 也不会被执行
        // ——Gradle 会静默跳过 connectedAndroidTest。这是任务二评估的第一个发现。
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // v1.19.61：targetSdk 34 → 35（截图审计 P2，兼容性规划）。
        //
        // 为什么只升一级、不直接到 36/37：
        //  - compileSdk 已是 37.1，但 targetSdk 每升一级都会收紧前台服务、
        //    通知与后台行为——这三项恰好是本 App 的核心（LyricsForegroundService、
        //    通知栏入口、后台取词），一次跳多级会导致问题无法归因；
        //  - Android 15 最主要的强制变化是 edge-to-edge，而项目在 v1.19.x
        //    已经全面启用 enableEdgeToEdge + statusBarsPadding/navigationBarsPadding，
        //    主要 UI 风险已覆盖。
        //
        // ⚠️ 需要在真机验证的点（用户负责）：
        //  1. Android 15 设备上前台服务是否仍能常驻（锁屏切歌后取词是否继续）；
        //  2. 通知栏三个按钮是否正常显示与点击；
        //  3. 悬浮窗在 Android 15 上是否仍能显示（SYSTEM_ALERT_WINDOW 行为）。
        targetSdk = 35
        versionCode = 179
        versionName = "1.19.101"
    }

    compileOptions {
        // v1.19.47：17 → 21（AGP 9 / Kotlin 2.4 时代标准；CI 同步升 JDK 21）
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        // 单测在纯 JVM 跑，android.jar 里的 Log 等方法体是抛异常的桩。
        unitTests.isReturnDefaultValues = true
    }

    // 发布签名：密钥库与密码均不纳入版本控制，需在本地 gradle.properties 中提供：
    //   密钥库文件（放在项目根目录），文件名可用 RELEASE_STORE_FILE 覆盖：
    //     · autolyrics-release.p12  ← 当前使用（PKCS#12）
    //     · autolyrics-release.jks  （旧格式，仍兼容）
    //   RELEASE_STORE_PASSWORD / RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD
    //
    // 凭据齐备才配置 release 签名；否则跳过（debug 构建不受影响）。
    // 这样既避免把密码写死进源码，也不会因缺凭据导致 release 构建失败。
    val releaseStoreFile = rootProject.file(
        (project.findProperty("RELEASE_STORE_FILE") as String?) ?: "autolyrics-release.p12"
    )
    val releaseStorePwd = project.findProperty("RELEASE_STORE_PASSWORD") as String?
    val releaseKeyAlias = project.findProperty("RELEASE_KEY_ALIAS") as String?
    val releaseKeyPwd = project.findProperty("RELEASE_KEY_PASSWORD") as String?

    val hasReleaseSigning = releaseStoreFile.exists() &&
        !releaseStorePwd.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPwd.isNullOrBlank()

    if (!hasReleaseSigning) {
        logger.warn(
            "[AutoLyrics] release 签名凭据不完整（需要根目录密钥库文件（默认 " +
                "autolyrics-release.p12）及 RELEASE_STORE_PASSWORD / RELEASE_KEY_ALIAS / " +
                "RELEASE_KEY_PASSWORD），release 包将不签名，仅适用于本地调试。"
        )
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePwd
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPwd
            }
        }
    }

    buildTypes {
        // 有正式签名凭据时，debug 包也用同一套签名。
        //
        // 目的只有一个：能**直接覆盖安装**到已经装了正式版的手机上。
        // 否则为了试一个新功能就得先卸载，把几十项设置和缓存一起丢掉 ——
        // 而「试一下」本来应该是最轻的动作。
        //
        // 没有凭据时（本地开发机）仍是默认 debug 签名，行为不变。
        debug {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.findByName("release")
            }
        }
        release {
            // ---- v1.13.10：开启混淆与资源压缩（原先 isMinifyEnabled = false）----
            //
            // 这个开关关了很久，而 proguard-rules.pro 一直写好了规则却从未生效。
            // 开混淆的收益：APK 体积从约 10.5MB 降到 5~7MB，
            // 连带首次安装、DEX 加载、常驻内存都改善。
            //
            // 已做的前置排查（详见 proguard-rules.pro 末尾的"排查结论"）：
            //  - 无反射（Class.forName / newInstance / getMethod 全部零命中）
            //  - 无 Gson/Jackson，序列化是手写 JSONObject
            //  - 唯一隐患是 LyricRepository 曾用 RawFormat.name 存磁盘缓存，
            //    已改成字符串字面量 FMT_LRC/FMT_KRC
            //
            // 若混淆导致线上崩溃，先查 keep 规则而不是关掉这个开关 ——
            // 关掉等于 APK 退回 10.5MB，代价比问题本身大得多。
            isMinifyEnabled = true
            isShrinkResources = true
            // 仅在凭据齐备时启用签名，避免无凭据时构建失败
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

    dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    // v1.19.47：activity-compose 1.9.2 → 1.13.0（与 Glasmio POM 声明一致）。
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.savedstate:savedstate-ktx:1.2.1")

    // v1.19.47：BOM 2024.10.01（Compose 1.7.5）→ 2026.09.00（Compose 1.12.1）。
    // Glasmio 0.1.6 的 POM 以此 BOM 为准拖入 Compose 1.12 / material3 1.4.0。
    // SaltUI 2.0.10 声明依赖 Compose 1.7.0-alpha03，Gradle 会统一到 1.12.1；
    // 它的 API 兼容性由 CI 验证，若挂再议降级或升 SaltUI。
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // 专辑封面：URI 兜底加载（部分播放器只给 ART_URI，不给 Bitmap）
    implementation("io.coil-kt:coil-compose:2.6.0")

    // v1.9.0 接入 SaltUI（椒盐音乐的组件库）。
    //
    // 踩了两个坑，都记在这里免得后人重踩：
    //
    // 1) **坐标**：README 写的是 `io.github.moriafly:salt-ui`，但那只是 KMP
    //    元数据入口，直接写会 404。真实可用的 Android 产物是另一个 artifact
    //    `salt-ui-android`（真实产物名是从 .module 的 available-at 反查的）。
    //    两个都要写——SaltColors 等在 common 变体，SaltTheme_androidKt 在 android 变体。
    //
    // 2) **版本**：千万别用 3.0.0-beta01。它要求 Compose 1.12 + AGP 9.1 + compileSdk 37，
    //    还会拖来 haze / AndroidHiddenApiBypass(隐藏 API，上架 Google Play 会被拒) /
    //    salt-core 一大串新依赖。2.0.10 才是能落地的版本：aar-metadata 写的是
    //    minCompileSdk=1 / minAGP=1.0.0（零门槛），且它依赖的 Compose 是 1.7.0-alpha03，
    //    和本项目的 1.7.5 同一时代，不需要任何 resolutionStrategy.force。
    implementation("io.github.moriafly:salt-ui:2.0.10")
    implementation("io.github.moriafly:salt-ui-android:2.0.10")

    // v1.19.49：Miuix —— MIUI/HyperOS 的 Compose 复刻（compose-miuix-ui/miuix）。
    // MIUIX 界面风格用它的 Card / Switch / MiuixTheme。无 minSdk 门槛。
    // 注意坐标后缀是 -android（KMP 库）。
    // ⚠️ v1.19.50：Glasmio（glass 玻璃风格）已整体移除——它的依赖链
    // （native 多架构 .so + SF Symbols 图标库 + navigation3 等）把 release
    // APK 从 2.8MB 撑到 74.9MB（R8 裁不掉 native 库与资源）。miuix 自身
    // 只有 1MB 级，保留。
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.3")

    // 从专辑图提取主色，用于歌词高亮与背景基调
    implementation("androidx.palette:palette-ktx:1.0.0")

    // 歌词源端到端验证：CI 是唯一能跑单测的地方（本机无 JDK）。
    // 只加测试期依赖，不进 APK。
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")

    // v1.19.70：Instrumentation 测试依赖。只进 androidTest 变体，不进 APK。
    //
    // 版本选择说明：androidx.test 1.6.x 要求 JDK 11+（本项目 21，满足），
    // 且与 AGP 9.4 的 androidTest 任务兼容。故意不追最新 alpha，
    // 遵循「不为追新而升级」的原则。
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")

    // ⭐ v1.19.84 导航串页专项：Compose UI 测试。
    //
    // ## 为什么必须加
    //
    // 本轮要证明的是「转场期间旧页面不再截获点击」——这是**真实页面交互**，
    // 纯 JVM 测试（NavState 的状态转换）根本碰不到：状态机本来就是对的，
    // 错的是 Compose 转场期间两个 content 同时可命中。
    //
    // ## 版本
    //
    // 走 compose-bom，不写死版本号（与 implementation 里那批保持一致）。
    // `ui-test-junit4` 提供 createAndroidComposeRule / onNodeWithTag 等；
    // `ui-test-manifest` 提供测试用的空 Activity（缺它会在真机上崩）。
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
