# StreamMux TV

Nuvio TV (https://github.com/NuvioMedia/NuvioTV, GPL-3.0) with StreamMux as its only account,
source and catalog. This app is GPL-3.0 as well: whoever gets the APK can ask for this source.

## What is ours

- `streammux/`: the build flavor (`streammux.gradle`), the brand art (`brand.py`), this file.
- `app/src/main/java/stream/streammux/tv/`: sign-in page, device headers, the TV tab, the look (`look/`), settings that StreamMux decides.
- `app/src/main/res/values*/streammux.xml`: our texts. Upstream texts that name the app are renamed at build time.
- `app/src/streammux/res/`: logo, icon and banner, drawn by `python3 -I streammux/brand.py <streammux-mark.webp>`.
- One-line hooks in upstream files, all behind `BuildConfig.STREAMMUX`. List them with
  `git grep -nE "STREAMMUX|stream\.streammux" -- app/src/main/java/com app/src/full`.

`streammux` is our branch, on top of the `dev` branch of upstream (now `d96970ca7`). Until version 1.1.0 it sat on Nuvio Arc.

`streammux/version.txt` is our version, raised on every release. The updater reads it from streammux.stream.

## Taking an upstream update

    git fetch nuvio --tags        # https://github.com/NuvioMedia/NuvioTV.git
    git checkout streammux && git merge nuvio/dev
    ./gradlew :app:testStreammuxDebugUnitTest --tests 'stream.streammux.*'
    ./gradlew :app:assembleStreammuxRelease

A conflict can only happen on a hook line: keep upstream's version and put the hook back.
New settings pages, menus or sources upstream adds stay hidden until `StreamMux.settingsPages` names them.
