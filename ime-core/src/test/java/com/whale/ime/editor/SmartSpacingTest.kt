package com.whale.ime.editor

import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * 中英/中数混输的交界判定与「上一个字符」缓存。
 *
 * 缓存是全局单例，所以每个用例前后都要清空；依赖系统时钟的窗口判定
 * （`consumeOwnCommit` 的超时分支）不在这里测——那需要可替换时钟，属于下一批。
 */
class SmartSpacingTest {

    @Before
    fun setUp() {
        SmartSpacing.invalidate()
    }

    @After
    fun tearDown() {
        SmartSpacing.invalidate()
    }

    @Test
    fun `汉字判定只认汉文字`() {
        assertThat(SmartSpacing.isCjk('中'.code)).isTrue()
        assertThat(SmartSpacing.isCjk('a'.code)).isFalse()
        assertThat(SmartSpacing.isCjk('1'.code)).isFalse()
        // 中文标点是 Common script，不算汉字
        assertThat(SmartSpacing.isCjk('。'.code)).isFalse()
    }

    @Test
    fun `中文与字母数字的交界要补空格`() {
        assertThat(SmartSpacing.boundary('中'.code, 'a'.code)).isEqualTo(SmartSpacing.Boundary.Letter)
        assertThat(SmartSpacing.boundary('a'.code, '中'.code)).isEqualTo(SmartSpacing.Boundary.Letter)
        assertThat(SmartSpacing.boundary('中'.code, '1'.code)).isEqualTo(SmartSpacing.Boundary.Digit)
        assertThat(SmartSpacing.boundary('1'.code, '中'.code)).isEqualTo(SmartSpacing.Boundary.Digit)
    }

    @Test
    fun `同类字符之间不补空格`() {
        assertThat(SmartSpacing.boundary('中'.code, '文'.code)).isNull()
        assertThat(SmartSpacing.boundary('a'.code, 'b'.code)).isNull()
        assertThat(SmartSpacing.boundary('1'.code, '2'.code)).isNull()
        // 字母与数字之间不补：`v2`、`3D` 这类不该被拆开
        assertThat(SmartSpacing.boundary('a'.code, '1'.code)).isNull()
        assertThat(SmartSpacing.boundary('1'.code, 'a'.code)).isNull()
    }

    @Test
    fun `文档开头与空白不参与判定`() {
        assertThat(SmartSpacing.boundary(null, 'a'.code)).isNull()
        assertThat(SmartSpacing.boundary(' '.code, '中'.code)).isNull()
        assertThat(SmartSpacing.boundary('中'.code, ' '.code)).isNull()
        // emoji 既不是字母也不是数字
        assertThat(SmartSpacing.boundary('中'.code, 0x1F604)).isNull()
    }

    @Test
    fun `英文标点后接字母要补空格但接数字不补`() {
        assertThat(SmartSpacing.boundary('.'.code, 'a'.code)).isEqualTo(SmartSpacing.Boundary.EnglishPunct)
        assertThat(SmartSpacing.boundary('!'.code, 'B'.code)).isEqualTo(SmartSpacing.Boundary.EnglishPunct)
        // 小数点：`1.5`、`v2.0`、`No.3` 不能被拆坏
        assertThat(SmartSpacing.boundary('.'.code, '5'.code)).isNull()
    }

    @Test
    fun `取首尾码点按代理对算一个字符`() {
        assertThat(SmartSpacing.firstCodePoint("")).isEqualTo(-1)
        assertThat(SmartSpacing.firstCodePoint("中a")).isEqualTo('中'.code)
        assertThat(SmartSpacing.firstCodePoint("😄a")).isEqualTo(0x1F604)

        SmartSpacing.onCommit("中😄", "中😄", 0)
        assertThat(SmartSpacing.lastCodePointOrNull()).isEqualTo(0x1F604)
    }

    @Test
    fun `缓存未信任时两个末字符都不可用`() {
        SmartSpacing.invalidate()
        assertThat(SmartSpacing.isCacheTrusted()).isFalse()
        assertThat(SmartSpacing.lastCodePointOrNull()).isNull()
        assertThat(SmartSpacing.lastDecisiveCodePointOrNull()).isNull()
    }

    @Test
    fun `回读编辑框后缓存变为可信`() {
        SmartSpacing.restore('中'.code, '.'.code)
        assertThat(SmartSpacing.isCacheTrusted()).isTrue()
        assertThat(SmartSpacing.lastCodePointOrNull()).isEqualTo('中'.code)
        assertThat(SmartSpacing.lastDecisiveCodePointOrNull()).isEqualTo('.'.code)
    }

    @Test
    fun `提交时更新紧邻字符与决定性字符`() {
        SmartSpacing.restore(null, null)
        SmartSpacing.onCommit("中", "中", 0)
        assertThat(SmartSpacing.lastCodePointOrNull()).isEqualTo('中'.code)
        // 汉字是决定性字符
        assertThat(SmartSpacing.lastDecisiveCodePointOrNull()).isEqualTo('中'.code)

        // 纯空白提交不改变决定性字符：自动补的空格不该让「上一句说完没有」失忆
        SmartSpacing.onCommit(" ", " ", 0)
        assertThat(SmartSpacing.lastCodePointOrNull()).isEqualTo(' '.code)
        assertThat(SmartSpacing.lastDecisiveCodePointOrNull()).isEqualTo('中'.code)
    }

    @Test
    fun `缓存不可信时提交不会把它当成文档开头`() {
        SmartSpacing.invalidate()
        SmartSpacing.onCommit("。", "。", 0)
        // lastCodePoint 会更新，但 decisive 仍未知
        assertThat(SmartSpacing.lastCodePointOrNull()).isEqualTo('。'.code)
        assertThat(SmartSpacing.isCacheTrusted()).isFalse()
    }

    @Test
    fun `光标没动时提交拦截恒为真`() {
        SmartSpacing.invalidate()
        // 输入会话开始时的空回调：不能因此判定缓存失效
        assertThat(SmartSpacing.consumeOwnCommit(7, 7)).isTrue()
    }

    @Test
    fun `没有待匹配提交时非零位移判为外部挪动`() {
        SmartSpacing.invalidate()
        assertThat(SmartSpacing.consumeOwnCommit(0, 5)).isFalse()
    }

    // 提交后的位移窗口判定依赖 SystemClock.uptimeMillis()。纯 JVM 下它恒为 0，
    // pendingCommitAt 也是 0，会被当成「没有待匹配提交」，所以这几条用例
    // 必须等 SmartSpacing 引入可替换时钟后（下一批）再补：
    //   onCommit -> consumeOwnCommit(0, 净字符数) == true
    //   onCommit -> consumeOwnCommit(0, 净字符数 + 1) == false
    //   超过 COMMIT_SELECTION_WINDOW_MS 后 == false
}

