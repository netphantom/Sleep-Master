"""Smoke test: runs the real feature extraction + label parsing over
a handful of real MESA subjects and prints summary statistics, so obvious
breakage (wrong channel, wrong band, mis-scaled feature, label mismatch) shows
up before the full dataset build.

    uv run python scripts/smoke_test.py --limit 5

Expects the dataset where ml/README.md says it is
(research/mesa-dataset/, i.e. the mesa-commercial-use download).
"""

import argparse
import sys
from pathlib import Path

import numpy as np
import pandas as pd

from sleepstage.features import extract_epoch_features
from sleepstage.labels import SleepClass, map_to_four_class, parse_profusion_xml
from sleepstage.noise_injection import calibrate_from_fixtures

DEFAULT_DATASET_DIR = Path(__file__).resolve().parents[2].parent / "research" / "mesa-dataset"
DEFAULT_FIXTURES_DIR = Path(__file__).resolve().parents[2].parent / "research" / "core-test-fixtures"


def subject_id(edf_path: Path) -> str:
    return edf_path.stem  # mesa-sleep-0001


def annotation_path(dataset_dir: Path, subject: str) -> Path:
    return dataset_dir / "polysomnography" / "annotations-events-profusion" / f"{subject}-profusion.xml"


def labels_frame(xml_path: Path) -> pd.DataFrame:
    rows = []
    for epoch_index, raw_code in parse_profusion_xml(xml_path.read_text(encoding="utf-8", errors="replace")):
        sleep_class = map_to_four_class(raw_code)
        if sleep_class is not None:
            rows.append({"epoch_index": epoch_index, "label": int(sleep_class), "raw_code": raw_code})
    return pd.DataFrame(rows, columns=["epoch_index", "label", "raw_code"])


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dataset-dir", type=Path, default=DEFAULT_DATASET_DIR)
    parser.add_argument("--fixtures-dir", type=Path, default=DEFAULT_FIXTURES_DIR)
    parser.add_argument("--limit", type=int, default=5)
    parser.add_argument("--no-noise", action="store_true", help="skip the calibrated noise injection")
    args = parser.parse_args()

    edfs = sorted((args.dataset_dir / "polysomnography" / "edfs").glob("*.edf"))
    usable = [p for p in edfs if annotation_path(args.dataset_dir, subject_id(p)).exists()][: args.limit]
    if not usable:
        print(f"no subject with both EDF and annotation under {args.dataset_dir}", file=sys.stderr)
        return 1

    profile = None if args.no_noise else calibrate_from_fixtures(args.fixtures_dir)
    if profile is not None:
        print(f"noise profile: {profile}\n")

    merged_all = []
    skipped = []
    for edf_path in usable:
        subject = subject_id(edf_path)
        try:
            features = extract_epoch_features(edf_path, epoch_seconds=30, noise_profile=profile,
                                              rng=np.random.default_rng(abs(hash(subject)) % (2**32)))
        except (OSError, ValueError) as exc:
            # Unreadable (truncated download, non-compliant EDF) or missing the
            # channels we need: skip the subject with a log instead of
            # failing the run.
            skipped.append(subject)
            print(f"{subject}: SALTATO ({type(exc).__name__}: {exc})")
            continue
        labels = labels_frame(annotation_path(args.dataset_dir, subject))
        merged = features.merge(labels, on="epoch_index", how="inner")
        merged.insert(0, "subject_id", subject)
        merged_all.append(merged)

        print(f"{subject}: {len(features)} feature epochs, {len(labels)} labelled, {len(merged)} merged")
        print("  HR  bpm  mean=%6.1f  p5=%6.1f  p95=%6.1f  reliable=%4.0f%%" % (
            merged["heartRateBpmMean"].mean(), merged["heartRateBpmMean"].quantile(0.05),
            merged["heartRateBpmMean"].quantile(0.95), merged["heartRateReliableFraction"].mean() * 100))
        print("  RR  bpm  mean=%6.1f  p5=%6.1f  p95=%6.1f  reliable=%4.0f%%" % (
            merged["respRateBpmMean"].mean(), merged["respRateBpmMean"].quantile(0.05),
            merged["respRateBpmMean"].quantile(0.95), merged["respRateReliableFraction"].mean() * 100))
        print("  HRV ms   mean=%6.1f   RRV ms mean=%6.1f   movement p95=%6.1f" % (
            merged["heartRateVariabilityMsMean"].mean(), merged["respRateVariabilityMsMean"].mean(),
            merged["movementIntensityPeak"].quantile(0.95)))
        dist = merged["label"].value_counts(normalize=True).sort_index()
        print("  classes: " + "  ".join(f"{SleepClass(int(k)).name}={v*100:4.1f}%" for k, v in dist.items()))

    if not merged_all:
        print("no usable subject", file=sys.stderr)
        return 1
    everything = pd.concat(merged_all, ignore_index=True)
    print(f"\ntotal: {len(everything)} epochs over {len(merged_all)} subjects"
          + (f", {len(skipped)} skipped: {', '.join(skipped)}" if skipped else ""))
    dist = everything["label"].value_counts(normalize=True).sort_index()
    print("class distribution: " + "  ".join(f"{SleepClass(int(k)).name}={v*100:4.1f}%" for k, v in dist.items()))
    print("NaN per colonna:\n" + everything.isna().sum().to_string())
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
