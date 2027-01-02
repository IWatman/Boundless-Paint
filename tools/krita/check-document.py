"""Check a saved KRA and optionally compare its layers and projection with a reference."""
import argparse
import hashlib
from io import BytesIO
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
        # A flat list cannot tell whether a layer moved out of a group or a mask changed parents.
        keys = ("name", "nodetype", "visible", "locked", "opacity", "compositeop", "colorspacename",
                "channelflags", "channellockflags", "passthrough", "x", "y")
        layers = []

        def visit(parent, depth):
            for node in parent:
                tag = node.tag.rsplit("}", 1)[-1]
                if tag in ("layers", "masks"):
                    visit(node, depth)
                elif tag in ("layer", "mask"):
                    # The KRA loader expands the empty default to one true bit
                    # per channel (KRA::stringToFlags). Only normalize the
                    # known four-channel case, never a partial lock mask.
                    if (node.get("nodetype") == "paintlayer" and
                            node.get("colorspacename", image.get("colorspacename")) == "RGBA" and
                            not node.get("channellockflags")):
                        node.set("channellockflags", "1111")
                    layers.append((depth, *(node.get(key) for key in keys)))
                    visit(node, depth + 1)

        visit(image, 0)
        if not layers:
            raise ValueError(f"{path}: no layers")
        projection = archive.read("mergedimage.png")
        frames = []
        for entry in archive.namelist():
            if entry.endswith(".keyframes.xml"):
                for frame in ET.fromstring(archive.read(entry)).findall(".//{*}keyframe"):
                    offset = frame.find("{*}offset")
                    frames.append((frame.get("time"), offset.get("x"), offset.get("y")) if offset is not None
                                  else (frame.get("time"),))
        return layers, projection, sorted(frames)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("document")
    parser.add_argument("--reference")
    parser.add_argument("--pixel-tolerance", type=int, choices=range(2), default=0)
    options = parser.parse_args()
    result = inspect(options.document)
    if options.reference:
        reference = inspect(options.reference)
        if reference[0] != result[0] or reference[2] != result[2]:
            parser.error("Layer properties or keyframes differ from reference")
        if reference[1] != result[1]:
            from PIL import Image, ImageChops
            before, after = [Image.open(BytesIO(data)).convert("RGBA") for data in (reference[1], result[1])]
            if before.size != after.size:
                parser.error("Merged image sizes differ")
            delta = ImageChops.difference(before, after).getextrema()
            print("Maximum channel differences:", [high for _, high in delta])
            if delta[3][1] or any(high > options.pixel_tolerance for _, high in delta[:3]):
                parser.error("Merged image differs from reference")
    for layer in result[0]:
        print(*layer)
    print("Keyframes:", result[2])
    print("Projection SHA-256:", hashlib.sha256(result[1]).hexdigest())
