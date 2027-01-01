#!/usr/bin/env python3
"""Deterministic, monotonically increasing Android versionCode for release tags."""
import re
import sys

def parse(tag: str) -> tuple[str, int]:
    match = re.fullmatch(r"v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(?:-beta\.([1-9][0-9]*))?", tag)
    if match is None:
        raise ValueError("Expected vMAJOR.MINOR.PATCH or vMAJOR.MINOR.PATCH-beta.N")
    major, minor, patch = (int(x) for x in match.groups()[:3])
    beta = int(match[4]) if match[4] else 999
    if minor > 99 or patch > 99 or (match[4] and beta > 998):
        raise ValueError("Minor/patch must be <=99, beta <=998")
    code = major * 10_000_000 + minor * 100_000 + patch * 1000 + beta
    if not 1 <= code <= 2_100_000_000:
        raise ValueError("Android versionCode is out of range")
    return tag[1:], code

if __name__ == "__main__":
    name, code = parse(sys.argv[1])
    print(f"VERSION_NAME={name}\nVERSION_CODE={code}")
