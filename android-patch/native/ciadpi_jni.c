#include <arpa/inet.h>
#include <errno.h>
#include <netinet/in.h>
#include <signal.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>
#include <jni.h>

#ifdef __ANDROID__
#include <android/log.h>
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "AntiBlock", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "AntiBlock", __VA_ARGS__)
#else
#define LOGI(...) do { fprintf(stdout, "[AntiBlock] " __VA_ARGS__); fprintf(stdout, "\n"); fflush(stdout); } while (0)
#define LOGE(...) do { fprintf(stderr, "[AntiBlock] " __VA_ARGS__); fprintf(stderr, "\n"); fflush(stderr); } while (0)
#endif

#include "params.h"
#include "proxy.h"

extern int parse_args(int argc, char **argv);
extern int init(void);
extern void clear_params(char *line, char **argv);
extern int optind;
extern int opterr;
#ifdef __ANDROID__
extern int optreset;
#endif

/* Post-connect TCP socket tuning flags read by patched proxy.c. */
int g_tubr_post_mss = 0;
int g_tubr_post_wclamp = 0;

static _Atomic int g_srv_fd = -1;
static char **g_argv = NULL;
static int g_argc = 0;

static void free_saved_argv(void) {
    if (g_argv != NULL) {
        for (int i = 0; i < g_argc; i++) {
            free(g_argv[i]);
        }
        free(g_argv);
        g_argv = NULL;
        g_argc = 0;
    }
}

static void reset_global_params(void) {
    struct params defaults = {
        .await_int = 10,
        .ipv6 = 1,
        .resolve = 1,
        .udp = 1,
        .max_open = 512,
        .bfsize = 16384,
        .baddr = {
            .in6 = { .sin6_family = AF_INET6 }
        },
        .laddr = {
            .in = { .sin_family = AF_INET }
        },
        .debug = 0
    };
    params = defaults;
    g_tubr_post_mss = 0;
    g_tubr_post_wclamp = 0;
}

static int parse_bounded_int(const char *s, int min_v, int max_v, int *out) {
    if (!s || !*s) {
        return -1;
    }
    char *end = NULL;
    long v = strtol(s, &end, 10);
    if (end == s || *end != '\0' || v < min_v || v > max_v) {
        return -1;
    }
    *out = (int)v;
    return 0;
}

