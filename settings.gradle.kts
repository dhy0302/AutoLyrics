pluginManagement {
    repositories {
        // 镜像优先、官方源兜底（v1.19.56）。
        //
        // 原配置只有阿里云镜像，三个问题：
        //  1. 海外构建环境访问阿里云反而慢，甚至 CDN 异常；
        //  2. 镜像偶发同步延迟时，官方已发布的版本在镜像上还查不到，
        //     构建直接失败且报「Could not find xxx」——看起来像依赖写错；
        //  3. 某些插件只在 Gradle 插件门户有，镜像缺了就没有替代路径。
        //
        // Gradle 按声明顺序查找：镜像命中就不走官方源，
        // 所以国内速度基本不变，而海外/镜像异常时能自动回退。
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/public")
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // 同上：镜像优先、官方源兜底。
        // 阿里云的 google 镜像只覆盖 Google Maven（AndroidX/Compose），
        // public 镜像覆盖 Maven Central；官方源兜底能补上镜像未同步的版本。
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
    }
}

rootProject.name = "AutoLyrics"
include(":app")