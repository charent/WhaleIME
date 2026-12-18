package com.whale.ime.userword

import com.google.common.truth.Truth.assertThat
import com.whale.ime.storage.entity.UserWord
import org.junit.Test

/**
 * 用户词库的三套内存索引（[UserWordIndex]，不含 Room）。
 *
 * 每条用例都对应被测代码注释里写明的设计约束：
 * - 「按键串不是词的属性，读音才是」→ 同一个词的全拼 / 词内读音前缀 / 首字母任意组合都命中；
 * - 生僻读音只允许完整拼写、不允许缩写 → `shu` 不命中「深圳」；
 * - 原样编码优先于读音缩写，且不重复；
 * - `enabled = false` 的词不进任何索引；
 * - 联想按词文本最长后缀优先，单字最后兜底；
 * - 联想支持多字词从任意位置继续（上屏「肥」能联想「大肥鱼」的「鱼」）。
 *
 * 读音用注入的假表（生产实现读 `assets/pinyindb`，需要 AssetManager），
 * 所以这个文件是纯 JVM 测试，不依赖 Robolectric。
 */
class UserWordIndexTest {

    /** 逐字读音（多音字全给，顺序即「首选读音在前」） */
    private val readings = mapOf(
        '是' to listOf("shi"),
        '十' to listOf("shi"),
        '的' to listOf("de", "di"),
        '深' to listOf("shen"),
        // 圳在拼音表里挂着一堆生僻读法，缩写不许用它们
        '圳' to listOf("zhen", "quan", "chou", "huai"),
        '银' to listOf("yin"),
        '行' to listOf("xing", "hang"),
        '重' to listOf("zhong", "chong"),
        '庆' to listOf("qing"),
        '触' to listOf("chu"),
        '发' to listOf("fa"),
        '频' to listOf("pin"),
        '率' to listOf("lv"),
        '传' to listOf("chuan", "zhuan"),
        '话' to listOf("hua"),
        '说' to listOf("shuo"),
        '书' to listOf("shu"),
        '西' to listOf("xi"),
        '安' to listOf("an"),
    )

    /** 词内读音（词组表优先）；未登记的词回落到逐字首选读音 */
    private val wordReadings = mapOf(
        "是的" to listOf("shi", "de"),
        "深圳" to listOf("shen", "zhen"),
        "银行" to listOf("yin", "hang"),
        "重庆" to listOf("chong", "qing"),
        "触发频率" to listOf("chu", "fa", "pin", "lv"),
    )

    private fun newIndex(maxPerCode: Int = 8) = UserWordIndex(
        charReadings = { readings[it].orEmpty() },
        wordReadings = { wordReadings[it].orEmpty() },
        maxPerCode = maxPerCode,
    )

    @Test
    fun `同一个词的全拼 前缀 简拼都能命中`() {
        val index = newIndex()
        index.put(UserWord("是的", "shid"))
        // 全拼、词内读音前缀、首字母混合，都是同一个词的合法输入形态
        assertThat(index.match("shide", 3)).containsExactly("是的")
        assertThat(index.match("shid", 3)).containsExactly("是的")
        assertThat(index.match("shd", 3)).containsExactly("是的")
        assertThat(index.match("sd", 3)).containsExactly("是的")
        // 用户敲的 `shi'd` 规范化后就是 shid
        assertThat(index.match("shi'd", 3)).containsExactly("是的")
        // 太短（少于音节数）与太长的串都不是合法形态
        assertThat(index.match("s", 3)).isEmpty()
        assertThat(index.match("shidee", 3)).isEmpty()
    }

    @Test
    fun `词内读音优先于逐字首选读音`() {
        val index = newIndex()
        index.put(UserWord("银行", "yinhang"))
        // 词组表给出 yin + hang：yh 命中；逐字首选的 xing 不该被用来缩写
        assertThat(index.match("yh", 3)).containsExactly("银行")
        assertThat(index.match("yinhang", 3)).containsExactly("银行")
        // 生僻/次要读音（xing）只允许完整拼写
        assertThat(index.match("yinxing", 3)).containsExactly("银行")
        assertThat(index.match("yx", 3)).isEmpty()
    }

    @Test
    fun `简拼只认词内读音 不用生僻读法凑码`() {
        val index = newIndex()
        index.put(UserWord("深圳", "shenzhen"))
        // shu 会被切成 sh(en) + u(ai) 之类的生僻读法凑出命中——必须禁止
        assertThat(index.match("shu", 3)).isEmpty()
        assertThat(index.match("sz", 3)).containsExactly("深圳")
        assertThat(index.match("shenzh", 3)).containsExactly("深圳")
        // 生僻读音只走「完整拼写」这条强约束
        assertThat(index.match("shenquan", 3)).containsExactly("深圳")
    }

