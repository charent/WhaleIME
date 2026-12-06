package com.whale.ime.vendor.expression

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * 表达式求值（EvalEx 转写）。
 *
 * 数字键盘把它当成计算器：每个按键都会触发一次求值，所以既要算对，
 * 也不能在遇到不完整输入（`1+`、`(`）时把异常抛到输入路径上。
 */
class ExpressionTest {

    private fun eval(expression: String): Double = ExpressionBuilder(expression).build().evaluate()

    @Test
    fun `四则运算与优先级`() {
        assertThat(eval("1+2")).isEqualTo(3.0)
        assertThat(eval("2*3+4")).isEqualTo(10.0)
        assertThat(eval("2+3*4")).isEqualTo(14.0)
        assertThat(eval("(2+3)*4")).isEqualTo(20.0)
        assertThat(eval("10/4")).isEqualTo(2.5)
        assertThat(eval("2^3")).isEqualTo(8.0)
        assertThat(eval("-5+2")).isEqualTo(-3.0)
    }

    @Test
    fun `小数与百分号`() {
        assertThat(eval("1.5+1.25")).isEqualTo(2.75)
        // 本 fork 的 % 是一元后缀百分号（x/100），不是取模：
        // 数字键盘上 `7%` 要显示 0.07，而不是被当成取模运算
        assertThat(eval("7%")).isEqualTo(0.07)
        assertThat(eval("50%")).isEqualTo(0.5)
        assertThat(eval("200*10%")).isEqualTo(20.0)
    }

    @Test
    fun `百分号不接受二元写法`() {
        // `7%4` 会被读成「(7%) 4」，RPN 失衡：抛异常而不是算出一个错误的值
        assertThrows(Exception::class.java) { ExpressionBuilder("7%4").build().evaluate() }
    }

    @Test
    fun `内置函数与常量`() {
        assertThat(eval("sqrt(9)")).isEqualTo(3.0)
        assertThat(eval("pow(2,10)")).isEqualTo(1024.0)
        assertThat(eval("abs(-3)")).isEqualTo(3.0)
        assertThat(eval("floor(2.9)")).isEqualTo(2.0)
        assertThat(eval("ceil(2.1)")).isEqualTo(3.0)
        assertThat(eval("pi")).isWithin(1e-9).of(Math.PI)
        assertThat(eval("e")).isWithin(1e-9).of(Math.E)
    }

    @Test
    fun `隐式乘法`() {
        // 输入法键盘没有 × 键，`2(3)`、`2pi` 这类要能算
        assertThat(eval("2(3)")).isEqualTo(6.0)
        assertThat(eval("2pi")).isWithin(1e-9).of(2 * Math.PI)
    }

    @Test
    fun `空表达式直接拒绝`() {
        // 调用方（CustomEngine）在求值前已经判空，这里只锁住「不会静默返回 0」
        assertThrows(IllegalArgumentException::class.java) { ExpressionBuilder(null).build() }
        assertThrows(IllegalArgumentException::class.java) { ExpressionBuilder("   ").build() }
    }

    @Test
    fun `非法字符抛异常而不是返回错误值`() {
        // CustomEngine 用 catch (Exception) 兜底：抛异常是约定，不是崩溃
        assertThrows(Exception::class.java) { eval("1+abc") }
        assertThrows(Exception::class.java) { eval("(1+2") }
    }
}
