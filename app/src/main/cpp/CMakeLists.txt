cmake_minimum_required(VERSION 3.22)
project(voxtranslator LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# The workflow checks out the official engine at third_party/voxnexus-mt.cpp.
set(ENGINE_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/voxnexus-mt.cpp")
if(NOT EXISTS "${ENGINE_DIR}/tools/voxnexus-mt/voxnexus-mt.h")
  message(FATAL_ERROR "Official VoxNexus engine source is missing. Run the GitHub Actions workflow.")
endif()

set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)

add_subdirectory("${ENGINE_DIR}" engine)
add_subdirectory("${ENGINE_DIR}/tools/voxnexus-mt" voxnexus-mt)

add_library(vox_jni SHARED native.cpp)
target_include_directories(vox_jni PRIVATE "${ENGINE_DIR}/tools/voxnexus-mt")
target_link_libraries(vox_jni PRIVATE voxnexus-mt log android)
