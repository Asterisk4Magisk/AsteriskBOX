// Copyright 2027, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0
// Exercise the Android decoder with synthetic parcel replies and the NDK types.
#include <assert.h>
#include "service/system_dns.c"

struct AParcel {
    int32_t words[5];
    int32_t count;
};

static AParcel request, network, caps, link;
static int32_t offset;
static int active_reads;
static bool changed, lost;

AParcel *asteriskd_binder_prepare(AIBinder *service) {
    (void)service;
    return &request;
}

AParcel *asteriskd_binder_transact(AIBinder *service, int code, AParcel *in) {
    (void)service;
    assert(in == &request);
    offset = 0;
    if (code == CAPS) return &caps;
    if (code == PROPERTIES) return &link;
    assert(code == ACTIVE);
    ++active_reads;
    if (lost && active_reads == 2) network = (AParcel){{0}, 1};
    if (changed && active_reads == 2) ++network.words[1];
    return network.count ? &network : NULL;
}

void asteriskd_binder_discard(AParcel *p) { (void)p; }
static int32_t size(const AParcel *p) { return p->count; }
static int32_t position(const AParcel *p) { (void)p; return offset; }
static binder_status_t integer(AParcel *p, int32_t n) { (void)p; (void)n; return 0; }
static binder_status_t string(AParcel *p, const char *text, int32_t n) {
    (void)p;
    (void)text;
    (void)n;
    return 0;
}
static binder_status_t read_int(const AParcel *p, int32_t *out) {
    if (offset >= p->count) return -1;
    *out = p->words[offset++];
    return 0;
}
static binder_status_t read_long(const AParcel *p, int64_t *out) {
    assert(p == &caps);
    *out = p->words[1];
    return 0;
}
static binder_status_t read_string(const AParcel *p, void *ctx, AParcel_stringAllocator alloc) {
    char *name;
    assert(p == &link && alloc(ctx, 5, &name));
    memcpy(name, "test", 5);
    return 0;
}
static binder_status_t read_bytes(const AParcel *p, void *ctx, AParcel_byteArrayAllocator alloc) {
    int8_t *data;
    assert(p == &link);
    if (link.count == 5) {
        assert(alloc(ctx, 16, &data));
        assert(inet_pton(AF_INET6, "fe80::1", data) == 1);
    } else {
        assert(alloc(ctx, 4, &data));
        memcpy(data, (unsigned char[]){192, 0, 2, 1}, 4);
    }
    return 0;
}

int main(void) {
    struct asteriskd_system_dns m = {0};
    current = &m;
    for (int i = 0; i < METHOD_COUNT; ++i) m.methods[i] = i;
    parcel.integer = integer;
    parcel.string = string;
    parcel.read_int = read_int;
    parcel.read_long = read_long;
    parcel.read_string = read_string;
    parcel.read_bytes = read_bytes;
    parcel.size = size;
    parcel.position = position;

    char frame[256];
    const char a[] = "{\"version\":1,\"servers\":[\"192.0.2.1:53\"]}\n";
    const char empty[] = "{\"version\":1,\"servers\":[]}\n";
    const AParcel online = {{1, 42, 0}, 3};
    network = online;
    caps = (AParcel){{1, (1 << 12) | (1 << 15)}, 2};
    link = (AParcel){{1, 0, 1}, 3};
#define TAKE() asteriskd_system_dns_take(&m, frame, sizeof(frame))
    assert(TAKE() == 0 && active_reads == 0); // Must see a callback first.
    m.dirty = true;
    assert(TAKE() == (int)strlen(a) && !strcmp(frame, a) && active_reads == 2);
    m.dirty = true;
    network.count = 0;
    assert(TAKE() == ASTERISKD_SYSTEM_DNS_RETRY && m.dirty && !strcmp(m.previous, a));
    network = (AParcel){{0, 1}, 2}; // Malformed, not a confirmed offline state.
    assert(TAKE() == ASTERISKD_SYSTEM_DNS_RETRY && m.dirty && !strcmp(m.previous, a));
    network.count = 1;
    assert(TAKE() == (int)strlen(empty) && !strcmp(frame, empty));
    m.dirty = true;
    assert(TAKE() == 0 && !m.dirty);
    m.dirty = true;
    network = online;
    active_reads = 0;
    changed = true;
    assert(TAKE() == ASTERISKD_SYSTEM_DNS_RETRY && !strcmp(m.previous, empty));
    assert(TAKE() == (int)strlen(a) && !strcmp(frame, a)); // A -> empty -> A.
    changed = false;
    lost = true;
    active_reads = 0;
    m.dirty = true;
    assert(TAKE() == (int)strlen(empty) && !strcmp(frame, empty)); // Loss at ID recheck.
    network = online;
    link = (AParcel){{1, 0, 1, 1, 4}, 5};
    m.dirty = true;
    const char v6[] = "{\"version\":1,\"servers\":[\"[fe80::1%4]:53\"]}\n";
    assert(TAKE() == (int)strlen(v6) && !strcmp(frame, v6));
    m.dirty = true;
    caps.words[1] = 1 << 12; // VPN: do not guess a physical network.
    assert(TAKE() == -1);
    puts("system DNS snapshot tests passed");
    return 0;
}
