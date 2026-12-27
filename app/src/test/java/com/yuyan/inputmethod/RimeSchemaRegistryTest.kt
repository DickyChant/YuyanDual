package com.yuyan.inputmethod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class RimeSchemaRegistryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun discoversCoreAndCustomSchemasAndSyncsDefaultCustomYaml() {
        val rimeDir = tempFolder.newFolder("rime")
        val buildDir = File(rimeDir, "build").apply { mkdirs() }

        File(buildDir, "pinyin.schema.yaml").writeText(
            """
            schema:
              schema_id: pinyin
              name: "全拼"
            """.trimIndent()
        )
        File(rimeDir, "nihongo_romaji.schema.yaml").writeText(
            """
            schema:
              schema_id: nihongo_romaji
              name: 日本語ローマ字
            """.trimIndent()
        )
        File(rimeDir, "hangul.schema.yaml").writeText(
            """
            schema:
              schema_id: hangul
              name: '한국어 두벌식'
            """.trimIndent()
        )

        val all = RimeSchemaRegistry.discoverSchemas(rimeDir)
        assertEquals(3, all.size)

        val extras = RimeSchemaRegistry.discoverExtraSchemas(rimeDir)
        assertEquals(listOf("nihongo_romaji", "hangul").sorted(), extras.map { it.id }.sorted())
        assertTrue(extras.all { !it.isBuiltInCore })

        RimeSchemaRegistry.syncDefaultCustomYaml(rimeDir)
        val customYaml = File(rimeDir, "default.custom.yaml").readText()
        assertTrue(customYaml.contains("- schema: nihongo_romaji"))
        assertTrue(customYaml.contains("- schema: hangul"))
        assertTrue(customYaml.contains("- schema: pinyin"))
    }

    @Test
    fun importSchemaZipStripsSingleRootFolderAndBlocksZipSlip() {
        val rimeDir = tempFolder.newFolder("rime_zip")

        // Valid archive with a single root folder
        val validBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("my_bundle/wubi98.schema.yaml"))
                zos.write("schema:\n  schema_id: wubi98\n  name: 五笔98\n".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()

        val count = RimeSchemaRegistry.importSchemaZip(ByteArrayInputStream(validBytes), rimeDir)
        assertEquals(1, count)
        assertTrue(File(rimeDir, "wubi98.schema.yaml").exists())
        assertTrue(File(rimeDir, "default.custom.yaml").readText().contains("- schema: wubi98"))

        // Malicious zip-slip archive must throw SecurityException
        val badBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("../../evil.txt"))
                zos.write("nope".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()

        var threw = false
        try {
            RimeSchemaRegistry.importSchemaZip(ByteArrayInputStream(badBytes), rimeDir)
        } catch (_: SecurityException) {
            threw = true
        }
        assertTrue("Expected SecurityException for zip-slip entry", threw)
        assertFalse(File(rimeDir.parentFile, "evil.txt").exists())
    }
}
