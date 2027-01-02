"""Regression tests for the KRA round-trip checker."""
from io import BytesIO
from pathlib import Path
from runpy import run_path
import unittest
from zipfile import ZipFile


inspect = run_path(str(Path(__file__).with_name("check-document.py")))["inspect"]


def document(layers):
    data = BytesIO()
    with ZipFile(data, "w") as archive:
        archive.writestr("maindoc.xml", f"<DOC><IMAGE><layers>{layers}</layers></IMAGE></DOC>")
        archive.writestr("mergedimage.png", b"identical projection")
    return inspect(data)


class DocumentTest(unittest.TestCase):
    def test_rgba_default_channel_locks_survive_reload(self):
        def paint_layer(flags):
            return document(f'<layer nodetype="paintlayer" colorspacename="RGBA" channellockflags="{flags}"/>')

        self.assertEqual(paint_layer(""), paint_layer("1111"))
        self.assertNotEqual(paint_layer(""), paint_layer("1110"))
        self.assertNotEqual(paint_layer(""), paint_layer("111"))

    def test_layer_moved_out_of_group_with_unchanged_order_and_pixels(self):
        layer = '<layer name="Paint"><masks><mask name="Mask"/></masks></layer>'
        grouped = document(f'<layer name="Group"><layers>{layer}</layers></layer>')
        separate = document(f'<layer name="Group"/>{layer}')
        self.assertNotEqual(grouped, separate)
        self.assertEqual([row[0] for row in grouped[0]], [0, 1, 2])

    def test_hidden_layer_offset_still_matters(self):
        original = document('<layer name="Paint" visible="0" x="0"/>')
        moved = document('<layer name="Paint" visible="0" x="42"/>')
        self.assertNotEqual(original, moved)


if __name__ == "__main__":
    unittest.main()
