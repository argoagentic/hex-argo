# Hex ArgoA on Google Play (draft)

Package `com.argoagentic.hex`, launcher label `Hex ArgoA`, Android 12+ (`minSdk 31`), `arm64-v8a`. No accounts, ads or purchases. Dictation needs the microphone permission and Hex ArgoA selected as the keyboard.

## Listing files

| Field | Draft |
| --- | --- |
| App name | [Title](en-US/title.txt) |
| Short description | [Short description](en-US/short-description.txt) |
| Full description | [Full description](en-US/full-description.txt) |
| Declarations | [Data safety](data-safety.md), [IARC answers](content-rating.md) |
| Store icon | [512 × 512 icon](artwork/icon.png) |

Phone screenshots are not included yet; capture them from the final signed build before submitting.

## Privacy policy

The app shows [the Android policy](policy/privacy-policy.txt) offline under Settings → Privacy → Privacy policy. Use this public URL in the Play form:

`https://raw.githubusercontent.com/argoagentic/hex-argo/dev/android/play/policy/privacy-policy.txt`

## Release candidate

`com.argoagentic.hex` — `0.2.13` (version code 13) — Android 12+ — `arm64-v8a`. Release builds use R8 and resource shrinking and are signed with the Hex ArgoA upload key; the APK is attached to the GitHub release. The speech model is downloaded on first use and is not part of the APK size.
