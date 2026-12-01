package com.geekplay

import android.app.Activity
import android.content.Intent
import android.os.Bundle

class ProjectionLauncherActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as ProjectionHostApplication
        val settings = app.settingsStore.load().product
        val target =
            activeProjectionReturnTarget(
                phase = app.projectionApplication.phase,
                activeMethod = app.projectionApplication.activeMethod,
                recoveryState = app.projectionApplication.recoveryState,
            ) ?: try {
                ProjectionDestinationResolver.launcher(
                    settings.projection,
                    app.protocolCatalog,
                )
            } catch (_: IllegalArgumentException) {
                finish()
                return
            }
        if (app.protocolRegistrations.registration(target.methodKey.protocol) == null) {
            finish()
            return
        }
        startActivity(
            Intent(this, ProjectionHostActivity::class.java)
                .putProjectionLaunchTarget(target)
                .addFlags(
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                ),
        )
        finish()
    }
}
