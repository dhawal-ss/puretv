#!/usr/bin/env bash
# Builds the Flatpak bundle from the jpackage app image.
# Usage: build.sh <app-image-dir> <out.flatpak>
#   app-image-dir  the folder gradle's createReleaseDistributable made, e.g.
#                  app-windows/build/compose/binaries/main-release/app/PureTV\ for\ Twitch
# Needs flatpak, flatpak-builder, and (from flathub) org.freedesktop.Platform and Sdk 24.08.
set -euo pipefail
image="$1"
out="$2"
here="$(cd "$(dirname "$0")" && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

cp "$here"/io.github.dhawal_ss.PureTV.* "$here"/puretv.sh "$work/"
# One top folder in the archive: the manifest's archive source strips it.
tar -C "$(dirname "$image")" -czf "$work/puretv-app-image.tar.gz" "$(basename "$image")"

cd "$work"
flatpak-builder --force-clean --disable-rofiles-fuse --repo=repo --default-branch=stable build io.github.dhawal_ss.PureTV.yml
flatpak build-bundle repo "$out" io.github.dhawal_ss.PureTV stable
echo "Built $out"