JNIEXPORT jint JNICALL
Java_com_liskovsoft_sharedutils_okhttp_NativeCiadpi_nativeCreateSocket(
        JNIEnv *env, jclass cls, jobjectArray jargs) {
    (void)cls;

    if (atomic_load(&g_srv_fd) >= 0) {
        LOGE("nativeCreateSocket called while socket is already active");
        return -1;
    }

    if (jargs == NULL) {
        return -1;
    }

    int argc = (*env)->GetArrayLength(env, jargs);
    if (argc <= 0) {
        return -1;
    }

    clear_params(NULL, NULL);
    free_saved_argv();
    reset_global_params();

    char **raw = (char **)calloc((size_t)argc + 1, sizeof(char *));
    if (!raw) {
        return -1;
    }

    for (int i = 0; i < argc; i++) {
        jstring jstr = (jstring)(*env)->GetObjectArrayElement(env, jargs, i);
        if (!jstr) {
            for (int j = 0; j < i; j++) free(raw[j]);
            free(raw);
            return -1;
        }
        const char *utf = (*env)->GetStringUTFChars(env, jstr, NULL);
        if (!utf) {
            (*env)->DeleteLocalRef(env, jstr);
            for (int j = 0; j < i; j++) free(raw[j]);
            free(raw);
            return -1;
        }
        raw[i] = strdup(utf);
        (*env)->ReleaseStringUTFChars(env, jstr, utf);
        (*env)->DeleteLocalRef(env, jstr);
        if (!raw[i]) {
            for (int j = 0; j < i; j++) free(raw[j]);
            free(raw);
            return -1;
        }
    }

    /* Intercept and strip custom TUBR post-connect kernel flags before ciadpi parse_args(). */
    char **filtered = (char **)calloc((size_t)argc + 1, sizeof(char *));
    if (!filtered) {
        for (int i = 0; i < argc; i++) free(raw[i]);
        free(raw);
        return -1;
    }
    int fargc = 0;
    int flag_err = 0;
    for (int i = 0; i < argc; i++) {
        if (strcmp(raw[i], "--tubr-mss") == 0 && i + 1 < argc) {
            if (parse_bounded_int(raw[i + 1], 64, 1460, &g_tubr_post_mss) != 0) {
                LOGE("Invalid --tubr-mss value: %s", raw[i + 1]);
                flag_err = 1;
            }
            free(raw[i]);
            free(raw[i + 1]);
            i++;
            continue;
        }
        if (strncmp(raw[i], "--tubr-mss=", 11) == 0) {
            if (parse_bounded_int(raw[i] + 11, 64, 1460, &g_tubr_post_mss) != 0) {
                LOGE("Invalid --tubr-mss value: %s", raw[i]);
                flag_err = 1;
            }
            free(raw[i]);
            continue;
        }
        if (strcmp(raw[i], "--tubr-wclamp") == 0 && i + 1 < argc) {
            if (parse_bounded_int(raw[i + 1], 256, 65536, &g_tubr_post_wclamp) != 0) {
                LOGE("Invalid --tubr-wclamp value: %s", raw[i + 1]);
                flag_err = 1;
            }
            free(raw[i]);
            free(raw[i + 1]);
            i++;
            continue;
        }
        if (strncmp(raw[i], "--tubr-wclamp=", 14) == 0) {
            if (parse_bounded_int(raw[i] + 14, 256, 65536, &g_tubr_post_wclamp) != 0) {
                LOGE("Invalid --tubr-wclamp value: %s", raw[i]);
                flag_err = 1;
            }
            free(raw[i]);
            continue;
        }
        filtered[fargc++] = raw[i];
    }
    free(raw);

    if (flag_err || fargc <= 0) {
        for (int i = 0; i < fargc; i++) free(filtered[i]);
        free(filtered);
        g_tubr_post_mss = 0;
        g_tubr_post_wclamp = 0;
        return -1;
    }

    /* Reset getopt_long state before re-parsing args on restart/strategy switch. */
    opterr = 0;
#ifdef __ANDROID__
    optind = 1;
    optreset = 1;
#else
    optind = 0;
#endif

    /* Keep argv alive for the lifetime of the proxy loop because ciadpi stores optarg pointers. */
    g_argv = filtered;
    g_argc = fargc;

    int rc = parse_args(fargc, filtered);
    if (rc != 0) {
        LOGE("parse_args failed with code %d (argc=%d)", rc, fargc);
        for (int i = 0; i < fargc; i++) {
            LOGE("  argv[%d]=%s", i, filtered[i]);
        }
        clear_params(NULL, NULL);
        free_saved_argv();
        g_tubr_post_mss = 0;
        g_tubr_post_wclamp = 0;
        return -1;
    }

    if (init() < 0) {
        LOGE("ciadpi init() failed: errno=%d", errno);
        clear_params(NULL, NULL);
        free_saved_argv();
        g_tubr_post_mss = 0;
        g_tubr_post_wclamp = 0;
        return -1;
    }

    /* Force loopback ephemeral port bind (127.0.0.1:0). */
    memset(&params.laddr, 0, sizeof(params.laddr));
    params.laddr.in.sin_family = AF_INET;
    params.laddr.in.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    params.laddr.in.sin_port = 0;

    int fd = listen_socket(&params.laddr);
    if (fd < 0) {
        LOGE("listen_socket failed: errno=%d", errno);
        clear_params(NULL, NULL);
        free_saved_argv();
        g_tubr_post_mss = 0;
        g_tubr_post_wclamp = 0;
        return -1;
    }

    struct sockaddr_in bound;
    socklen_t bound_len = sizeof(bound);
    memset(&bound, 0, sizeof(bound));
    if (getsockname(fd, (struct sockaddr *)&bound, &bound_len) != 0) {
        LOGE("getsockname failed: errno=%d", errno);
        close(fd);
        clear_params(NULL, NULL);
        free_saved_argv();
        g_tubr_post_mss = 0;
        g_tubr_post_wclamp = 0;
        return -1;
    }

    int port = (int)ntohs(bound.sin_port);
    if (port <= 0) {
        close(fd);
        clear_params(NULL, NULL);
        free_saved_argv();
        g_tubr_post_mss = 0;
        g_tubr_post_wclamp = 0;
        return -1;
    }

    atomic_store(&g_srv_fd, fd);
    LOGI("nativeCreateSocket bound on 127.0.0.1:%d (fd=%d, post_mss=%d, post_wclamp=%d)",
         port, fd, g_tubr_post_mss, g_tubr_post_wclamp);
    return (jint)port;
}

JNIEXPORT jint JNICALL
Java_com_liskovsoft_sharedutils_okhttp_NativeCiadpi_nativeStartLoop(
        JNIEnv *env, jclass cls) {
    (void)env;
    (void)cls;

    int fd = atomic_load(&g_srv_fd);
    if (fd < 0) {
        return -1;
    }

    /* Ignore SIGPIPE only; never touch SIGINT/SIGTERM inside the JVM process. */
    signal(SIGPIPE, SIG_IGN);

    int rc = start_event_loop(fd);
    atomic_store(&g_srv_fd, -1);
    clear_params(NULL, NULL);
    free_saved_argv();
    g_tubr_post_mss = 0;
    g_tubr_post_wclamp = 0;
    return (jint)rc;
}

