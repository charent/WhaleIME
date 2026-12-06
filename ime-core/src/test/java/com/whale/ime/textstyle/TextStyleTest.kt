package com.whale.ime.textstyle

import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * 花体字（原「火星文」）。
 *
 * 除了开关本身，这里守住两件事：
 * 1. 每种模式的前后缀/连接符是稳定的（用户会在两种模式间来回切，样式漂移很显眼）；
 * 2. 火星文映射表 `simplified`/`mars` 必须等长——它是 `zip` 出来的，
 *    两串长度不一致会让后面所有字的映射整体错位。
 */
class TextStyleTest {

    @Before
    fun setUp() {
        textStyle = TextStyleMode.Disabled
    }

    @After
    fun tearDown() {
        textStyle = TextStyleMode.Disabled
    }

    @Test
    fun `关闭时原样输出`() {
        textStyle = TextStyleMode.Disabled
        assertThat(toTextStyle("你好abc 123")).isEqualTo("你好abc 123")
        assertThat(toTextStyle("")).isEmpty()
    }

    @Test
    fun `各模式的装饰符合约定`() {
        textStyle = TextStyleMode.FlowerVine
        assertThat(toTextStyle("ab")).isEqualTo("ζั͡aั͡bั͡✾")

        textStyle = TextStyleMode.Messy
        assertThat(toTextStyle("ab")).isEqualTo("҉҉҉a҉҉҉b҉҉҉")

        textStyle = TextStyleMode.Germinate
        assertThat(toTextStyle("ab")).isEqualTo("ོaོbོ")

        textStyle = TextStyleMode.Fog
        assertThat(toTextStyle("ab")).isEqualTo("҈҈҈҈a҈҈҈҈b҈҈҈҈")

        textStyle = TextStyleMode.Grass
        assertThat(toTextStyle("ab")).isEqualTo("҈҈҈a҈҈҈b҈҈҈")

        textStyle = TextStyleMode.ProhibitAccess
        assertThat(toTextStyle("ab")).isEqualTo("a⃠b⃠")

        // Wind 没有末尾追加
        textStyle = TextStyleMode.Wind
        assertThat(toTextStyle("ab")).isEqualTo("=͟͟͞͞a=͟͟͞͞b")
    }

    @Test
    fun `火星文逐字映射且长度不变`() {
        textStyle = TextStyleMode.Mars
        assertThat(toTextStyle("abc")).isEqualTo("āｂｃ")
        assertThat(toTextStyle("ABC")).isEqualTo("Ａвс")
        // 汉字按表映射（中 -> 狆）；不在表里的字符原样保留，不能丢字
        assertThat(toTextStyle("中")).isEqualTo("狆")
        assertThat(toTextStyle("😄")).isEqualTo("😄")
        assertThat(toTextStyle("abc中文123")).hasLength("abc中文123".length)
    }

    @Test
    fun `火星文映射表两串等长`() {
        val simplified = privateString("simplified")
        val mars = privateString("mars")
        assertThat(simplified.length).isEqualTo(mars.length)
        // 表必须覆盖 ASCII 字母数字，否则英文/数字打字会原样漏出
        val covered = simplifiedToMarsPreset.keys
        for (c in 'a'..'z') assertThat(covered).contains(c)
        for (c in 'A'..'Z') assertThat(covered).contains(c)
        for (c in '0'..'9') assertThat(covered).contains(c)
    }

    /**
     * `simplified` / `mars` 是 TextStylePreset.kt 的文件级 private val，
     * 编译后落在文件 facade `TextStylePresetKt` 的私有静态字段上。
     */
    private fun privateString(name: String): String {
        val field = Class.forName("com.whale.ime.textstyle.TextStylePresetKt")
            .getDeclaredField(name)
        field.isAccessible = true
        return field.get(null) as String
    }
}
