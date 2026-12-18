package com.whale.ime.userword

import com.whale.ime.preference.USER_DICT_LEARN_HITS_MAX
import com.whale.ime.storage.entity.StagedWord

/**
 * 待学习缓存的滚动窗口命中计算（纯 JVM，可脱离 Room/Android 单测）。
 *
 * 时间戳随命中累计传入，窗口长度/晋升阈值来自设置项：
 * - 早于 `now - windowMs` 的命中不再计入；
 * - 窗口内命中数达到阈值即晋升；
 * - 缓存最多保留 [MAX_STORED_HITS] 个时间戳，避免阈值调高或异常情况下无限增长。
 */
internal object StagedHitPolicy {

    const val MAX_STORED_HITS = USER_DICT_LEARN_HITS_MAX

    fun parse(raw: String): List<Long> {
        if (raw.isEmpty()) return emptyList()
        return raw.split(',').mapNotNull { it.trim().toLongOrNull() }.sorted()
    }

    fun encode(times: List<Long>): String = times.joinToString(",")

    /** 过滤出滚动窗口内仍然有效的时间戳 */
    fun activeTimes(raw: String, now: Long, windowMs: Long): List<Long> {
        val cutoff = now - windowMs
        return parse(raw).filter { it > cutoff && it <= now }
    }

    /**
     * 记录一次候选命中。
     *
     * @param existing 已有缓存行；为 null 表示首次命中
     * @return 更新后的缓存实体以及是否达到晋升阈值
     */
    fun record(
        existing: StagedWord?,
        word: String,
        code: String,
        schema: String,
        now: Long,
        windowMs: Long,
        promoteHits: Int,
    ): StagedHitResult {
        val times = activeTimes(existing?.recentHits.orEmpty(), now, windowMs).toMutableList()
        times.add(now)
        val kept = if (times.size > MAX_STORED_HITS) times.takeLast(MAX_STORED_HITS) else times
        val entity = StagedWord(
            word = word,
            code = code,
            schema = schema,
            hits = kept.size,
            recentHits = encode(kept),
            createdAt = existing?.createdAt ?: now,
            lastSeenAt = now,
        )
        return StagedHitResult(entity, entity.hits >= promoteHits.coerceAtLeast(1))
    }
}

internal data class StagedHitResult(
    val entity: StagedWord,
    val promote: Boolean,
)
