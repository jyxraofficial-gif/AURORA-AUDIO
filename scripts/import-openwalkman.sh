#!/usr/bin/env bash
set -euo pipefail

UPSTREAM_URL="https://github.com/ExelecAKL/OpenWalkman.git"
UPSTREAM_COMMIT="${OPENWALKMAN_COMMIT:?Set OPENWALKMAN_COMMIT to a pinned upstream SHA}"
MARKER_FILE=".openwalkman-upstream-commit"
WORK_DIR="${RUNNER_TEMP:-/tmp}/openwalkman-import-$UPSTREAM_COMMIT"
SOURCE_DIR="$WORK_DIR/source"

if [[ -f "$MARKER_FILE" ]] && [[ "$(tr -d '\r\n' < "$MARKER_FILE")" == "$UPSTREAM_COMMIT" ]]; then
  echo "OpenWalkman upstream $UPSTREAM_COMMIT is already imported; skipping."
  exit 0
fi

rm -rf "$WORK_DIR"
mkdir -p "$SOURCE_DIR"
git -C "$SOURCE_DIR" init -q
git -C "$SOURCE_DIR" remote add origin "$UPSTREAM_URL"
git -C "$SOURCE_DIR" fetch --depth 1 origin "$UPSTREAM_COMMIT"
git -C "$SOURCE_DIR" checkout --detach FETCH_HEAD
RESOLVED_COMMIT="$(git -C "$SOURCE_DIR" rev-parse HEAD)"
if [[ "$RESOLVED_COMMIT" != "$UPSTREAM_COMMIT" ]]; then
  echo "::error::Fetched OpenWalkman $RESOLVED_COMMIT, expected $UPSTREAM_COMMIT"
  exit 1
fi

# Keep the upstream license/notice alongside imported code.
mkdir -p licenses/openwalkman
for f in LICENSE NOTICE THIRD_PARTY_LICENSES.md; do
  if [[ -f "$SOURCE_DIR/$f" ]]; then cp "$SOURCE_DIR/$f" "licenses/openwalkman/$f"; fi
done

# Import the Rust workspace root and native Android crate. The native crate's
# wm-player dependency is a path dependency on the upstream workspace root.
if [[ -d "$SOURCE_DIR/native" && -f "$SOURCE_DIR/Cargo.toml" && -d "$SOURCE_DIR/src" ]]; then
  mkdir -p engine/openwalkman
  rm -rf engine/openwalkman/native engine/openwalkman/src
  cp -a "$SOURCE_DIR/native" engine/openwalkman/native
  cp -a "$SOURCE_DIR/src" engine/openwalkman/src
  cp "$SOURCE_DIR/Cargo.toml" engine/openwalkman/Cargo.toml
else
  echo "::error::Upstream native/ directory not found"
  exit 1
fi

# The Android native crate expects its assets adjacent to native/src (not at
# the upstream workspace root). Preserve UI/device artwork; the build script
# intentionally selects only Android-safe asset folders.
test -d "$SOURCE_DIR/native/assets" || {
  echo "::error::Upstream native/assets directory missing"; exit 1;
}
rm -rf engine/openwalkman/native/assets
cp -a "$SOURCE_DIR/native/assets" engine/openwalkman/native/assets

# Import the complete Android NativeActivity bridge, media service, receivers,
# providers and widget classes (the activity references several companions).
mkdir -p app/src/main/java/app/wm/nativeplayer
find "$SOURCE_DIR/native/android" -maxdepth 1 -type f -name '*.java' -print0 |
  while IFS= read -r -d '' java_file; do
    cp "$java_file" app/src/main/java/app/wm/nativeplayer/
  done
for class in WmActivity.java WmMediaService.java; do
  test -f "app/src/main/java/app/wm/nativeplayer/$class" || {
    echo "::error::Required upstream Android class $class was not found"; exit 1;
  }
done
# Resource references generated in this app use the app namespace, not the upstream package.
python3 - <<'PY'
from pathlib import Path
for p in Path("app/src/main/java/app/wm/nativeplayer").glob("*.java"):
    s = p.read_text()
    if "R." in s and "import com.aurora.audio.R;" not in s:
        s = s.replace("package app.wm.nativeplayer;", "package app.wm.nativeplayer;\\n\\nimport com.aurora.audio.R;", 1)
        p.write_text(s)
PY
if [[ -d "$SOURCE_DIR/native/android/res" ]]; then
  cp -a "$SOURCE_DIR/native/android/res/." app/src/main/res/
fi
# Replace the existing Compose launcher with the upstream NativeActivity.
python3 - <<'PY'
from pathlib import Path
import re

p = Path("app/src/main/AndroidManifest.xml")
s = p.read_text()

