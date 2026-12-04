/* The run-time loader of kiteffmpeg_va.c (#217). Built twice by run-test.sh: once against
 * library names that do not exist, once against the fakes in this folder. */
#include <stdio.h>
#include <string.h>

#include <va/va.h>
#include <va/va_drm.h>

static int failures = 0;

#define EXPECT(cond, what) do { if (!(cond)) { fprintf(stderr, "FAIL: %s\n", what); failures++; } } while (0)

int main(int argc, char **argv) {
    int major = 0, minor = 0;
    const int present = argc > 1 && strcmp(argv[1], "present") == 0;
    VAStatus status = vaInitialize((VADisplay)0x1, &major, &minor);
    if (present) {
        EXPECT(status == VA_STATUS_SUCCESS, "vaInitialize reaches the fake library");
        EXPECT(major == 1 && minor == 24, "vaInitialize hands back the fake's version");
        EXPECT(strcmp(vaQueryVendorString((VADisplay)0x1), "fake libva") == 0, "vaQueryVendorString reaches the fake library");
        EXPECT(vaGetDisplayDRM(7) == (VADisplay)0x1234, "vaGetDisplayDRM reaches the fake libva-drm");
        EXPECT(vaSyncBuffer((VADisplay)0x1, 1, 0) == VA_STATUS_ERROR_UNIMPLEMENTED, "an entry point the library lacks is UNIMPLEMENTED");
    } else {
        EXPECT(status == VA_STATUS_ERROR_UNIMPLEMENTED, "vaInitialize without libva is UNIMPLEMENTED");
        EXPECT(vaGetDisplayDRM(7) == NULL, "vaGetDisplayDRM without libva-drm is NULL");
        EXPECT(vaCreateSurfaces((VADisplay)0x1, 0, 16, 16, NULL, 0, NULL, 0) == VA_STATUS_ERROR_UNIMPLEMENTED,
               "vaCreateSurfaces without libva is UNIMPLEMENTED");
        EXPECT(vaMaxNumProfiles((VADisplay)0x1) == 0, "vaMaxNumProfiles without libva is 0");
        EXPECT(vaErrorStr(VA_STATUS_ERROR_UNIMPLEMENTED) != NULL, "vaErrorStr without libva answers a string");
    }
    printf("%s: %d failure(s)\n", present ? "present" : "missing", failures);
    return failures == 0 ? 0 : 1;
}
