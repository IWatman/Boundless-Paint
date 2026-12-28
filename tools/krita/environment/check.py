"""Validate the pinned Android environment and print its GHCR digest reference."""
import argparse
import hashlib
import json
from pathlib import Path
import re


ABIS = ("arm64-v8a", "x86_64")


def image_for(manifest, abi, script):
    if manifest.get("schemaVersion") != 1 or abi not in ABIS:
        raise ValueError("Unsupported environment manifest or Android ABI")
    record = manifest["environments"][abi]
    image = record["image"]
    pattern = rf"ghcr\.io/iwatman/boundless-paint/krita-build-{re.escape(abi)}@sha256:[0-9a-f]{{64}}"
    if not isinstance(image, str) or not re.fullmatch(pattern, image):
        raise ValueError("Environment must use the project's pinned GHCR digest")
    if record.get("abi") != abi:
        raise ValueError("Environment ABI mismatch")
    if record.get("prepareScriptSha256") != hashlib.sha256(script).hexdigest():
        raise ValueError("Prepare script changed. Publish and pin a matching environment first.")
    return image


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--abi", choices=ABIS, required=True)
    args = parser.parse_args()
    directory = Path(__file__).resolve().parent
    print(image_for(
        json.loads((directory / "images.json").read_text()),
        args.abi,
        (directory / "prepare.sh").read_bytes(),
    ))
