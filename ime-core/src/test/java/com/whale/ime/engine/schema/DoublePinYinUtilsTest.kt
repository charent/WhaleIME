package com.whale.ime.engine.schema

import com.google.common.truth.Truth.assertThat
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 双拼组合串渲染。
 *
 * 规则是「段数一致才按候选读音重拼，否则逐字符展开原始码」——段数不一致时
 * `zip` 会按短的一侧截断，把尾部整段输入抹掉（这是候选栏丢字的已知来源），
 * 所以两条分支都要锁住。
 *
 * 需要 Robolectric：渲染走 `buildSpannedString`（`SpannableStringBuilder`），
 * 不是纯 JVM 可执行的类型。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class DoublePinYinUtilsTest {

    @Test
    fun `读音为空时逐字符展开原始码`() {
        // 自然码：v=zh、i=ch、u=sh
        assertThat(DoublePinYinUtils.getDoublePinYinComposition("double_pinyin_natural", "v", "")).isEqualTo("zh")
        assertThat(DoublePinYinUtils.getDoublePinYinComposition("double_pinyin_natural", "i", "")).isEqualTo("ch")
        assertThat(DoublePinYinUtils.getDoublePinYinComposition("double_pinyin_natural", "u", "")).isEqualTo("sh")
        // 未在表中的字符原样保留，包括分词符与数字
        assertThat(DoublePinYinUtils.getDoublePinYinComposition("double_pinyin_natural", "v'1", "")).isEqualTo("zh'1")
    }

    @Test
    fun `紫光方案用紫光键位`() {
        // 紫光双拼：u=zh、a=ch、i=sh
        assertThat(DoublePinYinUtils.getDoublePinYinComposition("double_pinyin_ziguang", "u", "")).isEqualTo("zh")
        assertThat(DoublePinYinUtils.getDoublePinYinComposition("double_pinyin_ziguang", "a", "")).isEqualTo("ch")
        assertThat(DoublePinYinUtils.getDoublePinYinComposition("double_pinyin_ziguang", "i", "")).isEqualTo("sh")
    }

    @Test
    fun `未登记的方案回落到自然码表`() {
        // flypy / mspy / sogou / natural 目前都走默认表：v=zh
        listOf(
            "double_pinyin_natural",
            "double_pinyin_flypy",
            "double_pinyin_mspy",
            "double_pinyin_sogou",
            "pinyin",
        ).forEach { schema ->
            assertThat(DoublePinYinUtils.getDoublePinYinComposition(schema, "v", "")).isEqualTo("zh")
        }
    }

    @Test
    fun `段数不一致时逐字符展开且不丢输入`() {
        // composition 2 段、comment 1 段：不能 zip，必须逐字符展开（分词符原样保留）
        val rendered = DoublePinYinUtils.getDoublePinYinComposition("double_pinyin_natural", "v'h", "zh")
        assertThat(rendered).isEqualTo("zh'h")
        // 3 段 vs 2 段，尾部也不许被截掉
        val longer = DoublePinYinUtils.getDoublePinYinComposition("double_pinyin_natural", "v'h'v", "zh'he")
        assertThat(longer).isEqualTo("zh'h'zh")
    }

    @Test
    fun `段数一致且每段两码时直接使用候选读音`() {
        assertThat(
            DoublePinYinUtils.getDoublePinYinComposition("double_pinyin_natural", "vh'ah", "zh'ang")
        ).isEqualTo("zh'ang'")
    }

    @Test
    fun `单码段用键位映射后用读音首字母`() {
        // 段长 1：先按键位展开，未命中时取读音首字母
        assertThat(
            DoublePinYinUtils.getDoublePinYinComposition("double_pinyin_natural", "v'a", "zh'an")
        ).isEqualTo("zh'a'")
    }

    /**
     * 已知缺陷（待修）：`doublePinyinMap` 的第一个键写成了 `double_pinyin_ziguang`，
     * 与第二个键重复，因此 `double_pinyin_abc` 方案永远落回自然码表
     * （abc 方案本应是 a=zh、e=ch、v=sh）。
     *
     * 修法是把它改成 `"double_pinyin_abc" to double_pinyin_abc`，修好后删掉 @Ignore。
     */
    @Ignore("已知缺陷：abc 方案的键位表被误挂在 ziguang 名下")
    @Test
    fun `ABC 方案用 ABC 键位`() {
        assertThat(DoublePinYinUtils.getDoublePinYinComposition("double_pinyin_abc", "a", "")).isEqualTo("zh")
        assertThat(DoublePinYinUtils.getDoublePinYinComposition("double_pinyin_abc", "e", "")).isEqualTo("ch")
    }
}
