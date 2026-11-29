#!/usr/bin/env python3
"""Fail-closed guards for a diagnostic full ACK build; Python stdlib only."""
import base64
import difflib
import gzip
import hashlib
import json
import os
import re
import shutil
import struct
import sys
from pathlib import Path


def fail(message):
    raise SystemExit(message)


def digest(path):
    value = hashlib.sha256()
    with path.open('rb') as stream:
        for chunk in iter(lambda: stream.read(1048576), b''):
            value.update(chunk)
    return value.hexdigest()


def save(path, value):
    path.write_text(json.dumps(value, indent=2, ensure_ascii=False) + '\n')


def pem_certificates(data):
    pattern = rb'-----BEGIN CERTIFICATE-----\s+([A-Za-z0-9+/=\s]+)-----END CERTIFICATE-----'
    blocks = re.findall(pattern, data)
    if not blocks or re.sub(pattern, b'', data).strip():
        fail('Public-certificate input contains unexpected data')
    return [base64.b64decode(re.sub(rb'\s+', b'', block), validate=True) for block in blocks]


def packed_allowlist(text, count, width):
    names = text.decode('ascii').splitlines()
    if len(names) != count or len(set(names)) != count or names != sorted(names):
        fail('Stock runtime allowlist count, uniqueness, or sort order differs')
    if any(not re.fullmatch(r'[A-Za-z_][A-Za-z0-9_]*', name) or len(name) >= width for name in names):
        fail('Invalid runtime allowlist symbol or entry width')
    if max(map(len, names)) + 1 != width:
        fail('Unexpected runtime allowlist maximum symbol width')
    return b''.join(name.encode('ascii').ljust(width, b'\0') for name in names)


def load_inputs(repo):
    old = repo / 'ci/lkm'
    prior = json.loads((old / 'source-lock.json').read_text())
    lock = json.loads((repo / 'ci/builtin/source-lock.json').read_text())
    for key in ('common_commit', 'sukisu_commit', 'ddk_image', 'version_code', 'version_full', 'stock_exports_count'):
        if prior[key] != lock[key]:
            fail('Prior pinned recipe differs: ' + key)
    material = {}
    for name, expected in prior['sha256'].items():
        path = old / name
        data = gzip.decompress(Path(str(path) + '.gz').read_bytes()) if name.startswith('inputs/') else path.read_bytes()
        if hashlib.sha256(data).hexdigest() != expected:
            fail('Input hash mismatch: ' + name)
        material[name] = data
    rows = [line.split('\t') for line in material['inputs/stock-exports.tsv'].decode().splitlines()]
    if any(len(row) != 2 or not re.fullmatch(r'0x[0-9a-fA-F]{8}', row[1]) for row in rows):
        fail('Invalid stock export row')
    exports = dict(rows)
    if len(rows) != lock['stock_exports_count'] or len(exports) != len(rows):
        fail('Wrong stock export count or duplicate names')
    for name, expected in lock['sha256'].items():
        data = (repo / 'ci/builtin' / name).read_bytes()
        if hashlib.sha256(data).hexdigest() != expected:
            fail('Builtin policy input hash mismatch: ' + name)
        material[name] = data
    policy = lock['stock_gki_unprotected']
    allowlist = gzip.decompress(material['inputs/stock-gki-unprotected-symbols.txt.gz'])
    if hashlib.sha256(allowlist).hexdigest() != policy['text_sha256']:
        fail('Stock runtime allowlist decompressed text hash differs')
    packed = packed_allowlist(allowlist, policy['count'], policy['entry_width'])
    if len(packed) != policy['packed_bytes'] or hashlib.sha256(packed).hexdigest() != policy['packed_sha256']:
        fail('Stock runtime allowlist packed bytes differ')
    material['stock-runtime-allowlist-text'] = allowlist
    material['stock-runtime-allowlist-packed'] = packed
    certs = pem_certificates(material['inputs/xuanyuan-stock-module-certs.pem'])
    trust = lock['stock_module_trust']
    if len(certs) != 1 or len(certs[0]) != trust['public_cert_der_bytes'] or hashlib.sha256(certs[0]).hexdigest() != trust['public_cert_der_sha256']:
        fail('Stock public module certificate identity differs')
    material['stock-public-certificate-der'] = certs[0]
    return lock, material, exports


