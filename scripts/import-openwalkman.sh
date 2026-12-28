#!/usr/bin/env bash
set -euo pipefail

UPSTREAM_URL="https://github.com/ExelecAKL/OpenWalkman.git"
UPSTREAM_REF="${OPENWALKMAN_REF:-main}"
WORK_DIR="${RUNNER_TEMP:-/tmp}/openwalkman-import"
SOURCE_DIR="$WORK_DIR/source"

rm -rf "$WORK_DIR"
git clone --depth 1 --branch "$UPSTREAM_REF" "$UPSTREAM_URL" "$SOURCE_DIR"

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

if [[ -d "$SOURCE_DIR/assets" ]]; then
  rm -rf engine/openwalkman/assets
  cp -a "$SOURCE_DIR/assets" engine/openwalkman/assets
fi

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
if [[ -d "$SOURCE_DIR/native/android/res" ]]; then
  cp -a "$SOURCE_DIR/native/android/res/." app/src/main/res/
fi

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
Ref: main (resolved at workflow execution time)
License and upstream notices are retained in ../../licenses/openwalkman/.

Sony trademarks, third-party marks/artwork and bundled fonts are excluded from this integration.
EOF

git add engine/openwalkman licenses/openwalkman app/src/main/java/app/wm/nativeplayer app/src/main/res
if git diff --cached --quiet; then
  echo "No upstream source changes to commit."
  exit 0
fi
git -c user.name="github-actions[bot]" -c user.email="41898282+github-actions[bot]@users.noreply.github.com" \
  commit -m "Import OpenWalkman Rust engine and Android bridge"
git push origin "HEAD:${GITHUB_REF_NAME}"
