#!/bin/sh
# Compile on Linux from any working directory. Keep host tests out of the Android source glob.
set -eu
cd "$(dirname "$0")/../main/native"
out=$(mktemp -d)
trap 'rm -f "$out/system_dns_test" "$out/snapshot_test"; rmdir "$out"' EXIT
set --
for file in */*.c; do
    case "$file" in
        supervisor/supervisor.c|service/system_dns.c) continue ;;
    esac
    set -- "$@" "$file"
done
"${CC:-cc}" -std=c17 -D_GNU_SOURCE -O2 -UNDEBUG -ffunction-sections -fdata-sections \
    -Wl,--gc-sections -I. ../../test/system_dns_test.c "$@" -o "$out/system_dns_test"
"$out/system_dns_test"

# Optional: point NDK_INCLUDE at the NDK sysroot's usr/include directory. Prefer
# Linux libc headers; only the Android Binder declarations come from the NDK.
if [ -n "${NDK_INCLUDE:-}" ]; then
    "${CC:-cc}" -std=c17 -D_GNU_SOURCE -O2 -UNDEBUG -ffunction-sections -fdata-sections \
        -Wl,--gc-sections -I. -idirafter "$NDK_INCLUDE" -D__ANDROID__ \
        '-D__INTRODUCED_IN(x)=' '-D__INTRODUCED_IN_32(x)=' '-D__INTRODUCED_IN_64(x)=' \
        ../../test/system_dns_snapshot_test.c -o "$out/snapshot_test"
    "$out/snapshot_test"
fi
