#!/usr/bin/env python3
"""Apply reviewed expression-equivalent Rust compatibility changes."""
from pathlib import Path
import hashlib
import json
import subprocess
import sys

ALLOWED = {f'userspace/ksud/src/{name}.rs' for name in ('ksucalls', 'module', 'webadmin', 'webadmin_ksud')}
PROTECTED = {
    'manager': '9f84aa096280e6846a9d7f24a4d87f318f6c6603cf89af80af225a420da3b5d1',
    'uapi': '5abcc6b0b85e7110a668bf0f4e9735ae1a2711e0c06a575802fdeff6c5c1f82b',
    'userspace/ksud/assets': 'df33dff2bf7d923a7ff620afa5d992016464b1d61937f71cd73333158d136959',
}


def digest(data):
    return hashlib.sha256(data).hexdigest()


def tree_hash(root):
    h = hashlib.sha256()
    for p in sorted(root.rglob('*')):
        if p.is_file() and '__pycache__' not in p.parts and p.suffix != '.pyc':
            h.update(p.relative_to(root).as_posix().encode()+b'\0'+hashlib.sha256(p.read_bytes()).digest())
    return h.hexdigest()


def main(source, patch, manifest):
    records = json.loads(manifest.read_text())
    if {r['path'] for r in records} != ALLOWED or len(records) != len(ALLOWED):
        raise RuntimeError('Unexpected toolchain compatibility scope')
    for path, expected in PROTECTED.items():
        if tree_hash(source/path) != expected:
            raise RuntimeError('Protected baseline differs: '+path)
    for r in records:
        path = source/r['path']
        if not path.is_file() or path.is_symlink():
            raise RuntimeError('Expected a regular source file: '+r['path'])
    current = {r['path']:digest((source/r['path']).read_bytes()) for r in records}
    already = all(current[r['path']]==r['after_sha256'] for r in records)
    if not already:
        for r in records:
            if current[r['path']] != r['before_sha256']:
                raise RuntimeError('Unexpected source before compatibility patch: '+r['path'])
        headers = [line[6:] for line in patch.read_text().splitlines() if line.startswith(('--- a/','+++ b/'))]
        if set(headers) != ALLOWED or len(headers) != len(ALLOWED)*2:
            raise RuntimeError('Patch headers exceed approved files')
        subprocess.run(['git','apply','--check',str(patch)],cwd=source,check=True)
        subprocess.run(['git','apply',str(patch)],cwd=source,check=True)
    for r in records:
        if digest((source/r['path']).read_bytes()) != r['after_sha256']:
            raise RuntimeError('Unexpected result after compatibility patch: '+r['path'])
    for path, expected in PROTECTED.items():
        if tree_hash(source/path) != expected:
            raise RuntimeError('Protected source changed: '+path)
    result = {
        'toolchain':'Rust 1.100.0','files':records,'patch_sha256':digest(patch.read_bytes()),
        'protected_tree_hashes':PROTECTED,'source_behavior_preserved':True,
        'review_basis':'Expression-equivalent Clippy fixes; no authorization, input policy, or UI change',
        'lint_levels_reduced':False,'already_applied':already,
    }
    (source/'R711-toolchain-compat.json').write_text(json.dumps(result,indent=2)+'\n')
    print('R711_RUST_COMPAT_VERIFIED',len(records),'files; protected trees unchanged')


if __name__ == '__main__':
    if len(sys.argv)!=4:
        raise SystemExit('usage: apply_lint_compat.py SOURCE PATCH HASH_MANIFEST')
    main(*(Path(p).resolve(strict=True) for p in sys.argv[1:]))
