cmake_minimum_required(VERSION 3.22.1)

project(argus_native LANGUAGES C CXX)

include(FetchContent)

# Переносимая сборка Android ARM64.
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)

# Оптимизированные ARM-ядра для Android ARM64.
set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)

# Отключаем ненужные компоненты llama.cpp.
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_UI OFF CACHE BOOL "" FORCE)
set(LLAMA_CONNECT OFF CACHE BOOL "" FORCE)
set(LLAMA_USE_PREBUILT_UI OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)

# Фиксированная версия движка.
FetchContent_Declare(
    llama_cpp
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG b13504
    GIT_SHALLOW TRUE
)

FetchContent_MakeAvailable(llama_cpp)

# JNI-библиотека АРГУСа.
add_library(
    argus_jni
    SHARED
    argus_jni.cpp
)

target_link_libraries(
    argus_jni
    PRIVATE
    llama
    android
    log
)
