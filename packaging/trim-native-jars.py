#!/usr/bin/env python3
"""Trim non-target-platform native binaries from sqlite-jdbc and jna jars in a staging dir."""

import glob
import os
import sys
import zipfile

KEEP_RULES = {
    "mac-arm64": (
        ("org/sqlite/native/Mac/aarch64/",),
        ("com/sun/jna/darwin-aarch64/",),
    ),
    "mac-x64": (
        ("org/sqlite/native/Mac/x86_64/",),
        ("com/sun/jna/darwin-x86-64/",),
    ),
    "linux-x64": (
        ("org/sqlite/native/Linux/x86_64/", "org/sqlite/native/Linux-Musl/x86_64/"),
        ("com/sun/jna/linux-x86-64/",),
    ),
    "linux-arm64": (
        ("org/sqlite/native/Linux/aarch64/", "org/sqlite/native/Linux-Musl/aarch64/"),
        ("com/sun/jna/linux-aarch64/",),
    ),
}


def rewrite_jar(jar_path: str, should_keep) -> int:
    tmp_path = jar_path + ".trim.tmp"
    removed = 0
    with zipfile.ZipFile(jar_path, "r") as zin, zipfile.ZipFile(
        tmp_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6
    ) as zout:
        for info in zin.infolist():
            if not should_keep(info.filename):
                removed += 1
                continue
            zout.writestr(info, zin.read(info.filename))
    os.replace(tmp_path, jar_path)
    return removed


def main() -> int:
    if len(sys.argv) != 3 or sys.argv[2] not in KEEP_RULES:
        print(f"Usage: {sys.argv[0]} <stage-input-dir> <{'|'.join(KEEP_RULES)}>", file=sys.stderr)
        return 1

    stage_dir, arch_key = sys.argv[1], sys.argv[2]
    sqlite_prefixes, jna_prefixes = KEEP_RULES[arch_key]

    for jar_path in glob.glob(os.path.join(stage_dir, "sqlite-jdbc-*.jar")):
        removed = rewrite_jar(
            jar_path,
            lambda name: (
                not name.startswith("org/sqlite/native/")
                or name.endswith("/")
                or any(name.startswith(p) for p in sqlite_prefixes)
            ),
        )
        print(f"Trimmed {removed} non-{arch_key} native entries from {os.path.basename(jar_path)}")

    for jar_path in glob.glob(os.path.join(stage_dir, "jna-*.jar")):
        if os.path.basename(jar_path).startswith("jna-platform-"):
            continue
        removed = rewrite_jar(
            jar_path,
            lambda name: (
                "jnidispatch" not in os.path.basename(name)
                or any(name.startswith(p) for p in jna_prefixes)
            ),
        )
        print(f"Trimmed {removed} non-{arch_key} native entries from {os.path.basename(jar_path)}")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
