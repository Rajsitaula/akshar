#!/usr/bin/env python3
"""Which emoji enter the Emoji Studio pack, and which role each of their outlines plays.

The Fluent Flat files have no layer names, so the roles are worked out here: by the shared head
outline of the smileys, by the small colour vocabulary of their features, by where an outline sits on
the face, and by a hand-checked table for the emoji where those rules are not enough
(``ROLE_OVERRIDES``). ``build_pack.py`` applies these rules; ``test_build_pack.py`` pins the results.

Roles
    head    the face itself and what is fixed to it behind the features (horns, a halo)
    cheeks  blush
    mouth   mouth, teeth, tongue and what belongs to the mouth
    eyes    eyes, brows, glasses and tears that run from the eyes
    extra   what floats around an expression (sweat, hearts, hands, steam)
    top     what sits on the head in front of the features (a hat, a bandage)
    body    every outline of an emoji that is not taken apart

Python standard library only.
"""

from __future__ import annotations

import colorsys
from typing import Dict, List, Optional, Sequence, Tuple

Part = Dict[str, object]
Circle = Tuple[float, float, float]

GROUP_CODES = {
    "Smileys & Emotion": "S",
    "Animals & Nature": "A",
    "Food & Drink": "F",
    "Activities": "C",
    "Travel & Places": "T",
    "Objects": "O",
    "Symbols": "Y",
}
GROUP_ORDER = list(GROUP_CODES)
KIND_ORDER = ["face", "creature", "animal", "heart", "thing", "being"]
# People would need skin tones and bodies taken apart; flags are not artwork to blend; the symbols are
# signs, buttons and religious emblems, none of which should get a face.
EXCLUDED_GROUPS = {"People & Body", "Flags", "Symbols"}

# The head outline that 83 smileys share, in the pack's path form.
CANONICAL_HEAD = (
    "M1600 3000C2533 3000 3000 2373 3000 1600C3000 827 2533 200 1600 200"
    "C666 200 200 827 200 1600C200 2373 666 3000 1600 3000Z"
)
CANONICAL_FRAME: Circle = (16.0, 16.0, 14.0)

PLAIN_HEARTS = {
    "Red heart", "Orange heart", "Yellow heart", "Green heart", "Blue heart", "Light blue heart",
    "Purple heart", "Brown heart", "Black heart", "Grey heart", "White heart", "Pink heart",
}
EXTRA_FACES = {
    "Star-struck", "Rolling on the floor laughing", "Head shaking horizontally", "Head shaking vertically",
}
CAT_FACES = {
    "Grinning cat", "Grinning cat with smiling eyes", "Cat with tears of joy", "Smiling cat with heart-eyes",
    "Cat with wry smile", "Kissing cat", "Weary cat", "Crying cat", "Pouting cat",
}
# Animal faces seen from the front. Their eyes are two dots and their mouth a small line, which can be
# taken off so that the eyes and mouth of a smiley take their place.
ANIMAL_FACES = {
    "Bear", "Cat face", "Cow face", "Dog face", "Fox", "Frog", "Hamster", "Koala", "Lion", "Monkey face",
    "Mouse face", "Panda", "Pig face", "Polar bear", "Rabbit face", "Tiger face", "Wolf",
}
# name -> {index: role} for the animal faces, where the rule in assign_animal_roles is not enough.
ANIMAL_OVERRIDES: Dict[str, Dict[int, str]] = {
    "Dog face": {2: "mouth"},
    "Frog": {1: "eyes", 2: "eyes", 3: "eyes", 4: "eyes"},
    "Rabbit face": {7: "mouth"},
}
# What lives in the animal group but has no face of its own: plants, shells, nests.
PLANTS_AND_NATURE = {
    "Blossom", "Bouquet", "Cactus", "Cherry blossom", "Coral", "Deciduous tree", "Empty nest", "Evergreen tree",
    "Fallen leaf", "Feather", "Four leaf clover", "Herb", "Hibiscus", "Hyacinth", "Leaf fluttering in wind",
    "Lotus", "Maple leaf", "Microbe", "Nest with eggs", "Palm tree", "Paw prints", "Pig nose", "Potted plant",
    "Rose", "Rosette", "Seedling", "Shamrock", "Sheaf of rice", "Spider web", "Spiral shell", "Sunflower",
    "Tulip", "White flower", "Wilted flower",
}
# Emoji outside the animal group that have a face of their own which cannot be taken off.
BEINGS = {
    "Alien", "Alien monster", "Exploding head", "Ghost", "Goblin", "Ogre", "Pile of poo", "Robot", "Skull",
    "Skull and crossbones", "Hear-no-evil monkey", "See-no-evil monkey", "Speak-no-evil monkey",
    "Crab", "Lobster", "Shrimp", "Squid",
    "Carp streamer", "Jack-o-lantern", "Japanese dolls", "Joker", "Nesting dolls", "Performing arts", "Piñata",
    "Teddy bear",
    "Carousel horse", "First quarter moon face", "Full moon face", "Last quarter moon face", "New moon face",
    "Snowman", "Snowman without snow", "Statue of liberty", "Sun with face", "Wind face",
    "Moai",
}
# Emoji that are left out although their group is taken.
LEFT_OUT = {
    # Places of worship and religious objects, and things of death and harm: not material for jokes.
    "Church", "Hindu temple", "Kaaba", "Mosque", "Shinto shrine", "Synagogue", "Prayer beads", "Hamsa",
    "Nazar amulet", "Coffin", "Funeral urn", "Headstone", "Cigarette", "Syringe", "Drop of blood",
    # Twenty-three clock faces that differ only in their hands.
    "One oclock", "Two oclock", "Three oclock", "Four oclock", "Five oclock", "Six oclock", "Seven oclock",
    "Eight oclock", "Nine oclock", "Ten oclock", "Twelve oclock", "One-thirty", "Two-thirty", "Three-thirty",
    "Four-thirty", "Five-thirty", "Six-thirty", "Seven-thirty", "Eight-thirty", "Nine-thirty", "Ten-thirty",
    "Eleven-thirty", "Twelve-thirty",
    # A face with a painted background, a face shown three times over, and two faces that are turned:
    # their eyes and mouths do not sit where the eyes and mouths of the other faces sit.
    "Face in clouds", "Shaking face", "Upside-down face", "Rolling on the floor laughing",
    # Eyes and mouth are one outline, or the whole face is drawn turned aside.
    "Head shaking horizontally", "Head shaking vertically",
}

