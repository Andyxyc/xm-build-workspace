#!/usr/bin/env python3
"""Package tested R7.12 Android code with the byte-identical R7.11 native core."""
import hashlib
import json
from pathlib import Path
import shutil
import struct
import tarfile
import xml.etree.ElementTree as ET
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

NATIVE = {
    "lib/arm64-v8a/libksud.so": (183, "d7ef616947366645231adee4faf65b6417187eeb61ea819a06fd18e47abe4c03"),
    "lib/x86_64/libksud.so": (62, "f09727413efecf2cc7c497054f37275136e7c756a83f148219a4884821b76c0c"),
}
KMI = ("android12-5.10", "android13-5.10", "android13-5.15", "android14-5.15",
       "android14-6.1", "android15-6.6", "android16-6.12", "android17-6.18")
BASELINE_REPORTS = (
    "R710-input-checks.json", "R711-baseline-check.json", "R711-core-upgrade.json",
    "R711-toolchain-compat.json", "embedded-build-inputs.json", "embedded-web-validation.json",
    "kernel-modules.json", "lint-compat-hashes.json", "native-sha256.json", "native-validation.json",
    "native-source-restore.json", "manager-source-verification.json", "revalidation-provenance.json",
    "revalidation-source-restore.json", "source-build-config-commit.txt", "build-config-commit.txt",
    "final-build-config-commit.txt", "rust-lint-compat.patch",
)


def require(condition, detail):
    if not condition:
        raise RuntimeError(str(detail))


def sha(data):
    return hashlib.sha256(data).hexdigest()


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8"))


def json_write(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2) + "\n")


def elf(data, machine, name):
    require(len(data) >= 64 and data[:6] == b"\x7fELF\x02\x01" and
            struct.unpack_from("<H", data, 18)[0] == machine, "Invalid ELF: " + name)


def archive_entries(path):
    entries = {}
    with tarfile.open(path, "r:gz") as archive:
        for member in archive.getmembers():
            if member.isdir():
                continue
            name = member.name.removeprefix("./")
            require(name not in entries, "Duplicate source archive entry: " + name)
            if member.issym():
                entries[name] = {"kind": "symlink", "target": member.linkname}
            else:
                require(member.isfile(), "Unexpected source object: " + name)
                data = archive.extractfile(member).read()
                entries[name] = {"kind": "file", "sha256": sha(data), "size_bytes": len(data),
                                 "executable": bool(member.mode & 0o111)}
    return entries


def verify_source(baseline, out, changes):
    before = archive_entries(baseline / "moksu-r711-source.tar.gz")
    after = archive_entries(out / "moksu-r712-source.tar.gz")
    actual = {name for name in set(before) | set(after) if before.get(name) != after.get(name)}
    require(actual == {entry["path"] for entry in changes["changed_files"]}, "Packaged source exceeds change list")
    for entry in changes["changed_files"]:
        for column, inventory in (("before_sha256", before), ("after_sha256", after)):
            expected = entry[column]
            value = inventory.get(entry["path"])
            require((expected is None and value is None) or (value is not None and
                    value["kind"] == "file" and value["sha256"] == expected),
                    "Packaged source mismatch: " + entry["path"])
    return {"baseline_source_sha256": sha((baseline / "moksu-r711-source.tar.gz").read_bytes()),
            "source_sha256": sha((out / "moksu-r712-source.tar.gz").read_bytes()),
            "changed_files": len(actual), "all_unlisted_source_unchanged": True}


def verify_tests(tests_dir, required):
    reports = sorted(tests_dir.glob("TEST-*.xml"))
    require(reports, "No Android unit test reports")
    suites = {}
    totals = dict.fromkeys(("tests", "failures", "errors", "skipped"), 0)
    for report in reports:
        suite = ET.parse(report).getroot()
        name = suite.attrib["name"]
        require(name.startswith("me.weishu.kernelsu.mok.") and name not in suites, "Wrong or duplicate suite: " + name)
        counts = {key: int(suite.attrib.get(key, "0")) for key in totals}
        require(counts["tests"] > 0 and all(counts[key] == 0 for key in ("failures", "errors", "skipped")),
                {"suite": name, "counts": counts})
        require(len(suite.findall("testcase")) == counts["tests"] and not suite.findall(".//failure") and
                not suite.findall(".//error") and not suite.findall(".//skipped"), "Test XML counts disagree: " + name)
        suites[name] = counts
        for key in totals:
            totals[key] += counts[key]
    require(set(required).issubset(suites), {"missing_required_suites": sorted(set(required) - set(suites))})
    require(suites["me.weishu.kernelsu.mok.MokInputPresentationTest"]["tests"] == 12,
            "Original input presentation suite must still run all 12 tests")
    require(totals["tests"] > 12, "New persistence and hidden-state tests did not run")
    return {"suites": suites, "totals": totals, "required_suites": required,
            "all_required_suites_present": True, "device_tested": False}


def is_signature(name):
    return name.startswith("META-INF/") and name.lower().endswith((".rsa", ".dsa", ".ec", ".sf"))


