package com.shilapi.xcertplay.carlife

import android.app.Activity
import com.shilapi.xcertplay.AirPlayPersistence
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeGpsPublisherFactoryTest {
    @Test
    fun disabledLocationSharingUsesNoOpPublisher() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        AirPlayPersistence.saveLocationReportingEnabled(activity, false)

        val publisher = AndroidCarLifeGpsPublisherFactory.create(activity) { true }

        assertSame(NoOpCarLifeGpsPublisher, publisher)
        activity.finish()
    }

    @Test
    fun enabledLocationSharingCreatesDemandDrivenPublisher() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        AirPlayPersistence.saveLocationReportingEnabled(activity, true)

        val publisher = AndroidCarLifeGpsPublisherFactory.create(activity) { true }

        assertNotSame(NoOpCarLifeGpsPublisher, publisher)
        publisher.close()
        activity.finish()
    }
}
