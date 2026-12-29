#!/usr/bin/env python3
"""Map Ensemble's release version to an Android versionCode.

Each patch version owns a 30,000-code block. Nightlies occupy offsets 1..9,998,
betas 10,001..19,998, and the stable release 19,999. This keeps installs ordered
as nightly < beta < stable and leaves room for a future nightly line.
"""
import re
import sys

VERSION = re.compile(
    r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)"
    r"(?:-(beta|nightly)\.([1-9]\d*))?$"
)
MAX_PRERELEASE_NUMBER = 9_998
MAX_ANDROID_VERSION_CODE = 2_147_483_647


def version_code(version: str) -> int:
    match = VERSION.fullmatch(version)
    if not match:
        raise ValueError("expected X.Y.Z, X.Y.Z-beta.N, or X.Y.Z-nightly.N")
    major, minor, patch = (int(match.group(i)) for i in (1, 2, 3))
    if minor > 32 or patch > 99:
        raise ValueError("minor must be at most 32 and patch at most 99 for non-overlapping code blocks")
    channel, number_text = match.group(4), match.group(5)
    if channel is None:
        offset = 19_999
    else:
        number = int(number_text)
        if number > MAX_PRERELEASE_NUMBER:
            raise ValueError(f"{channel} sequence must be between 1 and {MAX_PRERELEASE_NUMBER}")
        offset = number if channel == "nightly" else 10_000 + number
    code = major * 100_000_000 + minor * 3_000_000 + patch * 30_000 + offset
    if code < 1 or code > MAX_ANDROID_VERSION_CODE:
        raise ValueError("version is outside Android's supported versionCode range")
    return code


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("usage: version_code.py X.Y.Z[-beta.N|-nightly.N]")
    try:
        print(version_code(sys.argv[1]))
    except ValueError as error:
        sys.exit(f"invalid version: {error}")
