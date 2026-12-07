from pathlib import Path

import numpy as np
import pytest

from sleepstage.noise_injection import NoiseProfile, apply_noise, calibrate_from_fixtures

FIXTURES_DIR = Path(__file__).resolve().parents[3] / "research" / "core-test-fixtures"
requires_fixtures = pytest.mark.skipif(
    not FIXTURES_DIR.exists(), reason=f"real-hardware fixtures not present at {FIXTURES_DIR}, see research/README.md"
)


def test_apply_noise_perturbs_within_expected_range():
    profile = NoiseProfile(
        resp_rate_std_bpm=1.5,
        resp_variability_inflation_ms=200.0,
        movement_quiet_range=(0.5, 3.0),
        movement_event_range=(50.0, 150.0),
        reliable_dropout_rate=0.1,
    )
    rng = np.random.default_rng(42)

    resp_bpm, resp_var_ms, movement, reliable = apply_noise(
        clean_resp_bpm=14.0, clean_resp_variability_ms=30.0, clean_movement=0.0, profile=profile, rng=rng,
    )

    # Perturbed value should stay in a physiologically sane neighborhood
    # of the clean input, not drift arbitrarily far.
    assert 8.0 < resp_bpm < 20.0
    assert resp_var_ms > 30.0  # inflation always increases variability, never decreases it
    assert 0.0 <= movement < 200.0
    assert isinstance(reliable, bool)


def test_apply_noise_is_deterministic_given_same_rng_state():
    profile = NoiseProfile(
        resp_rate_std_bpm=1.5, resp_variability_inflation_ms=200.0,
        movement_quiet_range=(0.5, 3.0), movement_event_range=(50.0, 150.0), reliable_dropout_rate=0.1,
    )
    result_a = apply_noise(14.0, 30.0, 0.0, profile, np.random.default_rng(7))
    result_b = apply_noise(14.0, 30.0, 0.0, profile, np.random.default_rng(7))
    assert result_a == result_b


def test_dropout_rate_zero_never_marks_unreliable():
    profile = NoiseProfile(
        resp_rate_std_bpm=1.0, resp_variability_inflation_ms=100.0,
        movement_quiet_range=(0.0, 1.0), movement_event_range=(10.0, 20.0), reliable_dropout_rate=0.0,
    )
    rng = np.random.default_rng(0)
    for _ in range(50):
        *_, reliable = apply_noise(14.0, 30.0, 0.0, profile, rng)
        assert reliable is True


@requires_fixtures
def test_calibrate_from_fixtures_derives_a_physiologically_sane_profile():
    profile = calibrate_from_fixtures(FIXTURES_DIR)

    # Respiration rate wobbles by a fraction of a breath per minute on real
    # hardware, not by tens of breaths.
    assert 0.0 < profile.resp_rate_std_bpm < 10.0
    # Measured on the real fixtures: the core reports a nonzero resp
    # variability on only ~14% of polls, median 666-2442ms depending on the
    # capture, max 2516ms. That magnitude is expected, not a bug -- breath
    # intervals are 3000-7500ms at 8-20 breaths/min and the core's window is
    # only 12s, so its RMSSD-like estimate is coarse (a known
    # limitation). The bound below stays under one full breath interval,
    # which is what a genuinely broken aggregation would exceed.
    assert 0.0 < profile.resp_variability_inflation_ms < 3000.0
    quiet_low, quiet_high = profile.movement_quiet_range
    event_low, event_high = profile.movement_event_range
    assert 0.0 <= quiet_low <= quiet_high
    assert event_low <= event_high
    # A posture change has to read louder than lying still, otherwise the
    # injected movement feature carries no signal at all.
    assert event_high > quiet_high
    assert 0.0 <= profile.reliable_dropout_rate < 1.0


@requires_fixtures
def test_calibrated_profile_feeds_apply_noise_with_plausible_output():
    profile = calibrate_from_fixtures(FIXTURES_DIR)
    rng = np.random.default_rng(3)

    resp_bpm, resp_var_ms, movement, reliable = apply_noise(
        clean_resp_bpm=14.0, clean_resp_variability_ms=40.0, clean_movement=0.0, profile=profile, rng=rng,
    )

    assert 5.0 < resp_bpm < 25.0
    assert resp_var_ms > 40.0
    assert profile.movement_quiet_range[0] <= movement <= profile.movement_quiet_range[1]
    assert isinstance(reliable, bool)


@requires_fixtures
def test_calibrated_noise_is_per_poll_unbiased_and_stays_inside_the_reportable_band():
    # The profile describes ONE 5s poll, because that is where the device's
    # noise happens and where features.py applies it; the epoch mean's own
    # scatter then follows from averaging six of them (see
    # test_features.test_calibrated_noise_keeps_epoch_means_physiological).
    # Per poll the requirements are: never outside the band core's
    # PeriodicityEstimator can even report, and no systematic drift of the
    # rate away from the clean value.
    profile = calibrate_from_fixtures(FIXTURES_DIR)
    rng = np.random.default_rng(11)

    bpms, variabilities = [], []
    for _ in range(2000):
        bpm, variability_ms, _, _ = apply_noise(14.0, 1000.0, 0.0, profile, rng)
        bpms.append(bpm)
        variabilities.append(variability_ms)

    assert min(bpms) >= 60.0 / 8.33, f"a draw left the band at {min(bpms):.1f} breaths/min"
    assert max(bpms) <= 60.0 / 1.67, f"a draw left the band at {max(bpms):.1f} breaths/min"
    assert abs(float(np.mean(bpms)) - 14.0) < 0.3, f"mean drifted to {np.mean(bpms):.2f} breaths/min"
    # Real device variability tops out around 2500ms; injecting on top of an
    # already device-scale clean value must not push past that.
    assert float(np.mean(variabilities)) < 2000.0, f"mean variability {np.mean(variabilities):.0f}ms"


@requires_fixtures
def test_apply_noise_leaves_the_not_available_sentinel_alone():
    # 0.0 is the core's "no estimate" sentinel. Perturbing it would invent a
    # measurement the device never reports, and the model would never see the
    # (0.0 bpm, 0.0 variability) state that a movement epoch really produces.
    profile = calibrate_from_fixtures(FIXTURES_DIR)
    rng = np.random.default_rng(2)

    for _ in range(50):
        bpm, variability_ms, _, _ = apply_noise(0.0, 0.0, 0.0, profile, rng)
        assert bpm == 0.0
        assert variability_ms == 0.0


def test_replay_stops_on_a_frame_the_core_refuses(tmp_path, monkeypatch):
    from sleepstage import beat_detector_ffi, noise_injection

    csv = tmp_path / "capture.csv"
    csv.write_text("0," + "00" * 90 + "\n", encoding="ascii")
    monkeypatch.setattr(beat_detector_ffi.CoreSession, "feed", lambda self, payload, ts: -2)
    with pytest.raises(ValueError, match="refused the frame at 0 ms"):
        noise_injection._replay_epochs(csv)
