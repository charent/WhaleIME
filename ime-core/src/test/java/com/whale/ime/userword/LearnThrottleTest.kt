package com.whale.ime.userword

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 自动学习去抖（[LearnThrottle]）。
 *
 * 为什么要测：`RimeEngine.flushLearning()` 可能因为翻页、反复选词在一次输入里被调多次，
 * 同一条 (词|编码) 连点就会重复累加 hits，把排序顶得比真正常用的词还高。
 *
 * 窗口判定依赖时钟，所以时戳由调用方传入（生产传 `System.currentTimeMillis()`）。
 * `UserWordManager.learn` 的其余部分（写库、容量淘汰）需要 Room + AppPrefs，
 * 由批次 3 的 Robolectric 覆盖。
 */
class LearnThrottleTest {

    @Test
    fun `窗口内重复学习只放行一次`() {
        val throttle = LearnThrottle(windowMs = 2000)
        assertThat(throttle.accept("是的|shid", 1_000)).isTrue()
        assertThat(throttle.accept("是的|shid", 1_001)).isFalse()
        assertThat(throttle.accept("是的|shid", 2_999)).isFalse()
    }

    @Test
    fun `窗口过后重新放行`() {
        val throttle = LearnThrottle(windowMs = 2000)
        assertThat(throttle.accept("是的|shid", 1_000)).isTrue()
        // 恰好落在窗口边界上算过期（`now - last < window` 才拦）
        assertThat(throttle.accept("是的|shid", 3_000)).isTrue()
    }

    @Test
    fun `不同词或不同编码互不影响`() {
        val throttle = LearnThrottle(windowMs = 2000)
        assertThat(throttle.accept("是的|shid", 1_000)).isTrue()
        assertThat(throttle.accept("是的|shide", 1_000)).isTrue()
        assertThat(throttle.accept("十的|shid", 1_000)).isTrue()
    }

    @Test
    fun `默认窗口长度是 2 秒`() {
        val throttle = LearnThrottle()
        assertThat(throttle.accept("是的|shid", 0)).isTrue()
        assertThat(throttle.accept("是的|shid", LEARN_DEBOUNCE_MS - 1)).isFalse()
        assertThat(throttle.accept("是的|shid", LEARN_DEBOUNCE_MS)).isTrue()
    }
}
