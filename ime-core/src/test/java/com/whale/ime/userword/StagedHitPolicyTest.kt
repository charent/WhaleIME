package com.whale.ime.userword

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StagedHitPolicyTest {

    private val day = 24L * 60 * 60 * 1000
    private val windowMs = 30 * day

    @Test
    fun `窗口内达到阈值才晋升`() {
        val first = StagedHitPolicy.record(
            null, "肥鱼", "feiyu", "schema", now = 0L,
            windowMs = windowMs, promoteHits = 3,
        )
        assertThat(first.promote).isFalse()
        assertThat(first.entity.hits).isEqualTo(1)

        val second = StagedHitPolicy.record(
            first.entity, "肥鱼", "feiyu", "schema", now = 10 * day,
            windowMs = windowMs, promoteHits = 3,
        )
        assertThat(second.promote).isFalse()
        assertThat(second.entity.hits).isEqualTo(2)
        assertThat(second.entity.createdAt).isEqualTo(0L)

        val third = StagedHitPolicy.record(
            second.entity, "肥鱼", "feiyu", "schema", now = 20 * day,
            windowMs = windowMs, promoteHits = 3,
        )
        assertThat(third.promote).isTrue()
        assertThat(third.entity.hits).isEqualTo(3)
    }

    @Test
    fun `超出统计窗口的旧命中不再计数`() {
        val first = StagedHitPolicy.record(
            null, "肥鱼", "feiyu", "schema", now = 0L,
            windowMs = windowMs, promoteHits = 3,
        )
        val second = StagedHitPolicy.record(
            first.entity, "肥鱼", "feiyu", "schema", now = 29 * day,
            windowMs = windowMs, promoteHits = 3,
        )
        assertThat(second.entity.hits).isEqualTo(2)
        // 第 31 天时第 0 天那次已超出 30 天窗口，只剩第 29 天与本次
        val third = StagedHitPolicy.record(
            second.entity, "肥鱼", "feiyu", "schema", now = 31 * day,
            windowMs = windowMs, promoteHits = 3,
        )
        assertThat(third.promote).isFalse()
        assertThat(third.entity.hits).isEqualTo(2)
        assertThat(StagedHitPolicy.parse(third.entity.recentHits))
            .containsExactly(29 * day, 31 * day).inOrder()
    }

    @Test
    fun `阈值由参数控制`() {
        val first = StagedHitPolicy.record(
            null, "天气", "tianqi", "schema", now = 1_000L,
            windowMs = windowMs, promoteHits = 2,
        )
        assertThat(first.promote).isFalse()
        val second = StagedHitPolicy.record(
            first.entity, "天气", "tianqi", "schema", now = 2_000L,
            windowMs = windowMs, promoteHits = 2,
        )
        assertThat(second.promote).isTrue()
    }

    @Test
    fun `解析异常时间戳不会崩溃`() {
        assertThat(StagedHitPolicy.parse("bad,,123, 456 ")).containsExactly(123L, 456L).inOrder()
        assertThat(StagedHitPolicy.encode(listOf(10L, 20L))).isEqualTo("10,20")
    }
}
