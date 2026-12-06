#!/usr/bin/env python3
"""Generates the Butterworth bandpass SOS coefficients used by biquad.cpp.

Only needs to be rerun if fs_A, filter orders, or the bands change (the
values were measured/validated on real hardware). Requires scipy (design-time only,
no runtime dependency in the C++ core).
"""

from scipy import signal

FS_CHANNEL_A = 500.0
RESP_BAND = (0.12, 0.6)   # Hz, ~7-36 breaths/min
HEART_BAND = (0.8, 3.0)   # Hz, ~46-171 bpm
ORDER = 4


def emit(band, cname):
    sos = signal.butter(ORDER, band, btype="bandpass", fs=FS_CHANNEL_A, output="sos")
    print(f"// butter({ORDER}, [{band[0]}, {band[1]}], btype='bandpass', fs={FS_CHANNEL_A}) "
          f"-> {sos.shape[0]} SOS sections")
    print(f"static const BiquadCoeffs {cname}[{sos.shape[0]}] = {{")
    for row in sos:
        b0, b1, b2, a0, a1, a2 = (float(v) for v in row)
        assert abs(a0 - 1.0) < 1e-12
        print(f"    {{ {b0!r}, {b1!r}, {b2!r}, {a1!r}, {a2!r} }},")
    print("};")
    print()


if __name__ == "__main__":
    emit(RESP_BAND, "RESP_BAND_SOS")
    emit(HEART_BAND, "HEART_BAND_SOS")
