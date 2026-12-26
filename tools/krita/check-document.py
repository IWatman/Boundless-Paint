"""Check a saved KRA and optionally compare its layers and projection with a reference."""
import argparse
import hashlib
import xml.etree.ElementTree as ET
from zipfile import ZipFile


def inspect(path):
    with ZipFile(path) as archive:
        damaged = archive.testzip()
        if damaged:
            raise ValueError(f"{path}: damaged entry {damaged}")
        image = ET.fromstring(archive.read("maindoc.xml")).find("{*}IMAGE")
        if image is None:
            raise ValueError(f"{path}: missing image")
        layers = []
        for node in image.iter():
            if node.tag.rsplit("}", 1)[-1] not in ("layer", "mask"):
                continue
            keys = ("name", "nodetype", "visible", "locked", "opacity", "compositeop", "inheritAlpha")
            layers.append(tuple(node.get(key) for key in keys))
        if not layers:
            raise ValueError(f"{path}: no layers")
        projection = hashlib.sha256(archive.read("mergedimage.png")).hexdigest()
        return layers, projection


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("document")
    parser.add_argument("--reference")
    options = parser.parse_args()
    result = inspect(options.document)
    if options.reference and inspect(options.reference) != result:
        parser.error("Layer properties or merged image differ from reference")
    for layer in result[0]:
        print(*layer)
    print("Projection SHA-256:", result[1])
