package com.whale.ime.config

import com.google.common.truth.Truth.assertThat
import com.whale.ime.preference.model.DoublePinyinSchemaMode
import org.junit.Test
import java.io.File

/**
 * 方案 id 常量（[SchemaIds]）与随包 `assets/rime` 下各 `*.schema.yaml` 的一致性。
 *
 * 为什么值得测：方案 id 拼错既不会编译报错也不会崩，只会让切换方案后「有拼音串、
 * 没候选」，而且只有真机才会暴露。反过来，assets 里多出来的方案（没有常量、没有设置项）
 * 说明下线方案时漏删了词库，APK 白白变大。
 *
 * 读的是**仓库内**的 facts 源，不是编译产物：单元测试的工作目录是模块根（`ime-core/`），
 * 所以路径是 `../ime-native/src/main/assets/rime`。只扫顶层文件，不扫 `build/`
 * （那是部署产物，同一批 schema 的副本）。
 */
class SchemaIdsConsistencyTest {

    private val rimeDir = File("../ime-native/src/main/assets/rime")

    /** 有对应 `*.schema.yaml` 的方案常量。手写方案由 `HWEngine` 承担，不走 rime。 */
    private val rimeSchemaIds = listOf(
        SchemaIds.SCHEMA_ZH_T9,
        SchemaIds.SCHEMA_ZH_T14,
        SchemaIds.SCHEMA_ZH_QWERTY,
        SchemaIds.SCHEMA_EN,
        SchemaIds.SCHEMA_ZH_STROKE,
    )

    /** 方案 id -> 文件名 */
    private fun schemaIdsInAssets(): Map<String, String> {
        val files = rimeDir.listFiles { file -> file.isFile && file.name.endsWith(".schema.yaml") }
        assertThat(files).isNotNull()
        assertThat(files!!.asList()).isNotEmpty()
        val result = LinkedHashMap<String, String>()
        files.forEach { file ->
            val id = file.useLines { lines -> lines.firstNotNullOfOrNull { SCHEMA_ID.find(it)?.groupValues?.get(1) } }
            assertThat(id).isNotNull()
            result[id!!] = file.name
        }
        return result
    }

    @Test
    fun `每个 rime 方案常量都有对应的 yaml`() {
        val ids = schemaIdsInAssets()
        rimeSchemaIds.forEach { id ->
            assertThat(ids).containsKey(id)
        }
    }

    @Test
    fun `assets 里的方案都在常量里`() {
        val ids = schemaIdsInAssets()
        val declared = rimeSchemaIds.toSet()
        ids.keys.forEach { id ->
            // 双拼方案由前缀 + 方案名派生（double_pinyin_flypy …），没有逐一列常量
            if (!id.startsWith(SchemaIds.SCHEMA_ZH_DOUBLE_FLYPY)) {
                assertThat(declared).contains(id)
            }
        }
    }

    @Test
    fun `设置页能选的双拼方案都有词库文件`() {
        val ids = schemaIdsInAssets()
        DoublePinyinSchemaMode.entries.forEach { mode ->
            assertThat(ids).containsKey(SchemaIds.SCHEMA_ZH_DOUBLE_FLYPY + mode.name)
        }
        // 反过来：assets 里的双拼方案都必须能在设置页选到，否则是下线时漏删的词库
        val selectable = DoublePinyinSchemaMode.entries.map { it.name }.toSet()
        ids.keys.filter { it.startsWith(SchemaIds.SCHEMA_ZH_DOUBLE_FLYPY) }.forEach { id ->
            assertThat(selectable).contains(id.removePrefix(SchemaIds.SCHEMA_ZH_DOUBLE_FLYPY))
        }
    }

    @Test
    fun `手写方案没有 rime schema 文件`() {
        // 手写识别走 NCNN（HWEngine），切到它时引擎仍停在原方案；
        // 如果哪天 assets 里出现 handwriting.schema.yaml，说明接法变了，这条要一起改
        assertThat(schemaIdsInAssets()).doesNotContainKey(SchemaIds.SCHEMA_ZH_HANDWRITING)
    }

    @Test
    fun `方案常量互不重复`() {
        val declared = rimeSchemaIds.toSet()
        assertThat(declared).hasSize(rimeSchemaIds.size)
    }

    @Test
    fun `键码方案只认九键与十四键`() {
        assertThat(SchemaIds.isKeyCodeSchema(SchemaIds.SCHEMA_ZH_T9)).isTrue()
        assertThat(SchemaIds.isKeyCodeSchema(SchemaIds.SCHEMA_ZH_T14)).isTrue()
        assertThat(SchemaIds.isKeyCodeSchema(SchemaIds.SCHEMA_ZH_QWERTY)).isFalse()
        assertThat(SchemaIds.isKeyCodeSchema(SchemaIds.SCHEMA_EN)).isFalse()
        assertThat(SchemaIds.isKeyCodeSchema(SchemaIds.SCHEMA_ZH_DOUBLE_FLYPY + "flypy")).isFalse()
        assertThat(SchemaIds.isKeyCodeSchema("")).isFalse()
    }

    private companion object {
        /** `schema_id: pinyin` —— rime 方案的唯一标识，必须与 [SchemaIds] 一一对应 */
        val SCHEMA_ID = Regex("""^\s*schema_id:\s*(\S+)\s*$""")
    }
}
