find_package(GTest REQUIRED)

add_executable(essensor_core_tests
    test_biquad.cpp
    test_fft.cpp
    test_beat_interval_buffer.cpp
    test_hrv_analyzer.cpp
    test_interval_cleaner.cpp
    test_periodicity_estimator.cpp
    test_movement_gate.cpp
    test_beat_detector.cpp
    test_signal_processor_integration.cpp
)

target_link_libraries(essensor_core_tests
    PRIVATE essensor_core GTest::gtest GTest::gtest_main
)
target_include_directories(essensor_core_tests
    PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/../src
)

# Real-capture fixtures live outside the repo (personal biometric data,
# never pushed with SleepMaster -- see ../../../research/README.md).
# Default path assumes the sibling "research" checkout used during
# development; override with -DESSENSOR_FIXTURES_DIR=... if it lives
# elsewhere. The integration tests skip gracefully (GTEST_SKIP) when the
# directory isn't present, e.g. after a plain clone of just this repo.
set(ESSENSOR_FIXTURES_DIR
    "${CMAKE_CURRENT_SOURCE_DIR}/../../../research/core-test-fixtures"
    CACHE PATH "Directory with real-capture test fixtures (see research/README.md)")

target_compile_definitions(essensor_core_tests
    PRIVATE ESSENSOR_FIXTURES_DIR="${ESSENSOR_FIXTURES_DIR}"
)

include(GoogleTest)
gtest_discover_tests(essensor_core_tests)
