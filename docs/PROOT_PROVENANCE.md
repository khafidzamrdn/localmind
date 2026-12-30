# PRoot Binary Provenance (LocalMind Micro Runtime — Phase 1)

This document records the exact origin, version, integrity digests, runtime
library resolution, and licensing of the prebuilt ARM64 binaries bundled under
`app/src/main/jniLibs/arm64-v8a/` for LocalMind Micro Runtime.

## Why bundled under `jniLibs/arm64-v8a/`?

On Android 10–15 (`targetSdk = 35`), `applicationInfo.nativeLibraryDir` is the
only app-controlled directory where `execve()` is permitted by SELinux. Setting
`jniLibs.useLegacyPackaging = true` and `android:extractNativeLibs="true"`
ensures Android extracts these files into `nativeLibraryDir`. Guest Alpine
binaries (`busybox`, `bash`, `apk`, `git`, `python3`, `node`) are then mapped
by PRoot's user-space ELF loader (`libproot_loader.so`).

## Bundled Files & Upstream Packages

Base repository: `https://packages.termux.dev/apt/termux-main/`

| Bundled File | Upstream Termux Package | Version | Extracted Path Inside `.deb` | Upstream `.deb` SHA-256 |
| --- | --- | --- | --- | --- |
| `libproot.so` | `proot` | `5.1.107.106` | `data/data/com.termux/files/usr/bin/proot` | `0ac16044ed235e085e9f18ad834ae96220ef46d60a81449b60a65aa18de7c5fa` |
| `libproot_loader.so` | `proot` | `5.1.107.106` | `data/data/com.termux/files/usr/libexec/proot/loader` | same as above |
| `libtalloc.so` | `libtalloc` | `2.6.0` | `data/data/com.termux/files/usr/lib/libtalloc.so.2.6.0` | `9e1a28ccd53d96cf3f45ee51275f006f642cada4ee551dc38a1a96d4978d753d` |
| `libandroid-shmem.so` | `libandroid-shmem` | `0.7` | `data/data/com.termux/files/usr/lib/libandroid-shmem.so` | `0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6` |

Notes:
- **ABI:** `arm64-v8a` only (matches `android.defaultConfig.ndk.abiFilters`).
- **Toolchain & Page Alignment:** Built by Termux for Android bionic (`minSdk 24`). Every `PT_LOAD` segment in all four bundled ELF files is 16 KiB aligned (`0x4000`) for Android 15+ compatibility.
- **`loader32` omitted:** `libexec/proot/loader32` is intentionally excluded because it is 4 KiB aligned (`0x1000`) and the Alpine guest rootfs is pure 64-bit `aarch64`.

## Integrity Verification

Exact SHA-256 digests of the four extracted `.so` files are pinned in
`scripts/proot-binaries.sha256` and verified on every CI build:

```bash
sha256sum -c scripts/proot-binaries.sha256
```

To re-fetch and re-verify from upstream:

```bash
./scripts/fetch-proot-arm64.sh
```

## Runtime Library Resolution

`libproot.so` declares `DT_NEEDED` entries for `libtalloc.so.2`,
`libandroid-shmem.so`, and Android's `libc.so`. Because Android packaging
requires files in `jniLibs/` to end in `.so`, `libtalloc.so.2.6.0` is packaged
as `libtalloc.so`. Before running PRoot, `ProotRunner` maintains a symlink:

```
<filesDir>/runtime/lib/libtalloc.so.2 -> <nativeLibraryDir>/libtalloc.so
```

This symlink is checked and refreshed on every run because Android changes the
`nativeLibraryDir` path when the APK is updated. The host PRoot process runs
with:

- `LD_LIBRARY_PATH=<filesDir>/runtime/lib:<nativeLibraryDir>`
- `PROOT_LOADER=<nativeLibraryDir>/libproot_loader.so`
- `PROOT_TMP_DIR=<filesDir>/runtime/proot-tmp`

Inside the guest command invocation, `/usr/bin/env -i` clears the host
environment so Android's bionic `LD_LIBRARY_PATH` and `PROOT_*` variables never
leak into Alpine's musl dynamic linker.

## Licensing

- **proot** — GPL-2.0+ (`https://github.com/termux/proot`, `https://github.com/proot-me/proot`).
- **talloc** — LGPL-3.0 (`https://talloc.samba.org/`, `https://www.samba.org/ftp/talloc/`). Dynamically linked.
- **libandroid-shmem** — MIT / BSD (`https://github.com/termux/libandroid-shmem`).
- **Alpine Linux minirootfs** (downloaded on-demand, not bundled in APK) — various open-source licenses (`https://alpinelinux.org/`).