JNIEXPORT void JNICALL
Java_com_liskovsoft_sharedutils_okhttp_NativeCiadpi_nativeStop(
        JNIEnv *env, jclass cls) {
    (void)env;
    (void)cls;

    int fd = atomic_load(&g_srv_fd);
    if (fd >= 0) {
        shutdown(fd, SHUT_RDWR);
    }
}

static uint16_t icmp_checksum(const void *data, size_t len) {
    const uint8_t *b = (const uint8_t *)data;
    uint32_t sum = 0;
    for (size_t i = 0; i + 1 < len; i += 2) {
        sum += ((uint32_t)b[i] << 8) | (uint32_t)b[i + 1];
    }
    if (len & 1) {
        sum += (uint32_t)b[len - 1] << 8;
    }
    while (sum >> 16) {
        sum = (sum & 0xffffu) + (sum >> 16);
    }
    return (uint16_t)(~sum & 0xffffu);
}

JNIEXPORT jint JNICALL
Java_com_liskovsoft_sharedutils_okhttp_NativeCiadpi_nativeProbeInboundTtl(
        JNIEnv *env, jclass cls, jstring jip) {
    (void)cls;
    if (jip == NULL) {
        return -1;
    }
    const char *ip = (*env)->GetStringUTFChars(env, jip, NULL);
    if (!ip) {
        return -1;
    }

    struct sockaddr_in dst;
    memset(&dst, 0, sizeof(dst));
    dst.sin_family = AF_INET;
    int ok = inet_pton(AF_INET, ip, &dst.sin_addr);
    (*env)->ReleaseStringUTFChars(env, jip, ip);
    if (ok != 1) {
        return -1;
    }

    int fd = socket(AF_INET, SOCK_DGRAM, IPPROTO_ICMP);
    if (fd < 0) {
        return -1;
    }

    int one = 1;
    setsockopt(fd, IPPROTO_IP, IP_RECVTTL, &one, sizeof(one));

    struct timeval tv;
    tv.tv_sec = 1;
    tv.tv_usec = 500000;
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    uint8_t pkt[8];
    memset(pkt, 0, sizeof(pkt));
    pkt[0] = 8; /* ICMP Echo Request */
    pkt[1] = 0;
    uint16_t id = (uint16_t)(getpid() & 0xffff);
    pkt[4] = (uint8_t)(id >> 8);
    pkt[5] = (uint8_t)(id & 0xff);
    pkt[6] = 0;
    pkt[7] = 1; /* seq = 1 */
    uint16_t csum = icmp_checksum(pkt, sizeof(pkt));
    pkt[2] = (uint8_t)(csum >> 8);
    pkt[3] = (uint8_t)(csum & 0xff);

    ssize_t sent = sendto(fd, pkt, sizeof(pkt), 0, (struct sockaddr *)&dst, sizeof(dst));
    if (sent != (ssize_t)sizeof(pkt)) {
        close(fd);
        return -1;
    }

    uint8_t rbuf[128];
    uint8_t cbuf[256];
    struct sockaddr_in from;
    struct iovec iov;
    iov.iov_base = rbuf;
    iov.iov_len = sizeof(rbuf);

    struct msghdr msg;
    memset(&msg, 0, sizeof(msg));
    msg.msg_name = &from;
    msg.msg_namelen = sizeof(from);
    msg.msg_iov = &iov;
    msg.msg_iovlen = 1;
    msg.msg_control = cbuf;
    msg.msg_controllen = sizeof(cbuf);

    ssize_t n = recvmsg(fd, &msg, 0);
    close(fd);
    if (n <= 0) {
        return -1;
    }

    int ttl = -1;
    for (struct cmsghdr *cm = CMSG_FIRSTHDR(&msg); cm != NULL; cm = CMSG_NXTHDR(&msg, cm)) {
        if (cm->cmsg_level == IPPROTO_IP &&
                (cm->cmsg_type == IP_TTL || cm->cmsg_type == IP_RECVTTL)) {
            if (cm->cmsg_len >= CMSG_LEN(sizeof(int))) {
                int v = 0;
                memcpy(&v, CMSG_DATA(cm), sizeof(int));
                ttl = v;
                break;
            } else if (cm->cmsg_len >= CMSG_LEN(sizeof(uint8_t))) {
                uint8_t v = 0;
                memcpy(&v, CMSG_DATA(cm), sizeof(uint8_t));
                ttl = (int)v;
                break;
            }
        }
    }

    if (ttl < 1 || ttl > 255) {
        return -1;
    }
    return (jint)ttl;
}
