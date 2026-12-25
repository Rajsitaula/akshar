# Google Play Console checklist for `v0.9.0-alpha.1` (versionCode 10)

For the project owner, who uploads the bundle by hand. Nothing in this repository uploads to Google Play.

## 1. What changes on Google Play with this release

| | On Play today (`v0.8.0-alpha.1`, versionCode 9) | This upload (`v0.9.0-alpha.1`, versionCode 10) |
| :--- | :--- | :--- |
| Edition | Strict Offline (Gradle flavor `offline`) | **Offline Complete** (Gradle flavor `voice`; called Offline Voice during development) |
| Application ID | `org.projectakshar.keyboard` | the same; it is an update of the same app, not a new app |
| `INTERNET` permission | absent | absent |
| `RECORD_AUDIO` permission | absent | **declared**, for on-device voice typing only |
| New inside the app | | Shrota speech model, ONNX Runtime, TransliterationLM model, Emoji Studio parts pack |
| Upload key | Play upload key | the same (secrets of the `google-play` environment, unchanged) |

The one thing testers will notice at update time is the new microphone permission. Android does not grant it at install: the app asks only when the user taps the microphone key (or in the setup wizard of a new install, where it can be skipped).

Honest status to keep in mind for every text you write in Play Console: nothing in this release has been tested on a physical device by the project, and voice typing, neural transliteration and Emoji Studio are experimental. Do not write accuracy, speed or battery figures into the listing.

## 2. Before you build: these must be true

- [ ] The release commit is on `main` and Akshar CI is green on it (the bundle workflow runs only on `main`).
- [ ] `gradle.properties` on `main` says `projectVersionCode=10` and `projectVersionName=0.9.0-alpha.1`. 10 is greater than every bundle uploaded before (the last one was 9). If a bundle with code 10 was ever uploaded and rejected, Play will refuse another 10: tell the coordinator, the code must go up first.
- [ ] **Confirm in Play Console that no bundle with versionCode 10 or higher was ever uploaded** (**Test and release -> Latest releases and bundles**, or **App bundle explorer**; look at every track, including internal testing and discarded drafts). The releases of this repository used the codes 1 to 9, and Play refuses a code that is not higher than every code it has seen. If you find 10 or higher there, stop and tell the maintainers: `projectVersionCode` must be raised before the bundle is built.
- [ ] The privacy policy that the Play listing links to is live with the paragraphs of section 6 below. If the listing links to `https://projectakshar.org/privacy`, the website must have been published from this `main` (it publishes by itself after the merge). If it links to `PRIVACY.md` on GitHub, it is live as soon as the commit is on `main`.

## 3. Build the bundle (GitHub, in the browser)

1. GitHub -> **Actions** -> **Prepare signed Google Play bundle** -> **Run workflow**.
2. Branch: `main`. Edition: **`voice`** (the default; this is Offline Complete).
3. Wait for the green tick. The workflow runs the unit tests of the edition, builds the signed bundle, and stops with an error if the merged manifest has the `INTERNET` permission, lacks `RECORD_AUDIO` or can reach a system speech service, if the bundle contains a file the asset record does not declare, or if it is not signed.
4. Note the run number in the address bar: `https://github.com/Rajsitaula/akshar/actions/runs/RUN_ID`. The artifact is kept for 7 days.

## 4. Download and check the bundle (Windows PowerShell, repository at `D:\akshar`)

`RUN_ID` is a placeholder; the coordinator gives you the number.

```powershell
cd D:\akshar
git fetch origin
git switch main
git pull --ff-only origin main

gh run download RUN_ID -R Rajsitaula/akshar -n signed-play-bundle-voice -D D:\akshar\build\play-bundle

Get-ChildItem D:\akshar\build\play-bundle
Get-FileHash D:\akshar\build\play-bundle\*.aab -Algorithm SHA256
Get-Content D:\akshar\build\play-bundle\SHA256SUMS.txt
```

What you should see:

- Two files: `akshar-voice-<commit>.aab` and `SHA256SUMS.txt`.
- The `Hash` printed by `Get-FileHash` and the first column of `SHA256SUMS.txt` are the same 64 characters (PowerShell prints capitals, the file has small letters; that is fine).
- `<commit>` in the file name is the commit of `main` the bundle was built from. `git rev-parse origin/main` should print the same value if nothing was merged after the run.

If `gh` says it is not logged in, run `gh auth login` once, with the `Rajsitaula` account. `D:\akshar\build` is ignored by git, so the bundle cannot be committed by accident.

## 5. In Play Console

Menu names are given as Play Console showed them when this was written; Google moves them from time to time.

### 5.1 Upload

