package com.whale.ime.keyboard.layout

import android.view.KeyEvent
import com.whale.ime.keyboard.layout.InputModeSwitcher

object KeyPreset {
    val qwertyKeyPreset: Map<Int, Array<String>> = hashMapOf(
        KeyEvent.KEYCODE_Q to arrayOf("Q", "["),
        KeyEvent.KEYCODE_W to arrayOf("W", "]"),
        KeyEvent.KEYCODE_E to arrayOf("E", "<"),
        KeyEvent.KEYCODE_R to arrayOf("R", ">"),
        KeyEvent.KEYCODE_T to arrayOf("T", "("),
        KeyEvent.KEYCODE_Y to arrayOf("Y", ")"),
        KeyEvent.KEYCODE_U to arrayOf("U", "{"),
        KeyEvent.KEYCODE_I to arrayOf("I", "}"),
        KeyEvent.KEYCODE_O to arrayOf("O", "|"),
        KeyEvent.KEYCODE_P to arrayOf("P", "-"),
        KeyEvent.KEYCODE_A to arrayOf("A", "~"),
        KeyEvent.KEYCODE_S to arrayOf("S", "@"),
        KeyEvent.KEYCODE_D to arrayOf("D", "#"),
        KeyEvent.KEYCODE_F to arrayOf("F", "$"),
        KeyEvent.KEYCODE_G to arrayOf("G", "%"),
        KeyEvent.KEYCODE_H to arrayOf("H", "&"),
        KeyEvent.KEYCODE_J to arrayOf("J", "*"),
        KeyEvent.KEYCODE_K to arrayOf("K", "("),
        KeyEvent.KEYCODE_L to arrayOf("L", ")"),
        KeyEvent.KEYCODE_SEMICOLON to arrayOf(";"),
        KeyEvent.KEYCODE_APOSTROPHE to arrayOf("分词"),
        KeyEvent.KEYCODE_Z to arrayOf("Z", "'"),
        KeyEvent.KEYCODE_X to arrayOf("X", "/"),
        KeyEvent.KEYCODE_C to arrayOf("C", "-"),
        KeyEvent.KEYCODE_V to arrayOf("V", "_"),
        KeyEvent.KEYCODE_B to arrayOf("B", ":"),
        KeyEvent.KEYCODE_N to arrayOf("N", ";"),
        KeyEvent.KEYCODE_M to arrayOf("M", "`"),
        InputModeSwitcher.USER_KEYCODE_COMMA_EMOJI to  arrayOf(","),
        InputModeSwitcher.USER_KEYCODE_LEFT_COMMA to arrayOf(",", "!"),
        InputModeSwitcher.USER_KEYCODE_LEFT_PERIOD to arrayOf(".", "?"),
        KeyEvent.KEYCODE_SPACE to arrayOf("空格"),
        InputModeSwitcher.USER_KEYCODE_SYMBOL to arrayOf("符号"),
        InputModeSwitcher.USER_KEYCODE_NUMBER to arrayOf("123"),
        InputModeSwitcher.USER_KEYCODE_EMOJI to arrayOf("表情"),
    )

