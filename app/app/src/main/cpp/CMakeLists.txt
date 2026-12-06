cmake_minimum_required(VERSION 3.22)
project(essensor_jni CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Pull in SleepMaster/core unmodified (the same target verified by 17
# host tests). IMPORTANT: force its test suite off here -- it depends on
# GTest via find_package(GTest REQUIRED), which is a host-only test
# dependency and is not available (and makes no sense) when
# cross-compiling for Android. Forgetting this would break the Android
# build looking for a GTest package that doesn't exist for this target.
set(ESSENSOR_CORE_BUILD_TESTS OFF CACHE BOOL "" FORCE)

add_subdirectory(
    ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../core
    ${CMAKE_CURRENT_BINARY_DIR}/essensor_core_build
)

add_library(essensor_jni SHARED jni_bridge.cpp)
target_link_libraries(essensor_jni PRIVATE essensor_core)
