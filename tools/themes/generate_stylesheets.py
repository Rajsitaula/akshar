#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Single-source Material 3 Expressive (SPEC_2025) Snygg v2 stylesheet generator.

Generates all 38 bundled Akshar stylesheets (32 in org.projectakshar.themes and
6 dynamic Material You stylesheets in org.projectakshar.themes.my) from one
declarative table so shapes, tonal roles, pressed morphs, and zero-shadow key
rules cannot drift.

Usage:
  python3 tools/themes/generate_stylesheets.py          # write all 38 stylesheets
  python3 tools/themes/generate_stylesheets.py --check  # exit 1 if any stylesheet differs
"""

from __future__ import annotations

import json
import sys
from pathlib import Path
from typing import Any, Dict, List, Tuple

REPO_ROOT = Path(__file__).resolve().parents[2]
THEME_ROOT = REPO_ROOT / "app" / "src" / "main" / "assets" / "ime" / "theme"
STATIC_STYLES_DIR = THEME_ROOT / "org.projectakshar.themes" / "stylesheets"
DYNAMIC_STYLES_DIR = THEME_ROOT / "org.projectakshar.themes.my" / "stylesheets"

SCHEMA_URL = "https://schemas.florisboard.org/snygg/v2/stylesheet"

# Canonical Material 3 Expressive shape scale (identical across all 38 stylesheets).
SHAPE_LETTER = "rounded-corner(12dp, 12dp, 12dp, 12dp)"
SHAPE_VARIANT = "rounded-corner(16dp, 16dp, 16dp, 16dp)"
SHAPE_LARGE = "rounded-corner(28dp, 28dp, 28dp, 28dp)"
SHAPE_FULL = "rounded-corner(50%, 50%, 50%, 50%)"
SHAPE_PRESSED_LETTER = "rounded-corner(20dp, 20dp, 20dp, 20dp)"
SHAPE_SHEET_TOP = "rounded-corner(28dp, 28dp, 0dp, 0dp)"

# Real key codes from KeyCode.kt + Akshar charactersMod/symbolsMod layouts:
# language_switch(-227), ime_ui_mode_media(-212), view_numeric_advanced(-205),
# view_numeric(-204), view_symbols2(-203), view_symbols(-202), view_characters(-201),
# caps_lock(-13), shift(-11), delete(-7), comma(44), period(46), danda(2404),
# zwnj(8204), zwj(8205).
FUNCTION_KEY_SELECTOR = (
    "key[code=-227,-212,-205,-204,-203,-202,-201,-13,-11,-7,44,46,2404,8204,8205]"
)

# HCT SPEC_2025 tonal role palettes for the 28 paired built-in themes.
# Computed from each theme's seed in HCT (SPEC_2025 Vibrant / Monochrome) with
# restrained neutral chroma and culturally recognisable primary accents.
STATIC_BASE_PALETTES: Dict[str, Dict[str, Any]] = {
    'akshar_parchment_day': {
        'seed': '#C8102E',
        'is_night': False,
        'amoled': False,
        'image': None,
        'alpha_key': 255,
        'alpha_func': 255,
        'alpha_sb': 255,
        'primary': '#C8102E',
        'primary_variant': '#A90022',
        'on_primary': '#FFFFFF',
        'primary_container': '#FFD6D4',
        'on_primary_container': '#571217',
        'secondary': '#565B6C',
        'on_secondary': '#F0F2FF',
        'secondary_container': '#DADFF3',
        'on_secondary_container': '#2A303F',
        'tertiary': '#765529',
        'on_tertiary': '#FFF0E3',
        'tertiary_container': '#FFD9AE',
        'on_tertiary_container': '#402700',
        'surface_container_lowest': '#FFFFFF',
        'surface_container_low': '#FCEFDE',
        'surface_container': '#F4E6D4',
        'surface_container_high': '#EFE0CE',
        'surface_container_highest': '#EADBC7',
        'on_surface': '#292319',
        'on_surface_variant': '#484B55',
        'outline': '#7F7569',
        'outline_variant': '#B7AB9E',
        'error': '#B02500',
    },
    'akshar_himalayan_night': {
        'seed': '#C8102E',
        'is_night': True,
        'amoled': False,
        'image': None,
        'alpha_key': 255,
        'alpha_func': 255,
        'alpha_sb': 255,
        'primary': '#F06A7E',
        'primary_variant': '#FF8293',
        'on_primary': '#480013',
        'primary_container': '#7A2D2F',
        'on_primary_container': '#FFE9E8',
        'secondary': '#DBE2F9',
        'on_secondary': '#4B5164',
        'secondary_container': '#3B4254',
        'on_secondary_container': '#DEE5FC',
        'tertiary': '#FFDDB6',
        'on_tertiary': '#6B4C21',
        'tertiary_container': '#5F4117',
        'on_tertiary_container': '#FFEBD6',
        'surface_container_lowest': '#000000',
        'surface_container_low': '#0F131D',
        'surface_container': '#151924',
        'surface_container_high': '#1B1F2B',
        'surface_container_highest': '#202633',
        'on_surface': '#EBEDFB',
        'on_surface_variant': '#C3C6D3',
        'outline': '#727581',
        'outline_variant': '#444852',
        'error': '#FF7351',
    },
    'akshar_shivaratri_day': {
        'seed': '#2B509A',
        'is_night': False,
        'amoled': False,
        'image': 'shivaratri_day',
        'alpha_key': 152,
        'alpha_func': 178,
        'alpha_sb': 92,
        'primary': '#244A94',
        'primary_variant': '#083781',
        'on_primary': '#FFFFFF',
        'primary_container': '#D5DFFF',
        'on_primary_container': '#002966',
        'secondary': '#545B6E',
        'on_secondary': '#F0F2FF',
        'secondary_container': '#D8DFF6',
        'on_secondary_container': '#252C3D',
        'tertiary': '#735722',
        'on_tertiary': '#FFF1DE',
        'tertiary_container': '#FFDA9F',
        'on_tertiary_container': '#3C2800',
        'surface_container_lowest': '#FFFFFF',
        'surface_container_low': '#EDF1FB',
        'surface_container': '#E4E8F3',
        'surface_container_high': '#DEE2EE',
        'surface_container_highest': '#D8DDE9',
        'on_surface': '#1C2026',
        'on_surface_variant': '#3A3D48',
        'outline': '#73777F',
        'outline_variant': '#AAADB6',
        'error': '#B31B25',
    },
    'akshar_shivaratri_night': {
        'seed': '#2B509A',
        'is_night': True,
        'amoled': False,
        'image': 'shivaratri_night',
        'alpha_key': 176,
        'alpha_func': 186,
        'alpha_sb': 112,
        'primary': '#E2B24C',
        'primary_variant': '#F7C55D',
        'on_primary': '#2B1D00',
        'primary_container': '#264483',
        'on_primary_container': '#E9EDFF',
        'secondary': '#D7DFFA',
        'on_secondary': '#475065',
        'secondary_container': '#2C3549',
        'on_secondary_container': '#EDF0FF',
        'tertiary': '#FFE1B3',
        'on_tertiary': '#6A4F1B',
        'tertiary_container': '#5C420F',
        'on_tertiary_container': '#FFEBCF',
        'surface_container_lowest': '#000000',
        'surface_container_low': '#0F1320',
        'surface_container': '#141927',
        'surface_container_high': '#191D29',
        'surface_container_highest': '#202536',
        'on_surface': '#F4F5FF',
        'on_surface_variant': '#E2E5F6',
        'outline': '#717583',
        'outline_variant': '#444755',
        'error': '#FF716C',
    },
    'akshar_dashain_day': {
        'seed': '#B81D24',
        'is_night': False,
        'amoled': False,
        'image': 'dashain_day',
        'alpha_key': 153,
        'alpha_func': 178,
        'alpha_sb': 102,
        'primary': '#B81D24',
        'primary_variant': '#9C0014',
        'on_primary': '#FFFFFF',
        'primary_container': '#FFD6D3',
        'on_primary_container': '#581111',
        'secondary': '#725544',
        'on_secondary': '#FFF0E9',
        'secondary_container': '#FFD8C2',
        'on_secondary_container': '#3E2718',
        'tertiary': '#785525',
        'on_tertiary': '#FFF0E3',
        'tertiary_container': '#FFD9AF',
        'on_tertiary_container': '#412600',
        'surface_container_lowest': '#FFFFFF',
        'surface_container_low': '#FEEEE2',
        'surface_container': '#F6E5D8',
        'surface_container_high': '#F0E0D2',
        'surface_container_highest': '#EBDACB',
        'on_surface': '#251E17',
        'on_surface_variant': '#4B3A31',
        'outline': '#80756C',
        'outline_variant': '#B8ABA1',
        'error': '#B02500',
    },
    'akshar_dashain_night': {
        'seed': '#B81D24',
        'is_night': True,
        'amoled': False,
        'image': 'dashain_night',
        'alpha_key': 160,
        'alpha_func': 182,
        'alpha_sb': 110,
        'primary': '#EE6E68',
        'primary_variant': '#FF847D',
        'on_primary': '#480005',
        'primary_container': '#7C2C29',
        'on_primary_container': '#FFE9E7',
        'secondary': '#F5C9B0',
        'on_secondary': '#5F412F',
        'secondary_container': '#4A2E1E',
        'on_secondary_container': '#FFEDE5',
        'tertiary': '#FFDDB7',
        'on_tertiary': '#6D4B1C',
        'tertiary_container': '#604012',
        'on_tertiary_container': '#FFEBD6',
        'surface_container_lowest': '#000000',
        'surface_container_low': '#11131D',
        'surface_container': '#171924',
        'surface_container_high': '#1B1D27',
        'surface_container_highest': '#232533',
        'on_surface': '#F3F2FF',
        'on_surface_variant': '#F6D7C6',
        'outline': '#747581',
        'outline_variant': '#464752',
        'error': '#FF7351',
    },
    'akshar_tihar_day': {
        'seed': '#B55908',
        'is_night': False,
        'amoled': False,
        'image': 'tihar_day',
        'alpha_key': 155,
        'alpha_func': 180,
        'alpha_sb': 108,
        'primary': '#B55908',
        'primary_variant': '#974800',
        'on_primary': '#FFFFFF',
        'primary_container': '#FFD8C1',
        'on_primary_container': '#4B2000',
        'secondary': '#745543',
        'on_secondary': '#FFF0E9',
        'secondary_container': '#FFD8C3',
        'on_secondary_container': '#3F2617',
        'tertiary': '#854B4A',
        'on_tertiary': '#FFEFEE',
        'tertiary_container': '#FFD6D4',
        'on_tertiary_container': '#4C1D1D',
        'surface_container_lowest': '#FFFFFF',
        'surface_container_low': '#FFEEDD',
        'surface_container': '#F8E5D2',
        'surface_container_high': '#F3DFCB',
        'surface_container_highest': '#EEDAC5',
        'on_surface': '#261E14',
        'on_surface_variant': '#4C3A2F',
        'outline': '#817567',
        'outline_variant': '#B9AB9C',
        'error': '#B02500',
    },
    'akshar_tihar_night': {
        'seed': '#B55908',
        'is_night': True,
        'amoled': False,
        'image': 'tihar_night',
        'alpha_key': 176,
        'alpha_func': 188,
        'alpha_sb': 118,
        'primary': '#F2B23E',
        'primary_variant': '#FFC970',
        'on_primary': '#2D1C00',
        'primary_container': '#733500',
        'on_primary_container': '#FFEADF',
        'secondary': '#FED1B9',
        'on_secondary': '#654634',
        'secondary_container': '#4A2E1E',
        'on_secondary_container': '#FFEDE5',
        'tertiary': '#FFC3C0',
        'on_tertiary': '#6E3837',
        'tertiary_container': '#6D3736',
        'on_tertiary_container': '#FFE9E7',
        'surface_container_lowest': '#000000',
        'surface_container_low': '#1D0F15',
        'surface_container': '#24151B',
        'surface_container_high': '#271A1F',
        'surface_container_highest': '#332127',
        'on_surface': '#FFF0F3',
        'on_surface_variant': '#F6D7C7',
        'outline': '#847076',
        'outline_variant': '#544349',
        'error': '#FF7351',
    },
    'akshar_kumari_day': {
        'seed': '#9E1422',
        'is_night': False,
        'amoled': False,
        'image': 'kumari_day',
        'alpha_key': 155,
        'alpha_func': 180,
        'alpha_sb': 108,
        'primary': '#9E1422',
        'primary_variant': '#810015',
        'on_primary': '#FFFFFF',
        'primary_container': '#FFD6D4',
        'on_primary_container': '#581114',
        'secondary': '#74544A',
        'on_secondary': '#FFEFEB',
        'secondary_container': '#FFD7CB',
        'on_secondary_container': '#3F261D',
        'tertiary': '#76561E',
        'on_tertiary': '#FFF0E0',
        'tertiary_container': '#FFDAA5',
        'on_tertiary_container': '#3E2800',
        'surface_container_lowest': '#FFFFFF',
        'surface_container_low': '#FFEDE4',
        'surface_container': '#F9E4D8',
        'surface_container_high': '#F4DED1',
        'surface_container_highest': '#EFD8CB',
        'on_surface': '#271E17',
        'on_surface_variant': '#4C3A34',
        'outline': '#82746B',
        'outline_variant': '#BBAAA0',
        'error': '#B02500',
    },
    'akshar_kumari_night': {
        'seed': '#9E1422',
        'is_night': True,
        'amoled': False,
        'image': 'kumari_night',
        'alpha_key': 160,
        'alpha_func': 182,
        'alpha_sb': 110,
        'primary': '#EBB94E',
        'primary_variant': '#FFCD67',
        'on_primary': '#2B1D00',
        'primary_container': '#7C2C2C',
        'on_primary_container': '#FFE9E7',
        'secondary': '#F7C7B8',
        'on_secondary': '#603F35',
        'secondary_container': '#4B2D23',
        'on_secondary_container': '#FFEDE8',
        'tertiary': '#FFDAA5',
        'on_tertiary': '#694A13',
        'tertiary_container': '#5F410A',
        'on_tertiary_container': '#FFEBD2',
        'surface_container_lowest': '#000000',
        'surface_container_low': '#1F0F11',
        'surface_container': '#261517',
        'surface_container_high': '#29191C',
        'surface_container_highest': '#352023',
        'on_surface': '#FFF0F1',
        'on_surface_variant': '#F7D6CC',
        'outline': '#877072',
        'outline_variant': '#574345',
        'error': '#FF7351',
    },
    'akshar_everest_day': {
        'seed': '#1F5FA8',
        'is_night': False,
        'amoled': False,
        'image': 'everest',
        'alpha_key': 158,
        'alpha_func': 180,
        'alpha_sb': 74,
        'primary': '#1F5FA8',
        'primary_variant': '#004B90',
        'on_primary': '#FFFFFF',
        'primary_container': '#D0E0FF',
        'on_primary_container': '#002C58',
        'secondary': '#525C6C',
        'on_secondary': '#EDF3FF',
        'secondary_container': '#D6E0F3',
        'on_secondary_container': '#222D3B',
        'tertiary': '#765529',
        'on_tertiary': '#FFF0E3',
        'tertiary_container': '#FFD9AE',
        'on_tertiary_container': '#402700',
        'surface_container_lowest': '#FFFFFF',
        'surface_container_low': '#ECF1FA',
        'surface_container': '#E3E8F2',
        'surface_container_high': '#DDE3EE',
        'surface_container_highest': '#D6DDE9',
        'on_surface': '#1B2026',
        'on_surface_variant': '#383E47',
        'outline': '#72777E',
        'outline_variant': '#A9ADB5',
        'error': '#B31B25',
    },
    'akshar_everest_night': {
        'seed': '#1F5FA8',
        'is_night': True,
        'amoled': False,
        'image': 'everest_night',
        'alpha_key': 168,
        'alpha_func': 184,
        'alpha_sb': 114,
        'primary': '#7CB6F5',
        'primary_variant': '#97C8FF',
        'on_primary': '#00213C',
        'primary_container': '#134781',
        'on_primary_container': '#E7EEFF',
        'secondary': '#D6E3FA',
        'on_secondary': '#465365',
        'secondary_container': '#293646',
        'on_secondary_container': '#EAF1FF',
        'tertiary': '#FFDDB6',
        'on_tertiary': '#6B4C21',
        'tertiary_container': '#5F4117',
        'on_tertiary_container': '#FFEBD6',
        'surface_container_lowest': '#000000',
        'surface_container_low': '#0D131F',
        'surface_container': '#131A27',
        'surface_container_high': '#181E29',
        'surface_container_highest': '#1E2636',
        'on_surface': '#F2F5FF',
        'on_surface_variant': '#DFE5F4',
        'outline': '#707583',
        'outline_variant': '#424855',
        'error': '#FF716C',
    },
    'akshar_chandra_surya_day': {
        'seed': '#1E3F8A',
        'is_night': False,
        'amoled': False,
        'image': 'chandra_surya_day',
        'alpha_key': 156,
        'alpha_func': 180,
        'alpha_sb': 92,
        'primary': '#C8102E',
        'primary_variant': '#A90022',
        'on_primary': '#FFFFFF',
        'primary_container': '#D7DFFF',
        'on_primary_container': '#072867',
        'secondary': '#545B6E',
        'on_secondary': '#F0F2FF',
        'secondary_container': '#D9DFF6',
        'on_secondary_container': '#252C3D',
        'tertiary': '#854B4A',
        'on_tertiary': '#FFEFEE',
        'tertiary_container': '#FFD6D4',
        'on_tertiary_container': '#4C1D1E',
        'surface_container_lowest': '#FFFFFF',
        'surface_container_low': '#EEF1F9',
        'surface_container': '#E5E8F1',
        'surface_container_high': '#DFE2EC',
        'surface_container_highest': '#D8DDE7',
        'on_surface': '#1C2025',
        'on_surface_variant': '#3A3D48',
        'outline': '#74777E',
        'outline_variant': '#AAADB4',
        'error': '#B31B25',
    },
    'akshar_chandra_surya_night': {
        'seed': '#1E3F8A',
        'is_night': True,
        'amoled': False,
        'image': 'chandra_surya',
        'alpha_key': 158,
        'alpha_func': 182,
        'alpha_sb': 74,
        'primary': '#F06A7E',
        'primary_variant': '#FF8293',
        'on_primary': '#480013',
        'primary_container': '#2A4483',
        'on_primary_container': '#EAEDFF',
        'secondary': '#DAE2FD',
        'on_secondary': '#495167',
        'secondary_container': '#2C3449',
        'on_secondary_container': '#EDF0FF',
        'tertiary': '#FFC3C1',
        'on_tertiary': '#6D3837',
        'tertiary_container': '#6D3737',
        'on_tertiary_container': '#FFE9E8',
        'surface_container_lowest': '#000000',
        'surface_container_low': '#0E1320',
        'surface_container': '#141927',
        'surface_container_high': '#191D29',
        'surface_container_highest': '#1F2536',
        'on_surface': '#F2F3FF',
        'on_surface_variant': '#D9DCED',
        'outline': '#717583',
        'outline_variant': '#434855',
        'error': '#FF716C',
    },
    'akshar_jhanda_day': {
        'seed': '#C8102E',
        'is_night': False,
        'amoled': False,
        'image': 'jhanda_day',
        'alpha_key': 150,
        'alpha_func': 184,
        'alpha_sb': 108,
        'primary': '#003893',
        'primary_variant': '#002970',
        'on_primary': '#FFFFFF',
        'primary_container': '#FFD6D4',
        'on_primary_container': '#581016',
        'secondary': '#535B74',
        'on_secondary': '#F1F2FF',
        'secondary_container': '#D7DFFD',
        'on_secondary_container': '#232B43',
        'tertiary': '#765529',
        'on_tertiary': '#FFF0E3',
        'tertiary_container': '#FFD9AE',
        'on_tertiary_container': '#402700',
        'surface_container_lowest': '#FFFFFF',
        'surface_container_low': '#FFECEF',
        'surface_container': '#F7E4E6',
        'surface_container_high': '#F2DEE0',
        'surface_container_highest': '#ECD8DB',
        'on_surface': '#261D1F',
        'on_surface_variant': '#393D4C',
        'outline': '#817476',
        'outline_variant': '#B8A9AB',
        'error': '#B02500',
    },
    'akshar_jhanda_night': {
        'seed': '#C8102E',
        'is_night': True,
        'amoled': False,
        'image': 'jhanda',
        'alpha_key': 176,
        'alpha_func': 184,
        'alpha_sb': 78,
        'primary': '#003893',
        'primary_variant': '#002B75',
        'on_primary': '#FFFFFF',
        'primary_container': '#7C2C2E',
        'on_primary_container': '#FFE9E8',
        'secondary': '#CDD6F8',
        'on_secondary': '#414A66',
        'secondary_container': '#2B344F',
        'on_secondary_container': '#EEF0FF',
        'tertiary': '#FFDDB6',
        'on_tertiary': '#6B4C21',
        'tertiary_container': '#5F4117',
        'on_tertiary_container': '#FFEBD6',
        'surface_container_lowest': '#000000',
        'surface_container_low': '#220D10',
        'surface_container': '#2A1316',
        'surface_container_high': '#2C181A',
        'surface_container_highest': '#3A1E21',
        'on_surface': '#FFF0F0',
        'on_surface_variant': '#D8DCF0',
        'outline': '#8C6E70',
        'outline_variant': '#5B4143',
        'error': '#FF7351',
    },
    'akshar_rastriya_day': {
        'seed': '#2A6648',
        'is_night': False,
        'amoled': False,
        'image': 'rastriya',
        'alpha_key': 164,
        'alpha_func': 184,
        'alpha_sb': 82,
        'primary': '#C8102E',
        'primary_variant': '#A90022',
        'on_primary': '#FFFFFF',
        'primary_container': '#CDE5D7',
        'on_primary_container': '#103422',
        'secondary': '#4D6054',
        'on_secondary': '#E3F8E9',
        'secondary_container': '#D0E5D6',
        'on_secondary_container': '#1F3026',
        'tertiary': '#834C4B',
        'on_tertiary': '#FFEFEE',
        'tertiary_container': '#FFD6D4',
        'on_tertiary_container': '#4A1E1F',
        'surface_container_lowest': '#FFFFFF',
        'surface_container_low': '#ECF2EB',
        'surface_container': '#E3EAE3',
        'surface_container_high': '#DDE5DD',
        'surface_container_highest': '#D6DFD7',
        'on_surface': '#1B211D',
        'on_surface_variant': '#364039',
        'outline': '#727873',
        'outline_variant': '#A9AFA9',
        'error': '#B31B25',
    },
    'akshar_rastriya_night': {
        'seed': '#2A6648',
        'is_night': True,
        'amoled': False,
        'image': 'rastriya_night',
        'alpha_key': 166,
        'alpha_func': 184,
        'alpha_sb': 106,
        'primary': '#EE687A',
        'primary_variant': '#FF7D8D',
        'on_primary': '#480012',
        'primary_container': '#1C4A35',
        'on_primary_container': '#DBF6E6',
        'secondary': '#D0E8D7',
        'on_secondary': '#41574A',
        'secondary_container': '#24392D',
        'on_secondary_container': '#DEF7E5',
        'tertiary': '#FFCBC9',
        'on_tertiary': '#703C3C',
        'tertiary_container': '#6B3838',
        'on_tertiary_container': '#FFE9E8',
        'surface_container_lowest': '#000000',
        'surface_container_low': '#091611',
        'surface_container': '#0E1C17',
        'surface_container_high': '#14201B',
        'surface_container_highest': '#192922',
        'on_surface': '#ECF9F1',
        'on_surface_variant': '#DAE9DF',
        'outline': '#6B7871',
        'outline_variant': '#3E4B45',
        'error': '#FF716C',
    },
    'akshar_dhaka_topi_day': {
        'seed': '#9C2A1F',
        'is_night': False,
        'amoled': False,
        'image': 'dhaka_topi',
        'alpha_key': 162,
        'alpha_func': 184,
        'alpha_sb': 82,
        'primary': '#9C2A1F',
        'primary_variant': '#83170F',
        'on_primary': '#FFFFFF',
        'primary_container': '#FFD6D0',
        'on_primary_container': '#56140D',
        'secondary': '#725544',
        'on_secondary': '#FFF0E8',
        'secondary_container': '#FFD8C2',
        'on_secondary_container': '#3E2718',
        'tertiary': '#386451',
        'on_tertiary': '#CDFEE4',
        'tertiary_container': '#BAEAD2',
        'on_tertiary_container': '#013323',
        'surface_container_lowest': '#FFFFFF',
        'surface_container_low': '#FFEEE1',
        'surface_container': '#F8E5D6',
        'surface_container_high': '#F3DFD0',
        'surface_container_highest': '#EED9C9',
        'on_surface': '#271E16',
        'on_surface_variant': '#4B3A30',
        'outline': '#81746A',
        'outline_variant': '#B9AA9F',
        'error': '#B41340',
    },
    'akshar_dhaka_topi_night': {
        'seed': '#9C2A1F',
        'is_night': True,
        'amoled': False,
        'image': 'dhaka_topi_night',
        'alpha_key': 156,
        'alpha_func': 180,
        'alpha_sb': 114,
        'primary': '#EC826C',
        'primary_variant': '#FF9882',
        'on_primary': '#460600',
        'primary_container': '#7A2E25',
        'on_primary_container': '#FFE9E6',
        'secondary': '#FFD4BD',
        'on_secondary': '#654836',
        'secondary_container': '#492F1F',
        'on_secondary_container': '#FFEDE5',
        'tertiary': '#E7FFF1',
        'on_tertiary': '#3B6854',
        'tertiary_container': '#224F3D',
        'on_tertiary_container': '#C8F9E0',
        'surface_container_lowest': '#000000',
        'surface_container_low': '#1C100D',
        'surface_container': '#241613',
        'surface_container_high': '#271B17',
        'surface_container_highest': '#32221E',
        'on_surface': '#FFF1ED',
        'on_surface_variant': '#F4D7C8',
        'outline': '#84716D',
        'outline_variant': '#544441',
        'error': '#FF6E84',
    },
    'akshar_daura_day': {
        'seed': '#6E5A3A',
        'is_night': False,
        'amoled': False,
        'image': 'daura',
        'alpha_key': 164,
        'alpha_func': 184,
        'alpha_sb': 82,
        'primary': '#6E5A3A',
        'primary_variant': '#594628',
        'on_primary': '#FFFFFF',
        'primary_container': '#FFDAA2',
        'on_primary_container': '#3D2800',
        'secondary': '#665A45',
        'on_secondary': '#FFF1DD',
        'secondary_container': '#EFDDC2',
        'on_secondary_container': '#352B19',
        'tertiary': '#7B5236',
        'on_tertiary': '#FFF0E8',
        'tertiary_container': '#FFD8C1',
        'on_tertiary_container': '#44240C',
        'surface_container_lowest': '#FFFFFF',
        'surface_container_low': '#F9EFE1',
        'surface_container': '#F1E7D7',
        'surface_container_high': '#ECE1D1',
        'surface_container_highest': '#E6DCCA',
        'on_surface': '#231F17',
        'on_surface_variant': '#443D30',
        'outline': '#7D766B',
        'outline_variant': '#B4ACA0',
        'error': '#B02500',
    },
    'akshar_daura_night': {
        'seed': '#6E5A3A',
        'is_night': True,
        'amoled': False,
        'image': 'daura_night',
        'alpha_key': 156,
        'alpha_func': 180,
        'alpha_sb': 108,
        'primary': '#DEC08A',
        'primary_variant': '#F2D39C',
        'on_primary': '#2B1D00',
        'primary_container': '#5F4100',
        'on_primary_container': '#FFEBD0',
        'secondary': '#F4E0C0',
        'on_secondary': '#5E5038',
        'secondary_container': '#3F331D',
        'on_secondary_container': '#FFEFD7',
        'tertiary': '#FFD8C1',
        'on_tertiary': '#6E472C',
        'tertiary_container': '#643E24',
        'on_tertiary_container': '#FFEADE',
        'surface_container_lowest': '#000000',
        'surface_container_low': '#17130B',
        'surface_container': '#1E1910',
        'surface_container_high': '#221D15',
        'surface_container_highest': '#2B251A',
        'on_surface': '#FDF2E5',
        'on_surface_variant': '#E9DBC7',
        'outline': '#7C746A',
        'outline_variant': '#4D473D',
        'error': '#FF7351',
    },
    'akshar_crimson_day': {
        'seed': '#C8102E',
        'is_night': False,
        'amoled': False,
        'image': 'laliguras_day',
        'alpha_key': 158,
        'alpha_func': 178,
        'alpha_sb': 104,
        'primary': '#C8102E',
        'primary_variant': '#A90022',
        'on_primary': '#FFFFFF',
        'primary_container': '#FFD6D4',
        'on_primary_container': '#581016',
        'secondary': '#715457',
        'on_secondary': '#FFEFEF',
        'secondary_container': '#FED6D9',
        'on_secondary_container': '#422A2D',
        'tertiary': '#765529',
        'on_tertiary': '#FFF0E3',
        'tertiary_container': '#FFD9AE',
        'on_tertiary_container': '#402700',
        'surface_container_lowest': '#FFFFFF',
        'surface_container_low': '#FFECEF',
        'surface_container': '#F9E3E6',
        'surface_container_high': '#F4DDE1',
        'surface_container_highest': '#EFD7DB',
        'on_surface': '#2B2123',
        'on_surface_variant': '#3F2D30',
        'outline': '#827376',
        'outline_variant': '#BAA9AC',
        'error': '#B02500',
    },
    'akshar_crimson_night': {
        'seed': '#C8102E',
        'is_night': True,
        'amoled': False,
        'image': 'laliguras_night',
        'alpha_key': 168,
        'alpha_func': 182,
        'alpha_sb': 112,
        'primary': '#F06A7E',
        'primary_variant': '#FF8293',
        'on_primary': '#480013',
        'primary_container': '#7C2C2E',
        'on_primary_container': '#FFE9E8',
        'secondary': '#F6CACE',
        'on_secondary': '#604145',
        'secondary_container': '#583A3E',
        'on_secondary_container': '#FFDDE0',
        'tertiary': '#FFDDB6',
        'on_tertiary': '#6B4C21',
        'tertiary_container': '#5F4117',
        'on_tertiary_container': '#FFEBD6',
        'surface_container_lowest': '#000000',
        'surface_container_low': '#1E0F14',
        'surface_container': '#25151A',
        'surface_container_high': '#2D1A21',
        'surface_container_highest': '#342027',
        'on_surface': '#FFE8ED',
        'on_surface_variant': '#F3DDDF',
        'outline': '#857076',
        'outline_variant': '#564348',
        'error': '#FF7351',
    },
    'akshar_white_day': {
        'seed': '#5E626B',
        'is_night': False,
        'amoled': False,
        'image': None,
        'alpha_key': 255,
        'alpha_func': 255,
        'alpha_sb': 255,
        'primary': '#1B1C20',
        'primary_variant': '#27282C',
        'on_primary': '#FFFFFF',
        'primary_container': '#D8DADF',
        'on_primary_container': '#141518',
        'secondary': '#5E5E5E',
        'on_secondary': '#FFFFFF',
        'secondary_container': '#E2E4E9',
        'on_secondary_container': '#1C1D22',
        'tertiary': '#3B3B3B',
        'on_tertiary': '#E2E2E2',
        'tertiary_container': '#DCDFE5',
        'on_tertiary_container': '#121316',
        'surface_container_lowest': '#FFFFFF',
        'surface_container_low': '#F3F3F3',
        'surface_container': '#EEEEEE',
        'surface_container_high': '#E8E8E8',
        'surface_container_highest': '#E2E2E2',
        'on_surface': '#15161A',
        'on_surface_variant': '#454852',
        'outline': '#777777',
        'outline_variant': '#C6C6C6',
        'error': '#BA1A1A',
    },
    'akshar_amoled_night': {
        'seed': '#5E626B',
        'is_night': True,
        'amoled': True,
        'image': None,
        'alpha_key': 255,
        'alpha_func': 255,
        'alpha_sb': 255,
        'primary': '#ECEEF2',
        'primary_variant': '#E6E8EC',
        'on_primary': '#1D2023',
        'primary_container': '#3A3B40',
        'on_primary_container': '#F4F5F8',
        'secondary': '#C6C6C6',
        'on_secondary': '#1B1B1B',
        'secondary_container': '#2B2C31',
        'on_secondary_container': '#E8EAEE',
        'tertiary': '#E2E2E2',
        'on_tertiary': '#1B1B1B',
        'tertiary_container': '#3E4046',
        'on_tertiary_container': '#FFFFFF',
        'surface_container_lowest': '#000000',
        'surface_container_low': '#0A0B0E',
        'surface_container': '#000000',
        'surface_container_high': '#16171B',
        'surface_container_highest': '#24262C',
        'on_surface': '#F3F4F7',
        'on_surface_variant': '#B9BDC7',
        'outline': '#919191',
        'outline_variant': '#474747',
        'error': '#FFB4AB',
    },
    'akshar_day': {
        'seed': '#1B2A4A',
        'is_night': False,
        'amoled': False,
        'image': None,
        'alpha_key': 255,
        'alpha_func': 255,
        'alpha_sb': 255,
        'primary': '#1E3A6F',
        'primary_variant': '#112A56',
        'on_primary': '#FFFFFF',
        'primary_container': '#D6E2FF',
        'on_primary_container': '#0F2752',
        'secondary': '#545B6E',
        'on_secondary': '#F0F2FF',
        'secondary_container': '#DCE2F4',
        'on_secondary_container': '#1F2942',
        'tertiary': '#7B541B',
        'on_tertiary': '#FFF0E3',
        'tertiary_container': '#FCE5C2',
        'on_tertiary_container': '#4A2E03',
        'surface_container_lowest': '#FFFFFF',
        'surface_container_low': '#F1F2F7',
        'surface_container': '#E8EAF1',
        'surface_container_high': '#E1E4EE',
        'surface_container_highest': '#DADDE8',
        'on_surface': '#1B2335',
        'on_surface_variant': '#474E61',
        'outline': '#767A86',
        'outline_variant': '#B4B8C4',
        'error': '#B31B25',
    },
    'akshar_night': {
        'seed': '#1B2A4A',
        'is_night': True,
        'amoled': False,
        'image': None,
        'alpha_key': 255,
        'alpha_func': 255,
        'alpha_sb': 255,
        'primary': '#9CB8F6',
        'primary_variant': '#B5CBFA',
        'on_primary': '#0C214A',
        'primary_container': '#274175',
        'on_primary_container': '#E5ECFF',
        'secondary': '#D6DFF8',
        'on_secondary': '#444C62',
        'secondary_container': '#2C3449',
        'on_secondary_container': '#DFE6FB',
        'tertiary': '#FFD9AE',
        'on_tertiary': '#6E4810',
        'tertiary_container': '#5C3E12',
        'on_tertiary_container': '#FFEBD2',
        'surface_container_lowest': '#000000',
        'surface_container_low': '#10131B',
        'surface_container': '#161A24',
        'surface_container_high': '#1E222E',
        'surface_container_highest': '#262B3A',
        'on_surface': '#ECEFF8',
        'on_surface_variant': '#BDC3D4',
        'outline': '#747986',
        'outline_variant': '#454A58',
        'error': '#FF716C',
    },
}

# Legacy unpaired static stylesheets (derived from Classic HCT roles).
LEGACY_STATIC_VARIANTS: Tuple[Tuple[str, str, bool, bool], ...] = (
    # (theme_id, base_palette_id, borderless, amoled)
    ("akshar_day_borderless", "akshar_day", True, False),
    ("akshar_night_borderless", "akshar_night", True, False),
    ("akshar_pure_night", "akshar_night", False, True),
    ("akshar_pure_night_borderless", "akshar_night", True, True),
)

# Dynamic Material You (SPEC_2025 Expressive) stylesheets in org.projectakshar.themes.my.
DYNAMIC_THEMES: Tuple[Tuple[str, bool, bool, bool], ...] = (
    # (theme_id, is_night, borderless, amoled)
    ("akshar_day_my", False, False, False),
    ("akshar_day_my_borderless", False, True, False),
    ("akshar_night_my", True, False, False),
    ("akshar_night_my_borderless", True, True, False),
    ("akshar_pure_night_my", True, False, True),
    ("akshar_pure_night_my_borderless", True, True, True),
)


def _with_alpha(hex6: str, alpha: int) -> str:
    if alpha >= 255:
        return hex6
    return f"{hex6}{alpha:02X}"


def _dyn(is_night: bool, name: str) -> str:
    fn = "dynamic-dark-color" if is_night else "dynamic-light-color"
    return f"{fn}({name})"


def _build_static_defines(p: Dict[str, Any], *, borderless: bool, amoled: bool) -> Dict[str, str]:
    is_night = bool(p["is_night"])
    image = p["image"]
    is_pic = bool(image)

    s0 = "#000000" if amoled else p["surface_container_lowest"]
    s1 = "#0A0B0E" if amoled else p["surface_container_low"]
    s2 = "#000000" if amoled else p["surface_container"]
    s3 = "#16171B" if amoled else p["surface_container_high"]
    s4 = "#24262C" if amoled else p["surface_container_highest"]

    letter_base = s3 if is_night else s0
    letter_surface = _with_alpha(letter_base, p["alpha_key"]) if is_pic else letter_base
    func_surface = _with_alpha(p["secondary_container"], p["alpha_func"]) if is_pic else p["secondary_container"]
    space_surface = _with_alpha(s3, p["alpha_func"]) if is_pic else s3
    smartbar_bg = _with_alpha(s1, p["alpha_sb"]) if is_pic else ("#000000" if amoled else s1)
    panel_surface = s3 if is_night else s0

    defines: Dict[str, str] = {
        # Canonical Material 3 Expressive colour roles
        "--primary": p["primary"],
        "--primary-variant": p["primary_variant"],
        "--on-primary": p["on_primary"],
        "--primary-container": p["primary_container"],
        "--on-primary-container": p["on_primary_container"],
        "--secondary": p["secondary"],
        "--on-secondary": p["on_secondary"],
        "--secondary-container": p["secondary_container"],
        "--on-secondary-container": p["on_secondary_container"],
        "--tertiary": p["tertiary"],
        "--on-tertiary": p["on_tertiary"],
        "--tertiary-container": p["tertiary_container"],
        "--on-tertiary-container": p["on_tertiary_container"],
        "--surface-container-lowest": s0,
        "--surface-container-low": s1,
        "--surface-container": s2,
        "--surface-container-high": s3,
        "--surface-container-highest": s4,
        "--on-surface": p["on_surface"],
        "--on-surface-variant": p["on_surface_variant"],
        "--outline": p["outline"],
        "--outline-variant": p["outline_variant"],
        "--error": p["error"],
        # Keyboard role mappings (single-hop values for Snygg v2)
        "--background": s2,
        "--background-variant": s1,
        "--smartbar-background": smartbar_bg,
        "--surface": letter_surface,
        "--surface-variant": p["primary_container"],
        "--panel-surface": panel_surface,
        "--key-function-surface": func_surface,
        "--key-space-surface": space_surface,
        "--auto-commit-surface": p["tertiary_container"],
        "--on-auto-commit-surface": p["on_tertiary_container"],
        "--popup-surface": s4,
        "--focused-popup-surface": p["primary_container"],
        "--drag-marker": p["error"],
        "--spacer-color": p["outline_variant"],
        "--one-hand-background": p["secondary_container"],
        "--one-hand-foreground": p["on_secondary_container"],
        "--incognito-icon-color": f"{p['on_surface']}14",
        "--on-background": p["on_surface"],
        "--on-background-disabled": f"{p['on_surface']}61",
    }

    if (is_pic or amoled) and not borderless:
        # Subtle hairline only where a translucent or pure-black key would lose its edge.
        defines["--key-border"] = (
            f"{p['on_surface']}28" if is_night else f"{p['on_surface']}24"
        )

    defines.update({
        "--shape": SHAPE_LETTER,
        "--shape-variant": SHAPE_VARIANT,
        "--shape-large": SHAPE_LARGE,
        "--shape-full": SHAPE_FULL,
    })
    return defines


def _build_dynamic_defines(*, is_night: bool, borderless: bool, amoled: bool) -> Dict[str, str]:
    d = lambda name: _dyn(is_night, name)
    s0 = "#000000" if amoled else d("surfaceContainerLowest")
    s1 = "#0A0B0E" if amoled else d("surfaceContainerLow")
    s2 = "#000000" if amoled else d("surfaceContainer")
    s3 = d("surfaceContainerHigh")
    s4 = d("surfaceContainerHighest")
    letter_surface = s3 if is_night else s0

    defines: Dict[str, str] = {
        "--primary": d("primary"),
        "--primary-variant": d("primaryContainer"),
        "--on-primary": d("onPrimary"),
        "--primary-container": d("primaryContainer"),
        "--on-primary-container": d("onPrimaryContainer"),
        "--secondary": d("secondary"),
        "--on-secondary": d("onSecondary"),
        "--secondary-container": d("secondaryContainer"),
        "--on-secondary-container": d("onSecondaryContainer"),
        "--tertiary": d("tertiary"),
        "--on-tertiary": d("onTertiary"),
        "--tertiary-container": d("tertiaryContainer"),
        "--on-tertiary-container": d("onTertiaryContainer"),
        "--surface-container-lowest": s0,
        "--surface-container-low": s1,
        "--surface-container": s2,
        "--surface-container-high": s3,
        "--surface-container-highest": s4,
        "--on-surface": d("onSurface"),
        "--on-surface-variant": d("onSurfaceVariant"),
        "--outline": d("outline"),
        "--outline-variant": d("outlineVariant"),
        "--error": d("error"),
        "--background": s2,
        "--background-variant": s1,
        "--smartbar-background": "#000000" if amoled else s1,
        "--surface": letter_surface,
        "--surface-variant": d("primaryContainer"),
        "--panel-surface": letter_surface,
        "--key-function-surface": d("secondaryContainer"),
        "--key-space-surface": s3,
        "--auto-commit-surface": d("tertiaryContainer"),
        "--on-auto-commit-surface": d("onTertiaryContainer"),
        "--popup-surface": s4,
        "--focused-popup-surface": d("primaryContainer"),
        "--drag-marker": d("error"),
        "--spacer-color": d("outlineVariant"),
        "--one-hand-background": d("secondaryContainer"),
        "--one-hand-foreground": d("onSecondaryContainer"),
        "--incognito-icon-color": "#FFFFFF14" if is_night else "#00000014",
        "--on-background": d("onSurface"),
        "--on-background-disabled": d("outline"),
    }

    if amoled and not borderless:
        defines["--key-border"] = d("outlineVariant")

    defines.update({
        "--shape": SHAPE_LETTER,
        "--shape-variant": SHAPE_VARIANT,
        "--shape-large": SHAPE_LARGE,
        "--shape-full": SHAPE_FULL,
    })
    return defines


def build_stylesheet(
    defines: Dict[str, str],
    *,
    image: str | None = None,
    borderless: bool = False,
    amoled: bool = False,
    is_dynamic: bool = False,
) -> Dict[str, Any]:
    has_hairline = (bool(image) or amoled) and not borderless

    window_rule: Dict[str, str] = {
        "background": "var(--background)",
        "foreground": "var(--on-background)",
    }
    if image:
        window_rule["background-image"] = f"uri(`flex:/images/{image}.png`)"
        window_rule["content-scale"] = "crop"

    key_rule: Dict[str, str] = {
        "background": "transparent" if borderless else "var(--surface)",
        "foreground": "var(--on-surface)",
        "font-size": "22sp",
        "shape": "var(--shape)",
        "shadow-elevation": "0dp",
        "text-max-lines": "1",
    }
    if has_hairline:
        key_rule["border-color"] = "var(--key-border)"
        key_rule["border-width"] = "1dp"

    key_pressed_rule: Dict[str, str] = {
        "background": "var(--primary-container)",
        "foreground": "var(--on-primary-container)",
        "shape": SHAPE_PRESSED_LETTER,
    }
    if has_hairline:
        key_pressed_rule["border-color"] = "transparent"
        key_pressed_rule["border-width"] = "0dp"

    func_key_rule: Dict[str, str] = {
        "background": "transparent" if borderless else "var(--key-function-surface)",
        "foreground": "var(--on-surface)" if borderless else "var(--on-secondary-container)",
        "shape": "var(--shape-variant)",
    }
    func_key_pressed_rule: Dict[str, str] = {
        "background": "var(--primary-container)",
        "foreground": "var(--on-primary-container)",
        "shape": "var(--shape-full)",
    }
    if has_hairline:
        func_key_pressed_rule["border-color"] = "transparent"
        func_key_pressed_rule["border-width"] = "0dp"

    enter_rule: Dict[str, str] = {
        "background": "var(--primary)",
        "foreground": "var(--on-primary)",
        "font-weight": "bold",
        "shape": "var(--shape-full)",
    }
    if borderless:
        enter_rule["margin"] = "0dp 6dp"
    if has_hairline:
        enter_rule["border-color"] = "transparent"
        enter_rule["border-width"] = "0dp"

    enter_pressed_rule: Dict[str, str] = {
        "background": "var(--primary-container)" if is_dynamic else "var(--primary-variant)",
        "foreground": "var(--on-primary-container)" if is_dynamic else "var(--on-primary)",
        "font-weight": "bold",
        "shape": "var(--shape-variant)",
    }
    if has_hairline:
        enter_pressed_rule["border-color"] = "transparent"
        enter_pressed_rule["border-width"] = "0dp"

    space_rule: Dict[str, str] = {
        "background": "var(--key-space-surface)",
        "foreground": "var(--on-surface-variant)",
        "font-size": "12sp",
        "shape": "var(--shape-full)",
        "text-overflow": "ellipsis",
    }
    if borderless:
        space_rule["margin"] = "0dp 6dp"

    space_pressed_rule: Dict[str, str] = {
        "background": "var(--primary-container)",
        "foreground": "var(--on-primary-container)",
        "shape": "var(--shape-variant)",
    }
    if has_hairline:
        space_pressed_rule["border-color"] = "transparent"
        space_pressed_rule["border-width"] = "0dp"

    caps_lock_rule: Dict[str, str] = {
        "background": "var(--tertiary-container)",
        "foreground": "var(--on-tertiary-container)",
        "shape": "var(--shape-full)",
    }
    if has_hairline:
        caps_lock_rule["border-color"] = "transparent"
        caps_lock_rule["border-width"] = "0dp"

    caps_lock_pressed_rule: Dict[str, str] = {
        "background": "var(--primary-container)",
        "foreground": "var(--on-primary-container)",
        "shape": "var(--shape-variant)",
    }
    if has_hairline:
        caps_lock_pressed_rule["border-color"] = "transparent"
        caps_lock_pressed_rule["border-width"] = "0dp"

    return {
        "$schema": SCHEMA_URL,
        "@defines": defines,
        "window": window_rule,
        "window[windowmode=`floating`]": {
            "shadow-elevation": "6dp",
            "shape": "var(--shape-large)",
        },
        "window-move-handle[windowmode=`fixed`]": {
            "background": "var(--panel-surface)",
            "foreground": "var(--primary)",
            "font-size": "24sp",
            "margin": "16dp 0dp",
            "padding": "8dp",
            "shape": "var(--shape-full)",
            "shadow-elevation": "0dp",
        },
        "window-resize-handle": {
            "background": "var(--primary)",
        },
        "window-resize-action[windowmode=`fixed`]": {
            "background": "var(--primary)",
            "foreground": "var(--on-primary)",
            "font-size": "24sp",
            "padding": "8dp",
            "shape": "var(--shape-full)",
        },
        "window-resize-action[windowmode=`floating`]": {
            "background": "var(--panel-surface)",
            "foreground": "var(--primary)",
            "shape": "var(--shape-full)",
        },
        "floating-dock-to-fixed-indicator": {
            "background": "var(--primary)",
        },
        "key": key_rule,
        "key:pressed": key_pressed_rule,
        FUNCTION_KEY_SELECTOR: func_key_rule,
        f"{FUNCTION_KEY_SELECTOR}:pressed": func_key_pressed_rule,
        "key[code=10]": enter_rule,
        "key[code=10]:pressed": enter_pressed_rule,
        "key[code=32]": space_rule,
        "key[code=32]:pressed": space_pressed_rule,
        "key[code=-201,-202,-203]": {
            "font-size": "18sp",
        },
        "key[code=-204,-205]": {
            "font-size": "12sp",
        },
        "key[code=-205]": {
            "text-max-lines": "2",
        },
        "key[code=-11][shiftstate=`caps_lock`]": caps_lock_rule,
        "key[code=-11][shiftstate=`caps_lock`]:pressed": caps_lock_pressed_rule,
        "key-hint": {
            "background": "transparent",
            "foreground": "var(--on-surface-variant)",
            "font-family": "monospace",
            "font-size": "12sp",
            "padding": "0dp 2dp 4dp 0dp",
            "text-max-lines": "1",
        },
        "key-popup-box": {
            "background": "var(--popup-surface)",
            "foreground": "var(--on-surface)",
            "font-size": "22sp",
            "shape": "var(--shape-variant)",
            "shadow-elevation": "3dp",
        },
        "key-popup-element:focus": {
            "background": "var(--focused-popup-surface)",
            "foreground": "var(--on-primary-container)",
            "shape": "var(--shape)",
        },
        "key-popup-element[code=-255]": {
            "font-size": "18sp",
            "text-max-lines": "1",
        },
        "key-popup-extended-indicator": {
            "font-size": "16sp",
        },
        "smartbar": {
            "background": "var(--smartbar-background)",
            "font-size": "18sp",
        },
        "smartbar-shared-actions-toggle": {
            "background": "var(--secondary-container)",
            "foreground": "var(--on-secondary-container)",
            "margin": "6dp",
            "shape": "var(--shape-full)",
            "shadow-elevation": "0dp",
        },
        "smartbar-extended-actions-toggle": {
            "background": "transparent",
            "foreground": "var(--on-surface-variant)",
            "margin": "6dp",
            "shape": "var(--shape-full)",
            "shadow-elevation": "0dp",
        },
        "smartbar-action-key": {
            "background": "transparent",
            "foreground": "var(--on-background)",
            "shape": "var(--shape-full)",
        },
        "smartbar-action-key:pressed": {
            "background": "var(--primary-container)",
            "foreground": "var(--on-primary-container)",
        },
        "smartbar-action-key:disabled": {
            "foreground": "var(--on-background-disabled)",
        },
        "smartbar-actions-overflow": {
            "margin": "4dp",
        },
        "smartbar-actions-overflow-customize-button": {
            "background": "var(--primary)",
            "foreground": "var(--on-primary)",
            "font-size": "14sp",
            "font-weight": "semi-bold",
            "margin": "0dp 8dp 0dp 0dp",
            "shape": "var(--shape-full)",
        },
        "smartbar-action-tile": {
            "background": "var(--surface-container-high)",
            "foreground": "var(--on-surface)",
            "font-size": "14sp",
            "margin": "4dp",
            "padding": "4dp",
            "shape": "var(--shape-variant)",
            "text-align": "center",
            "text-max-lines": "2",
            "text-overflow": "ellipsis",
        },
        "smartbar-action-tile:disabled": {
            "foreground": "var(--on-background-disabled)",
        },
        "smartbar-action-tile-icon": {
            "font-size": "24sp",
            "margin": "0dp 0dp 0dp 8dp",
        },
        "smartbar-actions-editor": {
            "background": "var(--surface-container-low)",
            "foreground": "var(--on-surface)",
            "shape": SHAPE_SHEET_TOP,
        },
        "smartbar-actions-editor-header": {
            "background": "var(--surface-container)",
            "foreground": "var(--on-surface)",
            "font-size": "16sp",
            "font-weight": "semi-bold",
            "text-max-lines": "1",
            "text-overflow": "ellipsis",
        },
        "smartbar-actions-editor-header-button": {
            "margin": "4dp",
            "shape": "var(--shape-full)",
        },
        "smartbar-actions-editor-subheader": {
            "foreground": "var(--primary)",
            "font-size": "16sp",
            "font-weight": "bold",
            "padding": "12dp 16dp 12dp 8dp",
            "text-max-lines": "1",
            "text-overflow": "ellipsis",
        },
        "smartbar-actions-editor-tile-grid": {
            "margin": "4dp 0dp",
        },
        "smartbar-actions-editor-tile": {
            "margin": "4dp",
            "padding": "8dp",
            "text-align": "center",
            "text-max-lines": "2",
            "text-overflow": "ellipsis",
        },
        "smartbar-actions-editor-tile[code=-999]": {
            "foreground": "var(--on-background-disabled)",
        },
        "smartbar-actions-editor-tile[code=-991]": {
            "foreground": "var(--drag-marker)",
        },
        "smartbar-candidate-word": {
            "background": "transparent",
            "foreground": "var(--on-background)",
            "font-size": "15sp",
            "margin": "4dp",
            "padding": "10dp 0dp",
            "shape": "var(--shape-full)",
            "text-max-lines": "1",
            "text-overflow": "ellipsis",
        },
        "smartbar-candidate-word:pressed": {
            "background": "var(--primary-container)",
            "foreground": "var(--on-primary-container)",
        },
        "smartbar-candidate-word[auto-commit=1]": {
            "background": "var(--auto-commit-surface)",
            "foreground": "var(--on-auto-commit-surface)",
            "font-weight": "bold",
            "shape": "var(--shape-full)",
        },
        "smartbar-candidate-word[auto-commit=1]:pressed": {
            "background": "var(--primary)",
            "foreground": "var(--on-primary)",
            "font-weight": "bold",
            "shape": "var(--shape-full)",
        },
        "smartbar-candidate-word-secondary-text": {
            "font-size": "8sp",
            "margin": "0dp 2dp 0dp 0dp",
        },
        "smartbar-candidate-clip": {
            "background": "transparent",
            "foreground": "var(--on-background)",
            "font-size": "14sp",
            "margin": "4dp",
            "padding": "10dp 0dp",
            "shape": "var(--shape-full)",
            "text-max-lines": "1",
            "text-overflow": "ellipsis",
        },
        "smartbar-candidate-clip:pressed": {
            "background": "var(--primary-container)",
            "foreground": "var(--on-primary-container)",
        },
        "smartbar-candidate-clip-icon": {
            "margin": "0dp 0dp 4dp 0dp",
        },
        "smartbar-candidate-spacer": {
            "foreground": "var(--spacer-color)",
        },
        "clipboard-header": {
            "foreground": "var(--on-background)",
            "font-size": "16sp",
        },
        "clipboard-header-button": {
            "margin": "4dp",
            "shape": "var(--shape-full)",
        },
        "clipboard-header-button:disabled": {
            "foreground": "var(--on-background-disabled)",
        },
        "clipboard-header-text": {
            "text-max-lines": "1",
            "text-overflow": "ellipsis",
        },
        "clipboard-subheader": {
            "font-size": "14sp",
            "margin": "6dp 10dp 6dp 6dp",
        },
        "clipboard-content": {
            "padding": "10dp 0dp",
        },
        "clipboard-filter-row": {
            "background": "var(--surface-container-low)",
            "foreground": "var(--on-surface)",
            "padding": "0dp 0dp 4dp 0dp",
            "shape": "var(--shape-variant)",
        },
        "clipboard-filter-chip": {
            "background": "var(--surface-container-high)",
            "foreground": "var(--on-surface)",
            "margin": "4dp 4dp 0dp 4dp",
            "padding": "8dp 4dp",
            "shape": "var(--shape-full)",
        },
        "clipboard-filter-chip[state=`active`]": {
            "background": "var(--tertiary-container)",
            "foreground": "var(--on-tertiary-container)",
            "font-weight": "semi-bold",
        },
        "clipboard-filter-chip-text": {
            "margin": "4dp 0dp 0dp 0dp",
        },
        "clipboard-grid": {
            "shape": "var(--shape-variant)",
        },
        "clipboard-item": {
            "background": "var(--panel-surface)",
            "foreground": "var(--on-surface)",
            "font-size": "14sp",
            "margin": "4dp",
            "shape": "var(--shape-variant)",
            "shadow-elevation": "0dp",
            "text-max-lines": "10",
            "text-overflow": "ellipsis",
        },
        "clipboard-item[type=`text`]": {
            "padding": "12dp 8dp",
        },
        "clipboard-item-description": {
            "font-size": "12sp",
            "font-style": "italic",
        },
        "clipboard-item-popup": {
            "background": "var(--popup-surface)",
            "foreground": "var(--on-surface)",
            "font-size": "14sp",
            "margin": "4dp",
            "shape": "var(--shape-variant)",
            "shadow-elevation": "3dp",
        },
        "clipboard-item-popup[type=`text`]": {
            "padding": "12dp 8dp",
        },
        "clipboard-item-timestamp": {
            "font-size": "11sp",
            "padding": "16dp 8dp",
        },
        "clipboard-item-actions": {
            "background": "var(--popup-surface)",
            "foreground": "var(--on-surface)",
            "margin": "4dp",
            "shape": "var(--shape-variant)",
            "shadow-elevation": "3dp",
        },
        "clipboard-item-action": {
            "font-size": "16sp",
            "padding": "12dp",
        },
        "clipboard-item-action-text": {
            "margin": "4dp 0dp 0dp 0dp",
        },
        "clipboard-clear-all-dialog": {
            "background": "var(--popup-surface)",
            "foreground": "var(--on-surface)",
            "shape": "var(--shape-large)",
            "shadow-elevation": "3dp",
        },
        "clipboard-clear-all-dialog-message": {
            "padding": "16dp",
        },
        "clipboard-clear-all-dialog-buttons": {
            "padding": "4dp",
        },
        "clipboard-clear-all-dialog-button": {
            "background": "transparent",
            "foreground": "var(--on-surface)",
            "shape": "var(--shape-full)",
        },
        "clipboard-history-disabled-title": {
            "font-weight": "bold",
        },
        "clipboard-history-disabled-message": {
            "padding": "0dp 4dp 0dp 8dp",
        },
        "clipboard-history-disabled-button": {
            "background": "var(--primary)",
            "foreground": "var(--on-primary)",
            "font-weight": "semi-bold",
            "shape": "var(--shape-full)",
        },
        "clipboard-history-locked-title": {
            "font-weight": "bold",
            "text-align": "center",
        },
        "clipboard-history-locked-message": {
            "padding": "0dp 4dp 0dp 0dp",
            "text-align": "center",
        },
        "extracted-landscape-input-layout": {
            "background": "var(--surface-container)",
        },
        "extracted-landscape-input-field": {
            "background": "transparent",
            "foreground": "var(--on-surface)",
            "font-size": "16sp",
            "shape": "var(--shape)",
            "border-color": "var(--outline)",
            "border-width": "1dp",
        },
        "extracted-landscape-input-action": {
            "background": "var(--primary)",
            "foreground": "var(--on-primary)",
            "font-weight": "semi-bold",
            "shape": "var(--shape-full)",
        },
        "glide-trail": {
            "foreground": "var(--primary)",
        },
        "incognito-mode-indicator": {
            "foreground": "var(--incognito-icon-color)",
        },
        "inline-autofill-chip": {
            "background": "var(--secondary-container)",
            "foreground": "var(--on-secondary-container)",
            "shape": "var(--shape-full)",
        },
        "media-emoji-subheader": {
            "font-weight": "bold",
            "margin": "4dp",
        },
        "media-emoji-key": {
            "background": "transparent",
            "foreground": "var(--on-background)",
            "font-size": "22sp",
            "shape": "var(--shape)",
        },
        "media-emoji-key:pressed": {
            "background": "var(--primary-container)",
            "foreground": "var(--on-primary-container)",
            "shape": "var(--shape-full)",
        },
        "media-emoji-key-popup-box": {
            "background": "var(--popup-surface)",
            "foreground": "var(--on-surface)",
            "font-size": "22sp",
            "shape": "var(--shape-variant)",
            "shadow-elevation": "3dp",
        },
        "media-emoji-key-popup-element:focus": {
            "background": "var(--focused-popup-surface)",
            "foreground": "var(--on-primary-container)",
            "shape": "var(--shape)",
        },
        "media-emoji-tab": {
            "foreground": "var(--on-surface-variant)",
            "shape": "var(--shape-full)",
        },
        "media-emoji-tab:focus": {
            "background": "var(--primary-container)",
            "foreground": "var(--on-primary-container)",
            "font-weight": "semi-bold",
            "shape": "var(--shape-full)",
        },
        "media-bottom-row-button": {
            "padding": "16dp 0dp",
            "shape": "var(--shape-full)",
        },
        "media-emoji-key-popup-extended-indicator": {
            "foreground": "inherit",
        },
        "one-handed-panel": {
            "background": "var(--one-hand-background)",
            "foreground": "var(--one-hand-foreground)",
        },
        "one-handed-panel-button": {
            "padding": "8dp",
            "font-size": "24sp",
            "background": "var(--panel-surface)",
            "foreground": "var(--on-surface)",
            "shape": "var(--shape-full)",
            "shadow-elevation": "0dp",
        },
        "subtype-panel": {
            "background": "var(--surface-container-low)",
            "foreground": "var(--on-surface)",
            "shape": SHAPE_SHEET_TOP,
        },
        "subtype-panel-header": {
            "background": "var(--surface-container)",
            "foreground": "var(--on-surface)",
            "font-size": "18sp",
            "font-weight": "semi-bold",
            "padding": "12dp",
            "text-align": "center",
            "text-max-lines": "1",
            "text-overflow": "ellipsis",
        },
        "subtype-panel-list-item": {
            "font-size": "16sp",
            "padding": "16dp",
        },
        "subtype-panel-list-item-icon-leading": {
            "font-size": "24sp",
            "padding": "0dp 0dp 16dp 0dp",
        },
        "subtype-panel-list-item-text": {
            "text-max-lines": "1",
            "text-overflow": "ellipsis",
        },
    }


def render_all() -> Dict[Path, str]:
    """Return mapping of destination stylesheet Path -> canonical JSON text for all 38 themes."""
    outputs: Dict[Path, str] = {}

    for theme_id, palette in STATIC_BASE_PALETTES.items():
        defines = _build_static_defines(palette, borderless=False, amoled=bool(palette["amoled"]))
        sheet = build_stylesheet(
            defines,
            image=palette["image"],
            borderless=False,
            amoled=bool(palette["amoled"]),
            is_dynamic=False,
        )
        outputs[STATIC_STYLES_DIR / f"{theme_id}.json"] = (
            json.dumps(sheet, indent=2, ensure_ascii=False) + "\n"
        )

    for theme_id, base_id, borderless, amoled in LEGACY_STATIC_VARIANTS:
        palette = STATIC_BASE_PALETTES[base_id]
        defines = _build_static_defines(palette, borderless=borderless, amoled=amoled)
        sheet = build_stylesheet(
            defines,
            image=None,
            borderless=borderless,
            amoled=amoled,
            is_dynamic=False,
        )
        outputs[STATIC_STYLES_DIR / f"{theme_id}.json"] = (
            json.dumps(sheet, indent=2, ensure_ascii=False) + "\n"
        )

    for theme_id, is_night, borderless, amoled in DYNAMIC_THEMES:
        defines = _build_dynamic_defines(is_night=is_night, borderless=borderless, amoled=amoled)
        sheet = build_stylesheet(
            defines,
            image=None,
            borderless=borderless,
            amoled=amoled,
            is_dynamic=True,
        )
        outputs[DYNAMIC_STYLES_DIR / f"{theme_id}.json"] = (
            json.dumps(sheet, indent=2, ensure_ascii=False) + "\n"
        )

    return outputs


def main(argv: List[str] | None = None) -> int:
    args = argv if argv is not None else sys.argv[1:]
    check_only = "--check" in args
    rendered = render_all()

    stale: List[Path] = []
    changed = 0
    for path, content in sorted(rendered.items()):
        existing = path.read_text(encoding="utf-8") if path.is_file() else None
        if existing != content:
            stale.append(path)
            if not check_only:
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(content, encoding="utf-8")
                changed += 1

    if check_only:
        if stale:
            print(f"generate_stylesheets: {len(stale)} stylesheet(s) out of sync:", file=sys.stderr)
            for p in stale:
                print(f"  {p.relative_to(REPO_ROOT)}", file=sys.stderr)
            return 1
        print(f"generate_stylesheets: {len(rendered)} stylesheets, 0 stale")
        return 0

    print(f"generate_stylesheets: {len(rendered)} stylesheets, {changed} updated")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
