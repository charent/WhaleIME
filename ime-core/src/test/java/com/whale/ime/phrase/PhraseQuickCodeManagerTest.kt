package com.whale.ime.phrase

import com.google.common.truth.Truth.assertThat
import com.whale.ime.storage.dao.PhraseDao
import com.whale.ime.storage.entity.Phrase
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * 常用语快捷码索引（[PhraseQuickCodeManager]）。
 *
 * 开关打开后，编码精确命中快捷码就把整句常用语塞进候选（`CustomEngine.processPhrase`），
 * 所以「大小写、九键/全键双索引、空快捷码、重复正文、面板顺序、上限、reload 同步」
 * 都要锁住——这些错了用户看到的是「打了快捷码没反应」或「冒出无关整句」。
 *
 * 管理器是单例，索引靠 [PhraseQuickCodeManager.load] 建立；测试用 [PhraseQuickCodeManager.daoOverride]
 * 注入内存表，用 [PhraseQuickCodeManager.resetForTest] 复位加载状态。
 */
class PhraseQuickCodeManagerTest {

    private lateinit var dao: FakePhraseDao

    @Before
    fun setUp() {
        PhraseQuickCodeManager.resetForTest()
        dao = FakePhraseDao()
        PhraseQuickCodeManager.daoOverride = dao
    }

    @After
    fun tearDown() {
        PhraseQuickCodeManager.resetForTest()
        PhraseQuickCodeManager.daoOverride = null
    }

    private fun phrase(content: String, qwerty: String, t9: String = "") =
        Phrase(content = content, t9 = t9, qwerty = qwerty)

    @Test
    fun `载入前不命中`() {
        dao.rows = listOf(phrase("我的电话是", "wddh", "9334"))
        // load() 只在启动时（后台线程）跑，之前 match 必须安全返回空
        assertThat(PhraseQuickCodeManager.match("wddh")).isEmpty()
    }

    @Test
    fun `全键与九键两套快捷码都能命中`() {
        dao.rows = listOf(phrase("我的电话是", "wddh", "9334"))
        PhraseQuickCodeManager.load()
        assertThat(PhraseQuickCodeManager.match("wddh")).containsExactly("我的电话是")
        assertThat(PhraseQuickCodeManager.match("9334")).containsExactly("我的电话是")
    }

    @Test
    fun `编码大小写不敏感`() {
        dao.rows = listOf(phrase("我的电话是", "WDDH", "9334"))
        PhraseQuickCodeManager.load()
        assertThat(PhraseQuickCodeManager.match("wddh")).containsExactly("我的电话是")
        assertThat(PhraseQuickCodeManager.match("WdDh")).containsExactly("我的电话是")
    }

    @Test
    fun `空快捷码与空正文不建索引`() {
        dao.rows = listOf(
            phrase("空白快捷码", "   ", ""),
            phrase("", "zc"),
            phrase("正常", "zc", "92"),
        )
        PhraseQuickCodeManager.load()
        assertThat(PhraseQuickCodeManager.match("zc")).containsExactly("正常")
        assertThat(PhraseQuickCodeManager.match("92")).containsExactly("正常")
        assertThat(PhraseQuickCodeManager.match("")).isEmpty()
        assertThat(PhraseQuickCodeManager.match("   ")).isEmpty()
    }

    @Test
    fun `同一条常用语不重复注入`() {
        // qwerty 与 t9 撞成同一个码（`a` 这类短码在真实数据里会出现）
        dao.rows = listOf(phrase("好的", "a", "a"))
        PhraseQuickCodeManager.load()
        assertThat(PhraseQuickCodeManager.match("a")).containsExactly("好的")
    }

    @Test
    fun `同一编码下按表顺序取前 limit 条`() {
        // getAll 的顺序就是「常用语」面板顺序（置顶优先、新的在前），候选也照它给
        dao.rows = listOf(
            phrase("第一条", "a"),
            phrase("第二条", "a"),
            phrase("第三条", "a"),
        )
        PhraseQuickCodeManager.load()
        assertThat(PhraseQuickCodeManager.match("a", limit = 2)).containsExactly("第一条", "第二条").inOrder()
        // 默认上限是 MAX_INJECT
        assertThat(PhraseQuickCodeManager.match("a")).hasSize(3)
    }

    @Test
    fun `默认最多注入三条`() {
        dao.rows = (0 until 5).map { phrase("整句$it", "a") }
        PhraseQuickCodeManager.load()
        assertThat(PhraseQuickCodeManager.match("a")).hasSize(PhraseQuickCodeManager.MAX_INJECT)
    }

    @Test
    fun `load 幂等 只读一次表`() {
        dao.rows = listOf(phrase("我的电话是", "wddh"))
        PhraseQuickCodeManager.load()
        PhraseQuickCodeManager.load()
        assertThat(dao.getAllCalls).isEqualTo(1)
    }

    @Test
    fun `reload 后与表一致`() {
        dao.rows = listOf(phrase("我的电话是", "wddh"))
        PhraseQuickCodeManager.load()
        assertThat(PhraseQuickCodeManager.match("wddh")).isNotEmpty()

        // 用户删掉旧句、加了新句：reload 必须让索引跟上
        dao.rows = listOf(phrase("我的邮箱是", "wdyx"))
        PhraseQuickCodeManager.reload()
        assertThat(PhraseQuickCodeManager.match("wddh")).isEmpty()
        assertThat(PhraseQuickCodeManager.match("wdyx")).containsExactly("我的邮箱是")
        assertThat(dao.getAllCalls).isEqualTo(2)
    }

    @Test
    fun `读表失败时保持空索引且不抛出`() {
        dao.failOnGetAll = true
        PhraseQuickCodeManager.load()
        assertThat(PhraseQuickCodeManager.match("wddh")).isEmpty()
    }

    /** 内存版 `phrase` 表：只实现被测代码用到的 `getAll`，其余按最直白的语义补 */
    private class FakePhraseDao : PhraseDao {

        var rows: List<Phrase> = emptyList()
        var getAllCalls = 0
        var failOnGetAll = false

        override fun getAll(): List<Phrase> {
            getAllCalls++
            if (failOnGetAll) throw IllegalStateException("database is closed")
            return rows
        }

        override fun getPage(limit: Int, offset: Int): List<Phrase> = rows.drop(offset).take(limit)

        override fun query(index: String): List<Phrase> =
            rows.filter { it.qwerty == index || it.t9 == index }

        override fun queryByContent(content: String): Phrase =
            rows.firstOrNull { it.content == content }
                ?: throw NoSuchElementException("no phrase: $content")

        override fun deleteByContent(content: String) {
            rows = rows.filterNot { it.content == content }
        }

        override fun count(): Int = rows.size

        override fun deleteAll() {
            rows = emptyList()
        }

        override fun insert(bean: Phrase) {
            rows = rows.filterNot { it.content == bean.content } + bean
        }

        override fun insertAll(bean: List<Phrase>) {
            bean.forEach { insert(it) }
        }

        override fun insertIgnore(phrases: List<Phrase>) {
            phrases.forEach { incoming ->
                if (rows.none { it.content == incoming.content }) rows = rows + incoming
            }
        }

        override fun delete(bean: Phrase) {
            rows = rows.filterNot { it.content == bean.content }
        }

        override fun update(bean: Phrase) {
            rows = rows.map { if (it.content == bean.content) bean else it }
        }
    }
}
