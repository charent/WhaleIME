package com.whale.ime.theme

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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
     * 1.0 的主题文件缺 2.0 的 4 个必填字段。没有迁移时反序列化直接抛异常，
     * `ThemeFilesManager` 再用 `runCatching` 吞掉——表现是「升级后自定义主题静默消失」。
     */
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
        // popupBackgroundColor 是 2.0 唯一新增的必填字段（其余几个键只写不读，见序列化器注释）
        assertThat(decoded.popupBackgroundColor).isEqualTo(decoded.barColor)
        assertThat(decoded.isDark).isFalse()
        assertThat(decoded.name).isEqualTo("旧主题")
    }

    @Test
    fun `显式 1_0 版本号同样触发迁移`() {
        val text = json.encodeToString(CustomThemeSerializer, theme)
            .replaceFirst("\"version\":\"2.0\"", "\"version\":\"1.0\"")
        val (decoded, needsMigration) = json.decodeFromString(CustomThemeSerializer.WithMigrationStatus, text)
        assertThat(needsMigration).isTrue()
        // 2.0 的字段本来就在（这是新格式的文件），迁移不能把它们改坏
        assertThat(decoded).isEqualTo(theme)
    }

    @Test
    fun `带背景图的旧主题用预设弹窗底色`() {
        // 有背景图时截图底色取自预设主题，而不是靠不住的 barColor
        val legacy = """
            {
              "name": "旧主题",
              "isDark": true,
              "backgroundImage": {
                "croppedFilePath": "/x/crop.png",
                "srcFilePath": "/x/src.png",
                "brightness": 70,
                "cropRect": null
              },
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
        assertThat(decoded.popupBackgroundColor).isEqualTo(ThemePreset.PixelDark.popupBackgroundColor)
    }
}