    val qwertyKeyNumberPreset: Map<Int, Array<String>> = hashMapOf(
        KeyEvent.KEYCODE_Q to arrayOf("Q", "1"),
        KeyEvent.KEYCODE_W to arrayOf("W", "2"),
        KeyEvent.KEYCODE_E to arrayOf("E", "3"),
        KeyEvent.KEYCODE_R to arrayOf("R", "4"),
        KeyEvent.KEYCODE_T to arrayOf("T", "5"),
        KeyEvent.KEYCODE_Y to arrayOf("Y", "6"),
        KeyEvent.KEYCODE_U to arrayOf("U", "7"),
        KeyEvent.KEYCODE_I to arrayOf("I", "8"),
        KeyEvent.KEYCODE_O to arrayOf("O", "9"),
        KeyEvent.KEYCODE_P to arrayOf("P", "0"),
        KeyEvent.KEYCODE_A to arrayOf("A", "~"),
        KeyEvent.KEYCODE_S to arrayOf("S", "@"),
        KeyEvent.KEYCODE_D to arrayOf("D", "#"),
        KeyEvent.KEYCODE_F to arrayOf("F", "$"),
        KeyEvent.KEYCODE_G to arrayOf("G", "%"),
        KeyEvent.KEYCODE_H to arrayOf("H", "&"),
        KeyEvent.KEYCODE_J to arrayOf("J", "*"),
        KeyEvent.KEYCODE_K to arrayOf("K", "("),
        KeyEvent.KEYCODE_L to arrayOf("L", ")"),
        KeyEvent.KEYCODE_SEMICOLON to arrayOf(";"),
        KeyEvent.KEYCODE_APOSTROPHE to arrayOf("分词"),
        KeyEvent.KEYCODE_Z to arrayOf("Z", "'"),
        KeyEvent.KEYCODE_X to arrayOf("X", "/"),
        KeyEvent.KEYCODE_C to arrayOf("C", "-"),
        KeyEvent.KEYCODE_V to arrayOf("V", "_"),
        KeyEvent.KEYCODE_B to arrayOf("B", ":"),
        KeyEvent.KEYCODE_N to arrayOf("N", ";"),
        KeyEvent.KEYCODE_M to arrayOf("M", "`"),
        InputModeSwitcher.USER_KEYCODE_COMMA_EMOJI to  arrayOf(","),
        InputModeSwitcher.USER_KEYCODE_LEFT_COMMA to arrayOf(",", "!"),
        InputModeSwitcher.USER_KEYCODE_LEFT_PERIOD to arrayOf(".", "?"),
        KeyEvent.KEYCODE_SPACE to arrayOf("空格"),
        InputModeSwitcher.USER_KEYCODE_SYMBOL to arrayOf("符号"),
        InputModeSwitcher.USER_KEYCODE_NUMBER to arrayOf("123"),
        InputModeSwitcher.USER_KEYCODE_EMOJI to arrayOf("表情"),
    )

    val qwertyPYKeyPreset: Map<Int, Array<String>> = hashMapOf(
        KeyEvent.KEYCODE_Q to arrayOf("Q", "【"),
        KeyEvent.KEYCODE_W to arrayOf("W", "】"),
        KeyEvent.KEYCODE_E to arrayOf("E", "《"),
        KeyEvent.KEYCODE_R to arrayOf("R", "》"),
        KeyEvent.KEYCODE_T to arrayOf("T", "（"),
        KeyEvent.KEYCODE_Y to arrayOf("Y", "）"),
        KeyEvent.KEYCODE_U to arrayOf("U", "{"),
        KeyEvent.KEYCODE_I to arrayOf("I", "}"),
        KeyEvent.KEYCODE_O to arrayOf("O", "|"),
        KeyEvent.KEYCODE_P to arrayOf("P", "-"),
        KeyEvent.KEYCODE_A to arrayOf("A", "~"),
        KeyEvent.KEYCODE_S to arrayOf("S", "@"),
        KeyEvent.KEYCODE_D to arrayOf("D", "#"),
        KeyEvent.KEYCODE_F to arrayOf("F", "￥"),
        KeyEvent.KEYCODE_G to arrayOf("G", "%"),
        KeyEvent.KEYCODE_H to arrayOf("H", "&"),
        KeyEvent.KEYCODE_J to arrayOf("J", "*"),
        KeyEvent.KEYCODE_K to arrayOf("K", "（"),
        KeyEvent.KEYCODE_L to arrayOf("L", "）"),
        KeyEvent.KEYCODE_SEMICOLON to arrayOf("ing", "", ""),
        KeyEvent.KEYCODE_APOSTROPHE to arrayOf("分词"),
        KeyEvent.KEYCODE_Z to arrayOf("Z", "'"),
        KeyEvent.KEYCODE_X to arrayOf("X", "/"),
        KeyEvent.KEYCODE_C to arrayOf("C", "-"),
        KeyEvent.KEYCODE_V to arrayOf("V", "_"),
        KeyEvent.KEYCODE_B to arrayOf("B", "："),
        KeyEvent.KEYCODE_N to arrayOf("N", "；"),
        KeyEvent.KEYCODE_M to arrayOf("M", "、"),
        InputModeSwitcher.USER_KEYCODE_COMMA_EMOJI to  arrayOf("，"),
        InputModeSwitcher.USER_KEYCODE_LEFT_COMMA to arrayOf("，", "！"),
        InputModeSwitcher.USER_KEYCODE_LEFT_PERIOD to arrayOf("。", "？"),
        KeyEvent.KEYCODE_SPACE to arrayOf("空格"),
        InputModeSwitcher.USER_KEYCODE_SYMBOL to arrayOf("符号"),
        InputModeSwitcher.USER_KEYCODE_NUMBER to arrayOf("123"),
        InputModeSwitcher.USER_KEYCODE_EMOJI to arrayOf("表情"),
    )

