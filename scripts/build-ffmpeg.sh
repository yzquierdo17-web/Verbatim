#!/usr/bin/env bash
# Builds an audio-only, LGPL FFmpeg as static libraries for Verbatim's import decoder.
#
#   scripts/build-ffmpeg.sh arm64-v8a armeabi-v7a x86_64   # Android ABIs (needs ANDROID_NDK_HOME)
#   scripts/build-ffmpeg.sh host                           # this machine, for testing the wrapper
#
# Output: app/src/main/cpp/ffmpeg/<abi>/{include,lib}. No GPL or non-free parts are enabled.
set -euo pipefail

FFMPEG_VERSION="n7.1"
API=26
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${FFMPEG_SRC:-$ROOT/build/ffmpeg-src}"
OUT="$ROOT/app/src/main/cpp/ffmpeg"
JOBS="$(nproc 2>/dev/null || sysctl -n hw.ncpu)"

if [ ! -f "$SRC/configure" ]; then
  git clone --depth 1 --branch "$FFMPEG_VERSION" https://github.com/FFmpeg/FFmpeg.git "$SRC"
fi

# Every audio decoder worth having for imports: lossy, lossless, speech, legacy and DSD.
DECODERS="aac,aac_fixed,aac_latm,ac3,ac3_fixed,eac3,alac,ape,atrac1,atrac3,atrac3al,atrac3p,atrac3pal,atrac9,\
cook,dca,dolby_e,dsd_lsbf,dsd_msbf,dsd_lsbf_planar,dsd_msbf_planar,flac,mlp,truehd,mp1,mp1float,mp2,mp2float,\
mp3,mp3float,mp3adu,mp3adufloat,mp3on4,mp3on4float,opus,vorbis,wavpack,wmav1,wmav2,wmapro,wmalossless,wmavoice,\
tta,tak,amrnb,amrwb,gsm,gsm_ms,g723_1,g729,qdm2,qdmc,ra_144,ra_288,ralf,sipr,mpc7,mpc8,shorten,mace3,mace6,\
nellymoser,truespeech,sbc,aptx,aptx_hd,ilbc,speex,evrc,qcelp,interplay_dpcm,derf_dpcm,sol_dpcm,xan_dpcm,\
comfortnoise,metasound,on2avc,hca,xma1,xma2,pcm_*,adpcm_*"

DEMUXERS="aac,ac3,eac3,aiff,amr,amrnb,amrwb,ape,asf,au,caf,dts,dtshd,flac,matroska,mov,mp3,mpc,mpc8,ogg,tak,\
truehd,mlp,tta,voc,w64,wav,wv,xwma,dsf,iff,rm,mpegts,mpegps,flv,avi,loas,gsm,sox,sbc,aptx,aptx_hd,ilbc,\
g722,g723_1,g729,codec2,daud,shorten,nsp,xa,mca,hca,s337m,sol,qcp,rso,act,oma,epaf,pvf,ircam,mtaf,\
sdns,fsb,ads,boa,dfpwm,lc3,rka,wady,wavarc,osq,qoa,bonk,apm,laf,kvag,svs,vag,ast,brstm,bfstm,dts,\
pcm_*,mpjpeg,webm_dash_manifest"

PARSERS="aac,aac_latm,ac3,amr,cook,dca,dolby_e,flac,gsm,mlp,mpegaudio,opus,sipr,tak,vorbis,xma,ftr,sbc"

COMMON=(
  --disable-everything --disable-autodetect --disable-programs --disable-doc --disable-debug
  --disable-avdevice --disable-avfilter --disable-swscale --disable-network
  --enable-static --disable-shared --enable-pic
  --enable-avformat --enable-avcodec --enable-swresample
  --enable-protocol=file
  "--enable-decoder=$DECODERS" "--enable-demuxer=$DEMUXERS" "--enable-parser=$PARSERS"
)

build() {
  local abi="$1"; shift
  local dest="$OUT/$abi"
  local work="$ROOT/build/ffmpeg-$abi"
  rm -rf "$work" && mkdir -p "$work"
  echo "=== FFmpeg $FFMPEG_VERSION for $abi"
  (cd "$work" && "$SRC/configure" --prefix="$dest" "${COMMON[@]}" "$@" > configure.log 2>&1) \
    || { tail -40 "$work/configure.log"; tail -40 "$work/ffbuild/config.log" 2>/dev/null; exit 1; }
  make -C "$work" -j"$JOBS" > "$work/make.log" 2>&1 || { tail -60 "$work/make.log"; exit 1; }
  rm -rf "$dest" && make -C "$work" install > /dev/null
  rm -rf "$dest/share" "$dest/lib/pkgconfig"
  echo "    $(du -sh "$dest/lib" | cut -f1) of static libraries in $dest"
}

for abi in "$@"; do
  if [ "$abi" = host ]; then
    build host --disable-x86asm
    continue
  fi
  : "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the NDK}"
  TC="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$(uname -s | tr A-Z a-z)-x86_64"
  case "$abi" in
    arm64-v8a)   arch=aarch64; cpu=armv8-a; triple=aarch64-linux-android; extra=(--enable-neon) ;;
    armeabi-v7a) arch=arm;     cpu=armv7-a; triple=armv7a-linux-androideabi; extra=(--enable-neon --enable-thumb) ;;
    x86_64)      arch=x86_64;  cpu=x86-64;  triple=x86_64-linux-android; extra=(--disable-x86asm) ;;
    *) echo "Unknown ABI $abi"; exit 1 ;;
  esac
  build "$abi" --enable-cross-compile --target-os=android --arch="$arch" --cpu="$cpu" \
    --cc="$TC/bin/${triple}${API}-clang" --cxx="$TC/bin/${triple}${API}-clang++" \
    --nm="$TC/bin/llvm-nm" --ar="$TC/bin/llvm-ar" --ranlib="$TC/bin/llvm-ranlib" --strip="$TC/bin/llvm-strip" \
    --sysroot="$TC/sysroot" --extra-cflags="-O2 -fPIC" --extra-ldflags="-Wl,-z,max-page-size=16384" "${extra[@]}"
done
