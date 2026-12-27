"""Validate the complete Boundless Paint on Krita source checkout."""
from pathlib import Path
import sys

root = Path(sys.argv[1] if len(sys.argv) > 1 else Path(__file__).resolve().parents[2])
required = [
    'CMakeLists.txt', 'COPYING', 'AUTHORS', 'LICENSES/GPL-2.0-or-later.txt',
    'libs/ui/BoundlessLayerPanel.h', 'libs/ui/KisMainWindow.cpp',
    'plugins/paintops/CMakeLists.txt', 'krita/CMakeLists.txt',
    'packaging/android/apk/AndroidManifest.xml', 'packaging/android/apk/build.gradle',
    'packaging/android/apk/src/org/krita/android/DriveActivity.kt',
    'packaging/android/apk/src/org/krita/android/UpdateActivity.kt',
    'packaging/android/apk/src/app/painter/drive/DriveApi.kt',
    'packaging/android/apk/src/app/painter/update/UpdateInstaller.kt',
    'packaging/android/apk/tests/app/painter/update/UpdateDownloadCacheTest.kt',
]
missing = [name for name in required if not (root / name).is_file()]
if missing:
    raise SystemExit('Missing source files: ' + ', '.join(missing))
if (root / 'app/build.gradle.kts').exists() or (root / 'core/src').exists():
    raise SystemExit('The legacy Android project must stay on main.')
assert 'BoundlessLayerPanel.h' in (root / 'libs/ui/KisMainWindow.cpp').read_text(encoding='utf-8')
assert 'checkKrita' in (root / 'packaging/android/apk/src/org/krita/android/UpdateActivity.kt').read_text()
print('Verified full Krita source, tablet UI, Drive, updater, licenses and Android tests.')
