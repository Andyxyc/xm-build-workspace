#!/usr/bin/env python3
"""Apply the reviewed R7.12 manager patch to the byte-pinned R7.11 source."""
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys

BASELINE_SOURCE_SHA = "6517fe937c4207e6f74c1d69e2c6f8c1180c5a0c5eb70400ef5b43a35b04007f"
UPSTREAM = "339c2ac700e71ed2f33067dab137fc5a74b56725"


def require(condition, detail):
    if not condition:
        raise RuntimeError(str(detail))


def sha(data):
    return hashlib.sha256(data).hexdigest()


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8"))


def inventory(root):
    result = {}
    for path in sorted(root.rglob("*")):
        relative = path.relative_to(root)
        if ".git" in relative.parts:
            continue
        name = relative.as_posix()
        if path.is_symlink():
            result[name] = {"kind": "symlink", "target": os.readlink(path)}
        elif path.is_file():
            data = path.read_bytes()
            result[name] = {"kind": "file", "sha256": sha(data), "size_bytes": len(data),
                            "executable": bool(path.stat().st_mode & 0o111)}
        else:
            require(path.is_dir(), "Unexpected source object: " + name)
    return result


def inventory_digest(items):
    return sha(json.dumps(items, sort_keys=True, separators=(",", ":")).encode())


def verify_baseline(baseline, manifest):
    require(manifest["run_id"] == 46243438086, "Wrong baseline build")
    actual = {p.relative_to(baseline).as_posix() for p in baseline.rglob("*") if p.is_file()}
    require(actual == set(manifest["files"]), "Baseline artifact file set differs")
    for name, expected in manifest["files"].items():
        path = baseline / name
        data = path.read_bytes()
        require(len(data) == expected["size_bytes"] and sha(data) == expected["sha256"],
                "Baseline artifact hash mismatch: " + name)


def validate_changes(changes, before):
    require(changes["schema"] == 1, "Unsupported change manifest")
    require(changes["baseline_source_sha256"] == BASELINE_SOURCE_SHA, "Wrong source baseline")
    entries = changes["changed_files"]
    require(entries and len({e["path"] for e in entries}) == len(entries), "Empty or duplicate change set")
    for entry in entries:
        name = entry["path"]
        path = PurePosixPath(name)
        require(not path.is_absolute() and ".." not in path.parts and ".git" not in path.parts,
                "Unsafe changed path: " + name)
        require(name.startswith("manager/app/src/"), "R7.12 patch exceeds reviewed manager scope: " + name)
        for field in ("before_sha256", "after_sha256"):
            value = entry[field]
            require(value is None or re.fullmatch("[0-9a-f]{64}", value), "Invalid digest: " + name)
        prior = before.get(name)
        if entry["before_sha256"] is None:
            require(prior is None, "New file already exists: " + name)
        else:
            require(prior is not None and prior["kind"] == "file" and
                    prior["sha256"] == entry["before_sha256"], "Patch input differs: " + name)
    suites = changes["required_test_suites"]
    require(isinstance(suites, list) and len(suites) >= 3 and len(set(suites)) == len(suites),
            "Require input, persistence and hidden-state test suites")
    require("me.weishu.kernelsu.mok.MokInputPresentationTest" in suites, "Missing original input tests")
    require(all(re.fullmatch(r"me\.weishu\.kernelsu\.mok\.[A-Za-z0-9_]+Test", name)
                for name in suites), "Invalid test suite name")


def main():
    require(len(sys.argv) == 5, "Usage: prepare.py SOURCE CONFIG BASELINE OUTPUT")
    source, config, baseline, out = (Path(arg).resolve() for arg in sys.argv[1:])
    out.mkdir(parents=True, exist_ok=True)
    changes = read_json(config / "moksu/r712/expected-changes.json")
    manifest = read_json(config / "moksu/r712/baseline-manifest.json")
    verify_baseline(baseline, manifest)
    archive = baseline / "moksu-r711-source.tar.gz"
    require(sha(archive.read_bytes()) == BASELINE_SOURCE_SHA, "R7.11 source tar hash differs")
    patch = config / "moksu/r712/persistence.patch"
    require(sha(patch.read_bytes()) == changes["patch_sha256"], "Patch hash differs")
    subprocess.run([sys.executable, str(config / "moksu/r711/restore_source.py"), str(source),
                    str(archive), str(out / "R711-baseline-restoration.json")], check=True)
    before = inventory(source)
    validate_changes(changes, before)
    subprocess.run(["git", "apply", "--check", str(patch)], cwd=source, check=True)
    subprocess.run(["git", "apply", str(patch)], cwd=source, check=True)
    after = inventory(source)
    actual_changes = {name for name in set(before) | set(after) if before.get(name) != after.get(name)}
    require(actual_changes == {entry["path"] for entry in changes["changed_files"]},
            {"unexpected_changes": sorted(actual_changes - {e["path"] for e in changes["changed_files"]}),
             "missing_changes": sorted({e["path"] for e in changes["changed_files"]} - actual_changes)})
    for entry in changes["changed_files"]:
        current = after.get(entry["path"])
        if entry["after_sha256"] is None:
            require(current is None, "Expected deletion did not happen: " + entry["path"])
        else:
            require(current is not None and current["kind"] == "file" and
                    current["sha256"] == entry["after_sha256"], "Patch output differs: " + entry["path"])
    report = {"schema": 1, "release": "R7.12", "core_version": 32741,
              "app_version_code": 32742, "app_version_name": "3.3.1-CI32741-R7.12",
              "baseline_run": 46243438086, "upstream_commit": UPSTREAM,
              "baseline_source_sha256": BASELINE_SOURCE_SHA, "patch_sha256": changes["patch_sha256"],
              "source_before_inventory_sha256": inventory_digest(before),
              "source_after_inventory_sha256": inventory_digest(after),
              "files_before": len(before), "files_after": len(after),
              "changed_files": changes["changed_files"], "required_test_suites": changes["required_test_suites"],
              "all_unlisted_source_unchanged": True, "kernel_source_unchanged": True,
              "userspace_source_unchanged": True, "manifest_source_unchanged": True,
              "card_allowlist_unchanged": "manager/app/src/main/java/me/weishu/kernelsu/mok/CardHashes.java" not in actual_changes,
              "native_rebuilt": False, "kernel_rebuilt": False, "device_tested": False}
    require(report["card_allowlist_unchanged"], "Card allowlist must not change")
    require("manager/app/src/main/AndroidManifest.xml" not in actual_changes, "Manifest must not change")
    (out / "R712-source-change-report.json").write_text(json.dumps(report, indent=2) + "\n")
    print("R712_SOURCE_CHANGE_VERIFIED", len(actual_changes), "manager files; all other source unchanged")


if __name__ == "__main__":
    main()
