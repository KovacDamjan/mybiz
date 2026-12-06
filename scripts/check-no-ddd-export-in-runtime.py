#!/usr/bin/env python3
"""Check that the actual Spring Boot package excludes DDD rehearsal helpers."""

import argparse
from zipfile import ZipFile

PREFIX = "BOOT-INF/classes/si/mybiz/tax/"


def verify_jar(path):
    with ZipFile(path) as jar:
        entries = jar.namelist()
    if entries.count(PREFIX + "AnnualTaxReviewController.class") != 1:
        raise ValueError("Expected the packaged MyBiz backend and its working review controller")
    leaked = sorted(
        name for name in entries
        if name.startswith(PREFIX + "Ddd") and name.endswith(".class")
    )
    if leaked:
        raise ValueError("DDD rehearsal classes in backend runtime: " + ", ".join(leaked))


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("jar")
    try:
        verify_jar(cli.parse_args().jar)
    except ValueError as error:
        cli.exit(1, f"{error}\n")
    print("Working annual review present; no DDD rehearsal classes in the backend runtime.")
