#!/usr/bin/env python3
"""Small guards around the upstream DDK/module build commands."""
import difflib
import hashlib
import importlib.util
import json
import re
import struct
import subprocess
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

def inputs(recipe):
    lock = json.loads((recipe / 'source-lock.json').read_text())
    for name, expected in lock['sha256'].items():
        if digest(recipe / name) != expected:
            fail(f'Input hash mismatch: {name}')
    return lock

def config_dict(path):
    result = {}
    for line in path.read_text().splitlines():
        found = re.fullmatch(r'(CONFIG_\w+)=(.*)', line)
        if found:
            result[found[1]] = found[2]
        found = re.fullmatch(r'# (CONFIG_\w+) is not set', line)
        if found:
            result[found[1]] = 'n'
    return result

def prepare(recipe, work, out):
    inputs(recipe)
    if 'static bool ksu_mount_hide_enabled __read_mostly = false;' not in (work / 'SukiSU/kernel/feature/mount_hide.c').read_text():
        fail('Reviewed mount-hide default-off patch is missing')
    common = work / 'common'
    protected = ['kernel/module/version.c', 'include/linux/lz4.h', 'include/linux/lz4hc.h']
    baseline = {p: digest(common / p) for p in protected if (common / p).is_file()}
    if len(baseline) < 2:
        fail('Missing original module-version/LZ4 sources')
    save(out / 'reports/preserved-source-hashes.json', baseline)
    # Reuse the audited original implementation, not an alternate module ABI.
    path = work / 'DDK/build/build-ddk.py'
    spec = importlib.util.spec_from_file_location('upstream_ddk', path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    module.patch_modpost(common)
    modified = (common / 'scripts/mod/modpost.c').read_text()
    if re.search(r'^\s*check_exports\(mod\);', modified, re.M):
        fail('Official DDK modpost adjustment did not apply')
    for name, expected in baseline.items():
        if digest(common / name) != expected:
            fail(f'DDK helper unexpectedly modified protected source: {name}')
    modfinal = (common / 'scripts/Makefile.modfinal').read_text()
    if 'if [ ! -f $(mixed-build-prefix)vmlinux ]; then' not in modfinal:
        fail('Expected Kbuild no-vmlinux BTF skip path is unavailable')
    exports = [row.split('\t')[0] for row in (recipe / 'inputs/stock-exports.tsv').read_text().splitlines()]
    (common / 'abi_symbollist.raw').write_text('\n'.join(exports) + '\n')

def config(recipe, work, out):
    supplied = recipe / 'inputs/stock-options.config'
    actual = work / 'kdir/android15-6.6/.config'
    expected = config_dict(supplied)
    resolved = config_dict(actual)
    changes = {key: {'requested': expected.get(key), 'resolved': resolved.get(key)}
               for key in sorted(expected.keys() | resolved.keys()) if expected.get(key) != resolved.get(key)}
    save(out / 'reports/config-resolution-diff.json', changes)
    (out / 'reports/config-resolution.diff').write_text(''.join(difflib.unified_diff(
        supplied.read_text().splitlines(True), actual.read_text().splitlines(True),
        fromfile='stock-options.config', tofile='resolved.config')))
    required = {
        'CONFIG_ARM64_4K_PAGES':'y', 'CONFIG_ARM64_PAGE_SHIFT':'12',
        'CONFIG_LTO_NONE':'y', 'CONFIG_LTO_CLANG_THIN':'n',
        'CONFIG_CFI_CLANG':'y', 'CONFIG_MODVERSIONS':'y',
        'CONFIG_ARM64_MTE':'y', 'CONFIG_ARM64_TAGGED_ADDR_ABI':'y',
        'CONFIG_KASAN_HW_TAGS':'y', 'CONFIG_HEADERS_INSTALL':'y',
        'CONFIG_DEBUG_INFO_DWARF5':'y', 'CONFIG_DEBUG_INFO_BTF_MODULES':'y',
    }
    wrong = {key: resolved.get(key) for key, value in required.items() if resolved.get(key) != value}
    if wrong:
        fail(f'Essential prepared-header config differs: {wrong}')
    (out / 'reports/resolved.config').write_bytes(actual.read_bytes())

def elf_sections(path):
    data = path.read_bytes()
    if data[:6] != b'\x7fELF\x02\x01' or struct.unpack_from('<H', data, 18)[0] != 183:
        fail(f'Not a little-endian ELF64 AArch64 module: {path.name}')
    table = struct.unpack_from('<Q', data, 40)[0]
    size, count, string_index = struct.unpack_from('<HHH', data, 58)
    if size != 64 or not count or string_index >= count or table + count * size > len(data):
        fail('Unsupported or invalid ELF section table')
    sections = [struct.unpack_from('<IIQQQQIIQQ', data, table + index * size) for index in range(count)]
    names_header = sections[string_index]
    names = data[names_header[4]:names_header[4] + names_header[5]]
    result = {}
    for section in sections:
        end = names.find(b'\0', section[0])
        if end < 0:
            fail('Invalid ELF section name')
        name = names[section[0]:end].decode()
        result[name] = {'offset':section[4], 'size':section[5], 'flags':section[2]}
    return data, result

def verify(recipe, work, out):
    lock = inputs(recipe)
    baseline = json.loads((out / 'reports/preserved-source-hashes.json').read_text())
    for name, expected in baseline.items():
        if digest(work / 'common' / name) != expected:
            fail(f'Protected original source changed: {name}')
    exports = dict(row.split('\t') for row in (recipe / 'inputs/stock-exports.tsv').read_text().splitlines())
    results = {}
    for name in ('kernelsu', 'susfs_guard_lkm'):
        path = out / (name + '.ko')
        data, sections = elf_sections(path)
        if '__versions' not in sections or sections['__versions']['size'] != 0:
            fail(f'{name}: output does not match official DDK empty-versions contract')
        if not any(s in sections for s in ('.debug_info', '.zdebug_info')):
            fail(f'{name}: compiler debug information was not retained')
        if '.BTF' in sections:
            fail(f'{name}: unexpected split BTF without matching target vmlinux')
        unresolved = []
        for line in (out / f'reports/{name}.undefined.txt').read_text().splitlines():
            fields = line.split()
            if fields:
                unresolved.append(fields[-1])
        if not unresolved:
            fail(f'{name}: empty import report')
        if name == 'kernelsu':
            defined = (out / 'reports/kernelsu.defined.txt').read_text()
            for symbol in ('sukisu_kpm_bridge', 'ksu_preinit_runner_start', 'ksu_preinit_runner_end'):
                if not re.search(rf'\b{symbol}$', defined, re.M):
                    fail(f'Missing KPM/preinit symbol: {symbol}')
            if lock['version_full'].encode() not in data:
                fail('Exact SukiSU version metadata missing')
        results[name] = {
            'sha256': digest(path), 'bytes': path.stat().st_size,
            'undefined_symbols': unresolved,
            'stock_exported_imports': {s:exports[s] for s in unresolved if s in exports},
            'requires_local_stock_kallsyms_review': [s for s in unresolved if s not in exports],
            'versions_section_bytes': sections['__versions']['size'],
            'dwarf_retained': True, 'split_btf_generated': False,
        }
    save(out / 'reports/module-build-status.json', {
        'source_build_completed': True,
        'device_verified': False,
        'offline_stock_abi_review_complete': False,
        'runtime_crc_protection_claimed': False,
        'mount_hide_default': False,
        'official_loader_contract': 'empty __versions; binds symbols and may adapt module vermagic',
        'ddk_reference_elf_role': 'official check_symbol reference only; not target 6.6.118 headers or BTF base',
        'modules': results,
    })
    (out / 'SHA256SUMS').write_text(''.join(f"{value['sha256']}  {name}.ko\n" for name,value in results.items()))
    print('Two source-pinned modules built with DWARF; stock ABI and device verification remain pending.')

if __name__ == '__main__':
    if len(sys.argv) == 3 and sys.argv[1] == 'inputs':
        inputs(Path(sys.argv[2]).resolve())
    elif len(sys.argv) == 5 and sys.argv[1] in ('prepare', 'config', 'verify'):
        globals()[sys.argv[1]](*(Path(p).resolve() for p in sys.argv[2:]))
    else:
        fail('Usage: support.py inputs RECIPE | prepare|config|verify RECIPE WORK OUT')