# Remove either launcher declaration before inserting exactly one NativeActivity.
s = re.sub(
    r'\s*<activity\s+android:name="(?:\.MainActivity|app\.wm\.nativeplayer\.WmActivity)"[\s\S]*?</activity>',
    '',
    s,
)
activity = """        <activity
            android:name="app.wm.nativeplayer.WmActivity"
            android:exported="true"
            android:launchMode="singleTask"
            android:alwaysRetainTaskState="true"
            android:windowSoftInputMode="adjustNothing"
            android:configChanges="orientation|keyboardHidden|keyboard|screenSize|smallestScreenSize|screenLayout|uiMode|density">
            <meta-data android:name="android.app.lib_name" android:value="wm_native" />
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
"""
if 'android:name="app.wm.nativeplayer.WmActivity"' in s:
    raise SystemExit("Unexpected WmActivity remained after launcher normalization")
s = s.replace("</application>", activity + "    </application>")

permissions = [
    "android.permission.INTERNET",
    "android.permission.ACCESS_WIFI_STATE",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.CHANGE_WIFI_MULTICAST_STATE",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK",
    "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
]
missing = [name for name in permissions if f'android:name="{name}"' not in s]
if missing:
    block = "".join(f'    <uses-permission android:name="{name}" />\n' for name in missing)
    s = s.replace("    <application", block + "    <application", 1)

# Replace any legacy playback-service declaration with the upstream service.
s = re.sub(r'\\s*<service\\s+android:name="(?:\\.AuroraPlaybackService|app\\.wm\\.nativeplayer\\.WmMediaService)"[\\s\\S]*?</service>', '', s)
service = """        <service
            android:name="app.wm.nativeplayer.WmMediaService"
            android:exported="false"
            android:stopWithTask="false"
            android:foregroundServiceType="mediaPlayback" />
"""
s = s.replace("</application>", service + "    </application>")
s = s.replace('android:theme="@android:style/Theme.Material.Light.NoActionBar"',
              'android:theme="@android:style/Theme.DeviceDefault.NoActionBar"')
p.write_text(s)
PY

# Remove restricted third-party/Sony marks and fonts. Replace compile-time
# proprietary font/icon references before deleting those assets.
python3 - <<'PY'
from pathlib import Path
import re
p = Path("engine/openwalkman/native/src/app.rs")
s = p.read_text()
s = re.sub(r"fn build_fonts\(include_system_fallbacks: bool\) -> FontDefinitions \{.*?\n\}", 
           "fn build_fonts(_include_system_fallbacks: bool) -> FontDefinitions {\n    FontDefinitions::default()\n}", s, count=1, flags=re.S)
s = re.sub(r"/// Zero-panic SFNT.*?\n\}\n\n", "", s, count=1, flags=re.S)
s = re.sub(r"    #\[test\]\n    fn sfnt_validator_accepts_embedded_sst_and_rejects_junk\(\) \{.*?\n    \}\n", "", s, count=1, flags=re.S)
p.write_text(s)
p = Path("engine/openwalkman/native/src/lib.rs")
s = p.read_text()
s = s.replace('    let icon = eframe::icon_data::from_png_bytes(include_bytes!("../assets/icon.png")).unwrap();\n', '')
s = s.replace('        .with_icon(icon);', ';')
p.write_text(s)
PY
find engine/openwalkman/native/assets app/src/main/res -type f 2>/dev/null \
  | grep -Ei '(sony|playstation|ps[45]_|third[-_ ]party|thirdparty|brand[-_]sony)' \
  | while IFS= read -r file; do rm -f "$file"; done
find engine/openwalkman/native/assets app/src/main/res -type f \( \
  -iname '*.ttf' -o -iname '*.otf' -o -iname '*.woff' -o -iname '*.woff2' \
  \) -delete

cat > engine/openwalkman/UPSTREAM.md <<'EOF'
# OpenWalkman source import

Imported from https://github.com/ExelecAKL/OpenWalkman
Pinned upstream commit: cbe6d2b00ecd3d48089c2d7d3a9eb2deb99a33ae
License and upstream notices are retained in ../../licenses/openwalkman/.

Sony trademarks, third-party marks/artwork and bundled fonts are excluded from this integration.
EOF

printf '%s\\n' "$UPSTREAM_COMMIT" > "$MARKER_FILE"
git add "$MARKER_FILE" engine/openwalkman licenses/openwalkman app/src/main/java/app/wm/nativeplayer app/src/main/res
if git diff --cached --quiet; then
  echo "No upstream source changes to commit."
  exit 0
fi
git -c user.name="github-actions[bot]" -c user.email="41898282+github-actions[bot]@users.noreply.github.com" \
  commit -m "Import OpenWalkman Rust engine and Android bridge"
git push origin "HEAD:${GITHUB_REF_NAME}"
