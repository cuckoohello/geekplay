package com.geekplay.vehicle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadUnitProfileCatalogTest {
    @Test
    fun microphoneDefaultsInheritAndAllowNarrowerAutomaticPreference() {
        val identity = identity()
        for (modelChoice in listOf(null, true, false)) {
            for (variantChoice in listOf(null, true, false)) {
                val catalog = ProductHeadUnitProfileCatalog(
                    manufacturers = listOf(HeadUnitManufacturerRegistration(identity.manufacturer)),
                    platforms = listOf(HeadUnitPlatformProfileRegistration(
                        identity.manufacturer, identity.platformArchitecture, identity.systemFamily,
                        HeadUnitProfileFacts(microphone = HeadUnitFact.Override(HeadUnitMicrophoneProfile(true))),
                    )),
                    models = listOf(HeadUnitModelProfileRegistration(
                        identity.manufacturer, identity.platformArchitecture, identity.model,
                        HeadUnitProfileFacts(microphone = modelChoice?.let {
                            HeadUnitFact.Override(HeadUnitMicrophoneProfile(it))
                        } ?: HeadUnitFact.Inherit),
                    )),
                    variants = listOf(HeadUnitVariantRegistration(
                        HeadUnitProfileId("profile"), identity,
                        HeadUnitProfileFacts(microphone = variantChoice?.let {
                            HeadUnitFact.Override(HeadUnitMicrophoneProfile(it))
                        } ?: HeadUnitFact.Inherit),
                    )),
                )
                assertEquals(variantChoice ?: modelChoice ?: true,
                    requireNotNull(catalog.resolve(identity)).microphone.wirelessPcmOnlyByDefault)
            }
        }
        assertNull(HeadUnitProfiles.STANDARD_ANDROID.microphone.wirelessPcmOnlyByDefault)
    }

    @Test
    fun productHierarchyIndexesTwoThousandExactVariantsWithoutEagerMaterialization() {
        val manufacturers = (0 until 10).map { manufacturer ->
            HeadUnitManufacturerRegistration(
                HeadUnitManufacturerId("manufacturer-$manufacturer"),
                HeadUnitProfileFacts(
                    presentation = HeadUnitFact.Override(
                        HeadUnitPresentationProfile("Brand $manufacturer"),
                    ),
                ),
            )
        }
        val platforms = manufacturers.flatMap { manufacturer ->
            (0 until 5).map { platform ->
                HeadUnitPlatformProfileRegistration(
                    manufacturer = manufacturer.manufacturer,
                    platformArchitecture =
                        HeadUnitPlatformArchitectureId("platform-$platform"),
                    systemFamily = HeadUnitSystemFamilyId("system-$platform"),
                    facts = HeadUnitProfileFacts(
                        performance = HeadUnitFact.Override(
                            HeadUnitPerformanceProfile(
                                mainMediaAudioBufferDurationMs = 100 + platform * 100,
                                targetVideoFrameRate = 60,
                            ),
                        ),
                    ),
                )
            }
        }
        val models = platforms.flatMap { platform ->
            (0 until 20).map { model ->
                HeadUnitModelProfileRegistration(
                    manufacturer = platform.manufacturer,
                    platformArchitecture = platform.platformArchitecture,
                    model = HeadUnitModelId("model-$model"),
                    facts = HeadUnitProfileFacts(
                        display = HeadUnitFact.Override(
                            HeadUnitDisplayProfile(
                                referenceSize = DisplaySize(1_280 + model, 720),
                            ),
                        ),
                    ),
                )
            }
        }
        val variants = models.flatMap { model ->
            val platform = requireNotNull(
                platforms.firstOrNull {
                    it.manufacturer == model.manufacturer &&
                        it.platformArchitecture == model.platformArchitecture
                },
            )
            (0 until 2).map { variant ->
                val identity = HeadUnitIdentity(
                    manufacturer = model.manufacturer,
                    platformArchitecture = model.platformArchitecture,
                    model = model.model,
                    systemFamily = platform.systemFamily,
                    variant = HeadUnitVariantId("firmware-$variant"),
                )
                HeadUnitVariantRegistration(
                    id = HeadUnitProfileId(
                        "${identity.manufacturer.value}." +
                            "${identity.platformArchitecture.value}." +
                            "${identity.model.value}." +
                            identity.variant.value,
                    ),
                    identity = identity,
                )
            }
        }

        val catalog = ProductHeadUnitProfileCatalog(
            manufacturers = manufacturers,
            platforms = platforms,
            models = models,
            variants = variants,
        )

        assertEquals(2_000, variants.size)
        assertEquals(0, catalog.materializedProfileCount)
        val selected = variants[1_337]
        val profile = requireNotNull(catalog.resolve(selected.identity))
        assertEquals(selected.id, profile.id)
        assertEquals(1, catalog.materializedProfileCount)
        assertEquals(profile, catalog.byId(selected.id))
        assertEquals(1, catalog.materializedProfileCount)
        assertNull(
            catalog.resolve(
                selected.identity.copy(variant = HeadUnitVariantId("unknown-firmware")),
            ),
        )
    }

    @Test
    fun productHierarchyRequiresCompleteParentsAndRejectsAmbiguousVariants() {
        val identity = HeadUnitIdentity(
            manufacturer = HeadUnitManufacturerId("manufacturer"),
            platformArchitecture = HeadUnitPlatformArchitectureId("platform"),
            model = HeadUnitModelId("model"),
            systemFamily = HeadUnitSystemFamilyId("system"),
            variant = HeadUnitVariantId("firmware"),
        )
        val manufacturer = HeadUnitManufacturerRegistration(identity.manufacturer)
        val platform = HeadUnitPlatformProfileRegistration(
            identity.manufacturer,
            identity.platformArchitecture,
            identity.systemFamily,
        )
        val model = HeadUnitModelProfileRegistration(
            identity.manufacturer,
            identity.platformArchitecture,
            identity.model,
        )
        val variant = HeadUnitVariantRegistration(HeadUnitProfileId("profile"), identity)

        assertThrows(IllegalArgumentException::class.java) {
            ProductHeadUnitProfileCatalog(
                manufacturers = listOf(manufacturer),
                platforms = listOf(platform),
                models = emptyList(),
                variants = listOf(variant),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProductHeadUnitProfileCatalog(
                manufacturers = listOf(manufacturer),
                platforms = listOf(platform),
                models = listOf(model),
                variants = listOf(variant, variant.copy(id = HeadUnitProfileId("other"))),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProductHeadUnitProfileCatalog(
                manufacturers = listOf(manufacturer),
                platforms = listOf(platform),
                models = listOf(model),
                variants = listOf(
                    variant.copy(
                        identity = identity.copy(
                            systemFamily = HeadUnitSystemFamilyId("wrong-system"),
                        ),
                    ),
                ),
            )
        }
    }

    @Test
    fun productHierarchyComposesFactsInManufacturerPlatformModelVariantOrder() {
        val identity = HeadUnitIdentity(
            manufacturer = HeadUnitManufacturerId("manufacturer"),
            platformArchitecture = HeadUnitPlatformArchitectureId("platform"),
            model = HeadUnitModelId("model"),
            systemFamily = HeadUnitSystemFamilyId("system"),
            variant = HeadUnitVariantId("firmware"),
        )
        val catalog = ProductHeadUnitProfileCatalog(
            manufacturers = listOf(
                HeadUnitManufacturerRegistration(
                    identity.manufacturer,
                    HeadUnitProfileFacts(
                        presentation = HeadUnitFact.Override(
                            HeadUnitPresentationProfile("Brand"),
                        ),
                        capabilities = setOf(HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE),
                    ),
                ),
            ),
            platforms = listOf(
                HeadUnitPlatformProfileRegistration(
                    identity.manufacturer,
                    identity.platformArchitecture,
                    identity.systemFamily,
                    HeadUnitProfileFacts(
                        performance = HeadUnitFact.Override(
                            HeadUnitPerformanceProfile(200, 60),
                        ),
                        capabilities = setOf(
                            HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
                        ),
                    ),
                ),
            ),
            models = listOf(
                HeadUnitModelProfileRegistration(
                    identity.manufacturer,
                    identity.platformArchitecture,
                    identity.model,
                    HeadUnitProfileFacts(
                        display = HeadUnitFact.Override(
                            HeadUnitDisplayProfile(DisplaySize(1_920, 720)),
                        ),
                        capabilities = setOf(HeadUnitCapability.PLATFORM_MEDIA_INPUT_SOURCE),
                    ),
                ),
            ),
            variants = listOf(
                HeadUnitVariantRegistration(
                    HeadUnitProfileId("profile"),
                    identity,
                    HeadUnitProfileFacts(
                        performance = HeadUnitFact.Override(
                            HeadUnitPerformanceProfile(300, 30),
                        ),
                        capabilities = setOf(
                            HeadUnitCapability.DAYTIME_RUNNING_LIGHT_CONTROL,
                        ),
                    ),
                ),
            ),
        )

        val profile = requireNotNull(catalog.resolve(identity))

        assertEquals("Brand", profile.presentation.defaultVehicleName)
        assertEquals(DisplaySize(1_920, 720), profile.display.referenceSize)
        assertEquals(HeadUnitPerformanceProfile(300, 30), profile.performance)
        assertEquals(
            setOf(
                HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE,
                HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
                HeadUnitCapability.PLATFORM_MEDIA_INPUT_SOURCE,
                HeadUnitCapability.DAYTIME_RUNNING_LIGHT_CONTROL,
            ),
            profile.declaredCapabilities,
        )
    }

    private fun identity() = HeadUnitIdentity(
        manufacturer = HeadUnitManufacturerId("manufacturer"),
        platformArchitecture = HeadUnitPlatformArchitectureId("platform"),
        model = HeadUnitModelId("model"),
        systemFamily = HeadUnitSystemFamilyId("system"),
    )

}
