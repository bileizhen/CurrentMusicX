# Third-party notices

## Signature launch handwriting

The optional Signature launch style renders the current account name offline using the unmodified `fonts/parisienne/glyphData.json` and `fonts/lxgw-wenkai/glyphData.json` datasets from Tegaki 1.1.0 (https://github.com/gkurt/tegaki; package https://registry.npmjs.org/tegaki/-/tegaki-1.1.0.tgz). No remote script, WebView or username upload is used. The Android renderer interpolates the bundled centre lines and pressure values; it does not trace glyph outlines. The Parisienne data covers 90 characters; the WenKai data covers 1,110 characters. Unsupported grapheme clusters use the installed glyphs with a short dissolve, rather than invented handwriting strokes.

Tegaki: Copyright (c) 2026 Gokhan Kurt, MIT; the upstream notice is bundled as `legal/TEGAKI-MIT.txt`. Parisienne: Copyright (c) 2012 by Brian J. Bonislawsky DBA Astigmatic (AOETI), reserved name Parisienne, SIL Open Font License 1.1 (`legal/Parisienne-OFL.txt`). LXGW WenKai: Copyright 2021-2026 LXGW and Copyright 2020 The Klee Project Authors, SIL Open Font License 1.1 (`legal/LXGW-WenKai-OFL.txt`). The font-derived stroke data remains under the corresponding font license.


## FlClash reusable glass controls

The reusable Kotlin/Compose controls in `ui/component/nativeui/` adapt the button press/stretch, rubber-band tracking, popup morph/return, carried press, drag selection, submenu dwell/unfold and switch geometry from [chen08209/FlClash](https://github.com/chen08209/FlClash), GPL-3.0, commit `7fd417fb9a9a277c6a9339a8ac87f907df7c25f7`.

Sources: `lib/ui/navigation_dock.dart` (`ElasticPress`), `lib/ui/popup.dart`, `lib/ui/button.dart`, `lib/ui/switch.dart`, `lib/ui/motion.dart`, `lib/ui/liquid_glass.dart`, `lib/ui/goo.dart`, `lib/ui/list.dart`, `lib/ui/list_selected.dart`, `lib/ui/card.dart`, `lib/ui/setting.dart`, `lib/ui/metrics.dart`, `lib/ui/typography.dart`, `lib/ui/scaffold.dart`, `lib/ui/sheet_header.dart`, `lib/views/theme.dart`, `lib/views/font_family.dart`, `lib/common/system_fonts.dart`, `lib/views/theme_preview.dart`, `lib/widgets/palette.dart`, `lib/ui/theme_cross_fade.dart`, `lib/ui/segmented_control.dart`, `lib/ui/icons/app_glyphs.dart`, `lib/ui/color.dart`, `lib/common/constant.dart`, and `shaders/liquid_glass.frag`. Copyright chen08209 and FlClash contributors. The port maps Flutter layout, pointer and paint APIs to Compose and translates the ultra optical profile to AGSL over the native backdrop capture. The Gaussian frost uses the native capture and Compose circular corners replace Flutter rounded superellipses. Update and settings adapters supply only application-specific labels and callbacks. The appearance preview keeps the upstream frame sizing and transitions; the interface scenes and demonstration artwork are drawn from CurrentMusic layouts, not FlClash screens. Settings pages share the upstream list metrics and typography hierarchy, grouped surfaces, value-anchored option menus and the same reusable glass controls. The font page and Android family discovery additionally follow `lib/views/font_family.dart` (blob `2271b7044ed7a8be8e83316587c3554d06c85683`) and `lib/common/system_fonts.dart` (blob `f19d148f6b44f22d2d3e2b43c901e5c0e003ed85`) from upstream main, retrieved 2026-10-31; native font-file loading and private font imports are CurrentMusic additions. The docked search additionally ports `lib/ui/search_field.dart` (blob `7c41d0ba9cd1670288a22995ce14840bf522db0e`), `_buildDockedSearch` in `lib/ui/scaffold.dart` (blob `9ae9c661fe9597dd5400aee8a0c8971416635321`), `lib/common/search.dart` (blob `d3066edca5b68968c8ab73e59101bc67a40568aa`), and the associated GooSurface, typography and inset metrics retrieved on the same date. The input field, clear/cancel behaviors, multi-term matching, 48 dp surface, 16 dp margins and 450 ms spring follow these sources; Flutter APIs are translated to Compose. The reusable toolbar search additionally adapts `AccessView` in `lib/views/access.dart` (blob `cb47fd70aaddcebbd23dd68b3b8eefec101cb2b8`) and the grouped `_BarSearch`, `_SearchMove`, `_SearchOrigin`, `_SearchLead` and `_SearchSwell` paths in the same scaffold blob, retrieved 2026-11-01. Its 44 dp panes, 12 dp gaps, staggered fades, spring growth and grouped return follow upstream; it shares the native search editor and glass material with docked search. Original GPL-3.0 terms continue to apply; the full license is included with this application and its corresponding source.

## FlClash dialog glass material

The shared dialog and bottom-sheet optical material additionally follows `lib/ui/dialog.dart` (`_AlertGlass`), `LiquidGlassStyle.alert`, `LiquidGlassRim.alert`, and `menuShadows` in `lib/ui/liquid_glass.dart` from FlClash commit `7fd417fb9a9a277c6a9339a8ac87f907df7c25f7`. The native adapter reuses the existing AGSL optical pass with 16 dp alert frost, menu tint/contrast/saturation and brightness, the alert edge profile, and the wide shadow. Existing Android presentation, layout and dismissal remain native. GPL-3.0 terms apply as above.

## Native NetEase task center references

The native Kotlin task center uses the existing NetEase transport. Feature organization was informed by [ncmm](https://github.com/3899/ncmm) (MIT); task endpoint and response field behavior follows the community-documented NetEase web/desktop request protocol and [chaunsin/netease-cloud-music](https://github.com/chaunsin/netease-cloud-music) (MIT). No Go executable, WebUI, multi-account playback automation, or simulated playback implementation is embedded.

This template uses the following libraries at runtime:

- MaterialKolor color utilities by Jordond and Google contributors (`com.materialkolor:material-color-utilities`), Apache-2.0; used for the FlClash HCT theme-color adaptation.
- COUI 2.1 (ColorOS 17 component kit) by suqi8 and contributors (`io.github.suqi8.coui.kmp`), Apache-2.0: https://github.com/suqi8/coui.
- AndroidX / Jetpack Compose, under the Apache License 2.0.
- AndroidX WorkManager provides persistent, cancellable song-download tasks (Apache-2.0).
- Jaudiotagger 3.0.1 by JThink / Paul Taylor, Raphael Slinckx and contributors is used under LGPL-2.1-or-later (the LGPL-3.0 option). Unmodified source: https://repo.maven.apache.org/maven2/net/jthink/jaudiotagger/3.0.1/jaudiotagger-3.0.1-sources.jar. The complete LGPL text is bundled in `legal/LGPL-3.0.txt`. The public application's Gradle source and build instructions allow rebuilding with a modified/replacement library; no library modifications are distributed. The Android artwork adapter is in `core/download/SongDownloadMetadata.kt`.
- Kotlin and kotlinx.coroutines by JetBrains and contributors, Apache-2.0.
- Material Icons by Google, Apache-2.0.
- Player controls use Google's Material Symbols Rounded vectors, Apache-2.0, from
  https://github.com/google/material-design-icons/tree/737e3324305806514d7909874fa1818ae1808232/symbols/android.
  Only the selected 24px XML assets are bundled; their source URLs remain in each resource header.
  The theme-attribute tint is removed so Compose can apply the player's animated tint.
- Coil (including animated image decoders) by Coil contributors, Apache-2.0: https://github.com/coil-kt/coil.
- ZXing QR encoder by ZXing authors, Apache-2.0: https://github.com/zxing/zxing. Copyright 2008 ZXing authors. Used for native login QR generation; the Apache-2.0 license is available offline with the notices.
- Lyricon provider SDK 0.1.85 by Proify, Tomakino and contributors (`io.github.proify.lyricon:provider`), Apache-2.0: https://github.com/tomakino/lyricon. Used only to publish the current song, timed lyrics and playback position to an installed Lyricon (词幕) module over local Binder IPC.
- Eclipse Paho MQTT v5 Java client 1.2.5 by the Eclipse Paho contributors, Eclipse Public License 2.0 or Eclipse Distribution License 1.0; used only to receive the QQ Music QR-login MQTT handoff. Source and license details: https://github.com/eclipse-paho/paho.mqtt.java.

## Floating Bottom Bar and Liquid Glass

`FloatingBottomBar.kt`, `liquid/{CombinedBackdrop,InnerShadow,Lens,Vibrancy}.kt`, `miuix/animation/{DampedDragAnimation,InteractiveHighlight}.kt` and `miuix/modifier/DragGestureInspector.kt` were ported from the user's local 123PanX / LeiFetch implementation. Package names were adapted for this template; the original attribution headers remain in each file.

The source chain runs through LeiFetch / XBlocker to SukiSU-Ultra v4.1.3 (`0ca744a`), GPL-3.0. The underlying liquid glass examples are derived from compose-miuix-ui/miuix and Kyant0/AndroidLiquidGlass, Apache-2.0. Original copyrights and licenses continue to apply; the combined template remains GPL-3.0-only.

- LeiFetch: https://github.com/bileizhen/LeiFetch
- SukiSU-Ultra: https://github.com/SukiSU-Ultra/SukiSU-Ultra/tree/v4.1.3
- MIUIX examples: https://github.com/compose-miuix-ui/miuix
- Liquid glass helpers: https://github.com/Kyant0/AndroidLiquidGlass

The quantized sensor-light adapter was adapted from 123PanX's `ui/util/TiltLightDirection.kt`, GPL-3.0. It avoids recomposition for insignificant sensor changes.

The Gradle Wrapper is distributed under Apache-2.0. Its generated launch scripts retain their upstream copyright notices.

Full GPL-3.0 and Apache-2.0 texts are packaged in `app/src/main/assets/legal/` and accessible offline from the About page. APK recipients can obtain the corresponding application source and build instructions from the configured GitHub project link.

## Shared settings, About, diagnostic and update UI

The saveable page stack, Navigation 3 NavDisplay navigation and non-predictive NavigationBackHandler fallback in `ui/CurrentMusicApp.kt` are adapted from local XBlocker `ui/MainActivity.kt`, whose navigation pattern derives from SukiSU-Ultra v4.1.3 (`0ca744a`), GPL-3.0-only. CurrentMusic owns gesture seeking, cancellation, settling, corner clipping and dimming. Dialogs are hosted once outside navigation entries and retain back-event priority.

The phone theme preview, icon paths, appearance layout, LeiFetch About logo/fade layout, grouped member layout, QQ avatar rows, member dialogs, AnimatedList entry motion and blurred bars, animated About background shaders, bottom dialogs and update Markdown renderer are adapted from the local 123PanX / LeiFetch / XBlocker / SukiSU-Ultra source chain. GPL-3.0-only attribution headers are retained. CurrentMusic branding and product configuration replace application-specific data.

The contributor bubble wall, its pan/zoom/momentum geometry, and the contributor-name wordmark are adapted from [eltavine/Duck-Detector-Refactoring](https://github.com/eltavine/Duck-Detector-Refactoring) through SukiSU-Nova's `ContributorWall.kt` and `ContributorNameWordmark.kt`. Copyright 2026 Duck Apps Contributor, Apache-2.0. The native adaptation maps Material theme surfaces to the app's COUI colors and replaces GitHub avatar loading with the existing QQ avatar loader; the hexagonal packing, edge compression, momentum settling and character-filled wordmark follow the upstream implementation.

The cancellable HTTPS download and verification helper is adapted from 123PanX `UpdateDownloader.kt`, originally XBlocker `data/AppUpdates.kt`. OkHttp and Okio are used under Apache-2.0. The upstream helper's MIT permission follows:

MIT License

Copyright (c) 2026 XBlocker contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

## CurrentMusic legacy behavior and API contracts

MIT License

Copyright (c) 2026 Rcst20

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.


## LXGW WenKai lyric font

LXGW WenKai Regular and Medium v1.522 (WOFF2 packaging, no glyph subsetting, original TTF checksums below) by LXGW and The Klee Project Authors.
Source: https://github.com/lxgw/LxgwWenKai/releases/tag/v1.522
Bundled offline for lyric original text, translation and romanization under SIL OFL 1.1.
Regular SHA-256: 39ad71264b588165b469e35e6afb162a378dacd1f95348160240ba9038ac3009
Medium SHA-256: d4bdeb38a39151d74d084cba5090f8cb7d20bf83eedb78c35939ae70b9f4e3f6

Copyright 2021-2026 LXGW (https://github.com/lxgw/LxgwWenKai)
Copyright 2020 The Klee Project Authors (https://github.com/fontworks-fonts/Klee)

This Font Software is licensed under the SIL Open Font License, Version 1.1.
This license is copied below, and is also available with a FAQ at:
https://openfontlicense.org


## OPPO Sans font

Unmodified OPPO Sans 4.0 (`OPPO_Sans_4.0.ttf`, SHA-256
`6C7D5864C661516E1F400D9F21E4297F2E2A0719909691E29607CC4EF484A9F4`)
is bundled as the app font option "OPPO Sans" and is not distributed separately.

Copyright 2024 Guangdong OPPO Mobile Telecommunications Corp., Ltd.

OPPO Sans Fonts Software is licensed under the OPPO Sans Fonts License Agreement.
The complete agreement is bundled offline at `legal/OPPO-Sans-License.txt` and is
available from OPPO at https://openfs.oppomobile.com/open/oop/202410/18/62d51f494591f1a9040d83b597745911.zip .


-----------------------------------------------------------
SIL OPEN FONT LICENSE Version 1.1 - 26 February 2007
-----------------------------------------------------------

PREAMBLE
The goals of the Open Font License (OFL) are to stimulate worldwide
development of collaborative font projects, to support the font creation
efforts of academic and linguistic communities, and to provide a free and
open framework in which fonts may be shared and improved in partnership
with others.

The OFL allows the licensed fonts to be used, studied, modified and
redistributed freely as long as they are not sold by themselves. The
fonts, including any derivative works, can be bundled, embedded,
redistributed and/or sold with any software provided that any reserved
names are not used by derivative works. The fonts and derivatives,
however, cannot be released under any other type of license. The
requirement for fonts to remain under this license does not apply
to any document created using the fonts or their derivatives.

DEFINITIONS
"Font Software" refers to the set of files released by the Copyright
Holder(s) under this license and clearly marked as such. This may
include source files, build scripts and documentation.

"Reserved Font Name" refers to any names specified as such after the
copyright statement(s).

"Original Version" refers to the collection of Font Software components as
distributed by the Copyright Holder(s).

"Modified Version" refers to any derivative made by adding to, deleting,
or substituting -- in part or in whole -- any of the components of the
Original Version, by changing formats or by porting the Font Software to a
new environment.

"Author" refers to any designer, engineer, programmer, technical
writer or other person who contributed to the Font Software.

PERMISSION & CONDITIONS
Permission is hereby granted, free of charge, to any person obtaining
a copy of the Font Software, to use, study, copy, merge, embed, modify,
redistribute, and sell modified and unmodified copies of the Font
Software, subject to the following conditions:

1) Neither the Font Software nor any of its individual components,
in Original or Modified Versions, may be sold by itself.

2) Original or Modified Versions of the Font Software may be bundled,
redistributed and/or sold with any software, provided that each copy
contains the above copyright notice and this license. These can be
included either as stand-alone text files, human-readable headers or
in the appropriate machine-readable metadata fields within text or
binary files as long as those fields can be easily viewed by the user.

3) No Modified Version of the Font Software may use the Reserved Font
Name(s) unless explicit written permission is granted by the corresponding
Copyright Holder. This restriction only applies to the primary font name as
presented to the users.

4) The name(s) of the Copyright Holder(s) or the Author(s) of the Font
Software shall not be used to promote, endorse or advertise any
Modified Version, except to acknowledge the contribution(s) of the
Copyright Holder(s) and the Author(s) or with their explicit written
permission.

5) The Font Software, modified or unmodified, in part or in whole,
must be distributed entirely under this license, and must not be
distributed under any other license. The requirement for fonts to
remain under this license does not apply to any document created
using the Font Software.

TERMINATION
This license becomes null and void if any of the above conditions are
not met.

DISCLAIMER
THE FONT SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO ANY WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT
OF COPYRIGHT, PATENT, TRADEMARK, OR OTHER RIGHT. IN NO EVENT SHALL THE
COPYRIGHT HOLDER BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
INCLUDING ANY GENERAL, SPECIAL, INDIRECT, INCIDENTAL, OR CONSEQUENTIAL
DAMAGES, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING
FROM, OUT OF THE USE OR INABILITY TO USE THE FONT SOFTWARE OR FROM
OTHER DEALINGS IN THE FONT SOFTWARE.


## AMLL TTML DB lyric data source

The native lyrics engine fetches individual TTML files from AMLL TTML DB,
https://github.com/amll-dev/amll-ttml-db (repository data license: CC0-1.0).
The database is not bundled in the app. Song platform ids, lyric author metadata,
translations, romanization and vocal agents are preserved when parsing.
The AMLL browser renderer is not bundled. The optional native display adaptation is
separately attributed under "Apple Music-like Lyrics native display and TTML annotations" below.


## Native NetEase request protocol

The Kotlin web/desktop request encoding and endpoint mappings implement the
Netease web/desktop request protocol; protocol behavior is documented by the community.
This is a native implementation; no Node.js service is bundled or required.
The adapted portions retain the following copyright notice and MIT license:

The MIT License (MIT)

Copyright (c) 2013-2022 Binaryify

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in
all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
THE SOFTWARE.


## Rhino 1.8.1

The local audio-parameter codecs run in Mozilla Rhino 1.8.1,
https://github.com/mozilla/rhino (Mozilla Public License 2.0).
Rhino is used without browser or Java object access. The MPL 2.0 text is included
in the offline notices as MPL-2.0.txt. Rhino source is available at the link above.

## NetEase sound-effect interoperability resources

The native sound-effect page uses NetEase Music 9.5.30 reference artwork and
local audio-parameter algorithms. NetEase retains the rights to its resources.
Artwork source URLs and hashes are recorded in the bundled
netease-effects-ui/resource-manifest.json; the two local parameter codecs are
hash-verified before execution. These resources do not imply endorsement.
The release bundles the version-bound arm64 NetEase 9.5.30 audio engine and
MNN dependencies; their SHA-256 hashes are listed in the bundled
original-effects/engine-manifest.json. No user account data is bundled.
Member functions require the current account's actual entitlement.


## Kugou sound-effect interoperability resources

The optional Kugou sound-effect package provides on-demand download or local APK
import of 14 unmodified arm64 libraries, preset parameters, and UI WebP assets
from Kugou Music 20.9.2 (`libeffect0.so`, `libviper4android.so`,
`libvipercreativecore.so`, `libSAudio.so`, `3d_output2.vpf`, `3d_spatial_lower.vpf`,
`viper_blackdiamond.irs`, `viper_blackdiamond_headset.irs`, and official badge/card
WebP assets). Their exact sizes and SHA-256 hashes are pinned in
`external/kugou-original-effects/20.9.2/engine-manifest.json`. Additional official
components (`libkgdtslib.so` + license for DTS modes, `libMNN_dl.so` + MNN model
zip for 3D Liyin Plus, and cloud VPF/IRS/XML presets) are downloaded on demand
from official Kugou endpoints and verified against expected MD5/manifest hashes.
Kugou retains the rights to its binaries, models, artwork, and preset parameters.
These resources do not imply endorsement. No user account data is bundled, and paid
member effects (VIP DTS, SVIP Black Diamond / Livehouse / 3D Spatial / HiFi Live /
3D Liyin Plus, and paid cloud presets) strictly enforce live entitlement checks
against the signed-in Kugou account (`vipInfo`), with no VIP or entitlement bypass.


## Folia Monet lyric motion and transport fade (Android port)

Copyright chthollyphile and Folia contributors. Source: https://github.com/chthollyphile/folia-major/tree/26c57f9b1b26b402a09e8943171a332215418ce6/src/components/visualizer/monet

`MonetLyricMotion.kt`, `MonetLyricsRail.kt`, `MonetSweepInk.kt`, and `MonetHaloInk.kt` adapt the Monet rail's
fixed transform tracks, spring constants, line tone, measured grapheme sweep, feathered
mask and absolute-media-time glow from `monetLyricMotion.ts`, `monetRailLayout.ts`,
`MonetLyricsRail.tsx`, `MonetRailLine.tsx`, `MonetRailTokens.tsx`, `monetLyricsModel.ts`,
and `utils/lyrics/graphemeTiming.ts`. React/Framer Motion and CSS masks are replaced by
Compose layers and cached Android raster shaders; native lyric sources, duet/background
vocals, translation preferences, seeking, and Android accessibility remain supported.

`core/media/PlaybackPauseFade.kt` also adapts the 200 ms transport envelope and stale-pause
cancellation behavior from `src/services/playbackFade.ts` and
`src/components/app/playback/bridges/usePlaybackTransportController.ts` at the same commit.
Android coroutines and independently multiplied ExoPlayer deck gains replace Web Audio gain
nodes. Focus/noisy-route safety pauses remain immediate; room commands are acknowledged
without waiting for the local fade.

The port and its adaptations are AGPL-3.0-only. The full AGPL text is bundled offline at
`legal/AGPL-3.0.txt`. Existing GPL-3.0 code retains its license; this combined work is
conveyed under the combination provisions of GPLv3/AGPLv3 section 13. The earlier
statement about the template's GPL-only license describes the original template, not
an exemption for these AGPL-covered components. Corresponding application source and
build instructions are available through the application's configured GitHub source link.


## Folia per-song lyric management, matching and synchronization (Android port)

Copyright chthollyphile and Folia contributors. Reference version:
https://github.com/chthollyphile/folia-major/tree/aecd330b720eb8fc728e6b10ebcec261b144d683

`SongLyricsStore.kt`, `LyricsFileCodec.kt`, `OnlineLyricsMatcher.kt` and
`PlayerLyricsManagementDialog.kt` adapt the per-song imported/online source priority,
independent offset memory, explicit candidate matching, original-document export and
Folia lyric-data v1 interchange described in `onlineLyricsState.ts`,
`lyrics/{lyricOffsetMemory,autoMatchBestLyric,foliaLyricDocument,enhancedLrcSerializer,lyricFileDecoding}.ts`,
`modal/lyric-match/onlineSongMatch.ts` and the AMLL/Kugou lyric providers. Kotlin coroutines,
atomic private app files and Android's document picker replace the browser persistence and file APIs.

The synchronized lyric clock retains pre-roll time for delayed cues, rejects seeks at or beyond
an audio track's end, and separates different platform/library identities. Monet's display-only
punctuation and space timing follows `utils/lyrics/graphemeTiming.ts`; source documents and
exported word timing remain unmodified. These adaptations are AGPL-3.0-only, subject to the
same source-availability and license-combination provisions above. The full AGPL text is
available offline in `legal/AGPL-3.0.txt`. Lyric content is fetched on user request; no reference
song lyrics or audio are bundled with this port.

## QQ Music and Qishui integrations

`QqLyricsMatchSource.kt` uses QQ Music's public web catalogue, QRC and LRC endpoints.
QRC is the source of real word timing; public LRC remains a fallback when QRC is absent
or unavailable. `QqQrcDecoder.kt` adapts the QRC container decoder from
[QQMusicDecoder](https://github.com/WXRIW/QQMusicDecoder/tree/0e1494194523dd885405812a91ee9b9702bfb30c),
copyright (c) 2023 WXRIW, MIT. The original MIT notice is provided offline in
`legal/QQMUSICDECODER-MIT.txt`. Its integration follows the Folia source registry
credited above, with the public web endpoint adaptation implemented in Kotlin.

`QishuiLyricsMatchSource.kt` and the `data/qishui` car-protocol client adapt the
anonymous client-token, QR authorization, ticket-guard, public search, lyrics, feed,
library and plaintext-playback selection portions of
[qishui-music-api 0.2.2](https://github.com/GSQZ/qishui-music-api/tree/924add376cadf8a2268f11999051eb976e3b8e0d),
copyright (c) 2026 sayqz, MIT. The implementation runs in-process in Kotlin with no
Node.js runtime. It does not decrypt protected audio or bundle official-client native
modules. The original MIT notice and source archive checksum are provided offline in
`legal/QISHUI-MIT.txt`. Folia's Qishui entity and lyric normalization remains covered
by the AGPL attribution above.

Automatic lyric selection and metadata scoring now adapt Folia Major commit
`f96c65b27f7ca351e8db781301cedfa0a52252e2`, specifically
`src/utils/lyrics/{autoMatchBestLyric,matchScore,sourcePriority,searchQuery,duration,pureMusic}.ts`.
Source: https://github.com/chthollyphile/folia-major/tree/f96c65b27f7ca351e8db781301cedfa0a52252e2/src/utils/lyrics
Original Folia contributors retain copyright; these adaptations are AGPL-3.0-only.
The default order is QQ, NetEase, AMLL, Kugou, Qishui, followed by CurrentMusic as
an app-specific fallback. Each platform contributes its best reliable candidate among
the first ten results, subject to Folia's 75-point metadata gate. The first renderable
line-timed document is kept as fallback; genuine word timing ends the search. AMLL
automatic lookup uses the matched NetEase song id, independently of NetEase lyric
availability. No comparison against NetEase lyric content or original timing is required.
CurrentMusic matching explicitly uses the configured project server, while NetEase
matching uses the native official gateway.
The selected recording and audio metadata are never replaced by a lyric match.

Metadata normalization bundles WanaKana 5.3.1 (Copyright 2013 WaniKani Community
Github, MIT, https://github.com/WaniKani/WanaKana) and the traditional-to-simplified
bundle of opencc-js 1.4.2 (Copyright 2020-2021 The nk2028 Project, MIT,
https://github.com/nk2028/opencc-js). Their distributed UMD files are transpiled to
ES5 with Babel 7 for the existing Rhino runtime. They run locally without Java
bindings or downloaded scripts. Full MIT notices are bundled offline as
`legal/WANAKANA-MIT.txt` and `legal/OPENCC-JS-MIT.txt`.

## NetEase song recognition

The public `/api/music/audio/match` integration and local fingerprint runtime use
a community-published audio_match demonstration wrapper (commit
`19c7dad6db7d660954c7a615a686ff0acb030f91`).
The wrapper is MIT, Copyright (c) 2013-2022 Binaryify; its complete
notice is available offline as `legal/NCM-AUDIO-MATCH-MIT.txt`. The fingerprint
algorithm/WebAssembly originates from NetEase's official browser extension;
NetEase retains the rights to that component. This integration does not imply endorsement.
The wrapper is executed locally in a network-blocked WebView and receives only
the current user-started recording, including an explicitly started recognition service.
Recognition uses cumulative 2, 3, 6, 9, 12 and 15 second windows and stops on a match.
Fingerprints are sent to the official NetEase endpoint. If recognition has not
matched by ten seconds, the first ten seconds are also encoded as AAC in memory
and sent to NetEase's lyric recognition endpoint. The recording screen discloses
this transfer before capture starts. No recording is written to local storage;
recognition history contains song metadata only. This compatible AAC integration
does not redistribute the native recognition SDK from the Android APK.

## CurrentMusic halo startup wordmark

The fixed CurrentMusic vector lettering in `current_music_wordmark.json` was
produced using the RoG Sans lettering and -0.4 shear of the user-provided
BlueArchive-style generator: https://symbolon.pages.dev/ . Generator source:
https://github.com/nulla2011/Bluearchive-logo (MIT, copyright 2023 nulla).
The application bundles only this fixed wordmark artwork, not the font files.
Font names and their respective rights remain with their original owners.
The ring, star, particles and animation timeline are rendered with native Canvas.
Ring motion keyframes were measured from the user-supplied animation reference;
the reference video and its audio are not bundled. Usernames are rendered locally
using Android fonts and are never sent to the generator.

## Oboe 1.10.0

Copyright The Android Open Source Project. Apache License 2.0.
https://github.com/google/oboe
Source revision: a81bb9f87d4105b84b682685d3bfbb5beca371d1.
Used for OpenSL ES / AAudio / Oboe audio output. Compatibility declarations and enum ABI checks in AAudioLoader are adjusted for NDK 30; the original copyright notices are retained. The full license is included in legal/APACHE-2.0.txt.

## Lucide Icons 0.468.0

https://github.com/lucide-icons/lucide/tree/0.468.0

The audio output settings use audio-lines, waves, activity, cable, guitar and binary,
converted from the original SVGs to Android Vector Drawables with 24dp bounds
and 2-unit rounded strokes. The original copyright and ISC license are included
in legal/LUCIDE-LICENSE.txt.

## NetEase native USB audio engine

USB Host exclusive output embeds the unmodified arm64 `libncmusbaudio.so` from
NetEase Music 9.6.15, extracted from the user's installed APK. NetEase and its
component authors retain their rights. This does not imply endorsement.
Identity, recovered ABI, integration restrictions and validation boundaries are
recorded in `NETEASE_USB_OUTPUT.md` and the bundled
`original-usb/engine-manifest.json`. The adapter uses no account data or player
entitlement bypass. USB exclusive output is not advertised as Bit-perfect.

## Flutter Material ink response

The list/card and palette ink response adapts Flutter material_ui 1.5.0 `InkSparkle`, `InkHighlight`, and `FilledButton.styleFrom`, including `lib/shaders/ink_sparkle.frag`, from https://github.com/flutter/packages/tree/material_ui-v1.5.0/packages/material_ui. Copyright 2013 The Flutter Authors, BSD-3-Clause. The shader is translated from GLSL to AGSL; Android 8–12 and software canvases retain the wave without the sparkle fragment pass. The complete license is bundled in `assets/legal/Flutter-BSD-3-Clause.txt`.

## LX Music custom-source compatibility and CryptoJS

The local source host implements the LX Music mobile v2 custom-source protocol:
https://lxmusic.toside.cn/mobile/custom-source . User-supplied scripts are not bundled.
Scripts run in AndroidX JavaScriptEngine 1.1.1 (Apache-2.0), in a separate sandbox
with bounded memory, execution time and HTTP responses. They receive song metadata,
not the application's accounts, cookies or filesystem.

`assets/lx/crypto-js.js` is the unmodified CryptoJS 4.2.0 distribution by Evan Vosberg
and contributors, MIT: https://github.com/brix/crypto-js/tree/4.2.0 . Its license is
included at `legal/CRYPTO-JS-MIT.txt`. The buffer, timer, HTTP, compression and raw
RSA protocol adapters are CurrentMusic implementations.

The isolated LX service runs scripts with QuickJS 2026-06-04, copyright Fabrice Bellard and
Charlie Gordon, under the MIT license. See `app/src/main/cpp/quickjs/README.md`
for the pinned upstream release and checksum. The original MIT notice is bundled
as `legal/QUICKJS-MIT.txt`.


## Apple Music-like Lyrics native display and TTML annotations

Copyright SteveXMH and Apple Music-like Lyrics (AMLL) contributors. Reference version:
https://github.com/amll-dev/applemusic-like-lyrics/tree/f32285864056587c4afa59d310208b0aa829cb53

The optional native Apple Music lyric style adapts AMLL's lyric layout, focus and scroll
policies, staggered springs, word-mask brightness, word float and sustained-note emphasis,
duet/background-vocal presentation, and interlude behavior. References include
`packages/core/src/lyric-player/base/{index,layout,focus,scroll,spring,timeline,group,line,interlude-dots}.ts`,
`packages/core/src/lyric-player/dom/{lyric-line,lyric-group,line-brightness}.ts`,
`packages/core/src/lyric-player/dom/animation/{float,emphasize,mask}/`, and the core styles.
Native Compose/Android text rendering and the existing media clock replace DOM, CSS and
Web Animations. The browser renderer and its JavaScript runtime are not bundled.

TTML ruby and timed transliteration handling references `packages/ttml/src/parser.ts`,
`packages/ttml/src/utils/amll-converter.ts`, and the documented TTML structure at the same
version. Ruby base-text ranges and explicitly provided syllable timing are preserved;
word readings require direct structural ownership or unambiguous supplied timing. Plain
line romanization is not split into invented word cues. This native implementation also
retains multiple background voices and untimed line-level ruby annotations.

These adaptations were modified for CurrentMusic in November 2026 and are AGPL-3.0-only.
The full license is provided offline at `legal/AGPL-3.0.txt`. Existing GPL-3.0 code keeps
its license; the combination is conveyed under GPLv3/AGPLv3 section 13. Corresponding
application source and build instructions are available from the configured GitHub
source link. AMLL is an independent Apple Music-inspired project; neither it nor this
native style is an Apple product or a claim of complete parity with Apple's software.

## Enhanced LRC parsing and embedded lyric extensions

The LRC parser's syntax/semantic separation and explicit vocal markers reference
Gramophone by nift4, the Akane Foundation and contributors, GPL-3.0-or-later:
https://github.com/FoedusProgramme/Gramophone/blob/e6fa468f7a1e3e1c832afbd0dc67ef2966146e96/app/src/main/java/org/akanework/gramophone/logic/utils/SemanticLyrics.kt
The CurrentMusic implementation uses its existing lyric model, retains only supplied
word intervals, and bounds repeated-line expansion. The GPL text is bundled at
`legal/GPL-3.0.txt`.

SpotiFLAC/Mornye's optional LRC annotation format is supported with reference to
Mornye and contributors, LGPL-3.0, commit
`45df9860661e9c4e731ef26a60c44b2b5d8cf125`:
https://github.com/mornyeapp/Mornye/tree/45df9860661e9c4e731ef26a60c44b2b5d8cf125/rust_backend/crates/mobile/src/native_lyrics
and `rust_backend/crates/core/src/lyrics/lrc.rs` at the same revision. The Kotlin
adapter decodes `x-romaji`, `x-translation` and `x-romaji-words`, preserves exact
source timestamps, and does not associate ambiguous simultaneous voices or infer
word readings. The LGPL text is bundled at `legal/LGPL-3.0.txt`.

These adaptations were made for CurrentMusic in November 2026. Original authors
retain their copyright. Reference players, their renderers and their runtimes are
not bundled. Corresponding modified source and build instructions are available
from this application's configured GitHub source link.

## Bilibili WBI signing reference

The WBI mixin-key table and signing flow in `core/alt/BiliWbi.kt` follow Bilight's
`core/BiliHttp.kt`, MIT, Copyright (c) 2026 Bilight contributors. The MIT notice is
retained here for this protocol reference. The Bilibili brand vector references the
Simple Icons Bilibili mark, CC0. The protocol runs through CurrentMusic's shared source pipeline.
Sources are [Bilight](https://github.com/Ownhelm/Bilight) and [Simple Icons](https://github.com/simple-icons/simple-icons).

```text
MIT License

Copyright (c) 2026 Bilight contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Concept player colors

The album background, preview-frame color selection and motion-artwork gradients are adapted from QsMusic (https://github.com/Qiersee/QsMusic, revision 5b538aa, AlbumBackdrop.kt, MotionArtworkRepository.kt and NowPlaying.kt). Copyright (c) 2026 Qiersee and QsMusic contributors. The MIT license is bundled in `legal/QsMusic-MIT.txt`.

## macOS 1.5 desktop components
CurrentMusicX d9bd105eea1b6d79c6b7f7ad4429ed3000bebe86, adapted Compose layouts and NetEase client. Upstream notices and licenses apply.
ZXing core 3.5.4 (https://github.com/zxing/zxing), MaterialKolor utilities 4.1.1 (https://github.com/jordond/MaterialKolor), Compose Material icons and AndroidX are under Apache License 2.0. COUI KMP Desktop 2.1.0 components retain upstream licensing.

OkHttp 4.12.0 and Okio (Square, https://square.github.io/okhttp/) are distributed under Apache License 2.0.

## Desktop LX source runtime

GraalJS Community and GraalVM Polyglot 24.2.2 are distributed with their
license notices in the corresponding JARs. Source and license details are at
https://github.com/oracle/graaljs and https://github.com/oracle/graal.
CryptoJS is bundled under the MIT license, included in legal/CRYPTO-JS-MIT.txt.
