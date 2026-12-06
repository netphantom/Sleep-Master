"""ctypes binding to core/'s BeatDetector, via the public C API
(es_beat_detector_analyze). Loads the same tested C++
code the Android app uses in production -- no reimplementation, so
training-time and production-time variability come from identical
logic (only the input signal quality differs)."""

import ctypes
import os
from collections.abc import Iterator, Sequence
from dataclasses import dataclass
from pathlib import Path

PAYLOAD_BYTES = 90


HRV_FIELDS = [
    ("available", ctypes.c_int),
    ("hr_mean", ctypes.c_double),
    ("hr_std", ctypes.c_double),
    ("sdnn_ms", ctypes.c_double),
    ("rmssd_ms", ctypes.c_double),
    ("pnn50", ctypes.c_double),
    ("ibi_p10_ms", ctypes.c_double),
    ("ibi_p90_ms", ctypes.c_double),
    ("ibi_range_ms", ctypes.c_double),
    ("wv_vlf_energy", ctypes.c_double),
    ("wv_vlf_cv", ctypes.c_double),
    ("wv_lf_energy", ctypes.c_double),
    ("wv_lf_cv", ctypes.c_double),
    ("wv_hf_energy", ctypes.c_double),
    ("wv_hf_cv", ctypes.c_double),
    ("wv_lfhf_log_median", ctypes.c_double),
    ("wv_lfhf_log_std", ctypes.c_double),
    ("wv_lfhf_log_drift", ctypes.c_double),
    ("resp_rate_mean", ctypes.c_double),
    ("resp_rate_std_ms", ctypes.c_double),
    ("beat_coverage", ctypes.c_double),
]

# Column name for each struct field: one map, used both here and by
# features.py, so the order cannot diverge between the two.
HRV_COLUMN_FOR_FIELD = {
    "available": "hrvAvailable",
    "hr_mean": "hrvHrMean",
    "hr_std": "hrvHrStd",
    "sdnn_ms": "hrvSdnnMs",
    "rmssd_ms": "hrvRmssdMs",
    "pnn50": "hrvPnn50",
    "ibi_p10_ms": "hrvIbiP10Ms",
    "ibi_p90_ms": "hrvIbiP90Ms",
    "ibi_range_ms": "hrvIbiRangeMs",
    "wv_vlf_energy": "hrvWvVlfEnergy",
    "wv_vlf_cv": "hrvWvVlfCv",
    "wv_lf_energy": "hrvWvLfEnergy",
    "wv_lf_cv": "hrvWvLfCv",
    "wv_hf_energy": "hrvWvHfEnergy",
    "wv_hf_cv": "hrvWvHfCv",
    "wv_lfhf_log_median": "hrvWvLfhfLogMedian",
    "wv_lfhf_log_std": "hrvWvLfhfLogStd",
    "wv_lfhf_log_drift": "hrvWvLfhfLogDrift",
    "resp_rate_mean": "hrvRespRateMean",
    "resp_rate_std_ms": "hrvRespRateStdMs",
    "beat_coverage": "hrvBeatCoverage",
}

# The window over which the device computes HRV: 9 epochs of 30s. It is the
# denominator of the coverage, so training and production must pass the
# same value.
HRV_WINDOW_SECONDS = 270.0


class _EsHrvFeatures(ctypes.Structure):
    _fields_ = HRV_FIELDS


class _EsTrackedPeakParams(ctypes.Structure):
    _fields_ = [
        ("candidate_floor", ctypes.c_double),
        ("tightness", ctypes.c_double),
        ("miss_penalty", ctypes.c_double),
    ]


@dataclass(frozen=True)
class TrackedPeakParams:
    """Python mirror of EsTrackedPeakParams (see core/include/essensor_core.h)."""

    candidate_floor: float
    tightness: float
    miss_penalty: float


class _EsBeatDetectorResult(ctypes.Structure):
    _fields_ = [
        ("found", ctypes.c_int),
        ("variability_ms", ctypes.c_double),
        ("beat_count", ctypes.c_int),
    ]


