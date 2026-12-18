package com.whale.ime.userword

import com.whale.ime.engine.schema.T14KeyUtils
import com.whale.ime.engine.schema.T9PinYinUtils
import com.whale.ime.storage.entity.UserWord
import com.whale.ime.vendor.pinyin4j.PinyinHelper
import com.whale.ime.vendor.pinyin4j.format.HanyuPinyinOutputFormat
import com.whale.ime.vendor.pinyin4j.format.HanyuPinyinToneType
import com.whale.ime.vendor.pinyin4j.format.HanyuPinyinVCharType
import java.util.Locale

/** 同一编码下最多保留的词条数 */
private const val MAX_PER_CODE = 8

/** 只给不超过这个长度的词做读音推导：再长就是整句，缩写匹配没有意义 */
private const val MAX_FORM_LENGTH = 8

/** 词组表拼出整词时的音节分隔符（只用于切分，不参与匹配） */
private const val WORD_READING_SEPARATOR = "'"

/**
 * 联想键（已上屏文本的中文尾段）最短长度。
 *
 * 单字也要联想：用户词里有「深圳」，上屏「深」就该给出「圳」。单字的误联想由
 * [UserWordIndex.associate] 的最长后缀优先兜住：只有更长的词边界都命中不了时才落到单字。
 */
private const val MIN_ASSOCIATE_KEY_LENGTH = 1

private val PINYIN_FORMAT = HanyuPinyinOutputFormat().apply {
    toneType = HanyuPinyinToneType.WITHOUT_TONE
    vCharType = HanyuPinyinVCharType.WITH_V
}

/**
 * 用户词库的三套内存索引（**不含 Room**，可脱离数据库与 Android 运行时单测）。
 *
 * 为什么要有内存索引：`CustomEngine.processPhrase()` 在**每一次按键**都会被调用，
 * 而 Room 是 `allowMainThreadQueries()` 打开的；词库上万条时逐次查库会直接卡输入。
 * 因此启动时把启用中的词条全部索引进内存（code -> 前 8 条），查询零 IO。
 *
 * 索引有三套，回答的是三个不同问题：
 * - [index]（编码 -> 词）：**用户当时是按哪串键把这个词教会/加进来的**。等值命中，最快；
 * - [abbrevIndex]（读音 -> 词）：**这个词本身怎么读**。同一个词的合法输入形态是所有音节各自
 *   取「完整拼写 / 词内读音前缀 / 词内读音首字母」的任意组合（`shide` / `shid` / `shd` / `sd` 都对），
 *   只认其中一串就会漏（见 [SyllableForm]、[matchesAbbreviation]）；但**整串输入本身是一个完整
 *   音节**（`chu` / `shu`）时只认完整拼写 —— 否则 `c`+`hu`、`s`+`hu` 拼出的短串会和「出/书」
 *   这类完整拼音撞车，抢走它们的候选首位；
 * - [charIndex]（词文本里出现过的字符 -> 词）：上屏后的联想，与「当时按了哪串键」无关，
 *   并且允许从多字词的**任意位置**继续联想（上屏「肥」可以联想「大肥鱼」后面的「鱼」）。
 *
 * 线程安全由调用方（[UserWordManager]）的锁保证，本类不加锁。
 *
 * [charReadings] / [wordReadings] 做成参数是为了可测性：生产实现读拼音表
 * （`assets/pinyindb`，需要 AssetManager），测试直接注入读音表。
 */
