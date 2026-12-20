set -e
clang -fobjc-arc -O2 -dynamiclib -mmacosx-version-min=13.0 -Wno-deprecated-declarations -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/darwin" Audio.m -framework MediaPlayer -framework Foundation -framework AppKit -framework AVKit -framework AVFoundation -framework CoreVideo -framework CoreMedia -framework ImageIO -o libCurrentAudio.dylib
