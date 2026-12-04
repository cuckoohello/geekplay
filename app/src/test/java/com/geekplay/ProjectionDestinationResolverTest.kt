package com.geekplay

import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.os.Bundle
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.protocol.carlife.CarLifeUsbInterfaceIdentity
import com.geekplay.application.ProjectionPhase
import com.geekplay.recovery.ProjectionRecoveryCaseId
import com.geekplay.recovery.ProjectionRecoveryPlan
import com.geekplay.recovery.ProjectionRecoveryState
import com.geekplay.recovery.ProjectionRecoveryTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProjectionDestinationResolverTest {
    @Test
    fun onlyEnabledProtocolIsUsedByTheLauncherAndAllOffStillAllowsOpeningSettings() {
        val carPlay = CarPlayConnectionMethods.USB.protocol
        val carLife = CarLifeConnectionMethods.USB.protocol
        val onlyCarLife = testProjectionSettings().withProtocolEnabled(carPlay, false)
        assertEquals(carLife, ProjectionDestinationResolver.launcher(onlyCarLife, HostProtocolCatalog.catalog).methodKey.protocol)

        for (selected in listOf(carPlay, carLife)) {
            val allOff = testProjectionSettings(selectedProtocol = selected).copy(
                protocolEnabledOverrides = mapOf(carPlay to false, carLife to false),
            )
            assertEquals(selected, ProjectionDestinationResolver.launcher(allOff, HostProtocolCatalog.catalog).methodKey.protocol)
            val phone = if (selected == carPlay) HostUsbDeviceIdentity(0x05ac, 0x12a8, emptyList())
                else HostUsbDeviceIdentity(0x18d1, 0x2d00, emptyList())
            assertNull(ProjectionDestinationResolver.usb(allOff, phone, HostProtocolCatalog.registrations))
        }
    }

    @Test
    fun launcherUsesThePersistedExactMethod() {
        assertEquals(
            ProjectionLaunchTarget(
                CarPlayConnectionMethods.WIRELESS,
                ProjectionLaunchTrigger.USER_OPEN,
            ),
            ProjectionDestinationResolver.launcher(
                testProjectionSettings(),
                HostProtocolCatalog.catalog,
            ),
        )
        assertEquals(
            ProjectionLaunchTarget(
                CarLifeConnectionMethods.HOTSPOT,
                ProjectionLaunchTrigger.USER_OPEN,
            ),
            ProjectionDestinationResolver.launcher(
                testProjectionSettings(
                    selectedProtocol = ProtocolId("carlife"),
                    selectedMethodByProtocol = mapOf(
                        ProtocolId("carlife") to ConnectionMethodId("hotspot"),
                    ),
                )
                    .withMethod(CarLifeConnectionMethods.HOTSPOT),
                HostProtocolCatalog.catalog,
            ),
        )
    }

    @Test
    fun unavailableFutureProtocolIsRejectedInsteadOfSilentlyChangingUserIntent() {
        assertThrows(IllegalArgumentException::class.java) {
            ProjectionDestinationResolver.launcher(
                testProjectionSettings(
                    selectedProtocol = ProtocolId("android-auto"),
                    selectedMethodByProtocol = mapOf(
                        ProtocolId("android-auto") to ConnectionMethodId("wireless"),
                    ),
                ),
                HostProtocolCatalog.catalog,
            )
        }
    }

    @Test
    fun selectedProtocolWithoutAnExplicitMethodIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            ProjectionDestinationResolver.launcher(
                testProjectionSettings(
                    selectedProtocol = ProtocolId("android-auto"),
                ),
                HostProtocolCatalog.catalog,
            )
        }
    }

    @Test
    fun launchTargetIntentRoundTripsStableIdsAndRejectsMalformedData() {
        val target = ProjectionLaunchTarget(
            CarLifeConnectionMethods.WIFI_DIRECT,
            ProjectionLaunchTrigger.USER_START,
        )
        val encoded = Intent().putProjectionLaunchTarget(target)

        assertEquals(target, encoded.projectionLaunchTarget())
        assertEquals(
            target,
            encoded.projectionLaunchTargetFor(
                ProtocolId("carlife"),
                ProjectionLaunchTrigger.USER_START,
            ),
        )
        assertNull(
            encoded.projectionLaunchTargetFor(
                ProtocolId("carlife"),
                ProjectionLaunchTrigger.USER_OPEN,
            ),
        )
        assertNull(
            encoded.projectionLaunchTargetFor(
                ProtocolId("carplay"),
                ProjectionLaunchTrigger.USER_START,
            ),
        )
        assertEquals(
            testProjectionSettings(),
            testProjectionSettings().applyingLaunchTarget(
                ProjectionLaunchTarget(
                    CarLifeConnectionMethods.USB,
                    ProjectionLaunchTrigger.USB_ATTACH,
                ),
            ),
        )
        assertEquals(
            CarLifeConnectionMethods.HOTSPOT,
            testProjectionSettings()
                .applyingLaunchTarget(
                    ProjectionLaunchTarget(
                        CarLifeConnectionMethods.HOTSPOT,
                        ProjectionLaunchTrigger.USER_START,
                    ),
                )
                .methodKeyFor(ProtocolId("carlife")),
        )
        assertNull(Intent().projectionLaunchTarget())

        val state = Bundle().putProjectionLaunchTarget(target)
        assertEquals(target, state.projectionLaunchTarget())
    }

    @Test
    fun launcherReturnTargetsTheActiveSessionWithoutChangingSavedIntent() {
        val active = CarLifeConnectionMethods.WIFI_DIRECT
        val target = requireNotNull(
            activeProjectionReturnTarget(
                phase = ProjectionPhase.RUNNING,
                activeMethod = active,
            ),
        )

        assertEquals(
            ProjectionLaunchTarget(active, ProjectionLaunchTrigger.USER_RETURN),
            target,
        )
        assertEquals(
            testProjectionSettings(),
            testProjectionSettings().applyingLaunchTarget(target),
        )
        assertNull(
            activeProjectionReturnTarget(
                phase = ProjectionPhase.IDLE,
                activeMethod = active,
            ),
        )
        assertNull(
            activeProjectionReturnTarget(
                phase = ProjectionPhase.STOPPING,
                activeMethod = null,
            ),
        )
    }

    @Test
    fun launcherResumesRecoveryFromItsExactSourceMethod() {
        val source = CarLifeConnectionMethods.WIFI_DIRECT
        val plan = ProjectionRecoveryPlan(
            operationId = "test-operation",
            backendId = "test-backend",
            candidateSha256 = "a".repeat(64),
            target = ProjectionRecoveryTarget(
                stableId = "controller",
                label = null,
            ),
            sourceMethod = source,
        )
        val target = activeProjectionReturnTarget(
            phase = ProjectionPhase.RECOVERING,
            activeMethod = null,
            recoveryState = ProjectionRecoveryState.Reconnect(
                caseId = ProjectionRecoveryCaseId(1L),
                plan = plan,
            ),
        )

        assertEquals(
            ProjectionLaunchTarget(source, ProjectionLaunchTrigger.RECOVERY_RESUME),
            target,
        )
    }

    @Test
    fun usbRoutingStaysInsideTheExplicitlySelectedProtocol() {
        assertEquals(
            usbTarget(ProtocolId("carplay")),
            resolveUsb(
                selectedProtocol = ProtocolId("carplay"),
                wiredCarPlayEnabled = true,
                wiredCarLifeEnabled = true,
                vendorId = 0x05ac,
                productId = 0x12a8,
                interfaces = emptyList(),
            ),
        )
        assertNull(
            resolveUsb(
                selectedProtocol = ProtocolId("carplay"),
                wiredCarPlayEnabled = true,
                wiredCarLifeEnabled = true,
                vendorId = 0x12d1,
                productId = 0x107e,
                interfaces = androidDebugInterfaces(),
            ),
        )
        assertEquals(
            usbTarget(ProtocolId("carlife")),
            resolveUsb(
                selectedProtocol = ProtocolId("carlife"),
                wiredCarPlayEnabled = true,
                wiredCarLifeEnabled = true,
                vendorId = 0x18d1,
                productId = 0x2d00,
                interfaces = emptyList(),
            ),
        )
        assertEquals(
            usbTarget(ProtocolId("carlife")),
            resolveUsb(
                selectedProtocol = ProtocolId("carlife"),
                wiredCarPlayEnabled = true,
                wiredCarLifeEnabled = true,
                vendorId = 0x12d1,
                productId = 0x107e,
                interfaces = androidDebugInterfaces(),
            ),
        )
        assertNull(
            resolveUsb(
                selectedProtocol = ProtocolId("carlife"),
                wiredCarPlayEnabled = true,
                wiredCarLifeEnabled = true,
                vendorId = 0x05ac,
                productId = 0x12a8,
                interfaces = emptyList(),
            ),
        )
        assertNull(
            resolveUsb(
                selectedProtocol = ProtocolId("carplay"),
                wiredCarPlayEnabled = false,
                wiredCarLifeEnabled = true,
                vendorId = 0x05ac,
                productId = 0x12a8,
                interfaces = androidDebugInterfaces(),
            ),
        )
    }

    @Test
    fun carLifeAutoRoutingRejectsCommonNonPhoneUsbClasses() {
        listOf(
            UsbConstants.USB_CLASS_MASS_STORAGE,
            UsbConstants.USB_CLASS_HID,
            UsbConstants.USB_CLASS_VIDEO,
        ).forEach { classCode ->
            assertNull(
                resolveUsb(
                    selectedProtocol = ProtocolId("carlife"),
                    wiredCarPlayEnabled = true,
                    wiredCarLifeEnabled = true,
                    vendorId = 0x1234,
                    productId = 0x5678,
                    interfaces = listOf(CarLifeUsbInterfaceIdentity(classCode)),
                ),
            )
        }
    }

    @Test
    fun wiredProjectionCanBeDisabledPerProtocolForChargeOnlyUse() {
        assertNull(
            resolveUsb(
                selectedProtocol = ProtocolId("carplay"),
                wiredCarPlayEnabled = false,
                wiredCarLifeEnabled = true,
                vendorId = 0x05ac,
                productId = 0x12a8,
                interfaces = emptyList(),
            ),
        )
        assertNull(
            resolveUsb(
                selectedProtocol = ProtocolId("carlife"),
                wiredCarPlayEnabled = true,
                wiredCarLifeEnabled = false,
                vendorId = 0x12d1,
                productId = 0x107e,
                interfaces = androidDebugInterfaces(),
            ),
        )
    }

    private fun androidDebugInterfaces(): List<CarLifeUsbInterfaceIdentity> =
        listOf(
            CarLifeUsbInterfaceIdentity(
                classCode = UsbConstants.USB_CLASS_VENDOR_SPEC,
                subclassCode = 0x42,
                protocolCode = 0x01,
            ),
        )

    private fun resolveUsb(
        selectedProtocol: ProtocolId,
        wiredCarPlayEnabled: Boolean,
        wiredCarLifeEnabled: Boolean,
        vendorId: Int,
        productId: Int,
        interfaces: List<CarLifeUsbInterfaceIdentity>,
    ): ProjectionLaunchTarget? {
        val projection = testProjectionSettings(selectedProtocol = selectedProtocol)
            .withMethodEnabled(
                CarPlayConnectionMethods.USB,
                wiredCarPlayEnabled,
            )
            .withMethodEnabled(
                CarLifeConnectionMethods.USB,
                wiredCarLifeEnabled,
            )
        return ProjectionDestinationResolver.usb(
            projection = projection,
            device = HostUsbDeviceIdentity(
                vendorId = vendorId,
                productId = productId,
                interfaces = interfaces.map {
                    HostUsbInterfaceIdentity(
                        classCode = it.classCode,
                        subclassCode = it.subclassCode,
                        protocolCode = it.protocolCode,
                    )
                },
            ),
            registrations = HostProtocolCatalog.registrations,
        )
    }

    private fun usbTarget(protocol: ProtocolId) =
        ProjectionLaunchTarget(
            ConnectionMethodKey(protocol, ConnectionMethodId("usb")),
            ProjectionLaunchTrigger.USB_ATTACH,
        )
}
