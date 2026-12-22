cmake_minimum_required(VERSION 3.22.1)
project(verbatim_ffmpeg C)

# Static FFmpeg built by scripts/build-ffmpeg.sh. If it's missing for an ABI, the library
# still builds (without FFmpeg) and the app falls back to Android's own decoders.
set(FF ${CMAKE_CURRENT_SOURCE_DIR}/ffmpeg/${ANDROID_ABI})

add_library(verbatim_ffmpeg SHARED vb_jni.c)
target_link_options(verbatim_ffmpeg PRIVATE "-Wl,-z,max-page-size=16384")

if(EXISTS ${FF}/lib/libavcodec.a)
    target_sources(verbatim_ffmpeg PRIVATE vb_decode.c)
    target_include_directories(verbatim_ffmpeg PRIVATE ${FF}/include)
    target_compile_definitions(verbatim_ffmpeg PRIVATE VB_HAVE_FFMPEG=1)
    target_link_libraries(verbatim_ffmpeg
        ${FF}/lib/libavformat.a ${FF}/lib/libavcodec.a ${FF}/lib/libswresample.a ${FF}/lib/libavutil.a m)
    # Keep only the JNI entry points exported; lets the linker drop unused FFmpeg code
    target_link_options(verbatim_ffmpeg PRIVATE "-Wl,--exclude-libs,ALL" "-Wl,--gc-sections")
    target_compile_options(verbatim_ffmpeg PRIVATE -ffunction-sections -fdata-sections)
else()
    message(WARNING "FFmpeg not built for ${ANDROID_ABI}; extra decoders disabled for this ABI")
endif()

target_link_libraries(verbatim_ffmpeg log)
