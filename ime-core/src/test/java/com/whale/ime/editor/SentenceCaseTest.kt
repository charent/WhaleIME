package com.whale.ime.editor

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 英文输入的两条智能规则。
 *
 * 这两条规则决定了「下一个字母要不要大写」「标点后要不要补空格」，
 * 错了就是用户在微信/邮件里看到的错字，属于高频可感知问题。
 */
class SentenceCaseTest {

    @Test
    fun `句末标点后开启新句子`() {
        for (codePoint in "。！？.!?…".map { it.code }) {
            assertThat(SentenceCase.isTerminator(codePoint)).isTrue()
        }
        // 换行也是句末，且它本身是决定性字符（回看时不能被跳过）
        assertThat(SentenceCase.isTerminator('\n'.code)).isTrue()
        assertThat(SentenceCase.isTerminator('\r'.code)).isTrue()
    }

    @Test
    fun `逗号分号冒号不算句末`() {
        for (codePoint in "，,、;；:：".map { it.code }) {
            assertThat(SentenceCase.isTerminator(codePoint)).isFalse()
        }
        assertThat(SentenceCase.isTerminator('a'.code)).isFalse()
        assertThat(SentenceCase.isTerminator('中'.code)).isFalse()
    }

    @Test
    fun `英文标点集合只含需要补空格的那些`() {
        for (codePoint in ".,!?;:…".map { it.code }) {
            assertThat(SentenceCase.isEnglishPunctuation(codePoint)).isTrue()
        }
        // 中文标点不走这条英文规则
        assertThat(SentenceCase.isEnglishPunctuation('。'.code)).isFalse()
        assertThat(SentenceCase.isEnglishPunctuation('，'.code)).isFalse()
        assertThat(SentenceCase.isEnglishPunctuation('a'.code)).isFalse()
    }

    @Test
    fun `空白与引号括号是中性字符`() {
        assertThat(SentenceCase.isNeutral(' '.code)).isTrue()
        assertThat(SentenceCase.isNeutral('\t'.code)).isTrue()
        assertThat(SentenceCase.isNeutral(0x3000)).isTrue()  // 全角空格
        assertThat(SentenceCase.isNeutral('"'.code)).isTrue()
        assertThat(SentenceCase.isNeutral('“'.code)).isTrue()
        assertThat(SentenceCase.isNeutral('('.code)).isTrue()
        assertThat(SentenceCase.isNeutral('「'.code)).isTrue()
        // 换行不是中性：它决定大小写
        assertThat(SentenceCase.isNeutral('\n'.code)).isFalse()
        assertThat(SentenceCase.isNeutral('a'.code)).isFalse()
        assertThat(SentenceCase.isNeutral('.'.code)).isFalse()
    }

    @Test
    fun `文档开头与句末之后需要大写`() {
        assertThat(SentenceCase.shouldCapitalizeAfter(null)).isTrue()
        assertThat(SentenceCase.shouldCapitalizeAfter('。'.code)).isTrue()
        assertThat(SentenceCase.shouldCapitalizeAfter('\n'.code)).isTrue()
        assertThat(SentenceCase.shouldCapitalizeAfter('，'.code)).isFalse()
        assertThat(SentenceCase.shouldCapitalizeAfter('a'.code)).isFalse()
        assertThat(SentenceCase.shouldCapitalizeAfter('中'.code)).isFalse()
    }

    @Test
    fun `回看时跳过空白与引号括号`() {
        assertThat(SentenceCase.lastDecisiveCodePoint("hello.")).isEqualTo('.'.code)
        // 句号后面跟空格：空格被跳过，但仍以句号为准
        assertThat(SentenceCase.lastDecisiveCodePoint("hello. ")).isEqualTo('.'.code)
        // 引号不改变「上一句说完没有」：末尾的收引号被跳过，决定性字符仍是字母 o
        assertThat(SentenceCase.lastDecisiveCodePoint("\"hello\"")).isEqualTo('o'.code)
        assertThat(SentenceCase.lastDecisiveCodePoint("“hello")).isEqualTo('o'.code)
        // 全是中性字符 → 无法判定
        assertThat(SentenceCase.lastDecisiveCodePoint("  \t\"")).isNull()
        assertThat(SentenceCase.lastDecisiveCodePoint("")).isNull()
    }

    @Test
    fun `首字母大写不改变字符串长度`() {
        assertThat(SentenceCase.capitalizeFirstLetter("hello")).isEqualTo("Hello")
        assertThat(SentenceCase.capitalizeFirstLetter("Hello")).isEqualTo("Hello")
        assertThat(SentenceCase.capitalizeFirstLetter("")).isEqualTo("")
        assertThat(SentenceCase.capitalizeFirstLetter("中文abc")).isEqualTo("中文abc")

        // 长度不变是硬要求：净字符数参与光标位移判定（见 SmartSpacing.consumeOwnCommit），
        // ß / ﬁ 这类会展开成多字符的映射必须被挡住
        for (input in listOf("ßeta", "ﬁle", "ǆungla")) {
            assertThat(SentenceCase.capitalizeFirstLetter(input)).hasLength(input.length)
        }
    }
}
