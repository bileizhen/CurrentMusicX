set -eu
app=$(cat build/latest)
version=1.6.31
out="$O/Mac-1.6.31"
mkdir -p "$out"
mode="${MACOS_SIGN_MODE:---local}"
stage=$(mktemp -d)
trap 'rm -rf "$stage" "$stage.zip"' EXIT
touch "$stage/.metadata_never_index"
ditto "$app" "$stage/CurrentMusic.app"
bundle="$stage/CurrentMusic.app"
if [[ "$mode" == --publish ]];then
 jpackage --type app-image --app-image "$bundle" --mac-sign --mac-signing-key-user-name "$SIGNING_NAME"
 codesign -dv --verbose=4 "$bundle" 2>&1 |grep 'Authority=Developer ID Application:'
 ditto -c -k --keepParent "$bundle" "$stage.zip"
 xcrun notarytool submit "$stage.zip" --keychain-profile "$NOTARY_PROFILE" --wait
 xcrun stapler staple "$bundle"
 spctl --assess --type execute "$bundle"
fi
codesign --verify --deep --strict "$bundle"
ln -s /Applications "$stage/Applications"
dmg="$out/CurrentMusic-$version-arm64.dmg"
for attempt in 1 2 3; do
 if hdiutil create -srcfolder "$stage" -volname "CurrentMusic $version" -fs HFS+ -format UDZO -imagekey zlib-level=9 "$dmg"; then
  break
 fi
 rm -f "$dmg"
 if [ "$attempt" -eq 3 ]; then
  exit 1
 fi
 sleep 3
done
if [[ "$mode" == --publish ]];then
 codesign --timestamp --sign "Developer ID Application: $SIGNING_NAME" "$dmg"
 xcrun notarytool submit "$dmg" --keychain-profile "$NOTARY_PROFILE" --wait
 xcrun stapler staple "$dmg"
 xcrun stapler validate "$dmg"
fi
hdiutil verify "$dmg"
ditto "$bundle" "$out/CurrentMusic.app"
codesign --verify --deep --strict "$out/CurrentMusic.app"
(cd "$out" && shasum -a 256 *.dmg > SHA256SUMS)
