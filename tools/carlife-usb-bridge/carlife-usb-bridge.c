#include <errno.h>
#include <netinet/in.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <sys/types.h>
#include <unistd.h>
#include <pthread.h>
#include <signal.h>
#include <libusb.h>

#define DEFAULT_VID 0x18d1
#define DEFAULT_PID 0x2d01
#define DEFAULT_PORT 16363
#define BULK_CHUNK_BYTES 16384
#define BULK_IN_TIMEOUT_MS 500
#define BULK_OUT_TIMEOUT_MS 5000

static volatile int g_running = 1;

static void handle_sigint(int sig) {
    (void)sig;
    g_running = 0;
}

typedef struct {
    libusb_device_handle *usb;
    int client_fd;
    unsigned char out_endpoint;
    unsigned char in_endpoint;
    pthread_mutex_t write_lock;
} bridge_ctx;

static ssize_t write_all(int fd, const unsigned char *buf, size_t len) {
    size_t sent = 0;
    while (sent < len) {
        ssize_t n = send(fd, buf + sent, len - sent, 0);
        if (n < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        if (n == 0) return -1;
        sent += (size_t)n;
    }
    return (ssize_t)sent;
}

static void *reader_thread(void *arg) {
    bridge_ctx *ctx = (bridge_ctx *)arg;
    unsigned char buf[BULK_CHUNK_BYTES];
    while (g_running) {
        int transferred = 0;
        int rc = libusb_bulk_transfer(ctx->usb, ctx->in_endpoint, buf,
                                      sizeof(buf), &transferred,
                                      BULK_IN_TIMEOUT_MS);
        if (rc == LIBUSB_ERROR_TIMEOUT) continue;
        if (rc < 0) {
            fprintf(stderr, "[rx] bulk_transfer rc=%d (%s)\n", rc,
                    libusb_strerror(rc));
            break;
        }
        if (transferred <= 0) continue;
        if (write_all(ctx->client_fd, buf, (size_t)transferred) < 0) {
            fprintf(stderr, "[rx] tcp send failed: %s\n", strerror(errno));
            break;
        }
    }
    shutdown(ctx->client_fd, SHUT_RDWR);
    return NULL;
}

static int forward_tcp_to_bulk(bridge_ctx *ctx) {
    unsigned char buf[BULK_CHUNK_BYTES];
    while (g_running) {
        ssize_t n = recv(ctx->client_fd, buf, sizeof(buf), 0);
        if (n == 0) return 0;
        if (n < 0) {
            if (errno == EINTR) continue;
            fprintf(stderr, "[tx] recv failed: %s\n", strerror(errno));
            return -1;
        }
        size_t offset = 0;
        while (offset < (size_t)n) {
            int transferred = 0;
            size_t chunk = (size_t)n - offset;
            pthread_mutex_lock(&ctx->write_lock);
            int rc = libusb_bulk_transfer(ctx->usb, ctx->out_endpoint,
                                          buf + offset, (int)chunk,
                                          &transferred, BULK_OUT_TIMEOUT_MS);
            pthread_mutex_unlock(&ctx->write_lock);
            if (rc < 0) {
                fprintf(stderr, "[tx] bulk_transfer rc=%d (%s)\n", rc,
                        libusb_strerror(rc));
                return -1;
            }
            if (transferred <= 0) {
                fprintf(stderr, "[tx] zero transferred, aborting\n");
                return -1;
            }
            offset += (size_t)transferred;
        }
    }
    return 0;
}

static int open_accessory(libusb_context *ctx, uint16_t vid, uint16_t pid,
                          libusb_device_handle **out_handle,
                          unsigned char *out_ep, unsigned char *in_ep) {
    libusb_device_handle *h = libusb_open_device_with_vid_pid(ctx, vid, pid);
    if (!h) {
        fprintf(stderr, "libusb open %04x:%04x failed\n", vid, pid);
        return -1;
    }
    libusb_detach_kernel_driver(h, 0);
    int rc = libusb_claim_interface(h, 0);
    if (rc < 0) {
        fprintf(stderr, "claim_interface rc=%d (%s)\n", rc,
                libusb_strerror(rc));
        libusb_close(h);
        return -1;
    }
    *out_handle = h;
    *out_ep = 0x01;
    *in_ep = 0x81;
    return 0;
}

static int listen_tcp(int port) {
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) {
        perror("socket");
        return -1;
    }
    int yes = 1;
    setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &yes, sizeof(yes));
    struct sockaddr_in addr = {0};
    addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    addr.sin_port = htons((uint16_t)port);
    if (bind(fd, (struct sockaddr *)&addr, sizeof(addr)) < 0) {
        perror("bind");
        close(fd);
        return -1;
    }
    if (listen(fd, 1) < 0) {
        perror("listen");
        close(fd);
        return -1;
    }
    return fd;
}

int main(int argc, char **argv) {
    uint16_t vid = DEFAULT_VID;
    uint16_t pid = DEFAULT_PID;
    int port = DEFAULT_PORT;
    if (argc >= 3) {
        vid = (uint16_t)strtoul(argv[1], NULL, 16);
        pid = (uint16_t)strtoul(argv[2], NULL, 16);
    }
    if (argc >= 4) port = atoi(argv[3]);

    signal(SIGINT, handle_sigint);
    signal(SIGTERM, handle_sigint);
    signal(SIGPIPE, SIG_IGN);

    libusb_context *usbctx = NULL;
    if (libusb_init(&usbctx) < 0) {
        fprintf(stderr, "libusb_init failed\n");
        return 1;
    }

    libusb_device_handle *usb = NULL;
    unsigned char out_ep = 0, in_ep = 0;
    if (open_accessory(usbctx, vid, pid, &usb, &out_ep, &in_ep) < 0) {
        libusb_exit(usbctx);
        return 2;
    }
    fprintf(stderr, "[+] accessory %04x:%04x claimed (bulk out=0x%02x in=0x%02x)\n",
            vid, pid, out_ep, in_ep);

    int listen_fd = listen_tcp(port);
    if (listen_fd < 0) {
        libusb_release_interface(usb, 0);
        libusb_close(usb);
        libusb_exit(usbctx);
        return 3;
    }
    fprintf(stderr, "[+] listening on 127.0.0.1:%d (single client)\n", port);

    while (g_running) {
        struct sockaddr_in peer;
        socklen_t peer_len = sizeof(peer);
        int client = accept(listen_fd, (struct sockaddr *)&peer, &peer_len);
        if (client < 0) {
            if (errno == EINTR) continue;
            perror("accept");
            break;
        }
        fprintf(stderr, "[+] client connected\n");

        bridge_ctx ctx;
        ctx.usb = usb;
        ctx.client_fd = client;
        ctx.out_endpoint = out_ep;
        ctx.in_endpoint = in_ep;
        pthread_mutex_init(&ctx.write_lock, NULL);

        pthread_t rx;
        pthread_create(&rx, NULL, reader_thread, &ctx);
        forward_tcp_to_bulk(&ctx);
        shutdown(client, SHUT_RDWR);
        pthread_join(rx, NULL);
        pthread_mutex_destroy(&ctx.write_lock);
        close(client);
        fprintf(stderr, "[+] client disconnected\n");
    }

    close(listen_fd);
    libusb_release_interface(usb, 0);
    libusb_close(usb);
    libusb_exit(usbctx);
    return 0;
}
