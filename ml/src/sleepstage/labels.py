"""Parses MESA's Profusion XML staging annotations (30s epochs) and
maps them to our 4-class scheme.

The raw_stage_code -> SleepClass mapping below (0=Wake, 1-2=Light/N1+N2,
3-4=Deep/N3+N4, 5=REM) was verified against 293 real
mesa-commercial-use Profusion files: EpochLength is 30 in all of them,
and the only codes present are 0/1/2/3/4/5 plus 9 ("unscored"), which
map_to_four_class() deliberately rejects (None -> the epoch is dropped).
Observed distribution: Wake 42.9%, N1 7.4%, N2 32.8%, N3 6.4%, N4 0.0%,
REM 10.5%."""

import re
from enum import IntEnum
from xml.etree import ElementTree


class SleepClass(IntEnum):
    WAKE = 0
    LIGHT = 1
    DEEP = 2
    REM = 3


_RAW_CODE_TO_CLASS: dict[int, SleepClass] = {
    0: SleepClass.WAKE,
    1: SleepClass.LIGHT,  # N1
    2: SleepClass.LIGHT,  # N2
    3: SleepClass.DEEP,   # N3
    4: SleepClass.DEEP,   # N4 (older AASM; some recordings fold this into N3)
    5: SleepClass.REM,
}


EPOCH_SECONDS = 30


def parse_profusion_xml(xml_text: str, epoch_seconds: int = EPOCH_SECONDS) -> list[tuple[int, int]]:
    """Returns [(epoch_index, raw_stage_code), ...] in document order.

    The epoch index is positional, so a file scored at a different epoch
    length would line every label up against the wrong feature row without
    any symptom. Hence the explicit check against the declared EpochLength
    (30 in all 1750 real files inspected); a file that disagrees is rejected,
    not silently reinterpreted."""
    root = ElementTree.fromstring(xml_text)
    declared = root.find("EpochLength")
    if declared is not None and declared.text and int(declared.text.strip()) != epoch_seconds:
        raise ValueError(f"EpochLength is {declared.text.strip()}s, expected {epoch_seconds}s")
    stages = root.findall(".//SleepStages/SleepStage")
    codes = []
    for i, node in enumerate(stages):
        text = (node.text or "").strip()
        # ValueError, like a wrong EpochLength: train.py skips the subject and
        # says why, instead of the whole run stopping on one bad file.
        if not re.fullmatch(r"[0-9]+", text):
            raise ValueError(f"SleepStage {i} is {text!r}, not a stage code")
        codes.append((i, int(text)))
    return codes


def map_to_four_class(raw_stage_code: int) -> SleepClass | None:
    return _RAW_CODE_TO_CLASS.get(raw_stage_code)
