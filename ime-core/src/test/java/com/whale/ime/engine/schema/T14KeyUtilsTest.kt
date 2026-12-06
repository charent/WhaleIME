package com.whale.ime.engine.schema

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 14 键键位换算。
 *
 * [T14KeyMap] 由 `gen-t14-algebra.py` 生成，与 schema 的 derive 段一一对应。
 * 这里锁两件事：
 * 1. 414 个音节都能 `音节 -> 键码 -> 音节` 往返（同键多音节允许，比如 `DA` = da/fa）；
 * 2. 生成数据的字符串格式没坏（分隔符、成对长度），否则解析出来是半张表。
 */
class T14KeyUtilsTest {

    private fun syllables(): List<Pair<String, String>> =
        T14KeyMap.SYLLABLES.split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { item ->
                val parts = item.split(' ')
                if (parts.size == 2) parts[0] to parts[1] else null
            }

    @Test
    fun `音节表解析出完整条目`() {
        val parsed = syllables()
        assertThat(parsed).hasSize(414)
        // 每个条目都必须是「音节 键码」且两段都非空
        val bad = T14KeyMap.SYLLABLES.split(';').map { it.trim() }.filter { it.isNotEmpty() }
            .filter { it.split(' ').size != 2 || it.split(' ').any(String::isBlank) }
        assertThat(bad).isEmpty()
        assertThat(parsed.map { it.first }).containsAtLeast("a", "zhuang", "shuang", "biang")
    }

    @Test
    fun `每个音节经键码反查都能回到自己`() {
        val failures = mutableListOf<String>()
        syllables().forEach { (syllable, key) ->
            val forward = T14KeyUtils.pinyin2Key(syllable)
            if (forward != key) failures += "$syllable: 期望键码 $key，实际 $forward"
            val back = T14KeyUtils.keyToPinyin(key)
            if (syllable !in back) failures += "$syllable: 键码 $key 反查不到"
        }
        assertThat(failures).isEmpty()
    }

    @Test
    fun `同一键码的多音节都会返回且有序`() {
        // DA 同时是 da 与 fa
        assertThat(T14KeyUtils.keyToPinyin("DA").asList()).containsAtLeast("da", "fa")
        // 同一键码下按字典序给出，避免候选栏读音顺序漂移
        val da = T14KeyUtils.keyToPinyin("DA").asList()
        assertThat(da.indexOf("da")).isLessThan(da.indexOf("fa"))
    }

    @Test
    fun `键码反查长前缀优先`() {
        // DU 同时是 di 与 du；更长的前缀命中后仍会带上短前缀的音节
        assertThat(T14KeyUtils.keyToPinyin("DU").asList()).containsAtLeast("di", "du")
        assertThat(T14KeyUtils.keyToPinyin(null).asList()).isEmpty()
        assertThat(T14KeyUtils.keyToPinyin("").asList()).isEmpty()
    }

    @Test
    fun `超过六个字符的键码被截断`() {
        assertThat(T14KeyUtils.keyToPinyin("BUAOZZ").asList())
            .containsExactlyElementsIn(T14KeyUtils.keyToPinyin("BUAO").asList())
            .inOrder()
    }

    @Test
    fun `字母到键码的映射覆盖 26 个字母且非小写原样返回`() {
        val raw = T14KeyMap.CHAR_TO_KEY
        assertThat(raw.length % 2).isEqualTo(0)
        val pairs = raw.chunked(2).associate { it[0] to it[1] }
        for (letter in 'a'..'z') {
            assertThat(pairs.keys).contains(letter)
            assertThat(T14KeyUtils.pinyin2KeyChar(letter)).isEqualTo(pairs.getValue(letter))
        }
        // 大写键码、分词符、数字都不该被改写
        assertThat(T14KeyUtils.pinyin2KeyChar('A')).isEqualTo('A')
        assertThat(T14KeyUtils.pinyin2KeyChar('\'')).isEqualTo('\'')
        assertThat(T14KeyUtils.pinyin2KeyChar('1')).isEqualTo('1')
        assertThat(T14KeyUtils.pinyin2Key(null)).isEmpty()
        assertThat(T14KeyUtils.pinyin2Key("")).isEmpty()
    }

    @Test
    fun `模糊音与 v 键规则的 yaml 形态正确`() {
        // 生成形态是 `derive/^ZGA$/ZA/`：首尾锚点都是字面量，正则里必须转义
        val rule = Regex("""derive/\^[A-Z]+\$/[A-Z]+/""")
        assertThat(T14KeyUtils.fuzzyRules).isNotEmpty()
        assertThat(T14KeyUtils.fuzzyRules.filterNot { rule.matches(it) }).isEmpty()
        assertThat(T14KeyUtils.vAsURules).isNotEmpty()
        assertThat(T14KeyUtils.vAsURules.filterNot { rule.matches(it) }).isEmpty()
        // 规则去重：同一条 derive 写两遍会让 librime 的 algebra 列表膨胀
        assertThat(T14KeyUtils.fuzzyRules).containsNoDuplicates()
        assertThat(T14KeyUtils.vAsURules).containsNoDuplicates()
    }

    @Test
    fun `纯大写键码判定`() {
        assertThat(T14KeyUtils.isKeyCode("ABCD")).isTrue()
        assertThat(T14KeyUtils.isKeyCode("ABcD")).isFalse()
        assertThat(T14KeyUtils.isKeyCode("")).isFalse()
        assertThat(T14KeyUtils.isKeyCode("A1")).isFalse()
    }
}
