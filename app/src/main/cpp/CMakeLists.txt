cmake_minimum_required(VERSION 3.22.1)
project(rtaudio C)

# Codificatore MP3: LAME 3.100 (LGPL), solo libmp3lame, senza modifiche ai sorgenti
file(GLOB LAME_SRC ${CMAKE_CURRENT_SOURCE_DIR}/lame/libmp3lame/*.c)

add_library(rtlame SHARED lame_jni.c ${LAME_SRC})

target_include_directories(rtlame PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/lame/include
    ${CMAKE_CURRENT_SOURCE_DIR}/lame/libmp3lame)

target_compile_definitions(rtlame PRIVATE
    STDC_HEADERS HAVE_STDINT_H HAVE_STDLIB_H HAVE_STRING_H
    ieee754_float32_t=float)

target_compile_options(rtlame PRIVATE -O2 -w)

# Pagine da 16 KB (telefoni Android 15+ che le usano)
target_link_options(rtlame PRIVATE "-Wl,-z,max-page-size=16384")

target_link_libraries(rtlame log m)
