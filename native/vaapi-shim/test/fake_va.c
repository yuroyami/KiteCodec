/* A stand-in for libva.so.2 with two entry points, for test_shim.c. */
#include <va/va.h>

int fake_va_initialize_calls = 0;

VAStatus vaInitialize(VADisplay dpy, int *major_version, int *minor_version) {
    (void)dpy;
    fake_va_initialize_calls++;
    *major_version = 1;
    *minor_version = 24;
    return VA_STATUS_SUCCESS;
}

const char *vaQueryVendorString(VADisplay dpy) {
    (void)dpy;
    return "fake libva";
}