- [ ] **Testing -> Closed testing** (the track that holds versionCode 9) -> **Create new release** -> upload `akshar-voice-<commit>.aab`.
- [ ] Play shows the bundle as version `10 (0.9.0-alpha.1)`. If it shows any other code, stop.
- [ ] Play lists the permissions of the bundle. Expected new permission: `android.permission.RECORD_AUDIO`. `android.permission.INTERNET` must **not** be in the list. If it is, stop and tell the coordinator.
- [ ] Release name: `0.9.0-alpha.1 (10)`.
- [ ] Release notes ("What's new"), 500 characters at most per language. Paste the files as they are:
  - `en-US`: [`fastlane/metadata/android/en-US/changelogs/10.txt`](../../fastlane/metadata/android/en-US/changelogs/10.txt)
  - `ne-NP`: [`fastlane/metadata/android/ne-NP/changelogs/10.txt`](../../fastlane/metadata/android/ne-NP/changelogs/10.txt)

### 5.2 Microphone permission

Play Console has permission declaration forms for a fixed list of permissions (SMS, call log, background location, all files access and a few more). To the project's knowledge the microphone is not on that list, so there may be no form to fill in. After the upload, open **Policy and programs -> App content** and look for a new item that asks about the microphone or about sensitive permissions. If Play asks for a justification anywhere (a form, a review note, a reply to a policy e-mail), use this text:

> Akshar is a keyboard (input method). The Offline Complete edition offers voice typing in Nepali: the user taps the microphone key, speaks, and the recognized text is typed into the current text field. RECORD_AUDIO is used only for this feature, only in the foreground, and only from the user's tap on the microphone key until the user stops or leaves the field. Speech is recognized on the device by a model bundled in the app. The app has no INTERNET permission, so audio and text cannot be transmitted; audio is kept in memory for the sentence being spoken and is never written to storage. The permission is requested at runtime with an explanation, can be skipped, and the rest of the keyboard works without it. Voice typing is refused in password, PIN, OTP and payment fields.

In-app disclosure, already in the app (nothing to do, listed so you can answer if asked): the setup wizard's "Voice typing" step and the voice panel explain the microphone use before the system permission prompt, and the About screen states the edition's privacy line.

### 5.3 Data safety (**Policy and programs -> App content -> Data safety**)

Google's form counts data as *collected* only when it is transmitted off the device, and as *shared* only when it is transferred to a third party. Data that is processed only on the device does not have to be declared (Google's help page "Provide information for Google Play's Data safety section", <https://support.google.com/googleplay/android-developer/answer/10787469>; read the current wording there before you answer, Google changes it from time to time).

| Question | Answer for the Offline Complete edition | Why |
| :--- | :--- | :--- |
| Does your app collect or share any of the required user data types? | **No** | The bundle has no `INTERNET` permission. Nothing typed, spoken, copied or learned can be transmitted by the app. |
| Audio (voice or sound recordings) | **Not collected, not shared** | Audio is processed on the device only, is kept in memory for the sentence being spoken and is never written to storage. |
| Personal info, messages, contacts, location, files, app activity, device IDs | **Not collected, not shared** | The app has no network access, no account, no analytics and no advertising SDK. |
| Is all of the user data collected by your app encrypted in transit? | Not applicable (no data is collected). If the form insists on an answer, it is because a data type was ticked: untick it. | |
| Do you provide a way for users to request that their data is deleted? | Not applicable (no data is collected). Local data is deleted in the app's settings or by clearing the app's storage. | |

If the form already says "No data collected" for versionCode 9, nothing has to change in it. Open it anyway and save, so that the declaration is confirmed for the build that has the microphone permission.

Not part of Data safety, but related: the optional tester sign-up form (Google Forms) collects an e-mail address for the tester list. That is outside the app and is described in `PRIVACY.md` section 5.

### 5.4 Store listing (**Grow users -> Store presence -> Main store listing**, and the Nepali translation)

The listing must stop saying that the app has no microphone permission, and should say what the microphone is for.

- [ ] **Full description, English (United States):** replace with [`store/google-play/en-US/full_description.txt`](../../store/google-play/en-US/full_description.txt).
- [ ] **Full description, Nepali:** replace with [`store/google-play/ne-NP/full_description.txt`](../../store/google-play/ne-NP/full_description.txt).
- [ ] **Short description:** unchanged in both languages ("Offline Nepali keyboard with Bakaman, Romanized and Alphabet layouts." stays true).
- [ ] Search the whole listing, the screenshots' captions and the feature graphic for "no microphone", "zero RECORD_AUDIO" and "Strict Offline" and remove them: they described the edition that was on Play before. "Works offline", "no internet permission", "no ads" and "no keystroke tracking" stay true.
- [ ] Do not add "tested on", accuracy numbers or comparisons with other keyboards.

