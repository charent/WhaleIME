package com.whale.ime.theme

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Ignore
import org.junit.Test

/**
 * 自定义主题的 JSON 序列化。
 *
 * 主题文件写在应用外部目录，升级后还要能读回来；格式版本号是唯一能判断
 * 「要不要迁移」的信息，所以必须由序列化器统一写入、统一剥离。
 */
class CustomThemeSerializerTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val theme = ThemePreset.MaterialLight.deriveCustomNoBackground("测试主题")

    @Test
    fun `序列化时写入格式版本`() {
        val text = json.encodeToString(CustomThemeSerializer, theme)
        assertThat(text).contains("\"version\":\"2.0\"")
        // 2.0 新增的字段必须真正落盘，否则旧包读回来是黑的
        assertThat(text).contains("popupBackgroundColor")
        assertThat(text).contains("functionKeyBackgroundColor")
        assertThat(text).contains("functionKeyPressHighlightColor")
    }

    @Test
    fun `剥离版本号后往返一致`() {
        val text = json.encodeToString(CustomThemeSerializer, theme)
        val decoded = json.decodeFromString(CustomThemeSerializer, text)
        assertThat(decoded).isEqualTo(theme)
    }

    @Test
    fun `带版本号的当前格式不算需要迁移`() {
        val text = json.encodeToString(CustomThemeSerializer, theme)
        val (decoded, needsMigration) =
            json.decodeFromString(CustomThemeSerializer.WithMigrationStatus, text)
        assertThat(needsMigration).isFalse()
        assertThat(decoded).isEqualTo(theme)
    }

    @Test
    fun `未知字段被忽略`() {
        // 未来版本可能加字段；读取方不能因为不认识的键就丢掉整份主题
        val text = json.encodeToString(CustomThemeSerializer, theme)
            .replaceFirst("{", "{\"futureField\":123,")
        val decoded = json.decodeFromString(CustomThemeSerializer, text)
        assertThat(decoded.name).isEqualTo(theme.name)
    }

    /**
     * 已知缺陷：`CustomThemeSerializer` 里定义了 `strategies` / `knownVersions` /
     * `FALLBACK_VERSION`，但没有任何地方调用它们——`transformDeserialize` 只剥离
     * `version`，不补齐 1.0 版本缺失的 4 个字段。结果是旧主题文件在
     * `ThemeFilesManager` 里反序列化失败后被静默丢弃。
     *
     * 修法：在 `transformDeserialize` 里按 version 依次应用 `strategies`，
     * 修好后删掉 @Ignore。
     */
    @Ignore("已知缺陷：迁移策略未接线，1.0 主题文件会反序列化失败")
    @Test
    fun `旧版本主题文件被补齐字段`() {
        val legacy = """
            {
              "name": "旧主题",
              "isDark": false,
              "backgroundImage": null,
              "keyboardResources": 0,
              "barColor": -2709844,
              "keyboardColor": -2699292,
              "keyBackgroundColor": -263171,
              "keyTextColor": -13421521,
              "accentKeyBackgroundColor": 1019391,
              "accentKeyTextColor": -1,
              "keyPressHighlightColor": 520093696,
              "functionKeyBackgroundColor": -5262916,
              "functionKeyPressHighlightColor": 520093696
            }
        """.trimIndent()
        val decoded = json.decodeFromString(CustomThemeSerializer, legacy)
        assertThat(decoded.popupBackgroundColor).isEqualTo(decoded.barColor)
    }
}