def config_dict(text):
    result = {}
    for line in text.splitlines():
        found = re.fullmatch(r'(CONFIG_\w+)=(.*)', line)
        if found:
            result[found[1]] = found[2]
        found = re.fullmatch(r'# (CONFIG_\w+) is not set', line)
        if found:
            result[found[1]] = 'n'
    return result


def protected_sources(common):
    files = [common / p for p in ('include/linux/lz4.h', 'scripts/mod/modpost.c',
             'scripts/Makefile.modpost', 'android/abi_gki_protected_exports_aarch64',
             'certs/Makefile', 'certs/system_certificates.S')]
    for directory in ('kernel/module', 'lib/lz4', 'fs/f2fs'):
        files.extend(p for p in (common / directory).rglob('*') if p.is_file())
    if any(not p.is_file() for p in files):
        fail('Required protected upstream file is missing')
    return {str(p.relative_to(common)): digest(p) for p in sorted(set(files))}


def prepare(repo, work, out):
    lock, material, exports = load_inputs(repo)
    common = work / 'common'
    source = work / 'SukiSU/kernel'
    build = work / 'out'
    build.mkdir()
    if 'static bool ksu_mount_hide_enabled __read_mostly = false;' not in (source / 'feature/mount_hide.c').read_text():
        fail('Reviewed mount-hide default-off patch is missing')
    save(out / 'reports/protected-source-sha256.json', protected_sources(common))
    build_config = (common / 'build.config.common').read_text()
    if 'BRANCH=android15-6.6' not in build_config or 'KMI_GENERATION=8' not in build_config:
        fail('Pinned ACK KMI metadata differs from explicit LOCALVERSION')
    # Reuse the integration shape of upstream setup.sh without its moving refs,
    # stash/pull behavior, or permissive fallback on checkout failure.
    link = common / 'drivers/kernelsu'
    if link.exists() or link.is_symlink():
        fail('Existing KernelSU integration must not be replaced')
    link.symlink_to(os.path.relpath(source, link.parent), target_is_directory=True)
    for name, line in (('Makefile', 'obj-$(CONFIG_KSU) += kernelsu/'),
                       ('Kconfig', 'source "drivers/kernelsu/Kconfig"')):
        path = common / 'drivers' / name
        text = path.read_text()
        if 'kernelsu' in text.lower():
            fail('Unexpected existing KernelSU reference')
        path.write_text(text.rstrip() + '\n\n' + line + '\n')
    # Runtime GKI access policy must use the original 9312-name allowlist,
    # including module-provided symbols, not the 9116 core CRC interface list.
    whitelist = material['stock-runtime-allowlist-text']
    for target in (common / 'abi_symbollist.raw', build / 'abi_symbollist.raw'):
        if target.exists():
            fail('Refusing to overwrite existing export whitelist')
        target.write_bytes(whitelist)
    trust_path = lock['stock_module_trust']['config_path']
    for target in (common / trust_path, build / trust_path):
        target.parent.mkdir(parents=True, exist_ok=True)
        if target.exists():
            fail('Refusing to overwrite existing stock public module certificate')
        target.write_bytes(material['inputs/xuanyuan-stock-module-certs.pem'])
    stock = material['inputs/stock-options.config'].decode()
    parsed = config_dict(stock)
    if 'CONFIG_KSU' in parsed or 'CONFIG_KPM' in parsed:
        fail('Stock input unexpectedly already contains SukiSU config')
    if parsed.get('CONFIG_SYSTEM_TRUSTED_KEYS') != '""':
        fail('Unexpected existing SYSTEM_TRUSTED_KEYS path')
    stock, replacements = re.subn(r'^CONFIG_SYSTEM_TRUSTED_KEYS=""$',
        'CONFIG_SYSTEM_TRUSTED_KEYS="' + trust_path + '"', stock, flags=re.M)
    if replacements != 1:
        fail('Expected exactly one empty stock SYSTEM_TRUSTED_KEYS setting')
    (build / '.config').write_text(stock.rstrip() + '\nCONFIG_KSU=y\nCONFIG_KPM=y\n')
    save(out / 'reports/construction.json', {
        'mode': 'genuine CONFIG_KSU=y full ACK link',
        'source_reconstruction_of_oem_kernel': False,
        'kernel_binary_patched_for_kpm': False,
        'erofs_oem_margin_patch': lock['erofs_oem_margin'],
        'device_verified': False,
        'known_missing_oem_implementations': lock['missing_oem_implementations'],
        'module_version_verifier_modified': False,
        'modpost_modified': False,
        'module_signature_protection_preserved': True,
        'stock_public_module_certificate_added': lock['stock_module_trust'],
        'stock_runtime_gki_allowlist': lock['stock_gki_unprotected'],
        'localversion_environment': '-android15-8',
        'localversion_reason': 'Pinned ACK build.config.common BRANCH android15-6.6 and KMI_GENERATION 8; actual cfe SCM suffix retained',
        'kcflags': '-D__ANDROID_COMMON_KERNEL__ from unchanged pinned ACK build.config.common',
        'required_followup': 'OEM behavior review, KPM patch, boot repack and device validation; retain stock init_boot instead of old LKM init_boot',
    })


