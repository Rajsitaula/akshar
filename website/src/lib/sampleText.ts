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

type TextField = HTMLInputElement | HTMLTextAreaElement;

/** Whether a key press is about to change the text of the field. */
export function isEditingKey(
	event: Pick<KeyboardEvent, 'key' | 'ctrlKey' | 'metaKey' | 'isComposing'> & {
		getModifierState?: (key: string) => boolean;
	}
): boolean {
	if (event.isComposing) return false;
	// AltGr reports itself as Ctrl on Windows, but it types a character.
	if ((event.ctrlKey || event.metaKey) && !event.getModifierState?.('AltGraph')) return false;
	// "Unidentified" and "Process" are what phone keyboards and input methods send.
	return (
		event.key.length === 1 ||
		['Backspace', 'Delete', 'Enter', 'Dead', 'Process', 'Unidentified'].includes(event.key)
	);
}

/**
 * Svelte action for a field that starts with sample text. While `isSample()` holds, the whole sample
 * is kept selected, so whatever the visitor types or pastes first takes its place. It is selected on
 * focus already, because phone keyboards read the selection before the first letter.
 */
export function replaceSample(node: TextField, isSample: () => boolean) {
	const select = () => {
		if (isSample() && node.value) node.setSelectionRange(0, node.value.length);
	};
	const onKeydown = (event: Event) => {
		if (isEditingKey(event as KeyboardEvent)) select();
	};
	node.addEventListener('focus', select);
	node.addEventListener('click', select);
	node.addEventListener('paste', select);
	node.addEventListener('keydown', onKeydown);
	return {
		destroy() {
			node.removeEventListener('focus', select);
			node.removeEventListener('click', select);
			node.removeEventListener('paste', select);
			node.removeEventListener('keydown', onKeydown);
		}
	};
}
