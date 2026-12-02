#!/bin/sh
set -eu
cd "$(dirname "$0")"
cat WoW-Forever-Portrait-arm64.apk.part00 WoW-Forever-Portrait-arm64.apk.part01 > WoW-Forever-Portrait-arm64.apk
shasum -a 256 -c SHA256SUMS.txt
