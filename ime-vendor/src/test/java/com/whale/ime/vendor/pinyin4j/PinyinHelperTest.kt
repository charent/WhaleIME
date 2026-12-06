package com.whale.ime.vendor.pinyin4j

import com.google.common.truth.Truth.assertThat
import com.whale.ime.vendor.pinyin4j.format.HanyuPinyinOutputFormat
import com.whale.ime.vendor.pinyin4j.format.HanyuPinyinToneType
import com.whale.ime.vendor.pinyin4j.format.HanyuPinyinVCharType
import org.junit.BeforeClass
import org.junit.Test

/**
 * 拼音表加载与转换。
 *
 * 表本身来自 `ime-native/src/main/assets/pinyindb`（约 570KB），测试通过
 * [ResourceHelper.initFromClasspath] 从 test classpath 读取同一份文件。
 *
 * 这里用的是**真实表**，不是 mock：多音字（银行/重庆）与词组长度的行为
 * 是用户词库缩写匹配的输入，mock 掉就测不到真问题。
 */
class PinyinHelperTest {

    companion object {
        /**
         * 必须在任何 PinyinHelper 调用之前执行：ChineseToPinyinResource 是静态 holder，
         * 第一次构造时就定了数据源，晚了就只能拿到空表。
         */
        @BeforeClass
        @JvmStatic
        fun loadFromClasspath() {
            ResourceHelper.initFromClasspath()
        }
    }

    private val format = HanyuPinyinOutputFormat().apply {
        toneType = HanyuPinyinToneType.WITHOUT_TONE
        vCharType = HanyuPinyinVCharType.WITH_V
    }

    @Test
    fun `汉字取首字母`() {
        assertThat(PinyinHelper.getPinYinHeadChar("银行")).isEqualTo("yh")
        assertThat(PinyinHelper.getPinYinHeadChar("深圳")).isEqualTo("sz")
        assertThat(PinyinHelper.getPinYinHeadChar("我们")).isEqualTo("wm")
    }

    @Test
    fun `多音字取词组内读音`() {
        // 「行」在「银行」里念 hang，不是 xing
        assertThat(PinyinHelper.getPinYinHeadChar("重庆")).isEqualTo("cq")
        assertThat(PinyinHelper.getPinYinHeadChar("重要")).isEqualTo("zy")
        assertThat(PinyinHelper.getPinYinHeadChar("重新")).isEqualTo("cx")
    }

    @Test
    fun `首字母最多取四个`() {
        // 设置搜索与常用语简拼只用到前几个字母，超长没有意义
        val head = PinyinHelper.getPinYinHeadChar("中华人民共和国")
        assertThat(head).hasLength(4)
        assertThat(head).isEqualTo("zhrm")
    }

    @Test
    fun `非汉字原样保留字母丢弃其他字符`() {
        assertThat(PinyinHelper.getPinYinHeadChar("abc")).isEqualTo("abc")
        assertThat(PinyinHelper.getPinYinHeadChar("a你b")).isEqualTo("anb")
        assertThat(PinyinHelper.getPinYinHeadChar("")).isEmpty()
        assertThat(PinyinHelper.getPinYinHeadChar("123")).isEmpty()
    }

    @Test
    fun `整词转拼音`() {
        // 单音版本只在同一字的多个读音之间插分隔符，字与字之间不加：
        // HWEngine 拿它当候选编码（编码本身不能含分隔符）。
        assertThat(PinyinHelper.toHanYuPinyin("中国", format, "'")).isEqualTo("zhongguo")
        assertThat(PinyinHelper.toHanYuPinyin("", format, "'")).isEmpty()

        // 多音版本逐字逐读音输出，字之间一定有分隔符：
        // UserWordManager 靠它按音节切分读音（见 wordReadings）。
        assertThat(PinyinHelper.toHanYuPinyinMulti("中国", format, "'")).isEqualTo("zhong'guo")
        assertThat(PinyinHelper.toHanYuPinyinMulti("银行", format, "'").split("'").first())
            .isEqualTo("yin")
    }

    @Test
    fun `单字多音全部给出`() {
        val pinyins = PinyinHelper.toHanYuPinyinMulti("重", format, "'").split(',')
        assertThat(pinyins).containsAtLeast("chong", "zhong")
        // 多音字结果不能带空项，否则调用方会把它当成一个合法读音
        assertThat(pinyins).doesNotContain("")
    }

    @Test
    fun `声调与 ü 的输出格式生效`() {
        val toneFormat = HanyuPinyinOutputFormat().apply {
            toneType = HanyuPinyinToneType.WITH_TONE_NUMBER
            vCharType = HanyuPinyinVCharType.WITH_U_UNICODE
        }
        assertThat(PinyinHelper.toHanYuPinyin("中", toneFormat, "")).isEqualTo("zhong1")
        val lvFormat = HanyuPinyinOutputFormat().apply {
            toneType = HanyuPinyinToneType.WITHOUT_TONE
            vCharType = HanyuPinyinVCharType.WITH_V
        }
        assertThat(PinyinHelper.toHanYuPinyin("绿", lvFormat, "")).isEqualTo("lv")
    }
}
