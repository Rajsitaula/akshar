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

const LATIN_TAIL = /[A-Za-z]+$/;

/** The English letters at the end of the text, which can still become a Nepali word. */
export function trailingLatinWord(text: string): string {
	return text.match(LATIN_TAIL)?.[0] ?? '';
}

/** Puts the chosen Nepali word in place of the English letters at the end. */
export function replaceLatinWord(text: string, word: string): string {
	return text.slice(0, text.length - trailingLatinWord(text).length) + word;
}

export function hasLatin(text: string): boolean {
	return /[A-Za-z]/.test(text);
}
