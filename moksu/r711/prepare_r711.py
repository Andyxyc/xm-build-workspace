#!/usr/bin/env python3
"""Reproduce R7.10 exactly and merge the pinned CI32741 core."""
from pathlib import Path
import hashlib
import importlib.util
import json
import subprocess
import sys

PREVIOUS = '019a3c0103a8f8d56675546016c4073d0fd18352'
LATEST = '339c2ac700e71ed2f33067dab137fc5a74b56725'
VERSION = 32741
OFFICIAL_RUN = 46151654087
CERT = 'df131f3197ed55a19d7e0a86a2b04635a5c0e5ea4bf9b596fef5a8e1d5bbcbd8'
BASELINE = {
    'manager': '9f84aa096280e6846a9d7f24a4d87f318f6c6603cf89af80af225a420da3b5d1',
    'kernel': '0c0b984cd30e73ce934556d8c7ae0075e299fa0a6593f84c90257b4f7ad89544',
    'userspace': '6f03aba773cda9cd6a4d624e078af874a90f9878a91d0baf0440a483114c9126',
    'uapi': '5abcc6b0b85e7110a668bf0f4e9735ae1a2711e0c06a575802fdeff6c5c1f82b',
    'userspace/ksud/assets': 'df33dff2bf7d923a7ff620afa5d992016464b1d61937f71cd73333158d136959',
}
PROTECTED = ('manager', 'uapi', 'userspace/ksud/assets')


def load_previous(cfg):
    spec = importlib.util.spec_from_file_location('r79', cfg/'moksu/r79/prepare_r79.py')
    if spec is None or spec.loader is None:
        raise RuntimeError('Missing verified baseline reconstruction script')
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def inventory(root):
    return {p.relative_to(root).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest()
            for p in root.rglob('*') if p.is_file() and '.git' not in p.parts
            and '__pycache__' not in p.parts and p.suffix != '.pyc'}


