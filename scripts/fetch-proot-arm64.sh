#!/usr/bin/env bash
set -euo pipefail

# Fetches pinned Termux aarch64 PRoot binaries, verifies upstream .deb SHA-256
# digests, asserts 16 KiB (0x4000) PT_LOAD alignment for Android 15+, installs
# them into app/src/main/jniLibs/arm64-v8a/, and writes scripts/proot-binaries.sha256.

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_DIR="$REPO_ROOT/app/src/main/jniLibs/arm64-v8a"
MANIFEST="$REPO_ROOT/scripts/proot-binaries.sha256"
BASE_URL="https://packages.termux.dev/apt/termux-main"

PROOT_DEB="pool/main/p/proot/proot_5.1.107.106_aarch64.deb"
PROOT_SHA256="0ac16044ed235e085e9f18ad834ae96220ef46d60a81449b60a65aa18de7c5fa"

TALLOC_DEB="pool/main/libt/libtalloc/libtalloc_2.6.0_aarch64.deb"
TALLOC_SHA256="9e1a28ccd53d96cf3f45ee51275f006f642cada4ee551dc38a1a96d4978d753d"

SHMEM_DEB="pool/main/liba/libandroid-shmem/libandroid-shmem_0.7_aarch64.deb"
SHMEM_SHA256="0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6"

for tool in curl sha256sum dpkg-deb readelf install; do
  command -v "$tool" >/dev/null 2>&1 || { echo "Missing required tool: $tool" >&2; exit 1; }
done

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

fetch_and_extract() {
  local name="$1"
  local rel_url="$2"
  local expected_sha="$3"
  local deb_file="$TMP_DIR/${name}.deb"
  local extract_dir="$TMP_DIR/${name}"

  echo "Fetching $name from $BASE_URL/$rel_url..."
  curl -fsSL "$BASE_URL/$rel_url" -o "$deb_file"

  local actual_sha
  actual_sha="$(sha256sum "$deb_file" | awk '{print $1}')"
  if [[ "$actual_sha" != "$expected_sha" ]]; then
    echo "ERROR: SHA-256 mismatch for $name.deb" >&2
    echo "  expected: $expected_sha" >&2
    echo "  actual:   $actual_sha" >&2
    exit 1
  fi
  echo "  SHA-256 OK: $actual_sha"

  mkdir -p "$extract_dir"
  dpkg-deb -x "$deb_file" "$extract_dir"
}

check_16k_alignment() {
  local elf_path="$1"
  local bad_lines
  bad_lines="$(readelf -lW "$elf_path" | awk '/^\s*LOAD\s+/ { if ($NF != "0x4000" && $NF != "0x10000") print }')"
  if [[ -n "$bad_lines" ]]; then
    echo "ERROR: $elf_path has non-16KiB-aligned PT_LOAD segment(s):" >&2
    echo "$bad_lines" >&2
    exit 1
  fi
  local load_count
  load_count="$(readelf -lW "$elf_path" | grep -cE '^\s*LOAD\s+')"
  if [[ "$load_count" -eq 0 ]]; then
    echo "ERROR: $elf_path has no PT_LOAD segments." >&2
    exit 1
  fi
  echo "  16 KiB PT_LOAD alignment OK ($load_count segments): $(basename "$elf_path")"
}

fetch_and_extract "proot" "$PROOT_DEB" "$PROOT_SHA256"
fetch_and_extract "libtalloc" "$TALLOC_DEB" "$TALLOC_SHA256"
fetch_and_extract "libandroid-shmem" "$SHMEM_DEB" "$SHMEM_SHA256"

mkdir -p "$OUT_DIR"

# Do NOT copy loader32 (it is only 4 KiB aligned and our Alpine guest is pure aarch64).
install -m 0755 "$TMP_DIR/proot/data/data/com.termux/files/usr/bin/proot" "$OUT_DIR/libproot.so"
install -m 0755 "$TMP_DIR/proot/data/data/com.termux/files/usr/libexec/proot/loader" "$OUT_DIR/libproot_loader.so"
install -m 0755 "$TMP_DIR/libtalloc/data/data/com.termux/files/usr/lib/libtalloc.so.2.6.0" "$OUT_DIR/libtalloc.so"
install -m 0755 "$TMP_DIR/libandroid-shmem/data/data/com.termux/files/usr/lib/libandroid-shmem.so" "$OUT_DIR/libandroid-shmem.so"

echo "Checking ELF PT_LOAD alignment..."
for f in \
  "$OUT_DIR/libproot.so" \
  "$OUT_DIR/libproot_loader.so" \
  "$OUT_DIR/libtalloc.so" \
  "$OUT_DIR/libandroid-shmem.so"; do
  check_16k_alignment "$f"
done

(
  cd "$REPO_ROOT"
  sha256sum \
    "app/src/main/jniLibs/arm64-v8a/libproot.so" \
    "app/src/main/jniLibs/arm64-v8a/libproot_loader.so" \
    "app/src/main/jniLibs/arm64-v8a/libtalloc.so" \
    "app/src/main/jniLibs/arm64-v8a/libandroid-shmem.so" \
    > "$MANIFEST"
)

echo "Wrote checksum manifest: $MANIFEST"
cat "$MANIFEST"
