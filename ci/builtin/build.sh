#!/usr/bin/env bash
# Genuine CONFIG_KSU=y ACK build with the exact xuanyuan EROFS LZ4 margin behavior.
set -Eeuo pipefail
trap 'rc=$?; printf "Built-in build failed at line %s (exit %s).\n" "$LINENO" "$rc" >&2; exit "$rc"' ERR
recipe=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)
repo=$(cd -- "$recipe/../.." && pwd -P)
if [[ $# == 1 && $1 == --check-inputs ]]; then
  exec python3 "$recipe/support.py" inputs "$repo"
fi
[[ $# == 2 ]] || { printf 'Usage: bash build.sh WORK_DIRECTORY OUTPUT_DIRECTORY\n' >&2; exit 2; }
[[ -n "$1" && -n "$2" ]] || { printf 'Work and output paths must not be empty.\n' >&2; exit 2; }
work=$(realpath -m -- "$1")
out=$(realpath -m -- "$2")
[[ -n "$work" && -n "$out" && "$work" != / && "$out" != / && "$work" != "$out" ]] || exit 2
case "$work" in *[[:space:]]*|*[\&\!\%\^\(\)]*) printf 'Kbuild source path must not contain whitespace or shell-special characters.\n' >&2; exit 2 ;; esac
case "$out/" in "$work/"*) printf 'Output must be outside the source directory.\n' >&2; exit 2 ;; esac
case "$work/" in "$out/"*) printf 'Source must be outside the output directory.\n' >&2; exit 2 ;; esac
[[ ! -e "$work" && ! -e "$out" ]] || { printf 'Use fresh source and output directories.\n' >&2; exit 1; }
jobs=${CI_JOBS:-4}
[[ "$jobs" =~ ^[1-9][0-9]*$ && "$jobs" -le 4 ]] || { printf 'CI_JOBS must be between 1 and 4.\n' >&2; exit 2; }
for command_name in git make clang python3 llvm-readelf llvm-nm llvm-objdump pahole bison flex openssl rsync; do
  command -v "$command_name" >/dev/null || { printf 'Missing %s\n' "$command_name" >&2; exit 2; }
done
python3 "$recipe/support.py" inputs "$repo"
mkdir -p -- "$work" "$out/reports"
cp -- "$recipe/source-lock.json" "$out/reports/source-lock.json"
clang --version > "$out/reports/clang-version.txt"
grep -F 'r510928' "$out/reports/clang-version.txt" >/dev/null
export GIT_TERMINAL_PROMPT=0 ARCH=arm64 LLVM=1 LLVM_IAS=1 CROSS_COMPILE=aarch64-linux-gnu-
export LOCALVERSION=-android15-8
export KCFLAGS=-D__ANDROID_COMMON_KERNEL__
export KBUILD_BUILD_USER=builder KBUILD_BUILD_HOST=github-actions
export KBUILD_BUILD_TIMESTAMP='2026-11-29 00:00:00 UTC'
# Full standalone link; never use the DDK's prepared vmlinux or Module.symvers.
unset KDIR KBUILD_MIXED_TREE KBUILD_EXTMOD KBUILD_OUTPUT KBUILD_EXTRA_SYMBOLS KBUILD_MODPOST_WARN
pin() { python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))[sys.argv[2]])' "$recipe/source-lock.json" "$1"; }
clone_at() {
  local name=$1 url=$2 commit=$3
  git init -q "$work/$name"
  git -C "$work/$name" remote add origin "$url"
  git -C "$work/$name" fetch --no-tags --depth=1 origin "$commit"
  git -C "$work/$name" checkout -q --detach FETCH_HEAD
  [[ $(git -C "$work/$name" rev-parse HEAD) == "$commit" ]]
}
clone_at common https://android.googlesource.com/kernel/common "$(pin common_commit)"
clone_at SukiSU https://github.com/SukiSU-Nova/SukiSU-Nova.git "$(pin sukisu_commit)"
for patch_name in 0001-pin-main-version.patch 0002-mount-hide-default-off.patch; do
  git -C "$work/SukiSU" apply --check "$repo/ci/lkm/patches/$patch_name"
  git -C "$work/SukiSU" apply "$repo/ci/lkm/patches/$patch_name"
