"""Calibrated synthetic noise for RR/movement features, applied to
"clean" values derived from MESA's RIP/actigraphy signals so training
data resembles the noisier real-hardware distribution (see the
real-fixture-measured HRV inflation for why this matters -- RR and
movement have no direct core-algorithm equivalent to reuse the way
beat_detector_ffi.py does for HR/HRV, so this is estimated instead of
reused verbatim)."""

from dataclasses import dataclass
from pathlib import Path

import numpy as np

from sleepstage import beat_detector_ffi

# The production pipeline polls the core every 5s and flushes a feature
# row every 30s (the app's SensorConnectionService), so the calibration
# replays real captures at exactly that cadence.
_CORE = beat_detector_ffi.CORE_CONFIG
POLL_INTERVAL_MS = int(_CORE.recompute_interval_ms)
EPOCH_POLLS = int(round(_CORE.epoch_seconds * 1000 / POLL_INTERVAL_MS))
# The core's breath lag band expressed as rates: the PeriodicityEstimator only
# searches this lag range, so the device cannot report a respiration rate
# outside it, however noisy the signal is.
RESP_MIN_REPORTABLE_BPM = 60.0 / _CORE.resp_max_lag_s
RESP_MAX_REPORTABLE_BPM = 60.0 / _CORE.resp_min_lag_s


@dataclass(frozen=True)
class NoiseProfile:
    resp_rate_std_bpm: float
    resp_variability_inflation_ms: float
    movement_quiet_range: tuple[float, float]
    movement_event_range: tuple[float, float]
    reliable_dropout_rate: float


def apply_noise(
    clean_resp_bpm: float,
    clean_resp_variability_ms: float,
    clean_movement: float,
    profile: NoiseProfile,
    rng: np.random.Generator,
) -> tuple[float, float, float, bool]:
    if clean_resp_bpm <= 0.0:
        # 0.0 is "the estimator found nothing", the core's sentinel. Perturbing
        # it would fabricate a measurement, and clamping it would fabricate a
        # plausible 7.2 breaths/min out of nothing.
        resp_bpm = 0.0
    else:
        resp_bpm = float(clean_resp_bpm + rng.normal(0.0, profile.resp_rate_std_bpm))
        # The device's own estimator cannot report outside its search band, so
        # neither may the synthetic noise.
        resp_bpm = float(min(max(resp_bpm, RESP_MIN_REPORTABLE_BPM), RESP_MAX_REPORTABLE_BPM))
    if clean_resp_variability_ms <= 0.0:
        resp_variability_ms = 0.0  # same sentinel: no breath train found, no variability
    else:
        resp_variability_ms = float(
            clean_resp_variability_ms
            + abs(rng.normal(profile.resp_variability_inflation_ms, profile.resp_variability_inflation_ms * 0.3))
        )
    is_movement_event = clean_movement > 0.0
    low, high = profile.movement_event_range if is_movement_event else profile.movement_quiet_range
    movement = float(rng.uniform(low, high))
    reliable = bool(rng.uniform(0.0, 1.0) >= profile.reliable_dropout_rate)
    return resp_bpm, resp_variability_ms, movement, reliable


@dataclass(frozen=True)
class _EpochStats:
    """One 30s epoch of a replayed capture, aggregated the same way
    SleepEpochFeature rows are built on the device."""

    resp_bpm_mean: float
    resp_bpm_jitter: float          # within-epoch std across polls, nan if < 2 polls
    resp_variability_ms_mean: float
    resp_variability_jitter: float  # within-epoch std across polls, nan if < 2 polls
    movement_peak: float
    resp_reliable_polls: int
    polls: int
    movement_event: bool


