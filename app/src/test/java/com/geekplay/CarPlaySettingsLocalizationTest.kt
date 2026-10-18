package com.geekplay

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class CarPlaySettingsLocalizationTest {
    @Test
    fun settingsUiDoesNotUseHardcodedDisplayText() {
        val source = projectFile(
            "app/src/main/java/com/geekplay/CarPlayProtocolCoordinator.kt",
        ).readText()
        val imageCropSource = projectFile(
            "protocol-carplay-ui/src/main/java/com/geekplay/protocol/carplay/ui/" +
                "CarPlayImageCropActivity.kt",
        ).readText()
        val displaySinkPatterns = listOf(
            Regex("""menuText\(\s*"[^"]+"""),
            Regex("""settingsCategoryHeader\(\s*"[^"]+"""),
            Regex("""settingsInputRow\(\s*"[^"]+"""),
            Regex("""\b(?:text|contentDescription)\s*=\s*"[^"]+"""),
            Regex("""\b(?:label|description|title)\s*=\s*"[^"]+"""),
            Regex("""Toast\.makeText\([^,]+,\s*"[^"]+"""),
            Regex("""\bto\s+"[^"]+"""),
        )

        val violations = displaySinkPatterns.flatMap { pattern ->
            pattern.findAll(source).map { match ->
                "${lineNumber(source, match.range.first)}: ${match.value}"
            }
        }
        assertTrue(
            "Hardcoded settings text must use Android string resources:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )

        val imageCropViolations = Regex(
            """\b(?:text|contentDescription)\s*=\s*"[^"]+""",
        ).findAll(imageCropSource).map { match ->
            "${lineNumber(imageCropSource, match.range.first)}: ${match.value}"
        }.toList()
        assertTrue(
            "Image crop display text must use Android string resources:\n" +
                imageCropViolations.joinToString("\n"),
            imageCropViolations.isEmpty(),
        )

        listOf(
            "displayPreviewText",
            "safeAreaSummary",
        ).forEach { functionName ->
            val body = functionSource(source, functionName)
            val alphabeticLiterals = Regex(""""[^"\n]*[A-Za-z]{2,}[^"\n]*"""")
                .findAll(body)
                .map { it.value }
                .filterNot { it == "\"UNCHECKED_CAST\"" }
                .toList()
            assertTrue(
                "$functionName must format display text with string resources: $alphabeticLiterals",
                alphabeticLiterals.isEmpty(),
            )
        }
    }

    @Test
    fun simplifiedChineseCoversEveryTranslatableSettingsString() {
        val defaults = stringResources(
            projectFile("app/src/main/res/values/strings.xml"),
        )
        val simplifiedChinese = stringResources(
            projectFile("app/src/main/res/values-zh-rCN/strings.xml"),
        )
        val required = defaults
            .filterKeys {
                it.startsWith("carplay_settings_") ||
                    it.startsWith("image_crop_")
            }
            .filterValues { it }
            .keys

        assertEquals(
            "Simplified Chinese must cover every translatable settings string",
            required,
            required.intersect(simplifiedChinese.keys),
        )
    }

    @Test
    fun userFacingFailuresDoNotExposeRawExceptionDetails() {
        val carPlaySource = projectFile(
            "app/src/main/java/com/geekplay/CarPlayProtocolCoordinator.kt",
        ).readText()
        val carLifeSource = projectFile(
            "app/src/main/java/com/geekplay/ProjectionHostActivity.kt",
        ).readText()

        assertTrue(
            "CarPlay failure stage must not format a raw runtime message",
            !Regex("""getString\(\s*R\.string\.carplay_status_failed\s*,""")
                .containsMatchIn(carPlaySource),
        )
        assertTrue(
            "CarLife failure stage must not format the raw detail",
            !Regex("""R\.string\.carlife_status_failed\s*,\s*failure\.code\s*,\s*detail""")
                .containsMatchIn(carLifeSource),
        )
        assertTrue(
            "Settings text must not expose a raw exception message",
            !Regex(
                """(?:\.text\s*=|\.setText\()\s*(?:error|failure)\.(?:message|detail)""",
            ).containsMatchIn(carPlaySource),
        )
    }

    private fun stringResources(file: File): Map<String, Boolean> {
        val document = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(file)
        val nodes = document.getElementsByTagName("string")
        return buildMap {
            for (index in 0 until nodes.length) {
                val element = nodes.item(index) as Element
                put(
                    element.getAttribute("name"),
                    element.getAttribute("translatable") != "false",
                )
            }
        }
    }

    private fun functionSource(source: String, functionName: String): String {
        val start = source.indexOf("fun $functionName(")
        check(start >= 0) { "Missing function $functionName" }
        val bodyStart = source.indexOf('{', start)
        check(bodyStart >= 0) { "Missing body for $functionName" }
        var depth = 0
        for (index in bodyStart until source.length) {
            when (source[index]) {
                '{' -> depth += 1
                '}' -> {
                    depth -= 1
                    if (depth == 0) return source.substring(bodyStart, index + 1)
                }
            }
        }
        error("Unterminated body for $functionName")
    }

    private fun lineNumber(source: String, offset: Int): Int =
        source.take(offset).count { it == '\n' } + 1

    private fun projectFile(relativePath: String): File {
        val workingDirectory = requireNotNull(System.getProperty("user.dir"))
        val root = generateSequence(File(workingDirectory).absoluteFile) {
            it.parentFile
        }.firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("Could not locate repository root")
        return File(root, relativePath).also {
            check(it.isFile) { "Missing project file: $it" }
        }
    }
}
