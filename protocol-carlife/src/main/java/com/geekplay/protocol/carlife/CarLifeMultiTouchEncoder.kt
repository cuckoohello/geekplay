package com.geekplay.protocol.carlife

import com.geekplay.media.host.HostPointerAction
import com.geekplay.media.host.HostPointerContact
import com.geekplay.media.host.HostPointerFrame
import kotlin.math.roundToInt

/**
 * Translates host pointer frames into CarLife's two-contact touch model.
 *
 * CarLife addresses the first contact through x/y and the second through pointerX/pointerY. Slot
 * ownership follows contact ids rather than list order so a stable gesture keeps stable slots.
 */
internal class CarLifeMultiTouchEncoder {
    private var primary: Contact? = null
    private var secondary: Contact? = null
    private var lastPrimaryX = 0
    private var lastPrimaryY = 0

    fun encode(frame: HostPointerFrame): List<CarLifeTouchAction> {
        val contacts = frame.contacts.associateBy(HostPointerContact::id)
        return when (frame.action) {
            HostPointerAction.DOWN -> {
                reset()
                val contact = frame.contacts.firstOrNull() ?: return emptyList()
                primary = contact.toContact(frame)
                rememberPrimary()
                listOfNotNull(touch(CarLifeTouchActionCode.DOWN, primary, null))
            }

            HostPointerAction.POINTER_DOWN -> {
                val currentPrimary = primary ?: return emptyList()
                if (secondary != null) return emptyList()
                val next = frame.contacts
                    .asSequence()
                    .filter { it.down && it.id != currentPrimary.id }
                    .minByOrNull { it.id }
                    ?: return emptyList()
                updatePrimary(contacts, frame)
                secondary = next.toContact(frame)
                listOfNotNull(
                    touch(
                        CarLifeTouchActionCode.POINTER_DOWN or
                            (1 shl CarLifeTouchActionCode.POINTER_INDEX_SHIFT),
                        primary,
                        secondary,
                    ),
                )
            }

            HostPointerAction.MOVE -> {
                if (frame.contacts.isEmpty()) return emptyList()
                if (primary == null) {
                    val contact = frame.contacts.firstOrNull() ?: return emptyList()
                    primary = contact.toContact(frame)
                    rememberPrimary()
                }
                updatePrimary(contacts, frame)
                updateSecondary(contacts, frame)
                listOfNotNull(touch(CarLifeTouchActionCode.MOVE, primary, secondary))
            }

            HostPointerAction.POINTER_UP -> {
                val lifted = frame.contacts.firstOrNull { !it.down } ?: return emptyList()
                when (lifted.id) {
                    secondary?.id -> {
                        updatePrimary(contacts, frame)
                        updateSecondary(contacts, frame)
                        val result = touch(
                            CarLifeTouchActionCode.POINTER_UP or
                                (1 shl CarLifeTouchActionCode.POINTER_INDEX_SHIFT),
                            primary,
                            secondary,
                        )
                        secondary = null
                        listOfNotNull(result)
                    }

                    primary?.id -> {
                        updatePrimary(contacts, frame)
                        updateSecondary(contacts, frame)
                        val remaining = secondary
                        val result = touch(
                            CarLifeTouchActionCode.POINTER_UP,
                            remaining ?: primary,
                            null,
                        )
                        primary = remaining
                        secondary = null
                        rememberPrimary()
                        listOfNotNull(result)
                    }

                    else -> emptyList()
                }
            }

            HostPointerAction.UP -> {
                if (primary == null) return emptyList()
                updatePrimary(contacts, frame)
                val result = touch(CarLifeTouchActionCode.UP, primary, null)
                reset()
                listOfNotNull(result)
            }

            HostPointerAction.CANCEL -> cancel(contacts, frame)
            HostPointerAction.OTHER -> emptyList()
        }
    }

    private fun cancel(
        contacts: Map<Int, HostPointerContact>,
        frame: HostPointerFrame,
    ): List<CarLifeTouchAction> {
        if (primary != null) updatePrimary(contacts, frame)
        if (secondary != null) updateSecondary(contacts, frame)
        val first = primary ?: Contact(lastPrimaryX, lastPrimaryY)
        val second = secondary
        val result = if (second == null) {
            listOfNotNull(touch(CarLifeTouchActionCode.UP, first, null))
        } else {
            listOfNotNull(
                touch(
                    CarLifeTouchActionCode.POINTER_UP or
                        (1 shl CarLifeTouchActionCode.POINTER_INDEX_SHIFT),
                    first,
                    second,
                ),
                touch(CarLifeTouchActionCode.UP, first, null),
            )
        }
        reset()
        return result
    }

    private fun touch(
        action: Int,
        primary: Contact?,
        secondary: Contact?,
    ): CarLifeTouchAction? {
        val first = primary ?: return null
        return CarLifeTouchAction(
            action = action,
            x = first.x,
            y = first.y,
            pointerX = secondary?.x,
            pointerY = secondary?.y,
        )
    }

    private fun updatePrimary(
        contacts: Map<Int, HostPointerContact>,
        frame: HostPointerFrame,
    ) {
        val id = primary?.id ?: return
        contacts[id]?.let {
            primary = it.toContact(frame)
            rememberPrimary()
        }
    }

    private fun updateSecondary(
        contacts: Map<Int, HostPointerContact>,
        frame: HostPointerFrame,
    ) {
        val id = secondary?.id ?: return
        contacts[id]?.let { secondary = it.toContact(frame) }
    }

    private fun rememberPrimary() {
        primary?.let {
            lastPrimaryX = it.x
            lastPrimaryY = it.y
        }
    }

    private fun reset() {
        primary = null
        secondary = null
    }

    private fun HostPointerContact.toContact(frame: HostPointerFrame): Contact =
        Contact(
            x = x.coerceIn(0f, frame.width.toFloat()).roundToInt(),
            y = y.coerceIn(0f, frame.height.toFloat()).roundToInt(),
            id = id,
        )

    private data class Contact(
        val x: Int,
        val y: Int,
        val id: Int = -1,
    )
}
