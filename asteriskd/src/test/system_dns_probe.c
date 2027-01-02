// Copyright 2026, Asterisk4Magisk contributors
// SPDX-License-Identifier: GPL-3.0
// Standalone Android smoke test. No control socket, proxy, routing changes or DNS queries.
#include "service/binder.h"
#include "service/system_dns.h"
#include <errno.h>
#include <poll.h>
#include <stdio.h>
#include <string.h>
#include <time.h>

static long long now_ms(void) {
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    return (long long)now.tv_sec * 1000 + now.tv_nsec / 1000000;
}

int main(void) {
    for (int i = 0; i < 3; ++i) {
        long long start = now_ms();
        struct asteriskd_system_dns *monitor = asteriskd_system_dns_open();
        if (!monitor) {
            puts("observer unavailable");
            return 2;
        }
        struct pollfd p = {asteriskd_binder_fd(), POLLIN, 0};
        char frame[8192];
        int result = 0;
        const long long deadline = start + ASTERISKD_SYSTEM_DNS_FIRST_MS;
        while (now_ms() < deadline) {
            result = asteriskd_system_dns_take(monitor, frame, sizeof(frame));
            if (result != 0 && result != ASTERISKD_SYSTEM_DNS_RETRY) break;
            int left = (int)(deadline - now_ms());
            if (left <= 0) break;
            if (result == ASTERISKD_SYSTEM_DNS_RETRY && left > 100) left = 100;
            int ready = poll(&p, 1, left);
            if (!ready || (ready < 0 && errno == EINTR)) continue;
            if (ready < 0 || !(p.revents & POLLIN) || asteriskd_binder_dispatch()) break;
        }
        asteriskd_system_dns_close(monitor);
        if (result <= 0) {
            puts(result == -1 ? "snapshot rejected" : "no snapshot before deadline");
            return 3;
        }
        int servers = 0;
        for (char *next = frame; (next = strstr(next, ":53\"")); next += 4) ++servers;
        printf("cycle %d: %d endpoints in %lld ms\n", i + 1, servers, now_ms() - start);
        if (frame[result - 1] != '\n' ||
            (!servers && strcmp(frame, "{\"version\":1,\"servers\":[]}\n"))) return 4;
    }
    return 0;
}
