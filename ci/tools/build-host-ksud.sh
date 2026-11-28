#!/usr/bin/env bash
# Compile the pinned upstream host image tool. It performs no device operations.
set -Eeuo pipefail
[[ $# == 2 ]] || { printf 'Usage: %s NEW_WORK_DIRECTORY NEW_OUTPUT_DIRECTORY\n' "$0" >&2; exit 2; }
for cmd in git cargo rustc clang python3 realpath sha256sum; do
  command -v "$cmd" >/dev/null || { printf 'Missing dependency: %s\n' "$cmd" >&2; exit 2; }
done
work=$(realpath -m -- "$1")
out=$(realpath -m -- "$2")
[[ ! -e "$work" && ! -e "$out" && "$work" != / && "$out" != / ]] || { printf 'Use new, separate directories.\n' >&2; exit 2; }
case "$out/" in "$work/"*) exit 2 ;; esac
case "$work/" in "$out/"*) exit 2 ;; esac
readonly source_commit=ffb4837561e5a9d723b77199b130adf864da1b9d
readonly source_url=https://github.com/SukiSU-Nova/SukiSU-Nova.git
ci_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)
mkdir -p -- "$work" "$out"
git -C "$work" init --quiet
git -C "$work" remote add origin "$source_url"
git -C "$work" fetch --filter=blob:none --no-tags origin "$source_commit"
git -C "$work" checkout --quiet --detach FETCH_HEAD
[[ $(git -C "$work" rev-parse HEAD) == "$source_commit" ]]
[[ $(git -C "$work" rev-list --count HEAD) == 3999 ]]
git -C "$work" apply --check "$ci_dir/host-kernel-command.patch"
git -C "$work" apply "$ci_dir/host-kernel-command.patch"
git -C "$work" diff --binary > "$out/host-tool.patch"
clang --target=aarch64-linux-gnu -c -nostdlib \
  -o "$work/userspace/ksud/.lkm_image_bootstrap.o" \
  "$work/userspace/ksud/src/lkm_image_bootstrap.S"
(
  cd -- "$work"
  cargo build --locked --package ksud --release 2>&1 | tee "$out/build.log"
)
install -m 0755 "$work/target/release/ksud" "$out/ksud-host"
"$out/ksud-host" --help > "$out/help.txt"
"$out/ksud-host" boot-kernel --help > "$out/boot-kernel-help.txt"
"$out/ksud-host" boot-patch --help > "$out/boot-patch-help.txt"
git -C "$work" show HEAD:Cargo.lock > "$out/Cargo.lock"
rustc --version > "$out/rustc-version.txt"
cargo --version > "$out/cargo-version.txt"
clang --version > "$out/clang-version.txt"
cp -- "$work/LICENSE" "$out/SukiSU-LICENSE"
python3 - "$out" "$source_commit" <<'PY'
import hashlib, json, pathlib, sys
out=pathlib.Path(sys.argv[1])
sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
data={'source_repository':'https://github.com/SukiSU-Nova/SukiSU-Nova',
      'source_commit':sys.argv[2], 'upstream_commit_count':3999,
      'upstream_version_code':41184,
      'change':'Expose existing boot_kernel command in the non-Android CLI; shared parser/repacker unchanged',
      'bootimg_dependency_commit':'150425b027c76ea104c82e408571651f2181b2c2',
      'host_architecture':'x86_64-linux',
      'ksud_host_sha256':sha(out/'ksud-host'),
      'device_runtime_validation':False}
(out/'provenance.json').write_text(json.dumps(data,indent=2)+'\n')
(out/'SHA256SUMS').write_text(''.join(f'{sha(p)}  {p.name}\n' for p in sorted(out.iterdir()) if p.is_file() and p.name!='SHA256SUMS'))
PY
