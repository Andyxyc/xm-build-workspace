#!/usr/bin/env bash
# Build the pinned SukiSU KernelPatch payload and host inspection/patching tool.
# No kernel/boot image is patched, no device is accessed, no remote write occurs.
# Ubuntu x86_64 prerequisites: build-essential git curl xz-utils python3 zlib1g-dev.
# Usage: bash build_kpm_abi2.sh [NEW_OUTPUT_DIRECTORY]
# Optional caches: KPM_TOOLCHAIN_ARCHIVE=/path/to/official.tar.xz
#                  KPM_SOURCE_DIR=/path/to/git/repository (fixed commit required)
set -euo pipefail
export LC_ALL=C TZ=UTC

readonly KP_COMMIT=1c5b608916357ac86a94cc736e235db1fac4a29d
readonly KP_REPO=https://github.com/SukiSU-Nova/SukiSU_KernelPatch_patch.git
readonly SUKISU_BUILTIN_COMMIT=f9aa2fec23c3f4a06a935f69dc04cb85b261e7f3
readonly TOOLCHAIN_NAME=arm-gnu-toolchain-12.2.rel1-x86_64-aarch64-none-elf
readonly TOOLCHAIN_SHA256=62d66e0ad7bd7f2a183d236ee301a5c73c737c886c7944aa4f39415aab528daf
readonly TOOLCHAIN_URL="https://armkeil.blob.core.windows.net/developer/Files/downloads/gnu/12.2.rel1/binrel/${TOOLCHAIN_NAME}.tar.xz"
readonly BRIDGE_SHA256=4f88f813aa4058eddb139546d8f6f60bd90324726b4cc31bbd8d3269587d91ca
readonly KP_HEADER_SHA256=71f8ffccbe53504429b2774879a5489d9c3e81db3fd09382d68838f5dc807141

fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
[[ $# -le 1 ]] || fail 'Expected at most one output directory.'
for dependency in bash git curl tar xz sha256sum python3 gcc make nm readelf mktemp nproc install env; do
    command -v "$dependency" >/dev/null 2>&1 || fail "Missing dependency: $dependency"
done
[[ $(uname -s) == Linux && $(uname -m) == x86_64 ]] || fail 'Linux x86_64 host required.'
[[ -r /usr/include/zlib.h ]] || fail 'Missing zlib headers; install zlib1g-dev.'
[[ -r /usr/lib/x86_64-linux-gnu/libz.a ]] || fail 'Missing static libz.a; install zlib1g-dev.'
[[ -z ${KPM_JOBS:-} || ${KPM_JOBS} =~ ^[1-9][0-9]*$ ]] || fail 'KPM_JOBS must be a positive integer.'
jobs=${KPM_JOBS:-$(nproc)}
out=$(python3 -c 'import os,sys; print(os.path.abspath(sys.argv[1]))' "${1:-kpm-abi2-output}")
[[ ! -e "$out" && ! -L "$out" ]] || fail "Output already exists; use a new directory: $out"
mkdir -p -- "$(dirname -- "$out")"
mkdir -- "$out"
work=$(mktemp -d /tmp/sukisu-kpm-41184.XXXXXXXX)
cleanup() {
    status=$?
    trap - EXIT
    if ((status != 0)); then
        printf 'Build failed with exit status %s; no BUILD_OK marker was produced.\n' "$status" > "$out/BUILD_FAILED.txt"
    fi
    # work is created by mktemp above, never supplied by a caller.
    rm -rf -- "$work"
    exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
mkdir -- "$work/src" "$work/toolchain" "$out/source_headers"
src="$work/src"

download() {
    curl --fail --location --silent --show-error --retry 2 --retry-delay 2 \
        --connect-timeout 20 --max-time 900 "$1" -o "$2"
}
check_sha256() {
    local expected=$1 path=$2 observed
    observed=$(sha256sum -- "$path")
    observed=${observed%% *}
    [[ "$observed" == "$expected" ]] || fail "SHA-256 mismatch: $path"
}

printf 'Fetching KernelPatch source %s\n' "$KP_COMMIT"
if [[ -n ${KPM_SOURCE_DIR:-} ]]; then
    [[ -d "$KPM_SOURCE_DIR" ]] || fail 'KPM_SOURCE_DIR is not a directory.'
    actual_commit=$(git -C "$KPM_SOURCE_DIR" rev-parse --verify "${KP_COMMIT}^{commit}")
    [[ "$actual_commit" == "$KP_COMMIT" ]] || fail 'Cached source commit mismatch.'
    source_epoch=$(git -C "$KPM_SOURCE_DIR" show -s --format=%ct "$KP_COMMIT")
    # Archive the commit, not the working tree: uncommitted files cannot enter.
    git -C "$KPM_SOURCE_DIR" archive "$KP_COMMIT" | tar -x -C "$src"
else
    git -C "$src" init -q
    git -C "$src" -c core.hooksPath=/dev/null fetch --quiet --depth=1 --no-tags "$KP_REPO" "$KP_COMMIT"
    git -C "$src" -c core.hooksPath=/dev/null checkout --quiet --detach FETCH_HEAD
    [[ $(git -C "$src" rev-parse HEAD) == "$KP_COMMIT" ]] || fail 'Fetched source commit mismatch.'
    source_epoch=$(git -C "$src" show -s --format=%ct HEAD)
fi
[[ "$source_epoch" =~ ^[0-9]+$ ]] || fail 'Invalid source commit timestamp.'
export SOURCE_DATE_EPOCH="$source_epoch"

toolchain_archive="$work/${TOOLCHAIN_NAME}.tar.xz"
if [[ -n ${KPM_TOOLCHAIN_ARCHIVE:-} ]]; then
    [[ -f "$KPM_TOOLCHAIN_ARCHIVE" ]] || fail 'KPM_TOOLCHAIN_ARCHIVE is not a file.'
    toolchain_archive=$KPM_TOOLCHAIN_ARCHIVE
else
    printf 'Downloading official Arm GNU Toolchain 12.2.Rel1\n'
    download "$TOOLCHAIN_URL" "$toolchain_archive"
fi
check_sha256 "$TOOLCHAIN_SHA256" "$toolchain_archive"
tar -xJf "$toolchain_archive" -C "$work/toolchain"
cross="$work/toolchain/$TOOLCHAIN_NAME/bin/aarch64-none-elf-"
[[ -x ${cross}gcc && -x ${cross}readelf && -x ${cross}nm ]] || fail 'Toolchain executables missing.'
[[ $("${cross}gcc" -dumpmachine) == aarch64-none-elf ]] || fail 'Wrong cross compiler target.'
"${cross}gcc" --version > "$out/cross-compiler.txt"

download "https://raw.githubusercontent.com/SukiSU-Nova/SukiSU-Nova/$SUKISU_BUILTIN_COMMIT/kernel/extension/kpm/bridge.h" "$out/source_headers/sukisu-bridge.h"
check_sha256 "$BRIDGE_SHA256" "$out/source_headers/sukisu-bridge.h"
check_sha256 "$KP_HEADER_SHA256" "$src/kernel/patch/sukisu/supercall.h"
install -m 0644 "$src/kernel/patch/sukisu/supercall.h" "$out/source_headers/kp-supercall.h"
install -m 0644 "$src/version" "$out/source_headers/kp-version.h"
install -m 0644 "$src/kernel/include/preset.h" "$out/source_headers/kp-preset.h"
install -m 0644 "$src/LICENSE" "$out/KernelPatch-LICENSE"
python3 - "$src" "$out/source_headers/sukisu-bridge.h" <<'PY'
import pathlib, re, sys
src, bridge_path = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
def macro(text, key):
    found = re.findall(r'^\s*#\s*define\s+' + re.escape(key) + r'\s+(\S+)', text, re.M)
    if len(found) != 1:
        raise SystemExit(f'Missing/ambiguous macro: {key}')
    return int(re.sub(r'[uUlL]+$', '', found[0]), 0)
kp = (src/'kernel/patch/sukisu/supercall.h').read_text()
ksu = bridge_path.read_text()
expected = {
 'SUKISU_KPM_ABI_VERSION': 2,
 'SUKISU_KPM_SUPERCALL_MAGIC': 0x53554b504d000002,
 'SUKISU_KPM_SUPERCALL_MAGIC2': 0x4b504d4252494447,
 'SUKISU_KPM_SUPERCALL_MAGIC3': 0x53554b494e544552,
 'SUKISU_KPM_OUTPUT_MAX': 4096,
 'SUKISU_KPM_PROBE': 0,
}
for key, value in expected.items():
    if macro(kp, key) != value or macro(ksu, key) != value:
        raise SystemExit(f'ABI mismatch: {key}')
version = (src/'version').read_text()
if tuple(macro(version, k) for k in ('MAJOR','MINOR','PATCH')) != (0,14,0):
    raise SystemExit('Unexpected KernelPatch source version')
# The old CI calls a nonexistent make hdr target. These headers are committed.
if (src/'tools/preset.h').read_bytes().rstrip(b'\n') != (src/'kernel/include/preset.h').read_bytes().rstrip(b'\n'):
    raise SystemExit('The committed host/payload preset headers differ')
print('Verified source version 0.14.0 and both bridge headers: ABI 2')
PY

printf 'Building ARM64 Android KPM payload and Linux host tool\n'
env -u DEBUG -u ANDROID -u CFLAGS -u CPPFLAGS -u LDFLAGS -u MAKEFLAGS -u MFLAGS \
    make -C "$src/kernel" -j"$jobs" TARGET_COMPILE="$cross" kpimg > "$out/payload-build.log" 2>&1
env -u DEBUG -u ANDROID -u CFLAGS -u CPPFLAGS -u LDFLAGS -u MAKEFLAGS -u MFLAGS \
    make -C "$src/tools" -j"$jobs" CC=gcc > "$out/host-build.log" 2>&1
[[ -s "$src/kernel/kpimg" && -s "$src/kernel/kpimg.elf" && -x "$src/tools/kptools" ]] || fail 'Expected output missing.'
"${cross}readelf" -h "$src/kernel/kpimg.elf" > "$out/payload-elf-header.txt"
"${cross}nm" --defined-only "$src/kernel/kpimg.elf" > "$out/payload-symbols.txt"
install -m 0644 "$src/kernel/kpimg" "$out/kpimg-android"
install -m 0644 "$src/kernel/kpimg.elf" "$out/kpimg-android.elf"
install -m 0755 "$src/tools/kptools" "$out/kptools-linux"
[[ $("$out/kptools-linux" -v) == e00 ]] || fail 'Host tool version is not 0.14.0.'
[[ $("$out/kptools-linux" -v -k "$out/kpimg-android") == e00 ]] || fail 'Payload version is not 0.14.0.'
"$out/kptools-linux" -l -k "$out/kpimg-android" > "$out/payload-info.txt"

python3 - "$out" "$KP_COMMIT" "$SUKISU_BUILTIN_COMMIT" "$TOOLCHAIN_URL" "$TOOLCHAIN_SHA256" "$SOURCE_DATE_EPOCH" <<'PY'
import hashlib, json, pathlib, struct, sys
out = pathlib.Path(sys.argv[1])
payload = (out/'kpimg-android').read_bytes()
elf = (out/'kpimg-android.elf').read_bytes()
if payload[:8] != b'KP1158\0\0' or payload[8:12] != bytes((0,0,14,0)):
    raise SystemExit('Payload magic/version header check failed')
flags = struct.unpack_from('<Q', payload, 16)[0]
if flags != 2:
    raise SystemExit(f'Expected Android release flags=2, got {flags}')
if elf[:6] != b'\x7fELF\x02\x01' or struct.unpack_from('<H', elf, 18)[0] != 183:
    raise SystemExit('Payload ELF is not little-endian AArch64')
if ' sukisu_kpm_supercall_install\n' not in (out/'payload-symbols.txt').read_text():
    raise SystemExit('Compiled payload lacks SukiSU KPM bridge entry point')
info = (out/'payload-info.txt').read_text()
for line in ('version=0xe00','config=android,release','arch=arm64'):
    if line not in info.splitlines():
        raise SystemExit(f'Inspection failed: {line}')
def sha(p): return hashlib.sha256(p.read_bytes()).hexdigest()
artifacts = {n: {'size': (out/n).stat().st_size, 'sha256': sha(out/n)}
             for n in ('kpimg-android','kpimg-android.elf','kptools-linux')}
report = {
 'kernelpatch_commit': sys.argv[2], 'sukisu_builtin_commit': sys.argv[3],
 'sukisu_requested_version': 41184, 'payload_version': '0.14.0',
 'bridge_abi': 2, 'architecture': 'arm64', 'configuration': 'android,release',
 'toolchain_url': sys.argv[4], 'toolchain_sha256': sys.argv[5],
 'toolchain_checksum_source': sys.argv[4]+'.sha256asc',
 'source_date_epoch': int(sys.argv[6]), 'artifacts': artifacts,
 'scope': 'KPM payload and host tool only; no kernel or boot image modified',
 'runtime_validation': 'not performed; device boot and module loading require separate testing'
}
(out/'build-provenance.json').write_text(json.dumps(report,indent=2)+'\n')
(out/'BUILD_OK').write_text('Source, ABI headers, build, ELF and payload inspection passed.\n')
entries=[]
for p in sorted(out.rglob('*')):
    if p.is_file() and p.name != 'SHA256SUMS':
        entries.append(f'{sha(p)}  {p.relative_to(out).as_posix()}\n')
(out/'SHA256SUMS').write_text(''.join(entries))
print(json.dumps(artifacts,indent=2))
PY
printf 'KPM build verified: %s\n' "$out"
