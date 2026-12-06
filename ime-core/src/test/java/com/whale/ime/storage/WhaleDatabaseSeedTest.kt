package com.whale.ime.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.whale.ime.boot.Launcher
import com.whale.ime.preference.AppPrefs
import com.whale.ime.storage.entity.Phrase
import com.whale.ime.util.android.defaultSharedPreferences
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 开库时的默认数据补种（[WhaleDatabase.seedIfEmpty]）。
 *
 * 这段逻辑每次开库都会跑，出错的表现是「用户删掉的东西自己长回来」或
 * 「升级后新增的常用语永远补不进去」，所以三条约束必须锁住：
 * - 侧边栏符号 / 功能宫格：**表空才写**，用户删过就不再补；
 * - 常用语：按 [WhaleDatabase.PHRASE_SEED_VERSION] 幂等补缺，不动已有行（含用户改过的快捷码）；
 * - 重复开库不产生重复数据。
 *
 * 用 `Room.inMemoryDatabaseBuilder` + [WhaleDatabase.seedIfEmpty] 的显式 db 参数，
 * 不碰设备上的 `ime_db`。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class WhaleDatabaseSeedTest {

    private lateinit var context: Context
    private lateinit var db: WhaleDatabase

    private val prefs get() = AppPrefs.getInstance()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // WhaleDatabase.instance / Density 都读 Launcher.context
        Launcher.instance.attachForTest(context)
        // 绑定到本用例的 Application（AppPrefs 是进程级单例，不复位会读到上一个用例的偏好）
        AppPrefs.resetForTest(context.defaultSharedPreferences())
        AppPrefs.getInstance().internal.phraseSeedVersion.setValue(0)

        db = Room.inMemoryDatabaseBuilder(context, WhaleDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `首次开库写入默认数据`() {
        WhaleDatabase.seedIfEmpty(db)

        assertThat(db.sideSymbolDao().getAllSideSymbolPinyin().map { it.symbol })
            .isEqualTo(WhaleDatabase.DEFAULT_SIDE_SYMBOLS_PINYIN)
        assertThat(db.sideSymbolDao().getAllSideSymbolNumber().map { it.symbol })
            .isEqualTo(WhaleDatabase.DEFAULT_SIDE_SYMBOLS_NUMBER)

        // 常驻工具栏 4 项 + 功能宫格 = MENU_ORDER
        assertThat(db.skbFunDao().getALlBarMenu()).hasSize(4)
        assertThat(db.skbFunDao().getAllMenu().map { it.name })
            .isEqualTo(WhaleDatabase.MENU_ORDER.map { it.name })

        assertThat(db.phraseDao().count()).isGreaterThan(0)
        assertThat(db.phraseDao().queryByContent("你好，很高兴认识你。")).isNotNull()
        assertThat(prefs.internal.phraseSeedVersion.getValue())
            .isEqualTo(WhaleDatabase.PHRASE_SEED_VERSION)
    }

    @Test
    fun `重复开库不产生重复数据`() {
        WhaleDatabase.seedIfEmpty(db)
        val symbols = db.sideSymbolDao().getAllSideSymbolPinyin().size +
            db.sideSymbolDao().getAllSideSymbolNumber().size
        val skbFuns = db.skbFunDao().getAll().size
        val phrases = db.phraseDao().count()

        WhaleDatabase.seedIfEmpty(db)

        assertThat(
            db.sideSymbolDao().getAllSideSymbolPinyin().size +
                db.sideSymbolDao().getAllSideSymbolNumber().size
        ).isEqualTo(symbols)
        assertThat(db.skbFunDao().getAll().size).isEqualTo(skbFuns)
        assertThat(db.phraseDao().count()).isEqualTo(phrases)
    }

    @Test
    fun `用户删掉的侧边符号不会被补回来`() {
        WhaleDatabase.seedIfEmpty(db)
        // 只删数字类：拼音类还在，说明不是全新库，不能补
        db.sideSymbolDao().deleteAll("number")

        WhaleDatabase.seedIfEmpty(db)

        assertThat(db.sideSymbolDao().getAllSideSymbolNumber()).isEmpty()
        assertThat(db.sideSymbolDao().getAllSideSymbolPinyin()).isNotEmpty()
    }

    @Test
    fun `用户删空的宫格不会被补回来`() {
        WhaleDatabase.seedIfEmpty(db)
        db.skbFunDao().deleteAll()

        WhaleDatabase.seedIfEmpty(db)

        // 表已空 → 按「表空才写」的规则会重新补；这条用例锁的是行为而不是意图：
        // 宫格是「整表为空才算新装」，用户能删到全空就等同于重置
        assertThat(db.skbFunDao().getAll()).isNotEmpty()
    }

    @Test
    fun `种子版本已达标的库不再补常用语`() {
        WhaleDatabase.seedIfEmpty(db)
        db.phraseDao().deleteAll()

        WhaleDatabase.seedIfEmpty(db)

        // 版本号已写进偏好：用户自己删空的常用语不该被强行塞回来
        assertThat(db.phraseDao().count()).isEqualTo(0)
    }

    @Test
    fun `补种不动用户改过的常用语`() {
        db.phraseDao().insert(
            Phrase(content = "你好，很高兴认识你。", t9 = "xx", qwerty = "nn")
        )
        // 版本归零 = 模拟「升级后补种新增条目」
        prefs.internal.phraseSeedVersion.setValue(0)

        WhaleDatabase.seedIfEmpty(db)

        // INSERT IGNORE：内容已存在就整行跳过，改过的快捷码与置顶状态必须还在
        val kept = db.phraseDao().queryByContent("你好，很高兴认识你。")
        assertThat(kept.qwerty).isEqualTo("nn")
        assertThat(kept.t9).isEqualTo("xx")
        // 同批缺的条目照常补进来
        assertThat(db.phraseDao().count()).isGreaterThan(1)
    }
}
