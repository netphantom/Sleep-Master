#ifndef ESSENSOR_CORE_CONFIG_H
#define ESSENSOR_CORE_CONFIG_H

#include <cstdint>

namespace essensor {

/* The core's constants that ml/ and the app also use; exposed to them by
 * es_core_config() (essensor_core.h), so nobody copies them by hand. */
constexpr double kWindowSeconds = 12.0;         // within the 10-15s range from the design doc
constexpr uint64_t kRecomputeIntervalMs = 5000;
constexpr double kHeartMinLagS = 0.35, kHeartMaxLagS = 1.3;   // ~46-171 bpm
constexpr double kRespMinLagS = 1.67, kRespMaxLagS = 8.33;    // ~7-36 breaths/min
constexpr double kMinConfidenceForReliable = 0.15;
constexpr double kEpochSeconds = 30.0;
constexpr double kHrvWindowSeconds = 9 * kEpochSeconds;      // 270 s

} // namespace essensor

#endif
