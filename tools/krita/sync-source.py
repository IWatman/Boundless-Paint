"""Synchronize a Git source archive without touching unchanged build inputs."""
import os
from pathlib import Path
import sys
import tarfile

root = Path(sys.argv[2]).resolve()
changed = 0
with tarfile.open(sys.argv[1]) as archive:
    for member in archive:
        target = root / member.name
        if not target.parent.resolve().is_relative_to(root) or member.name.startswith(('.git/', '.tools/', '_build/', '_install/')):
            raise SystemExit('Invalid source archive path: ' + member.name)
        if member.isdir():
            target.mkdir(parents=True, exist_ok=True)
        elif member.issym():
            if not (target.parent / member.linkname).resolve().is_relative_to(root):
                raise SystemExit('Invalid source symlink: ' + member.name)
            if not target.is_symlink() or os.readlink(target) != member.linkname:
                target.parent.mkdir(parents=True, exist_ok=True)
                target.unlink(missing_ok=True)
                target.symlink_to(member.linkname)
                changed += 1
        elif member.isfile():
            data = archive.extractfile(member).read()
            if target.is_symlink():
                target.unlink()
            if not target.is_file() or target.read_bytes() != data:
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(data)
                changed += 1
            target.chmod(member.mode)
        else:
            raise SystemExit('Unsupported source archive entry: ' + member.name)
print('Synchronized source files', changed)
