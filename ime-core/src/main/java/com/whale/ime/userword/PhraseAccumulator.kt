package com.whale.ime.userword

/**
 * 普通上屏字词的连续上下文拼接器（纯 JVM，可脱离 Room/Android 单测）。
 *
 * 用户分多次输入上屏时，只有相邻且中间没有标点/符号/超时的提交才拼成一个词：
 * `fei → 肥` 之后紧接着 `yu → 鱼` 会产出候选 `肥鱼 / feiyu`。
 *
 * 只保留最近 1~[maxContextTokens] 个 token 参与组合，控制候选数量；
 * 任何非法 token（非纯汉字、长度越界、空编码、超长编码）都会中断上下文。
 */
internal class PhraseAccumulator(
    private val minWordLength: Int = MIN_WORD_LENGTH,
    private val maxWordLength: Int = MAX_WORD_LENGTH,
    private val maxCodeLength: Int = UserWordCodec.MAX_CODE_LENGTH,
    private val maxContextTokens: Int = MAX_CONTEXT_TOKENS,
    private val contextTtlMs: Long = CONTEXT_TTL_MS,
) {

    data class Token(val word: String, val code: String)
    data class Candidate(val word: String, val code: String)

    private val recent = ArrayDeque<Token>()
    private var lastAt = 0L

    fun clear() {
        recent.clear()
        lastAt = 0L
    }

    /**
     * 记录一次正常上屏并通过 [now] 判断上下文是否仍然连续。
     *
     * @return 本次上屏新产生/参与计数的候选词列表（当前 token 本身 ≥2 汉字时也算一个）
     */
    fun observe(word: String, rawCode: String, now: Long): List<Candidate> {
        val trimmed = word.trim()
        val code = UserWordCodec.normalizeCode(rawCode)
        if (!isCjkOnly(trimmed) || trimmed.length !in 1..maxWordLength ||
            code.isEmpty() || code.length > maxCodeLength
        ) {
            clear()
            return emptyList()
        }
        if (lastAt > 0L && now - lastAt > contextTtlMs) clear()

        val result = LinkedHashMap<String, String>()
        if (trimmed.length >= minWordLength) result[trimmed] = code

        var combinedWord = trimmed
        var combinedCode = code
        var usedTokens = 1
        for (i in recent.indices.reversed()) {
            if (usedTokens >= maxContextTokens) break
            val prev = recent[i]
            val nextWord = prev.word + combinedWord
            val nextCode = prev.code + combinedCode
            if (nextWord.length > maxWordLength || nextCode.length > maxCodeLength) break
            combinedWord = nextWord
            combinedCode = nextCode
            usedTokens++
            if (combinedWord.length >= minWordLength && !result.containsKey(combinedWord)) {
                result[combinedWord] = combinedCode
            }
        }

        recent.addLast(Token(trimmed, code))
        while (recent.size > (maxContextTokens - 1).coerceAtLeast(0)) recent.removeFirst()
        lastAt = now
        return result.map { Candidate(it.key, it.value) }
    }

    companion object {
        const val MIN_WORD_LENGTH = 2
        const val MAX_WORD_LENGTH = 6
        const val MAX_CONTEXT_TOKENS = 3
        const val CONTEXT_TTL_MS = 60_000L

        fun isCjkOnly(text: String): Boolean {
            if (text.isEmpty()) return false
            return text.all { it in '\u4e00'..'\u9fff' || it in '\u3400'..'\u4dbf' }
        }
    }
}

/**
 * 把一次提交产生的候选交给暂存策略前的过滤：
 * 当前词已被纠正/分段路径直接学习时跳过它本身，但保留它和上下文拼出的跨次词。
 */
internal fun List<PhraseAccumulator.Candidate>.forStaging(
    currentWord: String,
    skipSelfStage: Boolean,
): List<PhraseAccumulator.Candidate> =
    if (!skipSelfStage) this else filter { it.word != currentWord.trim() }