def upgrade(src, cfg, git_root=None, blob_dir=None):
    previous = load_previous(cfg)
    expected = json.loads((Path(__file__).parent/'expected-merge.json').read_text())
    expected_paths = {r['path'] for r in expected}
    got = {name: previous.tree_hash(src/name) for name in BASELINE}
    if got != BASELINE:
        raise RuntimeError('R7.10 baseline does not match the original delivery: '+json.dumps(got))
    (src/'R711-baseline-check.json').write_text(json.dumps({'expected':BASELINE, 'actual':got},indent=2)+'\n')
    before = inventory(src)

    def git(*args):
        return subprocess.check_output(['git', *args], cwd=git_root)

    def blob(ref, relative):
        if blob_dir is not None:
            label = 'upstream-old' if ref == PREVIOUS else 'upstream-new'
            p = blob_dir/label/relative
            return p.read_bytes() if p.is_file() else None
        result = subprocess.run(['git', 'show', f'{ref}:{relative}'], cwd=git_root, capture_output=True)
        return None if result.returncode else result.stdout

    if git_root is not None:
        if int(git('rev-list','--count',LATEST).strip())+30000 != VERSION:
            raise RuntimeError('Official CI version and git history count differ')
        if git('merge-base',PREVIOUS,LATEST).decode().strip() != PREVIOUS:
            raise RuntimeError('Unexpected upstream ancestry')
        paths = set(git('diff','--name-only',PREVIOUS,LATEST,'--','kernel','uapi','userspace',
                        'Cargo.toml','Cargo.lock','.github/scripts').decode().splitlines())
        if paths != expected_paths:
            raise RuntimeError('Pinned upstream core change set differs: '+repr(paths^expected_paths))
        version_name = git('describe','--tags','--always',LATEST).decode().strip()
    else:
        version_name = None

    records = []
    for item in expected:
        relative = item['path']
        p = src/relative
        ours = p.read_bytes() if p.is_file() else None
        base, new = blob(PREVIOUS,relative), blob(LATEST,relative)
        if hashlib.sha256(ours).hexdigest() != item['before_sha256']:
            raise RuntimeError('Unexpected customized baseline: '+relative)
        if hashlib.sha256(new).hexdigest() != item['upstream_sha256']:
            raise RuntimeError('Official new blob differs: '+relative)
        merged = previous.merge_bytes(ours,base,new,relative)
        if hashlib.sha256(merged).hexdigest() != item['sha256']:
            raise RuntimeError('Merged result differs from reviewed local merge: '+relative)
        p.write_bytes(merged)
        records.append(item)

    after = inventory(src)
    changed = {p for p in before.keys()|after.keys() if before.get(p)!=after.get(p)}
    if changed != expected_paths:
        raise RuntimeError('Unexpected source modifications: '+repr(changed^expected_paths))
    for name in PROTECTED:
        if previous.tree_hash(src/name) != BASELINE[name]:
            raise RuntimeError('Protected source changed: '+name)
    assert hashlib.sha256((src/'kernel/manager/stealth.c').read_bytes()).hexdigest() == 'dd2d6127025181bd6a9b4878a448529b7db47800ebdd5f2d483a9db29d6a242e'
    kbuild = (src/'kernel/Kbuild').read_text()
    assert 'KSU_PACKAGE_NAME ?= com.moksu.manager' in kbuild and CERT in kbuild
    assert 'KSU_PACKAGE_NAME=com.moksu.manager' in (src/'userspace/ksud/build.rs').read_text()
    dispatch = (src/'kernel/supercall/dispatch.c').read_text()
    for handler in ('do_moksu_stealth_get','do_moksu_stealth_set','do_lookup_symbols'):
        assert dispatch.count('static int '+handler+'(')==1,handler
    assert '.perm_check = require_load_policy_perm' in dispatch
    assert 'switch_mnt_ns(1)' in (src/'userspace/ksud/src/late_load.rs').read_text()
    js = (src/'userspace/ksud/assets/webadmin/app.js').read_bytes()
    assert hashlib.sha256(js).hexdigest()=='5e381c6fa4c65ec959051d79de0a08a20b8411dfb1434983da4563661abeed7e'
    report = {
        'release':'R7.11','baseline':'R7.10 / CI32717','core_version':VERSION,'app_version_code':VERSION,
        'previous_upstream':PREVIOUS,'upstream':LATEST,'official_ci_run':OFFICIAL_RUN,
        'official_ci_completed_at':'2026-11-28T13:57:23Z','upstream_version':version_name,
        'updated_core_files':records,'protected_tree_hashes':{k:BASELINE[k] for k in PROTECTED},
        'manager_files':364,'package':'com.moksu.manager','signer_sha256':CERT,
        'physical_device_tested':False,'ui_permissions_authentication_and_input_policy_preserved':True,
    }
    (src/'R711-core-upgrade.json').write_text(json.dumps(report,indent=2)+'\n')
    print('R711_SOURCE_VERIFIED',VERSION,len(records),flush=True)


def main(src,cfg,old):
    previous = load_previous(cfg)
    previous.main(src,cfg,old)
    subprocess.run([sys.executable,str(cfg/'moksu/r710/prepare_inputs.py'),str(src),str(cfg/'moksu/r710')],check=True)
    upgrade(src,cfg,git_root=src)


if __name__ == '__main__':
    if len(sys.argv)==5 and sys.argv[1]=='--preview':
        upgrade(Path(sys.argv[2]).resolve(strict=True),Path(sys.argv[3]).resolve(strict=True),blob_dir=Path(sys.argv[4]).resolve(strict=True))
    elif len(sys.argv)==4:
        main(*(Path(p).resolve(strict=True) for p in sys.argv[1:]))
    else:
        raise SystemExit('usage: prepare_r711.py SOURCE CONFIG OLD_FORK | --preview SOURCE CONFIG BLOB_PARENT')
