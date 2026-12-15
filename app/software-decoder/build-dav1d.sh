#!/usr/bin/env bash
set -euo pipefail

# Called by build-android.sh with the same NDK, ABI and API settings as FFmpeg.
base="$(cd -- "$(dirname -- "$0")" && pwd)"
abi="$1"; triple="$2"; tools="$3"; api="$4"; build="$5"
version=1.5.5
src="${DAV1D_SOURCE_DIR:-$base/dav1d-$version}"
if [[ ! -f "$src/meson.build" ]]; then tar -xJf "$base/dav1d-$version.tar.xz" -C "$base"; fi
src="$(cd "$src" && pwd)"
native_path() {
    case "$(uname -s)" in MSYS*|MINGW*|CYGWIN*) cygpath -am "$1";; *) printf '%s\n' "$1";; esac
}
case "$abi" in
    armeabi-v7a) family=arm; cpu=armv7-a ;;
    arm64-v8a) family=aarch64; cpu=armv8-a ;;
    x86) family=x86; cpu=i686 ;;
    x86_64) family=x86_64; cpu=x86_64 ;;
esac
mkdir -p "$build/dav1d"
root="$(cd "$build/dav1d" && pwd)"
ndk_bin="$(native_path "$tools")"
suffix=""
if [[ -f "$tools/clang.exe" ]]; then suffix=".exe"; fi
cat > "$root/android.ini" <<EOF
[binaries]
c = ['$ndk_bin/clang$suffix', '--target=$triple$api']
ar = '$ndk_bin/llvm-ar$suffix'
strip = '$ndk_bin/llvm-strip$suffix'
[host_machine]
system = 'android'
cpu_family = '$family'
cpu = '$cpu'
endian = 'little'
[properties]
needs_exe_wrapper = true
EOF
asm=true
if [[ "$abi" == x86 || ( "$abi" == x86_64 && -z "$(command -v nasm)" ) ]]; then asm=false; fi
MSYS2_ARG_CONV_EXCL="--prefix=" meson setup "$(native_path "$root/objects")" "$(native_path "$src")" --cross-file "$(native_path "$root/android.ini")" \
    --prefix=/ --libdir lib --default-library static --buildtype release \
    -Db_staticpic=true -Denable_tests=false -Denable_tools=false -Dxxhash_muxer=disabled -Denable_asm="$asm" -Dlogging=false
meson compile -C "$(native_path "$root/objects")" -j "${BUILD_JOBS:-4}"
meson install -C "$(native_path "$root/objects")" --destdir "$(native_path "$root/install")"

# Make the pkg-config metadata relocatable to the per-ABI staging prefix.
sed -i 's|^prefix=.*|prefix=${pcfiledir}/../..|' "$root/install/lib/pkgconfig/dav1d.pc"