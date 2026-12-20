set -e
export PATH="$JAVA_HOME/bin:$PATH"
mkdir -p Current.iconset
for n in 16 32 128 256 512; do
 sips -s format png -z "$n" "$n" icon.png --out "Current.iconset/icon_${n}x${n}.png" >/dev/null
 sips -s format png -z $((2*n)) $((2*n)) icon.png --out "Current.iconset/icon_${n}x${n}@2x.png" >/dev/null
done
iconutil -c icns Current.iconset
bash native.sh
bash gradlew releaseDist
mkdir -p build/package
dest=$(mktemp -d "$PWD/build/package/pack.XXXXXX")
jpackage --type app-image --dest "$dest" --input build/releaseDist --main-jar CurrentMusicMac.jar --main-class MainKt --name CurrentMusic --app-version 1.6.31 --vendor "CurrentMusicX Community" --mac-package-identifier io.github.currencortex.music.mac.preview --icon Current.icns --java-options '-Dcmx.home=$APPDIR' --java-options '-Dapple.awt.application.appearance=NSAppearanceNameDarkAqua' --java-options '-Xmx768m' --jlink-options '--strip-debug --no-man-pages --no-header-files --compress=zip-9 --exclude-files=glob:**/lib/fonts/**' --add-modules java.desktop,java.logging,jdk.unsupported,jdk.crypto.ec,java.management,java.xml,jdk.management,java.compiler,java.prefs,jdk.charsets
plist="$dest/CurrentMusic.app/Contents/Info.plist"
plutil -replace LSMinimumSystemVersion -string 13.0 "$plist"
plutil -replace LSApplicationCategoryType -string public.app-category.music "$plist"
plutil -remove NSMicrophoneUsageDescription "$plist" || true
codesign --force --deep --sign - "$dest/CurrentMusic.app"
codesign --verify --deep --strict "$dest/CurrentMusic.app"
echo "$dest/CurrentMusic.app" > build/latest
