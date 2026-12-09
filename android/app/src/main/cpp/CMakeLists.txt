cmake_minimum_required(VERSION 3.22.1)
project(utwhisper C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
# Keep whisper/ggml symbols private (the llm module has its own ggml copy).
set(CMAKE_C_VISIBILITY_PRESET hidden)
set(CMAKE_CXX_VISIBILITY_PRESET hidden)
set(CMAKE_VISIBILITY_INLINES_HIDDEN ON)

# whisper.cpp is checked out here by the build workflow (see .github/workflows/build.yml)
set(WHISPER_DIR ${CMAKE_CURRENT_SOURCE_DIR}/whisper.cpp)

set(BUILD_SHARED_LIBS      OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER   OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS   OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE            OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP            OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE         OFF CACHE BOOL "" FORCE)

if (ANDROID_ABI STREQUAL "armeabi-v7a")
    # 32-bit tablets/phones: NEON + half-float conversions
    set(CMAKE_C_FLAGS   "${CMAKE_C_FLAGS} -mfpu=neon-vfpv4")
    set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -mfpu=neon-vfpv4")
endif()

# Always optimise: whisper is unusably slow without it.
set(CMAKE_C_FLAGS   "${CMAKE_C_FLAGS} -O3 -DNDEBUG")
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -O3 -DNDEBUG")

add_subdirectory(${WHISPER_DIR} whisper-build)

add_library(utwhisper SHARED whisper_jni.cpp)
target_link_libraries(utwhisper PRIVATE whisper)
if (ANDROID)
    find_library(LOG_LIB log)
    target_link_libraries(utwhisper PRIVATE ${LOG_LIB})
    target_link_options(utwhisper PRIVATE "-Wl,--exclude-libs,ALL" "-Wl,-Bsymbolic")
endif()
