# AuraPlayer native engine: Oboe (vendored, ./oboe) + the Aura core / JNI bridge (./aura).
cmake_minimum_required(VERSION 3.22.1)
project(aura_native LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# Oboe: builds the static library target "oboe". Release builds use -Ofast inside Oboe's own file; the Aura code below is
# kept at plain -O3 (no -ffast-math), so the EQ and the limiter behave deterministically.
add_subdirectory(oboe oboe-build)

add_library(aura_native SHARED
    aura/aura_a360_jni.cpp
    aura/aura_engine.cpp
    aura/aura_jni.cpp
    aura/aura_uac_jni.cpp
    aura/aura_usbout_jni.cpp)

target_include_directories(aura_native PRIVATE aura)
# 18.7: libmysofa (BSD-3, vendored in ./mysofa) reads a user's SOFA HRTF for AMP360
file(GLOB MYSOFA_SRC mysofa/hrtf/*.c mysofa/hdf/*.c mysofa/resampler/*.c)
add_library(mysofa STATIC ${MYSOFA_SRC})
target_include_directories(mysofa PRIVATE mysofa mysofa/hrtf)
target_compile_definitions(mysofa PRIVATE _GNU_SOURCE OUTSIDE_SPEEX RANDOM_PREFIX=mysofa FLOATING_POINT)
target_compile_options(mysofa PRIVATE -O2 -w)
target_compile_options(aura_native PRIVATE -O3 -Wall -Wextra -fvisibility=hidden)
# 16 KB page size support (Android 15+ devices with 16 KB pages) and dead-code removal
target_link_options(aura_native PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections)
target_link_libraries(aura_native PRIVATE mysofa oboe log z m)

# 14.0 JavaScript extension runtime: QuickJS-ng (MIT, vendored in ./quickjs) + a small JNI bridge. Core engine only: no quickjs-libc,
# so scripts get no file system, no os and no std module. Separate library so the audio engine above is untouched.
add_library(ampcjs SHARED
    quickjs/quickjs.c
    quickjs/libregexp.c
    quickjs/libunicode.c
    quickjs/dtoa.c
    ampcjs/ampcjs_jni.c)
target_include_directories(ampcjs PRIVATE quickjs)
target_compile_definitions(ampcjs PRIVATE _GNU_SOURCE)
target_compile_options(ampcjs PRIVATE -O2 -fvisibility=hidden -Wno-unused-parameter -Wno-sign-compare -Wno-missing-field-initializers)
set_target_properties(ampcjs PROPERTIES C_STANDARD 11)
target_link_options(ampcjs PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections)
target_link_libraries(ampcjs PRIVATE log m)

# 18.6 AMP360: AC-3 / E-AC-3 / TrueHD decoding through a minimal librempeg (GPL-3, FFmpeg fork with AC-4), built by tools/ffmpeg/build_ffmpeg.sh.
set(FF ${CMAKE_CURRENT_SOURCE_DIR}/ffmpeg/${ANDROID_ABI})
if(EXISTS ${FF}/lib/libavcodec.a)
    add_library(ampcff SHARED ampcff/ff_jni.cpp)
    target_include_directories(ampcff PRIVATE ampcff ${FF}/include)
    target_compile_options(ampcff PRIVATE -O2 -fvisibility=hidden)
    target_link_options(ampcff PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections -Wl,-Bsymbolic)
    target_link_libraries(ampcff PRIVATE ${FF}/lib/libavformat.a ${FF}/lib/libavcodec.a ${FF}/lib/libavfilter.a ${FF}/lib/libavutil.a log m)
else()
    message(FATAL_ERROR "librempeg is not built for ${ANDROID_ABI}: run tools/ffmpeg/build_ffmpeg.sh (refusing to make an APK without the Dolby-format decoders)")
endif()
