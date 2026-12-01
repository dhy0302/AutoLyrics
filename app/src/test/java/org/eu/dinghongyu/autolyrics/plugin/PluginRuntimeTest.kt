/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 插件 JS 运行时的单元测试。
 *
 * ## 这些用例为什么重要
 *
 * Rhino 是纯 JVM 库，所以**不需要安卓设备**就能把整条「拼脚本 → 求值 →
 * 调函数 → 结果转 JSON」跑一遍。而开发机没有 JDK，本地一次都编译不了，
 * CI 是唯一的验证机会 —— 与其在不确定的 API 签名上反复猜，
 * 不如让 CI 直接跑一段真脚本。
 *
 * 四个用例分别钉住四件不同的事，任何一件失效都会在真机上表现为
 * 「插件装了但不出歌词」：
 *
 *  1. 函数能跑通、参数能进、结果能出
 *  2. `lib` 目录里的文件与入口文件共享同一个全局作用域、且按文件名排序
 *  3. JS 摸不到宿主的 Java 类（沙箱是否真的关上了）
 *  4. 死循环会被超时掐断（否则一个坏插件能钉死 IO 线程）
 */
class PluginRuntimeTest {

    private val root: File = Files.createTempDirectory("runtime").toFile()

    private fun makePlugin(
        source: String,
        libs: Map<String, String> = emptyMap(),
        libDir: String = "lib",
    ): InstalledPlugin {
        val dir = File(root, "com.test.source/1")
        dir.mkdirs()

        val manifestJson = """
            {
              "id": "com.test.source",
              "name": "Test",
              "versionCode": 1,
              "versionName": "1.0.0",
              "apiVersion": 5,
              "minHostApiVersion": 4,
              "entry": "source.js",
              "includeDirs": ["$libDir"],
              "capabilities": ["searchSongs"]
            }
        """.trimIndent()

        File(dir, "manifest.json").writeText(manifestJson)
        File(dir, "source.js").writeText(source)

        if (libs.isNotEmpty()) {
            val target = File(dir, libDir)
            target.mkdirs()
            libs.forEach { (name, content) -> File(target, name).writeText(content) }
        }
        return InstalledPlugin(PluginManifests.parse(manifestJson), dir)
    }

    @Test
    fun runsFunctionAndReturnsJson() {
        val plugin = makePlugin(
            """
            function searchSongs(request) {
              return [{ title: request.title, doubled: request.n * 2 }];
            }
            """.trimIndent(),
        )

        val json = PluginRuntime.call(plugin, "searchSongs", """{"title":"夜曲","n":21}""")

        assertTrue("返回值里应包含请求带来的标题", json.contains("夜曲"))
        // 用 42 而不是 8：单个数字容易在别处（时间戳、id）撞上，断言会假通过
        assertTrue("返回值里应包含计算结果，实际：$json", json.contains("42"))
    }

    @Test
    fun libFilesShareGlobalScopeBeforeEntry() {
        // 01 定义，02 追加，入口使用。顺序错了就会 ReferenceError。
        val plugin = makePlugin(
            source = """
                function searchSongs(request) {
                  return Helper.second(Helper.first(request.n));
                }
            """.trimIndent(),
            libs = mapOf(
                "02_second.js" to "var Helper = Helper || {}; Helper.second = function (x) { return x + 100; };",
                "01_first.js" to "var Helper = Helper || {}; Helper.first = function (x) { return x * 10; };",
            ),
        )

        val json = PluginRuntime.call(plugin, "searchSongs", """{"n":3}""")

        // 3 * 10 + 100 = 130
        assertEquals("130", json)
    }

    @Test
    fun javaClassesAreNotVisible() {
        val plugin = makePlugin(
            "function searchSongs() { return Packages.java.lang.System.getProperty('java.version'); }",
        )

        val err = assertThrows(PluginRuntimeException::class.java) {
            PluginRuntime.call(plugin, "searchSongs", "{}")
        }
        // 报错文案本身不重要，重要的是「没有拿到值」——拿到了就说明沙箱破了
        assertTrue("错误信息不应为空", err.message!!.isNotEmpty())
    }

    @Test(timeout = 8000)
    fun stopsInfiniteLoop() {
        val plugin = makePlugin("function searchSongs() { while (true) {} }")

        val err = assertThrows(PluginRuntimeException::class.java) {
            PluginRuntime.call(plugin, "searchSongs", "{}", timeoutMs = 300)
        }
        assertTrue("应识别为超时，实际：${err.message}", err.message!!.contains("超时"))
    }

    @Test
    fun reportsMissingFunction() {
        val plugin = makePlugin("function searchSongs() { return []; }")

        val err = assertThrows(PluginRuntimeException::class.java) {
            PluginRuntime.call(plugin, "getLyrics", "{}")
        }
        assertTrue(err.message!!.contains("getLyrics"))
    }

    @Test
    fun reportsSyntaxError() {
        val plugin = makePlugin("function searchSongs( { return []; }")

        assertThrows(PluginRuntimeException::class.java) {
            PluginRuntime.call(plugin, "searchSongs", "{}")
        }
    }
}
