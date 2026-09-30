.syntax unified
.arch armv7-a
.thumb
.text
.global gocsdk_uuid128_builder
.type gocsdk_uuid128_builder, %function
.thumb_func
gocsdk_uuid128_builder:
    // The sole goc_spp caller supplies requestPortPar=0, portPar=NULL, role=2.
    // Preserve r4-r6 and keep the stack 8-byte aligned at each call.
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
    add.w r0, r4, #0x10
    bl CsrBtPortParDefault
    // +0x1a is only halfword-aligned; never use STM here.
    adr r1, carplay_uuid
    add.w r0, r4, #0x1a
    movs r2, #16
    bl CsrMemCpy
    movs r3, #1
    strh r3, [r4, #0x2a]
    mov r0, r4
    pop {r4, r5, r6, pc}
.balign 4
carplay_uuid:
    // Target SPP/SDP copies bytes unchanged; canonical order is required.
    .byte 0x00,0x00,0x00,0x00,0xde,0xca,0xfa,0xde
    .byte 0xde,0xca,0xde,0xaf,0xde,0xca,0xca,0xfe
.size gocsdk_uuid128_builder, .-gocsdk_uuid128_builder
.section .note.GNU-stack,"",%progbits
