"""Fail before upload if the artifact is not the isolated invitation preview."""
from pathlib import Path
import subprocess
import sys

apk, aapt, build_config = map(Path, sys.argv[1:])
config = build_config.read_text(encoding="utf-8")
required = (
    'APPLICATION_ID = "com.nuvio.livetv.trial"',
    'TRIAL_ENABLED = true',
    'VERSION_CODE = 107122',
    'FEATURE_IN_APP_UPDATES_ENABLED = false',
    'VERSION_NAME = "1.0.0-beta.4-trial"',
)
for marker in required:
    if marker not in config:
        raise SystemExit("Trial build configuration check failed: " + marker)
badging = subprocess.check_output([str(aapt), "dump", "badging", str(apk)], text=True)
if not any(line.startswith("package: name='com.nuvio.livetv.trial'") and "versionName='1.0.0-beta.4-trial'" in line and "versionCode='107122'" in line for line in badging.splitlines()):
    raise SystemExit("APK package or version is not the dedicated trial.")
for prefix in ("application-label:", "launchable-activity:"):
    rows = [line for line in badging.splitlines() if line.startswith(prefix)]
    if not rows or not all("epiSLATE Trial" in line for line in rows):
        raise SystemExit("APK application/launcher label is not epiSLATE Trial.")
print("Verified trial package, version, launcher name, activation flag, and disabled beta updates.")

# Verify preset is actually packaged in this dedicated trial artifact.
import json
import zipfile
with zipfile.ZipFile(apk) as archive:
    preset = json.loads(archive.read('assets/trial-preset.json'))
assert preset['version'] == 1 and len(preset['addonUrls']) == 3
assert len(preset['collections']) == 4
discover = next(row for row in preset['collections'] if row['title'] == 'DISCOVER')
assert len(discover['folders']) == 4
assert preset['discoverCatalogsRevision'] == '2026-11-22'
assert preset['qualityCatalogsRevision'] == '2026-11-22-v05'
assert preset['newReleasesCatalogsRevision'] == '2026-11-30'
assert {folder['title']: len(folder['sources']) for folder in discover['folders']} == {
    'New Releases': 3, 'Coming Soon': 2, 'AI Picks': 0, 'Trending': 0,
}
import hashlib
assert hashlib.sha256(json.dumps(preset['collections'], sort_keys=True, separators=(',', ':')).encode()).hexdigest() == '8f1776ac325956d932d92748410f314eae08ae38c155dd3775f61adc32ba0310'
assert hashlib.sha256(json.dumps(preset['addonUrls'], separators=(',', ':')).encode()).hexdigest() == 'a167facd556f1050447218ff81283b243f5213022a3b9f3b0113a49accf61b08'
print('Verified packaged trial preset and restricted Discover sources.')

assert hashlib.sha256(json.dumps(preset['hiddenHomeCatalogs'], sort_keys=True, separators=(',', ':')).encode()).hexdigest() == 'f991fd101c2a69529ee913b1725f56d699f9d09e6d136787ec7ef3d2c5fa22cd'
nr = next(folder for folder in discover['folders'] if folder['id'] == 'folder-bc-734b38fd11b8')
assert [(source['type'], source['catalogId']) for source in nr['sources']] == [('movie', 'mdblist.246408'), ('series', 'mdblist.246409'), ('series', 'mdblist.246416')]

assert preset['streamProvidersRevision'] == '2026-12-01'
assert [p['displayName'] for p in preset['streamProviders']] == ['1080p', '4K']
assert all(p['addonUrl'] in preset['addonUrls'] for p in preset['streamProviders'])
