package com.shilapi.xcertplay

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import com.shilapi.xcertplay.system.GkuiPlatform
import org.robolectric.Shadows.shadowOf

internal fun installGkuiSystemApp(context: Context) {
    shadowOf(context.packageManager).installPackage(
        PackageInfo().apply {
            packageName = GkuiPlatform.ECARX_BLUETOOTH_PACKAGE
            applicationInfo = ApplicationInfo().apply {
                packageName = GkuiPlatform.ECARX_BLUETOOTH_PACKAGE
                flags = ApplicationInfo.FLAG_SYSTEM
                enabled = true
            }
        },
    )
}

internal fun removeGkuiSystemApp(context: Context) {
    shadowOf(context.packageManager).removePackage(GkuiPlatform.ECARX_BLUETOOTH_PACKAGE)
}
