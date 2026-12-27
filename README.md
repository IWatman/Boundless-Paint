# Boundless Paint on Krita

This branch contains the complete modified Krita 5.2.9 source for the Android tablet edition of Boundless Paint.
The painting engines, canvas, document model and tablet panels use C++ and Qt.
Kotlin handles Android Google Drive authorization, backup and GitHub APK updates.

The original Kotlin painting application remains on [main](https://github.com/IWatman/Boundless-Paint/tree/main).

## Source

- Krita upstream revision `ac6cae86d02ce033e81f20f70fdda10aa4fd8dfb`, tag `v5.2.9`
- [Original Krita README](README.upstream.md)
- [Upstream source and attribution](UPSTREAM.md)
- [Android build and verification](tools/krita/README.md)
- [Product scope](docs/krita-product-scope-ru.md)

Edit Krita directly in `libs/`, `plugins/`, `krita/` and `packaging/`.
The tablet layer panel is `libs/ui/BoundlessLayerPanel.h`.
Android integrations are in `packaging/android/apk/src/` and their unit tests are in `packaging/android/apk/tests/`.
There is no source download or patch-application step in the project build.

## License

Krita's copyright notices, `AUTHORS`, `COPYING` and `LICENSES/` are retained.
Consult those files and individual source headers for the applicable licenses.