    @Test
    fun `完整音节不认缩写形态 完整拼音不会被用户词抢位`() {
        val index = newIndex()
        index.put(UserWord("传话", "chuanhhua"))
        index.put(UserWord("说话", "shuohua"))
        // `chu` = 传的 c + 话的 hu、`shu` = 说的 s + 话的 hu：缩写形态拼出来的短串**恰好
        // 是一个完整音节**，而 chu / shu 本身就是 出/初/除、书/数/属 的全拼。用户打完整
        // 拼音时不能被这种用户词顶掉第一候选（见 UserWordIndex#matchesAbbreviation）。
        assertThat(index.match("chu", 3)).isEmpty()
        assertThat(index.match("shu", 3)).isEmpty()
        // 完整拼写照旧命中
        assertThat(index.match("chuanhua", 3)).containsExactly("传话")
        assertThat(index.match("shuohua", 3)).containsExactly("说话")
        // 不是完整音节的缩写形态完全不受影响
        assertThat(index.match("ch", 3)).containsExactly("传话")
        assertThat(index.match("chh", 3)).containsExactly("传话")
        assertThat(index.match("chuanh", 3)).containsExactly("传话")
        assertThat(index.match("shh", 3)).containsExactly("说话")
    }

    @Test
    fun `完整音节仍然按完整拼写命名单字词`() {
        val index = newIndex()
        // 编码与读音无关（学习来的短码），只有读音索引能命中它
        index.put(UserWord("书", "s"))
        assertThat(index.match("shu", 3)).containsExactly("书")
        assertThat(index.match("sh", 3)).containsExactly("书")
    }

    @Test
    fun `完整音节里的全拼容错仍然生效`() {
        val index = newIndex()
        // 编码故意不用 xian：只让读音索引起作用
        index.put(UserWord("西安", "xa"))
        // `xian` 是完整音节，但 xi + an 也是它的完整拼写（两个音节各取全拼），必须命中
        assertThat(index.match("xian", 3)).containsExactly("西安")
    }

    @Test
    fun `九键数字编码不做读音反推`() {
        val index = newIndex()
        index.put(UserWord("是的", "74433"))
        // 原样编码命中
        assertThat(index.match("74433", 3)).containsExactly("是的")
        // 数字编码不参与缩写匹配（T9 -> 拼音是多对多的），也不做前缀命中
        assertThat(index.match("7443", 3)).isEmpty()
        assertThat(index.match("744", 3)).isEmpty()
    }

    @Test
    fun `英文方案下关掉缩写只认原样编码`() {
        val index = newIndex()
        index.put(UserWord("是的", "shid"))
        assertThat(index.match("shid", 3, allowAbbreviation = false)).containsExactly("是的")
        assertThat(index.match("shd", 3, allowAbbreviation = false)).isEmpty()
    }

    @Test
    fun `原样编码优先于读音缩写且不重复`() {
        val index = newIndex()
        index.put(UserWord("是的", "shd"))
        index.put(UserWord("十的", "shid"))
        // 是的：原样编码命中（第一段）；十的：读音缩写命中（第二段）
        assertThat(index.match("shd", 3)).containsExactly("是的", "十的").inOrder()

        // 同一个词在两段里都命中时只出现一次
        val single = newIndex()
        single.put(UserWord("是的", "shd"))
        assertThat(single.match("shd", 3)).containsExactly("是的").inOrder()
    }

    @Test
    fun `同一编码内按权重 命中次数 更新时间排序`() {
        val index = newIndex()
        index.put(UserWord("a", "abc", hits = 3, updatedAt = 100))
        index.put(UserWord("b", "abc", hits = 3, updatedAt = 200))
        index.put(UserWord("c", "abc", hits = 9, updatedAt = 100))
        index.put(UserWord("d", "abc", weight = 7, hits = 0, updatedAt = 0))
        // 权重 > 命中次数 > 更新时间
        assertThat(index.match("abc", 10)).containsExactly("d", "c", "b", "a").inOrder()
    }

    @Test
    fun `同一编码最多保留 8 条`() {
        val index = newIndex()
        (0 until 10).forEach { i -> index.put(UserWord("w$i", "abc", weight = i)) }
        // 权重高的留下，低的两条被挤出
        assertThat(index.match("abc", 20)).hasSize(8)
        assertThat(index.match("abc", 20)).doesNotContain("w0")
        assertThat(index.match("abc", 20)).contains("w9")
    }

