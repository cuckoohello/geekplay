package com.geekplay.platform.gkui.input

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.geekplay.vehicle.input.VehicleInput
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GeelyVoiceInputSourceTest {
    private lateinit var context: Context
    private val sources = mutableListOf<GeelyVoiceInputSource>()
    private val downstreamReceivers = mutableListOf<BroadcastReceiver>()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication().applicationContext
    }

    @After
    fun tearDown() {
        sources.forEach(GeelyVoiceInputSource::close)
        downstreamReceivers.forEach { receiver ->
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    @Test
    fun acceptedVoiceInputAbortsTheOrderedOemBroadcast() {
        val received = mutableListOf<VehicleInput>()
        val source = startSource { input ->
            received += input
            true
        }
        val downstream = registerDownstreamReceiver()

        context.sendOrderedBroadcast(validIntent(), null)
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue(source in sources)
        assertTrue(
            "voice receiver must be registered as ordered to observe OEM aborts",
            shadowOf(context as android.app.Application).registeredReceivers
                .filter { it.intentFilter.hasAction(GeelyVoiceInputSource.ACTION_RVOICEASSIST) }
                .any { it.scheduler != null },
        )
        assertEquals(listOf(VehicleInput.VoiceAssistant), received)
        assertEquals(0, downstream.received)
    }

    @Test
    fun acceptedVoiceInputWithDefaultCategoryAbortsTheOrderedOemBroadcast() {
        val received = mutableListOf<VehicleInput>()
        startSource { input ->
            received += input
            true
        }
        val intent = validIntent().addCategory(Intent.CATEGORY_DEFAULT)
        val filter = shadowOf(context as android.app.Application).registeredReceivers
            .single { it.intentFilter.hasAction(GeelyVoiceInputSource.ACTION_RVOICEASSIST) }.intentFilter
        // Robolectric's broadcast dispatch does not enforce category matching.
        assertNull(filter.matchCategories(intent.categories))
        val downstream = registerDownstreamReceiver()

        context.sendOrderedBroadcast(intent, null)
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertEquals(listOf(VehicleInput.VoiceAssistant), received)
        assertEquals(0, downstream.received)
    }

    @Test
    fun rejectedVoiceInputFallsThroughToTheOemReceiver() {
        val source = startSource { false }
        val downstream = registerDownstreamReceiver()

        context.sendOrderedBroadcast(validIntent(), null)
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue(source in sources)
        assertEquals(1, downstream.received)
    }

    private fun startSource(
        sink: (VehicleInput) -> Boolean,
    ): GeelyVoiceInputSource =
        GeelyVoiceInputSource(context).also { source ->
            assertTrue(source.start(sink))
            sources += source
        }

    private fun registerDownstreamReceiver(): RecordingReceiver {
        val receiver = RecordingReceiver()
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(GeelyVoiceInputSource.ACTION_RVOICEASSIST).apply {
                priority = -1_000
                addCategory(Intent.CATEGORY_DEFAULT)
            },
            ContextCompat.RECEIVER_EXPORTED,
        )
        downstreamReceivers += receiver
        return receiver
    }

    private fun validIntent(): Intent =
        Intent(GeelyVoiceInputSource.ACTION_RVOICEASSIST)
            .putExtra(
                GeelyVoiceInputSource.EXTRA_EVENT_TYPE,
                GeelyVoiceInputSource.EVENT_TYPE_VOICE_ASSIST,
            )
            .putExtra(
                GeelyVoiceInputSource.EXTRA_ACTION_TYPE,
                GeelyVoiceInputSource.ACTION_SHORT_PRESS,
            )

    private class RecordingReceiver : BroadcastReceiver() {
        var received = 0

        override fun onReceive(context: Context, intent: Intent) {
            received++
        }
    }
}
