// Copyright 2027, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0
// Linux host regression test: use the supervisor's real reactor and Unix stream,
// replacing the monotonic clock and the Android observer. No proxy or DNS queries.
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include "supervisor/supervisor.h"
#include <assert.h>

static int64_t now_ms;

static int test_clock(clockid_t id, struct timespec *ts) {
    assert(id == CLOCK_MONOTONIC);
    ts->tv_sec = now_ms / 1000;
    ts->tv_nsec = (now_ms % 1000) * 1000000;
    return 0;
}

static int fail_fcntl, opened_pair[2];
static bool fail_env, interrupt_read;
static int send_budget = -1;

static int test_socketpair(int domain, int type, int protocol, int pair[2]) {
    int result = socketpair(domain, type, protocol, pair);
    if (!result) memcpy(opened_pair, pair, sizeof(opened_pair));
    return result;
}

static int test_fcntl(int fd, int cmd, ...) {
    if (cmd == fail_fcntl) {
        errno = EIO;
        return -1;
    }
    if (cmd == F_GETFL) return fcntl(fd, cmd);
    assert(cmd == F_SETFL);
    va_list args;
    va_start(args, cmd);
    int flags = va_arg(args, int);
    va_end(args);
    return fcntl(fd, cmd, flags);
}

static ssize_t test_send(int fd, const void *data, size_t size, int flags) {
    if (send_budget == 0) {
        errno = EAGAIN;
        return -1;
    }
    if (send_budget > 0 && size > (size_t)send_budget) size = (size_t)send_budget;
    ssize_t sent = send(fd, data, size, flags);
    if (sent > 0 && send_budget > 0) send_budget -= (int)sent;
    return sent;
}

static ssize_t test_read(int fd, void *data, size_t size) {
    if (interrupt_read) {
        interrupt_read = false;
        errno = EINTR;
        return -1;
    }
    return read(fd, data, size);
}

#define clock_gettime test_clock
#define socketpair test_socketpair
#define fcntl test_fcntl
#define send test_send
#define read test_read
#define asteriskd_process_environment_add(...) \
    (fail_env ? -1 : asteriskd_process_environment_add(__VA_ARGS__))
#include "supervisor/supervisor.c"
#undef asteriskd_process_environment_add
#undef read
#undef send
#undef fcntl
#undef socketpair
#undef clock_gettime

struct asteriskd_system_dns {
    int result;
    unsigned calls;
};

static struct asteriskd_system_supervisor s;
static struct asteriskd_system_dns monitor;
static unsigned opens, closes;
static int peer;

struct asteriskd_system_dns *asteriskd_system_dns_open(void) {
    assert(opens == closes);
    ++opens;
    return &monitor;
}

void asteriskd_system_dns_close(struct asteriskd_system_dns *m) {
    assert(s.system_dns_fd == -1);
    assert(m == &monitor && opens == closes + 1);
    ++closes;
}

const char *asteriskd_system_dns_error(void) {
    return "test observer";
}

int asteriskd_system_dns_take(struct asteriskd_system_dns *m, char *frame, size_t capacity) {
    assert(m == &monitor);
    ++m->calls;
    int result = m->result;
    if (result <= 0) return result;
    m->result = 0;
    return snprintf(frame, capacity, "%c\n", result);
}

static void connect_peer(void) {
    int pair[2];
    assert(socketpair(AF_UNIX, SOCK_STREAM | SOCK_NONBLOCK, 0, pair) == 0);
    s.system_dns_fd = pair[0];
    peer = pair[1];
    monitor = (struct asteriskd_system_dns){0};
}

static void subscribe(int result) {
    connect_peer();
    monitor.result = result;
    assert(write(peer, "SUBSCRIBE 1\n", 12) == 12);
    system_dns_readable(&s);
    assert(s.system_dns == &monitor);
}

static void expect_frame(char expected) {
    char frame[2];
    assert(read(peer, frame, sizeof(frame)) == 2);
    assert(frame[0] == expected && frame[1] == '\n');
}

static int64_t timeout_ms(short events) {
    struct asteriskd_poll_builder builder = {0};
    struct asteriskd_deadline deadline = {0};
    assert(system_runtime_prepare(&s, &builder, &deadline) == 0);
    assert(builder.count == (events ? 1U : 0U));
    if (events) {
        assert(builder.sources[0].fd == s.system_dns_fd);
        assert(builder.sources[0].events == events);
    }
    return deadline.armed ? deadline.monotonic_milliseconds - now_ms : -1;
}

