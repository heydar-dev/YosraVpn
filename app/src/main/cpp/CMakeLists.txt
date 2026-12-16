# Yosra Direct integration additions.
# Part of YosraVpn.
# Licensed under the YosraVpn license; see LICENSE.
# Copyright (c) 2026 YosraVpn contributors
# SPDX-License-Identifier: Apache-2.0
# Pre-existing and third-party authorship, rights, and licenses are preserved.

cmake_minimum_required(VERSION 3.22.1)
project(yosra_pow_native)

set(Yosra_JNI_LIBS "${CMAKE_CURRENT_LIST_DIR}/../jniLibs" CACHE PATH "Yosra prebuilt native libraries")
set(POW_SO "${Yosra_JNI_LIBS}/${ANDROID_ABI}/libyosra.so")

if(EXISTS "${POW_SO}")
    add_library(yosra SHARED IMPORTED)
    set_target_properties(yosra PROPERTIES
        IMPORTED_LOCATION "${POW_SO}"
        IMPORTED_NO_SONAME TRUE)

    add_library(pow_jni SHARED pow_jni.cpp)
    target_link_options(pow_jni PRIVATE
        "-Wl,-z,max-page-size=16384"
        "-Wl,-z,common-page-size=16384")
    find_library(log-lib log)
    target_link_libraries(pow_jni yosra ${log-lib})
endif()

set(DIRECT_SO "${Yosra_JNI_LIBS}/${ANDROID_ABI}/libDirect.so")
if(EXISTS "${DIRECT_SO}")
    add_library(Direct SHARED IMPORTED)
    set_target_properties(Direct PROPERTIES IMPORTED_LOCATION "${DIRECT_SO}")
    add_library(direct_jni SHARED "${CMAKE_CURRENT_LIST_DIR}/../../../../core/direct/android/jni.cpp")
    target_link_options(direct_jni PRIVATE
        "-Wl,-z,max-page-size=16384"
        "-Wl,-z,common-page-size=16384")
    target_link_libraries(direct_jni PRIVATE Direct)
endif()
