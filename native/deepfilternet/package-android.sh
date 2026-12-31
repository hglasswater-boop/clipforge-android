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
    notices = [p for p in root.iterdir() if p.is_file() and p.name.upper().startswith(("LICENSE", "LICENCE", "COPYING", "NOTICE"))]
    if package.get("license_file"):
        path = root / package["license_file"]
        if path.is_file() and path not in notices:
            notices.append(path)
    for path in notices:
        target = dest / name / path.name
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(path,target)
(dest / "DEPENDENCIES.txt").write_text("\n".join(lines)+"\n")
PYCODE

# Keep the resolved license inventory in CI logs for distribution review.
cat "$out/assets/third-party/deepfilternet/DEPENDENCIES.txt"
