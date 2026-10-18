package com.geekplay

import java.io.File
import java.security.MessageDigest
import javax.imageio.ImageIO
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class BrandConsistencyTest {
    @Test
    fun launcherAndHostPresentationsUseGeekPlayAsTheProductName() {
        val appStrings = stringValues(
            projectFile("app/src/main/res/values/strings.xml"),
        )
        val hostStrings = stringValues(
            projectFile("ui-host/src/main/res/values/strings.xml"),
        )
        val geekPlaySource = projectFile(
            "ui-geekplay/src/main/java/com/geekplay/ui/geekplay/" +
                "GeekPlayHostUiShell.kt",
        ).readText()
        val xcertPlaySource = projectFile(
            "ui-xcertplay/src/main/java/com/geekplay/ui/xcertplay/XcertPlayHostUiShell.kt",
        ).readText()
        val connectionHomeSource = projectFile(
            "ui-host/src/main/java/com/geekplay/ui/host/HostConnectionHomeUi.kt",
        ).readText()

        assertEquals("GeekPlay", appStrings.getValue("app_name"))
        assertFalse(hostStrings.containsKey("host_ui_geekplay_brand"))
        assertFalse(hostStrings.containsKey("host_ui_xcertplay_brand"))
        assertTrue(geekPlaySource.contains("HostConnectionHomeUi("))
        assertTrue(xcertPlaySource.contains("XcertPlayWaitingUi("))
        assertTrue(connectionHomeSource.contains("productDisplayName"))
        assertTrue(connectionHomeSource.contains("hostProductLogo(context, productDisplayName)"))
    }

    @Test
    fun defaultAirPlayIconUsesTheCarPlayThreeTimesSizeLimit() {
        val iconFile = projectFile("app/src/main/res/raw/geekplay_icon.png")
        val image = ImageIO.read(iconFile)

        assertEquals(180, image.width)
        assertEquals(180, image.height)
        assertTrue(iconFile.length() < 64 * 1024)
        assertTrue(image.colorModel.hasAlpha())
        assertTrue(
            "The center of the product logo must not be the old light-gray placeholder",
            image.getRGB(image.width / 2, image.height / 2) != 0xffeeeeee.toInt(),
        )
    }

    @Test
    fun launcherAssetsMatchTheProvidedCarMirrorPackage() {
        val expectedHashes = mapOf(
            "app/src/main/res/mipmap-mdpi/ic_launcher.png" to
                "411ff27f0a04606bc2da8c39042a77994ede953baadd0e4c65a40d90bd125e82",
            "app/src/main/res/mipmap-hdpi/ic_launcher.png" to
                "e21005e9b7d27e16ed35173e827d3b863b173127b68c3484272cb3b4a1128915",
            "app/src/main/res/mipmap-xhdpi/ic_launcher.png" to
                "16fa39f64bf3614409abe7dc6216b91fb7e2a999b71da423fd93817f0e889753",
            "app/src/main/res/mipmap-xxhdpi/ic_launcher.png" to
                "61b1928213c2ccdadadaae9f5e3fd9a9f285b61280ca20844ba10e9a87df7aea",
            "app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" to
                "337597155c728e79a75cd1581193b8a3b6be474e6803448f4131b8ebda3f63a9",
            "app/src/main/ic_launcher-playstore.png" to
                "a7dacb93f5eae798844582e15812326e3da0859c997b37b63a8cba94ba9b2e21",
        )

        expectedHashes.forEach { (path, expectedHash) ->
            assertEquals(path, expectedHash, projectFile(path).sha256())
        }
    }

    @Test
    fun launcherUsesProvidedArtworkWithoutForcingARoundMask() {
        val document = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(projectFile("app/src/main/AndroidManifest.xml"))
        val application = document.getElementsByTagName("application").item(0) as Element

        assertEquals(
            "@mipmap/ic_launcher",
            application.getAttributeNS(ANDROID_NAMESPACE, "icon"),
        )
        assertFalse(application.hasAttributeNS(ANDROID_NAMESPACE, "roundIcon"))
        listOf(
            "app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml",
            "app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml",
            "app/src/main/res/mipmap-mdpi/ic_launcher_round.png",
            "app/src/main/res/mipmap-hdpi/ic_launcher_round.png",
            "app/src/main/res/mipmap-xhdpi/ic_launcher_round.png",
            "app/src/main/res/mipmap-xxhdpi/ic_launcher_round.png",
            "app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png",
            "app/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png",
        ).forEach { path ->
            assertFalse(projectPath(path).exists())
        }
    }

    @Test
    fun inAppLogoReusesTheDensitySpecificLauncherInsteadOfBundlingADuplicate() {
        val document = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(projectFile("app/src/main/AndroidManifest.xml"))
        val application = document.getElementsByTagName("application").item(0) as Element

        assertEquals(
            "@mipmap/ic_launcher",
            application.getAttributeNS(ANDROID_NAMESPACE, "logo"),
        )
        assertFalse(projectPath("app/src/main/res/drawable/ic_launcher.png").exists())
        assertFalse(projectPath("app/src/main/res/drawable-nodpi/ic_launcher.png").exists())
    }

    private fun stringValues(file: File): Map<String, String> {
        val document = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(file)
        val nodes = document.getElementsByTagName("string")
        return buildMap {
            for (index in 0 until nodes.length) {
                val element = nodes.item(index) as Element
                put(element.getAttribute("name"), element.textContent)
            }
        }
    }

    private fun projectPath(relativePath: String): File {
        val workingDirectory = requireNotNull(System.getProperty("user.dir"))
        val root = generateSequence(File(workingDirectory).absoluteFile) {
            it.parentFile
        }.firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("Could not locate repository root")
        return File(root, relativePath)
    }

    private fun projectFile(relativePath: String): File =
        projectPath(relativePath).also {
            check(it.isFile) { "Missing project file: $it" }
        }

    private fun File.sha256(): String =
        MessageDigest.getInstance("SHA-256")
            .digest(readBytes())
            .joinToString("") { byte -> "%02x".format(byte) }

    private companion object {
        const val ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android"
    }
}