internal class UserWordIndex(
    private val charReadings: (Char) -> List<String> = ::defaultCharReadings,
    private val wordReadings: (String) -> List<String> = ::defaultWordReadings,
    private val maxPerCode: Int = MAX_PER_CODE,
) {

    private val index = HashMap<String, MutableList<UserWord>>()

    /** 拼音首字母 -> 词形。先按输入首字母粗筛，再做音节前缀 DP，避免每次按键全表扫描 */
    private val abbrevIndex = HashMap<Char, MutableList<WordForm>>()

    /**
     * 字符 -> 包含该字符的词条。上屏后的联想允许从词文本的任意位置开始（例如词库有
     * 「大肥鱼」，上屏「肥」要能给出「鱼」），不能只按词首前缀索引；先按联想键的首字粗筛，
     * 再用 `indexOf` 校验完整前缀并截取后续内容。同一个词里重复出现的字只挂一次。
     * 用 Map 而不是 TreeMap：这里只需要按首字拿到候选桶，精确前缀校验交给字符串本身。
     */
    private val charIndex = HashMap<Char, MutableList<UserWord>>()

    /** 单字读音缓存：同一个字会在上万条词里反复出现，读音源只该查一次 */
    private val charPinyinCache = HashMap<Char, List<String>>()

    /**
     * 一个词的读音形态：逐字给出该字的拼写选项（多音字给多个读音）。
     *
     * 为什么需要它：用户词库原先只按「产生它的那串按键」精确匹配，同一个词换一种合法输入就
     * 命中不了 —— 词库里加「是的」时编码自动填成首字母 `sd`，用户打 `shi'd`（规范化后 `shid`）
     * 永远看不到它；自动学习记的是当时的 `shid`，改成全拼 `shide` 又失效。
     * 「按键串」不是词的属性，读音才是，所以缩写匹配按读音做（见 [matchesAbbreviation]）。
     */
    private class WordForm(val word: UserWord, val syllables: List<SyllableForm>)

    /**
     * 单个字的合法拼写形态 —— 缩写匹配的最小单位。
     *
     * - [primary] **词内读音**：这个词里这个字怎么念（词组表优先，`银行` 的「行」是 hang、
     *   `重庆` 的「重」是 chong）。缩写只认它：允许取任意前缀（`yinhan` / `shenzh`），
     *   也允许只取首字母（`yh` / `sz`）；
     * - [spellings] 该字所有读音的完整拼写：全拼永远合法（`yinhang` 的 hang、
     *   「是的」按 `shi'di` 打的 `shid`），但**不允许**缩写。
     *
     * 为什么缩写只认词内读音：拼音表的逐字读音里堆着大量生僻读法（圳 = zhen / quan / chou / huai），
     * 一旦这些读音也能缩写，输入串就能被切到任意位置去凑一个生僻读法 —— `shu` 拆成 `sh`(en) +
     * `hu`(ai)、`sh` 拆成 `s`(hen) + `h`(uai)，都会命中「深圳」把常用短码的候选顶掉。
     * 生僻读音只在「完整拼写」这种强约束下参与匹配，就不会再制造这类误命中。
     */
    private class SyllableForm(
        val primary: String,
        val spellings: Array<String>,
    ) {
        /** 读音索引的粗筛键：任一读音的首字母（全拼可能从生僻读音开始，不能只挂 primary） */
        val firstLetters: String = buildString(spellings.size) {
            spellings.forEach { spelling ->
                if (indexOf(spelling[0]) < 0) append(spelling[0])
            }
        }
    }

    /** 清空全部索引与读音缓存（重新载入 / 清空词库时用） */
    fun clear() {
        index.clear()
        abbrevIndex.clear()
        charIndex.clear()
        charPinyinCache.clear()
    }

    /**
     * 把一个词登记进全部索引。已存在的同 (word, code) 会先被摘掉再按当前状态挂上。
     *
     * [UserWord.enabled] = false 的词不进任何索引：它既不该出现在候选里，
     * 也不该出现在联想里。
     */
    fun put(word: UserWord) {
        aliasKeys(word.code).forEach { key ->
            val list = index.getOrPut(key) { mutableListOf() }
            list.removeAll { it.word == word.word && it.code == word.code }
            if (word.enabled) {
                list.add(word)
                list.sortWith(UserWord.RANK_COMPARATOR)
                while (list.size > maxPerCode) list.removeAt(list.size - 1)
            }
            if (list.isEmpty()) index.remove(key)
        }
        indexForm(word)
        indexWord(word)
    }

    /** 把一个词从全部索引里摘掉 */
    fun remove(word: UserWord) {
        aliasKeys(word.code).forEach { key ->
            val list = index[key] ?: return@forEach
            list.removeAll { it.word == word.word && it.code == word.code }
            if (list.isEmpty()) index.remove(key)
        }
        removeForm(syllablesOf(word.word), word)
        removeWord(word)
    }

    /**
     * 编码到候选词的映射；同一编码下按 权重 > 命中次数 > 更新时间 排序。
     *
     * 两段命中，顺序即优先级：
     * 1. **原样编码**：用户就是按这串键把这个词教会/加进来的（包括九键的按键串别名），
     *    这是最强的信号，排最前；
     * 2. **读音缩写**：`shide` / `shid` / `shd` / `sd` 都能命中同一个词（见 [matchesAbbreviation]）。
     *    这一段的键不是「某一次按键」，而是「词的读音」，所以同一句话怎么打都认。
     *    但**整串是完整音节**时这一段只认完整拼写：`chu`（出/初/除 的全拼）不能被
     *    「传话」的 `c` + `hu` 认领，`shu`（书/数/属 的全拼）同理。
     *
     * @param allowAbbreviation 英文方案下传 false：那里的按键串不是拼音，缩写匹配只会误伤
     */
    fun match(
        rawCode: String,
        limit: Int,
        allowAbbreviation: Boolean = true,
    ): List<String> {
        val code = UserWordCodec.normalizeCode(rawCode)
        if (code.isEmpty() || limit <= 0) return emptyList()
        val words = index[code]
        if (words != null && words.size >= limit) {
            return words.asSequence().map { it.word }.distinct().take(limit).toList()
        }
        val result = LinkedHashSet<String>(limit * 2)
        words?.forEach { result.add(it.word) }
        // 九键的按键串（纯数字）不做读音推导：T9 -> 拼音是多对多的，反推不可靠
        if (allowAbbreviation && result.size < limit &&
            code.length >= 2 && code.all { it in 'a'..'z' }
        ) {
            // 整串本身就是一个合法完整音节（`shu` / `chu` / `xian`）时只认完整拼写：
            // 一个完整音节**不可能**是一条多音节词的简写，允许缩写只会让完整拼音的候选
            // 被无关用户词抢位（见 [matchesAbbreviation] 的「完整音节」一段）。
            val allowShorthand = !T14KeyUtils.isCompleteSyllable(code)
            val bucket = abbrevIndex[code[0]].orEmpty()
            val matched = ArrayList<UserWord>(4)
            for (form in bucket) {
                if (matchesAbbreviation(code, form.syllables, allowShorthand)) matched.add(form.word)
            }
            // 同一首字母下可能有多个词命中，按词条自身的权重/命中次数排
            matched.sortWith(UserWord.RANK_COMPARATOR)
            for (word in matched) {
                if (result.size >= limit) break
                result.add(word.word)
            }
        }
        return result.take(limit)
    }

    /**
     * 由「已上屏文本」联想用户词库里的续写。
     *
     * 例：词库里有「触发频率」，已上屏「触发」→ 返回「频率」；词库里有「大肥鱼」，
     * 已上屏「大」→ 返回「肥鱼」，已上屏「肥」→ 返回「鱼」。
     *
     * 匹配口径是**词文本**而不是编码：上屏后光标前的文字与当时怎么打无关（九键、双拼、
     * 全拼、简拼都可能），只有词本身才是稳定信号。取文本最后一段连续汉字，从最长的
     * 后缀开始试，第一个能命中某条词条**任意位置**的后缀即视为词边界（「我今天触发」先试
     * 「我今天触发」，再试「今天触发」，最后「触发」命中），更短的后缀属于更靠前的
     * 文字，不再往下拆。命中位置之后的词尾才是续写（「大肥鱼」命中词中的「肥」给「鱼」，
     * 命中词尾时没有续写可给）；同一前缀下按词条自身的权重/命中次数排。
     *
     * @param text 光标前的已上屏文本（可以带上更早的内容，函数只认末尾的中文段）
     */
    fun associate(text: String, limit: Int): List<String> {
        if (limit <= 0) return emptyList()
        val tail = associateTail(text)
        if (tail.length < MIN_ASSOCIATE_KEY_LENGTH) return emptyList()
        // 最长后缀优先：start 越小后缀越长
        for (start in 0..tail.length - MIN_ASSOCIATE_KEY_LENGTH) {
            val prefix = tail.substring(start)
            val candidates = charIndex[prefix[0]] ?: continue
            val matched = ArrayList<UserWord>(4)
            for (entry in candidates) {
                val pos = entry.word.indexOf(prefix)
                if (pos < 0) continue
                if (pos + prefix.length >= entry.word.length) continue
                matched.add(entry)
            }
            if (matched.isEmpty()) continue
            // 同一前缀下可能有多个词命中，按词条自身的权重/命中次数排
            matched.sortWith(UserWord.RANK_COMPARATOR)
            val result = LinkedHashSet<String>(limit * 2)
            for (word in matched) {
                if (result.size >= limit) break
                val pos = word.word.indexOf(prefix)
                if (pos < 0) continue
                val suffix = word.word.substring(pos + prefix.length)
                if (suffix.isNotEmpty()) result.add(suffix)
            }
            if (result.isNotEmpty()) return result.toList()
        }
        return emptyList()
    }

    // ---------------------------------------------------------------- 内部登记

    /** 光标前文本的末尾连续汉字段；标点 / 空格 / 英文会把联想键截断 */
    private fun associateTail(text: String): String = text.takeLastWhile { isCjkChar(it) }

    /**
     * 字母编码额外索引九键 / 14 键的按键串，让同一条词在多种方案下都能命中。
     *
     * 含数字的编码（九键学习得到的）不做反向推导：T9 -> 拼音是多对多的，反推不可靠。
     * 14 键的键码本身是大写字母，派生出来与原串相同，`distinct` 会去重。
     */
    private fun aliasKeys(code: String): List<String> {
        if (code.isEmpty() || code.any { it in '0'..'9' }) return listOf(code)
        val t9 = buildString(code.length) { code.forEach { append(T9PinYinUtils.pinyin2T9Key(it)) } }
        val t14 = buildString(code.length) { code.forEach { append(T14KeyUtils.pinyin2KeyChar(it)) } }
        return listOf(code, t9, t14).distinct()
    }

    /** 把一个词登记到「词文本」索引（上屏后的联想用），先摘旧登记再按当前状态挂 */
    private fun indexWord(word: UserWord) {
        removeWord(word)
        if (!word.enabled || word.word.isEmpty()) return
        // 同一个字在一个词里只挂一次（「哈哈」不该在「哈」桶里出现两遍）
        val seen = HashSet<Char>(word.word.length)
        for (c in word.word) {
            if (!seen.add(c)) continue
            charIndex.getOrPut(c) { mutableListOf() }.add(word)
        }
    }

    private fun removeWord(word: UserWord) {
        val seen = HashSet<Char>(word.word.length)
        for (c in word.word) {
            if (!seen.add(c)) continue
            val list = charIndex[c] ?: continue
            list.removeAll { it.word == word.word && it.code == word.code }
            if (list.isEmpty()) charIndex.remove(c)
        }
    }

    // ---------------------------------------------------------------- 读音形态

    /**
     * 把一个词登记到读音索引。先清掉旧登记，再按当前读音重新挂一遍
     * （改词、改权重、启用状态切换都走这条路）。
     */
    private fun indexForm(word: UserWord) {
        // 读音只算一次：同一个词重新 learn（hits 变化）时下面还要按同一套读音摘旧登记
        val syllables = syllablesOf(word.word)
        removeForm(syllables, word)
        if (!word.enabled || syllables.isEmpty()) return
        // 首字是多音字时（重 chong/zhong）各读音的首字母可能不同，每个都要挂一份，
        // 否则另一种读法的输入形态永远粗筛不到这个词。
        for (key in syllables[0].firstLetters) {
            abbrevIndex.getOrPut(key) { mutableListOf() }.add(WordForm(word, syllables))
        }
    }

    private fun removeForm(syllables: List<SyllableForm>, word: UserWord) {
        if (syllables.isEmpty()) return
        for (key in syllables[0].firstLetters) {
            val list = abbrevIndex[key] ?: continue
            list.removeAll { it.word.word == word.word && it.word.code == word.code }
            if (list.isEmpty()) abbrevIndex.remove(key)
        }
    }

    /**
     * 逐字的拼写形态。任何一个字取不到读音就整词放弃（纯英文/数字/符号词条没有缩写形态，
     * 只走编码精确匹配）。
     */
    private fun syllablesOf(word: String): List<SyllableForm> {
        if (word.isEmpty() || word.length > MAX_FORM_LENGTH) return emptyList()
        // 词内读音（词组表优先）：同一个字在不同词里读音不同，缩写必须按词内读音做，
        // 否则「银行」会被当成 yin+xing，`yh` 这种最常见的打法反而命中不了。
        val inWord = wordReadings(word).takeIf { it.size == word.length }
        val out = ArrayList<SyllableForm>(word.length)
        for ((index, c) in word.withIndex()) {
            val readings = charPinyinCache.getOrPut(c) { charReadings(c) }
            if (readings.isEmpty()) return emptyList()
            val primary = inWord?.get(index) ?: readings.first()
            out.add(formOf(primary, readings))
        }
        return out
    }

    /**
     * 词内读音 + 该字全部读音 -> 拼写形态。
     *
     * [primary] 用词内读音，[spellings] 收全部读音并补上词内读音（词组表给的读音不一定是
     * 逐字表里的第一条，例如「银行」的 hang）。
     */
    private fun formOf(primary: String, readings: List<String>): SyllableForm {
        val spellings = if (primary in readings) readings else readings + primary
        return SyllableForm(primary, spellings.toTypedArray())
    }

    /**
     * 输入串是否是该词的一种合法输入形态：把输入切成若干段，第 i 段必须能作为第 i 个
     * [SyllableForm] 的一段拼写，且每段至少一个字母。
     *
     * 一段拼写只有三种合法形态，从强到弱：
     * 1. **完整拼写**：任意读音的全拼（`shide` / `yinhang`(hang) / `chongqing`(chong)）；
     * 2. **词内读音的前缀**：`shenz`(=shen+z) / `shenzh`(=shen+zh) / `niha`(=ni+ha)；
     * 3. **词内读音的首字母**：`shd` / `sd` / `yh`(银=hang) / `cq`(重=chong)。
     *
     * 缩写（2、3）只认词内读音，而不是「任意读音的任意前缀/首字母」：后者会让输入串被切到
     * 任意位置去凑一个生僻读法 —— `shu` = `sh`(en) + `hu`(ai)、`sh` = `s`(hen) + `h`(uai)
     * 都能命中「深圳」（见 [SyllableForm]）。生僻读音只保留「完整拼写」这条强约束。
     *
     * **完整音节**：当 [allowShorthand] = false（整串输入本身就是一个合法完整音节，如
     * `shu` / `chu`）时，只保留第 1 种形态。缩写形态的每一段都可以只取 1~n 个字母，于是
     * 两字词的「首字母 + 前缀」能拼出一个**与完整拼音同形的短串**：
     * `传话`(chuan + hua) 被 `c` + `hu` 凑成 `chu`、`说话`(shuo + hua) 被 `s` + `hu` 凑成
     * `shu`。这些短串本身就是 `出/初/除`、`书/数/属` 的完整拼音，而用户词命中会被注入到
     * 候选最前（见 `CustomEngine.processPhrase`），结果就是「打完整拼音，第一候选变成一条
     * 毫不相关的用户词」。完整音节绝不可能是一条多音节词的简写，放任缩写匹配只有坏处。
     */
    private fun matchesAbbreviation(
        input: String,
        syllables: List<SyllableForm>,
        allowShorthand: Boolean = true,
    ): Boolean {
        if (syllables.isEmpty()) return false
        var minLength = 0
        var maxLength = 0
        for (form in syllables) {
            minLength += 1
            maxLength += maxOf(form.primary.length, form.spellings.maxOf { it.length })
        }
        if (input.length < minLength || input.length > maxLength) return false
        val size = input.length
        var reachable = BooleanArray(size + 1)
        reachable[0] = true
        for (form in syllables) {
            val next = BooleanArray(size + 1)
            var advanced = false
            for (start in 0 until size) {
                if (!reachable[start]) continue
                if (allowShorthand) {
                    // 单字母简拼：只认词内读音的首字母（生僻读法的首字母会拼出「sh 深圳」这种假码）
                    if (input[start] == form.primary[0]) {
                        next[start + 1] = true
                        advanced = true
                    }
                    // 词内读音的任意前缀（含全拼）：只有它值得放宽，见 SyllableForm 的说明
                    val limit = minOf(form.primary.length, size - start)
                    for (length in 2..limit) {
                        if (form.primary.regionMatches(0, input, start, length)) {
                            next[start + length] = true
                            advanced = true
                        }
                    }
                }
                // 所有读音的完整拼写：全拼容错（生僻读音也只走到这里）
                for (spelling in form.spellings) {
                    val length = spelling.length
                    if (length >= 2 && start + length <= size &&
                        spelling.regionMatches(0, input, start, length)
                    ) {
                        next[start + length] = true
                        advanced = true
                    }
                }
            }
            if (!advanced) return false
            reachable = next
        }
        return reachable[size]
    }
}