DARK = {"402A32", "212121", "1C1C1C", "000000", "321B41"}
BLUSH = {"FF6723"}
HAND = {"FF822D"}
WATER = {"3F5FFF", "5092FF", "00A6ED", "83CBFF", "AEDDFF", "26C9FC"}
STEAM = {"E6E6E6", "D3D3D3", "C9C9C9"}
# An outline larger than this (square canvas units) in a colour that draws no feature belongs to the head.
BIG_OVERLAY_AREA = 60.0
# On a plain heart the face is centred this far down the heart and has this radius against its width.
HEART_FACE_HEIGHT = 0.44
HEART_FACE_WIDTH = 0.34
# A grey that covers at least this share of an emoji is its main colour.
MAIN_GREY_SHARE = 0.5
# The same when no single grey reaches that share but the greys together are this much of the picture.
MAIN_GREY_TOTAL_SHARE = 0.75
# Fills that draw eyes and mouths: an outline in one of them is never part of the head.
FEATURE_FILLS = DARK | {"FFFFFF", "BB1D80", "F70A8D"}

# name -> {index of the outline in the file: role}. Checked by eye on rendered sheets of every face.
ROLE_OVERRIDES: Dict[str, Dict[int, str]] = {
    "Anxious face with sweat": {9: "extra"},
    "Clown face": {5: "head"},
    "Cowboy hat face": {6: "head", 7: "head"},
    "Disguised face": {6: "eyes"},
    "Face exhaling": {2: "extra", 6: "extra"},
    "Face with monocle": {3: "eyes"},
    "Face with steam from nose": {6: "extra", 7: "extra", 16: "extra", 17: "extra"},
    "Money-mouth face": {2: "mouth"},
    "Thinking face": {1: "extra"},
    "Face vomiting": {4: "mouth"},
    "Face with head-bandage": {7: "top", 8: "top"},
    "Face with medical mask": {5: "mouth", 6: "mouth", 7: "mouth"},
    "Face with thermometer": {1: "cheeks", 6: "mouth", 7: "mouth", 11: "mouth", 12: "mouth", 13: "mouth"},
    "Hot face": {3: "extra"},
    "Melting face": {1: "head", 2: "head"},
    "Partying face": {
        1: "top", 2: "top", 3: "top", 4: "extra", 5: "extra", 8: "extra", 9: "extra", 10: "extra", 11: "mouth",
    },
    "Sad but relieved face": {8: "extra"},
    "Saluting face": {7: "extra"},
    "Sleepy face": {6: "extra"},
    "Smiling face with hearts": {4: "extra", 5: "extra", 6: "extra"},
    "Zipper-mouth face": {5: "mouth"},
}
# name -> circle of the face, where the outline of the head does not give it (a head in two colours
# is drawn as two outlines, neither of which is the whole head).
FRAME_OVERRIDES: Dict[str, Circle] = {
    "Anxious face with sweat": CANONICAL_FRAME,
    "Cold face": CANONICAL_FRAME,
    "Face screaming in fear": CANONICAL_FRAME,
    "Fearful face": CANONICAL_FRAME,
    "Hot face": CANONICAL_FRAME,
}
# name -> circle where a face goes on an emoji that is not taken apart, where the computed one is poor.
ANCHOR_OVERRIDES: Dict[str, Circle] = {}
# name -> how the emoji is worn on a face: slot, width against the width of the head, offset in head radii.
# In the slot "top" the offset places the lower edge of the emoji, in the other slots its centre.
WEARABLES: Dict[str, Dict[str, object]] = {
    "Crown": {"slot": "top", "scale": 0.80, "dx": 0.0, "dy": -0.62},
    "Top hat": {"slot": "top", "scale": 0.92, "dx": 0.0, "dy": -0.50},
    "Graduation cap": {"slot": "top", "scale": 1.10, "dx": 0.0, "dy": -0.42},
    "Billed cap": {"slot": "top", "scale": 1.00, "dx": 0.0, "dy": -0.42},
    "Womans hat": {"slot": "top", "scale": 1.15, "dx": 0.0, "dy": -0.40},
    "Glasses": {"slot": "eyes", "scale": 0.90, "dx": 0.0, "dy": -0.16},
    "Sunglasses": {"slot": "eyes", "scale": 0.90, "dx": 0.0, "dy": -0.16},
    "Goggles": {"slot": "eyes", "scale": 0.92, "dx": 0.0, "dy": -0.16},
    "Ribbon": {"slot": "side", "scale": 0.50, "dx": 0.52, "dy": -0.78},
}


