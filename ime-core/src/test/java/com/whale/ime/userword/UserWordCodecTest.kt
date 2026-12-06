package com.whale.ime.userword

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 用户词条编码规范化。
 *
 * 词库的增删改与设置页编辑框共用这套规则：只保留 a-z0-9，统一小写。
 * 规则一变，已存库的编码与索引会同时失效（查不到自己教过的词）。
 */
class UserWordCodecTest {

    @Test
    fun `编码统一小写`() {
        assertThat(UserWordCodec.normalizeCode("ABC")).isEqualTo("abc")
        assertThat(UserWordCodec.normalizeCode("AbC")).isEqualTo("abc")
    }

    @Test
    fun `编码只保留字母与数字`() {
        // 分隔符、空格、标点、汉字全部剔除（分词的 ' 也不保留）
        assertThat(UserWordCodec.normalizeCode("ni'hao")).isEqualTo("nihao")
        assertThat(UserWordCodec.normalizeCode("ni hao")).isEqualTo("nihao")
        assertThat(UserWordCodec.normalizeCode("ni-hao_1")).isEqualTo("nihao1")
        assertThat(UserWordCodec.normalizeCode("你好abc")).isEqualTo("abc")
        assertThat(UserWordCodec.normalizeCode("123")).isEqualTo("123")
    }

    @Test
    fun `空与纯非法输入归一为空串`() {
        assertThat(UserWordCodec.normalizeCode("")).isEmpty()
        assertThat(UserWordCodec.normalizeCode("你好")).isEmpty()
        assertThat(UserWordCodec.normalizeCode(" .,")).isEmpty()
    }

    @Test
    fun `长度上限是规则的一部分`() {
        // 常量被设置页与存储层共用，改动会让历史数据超限
        assertThat(UserWordCodec.MAX_WORD_LENGTH).isEqualTo(20)
        assertThat(UserWordCodec.MAX_CODE_LENGTH).isEqualTo(24)
    }
}
