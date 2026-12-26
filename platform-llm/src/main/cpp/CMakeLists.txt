cmake_minimum_required(VERSION 3.22.1)
project(trezer_whisper_jni LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(GGML_NATIVE            OFF CACHE BOOL   "" FORCE)
set(GGML_CPU_ARM_ARCH      "armv8.2-a+fp16+dotprod" CACHE STRING "" FORCE)
set(GGML_CPU_ALL_VARIANTS  OFF CACHE BOOL   "" FORCE)
set(GGML_OPENMP            OFF CACHE BOOL   "" FORCE)
set(GGML_OPENCL            OFF CACHE BOOL   "" FORCE)
set(GGML_VULKAN            OFF CACHE BOOL   "" FORCE)
set(GGML_BLAS              OFF CACHE BOOL   "" FORCE)

set(WHISPER_BUILD_TESTS    OFF CACHE BOOL   "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL   "" FORCE)
set(WHISPER_BUILD_SERVER   OFF CACHE BOOL   "" FORCE)

add_subdirectory(whisper whisper_build)

add_library(whisper_jni SHARED
        gemma_jni.cpp
        whisper_jni.cpp
)

target_include_directories(whisper_jni PRIVATE whisper/include whisper/ggml/include)
target_compile_options(whisper_jni PRIVATE
        -O3 -DNDEBUG -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(whisper_jni PRIVATE
        -static-libstdc++ -Wl,--gc-sections)

target_link_libraries(whisper_jni
        whisper
        log)
