# Emoji Studio

Emoji Studio blends two emoji into one sticker on the phone. It is the third tab of the emoji panel
(Emoji, Stickers, Studio) in all three editions (Strict Offline, Offline Complete, Full).

- Nothing is fetched and nothing is sent anywhere: the feature needs no permission and works without a
  network. No edition has the `INTERNET` permission.
- No picture of a finished blend is bundled. The keyboard ships each emoji once, taken apart into parts,
  and computes every blend when it is asked for.
- No artwork of Google's Emoji Kitchen is used, bundled or fetched, and no service is called.
- No generative model, no WebView, no advertising, no tracking.

Status: the code is complete and its pure Kotlin part is unit tested. What has and has not been checked
is listed in [What was checked](#what-was-checked). It has not yet been run on a phone.

## What the user sees

1. Open the emoji panel and choose the **Studio** tab.
2. Choose two emoji. They come from six groups, from the saved blends, or from a search in English,
   Devanagari Nepali or Romanized Nepali (the search of the emoji panel, with the same in-panel keypad).
3. A row shows every blend of the two, up to eight. `A + B` and `B + A` are both tried, so the order
   matters: a crown on a cat and a cat pattern on a crown are different stickers.
4. A tap sends the sticker to the app. The star keeps a blend in the favourites.
5. A pair without a meaningful blend says so ("These two do not blend yet. Try a face with a hat, a
   heart, a fruit or an animal."). Nothing is placed side by side to fill the gap.

A tab with a mountain, **Nepali blends**, offers ten ready-made blends of everyday Nepali things: a
momo and a bowl of bhat with faces, a cup of chiya, a himal with sunglasses, a kite, a madal, a
heart of diyo lamps, a heart of momos, a red flower and a rhinoceros among flowers. They are names of
blends only (`StudioPresets`), made from the pack like every other blend, so they add no artwork.

If the text field does not accept pictures, the panel says so and offers to insert the two emoji as
text. In password, PIN, sensitive and Incognito fields the panel is switched off, like the sticker
panel.

Recent blends (24) and favourites (60) are kept on the device only, as the names of the blends, in the
preference `emoji__studio_history`. Nothing is recorded while the emoji history is switched off.

## How a blend is made

The seven styles, in the order they are tried:

| Style | What it does | Example |
| --- | --- | --- |
| `wear` | puts a hat, glasses or a ribbon on a face, an animal face or a large round thing | crown on a cat face |
| `giveface` | gives a thing or a heart the eyes and mouth of a face | a dumpling that smiles |
| `face` | gives a face or an animal face the whole expression of another face | koala with a tongue out |
| `eyes` | changes the eyes only | |
| `mouth` | changes the mouth only | |
| `tint` | repaints the main colour of one emoji in the main colour of the other | a red blossom |
| `pattern` | repeats a small thing or a heart over the shape of the other emoji | a heart made of flames |

Rules that keep the result a blend and not a collage:

- A blend that looks the same as one of the two emoji is dropped, and so are two blends that look the
  same as each other.
- A face is only put where it fits: on a place found by measuring the artwork (the largest circle inside
  the shape), and only if that place is large enough to read.
- A colour is only handed on when it differs clearly, when it is not the plain yellow of a face, and
  when at least 35 % of the picture changes. Only the colour family of the main colour is repainted,
  so a red apple that turns blue keeps its green leaf.
- A pattern is clipped to the shape it fills, and is only made from things and hearts that stand out
  against the colour under them.
- Eyes and mouths drawn in a dark line turn light on a dark ground, so a face stays readable on a
  black cat or a night sky.
- The same emoji twice gives nothing.

Every blend has a name of three parts, `style_base_donor` (for example `wear_1f431_1f451`). The name is
all that is stored for recents and favourites; the picture is drawn again from it when needed.

## What is in the keyboard

| Part | Where | Notes |
| --- | --- | --- |
| Parts pack | `app/src/main/assets/ime/emojistudio/` | 19 files, 1,797,599 bytes (643,282 bytes when the files are compressed together with gzip -9; the growth of the APK is NOT_MEASURED) |
| Composer and pack reader | `ime/media/studio/Studio*.kt` | pure Kotlin, no Android class, unit tested |
| Drawing | `StudioAndroidSurface.kt` | `android.graphics.Canvas` and `Path` |
| Loading, caches, files | `EmojiStudioRepository.kt` | background threads only |
| Panel | `EmojiStudioPanel.kt` | Jetpack Compose, keyboard theme colours |

The pack holds 969 emoji as 6,679 filled outlines. Each outline has a role (`head`, `eyes`, `mouth`,
`cheeks`, `extra`, `top`, `body`), and each emoji has a kind and the circle where a face sits on it:

| Kind | Emoji | Meaning |
| --- | --- | --- |
| `face` | 101 | a round smiley, taken apart |
| `creature` | 9 | a cat smiley, taken apart |
| `animal` | 17 | an animal face that can take the eyes and mouth of a smiley |
| `heart` | 12 | a plain heart |
| `thing` | 695 | kept whole; a face can be put on it |
| `being` | 135 | kept whole and has a face of its own, so it never gets a second one |

### Coverage

The artwork set has 1,595 emoji. 969 are in the pack. Left out: people and body parts (343), symbols
(223), a list of 44 that do not suit blending, flags (8), and 8 whose drawings use gradients or
strokes that the pack format does not carry.

How many of the 969 can take part in each style (counted by trying every emoji against a fixed set of
partners; the base keeps its shape, the donor gives something to it):

| Style | As base | As donor | Either |
| --- | --- | --- | --- |
| `eyes` | 127 | 110 | 127 |
| `mouth` | 127 | 106 | 127 |
| `face` | 127 | 110 | 127 |
| `giveface` | 616 | 110 | 726 |
| `wear` | 579 | 9 | 588 |
| `tint` | 906 | 866 | 969 |
| `pattern` | 969 | 707 | 969 |

Of 20,000 random pairs (fixed seed), 18,412 (92.1 %) have at least one blend, 2.74 blends per pair on
average. No emoji of the pack is without a partner. Nine emoji are wearable today: crown, top hat,
graduation cap, billed cap, woman's hat, glasses, sunglasses, goggles and ribbon.

## Speed, memory and storage

- The index (969 lines) is read once. The parts are in 16 files of 64 emoji; at most 4 are kept parsed.
- Composing and drawing run on background threads; the panel never waits for them.
- In memory: grid tiles up to 5 MB, previews up to 4 MB, both least recently used first out. Tiles,
  previews and the parsed parts files are all let go when Android asks for memory (`onTrimMemory`,
  `onLowMemory`); they are made again on the next use.
- On disk: a sent sticker is written to `cache/stickers/studio/` under a name made of render version,
  style, the two emoji in order, size and format. At most 40 files and 4 MB are kept; the oldest go
  first. Android may delete the cache folder at any time; every file can be made again.
- A sent sticker is 512 x 512 pixels on a transparent background: a still WebP inside the size limit
  of WhatsApp stickers for WhatsApp, a PNG elsewhere, a single-frame GIF for apps that accept only GIF.

Measured on a **Raspberry Pi 5, desktop JVM 17, Java 2D drawing**. These are not Android numbers and do
not show readiness on a phone:

| Measure | Result |
| --- | --- |
| Index read and parsed, cold | 230.8 ms |
| One parts file read and parsed, cold | median 22.2 ms, slowest 84.1 ms |
| All blends of a pair computed (60 random pairs) | median 0.23 ms, p95 2.39 ms |
| One blend drawn at 512 px (173 blends) | median 7.1 ms, p95 35.3 ms, slowest 72.5 ms |
| One preview drawn at 160 px | median 1.88 ms, p95 15.85 ms |
| PNG of a 512 px blend (Java encoder) | median 22,393 bytes, largest 52,666 bytes |

Drawing time on Android, memory in the keyboard process, WebP and PNG sizes from the Android encoders,
and the growth of each APK: NOT_MEASURED.

## Artwork and licence

| Item | Source | Licence | In the app |
| --- | --- | --- | --- |
| Emoji outlines | [microsoft/fluentui-emoji](https://github.com/microsoft/fluentui-emoji), Flat style only, revision `1ffb34c752ecf5d402f04cfb4b392c77f57c54bc` | MIT, Copyright (c) Microsoft Corporation | modified: converted to plain outlines, split into parts, recombined |
| Emoji names and keywords | `metadata.json` of the same revision | MIT | English search in the Studio tab |
| Nepali search words | Unicode CLDR (already in the app) | Unicode-3.0 | reused, nothing added |
| Composer, pack tools, panel | this repository | Apache-2.0 | |

- The MIT text travels with the pack (`LICENSE-FLUENT-EMOJI.txt`, SHA-256
  `c2cfccb812fe482101a8f04597dfc5a9991a6b2748266c47ac91b6a5aae15383`) and is repeated in `NOTICE`, in its
  copy inside the APK, in `THIRD_PARTY_NOTICES.md` and, word for word, in the in-app list of third-party
  licences (entry `microsoft-fluent-emoji`, licence `fluent-emoji-mit`).
- `PROVENANCE.json` in the pack records the source revision, what was changed and the SHA-256 of every
  file. `docs/ASSET_PROVENANCE.json` lists the 19 files as the group `fluent-emoji-studio-parts`.
- The names Microsoft and Fluent appear in credits and licence notices only, never in the keyboard.
- The 3D, Color and High Contrast styles of the artwork set are not used.

The pack is rebuilt, or proven unchanged, with `tools/emoji-studio/build_pack.py`
(see [its README](../tools/emoji-studio/README.md)).

## When something goes wrong

No phone has run this feature yet, so every step that could fail on one ends in "nothing" and not in
a closed keyboard:

| What fails | What the user sees |
| --- | --- |
| The list of emoji (`index.tsv`) is missing or cannot be read | One sentence in the tab: "The Emoji Studio artwork could not be read." The read is tried again the next time the tab opens. |
| A line of the list is damaged, repeats an emoji that was already read, or has no size for the place of a face | That one emoji is not offered |
| The file with the outlines of a picked emoji cannot be read | The same sentence in the row of blends; the file is tried again on the next pick |
| A rule fails on the outlines of an emoji, or gives a picture that cannot be drawn (nothing to paint, numbers that are not finite) | That blend is not offered; the other blends of the pair are |
| A picture cannot be drawn or there is no memory for it | An empty place for that picture; the pictures held in memory are let go |
| A sticker file cannot be written or handed over | The short message of the sticker sender: "Could not render sticker right now." |
| A saved or ready-made blend names an emoji that is no longer in the pack | An empty place |
| The keyboard's Nepali emoji words cannot be loaded | Search still finds every emoji by its English name |
| Recents and favourites cannot be stored | The sticker is sent; the list stays as it was |

The first seven rows are covered by unit tests of the pack reader and the composer; the behaviour of
the panel itself can only be seen on a phone.

## What was checked

Checked here, without an Android SDK:

- 26 unit tests of the composer, the pack reader, history, cache rules and search
  (`EmojiStudioTest`), run on a desktop JVM against the pack in the tree. They draw with a small test
  canvas written in Kotlin, not with Android's.
- 27 tests of the pack tools and of the committed pack (`tools/emoji-studio/test_build_pack.py`),
  and the byte-for-byte rebuild of the pack from the pinned revision.
- The Android and Compose code was type-checked with the Kotlin compiler against `android.jar`, the
  Compose libraries and small stand-ins for the rest of the app. That is not a Gradle build.
- The repository guards: asset provenance, notices, SBOM compliance, packaging rules, private corpus
  guard.

Only a CI build can show: that the three editions build with Gradle, that the unit tests pass there,
and that `:app:verifyPackagedAssets` accepts the pack inside every APK.

Only a phone can show:

- that Android's `Canvas` draws the blends as the desktop does, and how long it takes;
- that the tab row and the panel fit on small screens and in landscape;
- that stickers arrive in WhatsApp (as a sticker), Telegram, Signal, Messenger, Gmail and Messages, and
  that the fallback text appears in a field that takes no pictures;
- memory use while scrolling the grid, and behaviour when Android trims memory;
- that recents and favourites survive a restart of the keyboard.

## Known limits

- 626 emoji of the artwork set are not in the pack, among them all people, hand gestures, symbols and
  flags.
- Blends are made by rules over shapes and colours. The quality is even for faces, hats, glasses and
  faces on things; a pattern or a new colour on a detailed drawing can look busy.
- Skin tone variants are not offered (people are left out).
- There is no animation.

## Nepali cultural blends

**In the app** (the "Nepali blends" tab): ten blends made only from emoji the pack already holds, so
no artwork was added. The list is `StudioPresets.NEPALI`; a unit test makes every one of them from the
pack. The choice is a first set and easy to change: it is ten names of blends.

| Blend | Made from |
| --- | --- |
| Momo with a face | `🥟` + `🥰` |
| Bowl of bhat with a face | `🍚` + `😋` |
| Cup of chiya | `🍵` + `☺️` |
| Himal with sunglasses | `🏔️` + `😎` |
| Kite (Dashain) | `🪁` + `😀` |
| Madal | `🪘` + `😉` |
| Heart of diyo lamps (Tihar) | `❤️` filled with `🪔` |
| Heart of momos | `❤️` filled with `🥟` |
| Red flower | `🌼` in the red of `❤️` |
| Rhinoceros among flowers | `🦏` filled with `🌼` |

### Proposal for the owner: original Nepali parts

The rest of this section is a proposal. Nothing in it is implemented and no artwork has been drawn.

**Needs original artwork**, drawn for Akshar by its contributors and licensed like the existing
character stickers (Apache-2.0), in the same flat style and the same pack format:

| Part | Kind | Use |
| --- | --- | --- |
| Dhaka topi | wearable, top of the head | on any face, animal face or round thing |
| Tika | wearable, forehead (a new place) | on any face |
| Marigold garland (sayapatri mala) | wearable, below the face (a new place) | Tihar, welcome |
| Lali gurans (rhododendron) | thing | pattern and colour donor |
| Danphe | being | colour donor |
| Momo plate, sel roti | things | face on a thing, pattern |
| Madal | thing | face on a thing |
| Himal silhouette (Sagarmatha, Machhapuchhre) | thing | face on a thing |
| Two-pennant shape in crimson with a blue border | thing | shape to fill with a pattern or a face |

What the owner would decide: whether to commission or draw these, who reviews them for cultural
accuracy, and whether the flag shape should be offered at all (the national flag has rules of use).
Two new wearable places (forehead, below the face) are small additions to the composer.