class _EsCoreReading(ctypes.Structure):
    _fields_ = [
        ("heart_rate_bpm", ctypes.c_double),
        ("heart_rate_reliable", ctypes.c_int),
        ("resp_rate_bpm", ctypes.c_double),
        ("resp_rate_reliable", ctypes.c_int),
        ("movement_active", ctypes.c_int),
        ("heart_rate_variability_ms", ctypes.c_double),
        ("resp_rate_variability_ms", ctypes.c_double),
        ("movement_intensity", ctypes.c_double),
        ("timestamp_ms", ctypes.c_uint64),
    ]


@dataclass(frozen=True)
class CoreReading:
    """Python mirror of EsCoreReading, with the 0/1 ints as bools."""

    heart_rate_bpm: float
    heart_rate_reliable: bool
    resp_rate_bpm: float
    resp_rate_reliable: bool
    movement_active: bool
    heart_rate_variability_ms: float
    resp_rate_variability_ms: float
    movement_intensity: float
    timestamp_ms: int


def _default_lib_path() -> Path:
    # ml/src/sleepstage/beat_detector_ffi.py -> repo root is 3 parents up
    repo_root = Path(__file__).resolve().parents[3]
    return repo_root / "core" / "build-shared" / "libessensor_core.so"


def _load_lib() -> ctypes.CDLL:
    lib_path = Path(os.environ.get("ESSENSOR_CORE_LIB", "")) if os.environ.get("ESSENSOR_CORE_LIB") else _default_lib_path()
    if not lib_path.exists():
        raise FileNotFoundError(
            f"libessensor_core.so not found at {lib_path}. Build it with:\n"
            "  cd core && cmake -G Ninja -B build-shared -DCMAKE_BUILD_TYPE=Release "
            "-DBUILD_SHARED_LIBS=ON && cmake --build build-shared\n"
            "or set ESSENSOR_CORE_LIB to an existing libessensor_core.so path."
        )
    lib = ctypes.CDLL(str(lib_path))
    lib.es_beat_detector_analyze.argtypes = [
        ctypes.POINTER(ctypes.c_double),
        ctypes.c_int,
        ctypes.c_double,
        ctypes.c_double,
        ctypes.c_double,
        ctypes.c_double,
        ctypes.POINTER(_EsBeatDetectorResult),
    ]
    lib.es_beat_detector_analyze.restype = None
    lib.es_beat_detector_peaks.argtypes = [
        ctypes.POINTER(ctypes.c_double),
        ctypes.c_int,
        ctypes.c_double,
        ctypes.c_double,
        ctypes.c_double,
        ctypes.c_double,
        ctypes.POINTER(ctypes.c_double),
        ctypes.c_int,
    ]
    lib.es_beat_detector_peaks.restype = ctypes.c_int
    lib.es_beat_detector_tracked_peaks.argtypes = [
        ctypes.POINTER(ctypes.c_double),
        ctypes.c_int,
        ctypes.c_double,
        ctypes.c_double,
        ctypes.c_double,
        ctypes.c_double,
        ctypes.POINTER(_EsTrackedPeakParams),
        ctypes.POINTER(ctypes.c_double),
        ctypes.c_int,
    ]
    lib.es_beat_detector_tracked_peaks.restype = ctypes.c_int
    lib.es_tracked_peak_defaults.argtypes = [ctypes.POINTER(_EsTrackedPeakParams)]
    lib.es_tracked_peak_defaults.restype = None
    lib.es_hrv_analyze.argtypes = [
        ctypes.POINTER(ctypes.c_double),
        ctypes.POINTER(ctypes.c_double),
        ctypes.c_int,
        ctypes.POINTER(ctypes.c_double),
        ctypes.c_int,
        ctypes.c_double,
        ctypes.POINTER(_EsHrvFeatures),
    ]
    lib.es_hrv_analyze.restype = None
    lib.es_mark_valid_intervals.argtypes = [
        ctypes.POINTER(ctypes.c_double),
        ctypes.c_int,
        ctypes.c_int,
        ctypes.c_double,
        ctypes.POINTER(ctypes.c_uint8),
    ]
    lib.es_mark_valid_intervals.restype = ctypes.c_int
    lib.es_interval_clean_neighbours.argtypes = []
    lib.es_interval_clean_neighbours.restype = ctypes.c_int
    lib.es_interval_clean_max_deviation.argtypes = []
    lib.es_interval_clean_max_deviation.restype = ctypes.c_double
    lib.es_core_create.argtypes = []
    lib.es_core_create.restype = ctypes.c_void_p
    lib.es_core_destroy.argtypes = [ctypes.c_void_p]
    lib.es_core_destroy.restype = None
    lib.es_core_feed.argtypes = [ctypes.c_void_p, ctypes.POINTER(ctypes.c_uint8), ctypes.c_int, ctypes.c_uint64]
    lib.es_core_feed.restype = ctypes.c_int
    lib.es_core_get_reading.argtypes = [ctypes.c_void_p, ctypes.POINTER(_EsCoreReading)]
    lib.es_core_get_reading.restype = None
    return lib


