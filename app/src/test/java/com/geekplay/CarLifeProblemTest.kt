package com.geekplay

import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.projection.RequiredUserAction
import com.geekplay.protocol.carlife.CarLifeFailure
import com.geekplay.protocol.carlife.CarLifeFailureKind
import com.geekplay.protocol.carlife.toProjectionProblem
import org.junit.Assert.assertEquals
import org.junit.Test

class CarLifeProblemTest {
    @Test
    fun permissionAndPhoneAppFailuresProduceTypedUserActions() {
        val permission = CarLifeFailure(
            CarLifeFailureKind.USB_PERMISSION_DENIED,
        ).toProjectionProblem()
        val authentication = CarLifeFailure(
            CarLifeFailureKind.AUTHENTICATION_FAILED,
        ).toProjectionProblem()

        assertEquals(ProjectionProblemCategory.PERMISSION, permission.category)
        assertEquals(RequiredUserAction.GRANT_PERMISSION, permission.requiredAction)
        assertEquals(
            ProjectionProblemCategory.AUTHENTICATION,
            authentication.category,
        )
        assertEquals(RequiredUserAction.ACCEPT_ON_PHONE, authentication.requiredAction)
    }
}
