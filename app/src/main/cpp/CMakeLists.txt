cmake_minimum_required(VERSION 3.22)
project(voxtranslator LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Official VoxNexus v0.1.3 engine source.
set(ENGINE_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/voxnexus-mt.cpp")

if(NOT EXISTS "${ENGINE_DIR}/tools/voxnexus-mt/voxnexus-mt.h")
    message(FATAL_ERROR
        "Official VoxNexus engine source is missing. Run the GitHub Actions workflow."
    )
endif()

# Android Gradle Plugin uses RelWithDebInfo for Release native builds.
# RelWithDebInfo is optimized (-O2) and keeps debug symbols.
if(NOT CMAKE_BUILD_TYPE STREQUAL "Release" AND
   NOT CMAKE_BUILD_TYPE STREQUAL "RelWithDebInfo")
    message(FATAL_ERROR
        "VoxNexus ARM32 requires an optimized Release build."
    )
endif()

message(STATUS "VoxNexus native build type: ${CMAKE_BUILD_TYPE}")
message(STATUS "VoxNexus Android ABI: ${ANDROID_ABI}")

# Official 32-bit Android configuration:
# one CPU backend linked into the library; no dynamic CPU variants.
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)

set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)

# IMPORTANT:
# Do not set GGML_CPU_ARM_ARCH=armv7-a here.
# The official ARM32 CMake logic detects armv7 and adds
# -mfpu=neon-vfpv4 automatically.

add_subdirectory("${ENGINE_DIR}" engine)
add_subdirectory("${ENGINE_DIR}/tools/voxnexus-mt" voxnexus-mt)

add_library(vox_jni SHARED native.cpp)

target_include_directories(vox_jni PRIVATE
    "${ENGINE_DIR}/tools/voxnexus-mt"
)

target_link_libraries(vox_jni PRIVATE
    voxnexus-mt
    log
    android
)
