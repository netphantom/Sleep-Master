package com.essensor.capture

/**
 * Aggregates the ~6 [CoreReading] sub-samples polled every 5s within one
 * 30s epoch into a single [SleepEpochFeature] row. Means are computed
 * only over sub-readings whose corresponding reliability flag is true
 * (an unreliable bpm/variability value must not pollute the average);
 * movementIntensityPeak instead takes the max across ALL sub-readings
 * regardless of HR/RR reliability, since it's a separate, always-valid
 * signal. Returns null only when readings is empty (e.g. an epoch
 * truncated by a service restart before any poll happened) -- an epoch
 * with readings but zero reliable ones still produces a row (0.0
 * means, 0.0 fraction), matching SleepReading's "never gated at
 * capture time" convention.
 *
 * Variability means additionally exclude sub-readings whose
 * variability is 0.0 even when reliable=true: the core's own "0.0 =
 * not available" sentinel (e.g. too few detected beats in that
 * specific 5s window) is a distinct condition from "HR/RR itself
 * wasn't reliable", and averaging a bare 0.0 in as if it were a real
 * measurement systematically pulls the mean toward zero.
 *
 * The HRV columns are not aggregated here: the core computes them once per
 * epoch over its own 270s window and they are copied as they come, NULL
 * when [HrvFeatures.available] is false.
 */
object SleepEpochFeatureAggregator {

    fun aggregate(epochStartMs: Long, readings: List<CoreReading>, hrv: HrvFeatures): SleepEpochFeature? {
        if (readings.isEmpty()) return null

        val reliableHeart = readings.filter { it.heartRateReliable }
        val reliableResp = readings.filter { it.respRateReliable }

        return SleepEpochFeature(
            epochStartMs = epochStartMs,
            heartRateBpmMean = reliableHeart.map { it.heartRateBpm }.average0(),
            heartRateVariabilityMsMean = reliableHeart.map { it.heartRateVariabilityMs }.filter { it > 0.0 }.average0(),
            heartRateReliableFraction = reliableHeart.size.toDouble() / readings.size,
            respRateBpmMean = reliableResp.map { it.respRateBpm }.average0(),
            respRateVariabilityMsMean = reliableResp.map { it.respRateVariabilityMs }.filter { it > 0.0 }.average0(),
            respRateReliableFraction = reliableResp.size.toDouble() / readings.size,
            movementIntensityPeak = readings.maxOf { it.movementIntensity },
            subSampleCount = readings.size,
            hrvAvailable = hrv.available,
            hrvHrMean = hrv.hrMean.takeIf { hrv.available },
            hrvHrStd = hrv.hrStd.takeIf { hrv.available },
            hrvSdnnMs = hrv.sdnnMs.takeIf { hrv.available },
            hrvRmssdMs = hrv.rmssdMs.takeIf { hrv.available },
            hrvPnn50 = hrv.pnn50.takeIf { hrv.available },
            hrvIbiP10Ms = hrv.ibiP10Ms.takeIf { hrv.available },
            hrvIbiP90Ms = hrv.ibiP90Ms.takeIf { hrv.available },
            hrvIbiRangeMs = hrv.ibiRangeMs.takeIf { hrv.available },
            hrvWvVlfEnergy = hrv.wvVlfEnergy.takeIf { hrv.available },
            hrvWvVlfCv = hrv.wvVlfCv.takeIf { hrv.available },
            hrvWvLfEnergy = hrv.wvLfEnergy.takeIf { hrv.available },
            hrvWvLfCv = hrv.wvLfCv.takeIf { hrv.available },
            hrvWvHfEnergy = hrv.wvHfEnergy.takeIf { hrv.available },
            hrvWvHfCv = hrv.wvHfCv.takeIf { hrv.available },
            hrvWvLfhfLogMedian = hrv.wvLfhfLogMedian.takeIf { hrv.available },
            hrvWvLfhfLogStd = hrv.wvLfhfLogStd.takeIf { hrv.available },
            hrvWvLfhfLogDrift = hrv.wvLfhfLogDrift.takeIf { hrv.available },
            hrvRespRateMean = hrv.respRateMean.takeIf { hrv.available },
            hrvRespRateStdMs = hrv.respRateStdMs.takeIf { hrv.available },
            hrvBeatCoverage = hrv.beatCoverage.takeIf { hrv.available },
        )
    }

    private fun List<Double>.average0(): Double = if (isEmpty()) 0.0 else average()
}
