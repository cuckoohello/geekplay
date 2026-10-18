package com.geekplay.buildlogic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchitectureBoundaryPluginTest {
    @Test
    fun currentAllowedDependencyShapeHasNoViolations() {
        assertTrue(
            findViolations(
                mapOf(
                    ":projection-model" to emptySet(),
                    ":product-settings" to
                        setOf(":projection-model", ":vehicle-domain"),
                    ":projection-runtime" to
                        setOf(":projection-model", ":vehicle-domain"),
                    ":host-ui-model" to
                        setOf(":product-settings", ":projection-model", ":vehicle-domain"),
                    ":projection-application" to
                        setOf(
                            ":projection-model",
                            ":projection-recovery",
                            ":projection-runtime",
                            ":vehicle-domain",
                        ),
                    ":projection-recovery" to setOf(":projection-model"),
                    ":vehicle-domain" to emptySet(),
                    ":platform-android" to setOf(":vehicle-domain"),
                    ":projection-presentation-android" to
                        setOf(":projection-model", ":vehicle-domain"),
                    ":ui-host" to setOf(":projection-model", ":vehicle-domain"),
                    ":ui-geekplay" to setOf(":ui-host"),
                    ":ui-xcertplay" to setOf(":ui-host"),
                    ":protocol-carplay" to
                        setOf(":projection-model", ":vehicle-domain", ":platform-android"),
                    ":protocol-carlife" to
                        setOf(":vehicle-domain", ":platform-android", ":transport-runtime"),
                ),
            ).isEmpty(),
        )
    }

    @Test
    fun forbiddenProtocolAndUiEdgesAreReported() {
        val violations = findViolations(
            mapOf(
                ":projection-model" to setOf(":protocol-carplay"),
                ":product-settings" to setOf(":ui-host"),
                ":projection-runtime" to setOf(":protocol-carlife"),
                ":host-ui-model" to setOf(":ui-host"),
                ":projection-application" to setOf(":protocol-carplay"),
                ":projection-recovery" to setOf(":platform-android"),
                ":vehicle-domain" to setOf(":platform-android"),
                ":platform-android" to setOf(":core"),
                ":projection-presentation-android" to setOf(":app"),
                ":protocol-carlife" to setOf(":core", ":protocol-carplay"),
                ":ui-host" to setOf(":protocol-carplay", ":platform-gkui"),
                ":ui-geekplay" to
                    setOf(":protocol-carplay", ":product-settings", ":ui-xcertplay"),
                ":ui-xcertplay" to
                    setOf(":platform-byd", ":product-settings", ":ui-geekplay"),
                ":protocol-carplay" to setOf(":protocol-carlife"),
                ":platform-gkui" to emptySet(),
            ),
        )

        assertEquals(14, violations.size)
        assertTrue(violations.any { it.startsWith(":projection-model") })
        assertTrue(violations.any { it.startsWith(":product-settings") })
        assertTrue(violations.any { it.startsWith(":projection-runtime") })
        assertTrue(violations.any { it.startsWith(":host-ui-model") })
        assertTrue(violations.any { it.startsWith(":projection-application") })
        assertTrue(violations.any { it.startsWith(":projection-recovery") })
        assertTrue(violations.any { it.startsWith(":vehicle-domain") })
        assertTrue(violations.any { it.startsWith(":platform-android") })
        assertTrue(
            violations.any { it.startsWith(":projection-presentation-android") },
        )
        assertTrue(violations.any { it.startsWith(":protocol-carlife") })
        assertTrue(violations.any { it.startsWith(":ui-host") })
        assertTrue(violations.any { it.startsWith(":ui-geekplay") })
        assertTrue(violations.any { it.startsWith(":ui-xcertplay") })
        assertTrue(
            violations.any {
                it.startsWith(":ui-geekplay") && ":product-settings" in it
            },
        )
        assertTrue(
            violations.any {
                it.startsWith(":ui-xcertplay") && ":product-settings" in it
            },
        )
    }

}