def config(repo, work, out):
    lock, material, _ = load_inputs(repo)
    requested_text = material['inputs/stock-options.config'].decode()
    actual_text = (work / 'out/.config').read_text()
    expected, actual = config_dict(requested_text), config_dict(actual_text)
    changes = {key: {'requested': expected.get(key), 'resolved': actual.get(key)}
               for key in sorted(expected.keys() | actual.keys()) if expected.get(key) != actual.get(key)}
    save(out / 'reports/config-resolution-diff.json', changes)
    (out / 'reports/config-resolution.diff').write_text(''.join(difflib.unified_diff(
        requested_text.splitlines(True), actual_text.splitlines(True),
        fromfile='stock-options.config', tofile='resolved.config')))
    (out / 'reports/resolved.config').write_text(actual_text)
    new_suki = {
        'CONFIG_KSU': 'y', 'CONFIG_KPM': 'y', 'CONFIG_KSU_MANUAL_SU': 'y',
        'CONFIG_KSU_DEBUG': 'n', 'CONFIG_KSU_DISABLE_MANAGER': 'n', 'CONFIG_KSU_DISABLE_POLICY': 'n',
    }
    required = {
        **new_suki, 'CONFIG_ARM64_4K_PAGES': 'y', 'CONFIG_ARM64_PAGE_SHIFT': '12',
        'CONFIG_LTO_NONE': 'y', 'CONFIG_LTO_CLANG_THIN': 'n', 'CONFIG_CFI_CLANG': 'y',
        'CONFIG_CFI_PERMISSIVE': 'n', 'CONFIG_MODVERSIONS': 'y', 'CONFIG_MODULE_SIG_PROTECT': 'y',
        'CONFIG_ARM64_MTE': 'y', 'CONFIG_ARM64_TAGGED_ADDR_ABI': 'y', 'CONFIG_KASAN_HW_TAGS': 'y',
        'CONFIG_HEADERS_INSTALL': 'y', 'CONFIG_DEBUG_INFO_DWARF5': 'y',
        'CONFIG_DEBUG_INFO_BTF': 'y', 'CONFIG_GKI_HACKS_TO_FIX': 'y',
        'CONFIG_KPROBES': 'y', 'CONFIG_KRETPROBES': 'y', 'CONFIG_EXT4_FS': 'y',
        'CONFIG_EROFS_FS': 'y', 'CONFIG_EROFS_FS_ZIP': 'y',
        'CONFIG_FTRACE_SYSCALLS': 'n',
        'CONFIG_LOCALVERSION': '"-4k"', 'CONFIG_LOCALVERSION_AUTO': 'y',
        'CONFIG_SYSTEM_TRUSTED_KEYS': '"' + lock['stock_module_trust']['config_path'] + '"',
        'CONFIG_MODULE_SIG_KEY': '"certs/signing_key.pem"',
        'CONFIG_TRIM_UNUSED_KSYMS': 'y',
    }
    wrong = {key: actual.get(key) for key, value in required.items() if actual.get(key) != value}
    if wrong:
        fail('Essential config differs: ' + json.dumps(wrong))
    # Only these known metadata/probe differences are allowed besides the
    # explicitly missing OEM implementation and selected SukiSU options.
    missing = set(lock['missing_oem_implementations']) | {'CONFIG_CC_CAN_LINK', 'CONFIG_CC_CAN_LINK_STATIC', 'CONFIG_UAPI_HEADER_TEST'}
    added_metadata = {'CONFIG_AS_VERSION', 'CONFIG_CC_VERSION_TEXT', 'CONFIG_CLANG_VERSION',
                      'CONFIG_GCC_VERSION', 'CONFIG_LD_VERSION', 'CONFIG_LLD_VERSION', 'CONFIG_PAHOLE_VERSION'}
    unexplained = {}
    for key, values in changes.items():
        if key == 'CONFIG_SYSTEM_TRUSTED_KEYS' and values['requested'] == '""' and values['resolved'] == required[key]:
            continue
        if key in new_suki and values['requested'] is None and values['resolved'] == new_suki[key]:
            continue
        if key in missing and values['requested'] == 'y' and values['resolved'] is None:
            continue
        if key in added_metadata and values['requested'] is None and values['resolved'] is not None:
            continue
        unexplained[key] = values
    if unexplained:
        fail('Unexpected config resolution changes: ' + json.dumps(unexplained))


