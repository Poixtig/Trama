#!/usr/bin/env python3
"""Cross-compile core-go (Hongguo-only edition) into Android jniLibs/libtrama_core.so."""

import argparse
import os
import platform
import shutil
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CORE_GO_DIR = ROOT / "core-go"
JNI_LIBS_DIR = ROOT / "app" / "src" / "main" / "jniLibs"

ABI_MAP = {
    "armeabi-v7a": ("arm", "armv7a-linux-androideabi26-clang"),
    "arm64-v8a": ("arm64", "aarch64-linux-android26-clang"),
    "x86_64": ("amd64", "x86_64-linux-android26-clang"),
}


def find_ndk_dir() -> Path:
    explicit = os.environ.get("ANDROID_NDK_HOME") or os.environ.get("ANDROID_NDK_ROOT")
    if explicit and Path(explicit).is_dir():
        return Path(explicit)
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk:
        raise SystemExit("ANDROID_HOME or ANDROID_NDK_HOME must be set.")
    ndk_root = Path(sdk) / "ndk"
    if not ndk_root.is_dir():
        raise SystemExit(f"NDK directory not found under {ndk_root}")
    versions = sorted([p for p in ndk_root.iterdir() if p.is_dir()], reverse=True)
    if not versions:
        raise SystemExit(f"No NDK versions installed under {ndk_root}")
    return versions[0]


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--abi",
        action="append",
        choices=list(ABI_MAP.keys()),
        help="Target Android ABI(s). Defaults to armeabi-v7a.",
    )
    args = parser.parse_args()
    abis = args.abi or ["armeabi-v7a"]

    go_bin = shutil.which("go")
    if not go_bin:
        raise SystemExit("Go 1.24.1+ is required in PATH.")

    ndk = find_ndk_dir()
    host_tag = {
        "Linux": "linux-x86_64",
        "Darwin": "darwin-x86_64",
        "Windows": "windows-x86_64",
    }[platform.system()]
    toolchain_bin = ndk / "toolchains" / "llvm" / "prebuilt" / host_tag / "bin"

    ldflags = "-s -w -X duanjuapp/native/core.buildEdition=hongguo"
    for abi in abis:
        goarch, clang_name = ABI_MAP[abi]
        suffix = ".cmd" if platform.system() == "Windows" else ""
        cc = toolchain_bin / f"{clang_name}{suffix}"
        if not cc.exists():
            raise SystemExit(f"NDK clang not found: {cc}")

        out_so = JNI_LIBS_DIR / abi / "libtrama_core.so"
        out_so.parent.mkdir(parents=True, exist_ok=True)

        env = os.environ.copy()
        env.update(
            {
                "CGO_ENABLED": "1",
                "GOOS": "android",
                "GOARCH": goarch,
                "CC": str(cc),
                "CGO_LDFLAGS": "-Wl,-z,max-page-size=16384",
            }
        )
        if goarch == "arm":
            env["GOARM"] = "7"

        print(f"==> Building {out_so.relative_to(ROOT)} (NDK: {ndk.name})", flush=True)
        subprocess.run(
            [
                go_bin,
                "build",
                "-trimpath",
                "-buildmode=c-shared",
                f"-ldflags={ldflags}",
                "-o",
                str(out_so),
                "./bridge",
            ],
            cwd=CORE_GO_DIR,
            env=env,
            check=True,
        )
        # Remove generated C header next to .so (JNI uses dlopen/dlsym dynamically)
        header = out_so.with_suffix(".h")
        if header.exists():
            header.unlink()


if __name__ == "__main__":
    main()
