from pathlib import Path

import pytest

from sleepstage.actigraphy import movement_flags_for_subject

OVERLAP_CSV = """mesaid,line,linetime,starttime_psg
1,563,20:30:00,20:29:59
2,301,21:00:00,20:59:59
"""


def _write_actigraphy(path: Path, first_line: int, activities: list[str]) -> None:
    rows = ["mesaid,line,linetime,offwrist,activity,marker,wake,interval"]
    for offset, activity in enumerate(activities):
        rows.append(f"1,{first_line + offset},20:30:00,0,{activity},,,ACTIVE")
    path.write_text("\n".join(rows) + "\n", encoding="utf-8")


@pytest.fixture
def dataset(tmp_path: Path) -> Path:
    (tmp_path / "overlap").mkdir()
    (tmp_path / "actigraphy").mkdir()
    (tmp_path / "overlap" / "mesa-actigraphy-psg-overlap.csv").write_text(OVERLAP_CSV, encoding="utf-8")
    # Lines 560-566: the PSG starts at line 563, so epochs 0..3 are the
    # activity values 7, 0, 0, 240 and the three earlier lines are before
    # lights out and must not be read as epoch 0.
    _write_actigraphy(tmp_path / "actigraphy" / "mesa-sleep-0001.csv", 560, ["99", "99", "99", "7", "0", "0", "240"])
    return tmp_path


def test_movement_flags_start_at_the_psg_overlap_line(dataset):
    flags = movement_flags_for_subject(dataset, "mesa-sleep-0001")

    # Any nonzero activity count in the 30s epoch means the wrist moved.
    assert flags == [True, False, False, True]


def test_movement_flags_treat_blank_activity_as_no_movement(dataset):
    # offwrist rows carry an empty activity field in the real files.
    _write_actigraphy(dataset / "actigraphy" / "mesa-sleep-0001.csv", 563, ["", "5", ""])

    assert movement_flags_for_subject(dataset, "mesa-sleep-0001") == [False, True, False]


def test_movement_flags_none_when_subject_missing_from_overlap(dataset):
    _write_actigraphy(dataset / "actigraphy" / "mesa-sleep-0009.csv", 563, ["1", "2"])

    assert movement_flags_for_subject(dataset, "mesa-sleep-0009") is None


def test_movement_flags_none_when_actigraphy_file_missing(dataset):
    assert movement_flags_for_subject(dataset, "mesa-sleep-0002") is None
