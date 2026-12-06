package com.whale.ime.engine.schema

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 纠错 / 模糊音 / v-as-u 的 schema patch 生成与落地（[CorrectionSchema]）。
 *
 * 这些开关不能直接改已加载的 schema，只能写成 `<schema>.custom.yaml` 再重部署，所以
 * 文件内容是**唯一**的契约：写错形态（例如把 `speller/algebra/+` 写成 `speller/algebra`
 * 整段覆盖）会顶掉 schema 自带的 `abbrev`，用户看到的是「超级简拼突然失效」；
 * 覆盖错文件则会把用户手写的补丁冲掉。
 *
 * [CorrectionSchema.syncTarget] 只碰文件系统，所以用 JUnit 临时目录做纯 JVM 测试，
 * 不触发 redeploy（那需要 `libwhaleime.so`）。
 */
class CorrectionSchemaTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val pinyin = CorrectionSchema.TARGETS.single { it.schemaFile == "pinyin" }
    private val t14 = CorrectionSchema.TARGETS.single { it.schemaFile == "t14_pinyin" }

    @Test
    fun `没有规则时默认偏好不写 patch`() {
        val dir = temp.newFolder()
        // 纠错开、模糊音关、v 键关 = schema 自带状态，不该落任何文件
        val changed = CorrectionSchema.syncTarget(dir, pinyin, correction = true, fuzzy = false, vAsU = false)
        assertThat(changed).isFalse()
        assertThat(File(dir, "pinyin.custom.yaml").exists()).isFalse()
    }

    @Test
    fun `规则被关掉后删掉本程序生成的 patch`() {
        val dir = temp.newFolder()
        val file = File(dir, "pinyin.custom.yaml")
        File(dir, "build").mkdirs()
        file.writeText(CorrectionSchema.buildPatch(true, listOf("derive/^([zcs])h/\$1/")))
        val changed = CorrectionSchema.syncTarget(dir, pinyin, correction = true, fuzzy = false, vAsU = false)
        assertThat(changed).isTrue()
        assertThat(file.exists()).isFalse()
    }

    @Test
    fun `模糊音开启后写入 patch 且首行是自动生成标记`() {
        val dir = temp.newFolder()
        val changed = CorrectionSchema.syncTarget(dir, pinyin, correction = true, fuzzy = true, vAsU = false)
        assertThat(changed).isTrue()
        val text = File(dir, "pinyin.custom.yaml").readText()
        assertThat(text.lineSequence().first()).isEqualTo(CorrectionSchema.HEADER)
        assertThat(text).contains("derive/^([zcs])h/\$1/")
    }

    @Test
    fun `algebra 用追加键而不是整段覆盖`() {
        // librime 的 ConfigCompiler 对不带 /+ 的列表键是整段替换：
        // 覆盖会把 schema 自带的 abbrev（超级简拼）一起顶掉
        val text = CorrectionSchema.buildPatch(true, listOf("derive/^([zcs])h/\$1/"))
        assertThat(text).contains("speller/algebra/+:")
        assertThat(text).doesNotContain("speller/algebra:")
    }

    @Test
    fun `patch 文件逐行形态稳定`() {
        val expected = buildString {
            append(CorrectionSchema.HEADER).append('\n')
            append("patch:\n")
            append("  translator/enable_correction: true\n")
            append("  speller/algebra/+:\n")
            append("    - derive/^([jqxy])u/\$1v/\n")
        }
        assertThat(CorrectionSchema.buildPatch(true, listOf("derive/^([jqxy])u/\$1v/")))
            .isEqualTo(expected)
    }

    @Test
    fun `纠错关闭时显式写 false 以覆盖 schema 默认`() {
        assertThat(CorrectionSchema.buildPatch(false, emptyList())).contains("translator/enable_correction: false")
        // 关掉纠错必须落文件：schema 里 enable_correction 默认是 true
        val dir = temp.newFolder()
        val changed = CorrectionSchema.syncTarget(dir, pinyin, correction = false, fuzzy = false, vAsU = false)
        assertThat(changed).isTrue()
        assertThat(File(dir, "pinyin.custom.yaml").readText())
            .contains("translator/enable_correction: false")
    }

    @Test
    fun `用户手改过的文件不被覆盖也不被删除`() {
        val dir = temp.newFolder()
        val file = File(dir, "pinyin.custom.yaml")
        val userContent = "# 我自己维护的补丁\npatch:\n  translator/enable_correction: false\n"
        file.writeText(userContent)

        // 模糊音开启：本程序要写 patch，但文件不是本程序生成的，只能跳过
        assertThat(CorrectionSchema.syncTarget(dir, pinyin, correction = true, fuzzy = true, vAsU = false)).isFalse()
        assertThat(file.readText()).isEqualTo(userContent)

        // 规则被关掉：同样不能删
        assertThat(CorrectionSchema.syncTarget(dir, pinyin, correction = true, fuzzy = false, vAsU = false)).isFalse()
        assertThat(file.readText()).isEqualTo(userContent)
    }

    @Test
    fun `内容没变且已部署过时不重复部署`() {
        val dir = temp.newFolder()
        assertThat(CorrectionSchema.syncTarget(dir, pinyin, correction = true, fuzzy = true, vAsU = false)).isTrue()
        File(dir, "build").mkdirs()
        // 第二次启动：内容一致 + build 目录在 → 零开销
        assertThat(CorrectionSchema.syncTarget(dir, pinyin, correction = true, fuzzy = true, vAsU = false)).isFalse()
    }

    @Test
    fun `部署产物缺失时即使内容没变也要重新部署`() {
        val dir = temp.newFolder()
        assertThat(CorrectionSchema.syncTarget(dir, pinyin, correction = true, fuzzy = true, vAsU = false)).isTrue()
        // 没有 build 目录（首装 / 被清理）：patch 写过了也不会生效，必须补一次部署
        assertThat(CorrectionSchema.syncTarget(dir, pinyin, correction = true, fuzzy = true, vAsU = false)).isTrue()
    }

    @Test
    fun `规则随开关增减`() {
        assertThat(CorrectionSchema.pinyinAlgebraRules(fuzzy = false, vAsU = false)).isEmpty()
        assertThat(CorrectionSchema.pinyinAlgebraRules(fuzzy = false, vAsU = true))
            .containsExactly("derive/^([jqxy])u/\$1v/")
        val fuzzyRules = CorrectionSchema.pinyinAlgebraRules(fuzzy = true, vAsU = false)
        assertThat(fuzzyRules).hasSize(13)
        fuzzyRules.forEach { assertThat(it).startsWith("derive/") }
        // v 键规则排在模糊音规则之前（顺序只影响可读性，但不要随手改）
        assertThat(CorrectionSchema.pinyinAlgebraRules(fuzzy = true, vAsU = true).first())
            .isEqualTo("derive/^([jqxy])u/\$1v/")
    }

    @Test
    fun `14 键规则走键码层且与生成器同源`() {
        val rules = CorrectionSchema.t14AlgebraRules(fuzzy = true, vAsU = false)
        assertThat(rules).isEqualTo(T14KeyUtils.fuzzyRules)
        // 14 键的输入串是大写键码：拼音层的 derive 永远不匹配，必须整串匹配键码
        rules.forEach { rule ->
            assertThat(rule).matches("derive/\\^[A-Z]+\\$/[A-Z]+/")
        }
    }

    @Test
    fun `两个方案都写各自的 patch 文件`() {
        val dir = temp.newFolder()
        listOf(pinyin to "pinyin", t14 to "t14_pinyin").forEach { (target, name) ->
            assertThat(CorrectionSchema.syncTarget(dir, target, correction = true, fuzzy = true, vAsU = true)).isTrue()
            assertThat(File(dir, "$name.custom.yaml").readText()).contains("derive/")
        }
    }
}
