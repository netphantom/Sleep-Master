"""The copies of core values that ml/ still keeps by hand, checked against the core."""

from sleepstage import beat_detector_ffi, features, noise_injection
from sleepstage.dataset import EPOCH_FEATURE_COLUMNS


def test_hrv_columns_follow_the_core_fields_in_order():
    core_columns = [beat_detector_ffi.HRV_COLUMN_FOR_FIELD[n] for n in beat_detector_ffi.HRV_FIELD_NAMES]
    hrv_columns = [c for c in EPOCH_FEATURE_COLUMNS if c.startswith("hrv")]
    assert hrv_columns == core_columns


def test_column_names_match_the_room_columns():
    # A few spellings that a naive conversion would get wrong.
    m = beat_detector_ffi.HRV_COLUMN_FOR_FIELD
    assert m["available"] == "hrvAvailable"
    assert m["pnn50"] == "hrvPnn50"
    assert m["ibi_p10_ms"] == "hrvIbiP10Ms"
    assert m["wv_lfhf_log_median"] == "hrvWvLfhfLogMedian"


def test_constants_read_from_the_core_keep_their_values():
    assert features.SUB_WINDOW_SECONDS == 12.0
    assert features.POLL_INTERVAL_SECONDS == 5.0
    assert features.MIN_CONFIDENCE_FOR_RELIABLE == 0.15
    assert (features.RESP_MIN_INTERVAL_S, features.RESP_MAX_INTERVAL_S) == (1.67, 8.33)
    assert features.HRV_WINDOW_SECONDS == 270.0
    assert features.HRV_WINDOW_CENTRE_OFFSET_EPOCHS == 4
    assert (noise_injection.POLL_INTERVAL_MS, noise_injection.EPOCH_POLLS) == (5_000, 6)
    assert noise_injection.RESP_MIN_REPORTABLE_BPM == 60.0 / 8.33
    assert noise_injection.RESP_MAX_REPORTABLE_BPM == 60.0 / 1.67