def crc_gate(exports, symvers):
    actual = {}
    for row in symvers.splitlines():
        fields = row.split()
        if len(fields) >= 4 and fields[2] == 'vmlinux':
            if fields[1] in actual:
                fail('Duplicate vmlinux export: ' + fields[1])
            actual[fields[1]] = fields[0].lower()
    missing = [name for name in exports if name not in actual]
    mismatch = {name: {'stock': crc, 'built': actual[name]} for name, crc in exports.items()
                if name in actual and actual[name] != crc.lower()}
    return {'expected_count': len(exports), 'built_vmlinux_exports': len(actual),
            'matched_count': len(exports) - len(missing) - len(mismatch),
            'missing': missing, 'crc_mismatches': mismatch,
            'additional_exports': sorted(set(actual) - set(exports)),
            'passed': not missing and not mismatch,
            'proves': 'Presence and CRC equality of the listed exported interfaces only; not OEM filesystem semantics or device boot'}


def archive(repo, work, out):
    load_inputs(repo)
    source = work / 'out/vmlinux'
    # Keep independent evidence even if the following ABI gate rejects Image.
    with source.open('rb') as src, (out / 'vmlinux.gz').open('wb') as raw:
        with gzip.GzipFile(filename='', mode='wb', compresslevel=1, fileobj=raw, mtime=0) as dst:
            shutil.copyfileobj(src, dst, 1048576)
    save(out / 'reports/vmlinux-uncompressed-sha256.json', {'bytes': source.stat().st_size, 'sha256': digest(source)})


