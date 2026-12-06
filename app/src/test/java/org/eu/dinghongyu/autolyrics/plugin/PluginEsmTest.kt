/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * ES 模块的去壳拼接。
 *
 * ## 为什么要有这一组
 *
 * 上游从 QQ 0.6.0 起把插件改成了 ESM（`import ./lib/x.js` + `export function`），
 * 而 Rhino **没有** ES Modules 实现。为了让这类插件还能跑，运行时会把
 * import/export 剥掉、按依赖顺序摊平成一个作用域 —— 正好是传统插件
 * `includeDirs` 拼装的等价形态。
 *
 * 这是「把一种语言的语义手工降级成另一种」的操作，最容易出的问题是
 * **拼出来能解析、但语义变了**（顺序错、导出名丢、作用域串了）。
 * 所以每个用例都尽量用「值必须精确相等」断言，而不是「没报错就算过」。
 *
 * 另一半用例专门钉住**拒绝清单**：表达不了的写法宁可报错，
 * 也不能拼出一份行为诡异的脚本 —— 后者在真机上表现为
 * 「歌词少两行」「翻译错位」，没人能从那两个现象追回 import 语义。
 */
class PluginEsmTest {

    private val root: File = Files.createTempDirectory("esm").toFile()

    private fun makeEsmPlugin(
        source: String,
        files: Map<String, String> = emptyMap(),
        overrides: Map<String, String> = emptyMap(),
    ): InstalledPlugin {
        val dir = File(root, "com.esm.source/1")
        dir.mkdirs()

        val base = mutableMapOf(
            "id" to "com.esm.source",
            "name" to "Esm",
            "versionCode" to "1",
            "versionName" to "1.0.0",
            "apiVersion" to "5",
            "minHostApiVersion" to "5",
            "scriptType" to "module",
            "entry" to "source.js",
            "capabilities" to """["searchSongs"]""",
        )
        overrides.forEach { (k, v) -> base[k] = v }

        val manifestJson = base.entries.joinToString(",\n") { (k, v) ->
            // capabilities 是数组，其余都当字符串；版本号类不加引号
            when (k) {
                "capabilities" -> "\"$k\": $v"
                "versionCode", "apiVersion", "minHostApiVersion" -> "\"$k\": $v"
                else -> "\"$k\": \"$v\""
            }
        }.let { "{ $it }" }

        File(dir, "manifest.json").writeText(manifestJson)
        File(dir, "source.js").writeText(source)
        files.forEach { (name, content) ->
            val target = File(dir, name)
            target.parentFile?.mkdirs()
            target.writeText(content)
        }
        return InstalledPlugin(PluginManifests.parse(manifestJson), dir)
    }

    @Test
    fun runsPluginWithNamedImports() {
        // 与 QQ 的真实形态一致：lib 里 export const + export function，入口 import 后 export 函数
        val plugin = makeEsmPlugin(
            source = """
                import { BASE, scale } from "./lib/01_math.js";
                import { bump } from "./lib/02_bump.js";

                export function searchSongs(request) {
                  return [{ value: bump(scale(request.n) + BASE) }];
                }
            """.trimIndent(),
            files = mapOf(
                "lib/01_math.js" to """
                    export const BASE = 1000;
                    export function scale(x) { return x * 2; }
                """.trimIndent(),
                "lib/02_bump.js" to """
                    import { BASE } from "./01_math.js";
                    export function bump(x) { return x + BASE; }
                """.trimIndent(),
            ),
        )

        // scale(3)=6, +BASE=1006, +BASE=2006
        val json = PluginRuntime.call(plugin, "searchSongs", """{"n":3}""")
        assertTrue("逐字结果应为 2006，实际：$json", json.contains("2006"))
    }

    @Test
    fun esmModulesSeeEachOtherAcrossFiles() {
        // 依赖链 b → a → c（c 被 a 依赖），后序必须是 c、a、b
        val plugin = makeEsmPlugin(
            source = """
                import { b } from "./b.js";
                export function searchSongs() {
                  return [{ value: b() }];
                }
            """.trimIndent(),
            files = mapOf(
                "b.js" to """
                    import { a } from "./a.js";
                    export function b() { return a() + 1; }
                """.trimIndent(),
                "a.js" to """
                    import { c } from "./c.js";
                    export function a() { return c() * 1000 + 11; }
                """.trimIndent(),
                "c.js" to """
                    export function c() { return 7; }
                """.trimIndent(),
            ),
        )

        // c=7, a=7011, b=7012
        val json = PluginRuntime.call(plugin, "searchSongs", "{}")
        assertTrue("依赖链求值应为 7012，实际：$json", json.contains("7012"))
    }

    @Test
    fun supportsSideEffectImport() {
        val plugin = makeEsmPlugin(
            source = """
                import "./lib/01_init.js";
                export function searchSongs() { return [{ value: INSTALLED }]; }
            """.trimIndent(),
            files = mapOf(
                "lib/01_init.js" to "var INSTALLED = 5501;",
            ),
        )

        val json = PluginRuntime.call(plugin, "searchSongs", "{}")
        assertTrue("副作用 import 应生效，实际：$json", json.contains("5501"))
    }

    @Test
    fun supportsMultiLineImport() {
        val plugin = makeEsmPlugin(
            source = """
                import {
                  one,
                  two
                } from "./lib/vals.js";

                export function searchSongs() { return [{ value: one + two }]; }
            """.trimIndent(),
            files = mapOf(
                "lib/vals.js" to """
                    export const one = 4000;
                    export const two = 2;
                """.trimIndent(),
            ),
        )

        val json = PluginRuntime.call(plugin, "searchSongs", "{}")
        assertTrue("跨行 import 应取到两个常量，实际：$json", json.contains("4002"))
    }

