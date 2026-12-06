package com.geekplay

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class HostWindowConfigurationTest {
    @Test
    fun visibleActivitiesFollowTheUserOrientationWithoutLetterboxing() {
        val document = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(projectFile("app/src/main/AndroidManifest.xml"))
        val activities = document.getElementsByTagName("activity")
        val expected = setOf(
            "com.geekplay.ProjectionHostActivity",
        )
        val actual = buildMap {
            for (index in 0 until activities.length) {
                val element = activities.item(index) as Element
                val name = element.androidAttribute("name")
                if (name in expected) {
                    put(
                        name,
                        element.androidAttribute("screenOrientation") to
                            element.androidAttribute("resizeableActivity"),
                    )
                }
            }
        }

        assertEquals(expected, actual.keys)
        actual.forEach { (name, values) ->
            assertEquals("$name orientation", "fullUser", values.first)
            assertEquals("$name resizable", "true", values.second)
        }
        val manifestActivities = (0 until activities.length)
            .map { (activities.item(it) as Element).androidAttribute("name") }
            .toSet()
        assertEquals(
            setOf("com.geekplay.ProjectionHostActivity"),
            manifestActivities.filter { it.endsWith("HostActivity") }.toSet(),
        )
        assertEquals(
            setOf("ProjectionHostActivity.kt"),
            projectRoot()
                .resolve("app/src/main/java/com/geekplay")
                .listFiles()
                .orEmpty()
                .map(File::getName)
                .filter { it.endsWith("HostActivity.kt") }
                .toSet(),
        )

        val protocolUiDocument = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(projectFile("protocol-carplay-ui/src/main/AndroidManifest.xml"))
        val protocolActivities =
            protocolUiDocument.getElementsByTagName("activity")
        assertEquals(1, protocolActivities.length)
        val crop = protocolActivities.item(0) as Element
        assertEquals(
            "com.geekplay.protocol.carplay.ui.CarPlayImageCropActivity",
            crop.androidAttribute("name"),
        )
        assertEquals("fullUser", crop.androidAttribute("screenOrientation"))
    }

    @Test
    fun canonicalHostRootAloneConstructsHostLifecycleOwners() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val canonical = sourceDirectory.resolve("ProjectionHostActivity.kt").readText()
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        val hostRoot = canonical + "\n" + store
        val coordinators = listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        ).associate { it.name to it.readText() }
        val owners = listOf(
            "GeekPlayUiMountController" to Regex("""GeekPlayUiMountController\s*\("""),
            "HostProtocolPresentationMountController" to
                Regex("""HostProtocolPresentationMountController\s*\("""),
            "AndroidVehicleInputAdapter" to Regex("""AndroidVehicleInputAdapter\s*\("""),
        )

        owners.forEach { (owner, constructor) ->
            assertTrue(
                "ProjectionHostActivity/HostStore must own $owner",
                constructor.containsMatchIn(hostRoot),
            )
            coordinators.forEach { (name, source) ->
                assertTrue(
                    "$name must not construct $owner",
                    !constructor.containsMatchIn(source),
                )
            }
        }
    }

    @Test
    fun hostStoreEncapsulatesTheHostUiMountOwner() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        val coordinators = listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        )

        listOf(
            "private val uiMountController: GeekPlayUiMountController",
            "val mountedHostUi: HostUiShell?",
            "fun mountHostUi(",
            "uiMountController.mount(",
        ).forEach { ownershipMarker ->
            assertTrue(
                "HostStore is missing UI mount ownership: $ownershipMarker",
                ownershipMarker in store,
            )
        }
        coordinators.forEach { file ->
            val source = file.readText()
            assertTrue(
                "${file.name} must mount the product UI through HostStore",
                "activity.hostStore.mountHostUi(" in source,
            )
            assertTrue(
                "${file.name} must read the mounted shell through HostStore",
                "activity.hostStore.mountedHostUi" in source,
            )
            assertTrue(
                "${file.name} still reaches through to the UI mount owner",
                "activity.hostStore.uiMountController" !in source,
            )
        }
    }

    @Test
    fun canonicalActivityMountsOneProtocolNeutralHostStore() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val canonical = sourceDirectory.resolve("ProjectionHostActivity.kt").readText()
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()

        assertTrue("Activity must own the host store", "lateinit var hostStore" in canonical)
        assertTrue("Activity must mount the host store", "HostStore(" in canonical)
        assertTrue(
            "HostStore must mount one typed protocol lifecycle delegate",
            "private var delegate: HostProtocolCoordinator?" in store &&
                "fun mount(delegate: HostProtocolCoordinator)" in store,
        )
        assertTrue(
            "Activity must resolve protocol delegates through HostStore",
            "hostStore.protocolRegistration(" in canonical &&
                "hostStore.protocolRegistrations" !in canonical,
        )
        assertTrue(!store.contains("""ProtocolId("carplay")"""))
        assertTrue(!store.contains("""ProtocolId("carlife")"""))
    }

    @Test
    fun protocolVerticalsOwnTheirProtocolSpecificPermissionContracts() {
        data class Ownership(
            val protocol: String,
            val coordinator: String,
            val controller: String,
            val markers: List<String>,
        )

        listOf(
            Ownership(
                protocol = "CarPlay",
                coordinator = "CarPlayProtocolCoordinator.kt",
                controller =
                    "protocol-carplay/src/main/java/com/geekplay/protocol/carplay/" +
                        "AndroidCarPlayStartupPrerequisiteController.kt",
                markers = listOf(
                    "RequestMultiplePermissions()",
                    "CarPlayVpnService.prepare(",
                    "private fun requestVpnConsent(",
                ),
            ),
            Ownership(
                protocol = "CarLife",
                coordinator = "CarLifeProtocolCoordinator.kt",
                controller =
                    "protocol-carlife/src/main/java/com/geekplay/protocol/carlife/" +
                        "AndroidCarLifeStartupPrerequisiteController.kt",
                markers = listOf(
                    "RequestMultiplePermissions()",
                    "locationPermission.launch(",
                ),
            ),
        ).forEach { ownership ->
            val coordinator = projectFile(
                "app/src/main/java/com/geekplay/${ownership.coordinator}",
            ).readText()
            val controller = projectFile(ownership.controller).readText()

            assertTrue(
                "${ownership.protocol} coordinator must delegate startup prerequisites",
                "Android${ownership.protocol}StartupPrerequisiteController(" in coordinator,
            )
            ownership.markers.forEach { ownershipMarker ->
                assertTrue(
                    "${ownership.protocol} vertical must own $ownershipMarker",
                    ownershipMarker in controller,
                )
                assertTrue(
                    "${ownership.protocol} coordinator still owns $ownershipMarker",
                    ownershipMarker !in coordinator,
                )
            }
        }
    }

    @Test
    fun protocolCoordinatorsShareTheStoreOwnedSettingsDraft() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        assertTrue("Shared microphone permission and test must have one host owner",
            "HostSettingsCommand.ToggleMicrophoneTest ->" in store &&
                "wirelessPermissions.request(listOf(android.Manifest.permission.RECORD_AUDIO))" in store)
        assertTrue("Protocol startup must not retain a second gain-test permission path",
            "requestMicrophoneForGainTest" !in projectFile(
                "protocol-carplay/src/main/java/com/geekplay/protocol/carplay/AndroidCarPlayStartupPrerequisiteController.kt").readText())
        val controller = sourceDirectory.resolve("HostSettingsController.kt").readText()
        assertTrue("HostStore must own one settings controller", "val settings by lazy" in store)
        listOf(
            "fun beginEdit(",
            "fun saveDraft(",
            "fun cancelDraft(",
        ).forEach { operation ->
            assertTrue(
                "settings controller must own the complete transaction operation $operation",
                operation in controller,
            )
        }
        listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        ).forEach { file ->
            val source = file.readText()
            assertEquals(
                "${file.name} must not own ProductSettings state",
                0,
                Regex("""private\s+(?:@Volatile\s+)?var\s+productSettings\s*=""")
                    .findAll(source)
                    .count(),
            )
            assertTrue(
                "${file.name} must delegate settings ownership to HostStore",
                "activity.hostStore.settings" in source,
            )
            assertTrue(
                "${file.name} must not own a parallel settings transaction",
                "settingsBaseline" !in source &&
                    "HostSettingsSession" !in source,
            )
            listOf(
                "projectionSettings",
                "hostSettings",
                "audioSettings",
                "performanceSettings",
                "networkSettings",
                "carPlaySettings",
            ).forEach { field ->
                assertTrue(
                    "${file.name} must derive $field from productSettings",
                    !Regex("""private\s+var\s+$field\s*=""").containsMatchIn(source),
                )
            }
        }
    }

    @Test
    fun protocolCatalogDoesNotOwnAndroidActivityRouting() {
        val catalogSource = projectFile(
            "app/src/main/java/com/geekplay/HostProtocolCatalog.kt",
        ).readText()
        val routes = listOf(
            "ProjectionLauncherActivity.kt",
            "UsbProjectionRouterActivity.kt",
            "WirelessProjectionAutoStartCoordinator.kt",
            "BootReceiver.kt",
        ).map {
            projectFile("app/src/main/java/com/geekplay/$it").readText()
        }

        assertTrue(!catalogSource.contains("activityClass"))
        routes.forEach { route ->
            assertTrue(route.contains("ProjectionHostActivity::class.java"))
            assertTrue(!route.contains(".activityClass"))
        }
    }

    @Test
    fun genericModulesDoNotNameVendorRecoveryImplementations() {
        listOf(
            "platform-host/src/main/java",
            "projection-recovery/src/main/java",
            "projection-application/src/main/java",
            "projection-model/src/main/java",
            "projection-presentation-android/src/main/java",
            "ui-host/src/main/java",
            "vehicle-domain/src/main/java",
            "product-settings/src/main/java",
            "protocol-carplay/src/main/java",
            "protocol-carlife/src/main/java",
        ).forEach { relative ->
            val vendorReferences = projectRoot().resolve(relative)
                .walkTopDown()
                .filter(File::isFile)
                .filter { it.extension == "kt" }
                .flatMap { file ->
                    listOf(
                        "gk" + "ui",
                        "g" + "oc",
                        "ec" + "arx",
                        "di" + "link",
                    ).asSequence().flatMap { vendor ->
                        Regex("""(?i)\b${Regex.escape(vendor)}\b""")
                            .findAll(file.readText())
                    }
                        .map { "${file.relativeTo(projectRoot())}:${it.value}" }
                }
                .toList()
            assertTrue(
                "$relative leaks vendor identities: $vendorReferences",
                vendorReferences.isEmpty(),
            )
        }
    }

    @Test
    fun applicationCompositionRootOnlyRegistersVendorPlatforms() {
        val application = projectFile(
            "app/src/main/java/com/geekplay/ProjectionHostApplication.kt",
        ).readText()
        val vendorTokens = listOf(
            "Gk" + "ui",
            "B" + "yd",
        )

        assertTrue("app must own the explicit platform router", "HeadUnitPlatformRouter(" in application)
        vendorTokens.forEach { vendor ->
            assertTrue(
                "app must only reference the $vendor registration",
                Regex("""\b${vendor}HeadUnitPlatformRegistration\b""")
                    .findAll(application)
                    .count() == 2,
            )
            assertTrue("$vendor implementation leaked into app", "${vendor}Platform" !in application)
            assertTrue("$vendor profile leaked into app", "${vendor}HeadUnitProfiles" !in application)
        }
    }

    @Test
    fun wirelessAutoStartDoesNotReceiveTheApplicationCompositionRoot() {
        val coordinator = projectFile(
            "app/src/main/java/com/geekplay/WirelessProjectionAutoStartCoordinator.kt",
        ).readText()

        assertTrue("auto-start must consume ProjectionApplication", "ProjectionApplication" in coordinator)
        assertTrue(
            "auto-start must consume a typed settings provider",
            "settings: () -> ProductSettings" in coordinator,
        )
        assertTrue(
            "auto-start must consume explicit registrations",
            "registrations: HostProtocolRegistrationCatalog" in coordinator,
        )
        assertTrue(
            "auto-start still receives the application dependency bag",
            "ProjectionHostApplication" !in coordinator,
        )
        assertTrue(
            "auto-start still constructs its own settings store",
            "AndroidProductSettingsStore" !in coordinator,
        )
    }

    @Test
    fun hostCatalogDoesNotEnumerateShippedMethodAvailability() {
        val catalog = projectFile(
            "app/src/main/java/com/geekplay/HostProtocolCatalog.kt",
        ).readText()

        val objectBody = catalog.substringAfter("internal object HostProtocolCatalog")
        assertTrue(
            "central catalog still exposes a shipped-protocol availability matrix",
            !Regex("""\n    fun availability\(""").containsMatchIn(objectBody),
        )
        assertTrue(
            "CarLife registration must own hotspot availability",
            projectFile(
                "app/src/main/java/com/geekplay/CarLifeHostProtocolIntegration.kt",
            ).readText().let { integration ->
                "override fun availability(" in integration &&
                    "networkPolicy.validationError(selected.network)" in integration
            },
        )
        val carPlay = projectFile(
            "app/src/main/java/com/geekplay/CarPlayProtocolCoordinator.kt",
        ).readText()
        val carLife = projectFile(
            "app/src/main/java/com/geekplay/CarLifeProtocolCoordinator.kt",
        ).readText()
        assertTrue("CarPlay coordinator still builds availability", "HostProtocolCatalog.availability" !in carPlay)
        assertTrue("CarLife coordinator still builds availability", "HostProtocolCatalog.availability" !in carLife)
    }

    @Test
    fun rootProtocolCatalogOnlyListsCompleteVerticalIntegrations() {
        val catalog = projectFile(
            "app/src/main/java/com/geekplay/HostProtocolCatalog.kt",
        ).readText().substringAfter("internal object HostProtocolCatalog")

        assertTrue("CarPlay aggregate is not listed explicitly", "carPlayHostProtocolIntegration()" in catalog)
        assertTrue("CarLife aggregate is not listed explicitly", "carLifeHostProtocolIntegration()" in catalog)
        listOf(
            "CarPlayConnectionMethods",
            "CarLifeConnectionMethods",
            "ConnectionMethodId(",
            "override fun availability(",
            "override fun usbMethod(",
            "createDiscoveryProviders(",
            "HostUiR.string",
        ).forEach { protocolDetail ->
            assertTrue(
                "composition root contains protocol detail $protocolDetail",
                protocolDetail !in catalog,
            )
        }
    }

    @Test
    fun protocolRuntimeCompositionBelongsToCompleteVerticalIntegrations() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val aggregate = sourceDirectory.resolve("HostProtocolCatalog.kt").readText()
        val application = sourceDirectory.resolve("ProjectionHostApplication.kt").readText()
        val carPlay = sourceDirectory.resolve("CarPlayHostProtocolIntegration.kt").readText()
        val carLife = sourceDirectory.resolve("CarLifeHostProtocolIntegration.kt").readText()

        assertTrue(
            "complete protocol aggregates must require a runtime factory",
            "val runtime: HostProtocolRuntimeFactory," in aggregate &&
                "UnavailableHostProtocolRuntimeFactory" !in aggregate,
        )
        assertTrue(
            "runtime catalog must derive from the complete protocol aggregate",
            "integrations.map { integration ->" in aggregate &&
                "integration.runtime.createRegistration(environment)" in aggregate,
        )
        assertTrue(
            "CarPlay aggregate does not own its runtime construction",
            "carPlayRuntimeRegistration" in carPlay &&
                "CarPlaySessionFactory.create(" in carPlay,
        )
        assertTrue(
            "CarLife aggregate does not own its runtime construction",
            "carLifeRuntimeRegistration" in carLife &&
                "CarLifeSessionFactory.create(" in carLife,
        )
        listOf(
            "CarPlaySessionFactory",
            "CarLifeSessionFactory",
            "carPlayRuntimeRegistration",
            "carLifeRuntimeRegistration",
            "projectionRuntimeCatalog(",
        ).forEach { protocolRuntimeDetail ->
            assertTrue(
                "application composition root names protocol runtime detail $protocolRuntimeDetail",
                protocolRuntimeDetail !in application,
            )
        }
        assertTrue(
            "parallel central runtime catalog source must stay deleted",
            !sourceDirectory.resolve("HostProjectionRuntimeCatalog.kt").exists(),
        )
    }

    @Test
    fun protocolSettingsDefaultsBelongToProtocolRegistrations() {
        val application = projectFile(
            "app/src/main/java/com/geekplay/ProjectionHostApplication.kt",
        ).readText()
        val aggregate = projectFile(
            "app/src/main/java/com/geekplay/HostProtocolCatalog.kt",
        ).readText()
        val registration = projectFile(
            "product-settings/src/main/java/com/geekplay/configuration/" +
                "ProtocolSettingsRegistration.kt",
        ).readText()

        assertTrue(
            "protocol settings registration must compile its fresh-install value",
            "fun freshInstallDefaults(" in registration &&
                "fun addFreshInstallDefaults(" in registration,
        )
        assertTrue(
            "protocol aggregate must compose protocol-owned defaults",
            "fun freshInstallProtocolSettings(" in aggregate &&
                "registration.addFreshInstallDefaults(" in aggregate,
        )
        listOf(
            "CarPlaySettings",
            "CarLifeSettings",
            "compileHeadUnitCarPlaySettingsDefaults",
            "compileHeadUnitCarLifeSettingsDefaults",
        ).forEach { protocolDefaultDetail ->
            assertTrue(
                "application composition root names protocol default detail $protocolDefaultDetail",
                protocolDefaultDetail !in application,
            )
        }
    }

    @Test
    fun canonicalHostRootsDoNotNameShippedProtocolImplementations() {
        val sourceDirectory = projectRoot().resolve("app/src/main/java/com/geekplay")
        listOf(
            "ProjectionHostApplication.kt",
            "ProjectionHostActivity.kt",
            "HostProtocolCoordinator.kt",
            "HeadUnitProductSettingsDefaults.kt",
        ).forEach { fileName ->
            val source = sourceDirectory.resolve(fileName).readText()
            listOf(
                "CarPlay",
                "CarLife",
                "carPlay",
                "carLife",
                "protocol.carplay",
                "protocol.carlife",
            ).forEach { protocolDetail ->
                assertTrue(
                    "$fileName names shipped-protocol detail $protocolDetail",
                    protocolDetail !in source,
                )
            }
        }
    }

    @Test
    fun protocolCoordinatorsDoNotNamePeerProtocols() {
        val sourceDirectory = projectRoot().resolve("app/src/main/java/com/geekplay")
        val carPlay = sourceDirectory.resolve("CarPlayProtocolCoordinator.kt").readText()
        val carLife = sourceDirectory.resolve("CarLifeProtocolCoordinator.kt").readText()

        listOf(
            "ProtocolId(\"carlife\")",
            "CarLifeConnectionMethods",
            "carLifeNetworkModesForApiLevel",
            "switchToCarLife",
        ).forEach { peerDetail ->
            assertTrue(
                "CarPlay coordinator names peer detail $peerDetail",
                peerDetail !in carPlay,
            )
        }
        listOf(
            "ProtocolId(\"carplay\")",
            "CarPlayConnectionMethods",
            "switchToCarPlay",
        ).forEach { peerDetail ->
            assertTrue(
                "CarLife coordinator names peer detail $peerDetail",
                peerDetail !in carLife,
            )
        }
    }

    @Test
    fun protocolIdentityHasOneProductionDeclarationPerVertical() {
        val productionRoots = listOf(
            projectRoot().resolve("protocol-carplay/src/main"),
            projectRoot().resolve("protocol-carplay-ui/src/main"),
            projectRoot().resolve("protocol-carlife/src/main"),
            projectRoot().resolve("app/src/main/java/com/geekplay"),
        )
        val files = productionRoots.flatMap { root ->
            root.walkTopDown()
                .filter(File::isFile)
                .filter { it.extension == "kt" }
                .toList()
        }
        val carPlayDeclarations = files.flatMap { file ->
            Regex("""ProtocolId\("carplay"\)""")
                .findAll(file.readText())
                .map { "${file.relativeTo(projectRoot())}:${it.range.first}" }
                .toList()
        }
        val carLifeDeclarations = files.flatMap { file ->
            Regex("""ProtocolId\("carlife"\)""")
                .findAll(file.readText())
                .map { "${file.relativeTo(projectRoot())}:${it.range.first}" }
                .toList()
        }

        assertEquals(
            listOf(
                "protocol-carplay/src/main/java/com/geekplay/protocol/carplay/" +
                    "CarPlayConnectionDiscovery.kt",
            ),
            carPlayDeclarations.map { it.substringBeforeLast(":") }.distinct(),
        )
        assertEquals(1, carPlayDeclarations.size)
        assertEquals(
            listOf(
                "protocol-carlife/src/main/java/com/geekplay/protocol/carlife/" +
                    "CarLifeConnectionDiscovery.kt",
            ),
            carLifeDeclarations.map { it.substringBeforeLast(":") }.distinct(),
        )
        assertEquals(1, carLifeDeclarations.size)
    }

    @Test
    fun protocolCoordinatorsDelegateOnlySharedRecoveryUiLifetime() {
        val sourceDirectory = projectRoot().resolve("app/src/main/java/com/geekplay")
        val controller = sourceDirectory.resolve("ProjectionRecoveryUiController.kt").readText()
        val coordinators = listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt").readText(),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt").readText(),
        )

        assertTrue(
            "shared controller must own application recovery observation",
            "ProjectionRecoveryObserver(::onRecoveryStateChanged)" in controller,
        )
        assertTrue(
            "shared controller must own recovery confirmation lifetime",
            "ProjectionRecoveryConfirmationController(" in controller,
        )
        coordinators.forEach { coordinator ->
            assertTrue(
                "protocol coordinator must compose the shared recovery UI controller",
                "ProjectionRecoveryUiController(" in coordinator,
            )
            listOf(
                "ProjectionRecoveryObserver",
                "ProjectionRecoveryConfirmationController",
                "onRecoveryStateChanged",
            ).forEach { sharedUiDetail ->
                assertTrue(
                    "protocol coordinator still owns shared recovery UI detail $sharedUiDetail",
                    sharedUiDetail !in coordinator,
                )
            }
        }
        assertTrue(
            "CarPlay must retain its concrete recovery reconnect policy",
            "maybeStartRecoveryReconnect(" in coordinators[0] &&
                "CarPlaySessionController(" in coordinators[0],
        )
        assertTrue(
            "CarLife must retain its concrete recovery reconnect policy",
            "maybeStartRecoveryReconnect(" in coordinators[1] &&
                "CarLifeSessionController(" in coordinators[1],
        )
    }

    @Test
    fun productSettingsStoreDefaultsAreInjectedWithoutApplicationFallback() {
        val store = projectFile(
            "app/src/main/java/com/geekplay/AndroidSettingsStore.kt",
        ).readText()
        val application = projectFile(
            "app/src/main/java/com/geekplay/ProjectionHostApplication.kt",
        ).readText()

        assertTrue(
            "settings store still reads product defaults from Application",
            "ProjectionHostApplication" !in store,
        )
        assertTrue(
            "settings store must require explicit ProductSettings defaults",
            "private val defaults: SettingsDocument," in store,
        )
        assertTrue(
            "composition root must construct the one settings store",
            "AndroidSettingsStore(" in application &&
                "SettingsDocument(productSettingsDefaults, protocolSettingsDefaults)" in application &&
                "repairRegisteredProductSettings(" in application,
        )
        assertTrue(
            "composition root must expose one settings persistence owner",
            "internal val settingsStore by lazy" in application,
        )
    }

    @Test
    fun protocolCoordinatorsCannotReachTheApplicationCompositionRoot() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        ).forEach { file ->
            val source = file.readText()
            assertTrue(
                "${file.name} still reaches hostApplication",
                "hostApplication" !in source,
            )
            assertTrue(
                "${file.name} still reads activity.application",
                "activity.application" !in source,
            )
            assertTrue(
                "${file.name} must consume HostStore-owned ports",
                "activity.hostStore." in source,
            )
        }
        assertTrue(
            "HostStore still exposes ProjectionHostApplication",
            "val hostApplication" !in store,
        )
        assertTrue(
            "HostStore must accept explicit composition",
            "composition: HostComposition" in store,
        )
    }

    @Test
    fun hostStoreAloneOwnsSettingsTransactionCleanup() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        val coordinators = listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        )

        assertTrue(
            "HostStore must cancel an open settings transaction during close",
            "settings.discardDraftIfEditing()" in store,
        )
        coordinators.forEach { file ->
            assertTrue(
                "${file.name} duplicates settings transaction cleanup",
                "if (settingsController.isEditing) settingsController.cancelDraft()" !in
                    file.readText(),
            )
        }
    }

    @Test
    fun hostStoreOwnsTheProductExitConfirmationLifetime() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        val coordinators = listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        )

        assertTrue(
            "HostStore must own one application-exit confirmation controller",
            "private val applicationExitConfirmationDelegate = lazy" in store &&
                "ApplicationExitConfirmationController(" in store &&
                "private val applicationExitConfirmation:" in store &&
                "fun requestApplicationExit()" in store,
        )
        assertTrue(
            "HostStore must close the application-exit confirmation before its delegate",
            store.indexOf("applicationExitConfirmation.close()") in
                0 until store.indexOf("delegate?.close()"),
        )
        coordinators.forEach { file ->
            val source = file.readText()
            assertEquals(
                "${file.name} still constructs a product-wide exit confirmation",
                0,
                Regex("""ApplicationExitConfirmationController\(""")
                    .findAll(source)
                    .count(),
            )
            assertTrue(
                "${file.name} must retain its protocol-specific exit eligibility",
                "override fun canExitApplication(): Boolean" in source,
            )
            assertTrue(
                "${file.name} must retain its concrete stop transaction",
                "override fun exitApplication()" in source,
            )
        }
    }

    @Test
    fun hostStoreOwnsProductVehicleCommandReduction() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        val coordinators = listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        )

        listOf(
            "fun submitVehicleCommand(command: HostVehicleCommand): Boolean",
            "settingsSupportController.setDaytimeRunningLightEnabled(command.enabled)",
            "beginSteeringWheelLearning(command.command)",
            "replaceSteeringWheelSettings(SteeringWheelSettings.defaults())",
            "cancelSteeringWheelLearning()",
            "settings.persistDraft()",
            "fun persistSettingsDraft()",
        ).forEach { ownershipMarker ->
            assertTrue(
                "HostStore is missing product vehicle-command ownership: $ownershipMarker",
                ownershipMarker in store,
            )
        }
        val learningCapture = store
            .substringAfter("private fun captureSteeringWheelKey")
            .substringBefore("private fun replaceSteeringWheelSettings")
        assertTrue(
            "HostStore delegates learned binding persistence to the same draft path",
            "settings.persistDraft()" !in learningCapture,
        )
        coordinators.forEach { file ->
            val source = file.readText()
            assertTrue(
                "${file.name} must submit product vehicle commands to HostStore",
                "activity.hostStore.submitVehicleCommand(command)" in source,
            )
            assertTrue(
                "${file.name} must preserve validated immediate persistence after learning",
                Regex(
                    """override fun onSteeringWheelLearningCompleted\([\s\S]*?""" +
                        """activity\.hostStore\.persistSettingsDraft\(\)""",
                ).containsMatchIn(source),
            )
            listOf(
                "SteeringWheelSettings.defaults()",
                "beginSteeringWheelLearning(command.command)",
                "settingsSupportController.setDaytimeRunningLightEnabled(command.enabled)",
                "private fun persistSettingsDraft(",
            ).forEach { duplicatedProductPolicy ->
                assertTrue(
                    "${file.name} duplicates product vehicle policy $duplicatedProductPolicy",
                    duplicatedProductPolicy !in source,
                )
            }
        }
    }

    @Test
    fun hostStoreBuildsTheProductSettingsEnvelope() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        val coordinators = listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        )

        listOf(
            "fun buildSettingsUiState(",
            "productIdentity = productIdentity",
            "draft = settings.draftProduct",
            "protocolSettings = settings.draftProtocol",
            "protocolSettingsContributions = protocolRegistrations.settingsContributions",
            "availableHotspotModes = networkPolicy.availableModes",
            "val support = settingsSupportController.uiState()",
            "steeringWheelLearningCommand = steeringWheelLearningCommand",
            "appVersionName = appVersionName",
        ).forEach { ownershipMarker ->
            assertTrue(
                "HostStore is missing settings-envelope ownership: $ownershipMarker",
                ownershipMarker in store,
            )
        }
        coordinators.forEach { file ->
            val source = file.readText()
            assertTrue(
                "${file.name} must supply only its protocol settings presentation",
                "activity.hostStore.buildSettingsUiState(" in source,
            )
            listOf(
                "protocolSettingsContributions =",
                "availableHotspotModes =",
                "val support = settingsSupportController.uiState()",
                "appVersionName =",
                "canExitApplication = true",
            ).forEach { duplicatedEnvelopeFact ->
                assertTrue(
                    "${file.name} duplicates settings-envelope fact $duplicatedEnvelopeFact",
                    duplicatedEnvelopeFact !in source,
                )
            }
        }
    }

    @Test
    fun hostStoreRoutesProductMaintenanceCommands() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        val coordinators = listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        )

        listOf(
            "fun submitMaintenanceCommand(",
            "settingsSupportController.submitMaintenance(",
            "projectionControllerConfirmation.showRepair(onUnavailable)",
            "projectionControllerConfirmation.show(onUnavailable)",
            "settings.isEditing && delegate?.canExitApplication() == true",
            "else applicationExitConfirmation.show()",
            "private val applicationExitConfirmationDelegate = lazy",
        ).forEach { ownershipMarker ->
            assertTrue(
                "HostStore is missing maintenance ownership: $ownershipMarker",
                ownershipMarker in store,
            )
        }
        coordinators.forEach { file ->
            val source = file.readText()
            assertTrue(
                "${file.name} must submit product maintenance commands to HostStore",
                "activity.hostStore.submitMaintenanceCommand(" in source,
            )
            assertEquals(
                "${file.name} has unexpected direct exit-confirmation access",
                0,
                Regex("""activity\.hostStore\.applicationExitConfirmation""")
                    .findAll(source)
                    .count(),
            )
            if (file.name == "CarLifeProtocolCoordinator.kt") {
                assertTrue(
                    "CarLife back handling must request product exit through HostStore",
                    "activity.hostStore.requestApplicationExit()" in source,
                )
            }
            listOf(
                "settingsSupportController.submitMaintenance(",
                "projectionControllerConfirmation.showRepair(",
                "projectionControllerConfirmation.show(",
            ).forEach { duplicatedMaintenancePolicy ->
                assertTrue(
                    "${file.name} duplicates maintenance policy $duplicatedMaintenancePolicy",
                    duplicatedMaintenancePolicy !in source,
                )
            }
        }
    }

    @Test
    fun hostStoreOwnsProductObservationLifetime() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        val coordinators = listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        )

        listOf(
            "private val protocolObservations = mutableListOf<Closeable>()",
            "fun observeProductState(",
            "connectionDiscoveryPresenter.observe(",
            "settingsSupportController.observe(",
            "protocolObservations.forEach(Closeable::close)",
            "protocolObservations.clear()",
        ).forEach { ownershipMarker ->
            assertTrue(
                "HostStore is missing product observation ownership: $ownershipMarker",
                ownershipMarker in store,
            )
        }
        assertTrue(
            "HostStore must detach protocol callbacks before closing the protocol delegate",
            store.indexOf("protocolObservations.forEach(Closeable::close)") in
                0 until store.indexOf("delegate?.close()"),
        )
        coordinators.forEach { file ->
            val source = file.readText()
            assertTrue(
                "${file.name} must bind product observations through HostStore",
                "activity.hostStore.observeProductState(" in source,
            )
            listOf(
                "connectionDiscoveryPresenter.observe {",
                "settingsSupportController.observe {",
                "hostObservations",
            ).forEach { duplicatedObservationLifetime ->
                assertTrue(
                    "${file.name} duplicates observation lifetime $duplicatedObservationLifetime",
                    duplicatedObservationLifetime !in source,
                )
            }
        }
    }

    @Test
    fun hostStoreBuildsTheProductConnectionUiEnvelope() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        val coordinators = listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        )

        listOf(
            "fun buildConnectionUiState(",
            "snapshot: HostProtocolConnectionSnapshot",
            "protocolRegistrations.capabilities(",
            "context = activity",
            "settings = settings.draftProduct",
            "activity.getString(R.string.projection_wired_disabled_charge_only)",
            "activity.getString(R.string.projection_wireless_disabled)",
            "discovery = connectionDiscoveryPresenter.state",
        ).forEach { ownershipMarker ->
            assertTrue(
                "HostStore is missing connection-envelope ownership: $ownershipMarker",
                ownershipMarker in store,
            )
        }
        coordinators.forEach { file ->
            val source = file.readText()
            assertTrue(
                "${file.name} must consume the HostStore connection envelope",
                "activity.hostStore.buildConnectionUiState(" in source,
            )
            assertTrue(
                "${file.name} still assembles product connection inputs",
                listOf(
                    "activity.hostStore.protocolRegistrations.capabilities(",
                    "capabilities = activity.hostStore.",
                    "discovery = connectionDiscoveryPresenter.state",
                ).none(source::contains),
            )
        }
    }

    @Test
    fun hostStoreOwnsProductSystemBarPolicy() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        val coordinators = listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        )

        listOf(
            "fun applySystemBars()",
            "applySystemBars(force = false)",
            "resolveHostSystemBarsVisibility(",
            "projectionVisible = displayState.showsProjection",
            "projectionVisible = (projectionVisible || displayRecovery.stage != null)",
            "configuredHideTopBar = host.hideTopBar",
            "configuredHideBottomBar = host.hideBottomBar",
            "HostSystemBars.apply(",
        ).forEach { ownershipMarker ->
            assertTrue(
                "HostStore is missing system-bar ownership: $ownershipMarker",
                ownershipMarker in store,
            )
        }
        coordinators.forEach { file ->
            val source = file.readText()
            assertTrue(
                "${file.name} must refresh system bars with the host render",
                "activity.hostStore.renderHostUi {" in source,
            )
            assertTrue(
                "${file.name} must consume the HostStore system-bar policy",
                "activity.hostStore.applySystemBars()" in source,
            )
            listOf(
                "resolveHostSystemBarsVisibility(",
                "HostSystemBars.apply(",
                "private fun applyFullscreenMode(",
                "private fun applySystemBars(",
            ).forEach { duplicate ->
                assertTrue(
                    "${file.name} duplicates system-bar policy $duplicate",
                    duplicate !in source,
                )
            }
        }
    }

    @Test
    fun hostStoreAppliesSharedProductReducerResults() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        val coordinators = listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        )

        listOf(
            "fun applySettingsCommand(",
            "settingsCommandController.prepare(",
            "settings.setDraft(product = result.settings)",
            "fun selectProtocol(",
            "connectionCommandController.prepareProtocolSelection(",
            "fun prepareConnectionStart(",
            "connectionCommandController.prepareStart(",
            "fun resolveConnectionDestination(",
            "connectionCommandController.resolveDestination(",
            "fun connectionMethodKind(",
            "protocolCatalog.method(method)",
            "fun persistSettingsDraft()",
            "settings.persistDraft(",
            "settings.setDraft(product = ready.settings)",
            "settings.commitProduct(settings.draftProduct.normalized())",
        ).forEach { ownershipMarker ->
            assertTrue(
                "HostStore is missing product reducer ownership: $ownershipMarker",
                ownershipMarker in store,
            )
        }
        coordinators.forEach { file ->
            val source = file.readText()
            listOf(
                "activity.hostStore.applySettingsCommand(",
                "activity.hostStore.selectProtocol(",
                "activity.hostStore.prepareConnectionStart(",
                "activity.hostStore.resolveConnectionDestination(",
                "activity.hostStore.connectionMethodKind(",
                "activity.hostStore.persistSettingsDraft()",
            ).forEach { storeBoundary ->
                assertTrue(
                    "${file.name} must consume store reducer boundary $storeBoundary",
                    storeBoundary in source,
                )
            }
            listOf(
                "settingsController.setDraft(product = result.settings)",
                "settingsCommandController.prepare(",
                "connectionCommandController.prepareProtocolSelection(",
                "connectionCommandController.prepareStart(",
                "connectionCommandController.resolveDestination(",
                "activity.hostStore.protocolCatalog",
                "private fun persistSettingsDraft(",
                "settingsController.setDraft(product = prepared.settings)",
            ).forEach { duplicatedReduction ->
                assertTrue(
                    "${file.name} duplicates product reduction $duplicatedReduction",
                    duplicatedReduction !in source,
                )
            }
        }
    }

    @Test
    fun hostStoreRoutesProductConnectionDiscoveryCommands() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        val coordinators = listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        )

        listOf(
            "fun selectConnectionCandidate(",
            "connectionDiscoveryPresenter.selectCandidate(",
            "fun refreshConnectionCandidates(",
            "connectionDiscoveryPresenter.refreshCandidates(method)",
            "fun refreshSelectedConnectionCandidates(",
            "HostConnectionHomeResolver.preferredMethod(",
        ).forEach { ownershipMarker ->
            assertTrue(
                "HostStore is missing discovery command ownership: $ownershipMarker",
                ownershipMarker in store,
            )
        }
        coordinators.forEach { file ->
            val source = file.readText()
            listOf(
                "activity.hostStore.selectConnectionCandidate(",
                "activity.hostStore.refreshSelectedConnectionCandidates(",
            ).forEach { storeBoundary ->
                assertTrue(
                    "${file.name} must consume discovery boundary $storeBoundary",
                    storeBoundary in source,
                )
            }
            listOf(
                "connectionDiscoveryPresenter.selectCandidate(",
                "connectionDiscoveryPresenter.refreshCandidates(",
            ).forEach { duplicatedDiscoveryCommand ->
                assertTrue(
                    "${file.name} duplicates discovery command $duplicatedDiscoveryCommand",
                    duplicatedDiscoveryCommand !in source,
                )
            }
        }
    }

    @Test
    fun hostStoreEncapsulatesProductConnectionDiscoveryReads() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        val coordinators = listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        )

        listOf(
            "private val connectionDiscoveryPresenter: HostConnectionDiscoveryPresenter",
            "fun connectionDiscoverySnapshot(",
            "fun selectedConnectionCandidateId(",
            "fun reloadCachedConnectionCandidates(",
        ).forEach { ownershipMarker ->
            assertTrue(
                "HostStore is missing discovery read ownership: $ownershipMarker",
                ownershipMarker in store,
            )
        }
        coordinators.forEach { file ->
            val source = file.readText()
            assertTrue(
                "${file.name} still reaches through to the discovery presenter",
                "activity.hostStore.connectionDiscoveryPresenter" !in source &&
                    "connectionDiscoveryPresenter." !in source,
            )
            assertTrue(
                "${file.name} must read discovery snapshots through HostStore",
                "activity.hostStore.connectionDiscoverySnapshot(" in source,
            )
            assertTrue(
                "${file.name} must read the selected candidate through HostStore",
                "activity.hostStore.selectedConnectionCandidateId(" in source,
            )
        }
        assertTrue(
            "CarLife must reload remembered candidates through HostStore",
            "activity.hostStore.reloadCachedConnectionCandidates(" in
                sourceDirectory.resolve("CarLifeProtocolCoordinator.kt").readText(),
        )
    }

    @Test
    fun settingsControllerAloneOwnsWhetherASettingsTransactionIsOpen() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val controller = sourceDirectory.resolve("HostSettingsController.kt").readText()
        assertTrue(
            "settings controller must expose its transaction state",
            "val isEditing: Boolean" in controller,
        )

        listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        ).forEach { file ->
            val source = file.readText()
            assertTrue(
                "${file.name} must derive settings visibility from the settings transaction",
                "get() = settingsController.isEditing" in source,
            )
            assertTrue(
                "${file.name} still owns duplicate mutable settings visibility",
                !Regex("""private\s+var\s+(?:menuOpen|settingsOpen)\s*=""")
                    .containsMatchIn(source),
            )
        }
    }

    @Test
    fun sharedConfigurationDoesNotOwnProtocolSpecificSchemas() {
        val protocolNames = Regex(
            """(?i)\b(?:carplay|carlife|androidauto|android-auto|hicar|iccoa)\b""",
        )
        val references = projectRoot()
            .resolve("product-settings/src/main/java")
            .walkTopDown()
            .filter(File::isFile)
            .filter { it.extension == "kt" }
            .flatMap { file ->
                protocolNames.findAll(file.readText())
                    .map { "${file.relativeTo(projectRoot())}:${it.value}" }
            }
            .toList()

        assertTrue("configuration leaks protocol schemas: $references", references.isEmpty())
    }

    @Test
    fun genericHostUiDoesNotOwnConcreteProtocolSettingsSchemas() {
        val forbidden = Regex(
            """\b(?:CarPlaySettings|CarPlayDock|PhysicalSizeBasis|withCarPlaySettings|carPlay)\b""",
        )
        val references = projectRoot()
            .resolve("ui-host/src/main")
            .walkTopDown()
            .filter(File::isFile)
            .filter { it.extension in setOf("kt", "java") }
            .flatMap { file ->
                forbidden.findAll(file.readText())
                    .map { "${file.relativeTo(projectRoot())}:${it.value}" }
            }
            .toList()

        assertTrue("ui-host leaks CarPlay settings schema: $references", references.isEmpty())
        assertTrue(
            "ui-host must not depend on the CarPlay settings module",
            "protocol-carplay-settings" !in projectFile("ui-host/build.gradle.kts").readText(),
        )
        assertTrue(
            "CarPlay settings UI must be a protocol-owned contribution",
            projectFile(
                "protocol-carplay-ui/src/main/java/com/geekplay/" +
                    "protocol/carplay/ui/CarPlayProtocolSettingsContribution.kt",
            ).isFile,
        )
    }

    @Test
    fun protocolSettingsContributionProducesModelsInsteadOfAndroidWidgets() {
        val contribution = projectFile(
            "protocol-carplay-ui/src/main/java/com/geekplay/protocol/carplay/ui/" +
                "CarPlayProtocolSettingsContribution.kt",
        ).readText()

        assertTrue(
            "protocol contribution must return the shared screen model",
            "HostProtocolSettingsScreenModel" in contribution,
        )
        listOf(
            "android.view",
            "android.widget",
            "HostSettingsControls",
            "LinearLayout",
            "ImageView",
            "BitmapFactory",
            "override fun render(",
        ).forEach { widgetMarker ->
            assertTrue(
                "protocol contribution still creates Android UI through $widgetMarker",
                widgetMarker !in contribution,
            )
        }
    }

    @Test
    fun protocolCoordinatorsUseVerticalOwnedConnectionMethodIdentities() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val carPlay = sourceDirectory.resolve("CarPlayProtocolCoordinator.kt").readText()
        val carLife = sourceDirectory.resolve("CarLifeProtocolCoordinator.kt").readText()
        val catalog = sourceDirectory.resolve("HostProtocolCatalog.kt").readText()

        assertTrue("CarPlay must use its vertical method catalog", "CarPlayConnectionMethods." in carPlay)
        assertTrue("CarLife must use its vertical method catalog", "CarLifeConnectionMethods." in carLife)
        listOf("carPlayUsbMethod", "carPlayWirelessMethod").forEach { alias ->
            assertTrue("CarPlay still depends on central method alias $alias", alias !in carPlay)
            assertTrue("central catalog still exports method alias $alias", "val $alias" !in catalog)
        }
        listOf(
            "carLifeUsbMethod",
            "carLifeWifiDirectMethod",
            "carLifeHotspotMethod",
        ).forEach { alias ->
            assertTrue("CarLife still depends on central method alias $alias", alias !in carLife)
            assertTrue("central catalog still exports method alias $alias", "val $alias" !in catalog)
        }
    }

    @Test
    fun protocolCoordinatorsPreserveNarrowCommandHandlersAtTheHostBoundary() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        ).forEach { file ->
            val source = file.readText()
            assertTrue(
                "${file.name} must not collapse command families into HostUiCommand",
                "HostUiCommand" !in source,
            )
            listOf(
                "onSettingsCommand",
                "onConnectionCommand",
                "onProtocolCommand",
                "onVehicleCommand",
                "onMaintenanceCommand",
            ).forEach { handler ->
                assertTrue("${file.name} is missing $handler", "fun $handler(" in source)
            }
        }
    }

    @Test
    fun productSettingsSupportOwnershipDoesNotLeakBackIntoProtocolCoordinators() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        val support = sourceDirectory.resolve("HostSettingsSupportController.kt").readText()

        assertTrue(
            "HostStore must own the one product settings-support controller",
            "val settingsSupportController: HostSettingsSupportController" in store,
        )
        listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        ).forEach { file ->
            val source = file.readText()
            assertTrue(
                "${file.name} must not reach the store-owned settings-support controller",
                "settingsSupportController" !in source,
            )
            listOf(
                "DaytimeRunningLightControlObserver",
                "ProjectionControllerMaintenanceUiStateMapper.map(",
            ).forEach { productDetail ->
                assertTrue(
                    "${file.name} duplicates product support detail $productDetail",
                    productDetail !in source,
                )
            }
        }
        assertTrue(
            "HostStore must refresh product support before delegating resume",
            store.indexOf("settingsSupportController.refreshDaytimeRunningLight()") in
                0 until store.indexOf("requireDelegate().onResume()"),
        )
        listOf(
            "daytimeRunningLight.observe",
            "ProjectionControllerMaintenanceUiStateMapper.map(",
            "submitMaintenance(",
        ).forEach { ownershipMarker ->
            assertTrue(
                "settings-support controller is missing $ownershipMarker",
                ownershipMarker in support,
            )
        }
    }

    @Test
    fun hostCoordinatorsDoNotReimplementManualHotspotConstraints() {
        val sourceDirectory =
            projectRoot().resolve("app/src/main/java/com/geekplay")
        val store = sourceDirectory.resolve("HostProtocolCoordinator.kt").readText()
        assertTrue(
            "HostStore must own the one shared manual-hotspot presenter",
            "ManualHotspotErrorPresenter(activity, networkPolicy)" in store &&
                "fun manualHotspotError(): String?" in store,
        )
        listOf(
            sourceDirectory.resolve("CarPlayProtocolCoordinator.kt"),
            sourceDirectory.resolve("CarLifeProtocolCoordinator.kt"),
        ).forEach { file ->
            val source = file.readText()
            assertTrue(
                "${file.name} must consume HostStore validation",
                "activity.hostStore.manualHotspotError()" in source,
            )
            assertTrue(
                "${file.name} still owns the shared typed settings presenter",
                "ManualHotspotErrorPresenter" !in source,
            )
            listOf(
                "manualHotspotSsid.isBlank()",
                "manualHotspotSsid.encodeToByteArray()",
                "manualHotspotPassphrase.length !in",
                "isManualHotspotChannelCompatible(",
            ).forEach { duplicatedConstraint ->
                assertTrue(
                    "${file.name} duplicates $duplicatedConstraint",
                    duplicatedConstraint !in source,
                )
            }
        }
    }

    @Test
    fun genericUiModelDoesNotSpecialCaseShippedProtocolIdentities() {
        val model = projectFile(
            "host-ui-model/src/main/java/com/geekplay/ui/host/HostUiModel.kt",
        ).readText()
        val genericUiRoot = projectRoot().resolve("ui-host/src/main")
        val genericUiSources = genericUiRoot.walkTopDown()
            .filter(File::isFile)
            .filter { it.extension in setOf("kt", "xml") }
            .toList()

        assertTrue("generic UI model names CarPlay", """ProtocolId("carplay")""" !in model)
        assertTrue("generic UI model names CarLife", """ProtocolId("carlife")""" !in model)
        assertTrue(
            "missing capabilities must not synthesize protocol facts",
            "?: testHostConnectionCapability(" !in model,
        )
        assertTrue(
            "capability protocol identity must come only from its method key",
            "val protocol: ProtocolId" in model &&
                "get() = methodKey.protocol" in model &&
                !Regex("""data class HostConnectionCapability\(\s*val protocol:""")
                    .containsMatchIn(model),
        )
        val protocolLeaks = genericUiSources.flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line ->
                if (
                    "host_settings_acknowledgements_body" !in line &&
                    Regex("""(?i)\b(carplay|carlife)\b""").containsMatchIn(line)
                ) {
                    "${file.relativeTo(projectRoot())}:${index + 1}"
                } else {
                    null
                }
            }
        }
        assertTrue(
            "generic UI contains shipped-protocol presentation details: $protocolLeaks",
            protocolLeaks.isEmpty(),
        )
    }

    @Test
    fun sharedMediaRuntimeDoesNotNameAConcreteProjectionProtocol() {
        val mediaRuntime = projectRoot()
            .resolve("media-runtime/src/main")
            .walkTopDown()
            .filter(File::isFile)
            .filter { it.extension in setOf("kt", "java", "xml") }
            .toList()
        val protocolNames = Regex("""(?i)\b(carplay|carlife|android[ -]?auto|iccoa|hicar)\b""")
        val leaks = mediaRuntime.flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line ->
                if (protocolNames.containsMatchIn(line)) {
                    "${file.relativeTo(projectRoot())}:${index + 1}"
                } else {
                    null
                }
            }
        }

        assertTrue(
            "shared media runtime contains concrete protocol identity: $leaks",
            leaks.isEmpty(),
        )
    }

    @Test
    fun networkSettingsCommandsCarryTheirExactConnectionMethod() {
        val model = projectFile(
            "host-ui-model/src/main/java/com/geekplay/ui/host/HostUiModel.kt",
        ).readText()
        val productSettings = projectFile(
            "product-settings/src/main/java/com/geekplay/configuration/ProductSettings.kt",
        ).readText()
        val genericSettings = projectFile(
            "ui-host/src/main/java/com/geekplay/ui/host/HostSettingsPages.kt",
        ).readText()

        assertTrue(
            "settings selection command must identify the exact connection method and network",
            "data class ChangeConnectionPreferences(" in model &&
                "val methodKey: com.geekplay.projection.ConnectionMethodKey" in model,
        )
        assertTrue(
            "ambiguous selected-network convenience API must stay removed",
            "selectedNetwork" !in productSettings &&
                "withSelectedNetwork" !in productSettings,
        )
        assertTrue(
            "generic settings must submit one exact method with network settings",
            "onConnectionPreferencesChanged(" in genericSettings &&
                "method," in genericSettings &&
                "updatedNetwork," in genericSettings &&
                "onNetworkChanged" !in genericSettings,
        )
    }

    @Test
    fun invalidPersistedProjectionIdentityCannotFallBackToAnotherProtocolOrMethod() {
        val uiModel = projectFile(
            "host-ui-model/src/main/java/com/geekplay/ui/host/HostUiModel.kt",
        ).readText()
        val homeResolver = projectFile(
            "ui-host/src/main/java/com/geekplay/ui/host/HostConnectionHomeModel.kt",
        ).readText()
        val settingsPages = projectFile(
            "ui-host/src/main/java/com/geekplay/ui/host/HostSettingsPages.kt",
        ).readText()
        val launcher = projectFile(
            "app/src/main/java/com/geekplay/ProjectionDestinationResolver.kt",
        ).readText()

        assertTrue(
            "UI state must not replace an unknown configured protocol",
            "resolveProtocol(" !in uiModel,
        )
        assertTrue(
            "home must resolve the persisted exact connection method",
            "projection.methodKeyOrNull(protocol)" in homeResolver &&
                "configuredMethod?.let(connection::capability)" in homeResolver,
        )
        assertTrue(
            "settings must resolve the persisted exact method independently per protocol",
            "projection.methodKeyOrNull(protocol)" in settingsPages &&
                "catalog.protocols.firstOrNull()" !in settingsPages,
        )
        assertTrue(
            "launcher must require the persisted exact connection method",
            "projection.methodKeyFor(projection.selectedProtocol)" in launcher &&
                "catalog.protocols.firstOrNull()" !in launcher,
        )
    }

    @Test
    fun wirelessDeviceSelectionUsesOneDropdown() {
        val genericHome = projectFile(
            "ui-host/src/main/java/com/geekplay/ui/host/HostConnectionHomeUi.kt",
        ).readText()
        val settings = projectFile(
            "ui-host/src/main/java/com/geekplay/ui/host/HostSettingsPages.kt",
        ).readText()
        val dropdown = projectFile(
            "ui-host/src/main/java/com/geekplay/ui/host/HostCandidateDropdown.kt",
        ).readText()

        listOf(genericHome).forEach { source ->
            assertTrue(
                "wireless candidates must render through the shared dropdown",
                "hostCandidateDropdown(" in source,
            )
            assertTrue(
                "wireless candidates are still rendered as one button per device",
                "model.candidates.forEach" !in source &&
                    "candidates.forEachIndexed" !in source,
            )
        }
        assertTrue(
            "connection settings configure protocols rather than selecting runtime devices",
            "hostCandidateDropdown(" !in settings &&
                "HostConnectionCommand.SelectCandidate" !in settings,
        )
        assertTrue(
            "single-device dropdown must not remain editable",
            "isEnabled = selectionEnabled && candidates.size > 1" in dropdown,
        )
    }

    @Test
    fun onlyGeekPlayUiIsPackaged() {
        val modules = projectFile("settings.gradle.kts").readText()
        assertTrue("include(\":ui-geekplay\")" in modules)
        assertTrue(":ui-xcertplay" !in modules)
    }

    @Test
    fun cleanInstallPersistenceDoesNotReusePreRedesignNamespaces() {
        val productionSources = listOf(
            "app/src/main",
            "protocol-carplay/src/main",
            "protocol-carlife/src/main",
        ).flatMap { relative ->
            projectRoot().resolve(relative)
                .walkTopDown()
                .filter(File::isFile)
                .filter { it.extension in setOf("kt", "java") }
                .toList()
        }
        val combined = productionSources.joinToString("\n") { it.readText() }
        listOf(
            "\"geekplay_product_settings\"",
            "geekplay_v1_product_settings",
            "geekplay_v1_protocol_settings_",
            "\"geekplay_protocol_settings_\"",
            "\"wireless_carplay_device\"",
            "\"wireless_carlife_devices\"",
            "\"wireless_carlife_network\"",
            "\"geekplay_carplay_pairing\"",
            "\"geekplay_carplay_assets\"",
            "\"carplay_rotation_capability\"",
            "\"carlife_usb_transition\"",
            "\"carplay-icon.png\"",
        ).forEach { previousNamespace ->
            assertTrue(
                "production still reuses pre-redesign storage $previousNamespace",
                previousNamespace !in combined,
            )
        }
        listOf(
            "geekplay_v1_carplay_wireless_device",
            "geekplay_v1_carlife_wireless_devices",
            "geekplay_v1_carplay_pairing",
            "geekplay_v1_carplay_assets",
        ).forEach { currentNamespace ->
            assertTrue(
                "clean-install namespace $currentNamespace is missing",
                currentNamespace in combined,
            )
        }
        assertTrue(
            "SettingsDocument owns the settings schema version",
            "const val CURRENT_VERSION = ${com.geekplay.configuration.SettingsDocumentCodec.CURRENT_VERSION}" in
                projectFile(
                    "product-settings/src/main/java/com/geekplay/configuration/" +
                        "SettingsDocument.kt",
                ).readText(),
        )
    }

    private fun Element.androidAttribute(name: String): String =
        getAttributeNS(ANDROID_NAMESPACE, name)

    private fun projectFile(relativePath: String): File {
        return projectRoot().resolve(relativePath).also {
            check(it.isFile) { "Missing project file: $it" }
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
        const val ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android"
    }
}