static void advance(int64_t delay) {
    struct asteriskd_runtime_delta delta = {0};
    now_ms += delay;
    assert(system_runtime_expire(&s, now_ms, &delta) == 0);
    assert(delta.flags == 0);
}

static void disconnect_peer(void) {
    system_dns_close_channel(&s);
    assert(opens == closes && s.system_dns_fd == -1);
    assert(timeout_ms(0) == -1);
    close(peer);
}

static void test_retry(void) {
    subscribe('A');
    expect_frame('A');
    assert(timeout_ms(POLLIN) == -1);
    monitor.result = -2;
    system_dns_pump(&s);
    assert(timeout_ms(POLLIN) == 100);
    unsigned calls = monitor.calls;
    advance(99);
    assert(monitor.calls == calls);
    monitor.result = 'B'; // No further Binder notification.
    advance(1);
    expect_frame('B');
    assert(timeout_ms(POLLIN) == -1);

    monitor.result = -2;
    system_dns_pump(&s);
    monitor.result = 0; // Same snapshot recovered on an early callback.
    system_dns_pump(&s);
    assert(timeout_ms(POLLIN) == -1);
    monitor.result = -2;
    system_dns_pump(&s);
    assert(timeout_ms(POLLIN) == 100);
    disconnect_peer();
    subscribe('A');
    expect_frame('A');
    calls = monitor.calls;
    advance(5000);
    assert(monitor.calls == calls && timeout_ms(POLLIN) == -1);
    disconnect_peer();
}

static void test_timeout(void) {
    subscribe('A');
    expect_frame('A');
    monitor.result = -2;
    system_dns_pump(&s);
    const int delays[] = {100, 250, 500, 1000, 1000, 1000, 1000, 150};
    for (size_t i = 0; i < sizeof(delays) / sizeof(delays[0]); ++i) {
        assert(timeout_ms(POLLIN) == delays[i]);
        advance(delays[i]);
    }
    char byte;
    assert(read(peer, &byte, 1) == 0 && opens == closes);
    advance(5000);
    disconnect_peer();

    subscribe('A');
    expect_frame('A');
    monitor.result = -2;
    system_dns_pump(&s);
    for (int i = 0; i < 99; ++i) {
        now_ms += 50;
        system_dns_pump(&s); // More callbacks cannot extend the failure window.
    }
    assert(timeout_ms(POLLIN) == 50);
    advance(50);
    assert(opens == closes);
    disconnect_peer();

    subscribe(0); // No valid callback yet.
    assert(timeout_ms(POLLIN) == 1500);
    now_ms += 1300;
    monitor.result = -2;
    system_dns_pump(&s);
    assert(timeout_ms(POLLIN) == 100);
    advance(100);
    assert(timeout_ms(POLLIN) == 100);
    advance(100);
    assert(opens == closes);
    disconnect_peer();
}

static void test_backpressure(void) {
    subscribe(-2);
    send_budget = 1;
    monitor.result = 'A';
    advance(100);
    assert(timeout_ms(POLLIN | POLLOUT) == 1400);
    advance(1400);
    assert(opens == closes);
    disconnect_peer();
    send_budget = -1;

    for (int sent = 0; sent <= 1; ++sent) {
        subscribe('A');
        expect_frame('A');
        send_budget = sent;
        monitor.result = 'B';
        system_dns_pump(&s);
        assert(s.system_dns_output_sent == (size_t)sent);
        assert(timeout_ms(POLLIN | POLLOUT) == -1);
        unsigned calls = monitor.calls;
        monitor.result = 'C';
        system_dns_pump(&s);
        assert(monitor.calls == calls);
        send_budget = -1;
        system_dns_pump(&s); // POLLOUT only; no more network notifications.
        expect_frame('B');
        expect_frame('C');
        assert(timeout_ms(POLLIN) == -1);
        disconnect_peer();
    }
}

