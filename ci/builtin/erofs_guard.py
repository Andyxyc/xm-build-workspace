#!/usr/bin/env python3
"""Apply and audit the narrowly scoped xuanyuan EROFS compatibility patch."""
import hashlib
import json
import re
import struct
import subprocess
import sys
from pathlib import Path


def check(condition, message):
    if not condition:
        raise SystemExit(message)


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def write(path, value):
    path.write_text(json.dumps(value, indent=2, ensure_ascii=False) + '\n')


def run(mode, repo, work, out):
    recipe = repo / 'ci/builtin'
    lock = json.loads((recipe / 'source-lock.json').read_text())['erofs_oem_margin']
    patch = recipe / lock['patch']
    source = work / 'common' / lock['source_path']
    check(sha(patch) == lock['patch_sha256'], 'EROFS patch SHA-256 differs')
    if mode == 'apply':
        check(sha(source) == lock['source_before_sha256'], 'EROFS upstream source differs from reviewed preimage')
        subprocess.run(['git', '-C', str(work / 'common'), 'apply', '--check', str(patch)], check=True)
        subprocess.run(['git', '-C', str(work / 'common'), 'apply', str(patch)], check=True)
        check(sha(source) == lock['source_after_sha256'], 'EROFS patched source differs from reviewed postimage')
        (out / 'reports/erofs-compatibility.patch').write_bytes(patch.read_bytes())
        (out / 'reports/erofs-decompressor.c').write_bytes(source.read_bytes())
        write(out / 'reports/erofs-source-patch.json', {
            'passed': True, 'source_before_sha256': lock['source_before_sha256'],
            'source_after_sha256': sha(source), 'patch_sha256': sha(patch),
            'oem_behavior': 'lz4asm.support=1 enables (input_size >> 8) + 65; default +32',
            'device_boot_verified': False,
        })
        return
    check(mode == 'verify', 'Invalid EROFS guard mode')
    check(sha(source) == lock['source_after_sha256'], 'EROFS source changed after patching')
    check(sha(out / 'reports/erofs-decompressor.c') == lock['source_after_sha256'], 'EROFS archived source differs')
    config = (out / 'resolved.config').read_text()
    for setting in ('CONFIG_EROFS_FS=y', 'CONFIG_EROFS_FS_ZIP=y'):
        check(re.search(r'^' + re.escape(setting) + r'$', config, re.M), 'EROFS must be built in: ' + setting)
    command = (out / 'reports/erofs-decompressor-command.txt').read_text()
    check(not re.search(r'(?<!\S)-DMODULE(?:\s|=|$)', command), 'EROFS unexpectedly compiled as a module')
    check('-fsanitize=kcfi' in command, 'EROFS real compile command lacks KCFI')
    names = {
        '_text', '__init_begin', '__bss_start', '__bss_stop', 'inplace_margin',
        'z_erofs_lz4_decompress', 'z_erofs_get_lz4_decompress_inplace_margin',
        '__setup_str_z_erofs_get_lz4_decompress_inplace_margin',
        '__setup_z_erofs_get_lz4_decompress_inplace_margin',
    }
    symbols = {}
    for line in (out / 'System.map').read_text().splitlines():
        fields = line.split()
        if len(fields) == 3 and fields[2] in names:
            check(fields[2] not in symbols, 'Duplicate EROFS evidence symbol: ' + fields[2])
            symbols[fields[2]] = {'address': int(fields[0], 16), 'type': fields[1]}
    check(set(symbols) == names, 'Missing EROFS linked symbols: ' + ', '.join(sorted(names - symbols.keys())))
    image = (out / 'Image').read_bytes()
    base = symbols['_text']['address']
    def read(name, size):
        offset = symbols[name]['address'] - base
        check(0 <= offset and offset + size <= len(image), 'EROFS symbol lies outside Image: ' + name)
        return image[offset:offset + size]
    handler = 'z_erofs_get_lz4_decompress_inplace_margin'
    string = '__setup_str_' + handler
    setup = '__setup_' + handler
    check(read(string, len(b'lz4asm.support\0')) == b'lz4asm.support\0', 'Actual Image lacks exact early parameter string')
    string_ptr, handler_ptr, early = struct.unpack('<QQI', read(setup, 20))
    check((string_ptr, handler_ptr, early) == (symbols[string]['address'], symbols[handler]['address'], 1),
          'Actual Image early_param registration differs')
    margin = symbols['inplace_margin']['address']
    check(symbols['__bss_start']['address'] <= margin < symbols['__bss_stop']['address'],
          'EROFS margin state is not zero-initialized BSS')
    check(symbols[handler]['address'] >= symbols['__init_begin']['address'], 'EROFS handler is not in init area')
    asm = (out / 'reports/erofs-linked-disassembly.txt').read_text()
    for name in ('z_erofs_lz4_decompress', handler):
        check('<' + name + '>:' in asm, 'Missing linked EROFS disassembly: ' + name)
    check((out / 'reports/erofs-decompressor.o').stat().st_size > 0, 'EROFS object evidence is empty')
    report = {
        'passed': True, 'source_after_sha256': sha(source), 'image_sha256': sha(out / 'Image'),
        'compiled_object_sha256': sha(out / 'reports/erofs-decompressor.o'),
        'exact_early_parameter_in_image': True, 'early_registration_field': early,
        'zero_initialized_bss_state': True, 'erofs_builtin': True, 'kcfi_compile_flag': True,
        'symbols': {name: {'address': hex(value['address']), 'type': value['type']} for name, value in symbols.items()},
        'scope': 'Pinned source, actual compile command, actual raw Image registration and BSS location; instruction semantics receive a separate post-build audit',
        'instruction_semantics_audit_completed': False, 'device_boot_verified': False,
    }
    write(out / 'reports/erofs-linked-evidence.json', report)
    print('EROFS patched source, compiled-in early_param and actual Image registration verified.')


if __name__ == '__main__':
    if len(sys.argv) != 5 or sys.argv[1] not in ('apply', 'verify'):
        raise SystemExit('Usage: erofs_guard.py apply|verify REPO WORK OUT')
    run(sys.argv[1], *(Path(p).resolve() for p in sys.argv[2:]))