def image_policy_gate(image, system_map, lock, material, build_signer_der, unprotected_header):
    symbols = {}
    wanted = {'_text', 'gki_unprotected_symbols', 'gki_protected_exports_symbols',
              'system_certificate_list', 'system_certificate_list_size', 'module_cert_size'}
    for line in system_map.splitlines():
        fields = line.split()
        if len(fields) == 3 and fields[2] in wanted:
            if fields[2] in symbols:
                fail('Ambiguous policy symbol in System.map: ' + fields[2])
            symbols[fields[2]] = int(fields[0], 16)
    if set(symbols) != wanted:
        fail('Policy symbols missing in System.map: ' + ', '.join(sorted(wanted - set(symbols))))
    base = symbols['_text']
    def read(name, size):
        offset = symbols[name] - base
        if offset < 0 or size < 0 or offset + size > len(image):
            fail('Policy symbol outside raw Image: ' + name)
        return image[offset:offset + size]
    policy = lock['stock_gki_unprotected']
    raw = read('gki_unprotected_symbols', policy['packed_bytes'])
    if raw != material['stock-runtime-allowlist-packed']:
        fail('Actual Image GKI runtime unprotected table differs from stock')
    header_names = re.findall(r'^\s*"([A-Za-z_][A-Za-z0-9_]*)",\s*$', unprotected_header, re.M)
    if header_names != material['stock-runtime-allowlist-text'].decode().splitlines():
        fail('Generated GKI table header names or count differ from stock')
    width_match = re.search(r'^#define MAX_UNPROTECTED_NAME_LEN\s+\((\d+)\)', unprotected_header, re.M)
    if not width_match or int(width_match[1]) != policy['entry_width']:
        fail('Generated GKI table header width differs from stock')
    protected = lock['stock_gki_protected']
    protected_raw = read('gki_protected_exports_symbols', protected['packed_bytes'])
    if hashlib.sha256(protected_raw).hexdigest() != protected['packed_sha256']:
        fail('Actual Image GKI protected-export table differs from stock')
    cert_size = struct.unpack('<Q', read('system_certificate_list_size', 8))[0]
    module_cert_size = struct.unpack('<Q', read('module_cert_size', 8))[0]
    # The unchanged pinned system_certificates.S embeds the generated signer
    # first, then CONFIG_SYSTEM_TRUSTED_KEYS, with no padding between them.
    expected_certs = build_signer_der + material['stock-public-certificate-der']
    if cert_size != len(expected_certs) or module_cert_size != len(build_signer_der):
        fail('Actual Image trusted certificate list length differs')
    certs = read('system_certificate_list', cert_size)
    if certs != expected_certs or build_signer_der == material['stock-public-certificate-der']:
        fail('Actual Image must contain fresh build signer and unchanged stock public certificate')
    return {
        'scope': 'Actual uncompressed Image mapped by its generated System.map',
        'passed': True,
        'unprotected_count': policy['count'], 'unprotected_width': policy['entry_width'],
        'unprotected_packed_sha256': hashlib.sha256(raw).hexdigest(),
        'unprotected_table_equals_stock_byte_for_byte': True,
        'protected_count': protected['count'],
        'protected_packed_sha256': hashlib.sha256(protected_raw).hexdigest(),
        'protected_table_equals_stock_byte_for_byte': True,
        'trusted_certificate_list_bytes': cert_size,
        'stock_module_public_cert_der_sha256': hashlib.sha256(material['stock-public-certificate-der']).hexdigest(),
        'fresh_build_signer_der_sha256': hashlib.sha256(build_signer_der).hexdigest(),
        'trusted_list_exactly_fresh_signer_plus_stock_public_certificate': True,
        'module_signature_enforcement_disabled': False,
        'phone_runtime_signature_load_tested': False,
    }