static void test_input(void) {
    connect_peer();
    assert(write(peer, "SUBS", 4) == 4);
    interrupt_read = true;
    system_dns_readable(&s);
    assert(!s.system_dns && s.system_dns_input_length == 4);
    assert(write(peer, "CRIBE 1\n", 8) == 8);
    monitor.result = 'A';
    system_dns_readable(&s);
    expect_frame('A');
    system_dns_readable(&s); // A spurious readable indication (EAGAIN).
    assert(s.system_dns == &monitor);
    assert(write(peer, "x", 1) == 1);
    interrupt_read = true;
    system_dns_readable(&s);
    assert(s.system_dns_fd == -1 && !interrupt_read);
    disconnect_peer();

    subscribe(0);
    assert(shutdown(peer, SHUT_WR) == 0);
    system_dns_readable(&s);
    assert(s.system_dns_fd == -1);
    disconnect_peer();

    connect_peer();
    unsigned before = opens;
    assert(write(peer, "SUBSCRIBE 1\nx", 13) == 13);
    system_dns_readable(&s);
    assert(s.system_dns_fd == -1 && opens == before);
    disconnect_peer();
}

static void test_prepare(void) {
    struct asteriskd_process_spec *spec = &s.core_spec;
    assert(asteriskd_process_environment_rebuild(NULL, spec) == 0);
    s.loaded_config.config.core_type = ASTERISKD_CORE_SING_BOX;
    strcpy(spec->executable_path, "/custom/sing-box");
    assert(system_dns_prepare_core(&s) == -1);
    ssize_t length = readlink(
        "/proc/self/exe", spec->executable_path, sizeof(spec->executable_path));
    assert(length > 0 && (size_t)length < sizeof(spec->executable_path));
    spec->executable_path[length] = '\0';
    s.loaded_config.config.core_type = ASTERISKD_CORE_MIHOMO;
    assert(system_dns_prepare_core(&s) == -1);
    s.loaded_config.config.core_type = ASTERISKD_CORE_SING_BOX;
    int hint[2];
    assert(socketpair(AF_UNIX, SOCK_STREAM, 0, hint) == 0);
    assert(asteriskd_process_inherit_fd(spec, hint[1], 3) == 0);
    assert(asteriskd_process_environment_add(spec, "ASTERISK_POWER_FD", "3") == 0);
    const int failures[] = {F_GETFL, F_SETFL, -1};
    for (size_t i = 0; i < sizeof(failures) / sizeof(failures[0]); ++i) {
        fail_fcntl = failures[i];
        fail_env = fail_fcntl == -1;
        opened_pair[0] = opened_pair[1] = -1;
        assert(system_dns_prepare_core(&s) == -1 && s.system_dns_fd == -1);
        for (int j = 0; j < 2; ++j) {
            assert(opened_pair[j] >= 0 && fcntl(opened_pair[j], F_GETFD) < 0 && errno == EBADF);
        }
        assert(spec->inherited_fd_count == 1 && spec->inherited_fd_targets[0] == 3);
        assert(spec->inherited_fds[0] == hint[1] && fcntl(hint[1], F_GETFD) >= 0);
        assert(spec->environment_count == 1 && !spec->environment[1]);
        assert(!strcmp(spec->environment[0], "ASTERISK_POWER_FD=3"));
    }
    fail_env = false;
    int child = system_dns_prepare_core(&s);
    assert(child >= 0 && (fcntl(s.system_dns_fd, F_GETFL) & O_NONBLOCK));
    assert(spec->inherited_fd_count == 2 && spec->inherited_fd_targets[1] == 4);
    assert(spec->inherited_fds[1] == child && !(fcntl(child, F_GETFL) & O_NONBLOCK));
    assert(spec->environment_count == 2);
    assert(!strcmp(spec->environment[1], "ASTERISK_SYSTEM_DNS_FD=4"));
    close(child);
    system_dns_close_channel(&s);
    close(hint[0]);
    close(hint[1]);
    asteriskd_process_spec_destroy(spec);
}

static void test_reset(void) {
    asteriskd_dns_init(&s.dns);
    subscribe(-2);
    system_runtime_reset_cycle(&s);
    assert(opens == closes && s.system_dns_fd == -1 && timeout_ms(0) == -1);
    close(peer);
    subscribe('A');
    expect_frame('A');
    system_runtime_reset_cycle(&s);
    assert(opens == closes && s.system_dns_fd == -1 && timeout_ms(0) == -1);
    close(peer);
}

int main(void) {
    s.signal_fd = s.system_dns_fd = -1;
    test_retry();
    test_timeout();
    test_prepare();
    test_reset();
    test_backpressure();
    test_input();
    puts("system DNS supervisor tests passed");
    return 0;
}