def is_neutral(colour: str) -> bool:
    """White, black and greys: colours that say nothing about what an emoji looks like."""
    r, g, b = (int(colour[i:i + 2], 16) / 255.0 for i in (0, 2, 4))
    _, lightness, saturation = colorsys.rgb_to_hls(r, g, b)
    return saturation < 0.14 or lightness < 0.07 or lightness > 0.95


def kind_of(name: str, group: str) -> Optional[str]:
    """The kind of an emoji, or ``None`` for one the pack leaves out.

    ``face``      a round smiley, taken apart; gives and takes eyes and mouths
    ``creature``  a cat smiley, taken apart like a face
    ``animal``    an animal face whose dot eyes and mouth can be replaced by those of a smiley
    ``heart``     a plain heart
    ``thing``     kept whole; a face can be put on it
    ``being``     kept whole and has a face of its own, so it never gets a second one
    """
    if group in EXCLUDED_GROUPS or group not in GROUP_CODES or name in LEFT_OUT:
        return None
    if name in ANIMAL_FACES:
        return "animal"
    if name in BEINGS or (group == "Animals & Nature" and name not in PLANTS_AND_NATURE):
        return "being"
    if group == "Smileys & Emotion":
        if name in CAT_FACES:
            return "creature"
        if name in PLAIN_HEARTS:
            return "heart"
        if name in EXTRA_FACES or ("face" in name.lower().split() and "cat" not in name.lower()):
            return "face"
    return "thing"


def _inside(inner: Sequence[float], outer: Sequence[float], slack: float = 0.6) -> bool:
    return (
        inner[0] >= outer[0] - slack and inner[1] >= outer[1] - slack
        and inner[2] <= outer[2] + slack and inner[3] <= outer[3] + slack
    )


