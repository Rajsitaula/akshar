#!/usr/bin/env node
/*
 * Copyright (C) 2026 The Akshar Contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Takes the pictures of the README from the web keyboard (same rules, dictionary, layouts and themes as
 * the app) and lays them out. Everything runs locally.
 *
 *   (cd website && npx vite dev --port 5199)
 *   EMOJI_FONT=<NotoColorEmoji.ttf, only if the computer has no colour emoji> \
 *   PLAYWRIGHT_CORE=<path to playwright-core> node scripts/brand/readme/capture.mjs <work folder> [hero|typing|layouts|features|themes ...]
 *   python3 scripts/brand/readme/encode.py <work folder> docs/assets/readme
 */
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { chromium } = require(process.env.PLAYWRIGHT_CORE ?? 'playwright-core');
const BASE = process.env.SITE ?? 'http://127.0.0.1:5199';
const [OUT, ...ONLY] = process.argv.slice(2);
const wanted = (name) => ONLY.length === 0 || ONLY.includes(name);
fs.mkdirSync(OUT, { recursive: true });

function browserPath() {
	if (process.env.CHROME) return process.env.CHROME;
	const root = path.join(os.homedir(), '.cache/ms-playwright');
	for (const dir of fs.readdirSync(root).filter((d) => d.startsWith('chromium_headless_shell')))
		for (const sub of fs.readdirSync(path.join(root, dir)))
			for (const file of ['headless_shell', 'chrome-headless-shell']) {
				const full = path.join(root, dir, sub, file);
				if (fs.existsSync(full)) return full;
			}
	return undefined;
}

const browser = await chromium.launch({ executablePath: browserPath() });

/** A web keyboard as wide as a phone, without the page around it. */
async function keyboard({ theme, night = false, layout, height = 262, width = 400 } = {}) {
	const context = await browser.newContext({
		viewport: { width, height: 900 }, deviceScaleFactor: 3, colorScheme: night ? 'dark' : 'light', reducedMotion: 'reduce'
	});
	const page = await context.newPage();
	if (process.env.EMOJI_FONT) await page.route('**/__emoji.ttf', (r) => r.fulfill({ path: process.env.EMOJI_FONT }));
	await page.goto(`${BASE}/keyboard`, { waitUntil: 'networkidle' });
	await page.addStyleTag({
		content: `.akshar-keyboard-shell{--kb-body-h:${height}px!important} *{caret-color:transparent!important;transition:none!important;animation:none!important}
			${process.env.EMOJI_FONT ? "@font-face{font-family:E;src:url(/__emoji.ttf);unicode-range:U+200D,U+231A-2BFF,U+FE0F,U+1F000-1FAFF} .media-panel *{font-family:E,Poppins,'Noto Sans Devanagari',sans-serif!important}" : ''}
			.keyboard-surface{height:auto} nav,header.site-header,footer{display:none!important}`
	});
	const box = page.locator('textarea[aria-label="Live Nepali typing composer"]');
	const k = { page, box, context };
	k.shot = async () => `data:image/png;base64,${(await page.locator('.keyboard-surface').screenshot()).toString('base64')}`;
	k.text = () => box.inputValue();
	// A page that has not started yet ignores clicks, so click until the panel is there.
	k.panel = async (name, ready) => {
		for (let i = 0; i < 40 && !(await page.locator(ready).count()); i++) {
			await page.locator('.head-row button', { hasText: name }).evaluate((b) => b.click());
			await page.waitForTimeout(500);
		}
		await page.locator(ready).first().waitFor();
	};
	k.layout = async (name) => {
		await page.locator('.layout-bar button', { hasText: name }).first().evaluate((b) => b.click());
		await page.waitForTimeout(250);
	};
	k.type = async (word) => { await page.keyboard.type(word, { delay: 45 }); await page.waitForTimeout(450); };
	await k.panel('Themes', '.theme-card');
	if (theme) {
		await page.locator('.theme-card', { hasText: theme }).first().evaluate((b) => b.click());
	}
	await page.locator('.themes-panel .back-circle').evaluate((b) => b.click());
	if (layout) await k.layout(layout);
	await box.evaluate((b) => b.focus());
	// Two words make the browser load the full dictionary before the first picture.
	await k.type('namaste ');
	await page.waitForTimeout(2500);
	await box.fill('');
	await page.waitForTimeout(300);
	return k;
}