def verify(repo, work, out):
    lock, material, exports = load_inputs(repo)
    current = protected_sources(work / 'common')
    original = json.loads((out / 'reports/protected-source-sha256.json').read_text())
    if current != original:
        fail('Protected original LZ4/F2FS/module-version/protection sources changed')
    config(repo, work, out)
    gate = crc_gate(exports, (out / 'Module.symvers').read_text())
    save(out / 'reports/stock-export-crc-gate.json', gate)
    image = (out / 'Image').read_bytes()
    if len(image) < 64 or image[56:60] != b'ARM\x64':
        fail('Output is not an uncompressed ARM64 Image')
    try:
        policy_gate = image_policy_gate(image, (out / 'System.map').read_text(), lock, material,
            (out / 'reports/build-signer-public.der').read_bytes(),
            (out / 'reports/gki_module_unprotected.h').read_text())
    except SystemExit as error:
        save(out / 'reports/module-trust-and-gki-policy-gate.json', {
            'passed': False, 'scope': 'Actual uncompressed Image and generated System.map',
            'reason': str(error), 'phone_runtime_signature_load_tested': False,
        })
        raise
    save(out / 'reports/module-trust-and-gki-policy-gate.json', policy_gate)
    with (work / 'out/vmlinux').open('rb') as stream:
        elf_header = stream.read(64)
    if elf_header[:6] != b'\x7fELF\x02\x01' or struct.unpack_from('<H', elf_header, 18)[0] != 183:
        fail('vmlinux is not little-endian ELF64 AArch64')
    symbols = (out / 'reports/vmlinux-defined-symbols.txt').read_text()
    required = ('kernelsu_init', 'sukisu_kpm_bridge', 'ksu_preinit_runner_start', 'ksu_preinit_runner_end')
    for name in required:
        if not re.search(r'\b' + re.escape(name) + r'$', symbols, re.M):
            fail('Required linked symbol missing: ' + name)
    initcalls = [line for line in symbols.splitlines() if '__initcall' in line and 'kernelsu_init' in line]
    if not initcalls:
        fail('No genuine kernelsu_init entry in final kernel initcall table')
    for stem in ('init', 'dispatch'):
        command = (out / f'reports/kernelsu-{stem}-command.txt').read_text()
        if re.search(r'(?<!\S)-DMODULE(?:\s|=|$)', command):
            fail(stem + ' unexpectedly compiled as MODULE')
        for flag in ('-DKSU_VERSION=41184', '-fsanitize=kcfi'):
            if flag not in command:
                fail(stem + ' lacks required compile flag ' + flag)
        if 'KSU_NO_PREINIT' in command:
            fail('KSU preinit was disabled during compile')
    if lock['version_full'].encode() not in image:
        fail('Exact SukiSU source/version metadata not found in Image')
    release = (out / 'reports/utsrelease.h').read_text()
    if '6.6.118-4k-android15-8-gcfe96e1b603c' not in release or 'f72a02f47f4b' in release:
        fail('Unexpected or misrepresented kernel release')
    sections = (out / 'reports/vmlinux-sections.txt').read_text()
    if not re.search(r'\s\.BTF\s', sections):
        fail('Final kernel is missing its own BTF')
    disassembly = (out / 'reports/do-get-info-disassembly.txt').read_text()
    if '<do_get_info>:' not in disassembly:
        fail('GET_INFO disassembly was not captured')
    status = {
        'full_source_build_completed': True,
        'erofs_oem_margin_patch_applied': True,
        'erofs_linked_evidence': json.loads((out / 'reports/erofs-linked-evidence.json').read_text()),
        'genuine_builtin': True,
        'initcall_evidence': initcalls,
        'sukisu_version_code': 41184,
        'sukisu_version_full': lock['version_full'],
        'stock_export_crc_gate': gate['passed'],
        'actual_image_module_trust_and_gki_policy_gate': policy_gate['passed'],
        'protected_upstream_sources_unchanged': True,
        'module_flag_absent_in_real_core_and_dispatch_commands': True,
        'kcfi_enabled_in_real_core_and_dispatch_commands': True,
        'preinit_linked': True,
        'own_btf_generated': True,
        'kpm_client_linked': True,
        'kpm_binary_patch_applied': False,
        'missing_oem_implementations': lock['missing_oem_implementations'],
        'oem_semantic_equivalence_verified': False,
        'phone_boot_verified': False,
        'flashable_boot_image_generated': False,
        'status': 'ABI gate passed; EROFS compatibility candidate, phone boot unverified' if gate['passed'] else 'REJECTED: stock export CRC gate failed',
    }
    save(out / 'reports/build-status.json', status)
    names = ('Image', 'vmlinux.gz', 'System.map', 'Module.symvers', 'resolved.config')
    (out / 'SHA256SUMS').write_text(''.join(digest(out / name) + '  ' + name + '\n' for name in names))
    if not gate['passed']:
        fail('Stock 9116-export gate failed; do not package this raw diagnostic kernel for flashing')
    print('Genuine Built-in source link and stock export CRC gate passed. OEM behavior and phone boot remain unverified.')


if __name__ == '__main__':
    if len(sys.argv) == 3 and sys.argv[1] == 'inputs':
        lock, _, exports = load_inputs(Path(sys.argv[2]).resolve())
        print('Immutable inputs match; ' + str(len(exports)) + ' stock exports; exact SukiSU ' + str(lock['version_code']))
    elif len(sys.argv) == 5 and sys.argv[1] in ('prepare', 'config', 'archive', 'verify'):
        globals()[sys.argv[1]](*(Path(value).resolve() for value in sys.argv[2:]))
    else:
        fail('Usage: support.py inputs REPO | prepare|config|archive|verify REPO WORK OUT')
