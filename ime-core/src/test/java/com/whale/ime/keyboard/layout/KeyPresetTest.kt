package com.whale.ime.keyboard.layout

import android.view.KeyEvent
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 数字盘上「按字符上屏」的键。
 *
 * 这些键不能交给宿主按物理键翻译：荣耀备忘录会把 `KEYCODE_8` 的按键上屏成空格（0x20），
 * 而同一个键在别的 App 里正常 —— 所以 `ImeService.sendCombinationKeyEvents` 直接
 * `commitText`。这里守住「哪些 keycode 要按文本上屏、上屏的是什么」，
 * 以及退格 / 方向 / 回车这些真正的功能键不能被误当成文本。
 */
class KeyPresetTest {

    @Test
    fun `数字键与 @ 按文本上屏`() {
        val expected = listOf(
            KeyEvent.KEYCODE_0 to "0", KeyEvent.KEYCODE_1 to "1", KeyEvent.KEYCODE_2 to "2",
            KeyEvent.KEYCODE_3 to "3", KeyEvent.KEYCODE_4 to "4", KeyEvent.KEYCODE_5 to "5",
            KeyEvent.KEYCODE_6 to "6", KeyEvent.KEYCODE_7 to "7", KeyEvent.KEYCODE_8 to "8",
            KeyEvent.KEYCODE_9 to "9", KeyEvent.KEYCODE_AT to "@",
        )
        expected.forEach { (code, text) ->
            assertThat(KeyPreset.printableTextOf(code)).isEqualTo(text)
        }
    }

    @Test
    fun `功能键仍走物理键语义`() {
        listOf(
            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_STAR, KeyEvent.KEYCODE_POUND,
        ).forEach { code ->
            assertThat(KeyPreset.printableTextOf(code)).isNull()
        }
    }
}
