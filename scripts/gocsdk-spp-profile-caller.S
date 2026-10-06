.syntax unified
.arch armv7-a
.thumb
.text
.global gocsdk_profile_caller_patch
.type gocsdk_profile_caller_patch, %function
.thumb_func
gocsdk_profile_caller_patch:
    // Consume the explicit service byte and clear the padding before any later
    // address copy or comparison. Both builders fix role=2 and default ports.
    ldrb r3, [r7, #5]
    movs r0, #0
    strb r0, [r7, #5]
    ldm r7, {r1, r2}
    ldrh.w r0, [r5, #0x198]
    bl GocDualProfileBuilder
    mov r2, r0
.size gocsdk_profile_caller_patch, .-gocsdk_profile_caller_patch

    nop
    nop

.global gocsdk_profile_log_patch
.type gocsdk_profile_log_patch, %function
.thumb_func
gocsdk_profile_log_patch:
    // r9 no longer holds role=2 after the compact caller patch.
    movs r2, #2
    str r2, [sp]
.size gocsdk_profile_log_patch, .-gocsdk_profile_log_patch

.section .note.GNU-stack,"",%progbits
