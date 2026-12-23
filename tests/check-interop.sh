#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
swiftc -frontend -parse ios/Twinwave/*.swift
swiftc ios/Twinwave/Wire.swift tests/WirePeer.swift -o "$tmp/peer"
cd android
TWINWAVE_SWIFT_PEER="$tmp/peer" ./gradlew :app:testDebugUnitTest --rerun-tasks