    val qwertyPYKeyNumberPreset: Map<Int, Array<String>> = hashMapOf(
        KeyEvent.KEYCODE_Q to arrayOf("Q", "1"),
        KeyEvent.KEYCODE_W to arrayOf("W", "2"),
        KeyEvent.KEYCODE_E to arrayOf("E", "3"),
        KeyEvent.KEYCODE_R to arrayOf("R", "4"),
        KeyEvent.KEYCODE_T to arrayOf("T", "5"),
        KeyEvent.KEYCODE_Y to arrayOf("Y", "6"),
        KeyEvent.KEYCODE_U to arrayOf("U", "7"),
        KeyEvent.KEYCODE_I to arrayOf("I", "8"),
        KeyEvent.KEYCODE_O to arrayOf("O", "9"),
        KeyEvent.KEYCODE_P to arrayOf("P", "0"),
        KeyEvent.KEYCODE_A to arrayOf("A", "~"),
        KeyEvent.KEYCODE_S to arrayOf("S", "@"),
        KeyEvent.KEYCODE_D to arrayOf("D", "#"),
        KeyEvent.KEYCODE_F to arrayOf("F", "￥"),
        KeyEvent.KEYCODE_G to arrayOf("G", "%"),
        KeyEvent.KEYCODE_H to arrayOf("H", "&"),
        KeyEvent.KEYCODE_J to arrayOf("J", "*"),
        KeyEvent.KEYCODE_K to arrayOf("K", "（"),
        KeyEvent.KEYCODE_L to arrayOf("L", "）"),
        KeyEvent.KEYCODE_SEMICOLON to arrayOf("ing", ":"),
        KeyEvent.KEYCODE_APOSTROPHE to arrayOf("分词"),
        KeyEvent.KEYCODE_Z to arrayOf("Z", "'"),
        KeyEvent.KEYCODE_X to arrayOf("X", "/"),
        KeyEvent.KEYCODE_C to arrayOf("C", "-"),
        KeyEvent.KEYCODE_V to arrayOf("V", "_"),
        KeyEvent.KEYCODE_B to arrayOf("B", "："),
        KeyEvent.KEYCODE_N to arrayOf("N", "；"),
        KeyEvent.KEYCODE_M to arrayOf("M", "、"),
        InputModeSwitcher.USER_KEYCODE_COMMA_EMOJI to  arrayOf("，"),
        InputModeSwitcher.USER_KEYCODE_LEFT_COMMA to arrayOf("，", "！"),
        InputModeSwitcher.USER_KEYCODE_LEFT_PERIOD to arrayOf("。", "？"),
        KeyEvent.KEYCODE_SPACE to arrayOf("空格"),
        InputModeSwitcher.USER_KEYCODE_SYMBOL to arrayOf("符号"),
        InputModeSwitcher.USER_KEYCODE_NUMBER to arrayOf("123"),
        InputModeSwitcher.USER_KEYCODE_EMOJI to arrayOf("表情"),
    )

