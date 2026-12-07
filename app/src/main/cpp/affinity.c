#define _GNU_SOURCE
#include <errno.h>
#include <jni.h>
#include <malloc.h>
#include <sched.h>

// Limits thread `tid` of this process to the CPUs whose bits are set in `mask` (bit n = cpu n).
// Returns 0, or the errno of sched_setaffinity.
JNIEXPORT jint JNICALL
Java_app_metro_launcher_system_UiCoreAffinity_setAffinity(JNIEnv *env, jclass clazz, jint tid, jlong mask) {
    (void) env;
    (void) clazz;
    if (tid <= 0) return EINVAL;
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int cpu = 0; cpu < 64 && cpu < CPU_SETSIZE; cpu++) {
        if ((unsigned long long) mask & (1ULL << cpu)) CPU_SET(cpu, &set);
    }
    return sched_setaffinity((pid_t) tid, sizeof(set), &set) == 0 ? 0 : errno;
}

JNIEXPORT jint JNICALL
Java_app_metro_launcher_system_UiCoreAffinity_purgeNativeHeap(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
#ifdef M_PURGE
    return mallopt(M_PURGE, 0);
#else
    return 0;
#endif
}
