#!/usr/bin/env python3
"""Replaces the Faces implementation inside the GlassFish Embedded JAR with another Mojarra.

Bundling Mojarra in the WAR instead leaves two copies on the class path and fails with a LinkageError.
Usage: swap-mojarra.py glassfish.jar mojarra.jar
"""
import os
import sys
import zipfile

# Everything else (manifest with its add-opens, merged service files) stays as GlassFish built it.
PREFIXES = ("com/sun/faces/", "jakarta/faces/", "META-INF/resources/jakarta.faces/",
            "META-INF/maven/org.glassfish/jakarta.faces/")


def main(server, mojarra):
    target = server + ".new"
    with zipfile.ZipFile(server) as old, zipfile.ZipFile(mojarra) as new, \
            zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as out:
        for info in old.infolist():
            if not info.filename.startswith(PREFIXES):
                out.writestr(info, old.read(info))
        added = 0
        for info in new.infolist():
            if info.filename.startswith(PREFIXES):
                out.writestr(info, new.read(info))
                added += 1
    if not added:
        sys.exit("no Faces classes found in " + mojarra)
    os.replace(target, server)


if __name__ == "__main__":
    main(*sys.argv[1:])
