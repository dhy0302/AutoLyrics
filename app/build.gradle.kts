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
        targetSdk = 34
        versionCode = 127
        versionName = "1.19.49"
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

    lint {
        // v1.19.48：Glasmio 组件的调用点都在 uiStyle == GLASS 分支里，
        // 而该风格只在 API 31+ 设备可选（SettingsStore.load 里还有设备守卫兜底）。
        // lint 的静态分析推不出「分支不可达」这层语义，会把 NewApi 当 fatal
        // 挂掉 release 构建的 lintVitalRelease —— 显式关掉这一项，
        // 其余 lint 检查照常。
        disable += "NewApi"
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

    // v1.19.48：Glasmio —— iOS 27 Liquid Glass 的 Compose 1:1 复刻（Apache-2.0）。
    // GLASS 界面风格用它的玻璃材质（GlassSurface / GlasmioSwitch / BackdropHost）。
    // 版本组合要求：compileSdk 37.1 / Kotlin 2.4 / Compose 1.12（v1.19.47 已就位）。
    // minSdk 31 由 manifest 的 tools:overrideLibrary 豁免 + 运行时守卫（见 Manifest 注释）。
    implementation("io.github.neoruaa.glasmio:glasmio-scaffold:0.1.6")

    // v1.19.49：Miuix —— MIUI/HyperOS 的 Compose 复刻（compose-miuix-ui/miuix）。
    // MIUIX 界面风格用它的 Card / Switch / MiuixTheme。
    // 版本 0.9.3 与 Glasmio 传递依赖完全一致（Glasmio-scaffold 自己就拖它），
    // 不引入第二份 miuix；此声明只是把 runtime 依赖提升为可直引。
    // 注意坐标后缀是 -android（KMP 库），miuix 的 minSdk 无门槛，全设备可选。
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.3")

    // 从专辑图提取主色，用于歌词高亮与背景基调
    implementation("androidx.palette:palette-ktx:1.0.0")

    // 歌词源端到端验证：CI 是唯一能跑单测的地方（本机无 JDK）。
    // 只加测试期依赖，不进 APK。
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
