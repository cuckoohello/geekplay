/*
 * Isolated ARM32 execution of gocsdk builder/SDP code with synthetic data.
 * No daemon startup, Bluetooth, serial, socket or device writes.
 * Each case runs in a child; signal PC/code and checks return through a pipe.
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <ucontext.h>
#include <unistd.h>

static uint8_t arenas[4][192] __attribute__((aligned(16)));
static unsigned sizes[4], allocations;
static uint8_t *image;
static int report_fd;
struct result {
    int signal_number, signal_code, stage, passed;
    uint32_t pc_offset, fault_offset;
    unsigned allocations, primitive, canaries, sdp_ok, fields_ok;
};
static struct result result;

static void emit_and_exit(void) {
    result.allocations = allocations;
    (void)write(report_fd, &result, sizeof(result));
    _exit(0);
}

static void on_signal(int number, siginfo_t *info, void *context) {
    ucontext_t *uc = context;
    result.signal_number = number;
    result.signal_code = info->si_code;
    result.pc_offset = (uint32_t)uc->uc_mcontext.arm_pc - (uint32_t)image;
    result.fault_offset = (uint32_t)info->si_addr - (uint32_t)(arenas[0] + 32);
    emit_and_exit();
}

static void *allocate(unsigned size) {
    if (allocations >= 4 || size > 128) _exit(91);
    unsigned index = allocations++;
    sizes[index] = size;
    memset(arenas[index], 0xa5, sizeof(arenas[index]));
    memset(arenas[index] + 32, 0xc3, size);
    return arenas[index] + 32;
}

static unsigned check_canaries(void) {
    for (unsigned i = 0; i < allocations; ++i) {
        for (unsigned j = 0; j < 32; ++j)
            if (arenas[i][j] != 0xa5) return 0;
        for (unsigned j = 32 + sizes[i]; j < sizeof(arenas[i]); ++j)
            if (arenas[i][j] != 0xa5) return 0;
    }
    return 1;
}

static void store32(void *p, uintptr_t v) {
    uint32_t word = (uint32_t)v;
    memcpy(p, &word, sizeof(word));
}

static void run_case(const char *path, int is_stock, unsigned sample) {
    int fd = open(path, O_RDONLY);
    struct stat st;
    if (fd < 0 || fstat(fd, &st) < 0 || st.st_size != 2841668) _exit(92);
    size_t length = ((size_t)st.st_size + 4095) & ~4095u;
    image = mmap(NULL, length, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (image == MAP_FAILED) _exit(93);
    size_t done = 0;
    while (done < (size_t)st.st_size) {
        ssize_t got = read(fd, image + done, (size_t)st.st_size - done);
        if (got <= 0) _exit(94);
        done += (size_t)got;
    }
    close(fd);
    struct sigaction action = {0};
    action.sa_sigaction = on_signal;
    action.sa_flags = SA_SIGINFO;
    sigemptyset(&action.sa_mask);
    sigaction(SIGBUS, &action, NULL);
    sigaction(SIGSEGV, &action, NULL);
    sigaction(SIGILL, &action, NULL);
    sigaction(SIGABRT, &action, NULL);
    struct rlimit core_limit = {0, 0};
    setrlimit(RLIMIT_CORE, &core_limit);
    alarm(3);
    // ldr.w pc,[pc,#0]; .word allocator: redirect ONLY in this child's memory.
    const uint8_t jump[4] = {0xdf, 0xf8, 0x00, 0xf0};
    memcpy(image + 0x19428, jump, sizeof(jump));
    store32(image + 0x1942c, (uintptr_t)allocate);
    // Return assembled SDP bytes before original transport/global lookup.
    // mov r0,r4; add sp,#12; pop {r4,r5,r6,r7,pc}.
    const uint8_t sdp_return[] = {0x20,0x46,0x03,0xb0,0xf0,0xbd};
    memcpy(image + 0x68f7c, sdp_return, sizeof(sdp_return));
    __builtin___clear_cache((char *)image, (char *)image + length);
    if (mprotect(image, length, PROT_READ | PROT_EXEC) != 0) _exit(95);

    typedef void *(*builder_fn)(uint32_t, uint32_t, uint32_t, uint32_t, void *, uint32_t);
    builder_fn builder = (builder_fn)(image + 0x49651);
    uint32_t handle = 0x1200 + sample, address0 = 0x00563412 ^ sample, address1 = 0x009abcde ^ sample;
    result.stage = 1;
    uint8_t *message = builder(handle, address0, address1, 0, NULL, 2);
    result.stage = 2;
    uint8_t expected[44] = {0};
    expected[0] = is_stock ? 0 : 15;
    expected[2] = (uint8_t)handle;
    expected[3] = (uint8_t)(handle >> 8);
    store32(expected + 4, address0);
    store32(expected + 8, address1);
    expected[12] = 2;
    const uint8_t defaults[] = {7,3,0,1,2,4,0x11,0x13,0xff,0x3f};
    memcpy(expected + 16, defaults, sizeof(defaults));
    const uint8_t uuid[] = {0,0,0,0,0xde,0xca,0xfa,0xde,0xde,0xca,0xde,0xaf,0xde,0xca,0xca,0xfe};
    memcpy(expected + 26, uuid, sizeof(uuid));
    expected[42] = 1;
    if (message != arenas[0] + 32 || allocations != 1) _exit(96);
    result.primitive = (unsigned)message[0] | ((unsigned)message[1] << 8);
    if (is_stock) {
        expected[15] = 0xc3; // Original builder leaves alignment padding untouched.
        result.fields_ok = sizes[0] == 28 && !memcmp(message, expected, 26);
        result.sdp_ok = 1; // Stock does not construct a UUID128 request.
    } else {
        result.fields_ok = sizes[0] == 44 && !memcmp(message, expected, 44);
        // Use the exact target's SDP builder, with a synthetic CM instance/list.
        uint8_t cm[0x140] __attribute__((aligned(16))) = {0};
        uint8_t element[0x20] __attribute__((aligned(16))) = {0};
        store32(cm + 0x124, (uintptr_t)element);
        store32(element + 0x10, (uintptr_t)(message + 26));
        typedef uint8_t *(*sdp_fn)(void *);
        result.stage = 3;
        uint8_t *sdp = ((sdp_fn)(image + 0x68ef1))(cm);
        result.stage = 4;
        result.sdp_ok = allocations == 2 && sdp == arenas[1] + 32 && sizes[1] == 19
            && sdp[0] == 0x35 && sdp[1] == 0x11 && sdp[2] == 0x1c && !memcmp(sdp + 3, uuid, 16);
    }
    result.canaries = check_canaries();
    result.passed = result.fields_ok && result.canaries && result.sdp_ok;
    emit_and_exit();
}

int main(int argc, char **argv) {
    if (argc != 4) {
        fprintf(stderr, "usage: builder-probe stock old candidate\n");
        return 2;
    }
    int all_ok = 1;
    for (unsigned file = 0; file < 3; ++file) {
        for (unsigned sample = 0; sample < 3; ++sample) {
            int pipe_fd[2];
            if (pipe(pipe_fd)) return 3;
            pid_t child = fork();
            if (child < 0) return 4;
            if (!child) {
                close(pipe_fd[0]);
                report_fd = pipe_fd[1];
                run_case(argv[file + 1], file == 0, sample);
                _exit(97);
            }
            close(pipe_fd[1]);
            struct result received = {0};
            ssize_t bytes = read(pipe_fd[0], &received, sizeof(received));
            close(pipe_fd[0]);
            int status;
            waitpid(child, &status, 0);
            int expected = file == 1
                ? received.signal_number == SIGBUS && received.pc_offset == 0x4968a
                : received.signal_number == 0 && received.passed;
            int ok = bytes == sizeof(received) && WIFEXITED(status) && WEXITSTATUS(status) == 0 && expected;
            all_ok &= ok;
            printf("case=%s sample=%u expected_result=%s signal=%d code=%d pc_offset=0x%x "
                   "fault_offset=0x%x stage=%d primitive=0x%x fields=%u canaries=%u sdp=%u\n",
                   file == 0 ? "stock" : file == 1 ? "old" : "candidate", sample,
                   ok ? "pass" : "FAIL", received.signal_number, received.signal_code,
                   received.pc_offset, received.fault_offset, received.stage, received.primitive,
                   received.fields_ok, received.canaries, received.sdp_ok);
        }
    }
    return all_ok ? 0 : 1;
}