    @Test
    fun rejectsExportDefault() {
        val plugin = makeEsmPlugin(
            source = """
                export default function searchSongs() { return []; }
            """.trimIndent(),
        )

        val err = assertThrows(PluginRuntimeException::class.java) {
            PluginRuntime.call(plugin, "searchSongs", "{}")
        }
        assertTrue("应明确说 export default 不支持，实际：${err.message}", err.message!!.contains("export default"))
    }

    @Test
    fun rejectsNamespaceImport() {
        val plugin = makeEsmPlugin(
            source = """
                import * as math from "./lib/01_math.js";
                export function searchSongs() { return [{ value: math.BASE }]; }
            """.trimIndent(),
            files = mapOf("lib/01_math.js" to "export const BASE = 1;"),
        )

        val err = assertThrows(PluginRuntimeException::class.java) {
            PluginRuntime.call(plugin, "searchSongs", "{}")
        }
        assertTrue("应说明不支持命名空间导入，实际：${err.message}", err.message!!.contains("* as"))
    }

    @Test
    fun rejectsDefaultImport() {
        val plugin = makeEsmPlugin(
            source = """
                import math from "./lib/01_math.js";
                export function searchSongs() { return [{ value: math }]; }
            """.trimIndent(),
            files = mapOf("lib/01_math.js" to "export const BASE = 1;"),
        )

        val err = assertThrows(PluginRuntimeException::class.java) {
            PluginRuntime.call(plugin, "searchSongs", "{}")
        }
        assertTrue("应说明不支持默认导入，实际：${err.message}", err.message!!.contains("默认导入"))
    }

    @Test
    fun rejectsBareSpecifier() {
        // 只有相对路径能摊平——包名要经过解析器，我们没有
        val plugin = makeEsmPlugin(
            source = """
                import { x } from "some-package";
                export function searchSongs() { return [{ value: x }]; }
            """.trimIndent(),
        )

        val err = assertThrows(PluginRuntimeException::class.java) {
            PluginRuntime.call(plugin, "searchSongs", "{}")
        }
        assertTrue("应说明只支持相对路径，实际：${err.message}", err.message!!.contains("相对路径"))
    }

    @Test
    fun rejectsCircularImport() {
        // ESM 靠绑定提升能跑，摊平后语义就变了 —— 只能拒绝
        val plugin = makeEsmPlugin(
            source = """
                import { a } from "./a.js";
                export function searchSongs() { return [{ value: a() }]; }
            """.trimIndent(),
            files = mapOf(
                "a.js" to """
                    import { a } from "./a.js";
                    export function a() { return 1; }
                """.trimIndent(),
            ),
        )

        val err = assertThrows(PluginRuntimeException::class.java) {
            PluginRuntime.call(plugin, "searchSongs", "{}")
        }
        assertTrue("应识别为循环 import，实际：${err.message}", err.message!!.contains("循环"))
    }

    @Test
    fun rejectsImportEscapingPluginDir() {
        val plugin = makeEsmPlugin(
            source = """
                import { x } from "../../outside.js";
                export function searchSongs() { return [{ value: x }]; }
            """.trimIndent(),
        )

        val err = assertThrows(PluginRuntimeException::class.java) {
            PluginRuntime.call(plugin, "searchSongs", "{}")
        }
        assertTrue("应拒绝越界路径，实际：${err.message}", err.message!!.contains("越出插件目录"))
    }

    @Test
    fun requiresHostApiFiveForEsm() {
        // 上游规则：ES 模块要求 minHostApiVersion ≥ 5。这条不满足说明 manifest 自相矛盾
        val manifestJson = """
            {
              "id": "com.esm.bad",
              "name": "Bad",
              "versionCode": 1,
              "versionName": "1.0.0",
              "apiVersion": 5,
              "minHostApiVersion": 4,
              "scriptType": "module",
              "entry": "source.js",
              "capabilities": ["searchSongs"]
            }
        """.trimIndent()

        val err = assertThrows(PluginFormatException::class.java) {
            PluginManifests.parse(manifestJson)
        }
        assertTrue("应说明 ESM 要求宿主 5，实际：${err.message}", err.message!!.contains("minHostApiVersion"))
    }

    @Test
    fun classicScriptKeepsOldPath() {
        // scriptType 缺省时必须是传统拼装，不能误走去壳分支
        val manifestJson = """
            {
              "id": "com.classic.source",
              "name": "Classic",
              "versionCode": 1,
              "versionName": "1.0.0",
              "apiVersion": 5,
              "minHostApiVersion": 4,
              "entry": "source.js",
              "includeDirs": ["lib"],
              "capabilities": ["searchSongs"]
            }
        """.trimIndent()
        val manifest = PluginManifests.parse(manifestJson)
        assertTrue("缺省应为 script", !manifest.isEsm)

        val dir = File(root, "com.classic.source/1")
        dir.mkdirs()
        File(dir, "manifest.json").writeText(manifestJson)
        File(dir, "source.js").writeText(
            "function searchSongs() { return [{ value: FAKE }]; }"
        )
        val libDir = File(dir, "lib")
        libDir.mkdirs()
        File(libDir, "01_const.js").writeText("var FAKE = 9009;")

        val json = PluginRuntime.call(InstalledPlugin(manifest, dir), "searchSongs", "{}")
        assertTrue("传统拼装应照旧生效，实际：$json", json.contains("9009"))
    }
}
