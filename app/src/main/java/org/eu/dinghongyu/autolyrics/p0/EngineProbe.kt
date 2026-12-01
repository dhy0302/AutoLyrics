// ⚠️ P0 临时文件（p0/rhino-compat 分支专用，验证完删除）
//
// 它唯一的用途是**让 D8 必须处理 Rhino 的类**：
// 只在 build.gradle.kts 里声明依赖、却没有任何代码引用时，
// 很难判断「APK 里没有 Rhino」是 D8 拒绝了，还是依赖根本没生效。
// 有了这个引用，编不过就是 D8 的问题，编过了就是真的能进包。

package org.eu.dinghongyu.autolyrics.p0

import org.mozilla.javascript.Context

internal object EngineProbe {

    /** 返回 Rhino 的 ES6 语言版本号，用于确认类真的能加载。 */
    fun es6Version(): Int {
        val cx = Context.enter()
        return try {
            cx.languageVersion.toString().toIntOrNull() ?: Context.VERSION_ES6
        } finally {
            Context.exit()
        }
    }
}