    @Test
    fun `停用的词不参与任何索引`() {
        val index = newIndex()
        index.put(UserWord("是的", "shid", enabled = false))
        assertThat(index.match("shid", 3)).isEmpty()
        assertThat(index.match("shd", 3)).isEmpty()
        assertThat(index.associate("是的", 3)).isEmpty()
    }

    @Test
    fun `停用后再启用能重新进索引`() {
        val index = newIndex()
        val word = UserWord("是的", "shid")
        index.put(word.copy(enabled = false))
        assertThat(index.match("shid", 3)).isEmpty()
        // 同一个词条改回启用：先摘旧登记再挂新的
        word.enabled = true
        index.put(word)
        assertThat(index.match("shd", 3)).containsExactly("是的")
        // 词文本索引也重新挂上了（前缀就是整词，没有续写可给）
        assertThat(index.associate("是的", 3)).isEmpty()
    }

    @Test
    fun `联想取最长后缀优先`() {
        val index = newIndex()
        index.put(UserWord("触发频率", "chufapinlv"))
        // 单字兜底的诱饵：若按「发」联想会给出发条
        index.put(UserWord("发条", "fatiao"))
        assertThat(index.associate("我刚触发", 3)).containsExactly("频率")
        assertThat(index.associate("我今天触发", 3)).containsExactly("频率")
    }

    @Test
    fun `联想在长后缀全落空时落到单字`() {
        val index = newIndex()
        index.put(UserWord("深圳", "shenzhen"))
        assertThat(index.associate("深", 3)).containsExactly("圳")
    }

    @Test
    fun `联想支持从多字词的任意位置继续`() {
        val index = newIndex()
        index.put(UserWord("大肥鱼", "dafeiyu"))
        assertThat(index.associate("大", 3)).containsExactly("肥鱼")
        assertThat(index.associate("肥", 3)).containsExactly("鱼")
        assertThat(index.associate("大肥", 3)).containsExactly("鱼")
        assertThat(index.associate("我吃大肥", 3)).containsExactly("鱼")
        // 命中词尾时没有续写可给
        assertThat(index.associate("鱼", 3)).isEmpty()
        assertThat(index.associate("肥鱼", 3)).isEmpty()
    }

    @Test
    fun `词内联想同样按最长后缀优先`() {
        val index = newIndex()
        index.put(UserWord("大肥鱼", "dafeiyu"))
        index.put(UserWord("肥肉", "feirou"))
        // 「大肥」应命中「大肥鱼」的词内位置给出「鱼」，不再落到单字「肥」
        assertThat(index.associate("大肥", 3)).containsExactly("鱼")
    }

    @Test
    fun `同一联想键下词首与词内命中都参与排序`() {
        val index = newIndex()
        index.put(UserWord("大肥鱼", "dafeiyu", weight = 1))
        index.put(UserWord("肥肉", "feirou", weight = 9))
        assertThat(index.associate("肥", 3)).containsExactly("肉", "鱼").inOrder()
    }

    @Test
    fun `联想只认末尾连续中文段`() {
        val index = newIndex()
        index.put(UserWord("深圳", "shenzhen"))
        assertThat(index.associate("", 3)).isEmpty()
        // 空格 / 英文 / 标点把联想键截断
        assertThat(index.associate("abc", 3)).isEmpty()
        assertThat(index.associate("深圳，", 3)).isEmpty()
        assertThat(index.associate("你好 abc", 3)).isEmpty()
        // 前缀就是整词本身时没有续写可给
        assertThat(index.associate("深圳", 3)).isEmpty()
    }

    @Test
    fun `limit 同时约束编码命中与联想`() {
        val index = newIndex()
        index.put(UserWord("是的", "shd"))
        index.put(UserWord("十的", "shid"))
        assertThat(index.match("shd", 1)).hasSize(1)

        val associate = newIndex()
        associate.put(UserWord("深水埗", "shenshuibu"))
        associate.put(UserWord("深圳", "shenzhen"))
        assertThat(associate.associate("深", 1)).hasSize(1)
        assertThat(associate.associate("深", 5)).hasSize(2)
    }

    @Test
    fun `清空后不再命中`() {
        val index = newIndex()
        index.put(UserWord("是的", "shid"))
        index.clear()
        assertThat(index.match("shid", 3)).isEmpty()
        assertThat(index.associate("是", 3)).isEmpty()
    }

    @Test
    fun `移出一个词后其它词仍在`() {
        val index = newIndex()
        val a = UserWord("是的", "shid")
        val b = UserWord("十的", "shid")
        index.put(a)
        index.put(b)
        index.remove(a)
        assertThat(index.match("shid", 3)).containsExactly("十的")
        // 读音索引也摘干净了
        assertThat(index.match("shd", 3)).containsExactly("十的")
    }
}
