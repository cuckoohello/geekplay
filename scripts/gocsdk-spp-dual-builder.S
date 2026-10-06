.syntax unified
.arch armv7-a
.thumb
.text
.global gocsdk_dual_profile_builder
.type gocsdk_dual_profile_builder, %function
.thumb_func
gocsdk_dual_profile_builder:
    // r3 is the explicit service byte: 1=iAP2 UUID128, 2=standard SPP.
    cmp r3, #2
    beq.w GocStandardSppBuilder

    push {r4, r5, r6, lr}
    mov r4, r0
    mov r5, r1
    mov r6, r2
    movs r0, #0x2c
    bl CsrPmemAlloc
    strh r4, [r0, #2]
    mov r4, r0
    movs r3, #0x0f
    strh r3, [r4]
    str r5, [r4, #4]
    str r6, [r4, #8]
    movs r3, #2
    str r3, [r4, #0x0c]
    adds r0, r4, #0x10
    bl CsrBtPortParDefault
    adr r1, carplay_uuid
    adds r0, r4, #0x1a
    movs r2, #16
    bl CsrMemCpy
    movs r3, #1
    strh r3, [r4, #0x2a]
    mov r0, r4
    pop {r4, r5, r6, pc}

.balign 4
carplay_uuid:
    .byte 0x00,0x00,0x00,0x00,0xde,0xca,0xfa,0xde
    .byte 0xde,0xca,0xde,0xaf,0xde,0xca,0xca,0xfe
.size gocsdk_dual_profile_builder, .-gocsdk_dual_profile_builder

.section .note.GNU-stack,"",%progbits
