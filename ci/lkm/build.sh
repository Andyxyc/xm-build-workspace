#!/usr/bin/env bash
# Source-pinned modules using the official DDK contract; no stock binary upload.
set -Eeuo pipefail
trap 'rc=$?; printf "LKM build failed at line %s (exit %s); diagnostics retained.\n" "$LINENO" "$rc" >&2; exit "$rc"' ERR
[[ $# == 2 ]] || { printf 'Usage: bash build.sh WORK_DIRECTORY OUTPUT_DIRECTORY\n' >&2; exit 2; }
recipe=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)
work=$(realpath -m -- "$1")
out=$(realpath -m -- "$2")
[[ "$work" != / && "$out" != / && "$work" != "$out" ]] || exit 2
case "$work" in *[[:space:]]*) printf 'Kbuild source directory cannot contain whitespace.\n' >&2; exit 2 ;; esac
case "$out/" in "$work/"*) printf 'Output must be outside the source directory.\n' >&2; exit 2 ;; esac
[[ ! -e "$work" ]] || { printf 'Use a fresh source workspace.\n' >&2; exit 1; }
jobs=${CI_JOBS:-4}
[[ "$jobs" =~ ^[1-9][0-9]*$ ]] || exit 2
for command_name in git make clang python3 llvm-readelf llvm-nm; do
  command -v "$command_name" >/dev/null || { printf 'Missing %s\n' "$command_name" >&2; exit 2; }
done
reference_kdir=${KDIR:?Run in the pinned official android15-6.6 DDK container}
[[ -s "$reference_kdir/vmlinux" ]] || { printf 'DDK reference vmlinux is missing.\n' >&2; exit 1; }
mkdir -p -- "$work" "$out/reports"
cp -- "$recipe/source-lock.json" "$out/reports/source-lock.json"
python3 "$recipe/support.py" inputs "$recipe"
export GIT_TERMINAL_PROMPT=0 ARCH=arm64 LLVM=1 LLVM_IAS=1 CROSS_COMPILE=aarch64-linux-gnu-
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
clone_at SukiSU https://github.com/SukiSU-Ultra/SukiSU-Ultra.git "$(pin sukisu_commit)"
clone_at SUSFS https://github.com/inforcqb/susfs4ksu-for-lkm.git "$(pin susfs_commit)"
clone_at DDK https://github.com/Ylarod/ddk.git "$(pin ddk_recipe_commit)"
clang --version > "$out/reports/clang-version.txt"
grep -F 'r510928' "$out/reports/clang-version.txt" >/dev/null
sha256sum -- "$reference_kdir/vmlinux" > "$out/reports/ddk-reference-vmlinux.sha256"
if [[ -f "$reference_kdir/include/generated/utsrelease.h" ]]; then
  cp -- "$reference_kdir/include/generated/utsrelease.h" "$out/reports/ddk-reference-utsrelease.h"
fi
if [[ -f "$reference_kdir/Module.symvers" ]]; then
  cp -- "$reference_kdir/Module.symvers" "$out/reports/ddk-reference.Module.symvers"
fi

git -C "$work/SukiSU" apply --check "$recipe/patches/0001-pin-main-version.patch"
git -C "$work/SukiSU" apply "$recipe/patches/0001-pin-main-version.patch"
git -C "$work/SukiSU" apply --check "$recipe/patches/0002-mount-hide-default-off.patch"
git -C "$work/SukiSU" apply "$recipe/patches/0002-mount-hide-default-off.patch"
python3 "$recipe/support.py" prepare "$recipe" "$work" "$out"
export KDIR="$work/kdir/android15-6.6"
# This is a separate 6.6.118 header build, never a mixed build against the
# container's reference kernel. Keep the source tree's missing-vmlinux guard.
unset KBUILD_MIXED_TREE
mkdir -p -- "$KDIR"
cp -- "$recipe/inputs/stock-options.config" "$KDIR/.config"

# Only host-side modpost is adjusted by the original DDK helper. The running
# kernel and its module version verifier are never changed by this recipe.
make -C "$work/common" O="$KDIR" ARCH=arm64 CC=clang LLVM=1 LLVM_IAS=1 olddefconfig
python3 "$recipe/support.py" config "$recipe" "$work" "$out"
make -C "$work/common" O="$KDIR" ARCH=arm64 CC=clang LLVM=1 LLVM_IAS=1 modules_prepare -j"$jobs"
make -C "$work/common" O="$KDIR" ARCH=arm64 CC=clang LLVM=1 LLVM_IAS=1 headers_install INSTALL_HDR_PATH="$KDIR/usr" -j"$jobs"
make -C "$work/common" O="$KDIR" ARCH=arm64 CC=clang LLVM=1 LLVM_IAS=1 security/selinux/built-in.a -j"$jobs"
[[ -s "$KDIR/usr/include/linux/unistd.h" && -s "$KDIR/security/selinux/flask.h" ]]

# Leave vmlinux absent in this new kdir. Kbuild therefore skips split BTF,
# rather than encoding type IDs against the unrelated prebuilt 6.6.127 BTF.
# DWARF stays in both modules. The reference ELF is used only by the official
# check_symbol program after compilation, as a separate, labeled check.
[[ ! -e "$KDIR/vmlinux" ]]
make -C "$KDIR" M="$work/SukiSU/kernel" src="$work/SukiSU/kernel" \
  ARCH=arm64 CC=clang LLVM=1 LLVM_IAS=1 CONFIG_KSU=m CONFIG_KPM=y \
  modules compile_commands.json -j"$jobs"
cp -- "$work/SukiSU/kernel/kernelsu.ko" "$out/kernelsu.ko"
clang "$work/SukiSU/kernel/tools/check_symbol.c" -o "$work/check_symbol"
"$work/check_symbol" "$out/kernelsu.ko" "$reference_kdir/vmlinux" \
  > "$out/reports/sukisu-official-reference-check.txt"

make -C "$KDIR" M="$work/SUSFS/kernel" \
  ARCH=arm64 CC=clang LLVM=1 LLVM_IAS=1 modules -j"$jobs"
cp -- "$work/SUSFS/kernel/susfs_guard_lkm.ko" "$out/susfs_guard_lkm.ko"
cp -- "$KDIR/.config" "$out/reports/resolved.config"
cp -- "$KDIR/include/generated/utsrelease.h" "$out/reports/utsrelease.h"
git -C "$work/common" diff --binary > "$out/reports/common-ddk-host-only.patch"
git -C "$work/SukiSU" diff --binary > "$out/reports/sukisu-version.patch"
for module_name in kernelsu susfs_guard_lkm; do
  llvm-readelf --wide --sections "$out/$module_name.ko" > "$out/reports/$module_name.sections.txt"
  llvm-readelf --string-dump=.modinfo "$out/$module_name.ko" > "$out/reports/$module_name.modinfo.txt"
  llvm-nm --undefined-only "$out/$module_name.ko" > "$out/reports/$module_name.undefined.txt"
  llvm-nm --defined-only "$out/$module_name.ko" > "$out/reports/$module_name.defined.txt"
done
python3 "$recipe/support.py" verify "$recipe" "$work" "$out"
