package com.geekplay

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fails when a UI string resource is defined but no production or test source references it.
 *
 * Android lint only reports unused resources for the application module. This check covers the
 * shared host UI modules as well, because a removed settings page used to leave its strings behind
 * and made the old and new UI look like two live flows.
 */
class UnusedStringResourceTest {
    @Test
    fun everyHostUiStringIsReferenced() {
        val referenced = referencedStringNames()
        val unused = stringNamesByFile().flatMap { (file, names) ->
            names.filterNot(referenced::contains).map { "${file.relativeTo(projectRoot()).path}: $it" }
        }

        assertTrue("unused string resources: $unused", unused.isEmpty())
    }

    private fun referencedStringNames(): Set<String> {
        val names = linkedSetOf<String>()
        sourceFiles().forEach { file ->
            val text = file.readText()
            STRING_REFERENCE.findAll(text).forEach { names += it.groupValues[1] }
            XML_REFERENCE.findAll(text).forEach { names += it.groupValues[1] }
        }
        return names
    }

    private fun stringNamesByFile(): Map<File, List<String>> =
        STRING_RESOURCE_FILES.map { relative ->
            val file = projectRoot().resolve(relative)
            check(file.isFile) { "Missing string resource file: $file" }
            file to STRING_DEFINITION.findAll(file.readText())
                .map { it.groupValues[1] }
                .toList()
        }.toMap()

    private fun sourceFiles(): List<File> {
        val moduleDirectories = projectRoot().listFiles().orEmpty().filter { directory ->
            directory.isDirectory &&
                directory.name !in NON_MODULE_DIRECTORIES &&
                File(directory, "src").isDirectory
        }
        return moduleDirectories.flatMap { directory ->
            File(directory, "src").walkTopDown()
                .filter(File::isFile)
                .filter { it.extension in SOURCE_EXTENSIONS }
                .filterNot { "/res/values" in it.path }
                .toList()
        }
    }

    private fun projectRoot(): File {
        val workingDirectory = requireNotNull(System.getProperty("user.dir"))
        return generateSequence(File(workingDirectory).absoluteFile) {
            it.parentFile
        }.firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("Could not locate repository root")
    }

    private companion object {
        val STRING_RESOURCE_FILES = listOf(
            "app/src/main/res/values/strings.xml",
            "ui-host/src/main/res/values/strings.xml",
            "protocol-carplay-ui/src/main/res/values/strings.xml",
        )
        val SOURCE_EXTENSIONS = setOf("kt", "java", "xml")
        val NON_MODULE_DIRECTORIES = setOf(
            "build",
            "research",
            ".git",
            ".gradle",
            ".idea",
            "buildSrc",
            "gradle",
            "tools",
        )
        val STRING_DEFINITION = Regex("<string name=\"([^\"]+)\"")
        val STRING_REFERENCE = Regex("""\.string\.([A-Za-z0-9_]+)""")
        val XML_REFERENCE = Regex("""@string/([A-Za-z0-9_]+)""")
    }
}
