#
# Hórus IA — motor de geração de imagem (stable-diffusion.cpp).
#
# Projeto CMake separado do motor de conversa (llama.cpp): o stable-diffusion.cpp
# traz o próprio ggml, e os dois não podem conviver no mesmo projeto CMake
# (os alvos "ggml" teriam o mesmo nome). Aqui tudo é estático e embrulhado numa
# única libhorusimg.so, que só exporta as funções JNI. Ela roda no processo
# ":imagem", nunca junto com o llama.cpp.
#
# O código do stable-diffusion.cpp (licença MIT) é baixado na hora do build,
# fixado numa versão (tag), trazendo só o submódulo ggml.
#

cmake_minimum_required(VERSION 3.22)
project("horusimg" C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

include(FetchContent)

set(HORUS_SDCPP_TAG "master-1204-682da3a" CACHE STRING "Versão do stable-diffusion.cpp")

# Tudo estático: uma .so só, sem libggml separada.
set(BUILD_SHARED_LIBS        OFF CACHE BOOL "" FORCE)
set(SD_BUILD_SHARED_LIBS     OFF CACHE BOOL "" FORCE)
set(SD_BUILD_SHARED_GGML_LIB OFF CACHE BOOL "" FORCE)
set(SD_BUILD_EXAMPLES        OFF CACHE BOOL "" FORCE)
set(SD_OPENSSL               OFF CACHE BOOL "" FORCE)
set(SD_WEBP                  OFF CACHE BOOL "" FORCE)
set(SD_WEBM                  OFF CACHE BOOL "" FORCE)
set(SD_BUILD_PCH             OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP              OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE              OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE           OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS         OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES      OFF CACHE BOOL "" FORCE)

if(ANDROID AND ANDROID_ABI STREQUAL "arm64-v8a")
    # Instruções de celulares de 2019 em diante (dotprod + fp16): bem mais
    # rápido que o ARMv8 básico.
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
endif()

# Placa de vídeo (Vulkan): compilado junto; o app escolhe CPU ou GPU na hora
# de gerar (opção "backend"), porque alguns celulares travam com Vulkan.
option(HORUS_SD_VULKAN "Compilar o motor de imagem com Vulkan" OFF)
if(HORUS_SD_VULKAN)
    set(SD_VULKAN   ON CACHE BOOL "" FORCE)
    set(GGML_VULKAN ON CACHE BOOL "" FORCE)
    if(DEFINED SPIRV_HEADERS_INCLUDE_DIR)
        include_directories(${SPIRV_HEADERS_INCLUDE_DIR})
    endif()
endif()

if(DEFINED HORUS_SDCPP_SOURCE_DIR)
    # Cópia local (ex.: testes no PC sem baixar de novo).
    set(sdcpp_SOURCE_DIR "${HORUS_SDCPP_SOURCE_DIR}")
    add_subdirectory(${sdcpp_SOURCE_DIR} ${CMAKE_BINARY_DIR}/sdcpp EXCLUDE_FROM_ALL)
else()
    FetchContent_Declare(sdcpp
        GIT_REPOSITORY https://github.com/leejet/stable-diffusion.cpp.git
        GIT_TAG        ${HORUS_SDCPP_TAG}
        GIT_SHALLOW    TRUE
        GIT_SUBMODULES ggml
        GIT_PROGRESS   FALSE
        EXCLUDE_FROM_ALL)
    FetchContent_MakeAvailable(sdcpp)
endif()

add_library(horusimg SHARED horus_imagem_jni.cpp)
target_include_directories(horusimg PRIVATE ${sdcpp_SOURCE_DIR}/include)
target_link_libraries(horusimg PRIVATE stable-diffusion)
set_target_properties(horusimg PROPERTIES
    CXX_VISIBILITY_PRESET hidden
    VISIBILITY_INLINES_HIDDEN ON)

if(ANDROID)
    target_link_libraries(horusimg PRIVATE log android)
    # Esconde os símbolos do ggml estático: só as funções JNI ficam visíveis.
    target_link_options(horusimg PRIVATE "-Wl,--exclude-libs,ALL" "-Wl,--gc-sections")
endif()
