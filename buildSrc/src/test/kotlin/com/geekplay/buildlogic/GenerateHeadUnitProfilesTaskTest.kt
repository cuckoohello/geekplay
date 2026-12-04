package com.geekplay.buildlogic

import org.gradle.api.GradleException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerateHeadUnitProfilesTaskTest {
    @Test
    fun microphoneDefaultsPreserveBothChoicesAndRejectInvalidDeclarations() {
        for (pcmOnly in listOf(true, false)) {
            val json = VALID_SCHEMA.replace("\"display\": {",
                "\"microphone\": {\"wirelessPcmOnlyByDefault\": $pcmOnly}, \"display\": {")
            val schema = HeadUnitProfileSchemaParser.parse(json)
            assertEquals(pcmOnly, schema.models.single().facts.microphone?.wirelessPcmOnlyByDefault)
            val generated = HeadUnitProfileKotlinGenerator.generate("com.geekplay.test", "Profiles", schema)
            assertTrue("HeadUnitMicrophoneProfile(wirelessPcmOnlyByDefault = $pcmOnly)" in generated)
        }
        assertEquals(null, HeadUnitProfileSchemaParser.parse(VALID_SCHEMA).models.single().facts.microphone)
        for (invalid in listOf("{}", "{\"wirelessPcmOnlyByDefault\": \"true\"}",
            "{\"wirelessPcmOnlyByDefault\": null}", "{\"wirelessPcmOnlyByDefault\": true, \"unknown\": false}")) {
            assertThrows(GradleException::class.java) {
                HeadUnitProfileSchemaParser.parse(VALID_SCHEMA.replace("\"display\": {",
                    "\"microphone\": $invalid, \"display\": {"))
            }
        }
    }

    @Test
    fun audioSchemaUsesPublicRoutesWithZeroToNineteenChannelsAndOptionalFocus() {
        val json = VALID_SCHEMA.replace("\"display\": {", "\"audio\": {\"navigation\": {\"channel\": 0}, \"assistant\": {\"channel\": 19, \"requestFocus\": true}}, \"display\": {")
        val audio = requireNotNull(HeadUnitProfileSchemaParser.parse(json).models.single().facts.audio)
        assertEquals(HeadUnitProfileSchema.AudioRoute(0, true), audio.navigation)
        assertEquals(HeadUnitProfileSchema.AudioRoute(19, true), audio.assistant)
        assertEquals(HeadUnitProfileSchema.AudioRoute(null, false), audio.phone)
        for (invalid in listOf("-1", "20", "1.5", "\"10\"")) {
            assertThrows(GradleException::class.java) { HeadUnitProfileSchemaParser.parse(json.replace("\"channel\": 0", "\"channel\": $invalid")) }
        }
        assertThrows(GradleException::class.java) {
            HeadUnitProfileSchemaParser.parse(json.replace("\"assistant\"", "\"media\""))
        }
    }
    @Test
    fun videoDefaultsPreserveFalseAndRejectInvalidDeclarations() {
        val json = VALID_SCHEMA.replace("\"display\": {", "\"video\": {\"hevcEnabledByDefault\": false}, \"display\": {")
        val schema = HeadUnitProfileSchemaParser.parse(json)
        assertEquals(false, schema.models.single().facts.video?.hevcEnabledByDefault)
        val generated = HeadUnitProfileKotlinGenerator.generate("com.geekplay.test", "Profiles", schema)
        assertTrue("HeadUnitVideoProfile(hevcEnabledByDefault = false)" in generated)
        assertEquals(null, HeadUnitProfileSchemaParser.parse(VALID_SCHEMA).models.single().facts.video)
        for (invalid in listOf("{}", "{\"hevcEnabledByDefault\": \"false\"}", "{\"hevcEnabledByDefault\": null}")) {
            assertThrows(GradleException::class.java) {
                HeadUnitProfileSchemaParser.parse(json.replace("{\"hevcEnabledByDefault\": false}", invalid))
            }
        }
    }

    @Test
    fun vehicleFactsContainOnlyTheExplicitVehicleType() {
        for (type in listOf("ELECTRIC", "COMBUSTION", "HYBRID")) {
            val schema = HeadUnitProfileSchemaParser.parse(VALID_SCHEMA.replace(
                "\"type\": \"ELECTRIC\"",
                "\"type\": \"$type\"",
            ))
            val vehicle = requireNotNull(schema.models.single().facts.vehicle)
            assertEquals(type, vehicle.type)
            val generated = HeadUnitProfileKotlinGenerator.generate("com.geekplay.test", "Profiles", schema)
            assertTrue("type = VehicleType.$type" in generated)
        }
        assertThrows(GradleException::class.java) {
            HeadUnitProfileSchemaParser.parse(VALID_SCHEMA.replace("\"type\": \"ELECTRIC\"", "\"type\": \"unknown\""))
        }
    }

    @Test
    fun uiRegressionReferenceSizeIsOptionalWithoutChangingOrientation() {
        val schema = HeadUnitProfileSchemaParser.parse(
            VALID_SCHEMA.replace("\"widthPixels\": 1920,", "")
                .replace("\"heightPixels\": 720,", ""),
        )
        val display = requireNotNull(schema.models.single().facts.display)
        assertEquals(null, display.widthPixels)
        assertEquals(null, display.heightPixels)
        assertEquals("FIXED_LANDSCAPE", display.orientation)
    }

    @Test
    fun validHierarchyGeneratesAnExplicitImmutableCatalog() {
        val schema = HeadUnitProfileSchemaParser.parse(VALID_SCHEMA)

        val generated = HeadUnitProfileKotlinGenerator.generate(
            packageName = "com.geekplay.generated",
            objectName = "GeneratedProfiles",
            schema = schema,
        )

        assertEquals(5, schema.schemaVersion)
        assertEquals("maker", schema.manufacturers.single().id)
        assertTrue(generated.contains("internal object GeneratedProfiles"))
        assertTrue(generated.contains("HeadUnitProfileId(\"maker.model.firmware\")"))
        assertTrue(generated.contains("HeadUnitCapability.VEHICLE_STATUS"))
        assertTrue(generated.contains("type = VehicleType.ELECTRIC"))
        assertTrue(generated.contains("DisplaySize(1920, 720)"))
        assertTrue(generated.contains("HeadUnitBuildProfileMatch("))
        assertTrue(generated.contains("fingerprintPrefixes = setOf("))
        assertTrue(generated.contains("fun profileFor(buildIdentity: HeadUnitBuildIdentity)"))
    }

    @Test
    fun omittedPerformanceFieldsUseStableFreshInstallDefaults() {
        val schema = HeadUnitProfileSchemaParser.parse(
            VALID_SCHEMA.replaceFirst(
                """"systemFamily": "system"""",
                """"systemFamily": "system",
                  "facts": {"performance": {}}""",
            ),
        )

        assertEquals(
            300,
            requireNotNull(schema.platforms.single().facts.performance)
                .mainMediaAudioBufferDurationMs,
        )
        assertEquals(
            30,
            requireNotNull(schema.platforms.single().facts.performance)
                .targetVideoFrameRate,
        )
    }

    @Test
    fun audioFactsGenerateTypedRoutesAndOemMixingRequiresNavigationParameters() {
        val withAudio = VALID_SCHEMA.replace(
            "\"capabilities\": [\"VEHICLE_STATUS\"]",
            """"audio": {"assistant": {"channel": 9, "requestFocus": true}, "phone": {"channel": 6, "requestFocus": true},
              "navigation": {"channel": 10, "requestFocus": true}},
              "capabilities": ["VEHICLE_STATUS", "OEM_NAVIGATION_MIXING", "HUD_NAVIGATION"]""",
        )
        val parsed = HeadUnitProfileSchemaParser.parse(withAudio)
        assertEquals(9, parsed.models.single().facts.audio?.assistant?.channel)
        assertEquals(HeadUnitProfileSchema.AudioRoute(10, true), parsed.models.single().facts.audio?.navigation)
        val generated = HeadUnitProfileKotlinGenerator.generate("com.geekplay.test", "Profiles", parsed)
        assertTrue("AudioOutputRoute(" in generated)
        assertTrue("HeadUnitCapability.HUD_NAVIGATION" in generated)
        assertThrows(GradleException::class.java) {
            HeadUnitProfileSchemaParser.parse(withAudio.replace("\"channel\": 10", "\"channel\": -1"))
        }
        assertThrows(GradleException::class.java) {
            HeadUnitProfileSchemaParser.parse(VALID_SCHEMA.replace("VEHICLE_STATUS", "OEM_NAVIGATION_MIXING"))
        }
    }

    @Test
    fun unknownFieldsAndUnknownEnumValuesFailTheBuild() {
        assertThrows(GradleException::class.java) {
            HeadUnitProfileSchemaParser.parse(
                VALID_SCHEMA.replace(
                    "\"schemaVersion\": 5,",
                    "\"schemaVersion\": 5, \"unexpectedAlias\": true,",
                ),
            )
        }
        assertThrows(GradleException::class.java) {
            HeadUnitProfileSchemaParser.parse(
                VALID_SCHEMA.replace("VEHICLE_STATUS", "HIDDEN_VENDOR_MAGIC"),
            )
        }
    }

    @Test
    fun duplicateExactIdentitiesAndMissingParentsFailBeforeCodeGeneration() {
        assertThrows(GradleException::class.java) {
            HeadUnitProfileSchemaParser.parse(
                VALID_SCHEMA.replace(
                    "\"variants\": [",
                    "\"variants\": [" +
                        """
                        {
                          "profileId": "maker.duplicate.firmware",
                          "manufacturer": "maker",
                          "platform": "platform",
                          "model": "model",
                          "systemFamily": "system",
                          "variant": "firmware"
                        },
                        """.trimIndent(),
                ),
            )
        }
        assertThrows(GradleException::class.java) {
            HeadUnitProfileSchemaParser.parse(
                VALID_SCHEMA.replace(
                    "\"platform\": \"platform\",\n      \"model\"",
                    "\"platform\": \"missing\",\n      \"model\"",
                ),
            )
        }
    }

    @Test
    fun capabilityCanHaveOnlyOneStaticOwnerAlongAResolvedVariant() {
        assertThrows(GradleException::class.java) {
            HeadUnitProfileSchemaParser.parse(
                VALID_SCHEMA.replace(
                    "\"presentation\": {\"defaultVehicleName\": \"Vehicle\"}",
                    "\"presentation\": {\"defaultVehicleName\": \"Vehicle\"}, " +
                        "\"capabilities\": [\"VEHICLE_STATUS\"]",
                ),
            )
        }
    }

    @Test
    fun buildMatchesMustBeSpecificAndUnambiguous() {
        assertThrows(GradleException::class.java) {
            HeadUnitProfileSchemaParser.parse(
                VALID_SCHEMA.replace(
                    """"models": ["Model"],""",
                    """"models": [],""",
                ).replace(
                    """"fingerprintPrefixes": ["Maker/"]""",
                    """"fingerprintPrefixes": []""",
                ),
            )
        }
        val overlap = assertThrows(GradleException::class.java) {
            HeadUnitProfileSchemaParser.parse(
                VALID_SCHEMA.replace(
                    "\"variants\": [",
                    "\"variants\": [" +
                        VALID_VARIANT.replace(
                            "maker.model.firmware",
                            "maker.model.other-firmware",
                        ).replace(
                            "\"variant\": \"firmware\"",
                            "\"variant\": \"other-firmware\"",
                        ).replace(
                            "\"Maker/\"",
                            "\"Maker/product/\"",
                        ) + ",",
                ),
            )
        }
        assertTrue(
            requireNotNull(overlap.message).contains(
                "Head-unit Android build matches overlap",
            ),
        )
    }

    private companion object {
        val VALID_VARIANT = """
            {
              "profileId": "maker.model.firmware",
              "manufacturer": "maker",
              "platform": "platform",
              "model": "model",
              "systemFamily": "system",
              "variant": "firmware",
              "androidBuild": {
                "brands": ["Maker"],
                "models": ["Model"],
                "fingerprintPrefixes": ["Maker/"]
              }
            }
        """.trimIndent()

        val VALID_SCHEMA = """
            {
              "schemaVersion": 5,
              "manufacturers": [
                {
                  "id": "maker",
                  "facts": {
                    "presentation": {"defaultVehicleName": "Vehicle"}
                  }
                }
              ],
              "platforms": [
                {
                  "manufacturer": "maker",
                  "id": "platform",
                  "systemFamily": "system"
                }
              ],
              "models": [
                {
                  "manufacturer": "maker",
                  "platform": "platform",
                  "id": "model",
                  "facts": {
                    "display": {
                      "widthPixels": 1920,
                      "heightPixels": 720,
                      "orientation": "FIXED_LANDSCAPE"
                    },
                    "capabilities": ["VEHICLE_STATUS"],
                    "vehicle": {"type": "ELECTRIC"}
                  }
                }
              ],
              "variants": [
                {
                  "profileId": "maker.model.firmware",
                  "manufacturer": "maker",
                  "platform": "platform",
                  "model": "model",
                  "systemFamily": "system",
                  "variant": "firmware",
                  "androidBuild": {
                    "brands": ["Maker"],
                    "models": ["Model"],
                    "fingerprintPrefixes": ["Maker/"]
                  }
                }
              ]
            }
        """.trimIndent()
    }
}
