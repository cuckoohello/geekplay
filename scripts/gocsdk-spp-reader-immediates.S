.syntax unified
.arch armv7-a
.thumb
.text

.global gocsdk_reader_remaining_patch
.type gocsdk_reader_remaining_patch, %function
.thumb_func
gocsdk_reader_remaining_patch:
    rsb.w r2, r9, #13
.size gocsdk_reader_remaining_patch, .-gocsdk_reader_remaining_patch

.global gocsdk_reader_threshold_patch
.type gocsdk_reader_threshold_patch, %function
.thumb_func
gocsdk_reader_threshold_patch:
    cmp r0, #12
.size gocsdk_reader_threshold_patch, .-gocsdk_reader_threshold_patch

.section .note.GNU-stack,"",%progbits