def _replay_epochs(csv_path: Path) -> list[_EpochStats]:
    """Feeds one fixture capture through the real core, sampling a
    reading every POLL_INTERVAL_MS of capture time and grouping polls
    into 30s epochs."""
    epochs: list[_EpochStats] = []
    polls: list[beat_detector_ffi.CoreReading] = []
    next_poll_ms: int | None = None

    def flush() -> None:
        if not polls:
            return
        resp_bpms = [p.resp_rate_bpm for p in polls if p.resp_rate_reliable and p.resp_rate_bpm > 0.0]
        # 0.0 is the core's "not available" sentinel, never a measurement
        # (a code review caught averaging it in as if it were one).
        resp_vars = [p.resp_rate_variability_ms for p in polls if p.resp_rate_variability_ms > 0.0]
        epochs.append(
            _EpochStats(
                resp_bpm_mean=float(np.mean(resp_bpms)) if resp_bpms else 0.0,
                resp_bpm_jitter=float(np.std(resp_bpms, ddof=1)) if len(resp_bpms) > 1 else float("nan"),
                resp_variability_ms_mean=float(np.mean(resp_vars)) if resp_vars else 0.0,
                resp_variability_jitter=float(np.std(resp_vars, ddof=1)) if len(resp_vars) > 1 else float("nan"),
                movement_peak=max(p.movement_intensity for p in polls),
                resp_reliable_polls=sum(1 for p in polls if p.resp_rate_reliable),
                polls=len(polls),
                movement_event=any(p.movement_active for p in polls),
            )
        )
        polls.clear()

    with beat_detector_ffi.CoreSession() as session:
        for timestamp_ms, payload in beat_detector_ffi.read_payload_csv(csv_path):
            status = session.feed(payload, timestamp_ms)
            if status != 0:
                # read_payload_csv only yields full payloads: a refusal means
                # the core and this reader disagree, which must not pass silently.
                raise ValueError(f"{csv_path}: the core refused the frame at {timestamp_ms} ms (status {status})")
            if next_poll_ms is None:
                next_poll_ms = timestamp_ms + POLL_INTERVAL_MS
            while timestamp_ms >= next_poll_ms:
                polls.append(session.reading())
                next_poll_ms += POLL_INTERVAL_MS
                if len(polls) == EPOCH_POLLS:
                    flush()
    flush()  # trailing partial epoch, same as the device's graceful flush
    return epochs


def calibrate_from_fixtures(fixtures_dir: Path) -> NoiseProfile:
    """Derives the noise parameters from the real hardware captures in
    research/core-test-fixtures/, by replaying them through the
    production core and measuring how much its outputs actually move.

    Quiet epochs (no movement event flagged) give the respiration-rate
    scatter, the RMSSD-like variability level and the reliability dropout
    rate; epochs containing a flagged posture change give the movement
    intensity range. Separate from the MESA dataset: this needs only the
    sibling research/ folder (see research/README.md).
    """
    fixtures = sorted(Path(fixtures_dir).glob("*.csv"))
    if not fixtures:
        raise FileNotFoundError(f"no fixture CSVs in {fixtures_dir} (see research/README.md)")

    quiet: list[_EpochStats] = []
    events: list[_EpochStats] = []
    for csv_path in fixtures:
        for epoch in _replay_epochs(csv_path):
            (events if epoch.movement_event else quiet).append(epoch)

    if not quiet:
        raise ValueError(f"no quiet epochs found in {fixtures_dir}: cannot calibrate respiration noise")
    if not events:
        raise ValueError(f"no movement-event epochs found in {fixtures_dir}: cannot calibrate movement range")

    # Within-epoch jitter, not between-epoch spread: MESA already carries the
    # real breath-to-breath and night-to-night physiology, so what has to be
    # added is only how much the sensor's own estimate wobbles while the
    # subject's breathing is unchanged -- the scatter across the six 5s polls
    # inside one 30s epoch. Calibrating on the between-epoch spread instead
    # (which this function did first) injected ~3 breaths/min and ~1.6s of
    # variability, enough to push clean 14/min epochs down to 4/min and to
    # carry the variability past the device's own observed ceiling.
    bpm_jitters = [e.resp_bpm_jitter for e in quiet if not np.isnan(e.resp_bpm_jitter)]
    variability_jitters = [e.resp_variability_jitter for e in quiet if not np.isnan(e.resp_variability_jitter)]
    if not bpm_jitters or not variability_jitters:
        raise ValueError(
            f"quiet epochs in {fixtures_dir} never hold two comparable polls: cannot measure sensor jitter"
        )

    quiet_peaks = [e.movement_peak for e in quiet]
    event_peaks = [e.movement_peak for e in events]
    total_quiet_polls = sum(e.polls for e in quiet)
    reliable_quiet_polls = sum(e.resp_reliable_polls for e in quiet)

    # These are PER-POLL figures and apply_noise() is called per sub-window
    # (features.py mirrors the device's 5s poll cadence), so averaging the six
    # noisy polls of an epoch reproduces the epoch mean's own scatter --
    # roughly jitter/sqrt(6) -- without modelling it separately.
    return NoiseProfile(
        resp_rate_std_bpm=float(np.mean(bpm_jitters)),
        resp_variability_inflation_ms=float(np.mean(variability_jitters)),
        movement_quiet_range=(float(np.percentile(quiet_peaks, 5)), float(np.percentile(quiet_peaks, 95))),
        movement_event_range=(float(np.percentile(event_peaks, 5)), float(np.percentile(event_peaks, 95))),
        reliable_dropout_rate=float(1.0 - reliable_quiet_polls / total_quiet_polls),
    )
