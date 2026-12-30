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
    if entries.count(PREFIX + "AnnualXmlPreview.class") != 1:
        raise ValueError("Expected the separate unsigned XML preview")
    for name in ("DDD_DDD_11.xsd", "EDP-Common-1.xsd"):
        if entries.count("BOOT-INF/classes/tax/ddd-v11/" + name + ".gz.b64") != 1:
            raise ValueError("Missing pinned preview schema " + name)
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
    print("Working annual review and unsigned preview present; no DDD rehearsal classes in the runtime.")
