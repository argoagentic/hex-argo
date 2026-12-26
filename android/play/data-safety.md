# Data safety answers

For Hex ArgoA (`com.argoagentic.hex`), including its input method and bundled libraries.

| Play declaration | Answer |
| --- | --- |
| Does the app collect or share any of the required user data types? | **No.** The app has no accounts, analytics, ads or automatic feedback upload. |
| Is all of the user data collected by your app encrypted in transit? | **Not applicable** — no user data is sent. Model downloads use HTTPS (`usesCleartextTraffic="false"`). |
| Do you provide a way for users to request that their data is deleted? | **Not applicable** — data stays on the phone; uninstalling the app removes it. |
| Account creation or account deletion URL | **No account creation.** |
| Independent security review or certification | **No claim.** |

## What stays on the phone

- Dictations, recordings, keyboard input, learned corrections, imported words, clipboard history and text check input stay on the device.
- The microphone is used only while the person dictates; audio is processed in memory and never saved as a recording.
- Clipboard history is kept in the app's no-backup folder and skips sensitive clips, password fields and Hex ArgoA's own copies. Turning Clipboard history off deletes the kept texts.
- Suggestions and corrections run on-device. Text inserted into another app goes only to that app.

## Network

- On first use, the app downloads public speech models from Hugging Face (Whisper small, optional Parakeet and GigaAM v4 GGUF files) and the Russian text correction model from the Hex ArgoA GitHub release, over HTTPS.
- The IME itself makes no network requests.
- Settings → Send feedback opens the project's GitHub Issues page in the browser. The app sends nothing there; the browser and GitHub handle any data the person submits.

## Privacy policy

Public URL: https://raw.githubusercontent.com/argoagentic/hex-argo/dev/android/play/policy/privacy-policy.txt

In-app text: Settings → Privacy → Privacy policy, from [the Android policy](policy/privacy-policy.txt).
