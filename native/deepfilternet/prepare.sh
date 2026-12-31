#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
url=$(sed -n 's/^git = "\(.*\)"$/\1/p' Cargo.toml)
rev=$(sed -n 's/^rev = "\(.*\)"$/\1/p' Cargo.toml)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
git init --quiet "$tmp"
git -C "$tmp" fetch --depth=1 "$url" "$rev"
test "$(git -C "$tmp" rev-parse FETCH_HEAD)" = "$rev"
mkdir -p upstream
git -C "$tmp" archive "$rev" libDF models/DeepFilterNet3_onnx.tar.gz LICENSE-MIT LICENSE-APACHE README.md | tar -x -C upstream
gzip -t upstream/models/DeepFilterNet3_onnx.tar.gz
file=upstream/libDF/src/tract.rs
test "$(git hash-object "$file")" = 38ac4459bca7bd33eb8cddbc917fb896cda136a6
# ClipForge modification: never skip advancing lookahead on quiet or zero hops.
sed '507,514c\
        let max_a = noisy.iter().fold(0f32, |peak, x| peak.max(x.abs()));
' "$file" > "$tmp/tract.rs"
mv "$tmp/tract.rs" "$file"