_lib = _load_lib()

# The values analyze_hrv cleans with, read from the core so that a measurement
# made here is a measurement of the production setting.
INTERVAL_CLEAN_NEIGHBOURS = int(_lib.es_interval_clean_neighbours())
INTERVAL_CLEAN_MAX_DEVIATION = float(_lib.es_interval_clean_max_deviation())


def _tracked_peak_defaults() -> TrackedPeakParams:
    out = _EsTrackedPeakParams()
    _lib.es_tracked_peak_defaults(ctypes.byref(out))
    return TrackedPeakParams(out.candidate_floor, out.tightness, out.miss_penalty)


# The default parameters of the tracked detector (a measurement tool, not
# what the device runs), read from the core.
TRACKED_PEAK_DEFAULTS = _tracked_peak_defaults()


def peaks(
    samples: list[float],
    sample_rate_hz: float,
    min_interval_s: float,
    max_interval_s: float,
    expected_interval_s: float = 0.0,
) -> list[float]:
    """Times of the accepted peaks, in seconds from the start of the window.

    Use this and not a detector written in Python: the model runs on features
    that in production come out of BeatDetector, and a different detector at
    training time is a difference no test of the pipeline can catch."""
    arr = (ctypes.c_double * len(samples))(*samples)
    # One peak every 0.35s is the most the refractory period allows.
    capacity = max(4, int(len(samples) / sample_rate_hz / 0.35) + 8)
    out = (ctypes.c_double * capacity)()
    written = _lib.es_beat_detector_peaks(
        arr, len(samples), sample_rate_hz, min_interval_s, max_interval_s,
        expected_interval_s, out, capacity,
    )
    return list(out[:written])


def tracked_peaks(
    samples: list[float],
    sample_rate_hz: float,
    min_interval_s: float,
    max_interval_s: float,
    expected_interval_s: float = 0.0,
    params: TrackedPeakParams | None = None,
) -> list[float]:
    """Times of the beats the core's tracked detector chooses, in seconds from
    the start of the window. A measurement tool: the device uses peaks() for
    the heart interval series (the tracked detector was tried and taken out on
    22 October 2026). params None means the core's defaults; passing others is
    for tuning."""
    arr = (ctypes.c_double * len(samples))(*samples)
    # Peaks can sit 0.6*T apart, and T goes down to ~0.35s: one every 0.2s.
    capacity = max(4, int(len(samples) / sample_rate_hz / 0.2) + 8)
    out = (ctypes.c_double * capacity)()
    c_params = None
    if params is not None:
        c_params = ctypes.byref(_EsTrackedPeakParams(params.candidate_floor, params.tightness, params.miss_penalty))
    written = _lib.es_beat_detector_tracked_peaks(
        arr, len(samples), sample_rate_hz, min_interval_s, max_interval_s,
        expected_interval_s, c_params, out, capacity,
    )
    return list(out[:written])


def analyze(
    samples: list[float],
    sample_rate_hz: float,
    min_interval_s: float,
    max_interval_s: float,
    expected_interval_s: float = 0.0,
) -> tuple[bool, float, int]:
    """Returns (found, variability_ms, beat_count)."""
    arr = (ctypes.c_double * len(samples))(*samples)
    out = _EsBeatDetectorResult()
    _lib.es_beat_detector_analyze(
        arr, len(samples), sample_rate_hz, min_interval_s, max_interval_s, expected_interval_s, ctypes.byref(out)
    )
    return bool(out.found), out.variability_ms, out.beat_count


