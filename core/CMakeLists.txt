cmake_minimum_required(VERSION 3.18)
project(essensor_core CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif()

add_library(essensor_core
    src/biquad.cpp
    src/fft.cpp
    src/beat_interval_buffer.cpp
    src/hrv_analyzer.cpp
    src/interval_cleaner.cpp
    src/periodicity_estimator.cpp
    src/movement_gate.cpp
    src/beat_detector.cpp
    src/signal_processor.cpp
    src/essensor_core.cpp
)

target_include_directories(essensor_core
    PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/include
    PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/src
)

# Android (NDK, via Gradle's externalNativeBuild) and iOS (toolchain
# file) will consume this same target: no external dependencies, no
# platform-specific API in the core, so nothing else is needed here.

option(ESSENSOR_CORE_BUILD_TESTS "Build core unit/integration tests" ON)
if(ESSENSOR_CORE_BUILD_TESTS)
    enable_testing()
    add_subdirectory(test)
endif()
