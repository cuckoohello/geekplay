package com.geekplay.buildlogic

import org.gradle.api.GradleException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerateHeadUnitProfilesTaskTest {
    @Test
    fun validHierarchyGeneratesAnExplicitImmutableCatalog() {
        val schema = HeadUnitProfileSchemaParser.parse(VALID_SCHEMA)

        val generated = HeadUnitProfileKotlinGenerator.generate(
            packageName = "com.geekplay.generated",
            objectName = "GeneratedProfiles",
            schema = schema,
        )

        assertEquals(1, schema.schemaVersion)
        assertEquals("maker", schema.manufacturers.single().id)
        assertTrue(generated.contains("internal object GeneratedProfiles"))
        assertTrue(generated.contains("HeadUnitProfileId(\"maker.model.firmware\")"))
        assertTrue(generated.contains("HeadUnitCapability.VEHICLE_STATUS"))
        assertTrue(generated.contains("VehicleChargingConnector.GB_T"))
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
            60,
            requireNotNull(schema.platforms.single().facts.performance)
                .targetVideoFrameRate,
        )
    }

    @Test
    fun unknownFieldsAndUnknownEnumValuesFailTheBuild() {
        assertThrows(GradleException::class.java) {
            HeadUnitProfileSchemaParser.parse(
                VALID_SCHEMA.replace(
                    "\"schemaVersion\": 1,",
                    "\"schemaVersion\": 1, \"unexpectedAlias\": true,",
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
              "schemaVersion": 1,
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
                    "vehicleStatus": {"chargingConnectors": ["GB_T"]}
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
