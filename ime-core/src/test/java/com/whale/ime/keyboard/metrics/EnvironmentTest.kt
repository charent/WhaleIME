package com.whale.ime.keyboard.metrics

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.whale.ime.boot.Launcher
import com.whale.ime.preference.AppPrefs
import com.whale.ime.util.android.defaultSharedPreferences
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.max
import kotlin.math.min

/**
 * 键盘几何（[Environment]）在各类偏好组合下不能退化。
 *
 * 这类计算全是整数乘除，一旦取整成 0 就会连锁出「键盘高度为 0」「候选行看不见」
 * 「键帽字号 0 导致文字不绘制」，而这些在真机上很难定位。所以这里对布局开关的
 * 组合逐个断言尺寸为正、且自洽（键盘区 = 按键区 + 候选栏）。
 *
 * Environment 是单例，每个用例先把它依赖的偏好复位再 `initData`。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class EnvironmentTest {

    private lateinit var context: Context
    private val prefs get() = AppPrefs.getInstance()
    private val env get() = Environment.instance

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Launcher.instance.attachForTest(context)
        AppPrefs.resetForTest(context.defaultSharedPreferences())
        resetLayoutPrefs()
    }

    /** 只复位本文件会改的几项，其余保持默认 */
    private fun resetLayoutPrefs() {
        prefs.internal.keyboardModeFloat.setValue(false)
        prefs.internal.keyboardModeFloatLandscape.setValue(false)
        prefs.internal.candidatesHeightRatio.setValue(0.035f)
        prefs.internal.candidatesHeightRatioLandscape.setValue(0.06f)
        prefs.internal.keyboardHeightRatioLandscape.setValue(0.5f)
        prefs.internal.fullDisplayKeyboardEnable.setValue(true)
        prefs.keyboardSetting.keyboardHeightRatio.setValue(0.3f)
        prefs.keyboardSetting.oneHandedModSwitch.setValue(false)
        prefs.keyboardSetting.candidateFontScale.setValue(85)
        prefs.keyboardSetting.keyboardFontSize.setValue(100)
        prefs.keyboardSetting.candidatesBottomGap.setValue(6)
        env.initData(context)
    }

    @Test
    fun `默认偏好下各区块尺寸为正且自洽`() {
        assertThat(env.mScreenWidth).isGreaterThan(0)
        assertThat(env.mScreenHeight).isGreaterThan(0)
        assertThat(env.skbWidth).isGreaterThan(0)
        assertThat(env.skbHeight).isGreaterThan(0)

        assertThat(env.heightForcomposing).isGreaterThan(0)
        assertThat(env.heightForCandidates).isGreaterThan(env.heightForcomposing)
        assertThat(env.heightForCandidatesArea).isGreaterThan(env.heightForCandidates)
        assertThat(env.composingOverhang).isGreaterThan(env.heightForcomposing)

        // 候选栏 = 候选行 + 与键盘的间距 + 拼音气泡带
        assertThat(env.candidatesBarHeight)
            .isEqualTo(env.heightForCandidates + env.candidatesBottomGap + env.composingOverhang)
        // 键盘区 = 按键区 + 候选栏
        assertThat(env.inputAreaHeight).isEqualTo(env.skbHeight + env.candidatesBarHeight)

        assertThat(env.keyTextSize).isGreaterThan(0)
        assertThat(env.keyTextSmallSize).isGreaterThan(0)
        assertThat(env.keyFunctionTextSize).isGreaterThan(0)
        assertThat(env.candidateTextSize).isGreaterThan(0f)
        assertThat(env.composingTextSize).isGreaterThan(0f)
        assertThat(env.heightForFullDisplayBar).isGreaterThan(0)
        assertThat(env.heightForKeyboardMove).isGreaterThan(0)
    }

    @Test
    fun `键盘高度比例取到上下限也不退化`() {
        prefs.keyboardSetting.keyboardHeightRatio.setValue(Environment.KEYBOARD_HEIGHT_RATIO_MIN)
        env.initData(context)
        val minHeight = env.skbHeight
        assertThat(minHeight).isGreaterThan(0)
        assertThat(env.keyTextSize).isGreaterThan(0)

        prefs.keyboardSetting.keyboardHeightRatio.setValue(Environment.KEYBOARD_HEIGHT_RATIO_MAX)
        env.initData(context)
        val maxHeight = env.skbHeight
        assertThat(maxHeight).isGreaterThan(minHeight)
        // 键帽字号随键盘一起放大，但永远小于一整行键帽
        assertThat(env.keyTextSize).isLessThan(env.skbHeight)
    }

    @Test
    fun `单手模式按比例留出占位宽度`() {
        val fullWidth = env.skbWidth
        prefs.keyboardSetting.oneHandedModSwitch.setValue(true)
        env.initData(context)

        assertThat(env.holderWidth).isGreaterThan(0)
        assertThat(env.skbWidth).isEqualTo(env.mScreenWidth - env.holderWidth)
        assertThat(env.skbWidth).isLessThan(fullWidth)
        assertThat(env.leftMarginWidth).isEqualTo((env.inputAreaWidth - env.skbWidth) / 2)
    }

    @Test
    fun `悬浮模式按屏幕四分之三换算`() {
        prefs.internal.keyboardModeFloat.setValue(true)
        env.initData(context)

        val expectedWidth = (min(env.mScreenWidth, env.mScreenHeight) * 3f / 4).toInt()
        val expectedHeight = (max(env.mScreenWidth, env.mScreenHeight) * 3f / 4).toInt()
        assertThat(env.skbWidth).isEqualTo(expectedWidth)
        assertThat(env.screenHeightVertical).isEqualTo(expectedHeight)
        assertThat(env.skbHeight).isGreaterThan(0)
        // 悬浮键盘没有左右留白
        assertThat(env.leftMarginWidth).isEqualTo(0)
    }

    @Test
    fun `候选行高度比例调大后候选字号仍然夹在行高内`() {
        prefs.internal.candidatesHeightRatio.setValue(0.02f)
        env.initData(context)
        val smallBar = env.heightForCandidates
        val smallText = env.candidateTextSize

        prefs.internal.candidatesHeightRatio.setValue(0.08f)
        env.initData(context)
        assertThat(env.heightForCandidates).isGreaterThan(smallBar)
        assertThat(env.candidateTextSize).isGreaterThan(smallText)
        // 字号是 sp，行高是 px：换算回去必须装得下（否则胶囊被裁字）
        val metrics = context.resources.displayMetrics
        val scaledDensity = metrics.density * context.resources.configuration.fontScale
        val textPx = env.candidateTextSize * scaledDensity
        assertThat(textPx).isAtMost(env.heightForCandidates.toFloat())
    }
}
