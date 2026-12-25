package com.whale.ime.userword

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PhraseAccumulatorTest {

    private fun candidateMap(now: Long, vararg tokens: Pair<String, String>, accumulator: PhraseAccumulator = PhraseAccumulator()): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        var t = now
        tokens.forEach { (word, code) ->
            accumulator.observe(word, code, t).forEach { result[it.word] = it.code }
            t += 1_000
        }
        return result
    }

    @Test
    fun `连续两次上屏拼出跨次词`() {
        val acc = PhraseAccumulator()
        assertThat(acc.observe("肥", "fei", 1_000)).isEmpty()
        val picked = acc.observe("鱼", "yu", 2_000)
        assertThat(picked.map { it.word to it.code })
            .containsExactly("肥鱼" to "feiyu")
    }

    @Test
    fun `单次多字词本身可作为候选`() {
        val acc = PhraseAccumulator()
        val picked = acc.observe("天气", "tianqi", 1_000)
        assertThat(picked.map { it.word to it.code })
            .containsExactly("天气" to "tianqi")
    }

    @Test
    fun `连续三个 token 产出后缀组合`() {
        val acc = PhraseAccumulator()
        assertThat(acc.observe("今", "jin", 1_000)).isEmpty()
        assertThat(acc.observe("天", "tian", 2_000).map { it.word })
            .containsExactly("今天")
        val third = acc.observe("气", "qi", 3_000).map { it.word }
        assertThat(third).containsExactly("天气", "今天气").inOrder()
    }

    @Test
    fun `非纯汉字或非法 token 会中断上下文`() {
        val acc = PhraseAccumulator()
        acc.observe("肥", "fei", 1_000)
        assertThat(acc.observe("，", "", 2_000)).isEmpty()
        // 标点后原来的「肥」不再参与拼接：紧接着上屏「鱼」不会得到「肥鱼」
        assertThat(acc.observe("鱼", "yu", 3_000)).isEmpty()
        // 再连续一次可重新建立上下文
        val pair = PhraseAccumulator()
        pair.observe("肥", "fei", 4_000)
        assertThat(pair.observe("鱼", "yu", 5_000).map { it.word }).containsExactly("肥鱼")
    }

    @Test
    fun `超出时间间隔会中断上下文`() {
        val acc = PhraseAccumulator(contextTtlMs = 10_000)
        acc.observe("肥", "fei", 1_000)
        assertThat(acc.observe("鱼", "yu", 12_000)).isEmpty()
    }

    @Test
    fun `拼接结果受词长与编码长度限制`() {
        val acc = PhraseAccumulator(maxWordLength = 4, maxCodeLength = 6)
        acc.observe("肥", "fei", 1_000)
        assertThat(acc.observe("鱼", "yu", 2_000).map { it.word }).containsExactly("肥鱼")
        val longAcc = PhraseAccumulator(maxCodeLength = 5)
        longAcc.observe("肥", "fei", 1_000)
        // fei + yu = feiyu 长度 5，可以；再长就不行
        assertThat(longAcc.observe("鱼", "yu", 2_000).map { it.word }).containsExactly("肥鱼")
        val tooLong = PhraseAccumulator(maxCodeLength = 4)
        tooLong.observe("肥", "fei", 1_000)
        assertThat(tooLong.observe("鱼", "yu", 2_000)).isEmpty()
    }

    @Test
    fun `编码规范化去除分隔符并转小写`() {
        val acc = PhraseAccumulator()
        acc.observe("肥", "FEI'", 1_000)
        assertThat(acc.observe("鱼", "Yu", 2_000).map { it.word to it.code })
            .containsExactly("肥鱼" to "feiyu")
    }

    @Test
    fun `纠正选字仍参与跨次组合且只跳过自身暂存`() {
        val acc = PhraseAccumulator()
        // 「念」「忧」都是纠错选字（直接学习），但上下文不能被截断
        assertThat(acc.observe("念", "nian", 1_000)).isEmpty()
        val combo = acc.observe("忧", "you", 2_000).forStaging("忧", skipSelfStage = true)
        assertThat(combo.map { it.word to it.code })
            .containsExactly("念忧" to "nianyou")

        // 多字词被纠正选中：直接学习过，不再重复暂存自身；与上文组合仍保留
        val multi = acc.observe("天气", "tianqi", 3_000).forStaging("天气", skipSelfStage = true)
        assertThat(multi.map { it.word })
            .containsExactly("忧天气", "念忧天气").inOrder()
    }
}
