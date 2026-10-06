/*
 * Isolated ARM32 execution of the dual-profile parser and request builders.
 * It does not start gocsdk or access Bluetooth, sockets, serial, or device nodes.
 */
#define _GNU_SOURCE
#include <fcntl.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <ucontext.h>
#include <unistd.h>

static uint8_t arenas[4][192] __attribute__((aligned(16)));
static unsigned sizes[4], allocations;
static uint8_t *image;

static void on_signal(int number, siginfo_t *info, void *context) {
    ucontext_t *uc = context;
    uint32_t pc = (uint32_t)uc->uc_mcontext.arm_pc - (uint32_t)image;
    fprintf(
        stderr,
        "signal=%d code=%d pc_offset=0x%x fault=%p\n",
        number,
        info->si_code,
        pc,
        info->si_addr
    );
    _exit(128 + number);
}

static void *allocate(unsigned size) {
    if (allocations >= 4 || size > 128) _exit(91);
    unsigned index = allocations++;
    sizes[index] = size;
    memset(arenas[index], 0xa5, sizeof(arenas[index]));
    memset(arenas[index] + 32, 0xc3, size);
    return arenas[index] + 32;
}

static size_t probe_strlen(const char *value) {
    const char *cursor = value;
    while (*cursor) ++cursor;
    return (size_t)(cursor - value);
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

static void reset_allocations(void) {
    memset(sizes, 0, sizeof(sizes));
    memset(arenas, 0, sizeof(arenas));
    allocations = 0;
}

static void store32(void *pointer, uintptr_t value) {
    uint32_t word = (uint32_t)value;
    memcpy(pointer, &word, sizeof(word));
}

typedef void *(*builder_fn)(uint32_t, uint32_t, uint32_t, uint32_t);

static void *call_builder(
    builder_fn builder,
    uint32_t handle,
    uint32_t address0,
    uint32_t address1,
    uint32_t selector,
    void **r2_result
) {
    register uint32_t r0 asm("r0") = handle;
    register uint32_t r1 asm("r1") = address0;
    register uint32_t r2 asm("r2") = address1;
    register uint32_t r3 asm("r3") = selector;
    asm volatile(
        "blx %[target]"
        : "+r"(r0), "+r"(r1), "+r"(r2), "+r"(r3)
        : [target] "r"(builder)
        : "r12", "lr", "cc", "memory"
    );
    *r2_result = (void *)r2;
    return (void *)r0;
}

static int verify_handshake(void) {
    typedef int (*parser_fn)(uint8_t *, char *);
    parser_fn parser = (parser_fn)(image + 0x33961);
    uint8_t handshake[] = {
        1, 'A', 'A', 'B', 'B', 'C', 'C', 'D', 'D', 'E', 'E', 'F', 'F', 0
    };
    uint8_t address[8];
    memset(address, 0xa5, sizeof(address));
    if (parser(address, (char *)handshake + 1) != 1) return 0;
    address[5] = handshake[0];

    uint32_t lap;
    uint16_t nap;
    memcpy(&lap, address, sizeof(lap));
    memcpy(&nap, address + 6, sizeof(nap));
    return lap == 0x00ddeeff && address[4] == 0xcc && address[5] == 1
        && nap == 0xaabb;
}

static int verify_builder(unsigned service) {
    builder_fn builder = (builder_fn)(image + 0x49651);
    uint32_t handle = 0x1234;
    uint32_t address0 = 0x00ddeeff;
    uint32_t address1 = 0xaabb00cc;
    void *r2_result = NULL;
    reset_allocations();
    uint8_t *message = call_builder(
        builder,
        handle,
        address0,
        address1,
        service,
        &r2_result
    );
    if (message != arenas[0] + 32 || allocations != 1) return 0;

    uint8_t expected[44] = {0};
    expected[0] = service == 2 ? 0 : 15;
    expected[2] = 0x34;
    expected[3] = 0x12;
    store32(expected + 4, address0);
    store32(expected + 8, address1);
    expected[12] = 2;
    const uint8_t defaults[] = {7,3,0,1,2,4,0x11,0x13,0xff,0x3f};
    memcpy(expected + 16, defaults, sizeof(defaults));

    if (service == 2) {
        return sizes[0] == 28 && !memcmp(message, expected, 26) && check_canaries();
    }

    const uint8_t uuid[] = {
        0,0,0,0,0xde,0xca,0xfa,0xde,
        0xde,0xca,0xde,0xaf,0xde,0xca,0xca,0xfe
    };
    memcpy(expected + 26, uuid, sizeof(uuid));
    expected[42] = 1;
    if (sizes[0] != 44 || memcmp(message, expected, sizeof(expected))) return 0;

    uint8_t cm[0x140] __attribute__((aligned(16))) = {0};
    uint8_t element[0x20] __attribute__((aligned(16))) = {0};
    store32(cm + 0x124, (uintptr_t)element);
    store32(element + 0x10, (uintptr_t)(message + 26));
    typedef uint8_t *(*sdp_fn)(void *);
    uint8_t *sdp = ((sdp_fn)(image + 0x68ef1))(cm);
    return allocations == 2 && sdp == arenas[1] + 32 && sizes[1] == 19
        && sdp[0] == 0x35 && sdp[1] == 0x11 && sdp[2] == 0x1c
        && !memcmp(sdp + 3, uuid, sizeof(uuid)) && check_canaries();
}

int main(int argc, char **argv) {
    if (argc != 2) {
        fprintf(stderr, "usage: dual-spp-probe candidate\n");
        return 2;
    }
    int fd = open(argv[1], O_RDONLY);
    struct stat status;
    if (fd < 0 || fstat(fd, &status) < 0 || status.st_size != 2841668) return 3;
    size_t length = ((size_t)status.st_size + 4095) & ~4095u;
    image = mmap(NULL, length, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (image == MAP_FAILED) return 4;
    size_t done = 0;
    while (done < (size_t)status.st_size) {
        ssize_t count = read(fd, image + done, (size_t)status.st_size - done);
        if (count <= 0) return 5;
        done += (size_t)count;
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

    const uint8_t jump[4] = {0xdf, 0xf8, 0x00, 0xf0};
    memcpy(image + 0x19428, jump, sizeof(jump));
    store32(image + 0x1942c, (uintptr_t)allocate);
    const uint8_t arm_jump[4] = {0x04, 0xf0, 0x1f, 0xe5};
    memcpy(image + 0xe028, arm_jump, sizeof(arm_jump));
    store32(image + 0xe02c, (uintptr_t)probe_strlen);
    const uint8_t sdp_return[] = {0x20,0x46,0x03,0xb0,0xf0,0xbd};
    memcpy(image + 0x68f7c, sdp_return, sizeof(sdp_return));
    __builtin___clear_cache((char *)image, (char *)image + length);
    if (mprotect(image, length, PROT_READ | PROT_EXEC) != 0) return 6;

    int handshake_ok = verify_handshake();
    int iap2_ok = verify_builder(1);
    int spp_ok = verify_builder(2);
    printf(
        "handshake=%s iap2=%s spp=%s\n",
        handshake_ok ? "pass" : "FAIL",
        iap2_ok ? "pass" : "FAIL",
        spp_ok ? "pass" : "FAIL"
    );
    return handshake_ok && iap2_ok && spp_ok ? 0 : 1;
}
