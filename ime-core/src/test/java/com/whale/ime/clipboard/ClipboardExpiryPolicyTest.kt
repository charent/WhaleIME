package com.whale.ime.clipboard

import com.google.common.truth.Truth.assertThat
import com.whale.ime.clipboard.ClipboardExpiryPolicy.Action
import org.junit.Test

/**
 * [ClipboardExpiryPolicy] 的判定表。
 *
 * 这段逻辑决定「系统剪贴板要不要清」，出错的表现只有两种：**该清的没清**（长按还能粘贴）
 * 或 **没到期的被清**（用户刚复制就没了）。所以每种输入组合都锁一条。
 */
class ClipboardExpiryPolicyTest {

    private val duration = 300_000L
    private val now = 1_700_000_000_000L

    private fun action(
        current: String?,
        recorded: Boolean = false,
        recordedExpired: Boolean = false,
        adopted: String? = "",
        adoptedAt: Long = 0L,
    ) = ClipboardExpiryPolicy.action(
        current = current,
        recorded = recorded,
        recordedExpired = recordedExpired,
        adopted = adopted,
        adoptedAt = adoptedAt,
        now = now,
        durationMs = duration,
    )

    @Test
    fun `剪贴板为空时不做任何清空`() {
        assertThat(action(current = null)).isEqualTo(Action.RESET_ADOPTION)
        assertThat(action(current = null, recorded = true, recordedExpired = true))
            .isEqualTo(Action.RESET_ADOPTION)
    }

    @Test
    fun `记录过且已过期时清空`() {
        assertThat(action(current = "a", recorded = true, recordedExpired = true))
            .isEqualTo(Action.CLEAR)
    }

    @Test
    fun `记录过但没到期时不动`() {
        assertThat(action(current = "a", recorded = true, recordedExpired = false))
            .isEqualTo(Action.RESET_ADOPTION)
    }

    @Test
    fun `没记录过的内容第一次看到时收养`() {
        assertThat(action(current = "a")).isEqualTo(Action.ADOPT)
        // 收养记录是别的内容 → 重新收养，时刻跟着当前内容走
        assertThat(action(current = "b", adopted = "a", adoptedAt = now - 1_000))
            .isEqualTo(Action.ADOPT)
    }

    @Test
    fun `收养的内容未到期时不动`() {
        assertThat(action(current = "a", adopted = "a", adoptedAt = now - duration + 1))
            .isEqualTo(Action.NOTHING)
        // 时钟回拨（adoptedAt 在未来）也不能提前清
        assertThat(action(current = "a", adopted = "a", adoptedAt = now + 60_000))
            .isEqualTo(Action.NOTHING)
    }

    @Test
    fun `收养的内容到期时清空`() {
        assertThat(action(current = "a", adopted = "a", adoptedAt = now - duration))
            .isEqualTo(Action.CLEAR)
        assertThat(action(current = "a", adopted = "a", adoptedAt = now - duration - 1))
            .isEqualTo(Action.CLEAR)
    }

    @Test
    fun `收养时刻丢失时重新打点而不是直接清空`() {
        assertThat(action(current = "a", adopted = "a", adoptedAt = 0L)).isEqualTo(Action.ADOPT)
        assertThat(action(current = "a", adopted = "a", adoptedAt = -1L)).isEqualTo(Action.ADOPT)
    }
}
