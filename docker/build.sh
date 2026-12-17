#!/usr/bin/env bash
set -euo pipefail

out="${1:?usage: build.sh <output_dir>}"
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
image=androsid

if [ ! -f "$root/docker/authorized_keys" ]; then
  echo "error: docker/authorized_keys not found, put your SSH public key(s) there" >&2
  exit 1
fi

docker buildx build --network host --platform linux/arm64 --load -f "$root/docker/Dockerfile" -t "$image" "$root"

tmp="$(mktemp -d)"
cid="$(docker create --platform linux/arm64 "$image")"
trap 'docker rm -f "$cid" >/dev/null; rm -rf "$tmp"' EXIT

docker export "$cid" | tar -x -C "$tmp"
mkdir -p "$out"
tar --hard-dereference -cf "$out/rootfs.tar" -C "$tmp" .
sha256sum "$out/rootfs.tar" | cut -d' ' -f1 > "$out/rootfs.sha256"
