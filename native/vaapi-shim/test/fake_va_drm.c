/* A stand-in for libva-drm.so.2, for test_shim.c. */
#include <va/va.h>

VADisplay vaGetDisplayDRM(int fd) {
    return fd == 7 ? (VADisplay)0x1234 : NULL;
}
