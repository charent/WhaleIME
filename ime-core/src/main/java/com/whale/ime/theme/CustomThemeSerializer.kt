
package com.whale.ime.theme

import com.whale.ime.util.serialize.NostalgicSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 自定义主题文件的序列化器：写入当前格式版本，读取时按版本逐级补齐字段。
 *
 * 为什么要版本：主题文件存在应用外部目录，用户升级后还要能读回来。2.0 新增了 4 个必填
 * 字段（弹窗底/字色、功能键按下态），旧文件缺这些字段反序列化会直接抛异常，
 * 而 `ThemeFilesManager` 用 `runCatching` 兜着——表现就是「升级后自定义主题静默消失」。
 */
object CustomThemeSerializer : JsonTransformingSerializer<Theme.Custom>(Theme.Custom.serializer()) {

    val WithMigrationStatus = NostalgicSerializer(this) {
        it.jsonObject[VERSION]?.jsonPrimitive?.contentOrNull != CURRENT_VERSION
    }

    override fun transformSerialize(element: JsonElement): JsonElement =
        element.jsonObject.addVersion()

    override fun transformDeserialize(element: JsonElement): JsonElement {
        var obj = element.jsonObject
        // 没有版本号的都是 1.0 之前写下的（那时还没加 version 字段）
        val from = obj[VERSION]?.jsonPrimitive?.contentOrNull ?: FALLBACK_VERSION
        for (strategy in MIGRATIONS) {
            // 策略的 version 是「迁移完成后达到的版本」：比文件版本新才需要执行
            if (versionCode(strategy.version) > versionCode(from)) {
                obj = strategy.transformation(obj)
            }
        }
        return obj.removeVersion()
    }

    private fun JsonObject.addVersion() =
        JsonObject(this + (VERSION to JsonPrimitive(CURRENT_VERSION)))

    private fun JsonObject.removeVersion() =
        JsonObject(this - VERSION)

    private val EmptyTransform: (JsonObject) -> JsonObject = { it }

    data class MigrationStrategy(
        val version: String,
        val transformation: (JsonObject) -> JsonObject
    )

    private val strategies: List<MigrationStrategy> =
        // Add migrations here
        listOf(
            /**
             * 2.0：补齐 `popupBackgroundColor`（`Theme.Custom` 上唯一新增的必填字段，
             * 缺失会直接让反序列化抛异常，见 `ThemeFilesManager` 的 `runCatching`）。
             *
             * 有背景图时取预设主题的弹窗底色（图上直接铺 `barColor` 会糊成一片），
             * 没有背景图时跟随候选栏底色。注意 1.0 写出的文件里 `backgroundImage`
             * 是**显式 null**，`get() != null` 会把 JsonNull 当成「有背景图」，
             * 所以这里判 `is JsonObject`。
             *
             * 不要往这里塞 `Theme.Custom` 上不存在的键：`ThemeFilesManager` 用默认
             * `Json`（`ignoreUnknownKeys = false`）解码，多一个键就会整份主题读不出来。
             */
            MigrationStrategy("2.0") {
                JsonObject(it.toMutableMap().apply {
                    // 已经有值就不动（部分迁移过的文件 / 手改过的文件）：迁移只负责补缺
                    if (get("popupBackgroundColor") !is JsonPrimitive) {
                        val popupBkgColor = if (get("backgroundImage") is JsonObject) {
                            if (getValue("isDark").jsonPrimitive.boolean) {
                                ThemePreset.PixelDark.popupBackgroundColor
                            } else {
                                ThemePreset.PixelLight.popupBackgroundColor
                            }
                        } else {
                            getValue("barColor").jsonPrimitive.int
                        }
                        put("popupBackgroundColor", JsonPrimitive(popupBkgColor))
                    }
                })
            },
            MigrationStrategy("1.0", EmptyTransform)
        )

    /** 按版本从低到高排：迁移必须逐级叠加，不能只看最终版本 */
    private val MIGRATIONS: List<MigrationStrategy> = strategies.sortedBy { versionCode(it.version) }

    /** `"1.0"` -> 1000、`"2.10"` -> 2010：够用的定长版本比较，不必引入完整语义化版本库 */
    private fun versionCode(version: String): Int =
        version.split('.').fold(0) { acc, part -> acc * 1000 + (part.toIntOrNull() ?: 0) }

    private const val VERSION = "version"

    private const val CURRENT_VERSION = "2.0"

    /** 没有 `version` 字段的文件按这个版本处理（那时还没有版本概念） */
    private const val FALLBACK_VERSION = "1.0"

}