def assign_face_roles(name: str, parts: List[Part]) -> Optional[Circle]:
    """Sets ``role`` on every part of a face and returns the circle of the face.

    Returns ``None`` when no head can be found; the caller then keeps the emoji whole.
    """
    head_index = next((i for i, p in enumerate(parts) if p["path"] == CANONICAL_HEAD), -1)
    if head_index < 0:
        head_index = max(range(len(parts)), key=lambda i: float(parts[i]["area"]))  # type: ignore[arg-type]
    box = parts[head_index]["box"]
    width, height = box[2] - box[0], box[3] - box[1]  # type: ignore[index]
    if min(width, height) < 14.0:
        return None
    if all(abs(float(box[i]) - edge) <= 1.0 for i, edge in enumerate((2.0, 2.0, 30.0, 30.0))):  # type: ignore[index]
        frame: Circle = CANONICAL_FRAME
    else:
        frame = ((box[0] + box[2]) / 2.0, (box[1] + box[3]) / 2.0, min(width, height) / 2.0)  # type: ignore[index]
    frame = FRAME_OVERRIDES.get(name, frame)
    creature = name in CAT_FACES
    for index, part in enumerate(parts):
        fill = str(part["fill"])
        area = float(part["area"])  # type: ignore[arg-type]
        # Position on a face of the standard size, so one set of thresholds serves every head.
        x = (float(part["cx"]) - frame[0]) / frame[2] * 14.0 + 16.0  # type: ignore[arg-type]
        y = (float(part["cy"]) - frame[1]) / frame[2] * 14.0 + 16.0  # type: ignore[arg-type]
        if index <= head_index:
            role = "head"
        elif creature and fill in (BLUSH | HAND | {"FFB02E"}):
            role = "head"  # Inner ears, whiskers and paws of the cat faces.
        elif creature and fill == "F70A8D" and abs(x - 16.0) < 2.0 and 14.5 < y < 22.5 and area < 6.0:
            role = "head"  # The nose of the cat faces.
        elif fill in BLUSH:
            role = "cheeks"
        elif fill in HAND or fill in STEAM:
            role = "extra"
        elif area > BIG_OVERLAY_AREA and fill not in FEATURE_FILLS:
            role = "head"  # A second colour of the head itself: a blue forehead, a red one.
        elif fill in WATER:
            if y < 13.0:
                role = "extra"  # Sweat on the forehead, sleep signs.
            elif abs(x - 16.0) < 4.0 and y > 19.0:
                role = "mouth"  # Drool.
            else:
                role = "eyes"  # Tears.
        elif y < 15.0:
            role = "eyes"
        elif y > 18.5:
            role = "mouth"
        else:
            role = "eyes" if abs(x - 16.0) > 2.2 else "mouth"
        part["role"] = role
    for index, role in ROLE_OVERRIDES.get(name, {}).items():
        if index >= len(parts):
            raise SystemExit(f"{name}: override for outline {index}, the file has {len(parts)}")
        parts[index]["role"] = role
    return frame


def assign_animal_roles(name: str, parts: List[Part]) -> Optional[Circle]:
    """Marks the eyes and the mouth of an animal face and returns the circle a smiley's face maps onto.

    The eyes are the two equal small dark dots that mirror each other; the mouth is the lowest small dark
    outline on the middle line below them (the nose above it stays with the head). The circle is sized so
    that the eyes of a smiley land where the dots were: a smiley's eyes sit 11 units apart, 4 above its
    centre, on a head of radius 14.
    """
    for part in parts:
        part["role"] = "head"
    dark = [p for p in parts if str(p["fill"]) in DARK and 3.0 <= float(p["area"]) <= 8.0]  # type: ignore[arg-type]
    pair: Optional[Tuple[Part, Part]] = None
    for a in dark:
        for b in dark:
            if a is b or float(a["cx"]) >= float(b["cx"]):  # type: ignore[arg-type]
                continue
            mirrored = abs(float(a["cx"]) + float(b["cx"]) - 32.0) <= 1.6  # type: ignore[arg-type]
            level = abs(float(a["cy"]) - float(b["cy"])) <= 0.3  # type: ignore[arg-type]
            apart = float(b["cx"]) - float(a["cx"])  # type: ignore[arg-type]
            if mirrored and level and 5.0 <= apart <= 14.0 and abs(float(a["area"]) - float(b["area"])) < 0.3:  # type: ignore[arg-type]
                if pair is None or float(a["cy"]) < float(pair[0]["cy"]):  # type: ignore[arg-type]
                    pair = (a, b)
    overrides = ANIMAL_OVERRIDES.get(name, {})
    eye_indexes = [i for i, role in overrides.items() if role == "eyes"]
    if pair is not None and not eye_indexes:
        pair[0]["role"] = pair[1]["role"] = "eyes"
    for index, role in overrides.items():
        parts[index]["role"] = role
    eyes = [p for p in parts if p["role"] == "eyes"]
    if len(eyes) < 2:
        return None
    left = min(float(p["cx"]) for p in eyes)  # type: ignore[arg-type]
    right = max(float(p["cx"]) for p in eyes)  # type: ignore[arg-type]
    eye_y = sum(float(p["cy"]) for p in eyes) / len(eyes)  # type: ignore[arg-type]
    scale = (right - left) / 11.0
    below = [
        p for p in parts
        if p["role"] == "head" and str(p["fill"]) in (DARK | {"BB1D80"})
        and abs(float(p["cx"]) - 16.0) <= 1.0 and float(p["cy"]) > eye_y + 5.0 and float(p["area"]) <= 40.0  # type: ignore[arg-type]
    ]
    if below:
        max(below, key=lambda p: float(p["cy"]))["role"] = "mouth"  # type: ignore[arg-type]
    return ((left + right) / 2.0, eye_y + 4.0 * scale, 14.0 * scale)
