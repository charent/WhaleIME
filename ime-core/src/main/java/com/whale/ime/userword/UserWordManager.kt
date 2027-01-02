package com.whale.ime.userword

import com.whale.ime.storage.WhaleDatabase
import com.whale.ime.storage.entity.UserWord
import com.whale.ime.preference.AppPrefs
import com.whale.ime.config.SchemaIds
import com.whale.ime.engine.PrivateInput

/**
 * 用户词库的唯一读写入口（持久化编排）。
 *
 * 索引本身在 [UserWordIndex]（不含 Room、可纯 JVM 单测）；本类只负责三件事：
 * 1. 启动时把启用中的词条装进索引（[load]），写操作后同步维护索引；
 * 2. 容量控制（[MAX_WORDS]）与自动学习（[learn]）；
 * 3. 给设置页/备份提供分页查询的直通。
 *
 * 线程安全：所有索引读写都在 [lock] 内进行，索引自身不加锁。
 */
object UserWordManager {

    /** 词库软上限，超出后按「权重低、命中少、更久未用」淘汰自动学习的词 */
    const val MAX_WORDS = 20000

    /** 单次输入最多注入的候选数 */
    const val MAX_INJECT = 3

    /** 上屏后的用户词联想最多给出几条续写候选 */
    const val MAX_ASSOCIATE = 3

    const val MAX_CODE_LENGTH = 24
    private const val MIN_LEARN_WORD_LENGTH = 2
    private const val MAX_LEARN_WORD_LENGTH = 6

    private val lock = Any()

    private val words = UserWordIndex()

    /** `learn` 的去抖窗口：同一条 (词|编码) 在窗口内只记一次 */
    private val learnThrottle = LearnThrottle()

    @Volatile
    private var loaded = false

    @Volatile
    private var total = 0

    private val dao get() = WhaleDatabase.instance.userWordDao()

    enum class SaveResult { OK, EMPTY_WORD, INVALID_CODE, DUPLICATE }

    // ---------------------------------------------------------------- 索引

