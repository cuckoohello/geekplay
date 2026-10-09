package com.shilapi.xcertplay.carlife

import android.app.Activity
import android.content.res.Configuration
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.CarPlayThemeMode
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeThemePublisherTest {
    private lateinit var activity: Activity

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        AirPlayPersistence.saveCarPlayThemeMode(activity, CarPlayThemeMode.LIGHT)
    }

    @After
    fun tearDown() {
        activity.finish()
    }

    @Test
    fun themeProtocolCanEncodeOnlyDayAndNight() {
        assertEquals(setOf(0, 1), CarLifeThemeState.entries.map { it.protocolValue }.toSet())
        assertArrayEquals(
            byteArrayOf(0x08, 0x00),
            CarLifeProtoCodec.encode(CarLifeThemeChange(CarLifeThemeState.DAY)),
        )
        assertArrayEquals(
            byteArrayOf(0x08, 0x01),
            CarLifeProtoCodec.encode(CarLifeThemeChange(CarLifeThemeState.NIGHT)),
        )
    }

    @Test
    fun automaticThemeResolvesToEffectiveDayOrNightWithoutValueTwo() {
        assertEquals(
            CarLifeThemeState.DAY,
            resolveCarLifeThemeState(
                CarPlayThemeMode.AUTO,
                Configuration.UI_MODE_NIGHT_NO,
            ),
        )
        assertEquals(
            CarLifeThemeState.NIGHT,
            resolveCarLifeThemeState(
                CarPlayThemeMode.AUTO,
                Configuration.UI_MODE_NIGHT_YES,
            ),
        )
        assertEquals(
            CarLifeThemeState.DAY,
            resolveCarLifeThemeState(
                CarPlayThemeMode.LIGHT,
                Configuration.UI_MODE_NIGHT_YES,
            ),
        )
        assertEquals(
            CarLifeThemeState.NIGHT,
            resolveCarLifeThemeState(
                CarPlayThemeMode.DARK,
                Configuration.UI_MODE_NIGHT_NO,
            ),
        )
    }

    @Test
    fun synchronizerSendsInitialStateAndOnlyEffectiveChanges() {
        val sent = mutableListOf<CarLifeFrame>()
        val synchronizer = CarLifeThemeSynchronizer { frame ->
            sent += frame
            true
        }

        assertFalse(synchronizer.onStateChanged(CarLifeThemeState.DAY))
        assertTrue(synchronizer.onEstablished(CarLifeThemeState.DAY))
        assertFalse(synchronizer.onStateChanged(CarLifeThemeState.DAY))
        assertTrue(synchronizer.onStateChanged(CarLifeThemeState.NIGHT))
        assertFalse(synchronizer.onStateChanged(CarLifeThemeState.NIGHT))

        assertEquals(
            listOf(CarLifeThemeState.DAY, CarLifeThemeState.NIGHT),
            sent.map { frame ->
                assertEquals(CarLifeChannel.COMMAND, frame.channel)
                assertEquals(CarLifeService.HU_THEME_CHANGE, frame.serviceType)
                when (frame.payload.toList()) {
                    listOf(0x08.toByte(), 0x00.toByte()) -> CarLifeThemeState.DAY
                    listOf(0x08.toByte(), 0x01.toByte()) -> CarLifeThemeState.NIGHT
                    else -> error("Unexpected CarLife theme payload ${frame.payload.toList()}")
                }
            },
        )
    }

    @Test
    fun publisherTracksPreferenceAndSystemChangesThenStopsAfterClose() {
        val sent = mutableListOf<CarLifeFrame>()
        val publisher = AndroidCarLifeThemePublisher(
            context = activity,
            sender = CarLifeFrameSender { frame ->
                sent += frame
                true
            },
            executor = Executor(Runnable::run),
        )

        publisher.onEstablished()
        publisher.onConfigurationChanged(
            Configuration(activity.resources.configuration).apply {
                uiMode = Configuration.UI_MODE_NIGHT_YES
            },
        )
        AirPlayPersistence.saveCarPlayThemeMode(activity, CarPlayThemeMode.DARK)
        AirPlayPersistence.saveCarPlayThemeMode(activity, CarPlayThemeMode.AUTO)
        publisher.onConfigurationChanged(
            Configuration(activity.resources.configuration).apply {
                uiMode = Configuration.UI_MODE_NIGHT_YES
            },
        )
        publisher.close()
        AirPlayPersistence.saveCarPlayThemeMode(activity, CarPlayThemeMode.LIGHT)

        assertEquals(
            listOf(
                byteArrayOf(0x08, 0x00).toList(),
                byteArrayOf(0x08, 0x01).toList(),
                byteArrayOf(0x08, 0x00).toList(),
                byteArrayOf(0x08, 0x01).toList(),
            ),
            sent.map { it.payload.toList() },
        )
    }

    @Test
    fun publisherDoesNotObserveChangesBeforeSessionIsEstablished() {
        val sent = mutableListOf<CarLifeFrame>()
        var executedTasks = 0
        val publisher = AndroidCarLifeThemePublisher(
            context = activity,
            sender = CarLifeFrameSender { frame ->
                sent += frame
                true
            },
            executor = Executor { task ->
                executedTasks++
                task.run()
            },
        )

        AirPlayPersistence.saveCarPlayThemeMode(activity, CarPlayThemeMode.DARK)
        publisher.onConfigurationChanged(
            Configuration(activity.resources.configuration).apply {
                uiMode = Configuration.UI_MODE_NIGHT_YES
            },
        )

        assertEquals(0, executedTasks)
        assertTrue(sent.isEmpty())

        publisher.onEstablished()
        assertEquals(listOf(byteArrayOf(0x08, 0x01).toList()), sent.map { it.payload.toList() })

        AirPlayPersistence.saveCarPlayThemeMode(activity, CarPlayThemeMode.LIGHT)
        assertEquals(1, executedTasks)
        assertEquals(byteArrayOf(0x08, 0x00).toList(), sent.last().payload.toList())
        publisher.close()
    }
}