done
python3 "$recipe/erofs_guard.py" apply "$repo" "$work" "$out"
python3 "$recipe/support.py" prepare "$repo" "$work" "$out"
build_dir="$work/out"
make_args=(-C "$work/common" O="$build_dir" ARCH=arm64 CC=clang LLVM=1 LLVM_IAS=1)
make "${make_args[@]}" olddefconfig
python3 "$recipe/support.py" config "$repo" "$work" "$out"
# KSU Kbuild tests installed headers during evaluation, before runner selection.
make "${make_args[@]}" headers_install INSTALL_HDR_PATH="$build_dir/usr" -j"$jobs"
[[ -s "$build_dir/usr/include/linux/unistd.h" ]]
make "${make_args[@]}" security/selinux/built-in.a -j"$jobs"
[[ -s "$build_dir/security/selinux/flask.h" && -s "$build_dir/security/selinux/av_permissions.h" ]]
make "${make_args[@]}" Image modules -j"$jobs"
for file_name in vmlinux System.map Module.symvers .config; do
  [[ -s "$build_dir/$file_name" ]]
done
[[ -s "$build_dir/arch/arm64/boot/Image" ]]
cp -- "$build_dir/arch/arm64/boot/Image" "$out/Image"
cp -- "$build_dir/System.map" "$build_dir/Module.symvers" "$out/"
cp -- "$build_dir/.config" "$out/resolved.config"
cp -- "$build_dir/include/generated/utsrelease.h" "$out/reports/utsrelease.h"
cp -- "$build_dir/fs/erofs/decompressor.o" "$out/reports/erofs-decompressor.o"
cp -- "$build_dir/fs/erofs/.decompressor.o.cmd" "$out/reports/erofs-decompressor-command.txt"
llvm-objdump -dr "$build_dir/fs/erofs/decompressor.o" > "$out/reports/erofs-object-disassembly.txt"
llvm-objdump --disassemble-symbols=z_erofs_lz4_decompress,z_erofs_get_lz4_decompress_inplace_margin "$build_dir/vmlinux" > "$out/reports/erofs-linked-disassembly.txt"
cp -- "$build_dir/drivers/kernelsu/core/.init.o.cmd" "$out/reports/kernelsu-init-command.txt"
cp -- "$build_dir/drivers/kernelsu/supercall/.dispatch.o.cmd" "$out/reports/kernelsu-dispatch-command.txt"
cp -- "$build_dir/drivers/kernelsu/core/init.o" "$out/reports/kernelsu-init.o"
cp -- "$build_dir/drivers/kernelsu/supercall/dispatch.o" "$out/reports/kernelsu-dispatch.o"
cp -- "$build_dir/drivers/kernelsu/preinit/runner.elf" "$out/reports/preinit-runner.elf"
cp -- "$build_dir/certs/signing_key.x509" "$out/reports/build-signer-public.der"
cp -- "$build_dir/certs/x509_certificate_list" "$out/reports/extra-trusted-public-certificates.der"
cp -- "$build_dir/include/generated/gki_module_unprotected.h" "$out/reports/"
cp -- "$build_dir/include/generated/gki_module_protected_exports.h" "$out/reports/"
llvm-nm --defined-only "$build_dir/vmlinux" > "$out/reports/vmlinux-defined-symbols.txt"
llvm-readelf --wide --sections "$build_dir/vmlinux" > "$out/reports/vmlinux-sections.txt"
llvm-objdump --disassemble-symbols=do_get_info "$build_dir/drivers/kernelsu/supercall/dispatch.o" > "$out/reports/do-get-info-disassembly.txt"
git -C "$work/common" diff --binary > "$out/reports/common-integration.patch"
git -C "$work/SukiSU" diff --binary > "$out/reports/sukisu-patches.patch"
python3 "$recipe/support.py" archive "$repo" "$work" "$out"
python3 "$recipe/erofs_guard.py" verify "$repo" "$work" "$out"
python3 "$recipe/support.py" verify "$repo" "$work" "$out"