    val t9PYKeyPreset: Map<Int, Array<String>> = hashMapOf(
        KeyEvent.KEYCODE_0 to arrayOf("0"),  // 数字键盘使用
        KeyEvent.KEYCODE_A to arrayOf("ABC", "2"),
        KeyEvent.KEYCODE_D to arrayOf("DEF", "3"),
        KeyEvent.KEYCODE_G to arrayOf("GHI", "4"),
        KeyEvent.KEYCODE_J to arrayOf("JKL", "5"),
        KeyEvent.KEYCODE_M to arrayOf("MNO", "6"),
        KeyEvent.KEYCODE_P to arrayOf("PQRS", "7"),
        KeyEvent.KEYCODE_T to arrayOf("TUV", "8"),
        KeyEvent.KEYCODE_W to arrayOf("WXYZ", "9"),
        KeyEvent.KEYCODE_CLEAR to arrayOf("重输"),
        KeyEvent.KEYCODE_APOSTROPHE to arrayOf("分词", "1"),
        KeyEvent.KEYCODE_AT to arrayOf("@"),
        InputModeSwitcher.USER_KEYCODE_COMMA_EMOJI to  arrayOf("，"),
        InputModeSwitcher.USER_KEYCODE_LEFT_COMMA to arrayOf("，", "。"),
        InputModeSwitcher.USER_KEYCODE_LEFT_PERIOD to arrayOf("。", "，"),
        KeyEvent.KEYCODE_SPACE to arrayOf("空格", "0"),
        InputModeSwitcher.USER_KEYCODE_SYMBOL to arrayOf("符号"),
        InputModeSwitcher.USER_KEYCODE_NUMBER to arrayOf("123"),
        InputModeSwitcher.USER_KEYCODE_RETURN to arrayOf("返回"),
        InputModeSwitcher.USER_KEYCODE_EMOJI to arrayOf("表情"),
        InputModeSwitcher.USER_KEYCODE_CURSOR_DIRECTION to arrayOf("清除"),
    )

    /**
     * 14 键：主标签是两个字母（QW/ER…），小标签是上滑可输入的数字/符号。
     *
     * 键位 code 取各键首字母，键码由 CapsLock 转成大写后送进引擎；label 只负责
     * 展示，不参与输入字符（与九键的 ABC/DEF 一致）。
     */
    val t14KeyPreset: Map<Int, Array<String>> = hashMapOf(
        KeyEvent.KEYCODE_Q to arrayOf("QW", "1"),
        KeyEvent.KEYCODE_E to arrayOf("ER", "2"),
        KeyEvent.KEYCODE_T to arrayOf("TY", "3"),
        KeyEvent.KEYCODE_U to arrayOf("UI", "4"),
        KeyEvent.KEYCODE_O to arrayOf("OP", "5"),
        KeyEvent.KEYCODE_A to arrayOf("AS", "6"),
        KeyEvent.KEYCODE_D to arrayOf("DF", "7"),
        KeyEvent.KEYCODE_G to arrayOf("GH", "8"),
        KeyEvent.KEYCODE_J to arrayOf("JK", "9"),
        KeyEvent.KEYCODE_L to arrayOf("L", "0"),
        KeyEvent.KEYCODE_Z to arrayOf("ZX", "`"),
        KeyEvent.KEYCODE_C to arrayOf("CV", "@"),
        KeyEvent.KEYCODE_B to arrayOf("BN", "…"),
        KeyEvent.KEYCODE_M to arrayOf("M", ":"),
    )

    val strokeKeyPreset: Map<Int, Array<String>> = hashMapOf(
        KeyEvent.KEYCODE_H to arrayOf("一", "1"),
        KeyEvent.KEYCODE_S to arrayOf("丨", "2"),
        KeyEvent.KEYCODE_P to arrayOf("丿", "3"),
        KeyEvent.KEYCODE_N to arrayOf("丶", "4"),
        KeyEvent.KEYCODE_Z to arrayOf("⼄", "5"),
        KeyEvent.KEYCODE_X to arrayOf("通配", "6"),
        KeyEvent.KEYCODE_APOSTROPHE to arrayOf("分词", "7"),
        KeyEvent.KEYCODE_MINUS to arrayOf("-", "8"),
        KeyEvent.KEYCODE_EQUALS to arrayOf("=", "9"),
        InputModeSwitcher.USER_KEYCODE_STAR to arrayOf("*", "6"),
        KeyEvent.KEYCODE_CLEAR to arrayOf("重输"),
        KeyEvent.KEYCODE_SPACE to arrayOf("空格", "0"),
        InputModeSwitcher.USER_KEYCODE_COMMA_EMOJI to  arrayOf("，"),
        InputModeSwitcher.USER_KEYCODE_LEFT_COMMA to arrayOf("，", "7"),
        InputModeSwitcher.USER_KEYCODE_LEFT_PERIOD to arrayOf("。", "9"),
        InputModeSwitcher.USER_KEYCODE_SYMBOL to arrayOf("符号"),
        InputModeSwitcher.USER_KEYCODE_NUMBER to arrayOf("123"),
        KeyEvent.KEYCODE_AT to arrayOf("@"),
    )