def main():
    baseline, android, out = Path("baseline"), Path("android"), Path("out")
    changes = read_json(Path("config/moksu/r712/expected-changes.json"))
    baseline_manifest = read_json(Path("config/moksu/r712/baseline-manifest.json"))
    source_report = verify_source(baseline, out, changes)
    tests = verify_tests(android / "unit-test-results", changes["required_test_suites"])
    raw_apk = android / "manager-raw-unsigned.apk"
    base_apk = baseline / "moksu-KSU32741-R7.11-UNSIGNED.apk"
    require(sha(base_apk.read_bytes()) == baseline_manifest["files"][base_apk.name]["sha256"],
            "Baseline APK changed during the build")
    payloads, native_report = {}, {}
    with ZipFile(base_apk) as original:
        require(original.testzip() is None, "Baseline APK has a CRC error")
        for name, (machine, expected_hash) in NATIVE.items():
            data = original.read(name)
            elf(data, machine, name)
            require(sha(data) == expected_hash, "Baseline daemon differs: " + name)
            payloads[name] = data
            native_report[name] = {"size_bytes": len(data), "sha256": expected_hash, "elf_machine": machine,
                                   "reused_byte_identical_from_R711": True, "build_run": 46243438086}
    preserved = 0
    with ZipFile(raw_apk) as src, ZipFile(out / "merged-unaligned.apk", "w") as dst:
        require(src.testzip() is None and len(src.namelist()) == len(set(src.namelist())), "Invalid Android APK")
        for info in src.infolist():
            if info.filename in payloads or is_signature(info.filename):
                continue
            dst.writestr(info, src.read(info.filename))
        for name, data in payloads.items():
            info = ZipInfo(name)
            info.compress_type = ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            dst.writestr(info, data)
    with ZipFile(out / "merged-unaligned.apk") as final, ZipFile(raw_apk) as raw:
        require(final.testzip() is None and len(final.namelist()) == len(set(final.namelist())), "Merged APK invalid")
        require(final.getinfo("resources.arsc").compress_type == 0, "resources.arsc was compressed")
        for name in raw.namelist():
            if name in payloads or is_signature(name):
                continue
            require(final.read(name) == raw.read(name), "Manager ZIP payload changed: " + name)
            preserved += 1
        for name, data in payloads.items():
            require(final.read(name) == data, "Reused native payload differs: " + name)
    expected_ko = {f"{arch}/{kmi}_kernelsu.ko" for arch in ("aarch64", "x86_64") for kmi in KMI}
    actual_ko = {p.relative_to(baseline / "raw-kmi").as_posix() for p in (baseline / "raw-kmi").rglob("*.ko")}
    require(actual_ko == expected_ko, "Incomplete baseline KMI matrix")
    kernel_report = {}
    for name in sorted(expected_ko):
        relative = "raw-kmi/" + name
        data = (baseline / relative).read_bytes()
        expected = baseline_manifest["files"][relative]
        machine = 183 if name.startswith("aarch64/") else 62
        elf(data, machine, name)
        require(len(data) == expected["size_bytes"] and sha(data) == expected["sha256"], "KMI differs: " + name)
        require(b"com.moksu.manager" in data and b"ksu_stealth_is_enabled" in data, "Wrong customized KMI: " + name)
        destination = out / relative
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_bytes(data)
        kernel_report[name] = {**expected, "elf_machine": machine, "reused_byte_identical_from_R711": True,
                               "build_run": 46241852598}
    init_report = {}
    for triple, machine in (("aarch64-linux-android", 183), ("x86_64-linux-android", 62)):
        relative = f"native/{triple}/ksuinit"
        data = (baseline / relative).read_bytes()
        elf(data, machine, relative)
        expected = baseline_manifest["files"][relative]
        require(sha(data) == expected["sha256"] and len(data) == expected["size_bytes"], "ksuinit differs: " + triple)
        destination = out / relative
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_bytes(data)
        init_report[triple] = {**expected, "elf_machine": machine,
                               "reused_byte_identical_from_R711": True, "build_run": 46243438086}
    prior = out / "verification/R711"
    prior.mkdir(parents=True, exist_ok=True)
    for name in BASELINE_REPORTS:
        shutil.copy2(baseline / name, prior / name)
    shutil.copytree(baseline / "logs", out / "logs/R711", dirs_exist_ok=True)
    shutil.copytree(android / "unit-test-results", out / "unit-test-results", dirs_exist_ok=True)
    for name in ("persistence.patch", "expected-changes.json", "baseline-manifest.json"):
        shutil.copy2(Path("config/moksu/r712") / name, out / name)
    json_write(out / "R712-unit-tests.json", tests)
    json_write(out / "native-sha256.json", {name: info["sha256"] for name, info in native_report.items()})
    json_write(out / "R712-native-reuse.json", {"native_rebuilt": False, "core_version": 32741,
               "baseline_run": 46243438086, "payloads": native_report, "ksuinit": init_report, "kernel_modules": kernel_report,
               "kernel_rebuilt": False, "kernel_module_count": len(kernel_report),
               "existing_static_diagnostics_retained": "verification/R711/native-validation.json"})
    json_write(out / "R712-package-verification.json", {
        "release": "R7.12", "core_version": 32741, "app_version_code": 32742,
        "app_version_name": "3.3.1-CI32741-R7.12", "package": "com.moksu.manager",
        "upstream_commit": "339c2ac700e71ed2f33067dab137fc5a74b56725", "baseline_run": 46243438086,
        "source": source_report, "tests": tests["totals"], "kernel_module_count": len(kernel_report),
        "native_rebuilt": False, "kernel_rebuilt": False, "core_payloads_byte_identical_to_R711": True,
        "preserved_rebuilt_manager_zip_entries": preserved, "unsigned_candidate": True, "device_tested": False,
    })
    print("R712_PACKAGE_VERIFIED", tests["totals"]["tests"], "unit tests;", len(kernel_report), "original CI32741 modules")


if __name__ == "__main__":
    main()
