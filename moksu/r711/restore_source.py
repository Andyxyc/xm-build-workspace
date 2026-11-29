#!/usr/bin/env python3
"""Restore the verified source snapshot, retaining only the pinned upstream .git."""
import hashlib
import json
import shutil
import subprocess
import sys
import tarfile
from pathlib import Path, PurePosixPath

COMMIT = "339c2ac700e71ed2f33067dab137fc5a74b56725"
MANAGER_TREE = "9f84aa096280e6846a9d7f24a4d87f318f6c6603cf89af80af225a420da3b5d1"


def main():
    root = Path(sys.argv[1]).resolve(strict=True)
    archive = Path(sys.argv[2]).resolve(strict=True)
    report = Path(sys.argv[3])
    assert root.name == "source" and (root / ".git").is_dir(), root
    head = subprocess.check_output(["git", "-C", str(root), "rev-parse", "HEAD"], text=True).strip()
    count = subprocess.check_output(["git", "-C", str(root), "rev-list", "--count", "HEAD"], text=True).strip()
    assert head == COMMIT and count == "2741", (head, count)
    with tarfile.open(archive, "r:gz") as src:
        for item in src.getmembers():
            path = PurePosixPath(item.name)
            assert not path.is_absolute() and ".." not in path.parts and ".git" not in path.parts, item.name
            assert item.isfile() or item.isdir() or item.issym() or item.islnk(), item.name
            if item.issym() or item.islnk():
                target = (root / path.parent / item.linkname).resolve()
                assert target == root or root in target.parents, (item.name, item.linkname)
    for child in root.iterdir():
        if child.name == ".git":
            continue
        if child.is_dir() and not child.is_symlink():
            shutil.rmtree(child)
        else:
            child.unlink()
    subprocess.run(["tar", "--no-same-owner", "-xzf", str(archive), "-C", str(root)], check=True)
    manager = root / "manager"
    digest = hashlib.sha256()
    files = 0
    for path in sorted(manager.rglob("*")):
        if not path.is_file() or "__pycache__" in path.parts or path.suffix == ".pyc":
            continue
        digest.update(path.relative_to(manager).as_posix().encode() + b"\0" + hashlib.sha256(path.read_bytes()).digest())
        files += 1
    assert digest.hexdigest() == MANAGER_TREE, digest.hexdigest()
    report.parent.mkdir(parents=True, exist_ok=True)
    report.write_text(json.dumps({"upstream_commit": head, "upstream_commit_count": int(count), "core_version": 32741, "manager_sha256_tree": digest.hexdigest(), "manager_files": files, "manager_byte_identical_to_R7_10": True}, indent=2) + "\n")
    print("R711_SOURCE_RESTORE_VERIFIED", head, files)


if __name__ == "__main__":
    main()
