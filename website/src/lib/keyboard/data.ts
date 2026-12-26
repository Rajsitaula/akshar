/*
 * Copyright (C) 2026 The Akshar Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

/**
 * Typed entry points to the generated keyboard assets. The emoji catalog is deliberately NOT
 * imported here: it lives in `static/keyboard/emoji-catalog.json` and must be `fetch()`ed on
 * demand so that it never lands in the initial homepage bundle.
 */

import artText from './generated/art-text-stickers.json';
import layouts from './generated/layouts.json';
import stickers from './generated/stickers.json';
import themes from './generated/themes.json';
import type { ArtTextData, KeyboardLayoutData, KeyboardThemeData, StickerData } from './types';

export const keyboardLayouts = layouts as unknown as KeyboardLayoutData;
export const keyboardThemes = themes as unknown as KeyboardThemeData;
export const stickerCatalog = stickers as unknown as StickerData;
export const artTextCatalog = artText as unknown as ArtTextData;

/** Site path of the lazily loaded emoji catalog (see `EmojiCatalog` in `types.ts`). */
export const EMOJI_CATALOG_URL = '/keyboard/emoji-catalog.json';
