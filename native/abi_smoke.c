#include "bloodymod.h"
#include "bloodymod_surface.h"

#include <assert.h>

_Static_assert(offsetof(bloodymod_Frame, size) == 0, "size offset");
_Static_assert(offsetof(bloodymod_Frame, version) == 4, "version offset");
_Static_assert(offsetof(bloodymod_Frame, sequence) == 8, "sequence offset");
_Static_assert(offsetof(bloodymod_Frame, width) == 16, "width offset");
_Static_assert(offsetof(bloodymod_Frame, height) == 20, "height offset");

static void check(int32_t value, int32_t expected) {
    const int32_t trap = blood_last_trap_code();
    assert(trap == 0);
    assert(value == expected);
}

static void check_surface(int32_t value, int32_t expected) {
    const int32_t trap = bloody_surface_last_trap_code();
    assert(trap == 0);
    assert(value == expected);
}

int main(void) {
    assert(blood_thread_enter() == 0);
    check((int32_t)bloodymod_abi_version(), 1);
    uint64_t handle = 0;
    check(bloodymod_create(2, &handle), 1);
    assert(handle == 0);
    check(bloodymod_create(1, &handle), 0);
    assert(handle != 0);

    bloodymod_Frame frame = {sizeof(frame), 1, 1, 1280, 720};
    check(bloodymod_submit(handle, &frame), 0);
    check(bloodymod_submit(handle, &frame), 1);
    const uint32_t sentinel = bloodymod_probe_trap(0);
    const int32_t trap = blood_last_trap_code();
    assert(sentinel == 0 && trap != 0);
    check((int32_t)bloodymod_probe_trap(2), 0);
    check(bloodymod_destroy(handle), 0);
    check(bloodymod_submit(handle, &frame), 2);
    blood_thread_leave();

    assert(bloody_surface_thread_enter() == 0);
    uint64_t surface = UINT64_MAX;
    check_surface(bloodymod_surface_create(0, 0, NULL, 0, &surface), 3);
    assert(surface == 0);
    check_surface(bloodymod_surface_resize(0, 0, 480), 1);
    check_surface(bloodymod_surface_present(0), 3);
    check_surface(bloodymod_surface_destroy(0), 3);
    bloody_surface_thread_leave();
    return 0;
}
