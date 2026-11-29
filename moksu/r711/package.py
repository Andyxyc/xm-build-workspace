#!/usr/bin/env python3
"""Assemble verified CI32741 native payloads with the tested R7.10 manager."""
import hashlib
import json
import shutil
import struct
import tarfile
import xml.etree.ElementTree as ET
import zlib
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

KMI = ("android12-5.10", "android13-5.10", "android13-5.15", "android14-5.15", "android14-6.1", "android15-6.6", "android16-6.12", "android17-6.18")
JS_SHA = "5e381c6fa4c65ec959051d79de0a08a20b8411dfb1434983da4563661abeed7e"
DEFLATE_SHA = "82546413336904adee75ed270b6298846c6f9ec6c126ed11ed79376b34055bd1"
DEFLATE_PREFIX = bytes.fromhex("ddbd79979cc591efffbf5f4551333f4fb7e8451298454c0f479635b6ee20a1ab")


def sha(data):
    return hashlib.sha256(data).hexdigest()


def is_signature(name):
    return name.startswith("META-INF/") and name.lower().endswith((".rsa", ".dsa", ".ec", ".sf"))


def main():
    out = Path("out")
    out.mkdir(exist_ok=True)
    tests = list(Path("android/unit-test-results").glob("TEST-*MokInputPresentationTest*.xml"))
    assert len(tests) == 1, tests
    suite = ET.parse(tests[0]).getroot()
    assert int(suite.attrib["tests"]) == 12, suite.attrib
    assert all(int(suite.attrib.get(k, "0")) == 0 for k in ("failures", "errors", "skipped")), suite.attrib
    with tarfile.open("input/moksu-r711-source.tar.gz", "r:gz") as archive:
        member = next(m for m in archive.getmembers() if m.name.removeprefix("./") == "userspace/ksud/assets/webadmin/app.js")
        expected_js = archive.extractfile(member).read()
    assert sha(expected_js) == JS_SHA
    updates = {
        "lib/arm64-v8a/libksud.so": (Path("native/aarch64-linux-android/ksud"), 183),
        "lib/x86_64/libksud.so": (Path("native/x86_64-linux-android/ksud"), 62),
    }
    native_report = {}
    for name, (path, machine) in updates.items():
        data = path.read_bytes()
        assert len(data) > 1000000 and data.startswith(b"\x7fELF"), path
        assert struct.unpack_from("<H", data, 18)[0] == machine, path
        assert b"32741" in data and b"com.moksu.manager" in data, path
        matches = []
        start = 0
        while True:
            offset = data.find(DEFLATE_PREFIX, start)
            if offset < 0:
                break
            compressed = data[offset:offset + 25495]
            if sha(compressed) == DEFLATE_SHA:
                decoder = zlib.decompressobj(-15)
                restored = decoder.decompress(compressed, len(expected_js) + 1)
                if decoder.eof and not decoder.unused_data and not decoder.unconsumed_tail and restored == expected_js:
                    matches.append(offset)
            start = offset + 1
        assert len(matches) == 1, (path, "expected exactly one byte-verified embedded R7.10 web asset", matches)
        assert b'field.style.webkitTextSecurity="disc"' in expected_js and b'field.type="password"' not in expected_js
        native_report[name] = {"sha256": sha(data), "size": len(data), "elf_machine": machine, "web_asset_offset": matches[0], "web_js_sha256": JS_SHA, "web_compressed_sha256": DEFLATE_SHA, "web_source_byte_identical": True}
    kernel_report = {}
    for arch, machine in (("aarch64", 183), ("x86_64", 62)):
        actual = set(p.name for p in Path("lkms", arch).glob("*_kernelsu.ko"))
        assert actual == {f"{k}_kernelsu.ko" for k in KMI}, (arch, actual)
        for kmi in KMI:
            path = Path("lkms", arch, f"{kmi}_kernelsu.ko")
            data = path.read_bytes()
            assert data.startswith(b"\x7fELF") and struct.unpack_from("<H", data, 18)[0] == machine, path
            assert b"com.moksu.manager" in data and b"ksu_stealth_is_enabled" in data, path
            dest = out / "raw-kmi" / arch / path.name
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(path, dest)
            kernel_report[f"{arch}/{path.name}"] = {"sha256": sha(data), "size": len(data), "elf_machine": machine}
    for triple, machine in (("aarch64-linux-android", 183), ("x86_64-linux-android", 62)):
        path = Path("native", triple, "ksuinit")
        data = path.read_bytes()
        assert data.startswith(b"\x7fELF") and struct.unpack_from("<H", data, 18)[0] == machine, path
        target = out / "native" / triple
        target.mkdir(parents=True, exist_ok=True)
        shutil.copy2(path, target / "ksuinit")
    with ZipFile("android/manager-raw-unsigned.apk") as src, ZipFile(out / "merged-unaligned.apk", "w") as dst:
        assert src.testzip() is None and len(src.namelist()) == len(set(src.namelist()))
        for info in src.infolist():
            if info.filename in updates or is_signature(info.filename):
                continue
            dst.writestr(info, src.read(info.filename))
        for name, (path, _) in updates.items():
            info = ZipInfo(name)
            info.compress_type = ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            dst.writestr(info, path.read_bytes())
    preserved = 0
    with ZipFile(out / "merged-unaligned.apk") as check, ZipFile("android/manager-raw-unsigned.apk") as original:
        assert check.testzip() is None and len(check.namelist()) == len(set(check.namelist()))
        assert check.getinfo("resources.arsc").compress_type == 0
        for name in original.namelist():
            if name in updates or is_signature(name):
                continue
            assert check.read(name) == original.read(name), name
            preserved += 1
    for name in ("R711-core-upgrade.json", "R711-baseline-check.json", "R710-input-checks.json", "R711-toolchain-compat.json", "moksu-r711-source.tar.gz", "moksu-r711-build-config.tar.gz", "build-config-commit.txt"):
        shutil.copy2(Path("input", name), out / name)
    shutil.copytree("android/unit-test-results", out / "unit-test-results", dirs_exist_ok=True)
    shutil.copy2("android/source-restore.json", out / "manager-source-verification.json")
    for srcdir in ("input", "android", "native"):
        for path in Path(srcdir).glob("*.log"):
            dest = out / "logs" / srcdir / path.name
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(path, dest)
    shutil.copytree("lkms/logs", out / "logs" / "kernel", dirs_exist_ok=True)
    for name in ("native-validation.json", "embedded-build-inputs.json", "native-source-restore.json"):
        shutil.copy2(Path("native", name), out / name)
    (out / "embedded-web-validation.json").write_text(json.dumps(native_report, indent=2) + "\n")
    (out / "kernel-modules.json").write_text(json.dumps(kernel_report, indent=2) + "\n")
    (out / "native-sha256.json").write_text(json.dumps({k: v["sha256"] for k, v in native_report.items()}, indent=2) + "\n")
    (out / "package-verification.json").write_text(json.dumps({"core_version": 32741, "app_version": 32741, "upstream_commit": "339c2ac700e71ed2f33067dab137fc5a74b56725", "input_unit_tests": 12, "input_failures": 0, "kernel_modules": 16, "unchanged_manager_zip_entries": preserved, "native_payloads_replaced": list(updates), "unsigned_candidate": True, "device_tested": False}, indent=2) + "\n")
    print("R711_PACKAGE_VERIFIED", len(kernel_report), "kernel modules;", preserved, "manager entries preserved")


if __name__ == "__main__":
    main()