The sentences that changed, if you prefer to edit the existing text by hand:

| Before (Strict Offline on Play) | Now (Offline Complete on Play) |
| :--- | :--- |
| "100% Offline Strict Offline Edition: Zero INTERNET permission, zero RECORD_AUDIO permission, zero ads, zero trackers, and zero mandatory accounts" | "No internet permission: the app cannot open a network connection. Zero ads, zero trackers, and zero mandatory accounts" |
| (nothing about voice) | "Nepali voice typing on your phone (experimental): tap the microphone key and speak Nepali. Speech is recognized on the device; audio is never saved and cannot leave the phone. The microphone opens only after your tap, and you can skip the permission" |
| (nothing about the microphone) | "Microphone: used only for voice typing, only while you dictate. If you prefer a keyboard without the microphone permission, the Strict Offline Edition is available from GitHub Releases and Akshar's F-Droid repository." |
| "१००% अफलाइन संस्करण: शून्य INTERNET अनुमति, शून्य RECORD_AUDIO अनुमति, शून्य विज्ञापन र शून्य ट्र्याकिङ" | "इन्टरनेट अनुमति नै छैन: एपले नेटवर्क जडान खोल्नै सक्दैन। विज्ञापन, ट्र्याकर र अनिवार्य खाता केही पनि छैन" |
| (भ्वाइसबारे केही थिएन) | "फोनमै नेपाली भ्वाइस टाइपिङ (प्रयोगात्मक): माइक्रोफोन कुञ्जी थिचेर नेपालीमा बोल्नुहोस्। आवाज फोनमै चिनिन्छ; अडियो सुरक्षित गरिँदैन र फोनबाहिर जान सक्दैन। माइक्रोफोन तपाईंले थिचेपछि मात्र खुल्छ, र अनुमति नदिए पनि हुन्छ" |

The store texts in `fastlane/metadata/android/` are left as they are on purpose: F-Droid clients read them, and the self-hosted F-Droid repository carries the Strict Offline Edition, for which "zero RECORD_AUDIO" is still true.

### 5.5 Other App content items to look at once

- [ ] **Privacy policy:** the URL is unchanged; the page behind it must show the paragraphs of section 6.
- [ ] **Ads:** No ads (unchanged).
- [ ] **App access:** all functions are available without an account (unchanged).
- [ ] **Content rating, target audience, news, government, financial, health:** unchanged; the new features do not alter the answers.

### 5.6 Roll out

- [ ] **Review release** -> read Play's warnings. A warning that a new permission was added is expected.
- [ ] **Start rollout to Closed testing.** Do not promote to production from this checklist.
- [ ] After Play has processed the release, the tester link is unchanged: `https://play.google.com/apps/testing/org.projectakshar.keyboard`.

## 6. Privacy policy paragraphs that must be live before the upload

They are in this commit. Check that the published pages show them.

In [`PRIVACY.md`](../../PRIVACY.md):

- Section 2, the permission table: the column **Offline Complete Edition (`voice`)** with `RECORD_AUDIO` "Declared (opt-in runtime prompt; on-device recognition only)" and `INTERNET` "ABSENT (CI-verified)".
- Section 3, item 4: neural transliteration runs on the device, is never asked in password fields, and keeps nothing in private sessions.
- Section 4, **Offline Complete Edition (`voice`)**: speech is recognized on the phone by the bundled Shrota ASR model only after a tap on the microphone key; audio stays in memory for the sentence being spoken, is never written to storage and cannot leave the device; no system speech recognizer; refused in password, PIN, OTP and payment fields; "This is the edition built for Google Play from `v0.9.0-alpha.1` on".
- Section 5, the Closed Testing paragraph names the Offline Complete Edition.

On the website (`/privacy`, source [`website/src/routes/privacy/+page.svelte`](../../website/src/routes/privacy/+page.svelte)):

- "Three Android Editions, None With Internet Permission", which says that the Google Play build is the Offline Complete Edition from `v0.9.0-alpha.1`.
- "Offline Complete Edition: Microphone for On-Device Voice Typing Only".
- "Neural Transliteration Runs on the Device".

## 7. After the upload

- [ ] Tell the coordinator the time of the rollout, so that the README, wiki and website sentences "the Play update can reach testers later than the APKs" can be dropped in a later change.
- [ ] If Play rejects the release or asks a question about the microphone, do not answer with new claims: send the question to the coordinator first.
- [ ] You can delete `D:\akshar\build\play-bundle` when the release is live.
