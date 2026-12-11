// v1.19.47：构建链整体升级（为引入 Glasmio 铺路）。
//
// 【为什么升】Glasmio 0.1.6（iOS 27 Liquid Glass 的 Compose 复刻）的 AAR
// 元数据要求 minCompileSdk=37.1，其 POM 拖来 kotlin-stdlib 2.4.21 与
// Compose BOM 2026.09.00 —— 旧链（AGP 8.6.1 / Kotlin 2.0.21）读不了
// Kotlin 2.4 的 metadata，也编不了 compileSdk 37.1。
//
// 【版本组合怎么定的】直接对齐 Glasmio 仓库自己的构建配置（它能编过自己
// 就是组合可行的证明）：AGP 9.4.1 / Kotlin 2.4.21 / Gradle 9.6.0 / JDK 21。
//
// 【AGP 9 的破坏性变更】内建 Kotlin（built-in Kotlin）成为默认：
// `org.jetbrains.kotlin.android` 插件不再单独应用，Kotlin 编译由
// com.android.* 插件自带；只保留 org.jetbrains.kotlin.plugin.compose
// （Compose 编译器插件仍独立）。jvmTarget 跟随 compileOptions 的
// Java 版本自动对齐，不再需要 kotlinOptions block。
plugins {
    id("com.android.application") version "9.4.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
