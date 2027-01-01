#!/usr/bin/env python3
"""Build a complete APK from a full baseline APK and a Java-only core APK.

The repository intentionally does not store the large assets and native
libraries. CI builds a core APK (dex/resources/manifest); this script keeps the
assets and lib/ entries of the installed baseline APK byte-for-byte and replaces
all other entries with the freshly built core.

Usage:
  python3 tools/merge_apk.py BASE_APK CORE_APK OUTPUT_APK [EXTRA_ASSETS_DIR]

EXTRA_ASSETS_DIR is optional. Its contents use paths relative to the APK
root (for example assets/wincomponents/foo.tzst) and replace or add entries
after the original assets/libs are copied. This lets new component packages
be shipped without replacing the baseline rootfs/libs.
"""
import os
import sys
import zipfile


def is_signature_entry(name):
    if not name.startswith("META-INF/"):
        return False
    rest = name[len("META-INF/"):]
    if "/" in rest:
        return False
    return (rest == "MANIFEST.MF" or rest.startswith("SIG-") or
            rest.endswith((".SF", ".RSA", ".DSA", ".EC")))


def write_entry(out, src, info):
    target = zipfile.ZipInfo(info.filename, info.date_time)
    target.compress_type = info.compress_type
    target.comment = info.comment
    target.extra = b""
    target.create_system = info.create_system
    target.external_attr = info.external_attr
    target.internal_attr = info.internal_attr
    out.writestr(target, src.read(info.filename))


def main():
    if len(sys.argv) not in (4, 5):
        raise SystemExit(__doc__)
    base_path, core_path, out_path = sys.argv[1:4]
    extra_dir = sys.argv[4] if len(sys.argv) == 5 else None

    overlay = {}
    if extra_dir:
        for root, dirs, files in os.walk(extra_dir):
            for name in files:
                full = os.path.join(root, name)
                arc = os.path.relpath(full, extra_dir).replace(os.sep, "/")
                overlay[arc] = full

    with zipfile.ZipFile(base_path) as base, zipfile.ZipFile(core_path) as core:
        core_entries = [info for info in core.infolist()
                        if not info.filename.startswith(("assets/", "lib/"))
                        and not is_signature_entry(info.filename)]
        kept_entries = [info for info in base.infolist()
                        if info.filename.startswith(("assets/", "lib/"))
                        and info.filename not in overlay]
        names = [info.filename for info in core_entries] + [info.filename for info in kept_entries]
        if len(names) != len(set(names)):
            raise SystemExit("duplicate entries in merged output")

        with zipfile.ZipFile(out_path, "w", compression=zipfile.ZIP_DEFLATED) as out:
            for info in core_entries:
                write_entry(out, core, info)
            for info in kept_entries:
                write_entry(out, base, info)
            for arc, full in sorted(overlay.items()):
                target = zipfile.ZipInfo(arc)
                target.compress_type = (zipfile.ZIP_STORED if arc.endswith((".tzst", ".whp", ".tar.xz", ".xz", ".png", ".jpg"))
                                        else zipfile.ZIP_DEFLATED)
                target.external_attr = 0o644 << 16
                with open(full, "rb") as f:
                    out.writestr(target, f.read())

    with zipfile.ZipFile(out_path) as merged:
        if merged.testzip() is not None:
            raise SystemExit("merged APK failed zip integrity check")
        print("wrote", out_path)
        print("entries", len(names), "assets/lib", len(kept_entries))
        print("core entries", len(core_entries))
        for required in ("AndroidManifest.xml", "classes.dex", "resources.arsc"):
            info = merged.getinfo(required)
            print(required, info.file_size, "stored" if info.compress_type == 0 else "deflated")


if __name__ == "__main__":
    main()
