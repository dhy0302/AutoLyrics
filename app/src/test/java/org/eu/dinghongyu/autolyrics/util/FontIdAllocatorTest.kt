package org.eu.dinghongyu.autolyrics.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [FontIdAllocator] 的行为测试。
 *
 * ## 这个文件守的是什么
 *
 * 字体列表要按安装时间倒序（新的在上）。这个顺序**完全依赖 id 的大小关系** ——
 * id 就是文件名里的时间戳，没有独立的"安装时间"字段。
 *
 * 所以一条不变量贯穿全部用例：
 *
 * > 新分配的 id 永远严格大于现存所有 id。
 *
 * 破坏它的后果不是崩溃、不是数据损坏，而是**刚装完的字体跑到列表末尾** ——
 * 用户以为没装上，再装一遍，于是有了两个。这个缺陷一直存在，
 * 只因为触发条件（时钟回拨）罕见而没人报。
 */
class FontIdAllocatorTest {

    // ------------------------------------------------------------------
    // stampOf：解析
    // ------------------------------------------------------------------

    @Test
    fun `parses a plain timestamp`() {
        assertEquals(1734680000000L, FontIdAllocator.stampOf("1734680000000"))
    }

    @Test
    fun `parses the sequence suffix away`() {
        // 同一毫秒内连装两次时 id 是 `<ts>-1`。排序必须按 ts 而非整串。
        assertEquals(1734680000000L, FontIdAllocator.stampOf("1734680000000-1"))
        assertEquals(1734680000000L, FontIdAllocator.stampOf("1734680000000-1000"))
    }

    @Test
    fun `returns null for an unparseable id`() {
        // 用户手工往目录里塞了 f-abc.ttf 这类文件 —— 不该让整个列表崩掉。
        assertNull(FontIdAllocator.stampOf("abc"))
        assertNull(FontIdAllocator.stampOf(""))
        assertNull(FontIdAllocator.stampOf("-5"))
    }

    // ------------------------------------------------------------------
    // maxStamp：聚合
    // ------------------------------------------------------------------

    @Test
    fun `returns null for an empty collection`() {
        assertNull(FontIdAllocator.maxStamp(emptyList()))
    }

    @Test
    fun `returns null when nothing parses`() {
        assertNull(FontIdAllocator.maxStamp(listOf("abc", "def")))
    }

    @Test
    fun `finds the max among mixed ids`() {
        val ids = listOf("100", "300-2", "200", "abc", "50-1")
        assertEquals(300L, FontIdAllocator.maxStamp(ids))
    }

    @Test
    fun `ignores unparseable ids rather than treating them as zero`() {
        // 若把 abc 当 0，它在全是负数的情况下会赢 —— 那种"赢了"毫无意义。
        assertEquals(500L, FontIdAllocator.maxStamp(listOf("abc", "500")))
    }

    @Test
    fun `sequence suffix does not win by string length`() {
        // "1000-9" 与 "999"：按字符串比 "1000-9" 更大，但按时间戳是 1000 > 999。
        // 这条同时确认了比较的是解析值而不是原串。
        assertEquals(1000L, FontIdAllocator.maxStamp(listOf("999", "1000-9")))
    }

    // ------------------------------------------------------------------
    // next：分配（核心不变量）
    // ------------------------------------------------------------------

    @Test
    fun `uses wall clock when it is ahead of everything`() {
        assertEquals(2000L, FontIdAllocator.next(now = 2000L, existingMax = 1000L))
    }

    @Test
    fun `falls back to max plus one when the clock went backwards`() {
        // ⭐ 这就是被修的那个缺陷：时钟回拨到 500，但目录里已有 1000。
        // 直接用墙钟会得到 500 → 排到末尾。必须给出 1001。
        assertEquals(1001L, FontIdAllocator.next(now = 500L, existingMax = 1000L))
    }

