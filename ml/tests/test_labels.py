import pytest

from sleepstage.labels import SleepClass, map_to_four_class, parse_profusion_xml

MINIMAL_PROFUSION_XML = """<?xml version="1.0" encoding="UTF-8"?>
<CMPStudyConfig>
  <SleepStages>
    <SleepStage>0</SleepStage>
    <SleepStage>1</SleepStage>
    <SleepStage>2</SleepStage>
    <SleepStage>3</SleepStage>
    <SleepStage>5</SleepStage>
    <SleepStage>9</SleepStage>
  </SleepStages>
</CMPStudyConfig>
"""


def test_parse_profusion_xml_extracts_epoch_and_code():
    epochs = parse_profusion_xml(MINIMAL_PROFUSION_XML)
    assert epochs == [(0, 0), (1, 1), (2, 2), (3, 3), (4, 5), (5, 9)]


def test_map_to_four_class_known_codes():
    assert map_to_four_class(0) == SleepClass.WAKE
    assert map_to_four_class(1) == SleepClass.LIGHT  # N1
    assert map_to_four_class(2) == SleepClass.LIGHT  # N2
    assert map_to_four_class(3) == SleepClass.DEEP   # N3
    assert map_to_four_class(4) == SleepClass.DEEP   # N4 (older AASM, folded into Deep)
    assert map_to_four_class(5) == SleepClass.REM


def test_map_to_four_class_unknown_code_returns_none():
    assert map_to_four_class(9) is None


def test_parse_profusion_xml_rejects_a_different_epoch_length():
    # Every real mesa-commercial-use file says 30 (verified on 1750 of them),
    # but a file that said 20 would silently shift every label against the
    # 30s feature rows, which is the worst kind of training bug: no crash,
    # no symptom, just a model learning the wrong thing.
    xml = MINIMAL_PROFUSION_XML.replace("<CMPStudyConfig>", "<CMPStudyConfig><EpochLength>20</EpochLength>")

    with pytest.raises(ValueError, match="EpochLength"):
        parse_profusion_xml(xml)


def test_parse_profusion_xml_accepts_the_declared_30s_epoch_length():
    xml = MINIMAL_PROFUSION_XML.replace("<CMPStudyConfig>", "<CMPStudyConfig><EpochLength>30</EpochLength>")

    assert len(parse_profusion_xml(xml)) == 6


@pytest.mark.parametrize("stage", ["<SleepStage/>", "<SleepStage> </SleepStage>", "<SleepStage>W</SleepStage>", "<SleepStage>²</SleepStage>"])
def test_parse_profusion_xml_rejects_an_empty_or_non_numeric_stage_with_a_value_error(stage):
    # ValueError is what train.py skips a subject for; anything else stops the run.
    xml = f"<CMPStudyConfig><SleepStages><SleepStage>0</SleepStage>{stage}</SleepStages></CMPStudyConfig>"
    with pytest.raises(ValueError, match="SleepStage 1"):
        parse_profusion_xml(xml)
