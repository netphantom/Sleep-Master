#!/usr/bin/env python3
"""Extracts C++ core test fixtures from real capture CSVs.

Reuses RawFrameParser from research/protocol/bleak_client.py (kept out
of the published repo -- internal notes, see research/README.md) to
get only the 90-byte payloads with a valid
checksum -- the same job the native Kotlin/Swift framing layer does in
production. The C++ core has no Python/Bleak dependency: these fixtures
are static text files.

They are NOT committed with SleepMaster (personal biometric data) --
written to ../../../research/core-test-fixtures/, a sibling folder that
stays outside the repo. See research/README.md.

Fixture format: one line per frame, "timestamp_ms,90byte_hex", timestamp
relative to the file's first frame (starts at ~0).
"""

import importlib.util
import sys
import types
from pathlib import Path

CORE_DIR = Path(__file__).resolve().parent.parent
RESEARCH_DIR = CORE_DIR.parent.parent / "research"
PROTOCOL_DIR = RESEARCH_DIR / "protocol"
FIXTURES_DIR = RESEARCH_DIR / "core-test-fixtures"

fake_bleak = types.ModuleType("bleak")
fake_bleak.BleakClient = object
fake_bleak.BleakScanner = object
sys.modules["bleak"] = fake_bleak

spec = importlib.util.spec_from_file_location("bc", str(PROTOCOL_DIR / "bleak_client.py"))
bc = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bc)


def extract(capture_csv: Path, fixture_name: str):
    lines = []
    with open(capture_csv) as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#EVENT"):
                continue
            ts, hexstr = line.split(",", 1)
            lines.append((int(ts), bytes.fromhex(hexstr)))

    parser = bc.RawFrameParser()
    frames = []
    for ts, b in lines:
        for fr in parser.feed(b):
            fr["ts"] = ts
            frames.append(fr)

    ok_frames = [f for f in frames if f["checksum_ok"]]
    t0 = ok_frames[0]["ts"]

    FIXTURES_DIR.mkdir(parents=True, exist_ok=True)
    out_path = FIXTURES_DIR / fixture_name
    with open(out_path, "w") as out:
        for f in ok_frames:
            rel_ts = f["ts"] - t0
            out.write(f"{rel_ts},{f['payload'].hex()}\n")

    print(f"{capture_csv.name} -> {fixture_name}: {len(ok_frames)}/{len(frames)} valid frames")


if __name__ == "__main__":
    captures_dir = RESEARCH_DIR / "captures"
    extract(captures_dir / "es_sensor_capture_20260712_194246.csv", "quiet_59_63bpm.csv")
    extract(captures_dir / "es_sensor_capture_20260712_192206.csv", "apnea_4_positions.csv")
    extract(captures_dir / "es_sensor_capture_20260712_185257.csv", "movement_cat.csv")