const CSS = `
@font-face{font-family:P;src:url(/fonts/Poppins-Regular.ttf)}
@font-face{font-family:P;font-weight:500;src:url(/fonts/Poppins-Medium.ttf)}
@font-face{font-family:P;font-weight:600;src:url(/fonts/Poppins-SemiBold.ttf)}
@font-face{font-family:P;font-weight:700;src:url(/fonts/Poppins-Bold.ttf)}
@font-face{font-family:N;font-weight:100 900;src:url(/fonts/NotoSansDevanagari-VF.ttf)}
*{box-sizing:border-box;margin:0}
html,body{background:transparent;font-family:P,N,sans-serif;color:#16213f;-webkit-font-smoothing:antialiased}
#c{position:relative;overflow:hidden}
.phone{position:absolute;width:400px;background:#0c0f1a;border-radius:58px;padding:11px;box-shadow:0 0 0 1.5px #3a4157,0 40px 80px -20px rgba(5,10,30,.55)}
.screen{border-radius:47px;overflow:hidden;background:var(--bg,#fffdf9);color:var(--fg,#16213f);display:flex;flex-direction:column;height:100%}
.status{display:flex;justify-content:space-between;align-items:center;padding:13px 27px 4px;font-size:14px;font-weight:600}
.status i{width:22px;height:11px;border:1.6px solid currentColor;border-radius:4px;position:relative}
.status i:after{content:"";position:absolute;inset:1.5px 5px 1.5px 1.5px;background:currentColor;border-radius:1.5px}
.top{display:flex;align-items:center;gap:11px;padding:9px 20px 11px;border-bottom:1px solid color-mix(in srgb,currentColor 9%,transparent)}
.ava{width:37px;height:37px;border-radius:50%;background:linear-gradient(140deg,#dc143c,#7b1fa2);color:#fff;display:grid;place-items:center;font-weight:600;font-size:17px}
.top b{font-size:16px;font-weight:600;line-height:1.3;display:block}
.talk{flex:1;padding:14px 16px;display:flex;flex-direction:column;gap:9px;justify-content:flex-end;overflow:hidden}
.b{max-width:79%;padding:9px 15px;border-radius:21px;font-size:16.5px;line-height:1.6;align-self:flex-start;background:var(--in,#efeae2)}
.b.me{align-self:flex-end;background:#c8102e;color:#fff}
.field{margin:3px 13px 11px;min-height:46px;padding:8px 18px;border-radius:24px;background:var(--in,#efeae2);font-size:17.5px;line-height:1.72}
.caret{display:inline-block;width:2px;height:1.15em;background:#c8102e;vertical-align:-.2em;margin-left:1px}
.kb{width:100%;display:block}
`;

const stage = await (await browser.newContext({ viewport: { width: 1400, height: 1000 }, deviceScaleFactor: 2 })).newPage();
await stage.route('**/__readme', (r) => r.fulfill({ contentType: 'text/html', body: '<!doctype html><meta charset=utf-8><body></body>' }));
await stage.goto(`${BASE}/__readme`);

async function draw(file, width, height, html, css = '') {
	await stage.evaluate(async ([w, h, body, style]) => {
		document.body.innerHTML = `<style>${style}</style><div id=c style="width:${w}px;height:${h}px">${body}</div>`;
		await document.fonts.ready;
		await Promise.all([...document.images].map((i) => i.decode()));
	}, [width, height, html, CSS + css]);
	await stage.evaluate(() => document.fonts.ready);
	await stage.locator('#c').screenshot({ path: path.join(OUT, file), omitBackground: true });
}

const esc = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;');
const phone = ({ style = '', dark = false, name = 'आमा', talk = [], text = '', kb }) => `
<div class=phone style="${style};${dark ? '--bg:#0d1322;--fg:#eef1fb;--in:#1d2640' : ''}"><div class=screen>
<div class=status><span>9:41</span><i></i></div>
<div class=top><span class=ava>${[...name][0]}</span><b>${name}</b></div>
<div class=talk>${talk.map(([me, t]) => `<div class="b ${me ? 'me' : ''}">${t}</div>`).join('')}</div>
<div class=field>${esc(text)}<span class=caret></span></div><img class=kb src="${kb}"></div></div>`;

if (wanted('hero')) {
	const [a, b, c] = await Promise.all([
		keyboard({ theme: 'Everest', night: true }), keyboard({}), keyboard({ theme: 'Dhaka', layout: 'बकमान' })
	]);
	await a.type('bholi kathmandu jane'); await b.type('malai nepali bhasha man parchha');
	const [ka, kb, kc] = await Promise.all([a.shot(), b.shot(), c.shot()]);
	const [ta, tb] = await Promise.all([a.text(), b.text()]);
	console.log('hero texts', ta, '|', tb);
	await draw('hero.png', 1440, 720, `
<div class=glow></div><div class=copy><h1>अक्षर</h1><h2>Akshar Nepali Keyboard</h2>
<p>Type the way you speak.<br>Everything stays on your phone.</p></div>
${phone({ style: 'left:530px;top:54px;transform:rotate(-6deg) scale(.88)', dark: true, name: 'साथी', talk: [[0, 'भोलि के गर्ने?']], text: ta, kb: ka })}
${phone({ style: 'left:1008px;top:54px;transform:rotate(6deg) scale(.88)', name: 'दिदी', talk: [[0, 'दशैंको शुभकामना!'], [1, 'धन्यवाद दिदी']], text: 'नमस्ते', kb: kc })}
${phone({ style: 'left:769px;top:38px', name: 'आमा', talk: [[0, 'आज के लेख्दै छौ?'], [1, 'कविता लेख्दै छु']], text: tb, kb })}`, `
#c{border-radius:28px;background:linear-gradient(125deg,#0d1838 0%,#1a2450 46%,#6d1440 100%)}
.phone{height:646px}
.glow{position:absolute;right:70px;top:-40px;width:900px;height:800px;background:radial-gradient(closest-side,rgba(255,120,120,.34),transparent)}
.copy{position:absolute;left:72px;top:180px;color:#fff}
.copy h1{font:700 138px/1.35 N;letter-spacing:-2px;margin-left:-4px}
.copy h2{font-size:33px;font-weight:600;letter-spacing:-.4px;margin-top:2px}
.copy p{font-size:22px;line-height:1.6;color:#cfd6f0;margin-top:14px}`);
}

