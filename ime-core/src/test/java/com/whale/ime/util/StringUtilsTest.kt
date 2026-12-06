package com.whale.ime.util

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 字符串工具。
 *
 * [StringUtils.glyphCount] 是候选分桶与单字过滤的判据（一个 emoji 被当成两字词
 * 就会抢到候选栏前面），[StringUtils.isEmojiOnly] 用来识别 Rime 的 emoji 孪生候选，
 * [StringUtils.sbc2dbcCase] 决定符号键上屏的半/全角形态。
 */
class StringUtilsTest {

    @Test
    fun `glyphCount 按可见字符计数`() {
        assertThat(StringUtils.glyphCount(null)).isEqualTo(0)
        assertThat(StringUtils.glyphCount("")).isEqualTo(0)
        assertThat(StringUtils.glyphCount("a")).isEqualTo(1)
        assertThat(StringUtils.glyphCount("中文")).isEqualTo(2)
        // 代理对只算一个
        assertThat(StringUtils.glyphCount("😄")).isEqualTo(1)
        assertThat(StringUtils.glyphCount("中文😄")).isEqualTo(3)
        // 变体选择符不计数
        assertThat(StringUtils.glyphCount("❤️")).isEqualTo(1)
        assertThat(StringUtils.glyphCount("❄️")).isEqualTo(1)
        // 键帽：数字 + VS16 + 组合键帽符，仍是一个可见字符
        assertThat(StringUtils.glyphCount("1️⃣")).isEqualTo(1)
        // 肤色修饰符不计数
        assertThat(StringUtils.glyphCount("👍🏻")).isEqualTo(1)
    }

    @Test
    fun `glyphCount 对 ZWJ 家族序列按可见字形计数`() {
        // 三个人物 + 两个连接符：连接符被跳过，但人物本身各算一个
        assertThat(StringUtils.glyphCount("👨‍👩‍👧")).isEqualTo(3)
    }

    @Test
    fun `isEmojiOnly 只认真 emoji`() {
        assertThat(StringUtils.isEmojiOnly("😄")).isTrue()
        assertThat(StringUtils.isEmojiOnly("❤️")).isTrue()
        assertThat(StringUtils.isEmojiOnly("❄️")).isTrue()
        assertThat(StringUtils.isEmojiOnly("👨‍👩‍👧")).isTrue()
        assertThat(StringUtils.isEmojiOnly("😄😄")).isTrue()

        assertThat(StringUtils.isEmojiOnly(null)).isFalse()
        assertThat(StringUtils.isEmojiOnly("")).isFalse()
        assertThat(StringUtils.isEmojiOnly("a")).isFalse()
        assertThat(StringUtils.isEmojiOnly("中")).isFalse()
        assertThat(StringUtils.isEmojiOnly("😄a")).isFalse()
        // 键盘符号不是 pictograph：宁可漏判也不误判
        assertThat(StringUtils.isEmojiOnly("⌘")).isFalse()
        assertThat(StringUtils.isEmojiOnly("▶")).isFalse()
        // 键帽以数字开头，不是「纯 pictograph」
        assertThat(StringUtils.isEmojiOnly("1️⃣")).isFalse()
    }

    @Test
    fun `全角转半角`() {
        assertThat(StringUtils.sbc2dbcCase(null)).isNull()
        assertThat(StringUtils.sbc2dbcCase("ＡＢＣ１２３")).isEqualTo("ABC123")
        // 全角句号是特例：映射到 U+FF61 而不是 ASCII 的 '.'
        assertThat(StringUtils.sbc2dbcCase("！，。")).isEqualTo("!,｡")
        // 两个特例：全角空格与全角句号
        assertThat(StringUtils.sbc2dbcCase("　")).isEqualTo(" ")
        assertThat(StringUtils.sbc2dbcCase("。")).isEqualTo("｡")
        // 已经是半角或中文的字符不动
        assertThat(StringUtils.sbc2dbcCase("abc中文")).isEqualTo("abc中文")
    }

    @Test
    fun `半角符号判定排除数字与字母`() {
        assertThat(StringUtils.isDBCSymbol("!")).isTrue()
        assertThat(StringUtils.isDBCSymbol(",")).isTrue()
        assertThat(StringUtils.isDBCSymbol(" ")).isTrue()
        assertThat(StringUtils.isDBCSymbol("~")).isTrue()
        assertThat(StringUtils.isDBCSymbol("1")).isFalse()
        assertThat(StringUtils.isDBCSymbol("a")).isFalse()
        assertThat(StringUtils.isDBCSymbol("中")).isFalse()
        assertThat(StringUtils.isDBCSymbol("!!")).isFalse()
        assertThat(StringUtils.isDBCSymbol(null)).isFalse()
        assertThat(StringUtils.isDBCSymbol("")).isFalse()
    }

    @Test
    fun `数字判定不接受空串与多个小数点`() {
        assertThat(StringUtils.isNumber("123")).isTrue()
        assertThat(StringUtils.isNumber("-1.5")).isTrue()
        assertThat(StringUtils.isNumber("+2")).isTrue()
        assertThat(StringUtils.isNumber("")).isFalse()
        assertThat(StringUtils.isNumber("1.2.3")).isFalse()
        assertThat(StringUtils.isNumber("abc")).isFalse()
    }

    @Test
    fun `字母与英文词判定`() {
        assertThat(StringUtils.isLetter("abcXYZ")).isTrue()
        assertThat(StringUtils.isLetter("abc1")).isFalse()
        assertThat(StringUtils.isEnglishWord("hello world")).isTrue()
        assertThat(StringUtils.isEnglishWord("hello world!")).isFalse()
        assertThat(StringUtils.isChineseEnd("你好")).isTrue()
        assertThat(StringUtils.isChineseEnd("你好a")).isFalse()
    }
}
