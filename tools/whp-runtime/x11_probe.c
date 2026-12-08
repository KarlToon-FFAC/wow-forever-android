/* Diagnostic executable only: verify the actual pinned guest Xlib against the local XServer.
 * No network access, authentication, rendering or persistent state. */
#include <sys/socket.h>
#include <sys/un.h>
#include <sys/time.h>
#include <unistd.h>
#include <errno.h>
#include <stdio.h>
#include <string.h>
#include <dlfcn.h>
#include <stddef.h>

static int raw_setup(const char *path) {
    struct sockaddr_un address = {0};
    address.sun_family = AF_UNIX;
    size_t len = strlen(path);
    if (len >= sizeof(address.sun_path)) {
        puts("X11_PROBE raw_path_too_long");
        return 0;
    }
    memcpy(address.sun_path, path, len + 1);
    int fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0) { printf("X11_PROBE raw_socket_errno=%d\n", errno); return 0; }
    struct timeval timeout = {2, 0};
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, sizeof(timeout));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &timeout, sizeof(timeout));
    if (connect(fd, (struct sockaddr *)&address,
                (socklen_t)(offsetof(struct sockaddr_un, sun_path) + len + 1)) != 0) {
        printf("X11_PROBE raw_connect_errno=%d\n", errno);
        close(fd);
        return 0;
    }
    /* Little endian X11 connection setup, protocol 11.0, no auth. */
    const unsigned char setup[12] = {'l', 0, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0};
    if (send(fd, setup, sizeof(setup), MSG_NOSIGNAL) != (ssize_t)sizeof(setup)) {
        printf("X11_PROBE raw_write_errno=%d\n", errno);
        close(fd);
        return 0;
    }
    unsigned char header[8];
    size_t got = 0;
    while (got < sizeof(header)) {
        ssize_t n = read(fd, header + got, sizeof(header) - got);
        if (n <= 0) { printf("X11_PROBE raw_read_errno=%d bytes=%zu\n", errno, got); break; }
        got += (size_t)n;
    }
    close(fd);
    if (got != sizeof(header)) return 0;
    printf("X11_PROBE raw_setup_status=%u\n", (unsigned)header[0]);
    return header[0] == 1;
}

int main(int argc, char **argv) {
    setvbuf(stdout, NULL, _IONBF, 0);
    if (argc != 2) return 64;
    if (!raw_setup(argv[1])) return 10;
    const char *names[] = {"libX11.so.6", "libX11.so", NULL};
    void *library = NULL;
    for (int i = 0; names[i]; ++i) {
        library = dlopen(names[i], RTLD_NOW | RTLD_LOCAL);
        if (library) { printf("X11_PROBE library=%s\n", names[i]); break; }
        fprintf(stderr, "X11 loader failed to load %s: %s\n", names[i], dlerror());
    }
    if (!library) { puts("X11_PROBE library_load_failed"); return 11; }
    void *(*open_display)(const char *) = (void *(*)(const char *))dlsym(library, "XOpenDisplay");
    int (*close_display)(void *) = (int (*)(void *))dlsym(library, "XCloseDisplay");
    if (!open_display || !close_display) { puts("X11_PROBE missing_xlib_symbol"); dlclose(library); return 12; }
    void *display = open_display(NULL);
    if (!display) { puts("X11_PROBE XOpenDisplay_failed"); dlclose(library); return 13; }
    puts("X11_PROBE XOpenDisplay_ok");
    close_display(display);
    dlclose(library);
    return 0;
}
