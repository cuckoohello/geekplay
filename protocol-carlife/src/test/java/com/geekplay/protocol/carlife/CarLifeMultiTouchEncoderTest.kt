package com.geekplay.protocol.carlife

import com.geekplay.media.host.HostPointerAction
import com.geekplay.media.host.HostPointerContact
import com.geekplay.media.host.HostPointerFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeMultiTouchEncoderTest {
    private val encoder = CarLifeMultiTouchEncoder()

    @Test
    fun singleFingerDownMoveUpUsesPrimarySlot() {
        assertEquals(
            CarLifeTouchAction(0, 10, 20),
            single(HostPointerAction.DOWN, contact(7, 10f, 20f)),
        )
        assertEquals(
            CarLifeTouchAction(2, 30, 40),
            single(HostPointerAction.MOVE, contact(7, 30f, 40f)),
        )
        assertEquals(
            CarLifeTouchAction(1, 30, 40),
            single(HostPointerAction.UP, contact(7, 30f, 40f, down = false)),
        )
        assertNull(single(HostPointerAction.UP, contact(7, 30f, 40f, down = false)))
    }

    @Test
    fun secondFingerDownUsesPointerIndexOneAndKeepsContactSlotsById() {
        encoder.encode(frame(HostPointerAction.DOWN, contact(7, 10f, 20f)))

        assertEquals(
            CarLifeTouchAction(261, 10, 20, 30, 40),
            single(
                HostPointerAction.POINTER_DOWN,
                contact(7, 10f, 20f),
                contact(9, 30f, 40f),
            ),
        )
        assertEquals(
            CarLifeTouchAction(2, 40, 50, 50, 60),
            single(
                HostPointerAction.MOVE,
                contact(9, 50f, 60f),
                contact(7, 40f, 50f),
            ),
        )
    }

    @Test
    fun secondFingerUpSends262AndDropsPointerFields() {
        twoFingerGesture()

        assertEquals(
            CarLifeTouchAction(262, 15, 25, 35, 45),
            single(
                HostPointerAction.POINTER_UP,
                contact(7, 15f, 25f),
                contact(9, 35f, 45f, down = false),
            ),
        )
        assertEquals(
            CarLifeTouchAction(2, 16, 26),
            single(HostPointerAction.MOVE, contact(7, 16f, 26f)),
        )
        assertEquals(
            CarLifeTouchAction(1, 16, 26),
            single(HostPointerAction.UP, contact(7, 16f, 26f, down = false)),
        )
    }

    @Test
    fun firstFingerUpSends6AndPromotesRemainingFingerToPrimarySlot() {
        twoFingerGesture()

        assertEquals(
            CarLifeTouchAction(6, 35, 45),
            single(
                HostPointerAction.POINTER_UP,
                contact(7, 15f, 25f, down = false),
                contact(9, 35f, 45f),
            ),
        )
        assertEquals(
            CarLifeTouchAction(2, 36, 46),
            single(HostPointerAction.MOVE, contact(9, 36f, 46f)),
        )
        assertEquals(
            CarLifeTouchAction(1, 36, 46),
            single(HostPointerAction.UP, contact(9, 36f, 46f, down = false)),
        )
    }

    @Test
    fun cancelSendsUpAndResetsGesture() {
        encoder.encode(frame(HostPointerAction.DOWN, contact(7, 10f, 20f)))
        encoder.encode(frame(HostPointerAction.MOVE, contact(7, 15f, 25f)))

        assertEquals(
            CarLifeTouchAction(1, 15, 25),
            single(
                HostPointerAction.CANCEL,
                contact(7, 15f, 25f, down = false),
            ),
        )
        assertEquals(
            CarLifeTouchAction(0, 5, 6),
            single(HostPointerAction.DOWN, contact(8, 5f, 6f)),
        )
    }

    @Test
    fun cancelWithTwoFingersLiftsSecondaryThenPrimary() {
        twoFingerGesture()

        assertEquals(
            listOf(
                CarLifeTouchAction(262, 15, 25, 35, 45),
                CarLifeTouchAction(1, 15, 25),
            ),
            encoder.encode(
                frame(
                    HostPointerAction.CANCEL,
                    contact(7, 15f, 25f, down = false),
                    contact(9, 35f, 45f, down = false),
                ),
            ),
        )
        assertEquals(
            CarLifeTouchAction(0, 5, 6),
            single(HostPointerAction.DOWN, contact(8, 5f, 6f)),
        )
    }

    @Test
    fun cancelWithoutContactsUsesLastPrimaryPosition() {
        encoder.encode(frame(HostPointerAction.DOWN, contact(7, 10f, 20f)))

        assertEquals(
            CarLifeTouchAction(1, 10, 20),
            encoder.encode(HostPointerFrame.cancel(WIDTH, HEIGHT)).singleOrNull(),
        )
    }

    @Test
    fun thirdFingerIsIgnoredWhileTwoContactsAreActive() {
        twoFingerGesture()

        assertNull(
            single(
                HostPointerAction.POINTER_DOWN,
                contact(7, 10f, 20f),
                contact(9, 30f, 40f),
                contact(11, 50f, 60f),
            ),
        )
        assertEquals(
            CarLifeTouchAction(2, 15, 25, 35, 45),
            single(
                HostPointerAction.MOVE,
                contact(11, 55f, 65f),
                contact(9, 35f, 45f),
                contact(7, 15f, 25f),
            ),
        )
        assertNull(
            single(
                HostPointerAction.POINTER_UP,
                contact(7, 15f, 25f),
                contact(9, 35f, 45f),
                contact(11, 55f, 65f, down = false),
            ),
        )
        assertEquals(
            CarLifeTouchAction(262, 15, 25, 35, 45),
            single(
                HostPointerAction.POINTER_UP,
                contact(7, 15f, 25f),
                contact(9, 35f, 45f, down = false),
            ),
        )
        assertEquals(
            CarLifeTouchAction(1, 15, 25),
            single(HostPointerAction.UP, contact(7, 15f, 25f, down = false)),
        )
    }

    @Test
    fun otherActionIsIgnoredWithoutChangingGestureState() {
        encoder.encode(frame(HostPointerAction.DOWN, contact(7, 10f, 20f)))

        assertTrue(encoder.encode(frame(HostPointerAction.OTHER, contact(7, 12f, 22f))).isEmpty())
        assertEquals(
            CarLifeTouchAction(2, 10, 20),
            single(HostPointerAction.MOVE, contact(7, 10f, 20f)),
        )
    }

    private fun twoFingerGesture() {
        encoder.encode(frame(HostPointerAction.DOWN, contact(7, 10f, 20f)))
        encoder.encode(
            frame(
                HostPointerAction.POINTER_DOWN,
                contact(7, 10f, 20f),
                contact(9, 30f, 40f),
            ),
        )
    }

    private fun single(
        action: HostPointerAction,
        vararg contacts: HostPointerContact,
    ): CarLifeTouchAction? = encoder.encode(frame(action, *contacts)).singleOrNull()

    private fun contact(
        id: Int,
        x: Float,
        y: Float,
        down: Boolean = true,
    ) = HostPointerContact(id = id, x = x, y = y, down = down)

    private fun frame(
        action: HostPointerAction,
        vararg contacts: HostPointerContact,
    ) = HostPointerFrame(
        action = action,
        width = WIDTH,
        height = HEIGHT,
        contacts = contacts.toList(),
    )

    private companion object {
        const val WIDTH = 400
        const val HEIGHT = 200
    }
}
