cmake_minimum_required(VERSION 3.22.1)
project(jarvis_llama)

if(NOT EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/CMakeLists.txt")
    message(FATAL_ERROR
        "llama.cpp source missing. Clone ggml-org/llama.cpp into app/src/main/cpp/llama.cpp")
endif()

# CRITICAL PERFORMANCE FIX:
# Android Gradle assembleDebug passes CMAKE_BUILD_TYPE=Debug, which previously compiled ALL of
# llama.cpp / ggml-cpu (quants, NEON kernels, llamafile sgemm) at -O0 without -DNDEBUG —
# causing 20x-50x slower inference on phones and making 3B models appear stuck on "Thinking...".
# Force -O3 -DNDEBUG across ALL targets including llama.cpp and ggml-cpu in Debug APKs.
set(CMAKE_C_FLAGS_DEBUG "-O3 -DNDEBUG" CACHE STRING "" FORCE)
set(CMAKE_CXX_FLAGS_DEBUG "-O3 -DNDEBUG" CACHE STRING "" FORCE)
add_compile_options(-O3 -DNDEBUG)

# Optional Vulkan GPU offload backend for local builds with Shaderc/Vulkan SDK configured.
option(JARVIS_ENABLE_VULKAN "Enable llama.cpp Vulkan GPU offload backend" OFF)

set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE ON CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

if(JARVIS_ENABLE_VULKAN)
    set(GGML_VULKAN ON CACHE BOOL "" FORCE)
else()
    set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
endif()

add_subdirectory(llama.cpp)

add_library(jarvis_llama SHARED jarvis_jni.cpp)
find_library(log-lib log)
target_compile_features(jarvis_llama PRIVATE cxx_std_17)
target_compile_options(jarvis_llama PRIVATE -O3 -DNDEBUG)
target_link_options(jarvis_llama PRIVATE "-Wl,-z,max-page-size=16384")
target_link_libraries(jarvis_llama PRIVATE llama android ${log-lib})
