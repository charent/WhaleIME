package com.whale.ime.userword

import com.whale.ime.config.SchemaIds
import com.whale.ime.preference.AppPrefs
import com.whale.ime.preference.USER_DICT_LEARN_DAYS_MAX
import com.whale.ime.preference.USER_DICT_LEARN_DAYS_MIN
import com.whale.ime.preference.USER_DICT_LEARN_HITS_MAX
import com.whale.ime.preference.USER_DICT_LEARN_HITS_MIN
import com.whale.ime.preference.USER_DICT_LEARN_MAX_WORDS_MAX
import com.whale.ime.preference.USER_DICT_LEARN_MAX_WORDS_MIN
import com.whale.ime.storage.WhaleDatabase
import com.whale.ime.storage.entity.StagedWord
import com.whale.ime.util.thread.ThreadPoolUtils
import java.util.concurrent.TimeUnit

/**
 * 普通上屏字词的待学习缓存管理器。
 *
 * 流程：
 * 1. 正常上屏（非纠正学习）经 [observeCommit] 进入，按连续上下文拼出候选词（见 [PhraseAccumulator]）；
 * 2. 候选词按滚动窗口累计命中（窗口/阈值/缓存上限来自设置项，见 `InputPrefs`）；
 * 3. 达到阈值后由后台单线程晋升到 `user_word`（走 [UserWordManager.promoteLearned]），
 *    并从 `staged_word` 删除；
 * 4. 超过窗口未再命中的条目由 [load] 与运行期定期清理丢弃；缓存超过上限按命中少、久未用淘汰。
 *
 * 内存里的 [cache] 是实时命中统计的事实来源，Room 写入经单线程合并异步落盘；
 * 设置页查询/操作前调用 [awaitPendingWrites] 保证读到最新结果。
 */
object NormalWordLearningManager {

    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val PURGE_INTERVAL_MS = 60L * 60 * 1000
    private const val EVICT_SLACK = 64

    private val lock = Any()
    private val cache = HashMap<String, StagedWord>()
    private val accumulator = PhraseAccumulator()

    private val pendingUpserts = LinkedHashSet<String>()
    private val pendingDeletes = LinkedHashSet<String>()
    private val pendingPromotions = ArrayList<StagedWord>()
    private var clearRequested = false
    private var purgeRequested = false
    private var writerScheduled = false

    private val writer = ThreadPoolUtils.newSingletonExecutor("NormalWordLearningWriter")

    @Volatile
    private var loaded = false
    private var lastPurgeAt = 0L

    private val dao get() = WhaleDatabase.instance.stagedWordDao()

    private data class LearnConfig(
        val enabled: Boolean,
        val windowMs: Long,
        val promoteHits: Int,
        val maxWords: Int,
    )

    private fun readConfig(): LearnConfig {
        val input = AppPrefs.getInstance().input
        val days = input.userDictLearnWindowDays.getValue()
            .coerceIn(USER_DICT_LEARN_DAYS_MIN, USER_DICT_LEARN_DAYS_MAX)
        val hits = input.userDictLearnPromoteHits.getValue()
            .coerceIn(USER_DICT_LEARN_HITS_MIN, USER_DICT_LEARN_HITS_MAX)
        val maxWords = input.userDictLearnMaxWords.getValue()
            .coerceIn(USER_DICT_LEARN_MAX_WORDS_MIN, USER_DICT_LEARN_MAX_WORDS_MAX)
        return LearnConfig(
            enabled = input.userDictEnable.getValue() && input.userDictNormalLearn.getValue(),
            windowMs = days * DAY_MS,
            promoteHits = hits,
            maxWords = maxWords,
        )
    }

    // ---------------------------------------------------------------- 加载与清理

    /** 启动时后台线程调用：载入缓存表，清理过期条目并修复超过上限的旧数据 */
    fun load() {
        loadFrom(WhaleDatabase.instance)
    }

