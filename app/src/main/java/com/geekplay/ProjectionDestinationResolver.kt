package com.geekplay

import com.geekplay.configuration.ProjectionSettings
import com.geekplay.projection.ProtocolCatalog

internal object ProjectionDestinationResolver {
    fun launcher(
        projection: ProjectionSettings,
        catalog: ProtocolCatalog,
    ): ProjectionLaunchTarget {
        val executable = projection.methodKeyFor(projection.selectedProtocol)
        requireNotNull(catalog.method(executable)) {
            "Configured projection method is not registered: " +
                "${executable.protocol.value}/${executable.method.value}"
        }
        return ProjectionLaunchTarget(
            methodKey = executable,
            trigger = ProjectionLaunchTrigger.USER_OPEN,
        )
    }

    fun usb(
        projection: ProjectionSettings,
        device: HostUsbDeviceIdentity,
        registrations: HostProtocolRegistrationCatalog,
    ): ProjectionLaunchTarget? =
        // USB identity is interpreted only by the explicitly selected protocol vertical.
        // Attaching a phone never changes the user's protocol choice.
        registrations.usbTarget(projection, device)
}
