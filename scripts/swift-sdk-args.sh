# Sourced by scripts/build.sh and scripts/test-sdk-version.sh: SWIFT_SDK_ARGS, the `swift build` arguments that give
# the link step the macOS SDK as -isysroot. Xcode 27.2's Swift driver passes the SDK to clang as --sysroot, and clang
# reads the SDK's version only from -isysroot (or SDKROOT, which Swift Build doesn't pass on), so ld recorded the
# deployment target (14.0) as the SDK and AppKit gave Cra macOS 14's windows: 0.1.59's flat, small traffic lights on
# macOS 26 (GitHub #876). scripts/check-sdk-version.sh catches a binary that still says otherwise.
MACOS_SDK="$(xcrun --sdk macosx --show-sdk-path)"
SWIFT_SDK_ARGS=(-Xswiftc -Xclang-linker -Xswiftc -isysroot -Xswiftc -Xclang-linker -Xswiftc "$MACOS_SDK")

# Standalone Command Line Tools have the model runtime but no @Generable plug-in or asset compiler.
# The SDK probes need neither. Distribution builds always use the Xcode tools.
cra_app_sdk_args() {
  local icon
  ICON_RESOURCES=""
  if [ "${CRA_RELEASE:-}" = 1 ] || xcrun --find actool >/dev/null 2>&1; then return 0; fi
  ICON_RESOURCES="${CRA_ICON_RESOURCES:-vendor/cra-icons}"
  if [ -z "${CRA_ICON_RESOURCES:-}" ] && [ ! -d "$ICON_RESOURCES" ]; then ICON_RESOURCES=/Applications/Cra.app/Contents/Resources; fi
  for icon in Assets.car AppIcon.icns app-icons/segments-glass.png; do
    if [ ! -s "$ICON_RESOURCES/$icon" ]; then
      echo "Missing $icon. Set CRA_ICON_RESOURCES to a matching Cra.app/Contents/Resources." >&2
      return 1
    fi
  done
  python3 -I scripts/clt-models.py build/clt || return 1
  SWIFT_SDK_ARGS+=(-Xswiftc -vfsoverlay -Xswiftc "$PWD/build/clt/models.json")
}

# Only take the files normally produced by the asset compiler. The checkout owns the other pictures.
cra_copy_compiled_icons() {
  local dest="$1" ids id picture pane
  local layered=("$ICON_RESOURCES/app-icons/segments-glass.png")
  ids="$(python3 scripts/make-layered-app-icons.py --list)" && [ -n "$ids" ] || return 1
  for id in $ids; do
    picture="$id.png"
    if [ -f "resources/app-icons/$picture" ]; then picture="$id-glass.png"; fi
    pane="$ICON_RESOURCES/app-icons/$id.prefPane"
    if [ "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIconName' "$pane/Contents/Info.plist" 2>/dev/null)" != "AppIcon-$id" ] ||
       [ ! -s "$pane/Contents/Resources/Assets.car" ] || [ ! -s "$ICON_RESOURCES/app-icons/$picture" ]; then
      echo "Missing or mismatched $id. Set CRA_ICON_RESOURCES to a matching Cra.app/Contents/Resources." >&2
      return 1
    fi
    layered+=("$pane" "$ICON_RESOURCES/app-icons/$picture")
  done
  cp -R "${layered[@]}" "$dest/"
}
