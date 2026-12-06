package com.whale.ime.preference

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.whale.ime.boot.Launcher
import com.whale.ime.preference.model.DoublePinyinSchemaMode
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 偏好声明式封装（[ManagedPreference] / [ManagedPreferenceCategory] / [ManagedPreferenceUi]）。
 *
 * 这层是所有设置项的公共底座，出错的表现都很隐蔽：
 * - 类型标记读写错 → 设置「改了立刻跳回原值」；
 * - 脏数据不回落默认 → 启动即崩（历史版本换过枚举名）；
 * - 分组 id 被改名 → 旧备份包按 id 匹配不到，恢复时整组设置丢失。
 *
 * `AppPrefs` 直接构造（不走进程级单例），每个用例用一份干净的 SharedPreferences。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class ManagedPreferenceTest {

    private lateinit var sp: SharedPreferences
    private lateinit var prefs: AppPrefs

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Internal 的默认值里有 Density.dip2px，需要 Launcher.context
        Launcher.instance.attachForTest(context)
        sp = context.getSharedPreferences("managed_preference_test", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        prefs = AppPrefs(sp)
    }

    @Test
    fun `各类型原值往返`() {
        prefs.internal.inputDefaultMode.setValue(12_345)
        assertThat(prefs.internal.inputDefaultMode.getValue()).isEqualTo(12_345)

        prefs.internal.pinyinModeRime.setValue("t9_pinyin")
        assertThat(prefs.internal.pinyinModeRime.getValue()).isEqualTo("t9_pinyin")

        prefs.internal.dataDictVersion.setValue(2026_1206_0000L)
        assertThat(prefs.internal.dataDictVersion.getValue()).isEqualTo(2026_1206_0000L)

        prefs.internal.keyboardModeFloat.setValue(true)
        assertThat(prefs.internal.keyboardModeFloat.getValue()).isTrue()

        prefs.keyboardSetting.keyboardHeightRatio.setValue(0.42f)
        assertThat(prefs.keyboardSetting.keyboardHeightRatio.getValue()).isEqualTo(0.42f)

        // 枚举按 StringLikeCodec 存成字符串
        prefs.input.doublePYSchemaMode.setValue(DoublePinyinSchemaMode.abc)
        assertThat(prefs.input.doublePYSchemaMode.getValue()).isEqualTo(DoublePinyinSchemaMode.abc)
        assertThat(sp.getString("double_pinyin_schema_mode", null)).isEqualTo("abc")
    }

    @Test
    fun `未写入时取默认值`() {
        assertThat(prefs.keyboardSetting.keyboardHeightRatio.getValue()).isEqualTo(0.3f)
        assertThat(prefs.input.doublePYSchemaMode.getValue()).isEqualTo(DoublePinyinSchemaMode.flypy)
        assertThat(prefs.input.pinyinCorrectionEnable.getValue()).isTrue()
        assertThat(prefs.input.pinyinFuzzyEnable.getValue()).isFalse()
    }

    @Test
    fun `脏数据回落默认值并回写`() {
        // 类型不符（老版本存过 String）：不能抛给调用方，取值要落到默认并顺手修好
        sp.edit().putString("input_default_method_mode", "abc").commit()
        assertThat(prefs.internal.inputDefaultMode.getValue())
            .isEqualTo(prefs.internal.inputDefaultMode.defaultValue)
        assertThat(sp.getInt("input_default_method_mode", -1))
            .isEqualTo(prefs.internal.inputDefaultMode.defaultValue)

        // 枚举名对不上（方案被下线 / 改过名）
        sp.edit().putString("double_pinyin_schema_mode", "ls17").commit()
        assertThat(prefs.input.doublePYSchemaMode.getValue()).isEqualTo(DoublePinyinSchemaMode.flypy)
    }

    @Test
    fun `变更监听器在 fireChange 时收到当前值`() {
        val events = mutableListOf<Pair<String, Boolean>>()
        val listener = ManagedPreference.OnChangeListener<Boolean> { key, value -> events.add(key to value) }
        prefs.input.pinyinFuzzyEnable.registerOnChangeListener(listener)

        prefs.input.pinyinFuzzyEnable.setValue(true)
        prefs.input.pinyinFuzzyEnable.fireChange()
        assertThat(events).containsExactly("pinyin_fuzzy_enable" to true)

        // 注销之后不再收到
        prefs.input.pinyinFuzzyEnable.unregisterOnChangeListener(listener)
        prefs.input.pinyinFuzzyEnable.fireChange()
        assertThat(events).hasSize(1)
    }

    @Test
    fun `putValueTo 写入当前值供迁移使用`() {
        // syncToDeviceEncryptedStorage 就是靠这个把每个 key 搬到另一个 SharedPreferences
        val target = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("managed_preference_copy", Context.MODE_PRIVATE)
        target.edit().clear().commit()

        prefs.keyboardSetting.keyboardHeightRatio.setValue(0.55f)
        prefs.input.doublePYSchemaMode.setValue(DoublePinyinSchemaMode.sogou)
        target.edit().apply {
            prefs.keyboardSetting.keyboardHeightRatio.putValueTo(this)
            prefs.input.doublePYSchemaMode.putValueTo(this)
        }.commit()

        assertThat(target.getFloat("keyboard_height_ratio", 0f)).isEqualTo(0.55f)
        assertThat(target.getString("double_pinyin_schema_mode", null)).isEqualTo("sogou")
    }

    @Test
    fun `备份分组 id 是分类类名 不能改名`() {
        // id 写进备份包 manifest，跨版本恢复时按它精确匹配：改名等于老备份恢复不了设置
        val ids = prefs.backupPreferenceGroups().map { it.id }
        // Voice 目前一个 key 都没登记，所以不出现在分组里（注册了 setting 也不会出现）
        assertThat(ids).containsExactly(
            "Handwriting", "Input", "Feedback", "Clipboard", "KeyboardSetting", "Other"
        ).inOrder()
        // internal 是本机运行期状态，不能进备份
        assertThat(ids).doesNotContain("Internal")
    }

    @Test
    fun `每个分组都登记了 key 且 key 唯一`() {
        val groups = prefs.backupPreferenceGroups()
        val allKeys = mutableListOf<String>()
        groups.forEach { group ->
            assertThat(group.keys).isNotEmpty()
            allKeys.addAll(group.keys)
        }
        // 同一个 key 出现在两个分组里会让恢复时后写覆盖先写，顺序还取决于注册顺序
        assertThat(allKeys).containsNoDuplicates()
    }

    @Test
    fun `advanced 元数据来自声明处`() {
        val ui = prefs.keyboardSetting.managedPreferencesUi
        val longPress = ui.filterIsInstance<ManagedPreferenceUi.SeekBarInt>()
            .single { it.key == "long_press_timeout" }
        assertThat(longPress.advanced).isTrue()

        val mnemonic = ui.filterIsInstance<ManagedPreferenceUi.Switch>()
            .single { it.key == "keyboard_mnemonic_show_enable" }
        assertThat(mnemonic.advanced).isTrue()

        val height = prefs.keyboardSetting.managedPreferencesUi
            .filterIsInstance<ManagedPreferenceUi.SeekBarFloat>()
            .single { it.key == "keyboard_height_ratio" }
        assertThat(height.advanced).isFalse()
    }

    @Test
    fun `enableUiOn 随依赖项实时生效`() {
        val ui = prefs.input.managedPreferencesUi.filterIsInstance<ManagedPreferenceUi.Switch>()
            .single { it.key == "abc_space_auto_enable" }
        // 英文补全关着时「自动空格」这一行应该置灰
        prefs.input.abcSearchEnglishCell.setValue(false)
        assertThat(ui.isEnabled()).isFalse()
        prefs.input.abcSearchEnglishCell.setValue(true)
        assertThat(ui.isEnabled()).isTrue()
    }

    @Test
    fun `数据层与 UI 元数据的 key 一一对应`() {
        // 只查「一项偏好一行 UI」的分类：KeyboardSetting 用了 twinInt（两个 key 共用一行），
        // Internal 是纯运行期状态、根本不渲染。
        listOf(prefs.input, prefs.clipboard).forEach { provider ->
            val prefKeys = provider.managedPreferences.keys
            val uiKeys = provider.managedPreferencesUi.map { it.key }.filter { it.isNotEmpty() }
            assertThat(uiKeys).containsExactlyElementsIn(prefKeys)
        }
    }
}
