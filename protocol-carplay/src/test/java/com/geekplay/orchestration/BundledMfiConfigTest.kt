package com.geekplay.orchestration

import com.geekplay.transport.Iap2IdentificationConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BundledMfiConfigTest {
    @Test
    fun usesBundledOfflineMfiAssetPathsByDefault() {
        val config = config()

        assertEquals("offline-mfi/certificate.p7b", config.mfiCertificateAssetPath)
        assertEquals("offline-mfi/identity.pk8", config.mfiPrivateKeyAssetPath)
    }

    @Test
    fun acceptsRelativeOverridePaths() {
        val config = config(
            certificatePath = "private/certificate.p7b",
            privateKeyPath = "private/identity.pk8",
        )

        assertEquals("private/certificate.p7b", config.mfiCertificateAssetPath)
        assertEquals("private/identity.pk8", config.mfiPrivateKeyAssetPath)
    }

    @Test
    fun rejectsAbsoluteAssetPath() {
        assertThrows(IllegalArgumentException::class.java) {
            config(certificatePath = "/sdcard/certificate.p7b")
        }
    }

    @Test
    fun rejectsTraversalAssetPath() {
        assertThrows(IllegalArgumentException::class.java) {
            config(privateKeyPath = "../identity.pk8")
        }
    }

    private fun config(
        certificatePath: String = CarPlayRuntimeConfig.DEFAULT_MFI_CERTIFICATE_ASSET_PATH,
        privateKeyPath: String = CarPlayRuntimeConfig.DEFAULT_MFI_PRIVATE_KEY_ASSET_PATH,
    ): CarPlayRuntimeConfig = CarPlayRuntimeConfig(
        mfiCertificateAssetPath = certificatePath,
        mfiPrivateKeyAssetPath = privateKeyPath,
        identification = Iap2IdentificationConfig(
            name = "test",
            modelIdentifier = "test",
            manufacturer = "test",
            serialNumber = "test",
            firmwareVersion = "1",
            hardwareVersion = "1",
            carPlayUsbInterfaceNumber = 3,
        ),
    )
}