    private fun loadFrom(db: WhaleDatabase) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val now = System.currentTimeMillis()
            val cfg = readConfig()
            val cutoff = now - cfg.windowMs
            val dbDao = db.stagedWordDao()
            runCatching { dbDao.deleteExpired(cutoff) }
            val rows = runCatching { dbDao.getAll() }.getOrElse { return }
            cache.clear()
            rows.forEach { row ->
                val active = StagedHitPolicy.activeTimes(row.recentHits, now, cfg.windowMs)
                if (active.isEmpty()) {
                    pendingDeletes.add(row.word)
                } else {
                    val updated = row.copy(
                        hits = active.size,
                        recentHits = StagedHitPolicy.encode(active),
                    )
                    cache[row.word] = updated
                    if (updated != row) pendingUpserts.add(row.word)
                }
            }
            trimLocked(cfg.maxWords, allowSlack = false)
            lastPurgeAt = now
            loaded = true
            if (pendingDeletes.isNotEmpty() || pendingUpserts.isNotEmpty()) scheduleWriterLocked()
        }
    }

    /**
     * 阻塞等待已排队的落盘/晋升完成（只能在 IO/测试线程调用）。
     *
     * 备份导出前必须调用，否则只写进内存、尚未落盘的命中统计会缺失。
     */
    fun flushPendingWrites() {
        synchronized(lock) {
            if (clearRequested || purgeRequested || pendingPromotions.isNotEmpty() ||
                pendingDeletes.isNotEmpty() || pendingUpserts.isNotEmpty()
            ) {
                scheduleWriterLocked()
            }
        }
        awaitPendingWrites()
    }

    /**
     * 备份恢复后重建内存缓存（只能在 IO/测试线程调用）。
     *
     * 先丢弃尚未落盘的旧命中与待写队列，再按 [db] 中的 `staged_word` 重新加载，
     * 让导入结果立刻参与后续统计，并按滚动窗口清理过期条目。
     */
    fun reloadFromDb(db: WhaleDatabase = WhaleDatabase.instance) {
        awaitPendingWrites()
        synchronized(lock) {
            cache.clear()
            accumulator.clear()
            pendingUpserts.clear()
            pendingDeletes.clear()
            pendingPromotions.clear()
            clearRequested = false
            purgeRequested = false
            loaded = false
        }
        loadFrom(db)
    }

    // ---------------------------------------------------------------- 上屏采集

    /**
     * 记录一次正常上屏（普通候选、纠正选字或跨次拼接的词）。
     *
     * 设置开关关闭、英文/手写方案、非纯汉字 token 会中断连续上下文且不计入。
     * [skipSelfStage] 为 true 时表示当前词已由纠正/分段路径直接学习，只参与上下文拼接，
     * 不再把当前词本身重复写入待学习缓存。
     */
    fun observeCommit(
        word: String,
        rawCode: String,
        schema: String,
        skipSelfStage: Boolean = false,
    ) {
        val cfg = readConfig()
        if (!cfg.enabled || schema == SchemaIds.SCHEMA_EN || schema == SchemaIds.SCHEMA_ZH_HANDWRITING) {
            breakContext()
            return
        }
        if (!loaded) load()
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (!loaded) return
            val trimmed = word.trim()
            val candidates = accumulator.observe(word, rawCode, now)
                .forStaging(trimmed, skipSelfStage)
            if (candidates.isEmpty()) return
            var changed = false
            for (candidate in candidates) {
                val existing = cache[candidate.word]
                val result = StagedHitPolicy.record(
                    existing = existing,
                    word = candidate.word,
                    code = candidate.code,
                    schema = schema,
                    now = now,
                    windowMs = cfg.windowMs,
                    promoteHits = cfg.promoteHits,
                )
                if (result.promote) {
                    cache.remove(candidate.word)
                    pendingUpserts.remove(candidate.word)
                    pendingDeletes.remove(candidate.word)
                    pendingPromotions.add(result.entity)
                } else {
                    cache[candidate.word] = result.entity
                    pendingDeletes.remove(candidate.word)
                    pendingUpserts.add(candidate.word)
                }
                changed = true
            }
            if (!changed) return
            maybePurgeLocked(now, cfg)
            trimLocked(cfg.maxWords, allowSlack = true)
            scheduleWriterLocked()
        }
    }

    /** 标点/符号/回车/切换输入框/光标跳转/超时等场景中断连续拼接上下文 */
    fun breakContext() {
        synchronized(lock) { accumulator.clear() }
    }

    private fun maybePurgeLocked(now: Long, cfg: LearnConfig) {
        if (now - lastPurgeAt < PURGE_INTERVAL_MS) return
        lastPurgeAt = now
        val expired = cache.values
            .filter { StagedHitPolicy.activeTimes(it.recentHits, now, cfg.windowMs).isEmpty() }
            .map { it.word }
        expired.forEach { word ->
            cache.remove(word)
            pendingUpserts.remove(word)
            pendingDeletes.add(word)
        }
        purgeRequested = true
    }

    private fun trimLocked(maxWords: Int, allowSlack: Boolean) {
        val limit = maxWords + if (allowSlack) EVICT_SLACK else 0
        if (cache.size <= limit) return
        val overflow = cache.size - maxWords
        if (overflow <= 0) return
        val victims = cache.values
            .sortedWith(
                compareBy<StagedWord> { it.hits }
                    .thenBy { it.lastSeenAt }
                    .thenBy { it.createdAt }
            )
            .take(overflow)
        victims.forEach { victim ->
            cache.remove(victim.word)
            pendingUpserts.remove(victim.word)
            pendingDeletes.add(victim.word)
        }
    }

    // ---------------------------------------------------------------- 后台落盘

    private fun scheduleWriterLocked() {
        if (writerScheduled) return
        writerScheduled = true
        writer.execute {
            try {
                while (true) {
                    var clear = false
                    val promotions = ArrayList<StagedWord>()
                    val deletes = ArrayList<String>()
                    val upserts = ArrayList<StagedWord>()
                    var purge = false
                    synchronized(lock) {
                        if (!clearRequested && pendingPromotions.isEmpty() &&
                            pendingDeletes.isEmpty() && pendingUpserts.isEmpty() && !purgeRequested
                        ) {
                            writerScheduled = false
                            return@execute
                        }
                        clear = clearRequested
                        clearRequested = false
                        promotions.addAll(pendingPromotions)
                        pendingPromotions.clear()
                        deletes.addAll(pendingDeletes)
                        pendingDeletes.clear()
                        val words = pendingUpserts.toList()
                        pendingUpserts.clear()
                        words.forEach { word -> cache[word]?.let { upserts.add(it) } }
                        purge = purgeRequested
                        purgeRequested = false
                    }
                    if (clear) runCatching { dao.deleteAll() }
                    // 晋升先于 upsert：晋升删掉暂存行后，若期间同一词又产生新命中，新 upsert 会重新写入
                    promotions.forEach { promoted ->
                        runCatching {
                            dao.deleteByWord(promoted.word)
                            UserWordManager.promoteLearned(
                                promoted.word,
                                promoted.code,
                                promoted.schema,
                                promoted.hits,
                            )
                        }
                    }
                    deletes.forEach { word -> runCatching { dao.deleteByWord(word) } }
                    upserts.forEach { entity -> runCatching { dao.insert(entity) } }
                    if (purge) {
                        val cutoff = System.currentTimeMillis() - readConfig().windowMs
                        runCatching { dao.deleteExpired(cutoff) }
                    }
                }
            } catch (_: Throwable) {
                synchronized(lock) { writerScheduled = false }
            }
        }
    }

    /** 等待已排队的异步落盘/晋升执行完（只能在 IO/测试线程调用） */
    private fun awaitPendingWrites() {
        val future = writer.submit { }
        runCatching { future.get(3, TimeUnit.SECONDS) }
    }

    // ---------------------------------------------------------------- 设置页接口

    private fun purgeExpiredForQuery() {
        if (!loaded) load()
        awaitPendingWrites()
        val cfg = readConfig()
        val now = System.currentTimeMillis()
        runCatching { dao.deleteExpired(now - cfg.windowMs) }
        synchronized(lock) {
            val expired = cache.values
                .filter { StagedHitPolicy.activeTimes(it.recentHits, now, cfg.windowMs).isEmpty() }
                .map { it.word }
            expired.forEach { word ->
                cache.remove(word)
                pendingUpserts.remove(word)
            }
        }
    }

    fun stageCount(keyword: String): Int {
        purgeExpiredForQuery()
        return runCatching { dao.countQuery(keyword) }.getOrDefault(0)
    }

    fun stagePage(keyword: String, limit: Int, offset: Int): List<StagedWord> {
        purgeExpiredForQuery()
        return runCatching { dao.page(keyword, limit, offset) }.getOrDefault(emptyList())
    }

    fun promoteNow(word: String): Boolean {
        synchronized(lock) {
            val entry = cache[word] ?: return false
            cache.remove(word)
            pendingUpserts.remove(word)
            pendingPromotions.add(entry)
            scheduleWriterLocked()
        }
        awaitPendingWrites()
        return true
    }

    fun deleteStaged(word: String) {
        synchronized(lock) {
            cache.remove(word)
            pendingUpserts.remove(word)
            pendingPromotions.removeAll { it.word == word }
            pendingDeletes.add(word)
            scheduleWriterLocked()
        }
        awaitPendingWrites()
    }

    fun clearStaged() {
        synchronized(lock) {
            cache.clear()
            accumulator.clear()
            pendingUpserts.clear()
            pendingDeletes.clear()
            pendingPromotions.clear()
            clearRequested = true
            scheduleWriterLocked()
        }
        awaitPendingWrites()
    }
}
