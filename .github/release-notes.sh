#!/usr/bin/env bash
# リリースできる状態かを確かめ、その版の変更点(CHANGELOG.md の節)を標準出力に出す。
# 使い方: .github/release-notes.sh [タグ]
set -euo pipefail
cd "$(dirname "$0")/.."

fail() {
  echo "リリースできません: $1" >&2
  exit 1
}

version=$(sed -n 's/^version=//p' gradle.properties)
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail "gradle.properties の version が、リリースする版の形ではありません: $version"
[[ $# -eq 0 || $1 == "v$version" ]] || fail "タグ $1 と、gradle.properties の version($version)が違います"

for expected in "java-sidedoor-core:$version\"" "/download/v$version/" "--branch v$version "; do
  grep -qF -- "$expected" docs/guide.md || fail "docs/guide.md の 1.1 と 1.2 の版が $version になっていません"
done

# 「## 0.0.0 (2026-12-27)」の次の行から、次の版の見出しの前まで。
notes=$(awk -v version="$version" '/^## / { found = ($2 == version); next } found' CHANGELOG.md)
[[ -n ${notes//[[:space:]]/} ]] || fail "CHANGELOG.md に、$version の変更点がありません"
echo "$notes"