    /**
     * 后台线程调用：把启用中的词条全部载入内存索引
     */
    fun load() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val rows = dao.getAll().filter { it.enabled }
            words.clear()
            rows.forEach { words.put(it) }
            total = dao.count()
            loaded = true
        }
    }

    fun isLoaded(): Boolean = loaded

    fun reload() {
        synchronized(lock) {
            loaded = false
        }
        load()
    }

    /**
     * 编码到候选词（见 [UserWordIndex.match]）。
     *
     * @param allowAbbreviation 英文方案下传 false：那里的按键串不是拼音，缩写匹配只会误伤
     */
    fun match(
        rawCode: String,
        limit: Int = MAX_INJECT,
        allowAbbreviation: Boolean = true,
    ): List<String> {
        if (!loaded) return emptyList()
        synchronized(lock) {
            return words.match(rawCode, limit, allowAbbreviation)
        }
    }

    /**
     * 由「已上屏文本」联想用户词库里的续写（见 [UserWordIndex.associate]）。
     *
     * @param text 光标前的已上屏文本（可以带上更早的内容，函数只认末尾的中文段）
     */
    fun associate(text: String, limit: Int = MAX_ASSOCIATE): List<String> {
        if (!loaded) return emptyList()
        synchronized(lock) {
            return words.associate(text, limit)
        }
    }

    private fun rebuildIndexLocked() {
        words.clear()
        val rows = dao.getAll().filter { it.enabled }
        rows.forEach { words.put(it) }
        total = dao.count()
    }

    // ---------------------------------------------------------------- 增删改查

    fun add(
        word: String,
        rawCode: String,
        weight: Int = 0,
        source: Int = UserWord.SOURCE_MANUAL,
        schema: String = ""
    ): SaveResult {
        val trimmed = word.trim()
        if (trimmed.isEmpty() || trimmed.length > UserWordCodec.MAX_WORD_LENGTH) return SaveResult.EMPTY_WORD
        val code = UserWordCodec.normalizeCode(rawCode)
        if (code.isEmpty() || code.length > MAX_CODE_LENGTH) return SaveResult.INVALID_CODE
        if (dao.find(trimmed, code) != null) return SaveResult.DUPLICATE

        val entity = UserWord(
            word = trimmed,
            code = code,
            schema = schema,
            source = source,
            hits = 1,
            weight = weight.coerceIn(0, 9999),
        )
        dao.insert(entity)
        synchronized(lock) {
            total = dao.count()
            words.put(entity)
        }
        evictIfNeeded()
        return SaveResult.OK
    }

    /**
     * 修改词条。主键（word + code）变化时等价于「删原记录 + 插新记录」；新主键已存在则判重。
     */
    fun update(
        oldWord: String,
        oldCode: String,
        word: String,
        rawCode: String,
        weight: Int
    ): SaveResult {
        val trimmed = word.trim()
        if (trimmed.isEmpty() || trimmed.length > UserWordCodec.MAX_WORD_LENGTH) return SaveResult.EMPTY_WORD
        val code = UserWordCodec.normalizeCode(rawCode)
        if (code.isEmpty() || code.length > MAX_CODE_LENGTH) return SaveResult.INVALID_CODE

        val old = dao.find(oldWord, oldCode) ?: return SaveResult.EMPTY_WORD
        val keyChanged = old.word != trimmed || old.code != code
        if (keyChanged && dao.find(trimmed, code) != null) return SaveResult.DUPLICATE

        val updated = old.copy(
            word = trimmed,
            code = code,
            weight = weight.coerceIn(0, 9999),
            // 用户确认过的词不再算「学习词」，避免被自动淘汰
            source = UserWord.SOURCE_MANUAL,
            updatedAt = System.currentTimeMillis(),
        )
        dao.deleteByKey(old.word, old.code)
        dao.insert(updated)
        synchronized(lock) {
            words.remove(old)
            words.put(updated)
            total = dao.count()
        }
        return SaveResult.OK
    }

    fun delete(word: String, code: String) {
        val old = dao.find(word, code) ?: return
        dao.deleteByKey(word, code)
        synchronized(lock) {
            words.remove(old)
            total = dao.count()
        }
    }

    fun clearAll() {
        dao.deleteAll()
        synchronized(lock) {
            words.clear()
            total = 0
        }
    }

    fun clearLearned() {
        dao.deleteBySource(UserWord.SOURCE_LEARNED)
        synchronized(lock) { rebuildIndexLocked() }
    }

    fun count(): Int = total

    fun count(keyword: String, source: Int): Int = dao.countQuery(keyword, source)

    fun page(keyword: String, source: Int, limit: Int, offset: Int): List<UserWord> =
        dao.page(keyword, source, limit, offset)

    fun all(): List<UserWord> = dao.getAll()

    // ---------------------------------------------------------------- 自动学习

    /**
     * 记录一次「用户纠正」：输入 code 后选择了 [word]。
     *
     * @param rawCode 本次输入开始时完整的组合串（如 `nihao`、`64426`、双拼的 `nh`）
     * @param word    用户最终选中的词
     * @param schema  当前 Rime 方案 id
     */
    fun learn(rawCode: String, word: String, schema: String) {
        if (PrivateInput.active) return
        if (!AppPrefs.getInstance().input.userDictAutoLearn.getValue()) return

        val code = UserWordCodec.normalizeCode(rawCode)
        val trimmed = word.trim()
        if (!isLearnable(trimmed, code)) return
        if (schema == SchemaIds.SCHEMA_EN || schema == SchemaIds.SCHEMA_ZH_HANDWRITING) return

        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (!learnThrottle.accept("$trimmed|$code", now)) return
        }

        val existing = dao.find(trimmed, code)
        if (existing != null) {
            existing.hits += 1
            existing.updatedAt = now
            dao.update(existing)
            synchronized(lock) { words.put(existing) }
            return
        }

        val entity = UserWord(
            word = trimmed,
            code = code,
            schema = schema,
            source = UserWord.SOURCE_LEARNED,
            hits = 1,
            weight = 0,
        )
        dao.insert(entity)
        synchronized(lock) {
            total = dao.count()
            words.put(entity)
        }
        evictIfNeeded()
    }

    /**
     * 普通上屏学习达到门槛后的晋升入口：写入/累加学习词并立即生效。
     *
     * 与 [learn] 的区别：不走去抖（缓存侧已按独立输入计数），新词初始命中次数取
     * 缓存累计值（≥1），已存在的词条只累加 `hits/updatedAt`，保留其手动来源与权重。
     */
    fun promoteLearned(word: String, rawCode: String, schema: String, learnedHits: Int): Boolean {
        if (PrivateInput.active) return false
        val code = UserWordCodec.normalizeCode(rawCode)
        val trimmed = word.trim()
        if (!isLearnable(trimmed, code)) return false
        if (schema == SchemaIds.SCHEMA_EN || schema == SchemaIds.SCHEMA_ZH_HANDWRITING) return false

        val now = System.currentTimeMillis()
        synchronized(lock) {
            val existing = dao.find(trimmed, code)
            if (existing != null) {
                existing.hits += 1
                existing.updatedAt = now
                dao.update(existing)
                words.put(existing)
            } else {
                val entity = UserWord(
                    word = trimmed,
                    code = code,
                    schema = schema,
                    source = UserWord.SOURCE_LEARNED,
                    hits = learnedHits.coerceAtLeast(1),
                    weight = 0,
                    updatedAt = now,
                )
                dao.insert(entity)
                total = dao.count()
                words.put(entity)
            }
        }
        evictIfNeeded()
        return true
    }

    private fun isLearnable(word: String, code: String): Boolean {
        if (word.isEmpty() || word.length > MAX_LEARN_WORD_LENGTH) return false
        if (code.isEmpty() || code.length > MAX_CODE_LENGTH) return false
        if (word == code) return false
        if (word.any { it.isWhitespace() || it.isISOControl() }) return false
        val cjk = word.count { it in '\u4e00'..'\u9fff' || it in '\u3400'..'\u4dbf' }
        return cjk >= MIN_LEARN_WORD_LENGTH
    }

    private fun evictIfNeeded() {
        synchronized(lock) {
            if (total <= MAX_WORDS) return
            val extra = total - MAX_WORDS
            val weakest = dao.weakestLearned(extra)
            weakest.forEach {
                dao.deleteByKey(it.word, it.code)
                words.remove(it)
            }
            total = dao.count()
        }
    }
}

/**
 * [UserWordManager.learn] 的去抖：同一个 (词|编码) 在 [windowMs] 内只允许落库一次。
 *
 * 为什么要去抖：一次输入结束时 `RimeEngine.flushLearning()` 可能因为翻页 / 反复选词被调用
 * 多次，连点同一个候选就会把同一条词重复累加 hits，把排序顶得比用户真正常用的词还高。
 *
 * 独立成类是为了可测：窗口判定依赖系统时钟，包在 [UserWordManager] 里只能靠 sleep 测。
 */
internal class LearnThrottle(private val windowMs: Long = LEARN_DEBOUNCE_MS) {

    private val recent = HashMap<String, Long>()

    /** @return true 表示这次可以落库；false 表示命中去抖窗口 */
    fun accept(key: String, now: Long): Boolean {
        val last = recent[key]
        if (last != null && now - last < windowMs) return false
        recent[key] = now
        if (recent.size > MAX_ENTRIES) recent.clear()
        return true
    }
}

internal const val LEARN_DEBOUNCE_MS = 2000L

/** 去抖表上限：超过就整体清空（学习记录只是「最近两秒内发生过」，不值得做 LRU） */
private const val MAX_ENTRIES = 512