class CoreSession:
    """One live core instance (es_core_create/feed/get_reading), so the
    offline pipeline can replay real 90-byte BLE payload captures through
    exactly the production SignalProcessor -- the same thing
    core/test/test_signal_processor_integration.cpp does in C++."""

    def __init__(self) -> None:
        self._handle = _lib.es_core_create()
        if not self._handle:
            raise RuntimeError("es_core_create() returned NULL")

    def feed(self, payload: bytes, timestamp_ms: int) -> int:
        """Returns the C API's status: 0 accepted, -1 null handle, -2 bad length."""
        if self._handle is None:
            raise RuntimeError("CoreSession is closed")
        buf = (ctypes.c_uint8 * len(payload)).from_buffer_copy(payload)
        return int(_lib.es_core_feed(self._handle, buf, len(payload), timestamp_ms))

    def reading(self) -> CoreReading:
        if self._handle is None:
            raise RuntimeError("CoreSession is closed")
        out = _EsCoreReading()
        _lib.es_core_get_reading(self._handle, ctypes.byref(out))
        return CoreReading(
            heart_rate_bpm=out.heart_rate_bpm,
            heart_rate_reliable=bool(out.heart_rate_reliable),
            resp_rate_bpm=out.resp_rate_bpm,
            resp_rate_reliable=bool(out.resp_rate_reliable),
            movement_active=bool(out.movement_active),
            heart_rate_variability_ms=out.heart_rate_variability_ms,
            resp_rate_variability_ms=out.resp_rate_variability_ms,
            movement_intensity=out.movement_intensity,
            timestamp_ms=int(out.timestamp_ms),
        )

    def close(self) -> None:
        if getattr(self, "_handle", None) is not None:
            _lib.es_core_destroy(self._handle)
            self._handle = None

    def __del__(self) -> None:
        self.close()

    def __enter__(self) -> "CoreSession":
        return self

    def __exit__(self, *exc_info: object) -> None:
        self.close()


def read_payload_csv(path: Path) -> Iterator[tuple[int, bytes]]:
    """Yields (timestamp_ms, 90-byte payload) from a research/
    core-test-fixtures CSV (one `timestamp_ms,<180 hex chars>` row per
    BLE notification). Rows that are not a full payload are skipped, the
    same tolerance the C++ fixture reader has."""
    with open(path, encoding="ascii") as handle:
        for line in handle:
            line = line.strip()
            if not line or "," not in line:
                continue
            timestamp_str, hex_str = line.split(",", 1)
            if len(hex_str) != PAYLOAD_BYTES * 2:
                continue
            yield int(timestamp_str), bytes.fromhex(hex_str)


def hrv_analyze(
    heart_interval_ms: list[float],
    heart_time_s: list[float],
    breath_interval_ms: list[float],
    window_seconds: float = HRV_WINDOW_SECONDS,
) -> dict[str, float]:
    """HRV features computed by the core, not by a Python reimplementation.

    Returns the columns under the names the Room table and the model use, so
    the mapping lives in one place."""
    heart = (ctypes.c_double * max(len(heart_interval_ms), 1))(*heart_interval_ms)
    heart_t = (ctypes.c_double * max(len(heart_time_s), 1))(*heart_time_s)
    breath = (ctypes.c_double * max(len(breath_interval_ms), 1))(*breath_interval_ms)
    out = _EsHrvFeatures()
    _lib.es_hrv_analyze(
        heart, heart_t, len(heart_interval_ms),
        breath, len(breath_interval_ms),
        window_seconds, ctypes.byref(out),
    )
    return {HRV_COLUMN_FOR_FIELD[name]: float(getattr(out, name)) for name, _ in HRV_FIELDS}


def mark_valid_intervals(
    intervals_ms: Sequence[float],
    max_deviation: float | None = None,
    neighbours: int | None = None,
) -> list[bool]:
    """True for each interval the core's cleaning keeps, False for the ones it
    treats as artifacts. Defaults are the production ones."""
    count = len(intervals_ms)
    if count == 0:
        return []
    arr = (ctypes.c_double * count)(*intervals_ms)
    out = (ctypes.c_uint8 * count)()
    _lib.es_mark_valid_intervals(
        arr,
        count,
        INTERVAL_CLEAN_NEIGHBOURS if neighbours is None else neighbours,
        INTERVAL_CLEAN_MAX_DEVIATION if max_deviation is None else max_deviation,
        out,
    )
    return [bool(v) for v in out]
