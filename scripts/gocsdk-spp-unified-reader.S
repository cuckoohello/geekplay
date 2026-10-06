.syntax unified
.arch armv7-a
.thumb
.text

.global gocsdk_unified_reader_tail
.type gocsdk_unified_reader_tail, %function
.thumb_func
gocsdk_unified_reader_tail:
    // The 13-byte handshake is service(1) followed by the existing ASCII MAC(12).
    add.w r8, r9, #4
    mov r0, r8
    adds r1, r7, #1
    bl ParseBluetoothAddress
    cbz r0, reader_parse_failure
    ldrb r3, [r7]
    strb r3, [r8, #5]
    // 16-bit B from 0x355dc to the existing success path at 0x356b0.
    .hword 0xe068

reader_parse_failure:
    // 16-bit B from 0x355de to the existing close path at 0x3570e.
    .hword 0xe096
.size gocsdk_unified_reader_tail, .-gocsdk_unified_reader_tail

.global gocsdk_standard_spp_builder
.type gocsdk_standard_spp_builder, %function
.thumb_func
gocsdk_standard_spp_builder:
    // The sole goc_spp caller uses role=2 and no custom port parameters.
    push {r4, r5, r6, lr}
    mov r4, r0
    mov r5, r1
    mov r6, r2
    movs r0, #0x1c
    bl CsrPmemAlloc
    strh r4, [r0, #2]
    mov r4, r0
    movs r3, #0
    strh r3, [r4]
    str r5, [r4, #4]
    str r6, [r4, #8]
    movs r3, #2
    str r3, [r4, #0x0c]
    adds r0, r4, #0x10
    bl CsrBtPortParDefault
    mov r0, r4
    pop {r4, r5, r6, pc}
.size gocsdk_standard_spp_builder, .-gocsdk_standard_spp_builder

.section .note.GNU-stack,"",%progbits