    @Test
    fun `handles an exactly equal clock`() {
        // 同一毫秒：必须严格大于，否则撞上现存文件名。
        assertEquals(1001L, FontIdAllocator.next(now = 1000L, existingMax = 1000L))
    }

    @Test
    fun `uses the clock as-is when there is nothing installed`() {
        assertEquals(1734680000000L, FontIdAllocator.next(now = 1734680000000L, existingMax = null))
    }

    @Test
    fun `result is always strictly greater than existingMax`() {
        // 不变量本身，穷举一组典型输入。这条比单独的期望值更耐改：
        // 将来若把 +1 改成 +1000，其它用例要改，这条仍然成立。
        //
        // 不含 Long.MAX_VALUE：那种情况下严格递增**无法表达**（见下一条）。
        val maxes = listOf(0L, 1L, 999L, 1734680000000L, Long.MAX_VALUE - 1)
        for (m in maxes) {
            for (now in listOf(0L, 500L, m, Long.MAX_VALUE)) {
                val id = FontIdAllocator.next(now, m)
                assertTrue(
                    "now=$now existingMax=$m 时分配出 $id，不满足严格递增",
                    id > m,
                )
            }
        }
    }

    /**
     * 上限处**不溢出成负数**。
     *
     * `existingMax == Long.MAX_VALUE` 只可能来自用户手工放进目录的怪文件，
     * 但一旦存在，`max + 1` 会溢出成 `-9223372036854775808` —— 那个 id
     * 会排到列表最末，恰好是这个函数要防的病。
     *
     * 此时「严格递增」在数值上已不可达（没有比 MAX 更大的 Long）。
     * 取 [now] 是一个明确的退让：顺序会乱，但 id 仍是合法正整数，
     * 文件名和排序都还读得懂。**宁可顺序错也不能给出负数。**
     */
    @Test
    fun `never overflows into a negative id at the maximum`() {
        val id = FontIdAllocator.next(now = 1000L, existingMax = Long.MAX_VALUE)
        assertTrue("溢出成了负数：$id", id > 0)
    }

    /**
     * ⭐ **时钟回拨时，新字体仍排在列表最前。**
     *
     * 这是把两个函数按生产的真实调用顺序串起来，验证的是**用户可见的后果**，
     * 而不只是单个函数的返回值。
     */
    @Test
    fun `a font installed after a clock rollback still sorts first`() {
        // 已经装了两个（第二个时间更晚）
        val existing = listOf("1734680000000", "1734680100000")
        val existingMax = FontIdAllocator.maxStamp(existing)!!

        // 用户把系统时间调回一小时前，然后装第三个字体
        val rolledBackNow = 1734676500000L
        val newId = FontIdAllocator.next(rolledBackNow, existingMax).toString()

        // 按生产排序规则（stamp 降序，同 stamp 再按 id 降序）重排
        val sorted = (existing + newId).sortedWith(
            compareByDescending<String> { FontIdAllocator.stampOf(it) ?: 0L }
                .thenByDescending { it },
        )

        assertEquals("时钟回拨后装的字体必须排在最前", newId, sorted.first())
    }

    /**
     * 反向对照：**如果直接用墙钟**，同一个场景会排到最后。
     *
     * 这条用例的存在是为了说明「上一版为什么会错」。
     * 没有它的话，将来有人把实现改回 `System.currentTimeMillis()`，
     * 上面那条会失败但看不出原因；这条会明确告诉他"墙钟在这里是错的"。
     */
    @Test
    fun `using the raw clock would have sorted it last`() {
        val existing = listOf("1734680000000", "1734680100000")
        val rolledBackNow = 1734676500000L

        val badId = rolledBackNow.toString()
        val sorted = (existing + badId).sortedWith(
            compareByDescending<String> { FontIdAllocator.stampOf(it) ?: 0L }
                .thenByDescending { it },
        )

        assertEquals("裸墙钟确实会排到最后 —— 这正是被修的行为", badId, sorted.last())
    }
}