    /**
     * 数字盘上按「字符」上屏的键：0~9 与 @（返回要上屏的文本），其余返回 null。
     *
     * 这些键不交给宿主按物理键翻译：宿主的 keycode→字符 转换并不可靠（荣耀备忘录把
     * `KEYCODE_8` 上屏成了空格，编辑框里只剩 0x20），所以走
     * `ImeService.sendCombinationKeyEvents` 的数字/符号键会直接 `commitText`。
     * 退格 / 方向 / 回车 / 空格 是真正的功能键，仍按物理键语义交给宿主。
     */
    fun printableTextOf(keyCode: Int): String? = when (keyCode) {
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 ->
            ('0'.code + (keyCode - KeyEvent.KEYCODE_0)).toChar().toString()
        KeyEvent.KEYCODE_AT -> "@"
        else -> null
    }

    val t9NumberKeyPreset: Map<Int, Array<String>> = hashMapOf(
        KeyEvent.KEYCODE_0 to arrayOf("0"),
        KeyEvent.KEYCODE_1 to arrayOf("1"),
        KeyEvent.KEYCODE_2 to arrayOf("2"),
        KeyEvent.KEYCODE_3 to arrayOf("3"),
        KeyEvent.KEYCODE_4 to arrayOf("4"),
        KeyEvent.KEYCODE_5 to arrayOf("5"),
        KeyEvent.KEYCODE_6 to arrayOf("6"),
        KeyEvent.KEYCODE_7 to arrayOf("7"),
        KeyEvent.KEYCODE_8 to arrayOf("8"),
        KeyEvent.KEYCODE_9 to arrayOf("9"),
        KeyEvent.KEYCODE_AT  to arrayOf("@"),
        KeyEvent.KEYCODE_PERIOD to arrayOf("."),
        InputModeSwitcher.USER_KEYCODE_COMMA_EMOJI to  arrayOf(","),
        InputModeSwitcher.USER_KEYCODE_LEFT_COMMA to arrayOf(","),
        InputModeSwitcher.USER_KEYCODE_LEFT_PERIOD to arrayOf("."),
        KeyEvent.KEYCODE_SPACE to arrayOf("空格"),
        InputModeSwitcher.USER_KEYCODE_SYMBOL to arrayOf("符号"),
        InputModeSwitcher.USER_KEYCODE_NUMBER to arrayOf("123"),
        InputModeSwitcher.USER_KEYCODE_RETURN to arrayOf("返回"),
        InputModeSwitcher.USER_KEYCODE_EMOJI to arrayOf("表情"),
    )

    val textEditKeyPreset: Map<Int, Array<String>> = hashMapOf(
        KeyEvent.KEYCODE_DPAD_LEFT to arrayOf("左移"),
        KeyEvent.KEYCODE_DPAD_UP to arrayOf("上移"),
        KeyEvent.KEYCODE_DPAD_RIGHT to arrayOf("右移"),
        KeyEvent.KEYCODE_DPAD_DOWN to arrayOf("下移"),
        InputModeSwitcher.USER_KEYCODE_MOVE_START to arrayOf("开始"),
        InputModeSwitcher.USER_KEYCODE_MOVE_END to arrayOf("结束"),
        InputModeSwitcher.USER_KEYCODE_SELECT_ALL to arrayOf("全选"),
        InputModeSwitcher.USER_KEYCODE_SELECT_MODE to arrayOf("选择"),
        InputModeSwitcher.USER_KEYCODE_COPY to arrayOf("复制"),
        InputModeSwitcher.USER_KEYCODE_PASTE to arrayOf("粘贴"),
    )

    val textEditMenuPreset: Map<Int, Int> = hashMapOf(
        InputModeSwitcher.USER_KEYCODE_SELECT_ALL to android.R.id.selectAll,
        InputModeSwitcher.USER_KEYCODE_SELECT_MODE to android.R.id.edit,
        InputModeSwitcher.USER_KEYCODE_COPY to android.R.id.copy,
        InputModeSwitcher.USER_KEYCODE_CUT to android.R.id.cut,
        InputModeSwitcher.USER_KEYCODE_PASTE to android.R.id.paste,
    )

}