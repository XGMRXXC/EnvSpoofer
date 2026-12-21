cmake_minimum_required(VERSION 3.28)
project(envspoofer_zygisk LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(cxx REQUIRED CONFIG)
find_package(dobby REQUIRED CONFIG)

set(LSPLANT_STANDALONE ON CACHE BOOL "" FORCE)
set(LSPLANT_BUILD_SHARED OFF CACHE BOOL "" FORCE)

add_subdirectory(external/lsplant/lsplant/src/main/jni lsplant_build)

set(LSPLANT_TEST_JNI "${CMAKE_CURRENT_SOURCE_DIR}/external/lsplant/test/src/main/jni")
set(APP_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../app/src/main/cpp")

add_library(envspoofer_zygisk SHARED
    zygisk_entry.cpp
    "${APP_CPP_DIR}/sensor_hook.cpp"
    "${LSPLANT_TEST_JNI}/xdl.c"
    "${LSPLANT_TEST_JNI}/external/xDL/xdl/src/main/cpp/xdl_iterate.c"
    "${LSPLANT_TEST_JNI}/external/xDL/xdl/src/main/cpp/xdl_linker.c"
    "${LSPLANT_TEST_JNI}/external/xDL/xdl/src/main/cpp/xdl_lzma.c"
    "${LSPLANT_TEST_JNI}/external/xDL/xdl/src/main/cpp/xdl_util.c"
)

set_target_properties(envspoofer_zygisk PROPERTIES
    CXX_SCAN_FOR_MODULES ON
    C_VISIBILITY_PRESET hidden
    CXX_VISIBILITY_PRESET hidden
    VISIBILITY_INLINES_HIDDEN ON
)

target_include_directories(envspoofer_zygisk PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${LSPLANT_TEST_JNI}"
)

target_compile_options(envspoofer_zygisk PRIVATE
    $<$<COMPILE_LANGUAGE:CXX>:-O2 -Wall -Wno-gnu-string-literal-operator-template -fvisibility=hidden>
    $<$<COMPILE_LANGUAGE:C>:-O2 -fvisibility=hidden>
)

target_link_options(envspoofer_zygisk PRIVATE
    "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map"
    "-Wl,--gc-sections"
    "-Wl,--exclude-libs,ALL"
)

target_link_libraries(envspoofer_zygisk PRIVATE
    lsplant_static
    dobby::dobby
    cxx::cxx
    log
)
