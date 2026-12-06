package com.whale.ime.emoji

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 表情 / 符号 / 颜文字数据表的完整性。
 *
 * 这些表是手工维护的大块字面量，最容易的破坏方式是粘进一个空串、混入换行、
 * 或者误删一页。渲染端不做 Trim/规范化处理，坏数据会直接出现在键盘上。
 */
class EmojiDataTest {

    @Test
    fun `符号页没有空项与换行`() {
        assertThat(EmojiconData.symbolData.keys).hasSize(16)
        EmojiconData.symbolData.forEach { (page, items) ->
            // recents 页故意为空：由用户使用记录填充
            if (items.isEmpty()) return@forEach
            assertThat(items.filter { it.isBlank() }).isEmpty()
            assertThat(items.filter { it.contains('\n') || it.contains('\r') }).isEmpty()
            // 单项不应带首尾空白（渲染端不 Trim）
            assertThat(items.filter { it != it.trim() }).isEmpty()
        }
    }

    @Test
    fun `符号页除最近使用外都有内容`() {
        EmojiconData.symbolData.forEach { (page, items) ->
            val isRecents = page == EmojiconData.symbolData.keys.first()
            if (isRecents) {
                assertThat(items).isEmpty()
            } else {
                assertThat(items).isNotEmpty()
            }
        }
    }

    @Test
    fun `颜文字分页完整且页内无重复`() {
        val pages = KaomojiData.kaomojiData
        // 10 个语义分类 + 首位的「最近使用」空页
        assertThat(pages).hasSize(11)
        pages.forEach { (page, items) ->
            val isRecents = page == pages.keys.first()
            if (isRecents) {
                assertThat(items).isEmpty()
                return@forEach
            }
            assertThat(items).isNotEmpty()
            assertThat(items.filter { it.isBlank() }).isEmpty()
            assertThat(items.filter { it.contains('\n') || it.contains('\r') }).isEmpty()
            // 生成器保证同一页内不重复；重复会让某一页出现两条一模一样的颜文字
            assertThat(items).containsNoDuplicates()
        }
        // 跨页汇总也不能有空项
        assertThat(pages.values.flatten().filter { it.isBlank() }).isEmpty()
    }
}
