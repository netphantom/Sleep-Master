"""Turns MESA's wrist actigraphy into the per-epoch movement signal the
device measures with its piezo mat.

MESA's actigraphy files are already 30s epoch-by-epoch, the same epoch
length as the PSG staging, and overlap/mesa-actigraphy-psg-overlap.csv
gives the actigraphy line that coincides with the start of the PSG
recording -- so PSG epoch i is actigraphy line (overlap line + i), no
resampling involved.

What comes out is a per-epoch boolean "the body moved in this epoch",
because that is the resolution the feature pipeline needs: the device's
movementIntensityPeak is a piezo deviation in its own units, not
actigraphy counts, so the magnitudes come from the real-hardware ranges
measured by noise_injection.calibrate_from_fixtures() and only the
presence of movement comes from MESA. Any nonzero activity count counts
as movement; blank counts (the off-wrist rows) count as none.
"""

from pathlib import Path

import pandas as pd

OVERLAP_CSV_NAME = "mesa-actigraphy-psg-overlap.csv"


def _subject_number(subject_id: str) -> int | None:
    digits = subject_id.rsplit("-", 1)[-1]
    return int(digits) if digits.isdigit() else None


def movement_flags_for_subject(dataset_dir: Path, subject_id: str) -> list[bool] | None:
    """Returns one flag per PSG epoch from the PSG start onwards, or None
    when this subject has no actigraphy or no overlap row (both happen in
    the real dataset: 1836 overlap rows against 1900 PSG subjects)."""
    dataset_dir = Path(dataset_dir)
    actigraphy_csv = dataset_dir / "actigraphy" / f"{subject_id}.csv"
    overlap_csv = dataset_dir / "overlap" / OVERLAP_CSV_NAME
    subject_number = _subject_number(subject_id)
    if subject_number is None or not actigraphy_csv.exists() or not overlap_csv.exists():
        return None

    overlap = pd.read_csv(overlap_csv)
    rows = overlap.loc[overlap["mesaid"] == subject_number, "line"]
    if rows.empty:
        return None
    first_line = int(rows.iloc[0])

    actigraphy = pd.read_csv(actigraphy_csv)
    from_psg_start = actigraphy.loc[actigraphy["line"] >= first_line].sort_values("line")
    if from_psg_start.empty:
        return None
    activity = pd.to_numeric(from_psg_start["activity"], errors="coerce").fillna(0.0)
    return [bool(value > 0.0) for value in activity]
