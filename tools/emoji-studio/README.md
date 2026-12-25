# Emoji Studio pack tools

These tools make the parts pack that Emoji Studio blends stickers from
(`app/src/main/assets/ime/emojistudio/`). The feature is described in
[docs/EMOJI_STUDIO.md](../../docs/EMOJI_STUDIO.md). Python standard library only.

| File | Purpose |
| --- | --- |
| `build_pack.py` | reads the artwork, writes or checks the pack |
| `svgnorm.py` | turns the small SVG subset of the artwork into plain outlines |
| `studio_rules.py` | which emoji are in the pack, their kinds, the roles of their parts, the wearables |
| `test_build_pack.py` | tests of the tools and of the committed pack |

## Source

[microsoft/fluentui-emoji](https://github.com/microsoft/fluentui-emoji), MIT License, Copyright (c)
Microsoft Corporation, at revision `1ffb34c752ecf5d402f04cfb4b392c77f57c54bc`. Only `LICENSE`,
`assets/*/metadata.json` and the `Flat` SVG of each emoji are read. The tool refuses another revision
and a `LICENSE` file whose SHA-256 is not the recorded one. The artwork is not kept in this repository.

## Use

```sh
# A checkout of the pinned revision with only the files the tool reads (the other styles are large):
git clone --filter=blob:none --no-checkout https://github.com/microsoft/fluentui-emoji
git -C fluentui-emoji sparse-checkout set --no-cone '/LICENSE' '/assets/*/metadata.json' \
    '/assets/*/Flat/*.svg' '/assets/*/Default/Flat/*.svg'
git -C fluentui-emoji checkout 1ffb34c752ecf5d402f04cfb4b392c77f57c54bc

# Prove that the committed pack is what that revision gives, byte for byte (writes nothing):
python3 tools/emoji-studio/build_pack.py --source fluentui-emoji --check

# Write the pack again after a change of the rules:
python3 tools/emoji-studio/build_pack.py --source fluentui-emoji

# Tests (no artwork needed):
python3 -B -m unittest -v tools/emoji-studio/test_build_pack.py
# The same with the byte-for-byte rebuild included:
AKSHAR_FLUENT_EMOJI_SOURCE=fluentui-emoji python3 -B -m unittest -v tools/emoji-studio/test_build_pack.py
```

The pack is the same on every run with the same input. After writing it, `PROVENANCE.json` carries the
new checksums; `docs/ASSET_PROVENANCE.json` must list every file of the folder (the packaging rules and
the tests fail otherwise).

## Pack format (version 1)

`index.tsv`, one line per emoji, tab separated:

| Column | Example | Meaning |
| --- | --- | --- |
| id | `1f600` | code points in lower-case hexadecimal, joined with `-` |
| glyph | `😀` | the emoji |
| shard | `0` | number of the `parts-NN.tsv` file that holds its parts |
| group | `S` | one letter: the group of the emoji |
| kind | `face` | `face`, `creature`, `animal`, `heart`, `thing` or `being` |
| anchor | `1600,1600,1400` | centre and radius of the place of a face |
| palette | `FFB02E` | up to three main colours, strongest first |
| wear | `top,80,0,-62` or `-` | place (`top`, `eyes`, `side`), size and offset in 1/100 when the emoji can be worn |
| name | `grinning face` | English name |
| keywords | `face\|grin` | English keywords, separated by `\|` |

`parts-NN.tsv`: a line `E <id>` starts an emoji; each following line `P <role> <fill> <rule> <path>` is
one filled outline, bottom first. `fill` is `RRGGBB` or `AARRGGBB`; `rule` is `e` for the even-odd fill
rule and `-` otherwise; `path` uses the commands `M`, `L`, `C`, `Q` and `Z` with whole numbers in 1/100
of a canvas unit on a canvas of 32 x 32 units.

## Changing the rules

- A new wearable: add it to `WEARABLES` in `studio_rules.py` with its place and size, rebuild, and look
  at the result on several faces.
- An emoji that blends badly: add it to `LEFT_OUT`, or correct the role of one of its parts in
  `ROLE_OVERRIDES`.
- A change of the format: raise `PACK_FORMAT` here and the reader in `StudioPack.kt` together, and
  raise `RENDER_VERSION` in `StudioCachePolicy.kt` so that stickers drawn from the old pack are not
  reused.