private fun isCjkChar(c: Char): Boolean =
    c in '\u4e00'..'\u9fff' || c in '\u3400'..'\u4dbf'

/**
 * 单字的全部读音（去声调、小写、只留 a-z）。多音字全部保留：
 * 「的」既可能是 de 也可能是 di，保留两种才能让 `shid` 命中「是的」。
 */
private fun defaultCharReadings(c: Char): List<String> {
    if (!isCjkChar(c)) return emptyList()
    return try {
        PinyinHelper.toHanYuPinyinMulti(c.toString(), PINYIN_FORMAT, ",")
            .split(',')
            .asSequence()
            .map { pinyin -> pinyin.lowercase(Locale.ROOT).filter { it in 'a'..'z' } }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    } catch (_: Throwable) {
        emptyList()
    }
}

/**
 * 整个词按词组表逐个字给出的读音（一个词 N 个字就给 N 条，词组表命中时用词内读法）。
 * 任一字取不到读音（英文、生僻字）就返回空列表，由调用方退回逐字首选读音。
 */
private fun defaultWordReadings(word: String): List<String> {
    if (word.length == 1) return defaultCharReadings(word[0]).take(1)
    val joined = try {
        PinyinHelper.toHanYuPinyinMulti(word, PINYIN_FORMAT, WORD_READING_SEPARATOR)
    } catch (_: Throwable) {
        return emptyList()
    }
    if (joined.isEmpty()) return emptyList()
    return joined.split(WORD_READING_SEPARATOR).map { reading ->
        reading.lowercase(Locale.ROOT).filter { it in 'a'..'z' }
    }.filter { it.isNotEmpty() }
}