/** One picture per step; encode.py joins them into the moving picture. */
function film(name) {
	const list = [];
	return {
		async add(ms, text, kb, label = '', note = '') {
			const file = `${name}-${String(list.length).padStart(3, '0')}.png`;
			await draw(file, 640, 540, `<div class=demo><div class=lab><b>${label}</b><span>${note}</span></div>
<div class=line>${esc(text)}<span class=caret></span></div><img class=kb src="${kb}"></div>`, `
#c{border-radius:26px;background:#f5ece0}
.demo{height:100%;display:flex;flex-direction:column}
.lab{display:flex;justify-content:space-between;align-items:center;padding:20px 30px 0;font-size:19px;height:50px}
.lab b{font-weight:600}.lab span{color:#8a2c3d;font-weight:500}
.line{flex:1;padding:12px 30px;font-size:33px;line-height:1.6;font-weight:500}`);
			list.push([file, ms]);
		},
		save: () => fs.writeFileSync(path.join(OUT, `${name}.json`), JSON.stringify(list))
	};
}

if (wanted('typing')) {
	const k = await keyboard({ width: 520, height: 300 });
	const f = film('typing');
	let roman = '';
	await f.add(900, '', await k.shot(), 'Romanized', 'type in English letters');
	for (const ch of 'mero desh nepal ramro chha ') {
		const key = ch === ' ' ? k.page.locator('.keycap.space') : k.page.locator('.keycap:not(.space)').filter({ hasText: new RegExp(`^\\W*${ch}$|^Rs\\s*${ch}$`) }).first();
		// Shown as pressed by hand: a real press this long would open the extra letters.
		await key.evaluate((b) => b.classList.add('pressed'));
		const down = await k.shot(); const before = await k.text();
		await key.evaluate((b) => b.classList.remove('pressed'));
		await key.click(); await k.page.waitForTimeout(260);
		await f.add(70, before, down, 'Romanized', roman.trim());
		roman += ch;
		await f.add(ch === ' ' ? 420 : 110, await k.text(), await k.shot(), 'Romanized', roman.trim());
	}
	await f.add(2200, await k.text(), await k.shot(), 'Romanized', roman.trim());
	console.log('typing text', await k.text());
	f.save();
}

if (wanted('layouts')) {
	const k = await keyboard({ width: 520, height: 300 });
	const f = film('layouts');
	for (const [name, label, text] of [
		['Romanized', 'Romanized', 'नमस्ते'], ['बकमान', 'Bakaman', 'नमस्ते नेपाल'], ['वर्णमाला', 'Nepali Alphabet', 'नमस्ते नेपाल'], [/^\s*English/, 'English', 'नमस्ते नेपाल Hello']
	]) {
		await k.layout(name);
		await f.add(1700, text, await k.shot(), label, 'one tap to switch');
	}
	f.save();
}

if (wanted('features')) {
	const k = await keyboard({ height: 300 });
	const shots = {};
	await k.panel('Patro', '.days-grid'); await k.page.waitForTimeout(500); shots.calendar = await k.shot();
	await k.panel('Stickers', '.media-panel'); await k.page.waitForTimeout(1500); shots.stickers = await k.shot();
	await k.page.locator('.media-panel [role=tab]').first().click(); await k.page.waitForTimeout(900); shots.emoji = await k.shot();
	for (const [name, kb] of Object.entries(shots))
		await draw(`${name}.png`, 440, 334, `<img class=kb src="${kb}">`, '#c{border-radius:24px;background:#f5e6d4}');
}

if (wanted('themes')) {
	const list = [['Everest', 0], ['Dashain', 0], ['Dhaka', 0], ['Rhododendron', 0], ['Tihar', 1], ['Chandra Surya', 1], ['Shivaratri', 1], ['Jhanda', 1]];
	const cells = [];
	for (const [theme, night] of list) {
		const k = await keyboard({ theme, night: Boolean(night), layout: 'बकमान' });
		cells.push(`<figure><img src="${await k.shot()}"><figcaption>${theme}</figcaption></figure>`);
		await k.context.close();
	}
	await draw('themes.png', 1280, 556, cells.join(''), `
#c{border-radius:28px;background:#f5ece0;display:grid;grid-template-columns:repeat(4,1fr);gap:22px 20px;padding:34px;align-content:center}
figure img{width:100%;display:block;border-radius:16px;box-shadow:0 10px 26px -10px rgba(40,20,10,.4)}
figcaption{text-align:center;font-weight:500;font-size:17px;padding-top:11px}`);
}
await browser.close();
