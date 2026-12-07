# AuraPlayer native engine: Oboe (vendored, ./oboe) + the Aura core / JNI bridge (./aura).
cmake_minimum_required(VERSION 3.22.1)
project(aura_native LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# Oboe: builds the static library target "oboe". Release builds use -Ofast inside Oboe's own file; the Aura code below is
# kept at plain -O3 (no -ffast-math), so the EQ and the limiter behave deterministically.
add_subdirectory(oboe oboe-build)

add_library(aura_native SHARED
    aura/aura_engine.cpp
    aura/aura_jni.cpp)

target_include_directories(aura_native PRIVATE aura)
target_compile_options(aura_native PRIVATE -O3 -Wall -Wextra -fvisibility=hidden)
# 16 KB page size support (Android 15+ devices with 16 KB pages) and dead-code removal
target_link_options(aura_native PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections)
target_link_libraries(aura_native PRIVATE oboe log)
