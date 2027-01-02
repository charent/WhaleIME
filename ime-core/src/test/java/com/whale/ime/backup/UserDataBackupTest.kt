package com.whale.ime.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.whale.ime.boot.Launcher
import com.whale.ime.preference.AppPrefs
import com.whale.ime.storage.WhaleDatabase
import com.whale.ime.storage.entity.Clipboard
import com.whale.ime.storage.entity.Phrase
import com.whale.ime.storage.entity.StagedWord
import com.whale.ime.storage.entity.UsedSymbol
import com.whale.ime.storage.entity.UserWord
import com.whale.ime.util.android.defaultSharedPreferences
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 用户数据的选择性备份 / 恢复（[UserDataBackup]）。
 *
 * 这是用户唯一的数据出口，出错等于丢数据，所以三条契约都要锁：
 * - 只导出勾选的分类，manifest 的计数要与实际条目一致（导入页靠它展示）；
 * - jsonl 一行一条（`readJsonLines` 逐行解析，多行/prettyPrint 会整条丢掉）；
 * - `OVERWRITE` 先清空再写、`MERGE` 只补缺的（不能把本地改过的行冲掉）。
 *
 * 数据库用内存库经 [UserDataBackup.dbOverride] 注入，不碰设备上的 `ime_db`。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class UserDataBackupTest {

    private lateinit var context: Context
    private lateinit var db: WhaleDatabase

    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Launcher.instance.attachForTest(context)
        AppPrefs.resetForTest(context.defaultSharedPreferences())

        db = Room.inMemoryDatabaseBuilder(context, WhaleDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        UserDataBackup.dbOverride = db
    }

    @After
    fun tearDown() {
        UserDataBackup.dbOverride = null
        db.close()
    }

    private fun word(text: String, code: String, source: Int = UserWord.SOURCE_MANUAL, weight: Int = 0) =
        UserWord(word = text, code = code, source = source, weight = weight)

    private fun stagedWord(
        text: String,
        code: String,
        times: List<Long>,
        schema: String = "t9_pinyin",
    ): StagedWord {
        val sorted = times.sorted()
        return StagedWord(
            word = text,
            code = code,
            schema = schema,
            hits = sorted.size,
            recentHits = sorted.joinToString(","),
            createdAt = sorted.first(),
            lastSeenAt = sorted.last(),
        )
    }

    private fun export(
        categories: Set<String>,
        prefGroups: Set<String> = emptySet(),
    ): Pair<ByteArray, UserDataBackup.Manifest> {
        val out = ByteArrayOutputStream()
        val manifest = UserDataBackup.export(out, categories, prefGroups).getOrThrow()
        return out.toByteArray() to manifest
    }

    private fun entryNames(bytes: ByteArray): List<String> {
        val names = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                names.add(entry.name)
                entry = zip.nextEntry
            }
        }
        return names
    }

    private fun entryText(bytes: ByteArray, name: String): String? {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == name) return zip.readBytes().toString(Charsets.UTF_8)
                entry = zip.nextEntry
            }
        }
        return null
    }

    // ---------------------------------------------------------------- 导出

    @Test
    fun `只导出勾选的分类`() {
        db.userWordDao().insertAll(
            listOf(
                word("手动词", "sdc", UserWord.SOURCE_MANUAL),
                word("学习词", "xxc", UserWord.SOURCE_LEARNED),
            )
        )
        db.phraseDao().insert(Phrase(content = "常用语一", t9 = "1", qwerty = "a"))

        val (bytes, manifest) = export(setOf(BackupCategory.USER_DICT.id))

        assertThat(manifest.format).isEqualTo(UserDataBackup.FORMAT_VERSION)
        assertThat(manifest.categories.keys).containsExactly(BackupCategory.USER_DICT.id)
        assertThat(manifest.categories[BackupCategory.USER_DICT.id]).isEqualTo(1)

        val names = entryNames(bytes)
        assertThat(names).contains("dict/user_word.jsonl")
        assertThat(names).doesNotContain("dict/learned_word.jsonl")
        assertThat(names).doesNotContain("phrase/phrase.jsonl")
        // manifest 必须是第一个 entry：导入前只读它就能展示可恢复内容
        assertThat(names.first()).isEqualTo("manifest.json")
    }

    @Test
    fun `手动词与学习词分开打包`() {
        db.userWordDao().insertAll(
            listOf(
                word("手动词", "sdc", UserWord.SOURCE_MANUAL),
                word("学习词一", "xx1", UserWord.SOURCE_LEARNED),
                word("学习词二", "xx2", UserWord.SOURCE_LEARNED),
            )
        )
        val (bytes, manifest) = export(
            setOf(BackupCategory.USER_DICT.id, BackupCategory.LEARNED_WORDS.id)
        )
        assertThat(manifest.categories[BackupCategory.USER_DICT.id]).isEqualTo(1)
        assertThat(manifest.categories[BackupCategory.LEARNED_WORDS.id]).isEqualTo(2)

        val manual = entryText(bytes, "dict/user_word.jsonl")!!.lines().filter { it.isNotBlank() }
        val learned = entryText(bytes, "dict/learned_word.jsonl")!!.lines().filter { it.isNotBlank() }
        assertThat(manual).hasSize(1)
        assertThat(learned).hasSize(2)
        // 一行一条：每行都能单独反序列化
        manual.forEach { assertThat(json.decodeFromString<UserWord>(it).word).isEqualTo("手动词") }
    }

    @Test
    fun `空分类不进 manifest`() {
        val (_, manifest) = export(setOf(BackupCategory.USER_DICT.id, BackupCategory.CLIPBOARD.id))
        // 两条都是空的：counts 里的 0 会被清掉，导入页才不会展示 0 条的分类
        assertThat(manifest.categories).isEmpty()
    }

    @Test
    fun `inspect 只读 manifest`() {
        db.clipboardDao().insert(Clipboard(content = "复制的内容"))
        val (bytes, manifest) = export(setOf(BackupCategory.CLIPBOARD.id))

        val read = UserDataBackup.inspect(ByteArrayInputStream(bytes)).getOrThrow()
        assertThat(read.categories).isEqualTo(manifest.categories)
        assertThat(read.format).isEqualTo(UserDataBackup.FORMAT_VERSION)
    }

    // ---------------------------------------------------------------- 导入

    @Test
    fun `zip 往返恢复数据`() {
        db.userWordDao().insertAll(
            listOf(
                word("备份词", "bfc", weight = 5),
                word("学习词", "xxc", UserWord.SOURCE_LEARNED),
            )
        )
        db.clipboardDao().insert(Clipboard(content = "剪贴板内容"))
        db.phraseDao().insert(Phrase(content = "常用语", t9 = "cy", qwerty = "cyy"))
        val (bytes, _) = export(
            setOf(
                BackupCategory.USER_DICT.id,
                BackupCategory.LEARNED_WORDS.id,
                BackupCategory.CLIPBOARD.id,
                BackupCategory.PHRASE.id,
            )
        )

        // 模拟换机：目标库清空后恢复
        db.userWordDao().deleteAll()
        db.clipboardDao().deleteAll()
        db.phraseDao().deleteAll()

        val result = UserDataBackup.import(
            ByteArrayInputStream(bytes),
            setOf(
                BackupCategory.USER_DICT.id,
                BackupCategory.LEARNED_WORDS.id,
                BackupCategory.CLIPBOARD.id,
                BackupCategory.PHRASE.id,
            ),
        ).getOrThrow()

        assertThat(result.counts[BackupCategory.USER_DICT.id]).isEqualTo(1)
        assertThat(result.counts[BackupCategory.LEARNED_WORDS.id]).isEqualTo(1)
        assertThat(result.counts[BackupCategory.CLIPBOARD.id]).isEqualTo(1)
        assertThat(result.counts[BackupCategory.PHRASE.id]).isEqualTo(1)
        // 词库/剪贴板/常用语不需要重启
        assertThat(result.needsRestart).isFalse()

        val restored = db.userWordDao().find("备份词", "bfc")!!
        assertThat(restored.weight).isEqualTo(5)
        assertThat(db.clipboardDao().getAll().map { it.content }).containsExactly("剪贴板内容")
        assertThat(db.phraseDao().queryByContent("常用语").qwerty).isEqualTo("cyy")
    }

    @Test
    fun `OVERWRITE 先清空后写入`() {
        db.userWordDao().insert(word("本地词", "bdc"))
        val (bytes, _) = run {
            db.userWordDao().deleteAll()
            db.userWordDao().insert(word("备份词", "bfc"))
            val data = export(setOf(BackupCategory.USER_DICT.id))
            db.userWordDao().deleteAll()
            db.userWordDao().insert(word("本地词", "bdc"))
            data
        }

        UserDataBackup.import(
            ByteArrayInputStream(bytes),
            setOf(BackupCategory.USER_DICT.id),
            mode = UserDataBackup.ImportMode.OVERWRITE,
        ).getOrThrow()

        assertThat(db.userWordDao().find("本地词", "bdc")).isNull()
        assertThat(db.userWordDao().find("备份词", "bfc")).isNotNull()
    }

    @Test
    fun `MERGE 只补缺的条目`() {
        db.userWordDao().insert(word("共同词", "gtc", weight = 9))
        val (bytes, _) = run {
            db.userWordDao().deleteAll()
            db.userWordDao().insertAll(
                listOf(word("共同词", "gtc", weight = 1), word("备份新增", "bfx"))
            )
            val data = export(setOf(BackupCategory.USER_DICT.id))
            db.userWordDao().deleteAll()
            db.userWordDao().insert(word("共同词", "gtc", weight = 9))
            data
        }

        UserDataBackup.import(
            ByteArrayInputStream(bytes),
            setOf(BackupCategory.USER_DICT.id),
            mode = UserDataBackup.ImportMode.MERGE,
        ).getOrThrow()

        // 已存在的词条保持本地权重（用户改过的值不能被备份覆盖）
        assertThat(db.userWordDao().find("共同词", "gtc")!!.weight).isEqualTo(9)
        assertThat(db.userWordDao().find("备份新增", "bfx")).isNotNull()
        assertThat(db.userWordDao().count()).isEqualTo(2)
    }

    @Test
    fun `格式版本比当前新时拒绝导入`() {
        // 手搓一个 format=99 的包：老版本客户端不能按自己的规则解释新格式
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write("""{"format":99,"createdAt":0,"appVersion":"","versionCode":0,"categories":{}}"""
                .toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }

        val result = UserDataBackup.import(
            ByteArrayInputStream(out.toByteArray()),
            setOf(BackupCategory.USER_DICT.id),
        )
        assertThat(result.isFailure).isTrue()
    }

    @Test
    fun `缺少 manifest 的包导入失败`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("dict/user_word.jsonl"))
            zip.write("""{"word":"词","code":"c"}""".toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        assertThat(
            UserDataBackup.import(ByteArrayInputStream(out.toByteArray()), setOf(BackupCategory.USER_DICT.id))
                .isFailure
        ).isTrue()
    }

    // ---------------------------------------------------------------- 待学习缓存

    @Test
    fun `待学习缓存默认勾选并计入统计`() {
        assertThat(BackupCategory.DefaultSelection).contains(BackupCategory.STAGED_WORDS.id)
        val now = System.currentTimeMillis()
        db.stagedWordDao().insert(stagedWord("待学词", "dxc", listOf(now)))
        assertThat(UserDataBackup.stats().stagedWords).isEqualTo(1)
    }

    @Test
    fun `待学习缓存导出并按分类覆盖恢复`() {
        val now = System.currentTimeMillis()
        db.stagedWordDao().insert(
            stagedWord("待学词", "dxc", listOf(now - 1000, now), schema = "t9_pinyin")
        )

        val (bytes, manifest) = export(setOf(BackupCategory.STAGED_WORDS.id))
        assertThat(manifest.categories.keys).containsExactly(BackupCategory.STAGED_WORDS.id)
        assertThat(manifest.categories[BackupCategory.STAGED_WORDS.id]).isEqualTo(1)
        assertThat(entryNames(bytes)).contains("dict/staged_word.jsonl")
        val lines = entryText(bytes, "dict/staged_word.jsonl")!!.lines().filter { it.isNotBlank() }
        assertThat(lines).hasSize(1)
        assertThat(json.decodeFromString<StagedWord>(lines.single()).word).isEqualTo("待学词")

        // 换机：清空后放入另一条本地缓存，OVERWRITE 应清掉它并恢复备份内容
        db.stagedWordDao().deleteAll()
        db.stagedWordDao().insert(stagedWord("本地缓存", "bdc", listOf(now)))

        val result = UserDataBackup.import(
            ByteArrayInputStream(bytes),
            setOf(BackupCategory.STAGED_WORDS.id),
            mode = UserDataBackup.ImportMode.OVERWRITE,
        ).getOrThrow()

        assertThat(result.counts[BackupCategory.STAGED_WORDS.id]).isEqualTo(1)
        assertThat(result.needsRestart).isFalse()
        val restored = db.stagedWordDao().find("待学词")!!
        assertThat(restored.code).isEqualTo("dxc")
        assertThat(restored.schema).isEqualTo("t9_pinyin")
        assertThat(restored.hits).isEqualTo(2)
        assertThat(restored.recentHits).isEqualTo("${now - 1000},$now")
        assertThat(db.stagedWordDao().find("本地缓存")).isNull()
    }

    @Test
    fun `待学习缓存 MERGE 保留本地命中进度`() {
        val now = System.currentTimeMillis()
        val localTimes = listOf(now, now - 1000, now - 2000, now - 3000, now - 4000)
        db.stagedWordDao().insert(stagedWord("共同缓存", "gtc", localTimes))

        val (bytes, _) = run {
            db.stagedWordDao().deleteAll()
            db.stagedWordDao().insertAll(
                listOf(
                    stagedWord("共同缓存", "gtc", listOf(now)),
                    stagedWord("备份新增缓存", "bfx", listOf(now)),
                )
            )
            val data = export(setOf(BackupCategory.STAGED_WORDS.id))
            db.stagedWordDao().deleteAll()
            db.stagedWordDao().insert(stagedWord("共同缓存", "gtc", localTimes))
            data
        }

        val result = UserDataBackup.import(
            ByteArrayInputStream(bytes),
            setOf(BackupCategory.STAGED_WORDS.id),
            mode = UserDataBackup.ImportMode.MERGE,
        ).getOrThrow()

        assertThat(result.counts[BackupCategory.STAGED_WORDS.id]).isEqualTo(1)
        val local = db.stagedWordDao().find("共同缓存")!!
        assertThat(local.hits).isEqualTo(5)
        assertThat(local.code).isEqualTo("gtc")
        assertThat(db.stagedWordDao().find("备份新增缓存")?.code).isEqualTo("bfx")
        assertThat(db.stagedWordDao().count()).isEqualTo(2)
    }

    // ---------------------------------------------------------------- 最近使用

    @Test
    fun `最近使用的表情符号默认勾选并导出恢复`() {
        assertThat(BackupCategory.DefaultSelection).contains(BackupCategory.USED_SYMBOLS.id)
        val now = System.currentTimeMillis()
        db.usedSymbolDao().insertAll(
            listOf(
                UsedSymbol(symbol = "😀", type = "emoji", time = now),
                UsedSymbol(symbol = "！", type = "symbol", time = now - 1000),
            )
        )
        assertThat(UserDataBackup.stats().usedSymbols).isEqualTo(2)

        val (bytes, manifest) = export(setOf(BackupCategory.USED_SYMBOLS.id))
        assertThat(manifest.categories.keys).containsExactly(BackupCategory.USED_SYMBOLS.id)
        assertThat(manifest.categories[BackupCategory.USED_SYMBOLS.id]).isEqualTo(2)
        assertThat(entryNames(bytes)).contains("symbols/used_symbol.jsonl")

        // 换机：清空后放入本地记录，OVERWRITE 应清掉它并恢复备份内容
        db.usedSymbolDao().deleteAll()
        db.usedSymbolDao().insert(UsedSymbol(symbol = "🙂", type = "emoji", time = now))
        val result = UserDataBackup.import(
            ByteArrayInputStream(bytes),
            setOf(BackupCategory.USED_SYMBOLS.id),
            mode = UserDataBackup.ImportMode.OVERWRITE,
        ).getOrThrow()
        assertThat(result.counts[BackupCategory.USED_SYMBOLS.id]).isEqualTo(2)
        assertThat(db.usedSymbolDao().getAllSymbolEmoji().map { it.symbol }).containsExactly("😀")
        assertThat(db.usedSymbolDao().getAllUsedSymbol().map { it.symbol }).containsExactly("！")

        // MERGE 只补缺的，保留本地已有记录
        db.usedSymbolDao().deleteAll()
        db.usedSymbolDao().insert(UsedSymbol(symbol = "🙂", type = "emoji", time = now + 1000))
        val merged = UserDataBackup.import(
            ByteArrayInputStream(bytes),
            setOf(BackupCategory.USED_SYMBOLS.id),
            mode = UserDataBackup.ImportMode.MERGE,
        ).getOrThrow()
        assertThat(merged.counts[BackupCategory.USED_SYMBOLS.id]).isEqualTo(2)
        assertThat(db.usedSymbolDao().getAllSymbolEmoji().map { it.symbol })
            .containsExactly("🙂", "😀")
    }

    // ---------------------------------------------------------------- 设置项

    @Test
    fun `设置项按分组导出并恢复`() {
        val input = AppPrefs.getInstance().input
        input.pinyinFuzzyEnable.setValue(true)
        input.doublePYSchemaMode.setValue(
            com.whale.ime.preference.model.DoublePinyinSchemaMode.ziguang
        )

        val (bytes, manifest) = export(
            setOf(BackupCategory.SETTINGS.id),
            prefGroups = setOf("Input"),
        )
        val groupId = UserDataBackup.PREF_GROUP_PREFIX + "Input"
        assertThat(manifest.categories.keys).contains(groupId)
        assertThat(manifest.categories[groupId]).isAtLeast(2)

        // 改动后恢复：值应该回到导出时的样子，并提示重启（引擎侧配置不会自愈）
        input.pinyinFuzzyEnable.setValue(false)
        input.doublePYSchemaMode.setValue(
            com.whale.ime.preference.model.DoublePinyinSchemaMode.flypy
        )
        val result = UserDataBackup.import(
            ByteArrayInputStream(bytes),
            setOf(BackupCategory.SETTINGS.id),
            prefGroups = setOf("Input"),
        ).getOrThrow()

        assertThat(result.needsRestart).isTrue()
        assertThat(result.counts[groupId]).isAtLeast(2)
        assertThat(input.pinyinFuzzyEnable.getValue()).isTrue()
        assertThat(input.doublePYSchemaMode.getValue())
            .isEqualTo(com.whale.ime.preference.model.DoublePinyinSchemaMode.ziguang)
    }

    @Test
    fun `未勾选的偏好分组不写入`() {
        val keyboard = AppPrefs.getInstance().keyboardSetting
        keyboard.keyboardHeightRatio.setValue(0.42f)
        val (bytes, _) = export(
            setOf(BackupCategory.SETTINGS.id),
            prefGroups = setOf("KeyboardSetting"),
        )

        keyboard.keyboardHeightRatio.setValue(0.3f)
        // 导入时只勾了 Input：KeyboardSetting 的备份内容必须被忽略
        UserDataBackup.import(
            ByteArrayInputStream(bytes),
            setOf(BackupCategory.SETTINGS.id),
            prefGroups = setOf("Input"),
        ).getOrThrow()

        assertThat(keyboard.keyboardHeightRatio.getValue()).isEqualTo(0.3f)
    }
}
