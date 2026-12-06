package com.whale.ime.engine.schema

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 九键键码 <-> 拼音换算。
 *
 * 这张表是手写的 225 条键码、437 个音节，一个错字就会让某个音永远打不出来，
 * 所以用「全表往返」而不是抽样断言：遍历 `pinyinMap` 的每一项，验证
 * `pinyin -> 键码 -> pinyin` 能回到自己。
 *
 * 白盒读取 private 字段是有意为之：表本身没有公开遍历入口，而正确性要求
 * 覆盖每一条（新增音节后不用记得同步改测试）。
 */
class T9PinYinUtilsTest {

    private fun table(): Map<String, List<String>> {
        val field = T9PinYinUtils::class.java.getDeclaredField("pinyinMap")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val raw = field.get(T9PinYinUtils) as Map<String, String>
        return raw.mapValues { (_, value) -> value.split(',') }
    }

    @Test
    fun `表覆盖全部单键与代表多键`() {
        val table = table()
        assertThat(table).hasSize(225)
        // 8 个单键 + 全部 26 个字母都在
        assertThat(table.keys).containsAtLeast("A", "D", "G", "J", "M", "P", "T", "W")
        val covered = table.values.flatten().toSet()
        for (letter in 'a'..'z') {
            assertThat(covered).contains(letter.toString())
        }
        // 3~6 字母的长键码必须存在，否则超长音节（zhuang）打不出来
        assertThat(table.keys).containsAtLeast("AAMG", "GTAMG", "WGTAMG")
    }

    @Test
    fun `每个音节都能由自己的键码反查回来`() {
        val mismatches = mutableListOf<String>()
        table().forEach { (key, syllables) ->
            syllables.forEach { syllable ->
                val actual = T9PinYinUtils.pinyin2Key(syllable)
                if (actual != key) mismatches += "$syllable: 期望 $key，实际 $actual"
            }
        }
        assertThat(mismatches).isEmpty()
    }

    @Test
    fun `键码反查音节包含该键码的全部音节`() {
        val missing = mutableListOf<String>()
        table().forEach { (key, syllables) ->
            val actual = T9PinYinUtils.t9KeyToPinyin(key)
            syllables.forEach { syllable ->
                if (syllable !in actual) missing += "$key -> 缺少 $syllable"
            }
        }
        assertThat(missing).isEmpty()
    }

    @Test
    fun `键码反查按长前缀优先拼接`() {
        // AAG 自身是 bai,cai；前缀 AA 是 ba,ca；A 是 a,b,c
        assertThat(T9PinYinUtils.t9KeyToPinyin("AAG").asList())
            .containsExactly("bai", "cai", "ba", "ca", "a", "b", "c")
            .inOrder()

        assertThat(T9PinYinUtils.t9KeyToPinyin("A").asList())
            .containsExactly("a", "b", "c")
            .inOrder()
    }

    @Test
    fun `超过六个字符的键码串被截断`() {
        val truncated = T9PinYinUtils.t9KeyToPinyin("AAMGAA")
        assertThat(T9PinYinUtils.t9KeyToPinyin("AAMGAAZZ").asList())
            .containsExactlyElementsIn(truncated.asList())
            .inOrder()
        // 截断到 6 位后仍能从 4 位 AAMG(bang/cang) 往下拼满
        assertThat(truncated.asList()).containsAtLeast("bang", "cang", "ban", "bao", "can", "cao")
    }

    @Test
    fun `空输入与非法输入返回空`() {
        // Truth 对数组的 isEmpty() 判据和 List 不一致，统一转 List 再断言
        assertThat(T9PinYinUtils.t9KeyToPinyin(null).asList()).isEmpty()
        assertThat(T9PinYinUtils.t9KeyToPinyin("").asList()).isEmpty()
        assertThat(T9PinYinUtils.t9KeyToPinyin("123").asList()).isEmpty()
        assertThat(T9PinYinUtils.pinyin2Key(null)).isEmpty()
        assertThat(T9PinYinUtils.pinyin2Key("")).isEmpty()
        assertThat(T9PinYinUtils.pinyin2Key("zhangsan")).isEmpty()
    }

    @Test
    fun `拼音字母映射到键位且非字母原样返回`() {
        assertThat(T9PinYinUtils.pinyin2T9Key('a')).isEqualTo('A')
        assertThat(T9PinYinUtils.pinyin2T9Key('c')).isEqualTo('A')
        assertThat(T9PinYinUtils.pinyin2T9Key('z')).isEqualTo('W')
        assertThat(T9PinYinUtils.pinyin2T9Key('1')).isEqualTo('1')
        // 大写键码原样返回：KeyRecordStack 会把已还原的键码再映射一次
        assertThat(T9PinYinUtils.pinyin2T9Key('A')).isEqualTo('A')
    }

    @Test
    fun `组合串渲染段数一致时按候选读音替换`() {
        // 无 comment：直接原样返回
        assertThat(T9PinYinUtils.getT9Composition("ni'hao", "")).isEqualTo("ni'hao")

        // 段数一致：每段取候选读音的前 N 个字符，并保留约定好的末尾分隔符
        assertThat(T9PinYinUtils.getT9Composition("ni'hao", "ni'hao")).isEqualTo("ni'hao'")
        assertThat(T9PinYinUtils.getT9Composition("ni'hao", "nin'hao")).isEqualTo("ni'hao'")
    }

    @Test
    fun `组合串渲染段数不一致时回落原始码小写`() {
        // 纠错/并切让读音段数与按键段数不一致：宁可显示码也不丢输入
        assertThat(T9PinYinUtils.getT9Composition("ni'hao'ma", "nin'hao")).isEqualTo("ni'hao'ma")
        assertThat(T9PinYinUtils.getT9Composition("NI'HAO", "ni'hao'ma")).isEqualTo("ni'hao")
    }
}
