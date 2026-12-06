plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "org.eu.dinghongyu.autolyrics"
    compileSdk = 34

    defaultConfig {
        applicationId = "org.eu.dinghongyu.autolyrics"
        minSdk = 26
        targetSdk = 34
        versionCode = 70
        versionName = "1.18.13"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        // 单元测试要跑插件 JS 运行时，它内部会用 android.util.Log 打日志。
        // android.jar 里的实现是「方法体直接抛异常」的桩，不开这个开关
        // 就会在第一次 log 时炸掉 —— 而那跟被测逻辑毫无关系。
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
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.savedstate:savedstate-ktx:1.2.1")

    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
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
    // 从专辑图提取主色，用于歌词高亮与背景基调
    implementation("androidx.palette:palette-ktx:1.0.0")

    // ── 插件子系统 ────────────────────────────────────────────────
    // 插件是 JS（上游 Lyrico-Plugins 生态），宿主用 Rhino 解释执行。
    //
    // 为什么是 1.9.1 而不是 1.7.x：上游 17 个插件里有一批用了块级作用域
    // 同名遮蔽、对象方法缩写+默认参数这类语法，1.7.15 / 1.8.0 只能解析 12 个，
    // 1.9.1 能到 15 个（对照 V8 是 17 个）。剩余 2 个是 Rhino 的永久缺口
    // （Apple Music / Musixmatch 的 const 遮蔽），已接受。
    //
    // 体积：debug APK 约 +1.1MB，D8 能正常打包，不引 native 库。
    // 解释执行会特意关掉优化器（见 SandboxContextFactory）—— 优化器会生成
    // JVM 字节码再 defineClass，ART 上跑不通。
    implementation("org.mozilla:rhino:1.9.1")

    // 单元测试跑在纯 JVM 上：manifest 校验、ZIP 安全解压这类东西
    // 不需要安卓设备就能验证 —— 而本机没有 JDK，CI 是唯一能跑它们的地方。
    testImplementation("junit:junit:4.13.2")
    // android.jar 里的 org.json 是「方法体全抛异常」的桩，
    // 单元测试必须显式引入真实实现，否则 JSONObject 一 new 就炸。
    testImplementation("org.json:json:20240303")

}
