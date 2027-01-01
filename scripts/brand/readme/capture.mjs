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
 *
 * "share" draws the cards shown when a link to the website is shared (website/src/lib/share.ts);
 * encode.py puts them into website/static/share.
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

if (wanted('share')) {
	const logo = `data:image/svg+xml;base64,${fs.readFileSync(new URL('../../../.github/akshar-logo.svg', import.meta.url)).toString('base64')}`;
	const [main, night, dhaka, wide, panels] = await Promise.all([
		keyboard({}), keyboard({ theme: 'Everest', night: true }), keyboard({ theme: 'Dhaka', layout: 'बकमान' }),
		keyboard({ width: 640, height: 250 }), keyboard({ height: 300 })
	]);
	await main.type('malai nepali man parchha'); await night.type('bholi kathmandu jane'); await wide.type('mero desh nepal');
	const [kMain, kNight, kDhaka, kWide] = await Promise.all([main, night, dhaka, wide].map((k) => k.shot()));
	const [tMain, tNight, tWide] = await Promise.all([main, night, wide].map((k) => k.text()));
	console.log('share texts', tMain, '|', tNight, '|', tWide);
	await panels.panel('Patro', '.days-grid'); await panels.page.waitForTimeout(500); const pCalendar = await panels.shot();
	await panels.panel('Stickers', '.media-panel'); await panels.page.waitForTimeout(1500); const pStickers = await panels.shot();

	/** One look for all cards: name large on the left, one thing to see on the right, own colour for each page. */
	const card = (name, { bg, ink = '#fff', soft = 'rgba(255,255,255,.82)', title, line, size = 92, art, css = '' }) =>
		draw(`share-${name}.png`, 1200, 630, `${art}<div class=copy><h1>${title}</h1><p>${line}</p></div>
<div class=sign><img src="${logo}"><b>Akshar</b><span>projectakshar.org</span></div>`, `
#c{background:${bg};color:${ink}}
.copy{position:absolute;left:64px;top:0;height:530px;width:560px;display:flex;flex-direction:column;justify-content:center}
.copy h1{font-size:${size}px;line-height:1.08;font-weight:700;letter-spacing:-.035em;margin-left:-4px}
.copy p{font-size:36px;line-height:1.38;color:${soft};margin-top:24px;font-weight:500;letter-spacing:-.01em}
.sign{position:absolute;left:64px;bottom:46px;display:flex;align-items:center;gap:14px;font-size:27px}
.sign img{width:50px;height:50px;border-radius:13px}.sign b{font-weight:600}.sign span{color:${soft};font-weight:500}
.phone{height:646px}.art{position:absolute}
${css}`);

	await card('home', {
		bg: 'linear-gradient(125deg,#0d1838 0%,#1a2450 46%,#7a1443 100%)', title: 'अक्षर', size: 168, line: 'The Nepali keyboard.<br>Free, offline, no ads.',
		art: phone({ style: 'left:566px;top:78px;transform:rotate(-7deg) scale(.86)', dark: true, name: 'साथी', talk: [[0, 'भोलि के गर्ने?']], text: tNight, kb: kNight })
			+ phone({ style: 'left:770px;top:44px', name: 'आमा', talk: [[0, 'आज के लेख्दै छौ?'], [1, 'कविता लेख्दै छु']], text: tMain, kb: kMain }),
		css: '.copy h1{font-family:N;line-height:1.3;letter-spacing:-2px}.copy p{margin-top:6px}'
	});
	await card('keyboard', {
		bg: '#f7e3c8', ink: '#16213f', soft: '#5d5266', title: 'Web<br>Keyboard', size: 82, line: 'Type Nepali here,<br>nothing to install.',
		art: `<div class="art win"><div class=bar><i></i><i></i><i></i></div><div class=line>${esc(tWide)}<span class=caret></span></div><img class=kb src="${kWide}"></div>`,
		css: `.win{left:524px;top:88px;width:636px;background:#fffdf9;border-radius:26px;overflow:hidden;box-shadow:0 30px 70px -18px rgba(70,35,10,.5)}
.bar{display:flex;gap:9px;padding:18px 22px;background:#efe6d8}.bar i{width:14px;height:14px;border-radius:50%;background:#cbbba5}
.line{padding:26px 34px 30px;font-size:42px;line-height:1.5;font-weight:600}.copy{width:450px}`
	});
	await card('transliteration', {
		bg: 'linear-gradient(135deg,#d3152f,#9c0c2a)', title: 'Roman to<br>Nepali', line: 'Write it in English letters,<br>read it in Nepali.', size: 84,
		art: '<div class="art pair"><div class=a>namaste</div><svg viewBox="0 0 24 24" width=60 height=60 fill=none stroke=#fff stroke-width=2.6 stroke-linecap=round stroke-linejoin=round><path d="M12 4v16M5 13l7 7 7-7"/></svg><div class=d>नमस्ते</div></div>',
		css: `.pair{right:56px;top:72px;width:520px;height:480px;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:16px}
.a{font-size:82px;font-weight:600;line-height:1.2;color:rgba(255,255,255,.8)}
.d{width:100%;text-align:center;background:#fffdf9;color:#b00d2b;border-radius:44px;font:700 132px/1.5 N;padding:12px 0 22px;box-shadow:0 30px 60px -20px rgba(50,0,10,.6)}`
	});
	await card('playground', {
		bg: '#f5b52e', ink: '#2a1a05', soft: '#5f420c', title: 'Language<br>Playground', size: 80, line: 'Quick Nepali word rounds.<br>Play as a guest.',
		art: `<div class="art quiz"><small>Which one is right?</small><b>dhanyabad</b><div class="o yes">धन्यवाद<svg viewBox="0 0 24 24" width=44 height=44 fill=none stroke=#fff stroke-width=3.4 stroke-linecap=round stroke-linejoin=round><path d="M5 13l5 5 9-11"/></svg></div><div class=o>धन्याबाद</div></div>`,
		css: `.quiz{right:64px;top:62px;width:490px;height:506px;background:#fffdf9;border-radius:46px;padding:40px 38px;box-shadow:0 30px 60px -20px rgba(90,55,0,.6);transform:rotate(2.5deg);display:flex;flex-direction:column}
.quiz small{font-size:27px;color:#7a6a4d;font-weight:500}.quiz b{font-size:62px;font-weight:700;letter-spacing:-.03em;margin:4px 0 24px}
.o{display:flex;justify-content:space-between;align-items:center;border-radius:30px;background:#f3ead9;font:600 54px/1.5 N;padding:12px 32px 16px;margin-top:16px}.yes{background:#14804a;color:#fff}`
	});
	const bars = [22, 46, 84, 52, 120, 176, 98, 148, 210, 132, 188, 92, 150, 70, 112, 54, 78, 36, 20];
	await card('voice', {
		bg: 'linear-gradient(135deg,#06403f,#0a6b60)', title: 'Voice Lab', size: 100, line: 'Read a sentence aloud.<br>Help phones learn Nepali.',
		art: `<div class="art talkbox"><div class=say>मेरो देश नेपाल</div><div class=wave>${bars.map((h) => `<i style="height:${h}px"></i>`).join('')}</div>
<div class=mic><svg viewBox="0 0 24 24" width=74 height=74 fill=none stroke=#fff stroke-width=2 stroke-linecap=round><rect x=9 y=2.5 width=6 height=12 rx=3 fill=#fff /><path d="M5 11.5a7 7 0 0 0 14 0M12 18.5V22"/></svg></div></div>`,
		css: `.talkbox{right:50px;top:48px;width:500px;height:534px;display:flex;flex-direction:column;align-items:center;justify-content:space-between}
.say{background:#fffdf9;color:#06403f;border-radius:36px;font:700 58px/1.5 N;padding:14px 40px 20px}
.wave{display:flex;align-items:center;gap:11px;height:212px}.wave i{width:14px;border-radius:7px;background:#8ff0d2}
.mic{width:134px;height:134px;border-radius:50%;background:#dc143c;display:grid;place-items:center;box-shadow:0 0 0 18px rgba(255,255,255,.13)}`
	});
	await card('lab', {
		bg: '#cfdcf6', ink: '#14234a', soft: '#3f4f78', title: 'Language<br>Lab', line: 'Teach Akshar the words<br>you really use.',
		art: `<div class="art deck">${[['chha, xa', 'छ', '#fff'], ['dai, daai', 'दाइ', '#ffe7ba'], ['hunchha, hunxa', 'हुन्छ', '#fffdf9']].map(([r, n, c], i) => `<div class=w style="background:${c};top:${i * 138}px;transform:rotate(${[-3, 2.5, -1.5][i]}deg)"><span>${r}</span><b>${n}</b></div>`).join('')}</div>`,
		css: `.deck{right:60px;top:84px;width:520px;height:470px}.w{position:absolute;left:0;right:0;height:158px;border-radius:38px;padding:0 38px;display:flex;align-items:center;justify-content:space-between;box-shadow:0 20px 44px -18px rgba(20,35,80,.5)}
.w span{font-size:36px;font-weight:500;color:#5a678a}.w b{font:700 76px/1.5 N;color:#c8102e}`
	});
	await card('words', {
		bg: '#14234a', title: 'Check<br>Words', size: 100, line: 'Is it a real Nepali word?<br>One tap to answer.',
		art: '<div class="art ask"><b>चौतारी</b><div><span class=y>Yes</span><span class=n>No</span></div><em>I do not know</em></div>',
		css: `.ask{right:64px;top:62px;width:500px;height:506px;border-radius:46px;background:#fffdf9;color:#14234a;padding:34px;display:flex;flex-direction:column;justify-content:space-between;box-shadow:0 30px 60px -20px #000}
.ask b{font:700 120px/1.6 N;text-align:center;margin-top:16px}.ask div{display:flex;gap:16px}.ask span{flex:1;text-align:center;font-size:44px;font-weight:600;border-radius:32px;padding:20px 0;color:#fff}
.y{background:#14804a}.n{background:#c8102e}.ask em{font-style:normal;text-align:center;font-size:31px;font-weight:500;color:#5a678a;background:#eef1f8;border-radius:28px;padding:17px 0}`
	});
	await card('download', {
		bg: 'linear-gradient(135deg,#2c5bd8,#12296f)', title: 'Get<br>Akshar', size: 112, line: 'Free for Android.<br>No account, no ads.',
		art: phone({ style: 'left:690px;top:42px;transform:rotate(5deg)', name: 'दिदी', talk: [[0, 'दशैंको शुभकामना!'], [1, 'धन्यवाद दिदी']], text: 'नमस्ते', kb: kDhaka })
	});
	await card('features', {
		bg: '#f3cfd3', ink: '#4a0a1c', soft: '#7d3a4b', title: 'Features', size: 100, line: 'Patro, stickers, themes<br>and every layout.',
		art: `<img class="art one" src="${pCalendar}"><img class="art two" src="${pStickers}">`,
		css: '.art{width:440px;border-radius:30px;box-shadow:0 26px 56px -18px rgba(90,10,30,.6)}.one{left:590px;top:34px;transform:rotate(-4deg)}.two{left:716px;top:280px;transform:rotate(3deg)}'
	});
	await card('community', {
		bg: 'linear-gradient(135deg,#7b2a8f,#3d145a)', title: 'Community', size: 92, line: 'People building<br>Nepali typing together.',
		art: `<div class="art ppl">${['अ', 'क', 'म', 'र', 'स', 'न', 'ब', 'ग', 'प'].map((c, i) => `<i style="background:${['#dc143c', '#f5b52e', '#fffdf9', '#8ff0d2', '#fffdf9', '#2c8bd8', '#f5b52e', '#14a06a', '#dc143c'][i]};color:${[1, 2, 3, 4, 6].includes(i) ? '#3d145a' : '#fff'}">${c}</i>`).join('')}</div>`,
		css: '.ppl{right:60px;top:66px;width:498px;display:grid;grid-template-columns:repeat(3,150px);gap:24px}.ppl i{width:150px;height:150px;border-radius:50%;font:700 78px/150px N;text-align:center}'
	});
	await card('docs', {
		bg: '#10141f', title: 'Docs &amp;<br>Source', size: 100, line: 'How Akshar works,<br>open to everyone.',
		art: '<pre class="art code"><s>// works offline</s>\nengine.transliterate(\n  <u>"mero desh"</u>\n)\n\n<b>मेरो देश</b></pre>',
		css: `.code{right:60px;top:78px;width:530px;height:474px;border-radius:38px;background:#1d2436;padding:42px 40px;font:500 37px/1.5 'DejaVu Sans Mono',monospace;color:#e7ebf7}
.code s{text-decoration:none;color:#8f9bbd;font-size:29px}.code u{text-decoration:none;color:#8ff0d2}.code b{font:700 74px/1.5 N;color:#ffcf70}`
	});
	const wall = 'नेपाल पानी घर आमा हिमाल बाटो फूल साथी माया गाउँ किताब चिया बिहान खोला आकाश'.split(' ');
	await card('data', {
		bg: '#fbf3e4', ink: '#16213f', soft: '#5d5266', title: 'Open<br>Nepali Data', size: 84, line: 'Words anyone can<br>check and reuse.',
		art: `<div class="art wall">${wall.map((w, i) => `<span style="color:${['#c8102e', '#16213f', '#b57a12', '#14804a', '#2c5bd8'][(i * 3) % 5]}">${w}</span>`).join('')}</div>`,
		css: '.wall{left:636px;top:4px;width:640px;display:flex;flex-wrap:wrap;gap:0 30px;transform:rotate(-4deg)}.wall span{font:700 70px/1.76 N}.copy{width:540px}'
	});
	await card('about', {
		bg: 'linear-gradient(135deg,#dc143c,#8d0f2c)', title: 'हाम्रो भाषा,<br>हाम्रो अक्षर', size: 92, line: 'Why Akshar exists.',
		art: '<div class="art big">अ</div>',
		css: '.copy{width:640px}.copy h1{font-family:N;line-height:1.42;letter-spacing:-1px}.big{right:30px;top:-60px;font:800 560px/1.25 N;color:#ffd98a}'
	});
	await card('privacy', {
		bg: '#dff1e6', ink: '#0d3a25', soft: '#3a6550', title: 'Privacy', size: 112, line: 'What you type on your<br>phone stays there.',
		art: `<svg class="art" style="right:96px;top:74px" viewBox="0 0 24 24" width=440 height=480><path d="M12 1.5l8.5 3.2v6.1c0 5.400-3.500 9.700-8.500 11.700-5-2-8.500-6.300-8.500-11.700V4.700z" fill=#14804a /><rect x=7.800 y=10.600 width=8.400 height=6.600 rx=1.500 fill=#fff /><path d="M9.500 10.600V8.700a2.500 2.500 0 0 1 5 0v1.900" fill=none stroke=#fff stroke-width=1.500 /><circle cx=12 cy=13.700 r=1 fill=#14804a /></svg>`
	});
}
await browser.close();
