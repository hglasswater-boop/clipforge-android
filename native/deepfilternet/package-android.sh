#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
bash prepare.sh
rustup target add aarch64-linux-android x86_64-linux-android
cargo install cargo-ndk --version 3.5.4 --locked
root=$(cd ../.. && pwd)
out="$root/app/build/generated/deepfilternet"
mkdir -p "$out/jni" "$out/assets/third-party/deepfilternet"
# Do not modify existing FFmpegKit ABI support. AI is available on these 64-bit ABIs.
cargo ndk -t arm64-v8a -t x86_64 -p 26 -o "$out/jni" build --release
test -s "$out/jni/arm64-v8a/libclipforge_df.so"
test -s "$out/jni/x86_64/libclipforge_df.so"
cp upstream/LICENSE-MIT upstream/LICENSE-APACHE "$out/assets/third-party/deepfilternet/"
cargo metadata --format-version 1 > "$out/dependencies.json"
python3 - "$out/dependencies.json" "$out/assets/third-party/deepfilternet" <<'PYCODE'
import json, pathlib, shutil, sys
metadata = json.loads(pathlib.Path(sys.argv[1]).read_text())
dest = pathlib.Path(sys.argv[2])
lines = []
for package in sorted(metadata["packages"], key=lambda p: (p["name"],p["version"])):
    if package["name"] == "clipforge_df":
        continue
    name = package["name"] + "-" + package["version"]
    lines.append(f'{name}: {package.get("license") or "license-file: "+str(package.get("license_file"))}')
    root = pathlib.Path(package["manifest_path"]).parent
    notices = [p for p in root.iterdir() if p.is_file() and p.name.upper().startswith(("LICENSE", "LICENCE", "COPYING", "NOTICE", "COPYRIGHT", "AUTHORS"))]
    if package.get("license_file"):
        path = root / package["license_file"]
        if path.is_file() and path not in notices:
            notices.append(path)
    for path in notices:
        target = dest / name / path.name
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(path,target)
    # cesu8 includes the original Rust copyright file and source header separately.
    if package["name"] == "cesu8":
        notice = dest / name / "COPYRIGHT-SOURCE.txt"
        notice.parent.mkdir(parents=True, exist_ok=True)
        source_lines = (root / "src/lib.rs").read_text().splitlines()
        header = []
        for line in source_lines:
            if not line.startswith("//") or line.startswith("//!"):
                break
            header.append(line.removeprefix("//").lstrip())
        if not header:
            raise RuntimeError("cesu8 source copyright header missing")
        notice.write_text("\n".join(header) + "\n")
        shutil.copyfile(dest / "LICENSE-APACHE", dest / name / "LICENSE-APACHE")
# Macro crate has the shared project-level notices in matching jni-sys package.
for package in metadata["packages"]:
    if package["name"] == "jni-sys-macros":
        version = package["version"]
        target = dest / ("jni-sys-macros-" + version)
        target.mkdir(exist_ok=True)
        for notice in (dest / ("jni-sys-" + version)).glob("LICENSE*"):
            shutil.copyfile(notice, target / notice.name)
missing = [line for line in lines if not any((dest / line.split(": ", 1)[0]).glob("*"))]
if missing:
    raise RuntimeError("Missing dependency notices: " + ", ".join(missing))
(dest / "DEPENDENCIES.txt").write_text("\n".join(lines)+"\n")
PYCODE

# Keep the resolved license inventory in CI logs for distribution review.
cat "$out/assets/third-party/deepfilternet/DEPENDENCIES.txt"
