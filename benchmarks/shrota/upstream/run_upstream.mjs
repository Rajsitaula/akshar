// Copyright (C) 2026 The Akshar Contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

// Runs the ORIGINAL upstream Shrota JavaScript on WAV files, headless in Node 22, and writes one
// {"id", "text"} JSON line per recording for `ShrotaBench --upstream-hyp`.
//
// Nothing of upstream is re-implemented here. The script imports the upstream worker module
// (js/asr-worker.js) from a local clone and sends it the same messages the upstream page sends:
// "load", then "transcribe". Feature extraction, ONNX Runtime Web (WASM), segmentation, decoding
// and boundary post-processing are all upstream code.
//
// What this script has to supply because there is no browser:
//   * `self.postMessage`, which only collects the worker's replies;
//   * `fetch`, which serves the clone's own files from disk and refuses every network address.
//     The one remote address upstream asks for, the ONNX Runtime WASM binary on a CDN, is served
//     from the copy in the clone's vendor/ folder, and `ort.env.wasm.wasmPaths` is pointed there;
//   * WAV reading. The page uses the browser's `decodeAudioData`; here 16 kHz mono PCM16 or
//     float32 WAV files are read directly, with no resampling. Other files are rejected.
//
// Settings: the upstream page's defaults for an uploaded file, which are decoder "greedy" (greedy
// CTC followed by upstream's boundary rules) and "whisper boost" on (`enhanceWave`). Pass
// --no-boost to switch the boost off, or --mode beam for upstream's beam search with its n-gram
// language model, which the page only uses after the user picks it. --pcm16 rounds float files
// to 16 bits before decoding, which is what ShrotaBench does with them.
//
// usage: node run_upstream.mjs --upstream <clone> --dataset <spec> --out <file.jsonl>
//            [--tier model_tiny_v8] [--mode greedy|beam] [--no-boost] [--pcm16] [--offset N] [--limit N]
// <spec> is `upstream:<clone>/samples` or `fleurs:<root>:<dev|test>`, as for ShrotaBench.

import fs from "node:fs";
import path from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

function parseArgs(argv) {
  const args = { tier: "model_tiny_v8", mode: "greedy", boost: true, pcm16: false, offset: 0, limit: Infinity };
  for (let i = 0; i < argv.length; i++) {
    const flag = argv[i];
    if (flag === "--no-boost") args.boost = false;
    else if (flag === "--pcm16") args.pcm16 = true;
    else if (flag === "--upstream") args.upstream = path.resolve(argv[++i]);
    else if (flag === "--dataset") args.dataset = argv[++i];
    else if (flag === "--out") args.out = argv[++i];
    else if (flag === "--tier") args.tier = argv[++i];
    else if (flag === "--mode") args.mode = argv[++i];
    else if (flag === "--offset") args.offset = Number(argv[++i]);
    else if (flag === "--limit") args.limit = Number(argv[++i]);
    else throw new Error(`unknown argument ${flag}`);
  }
  if (!args.upstream || !args.dataset || !args.out) {
    throw new Error("usage: node run_upstream.mjs --upstream <clone> --dataset <spec> --out <file.jsonl>");
  }
  return args;
}

/** The same ids and order as `Datasets.load` in ShrotaBenchSupport.kt. */
function loadDataset(spec) {
  const parts = spec.split(":");
  if (parts[0] === "upstream") {
    const dir = path.resolve(parts[1]);
    const samples = JSON.parse(fs.readFileSync(path.join(dir, "samples.json"), "utf8")).samples;
    return samples.map((sample) => {
      const file = path.join(path.dirname(dir), sample.file);
      return { id: path.basename(file, ".wav"), file };
    });
  }
  if (parts[0] === "fleurs") {
    const root = path.resolve(parts[1]);
    const split = parts[2];
    return fs.readFileSync(path.join(root, `${split}.tsv`), "utf8").split("\n").filter((line) => line.trim())
      .map((line) => {
        const columns = line.split("\t");
        const file = path.join(root, "audio", split, split, columns[1]);
        return { id: `${columns[0]}:${path.basename(file, ".wav")}`, file };
      })
      .sort((a, b) => (path.basename(a.file) < path.basename(b.file) ? -1 : 1));
  }
  throw new Error(`unknown dataset '${spec}'`);
}

function readWav(file) {
  const bytes = fs.readFileSync(file);
  if (bytes.toString("latin1", 0, 4) !== "RIFF" || bytes.toString("latin1", 8, 12) !== "WAVE") {
    throw new Error(`${file}: not a WAV file`);
  }
  let pos = 12;
  let format = 0;
  let channels = 0;
  let rate = 0;
  let bits = 0;
  while (pos + 8 <= bytes.length) {
    const id = bytes.toString("latin1", pos, pos + 4);
    const size = bytes.readUInt32LE(pos + 4);
    if (id === "fmt ") {
      format = bytes.readUInt16LE(pos + 8);
      channels = bytes.readUInt16LE(pos + 10);
      rate = bytes.readUInt32LE(pos + 12);
      bits = bytes.readUInt16LE(pos + 22);
    } else if (id === "data") {
      if (channels !== 1 || rate !== 16000) throw new Error(`${file}: need 16 kHz mono, got ${rate} Hz x${channels}`);
      const length = Math.min(size, bytes.length - pos - 8);
      if (format === 1 && bits === 16) {
        const wave = new Float32Array(length >> 1);
        for (let i = 0; i < wave.length; i++) wave[i] = bytes.readInt16LE(pos + 8 + 2 * i) / 32768;
        return wave;
      }
      if (format === 3 && bits === 32) {
        const wave = new Float32Array(length >> 2);
        for (let i = 0; i < wave.length; i++) wave[i] = bytes.readFloatLE(pos + 8 + 4 * i);
        return wave;
      }
      throw new Error(`${file}: unsupported WAV encoding (format ${format}, ${bits} bit)`);
    }
    pos += 8 + size + (size & 1);
  }
  throw new Error(`${file}: no data chunk`);
}

const args = parseArgs(process.argv.slice(2));
const clips = loadDataset(args.dataset).slice(args.offset, args.offset + args.limit);
const vendorWasm = path.join(args.upstream, "vendor", "ort-wasm-simd-threaded.wasm");

// Disk only. A path outside the clone, or any network address, is an error.
globalThis.fetch = async (input, init = {}) => {
  const url = new URL(typeof input === "string" ? input : input.url);
  let file;
  if (url.protocol === "file:") {
    file = fileURLToPath(url);
    if (!file.startsWith(args.upstream + path.sep)) throw new Error(`refused: ${file} is outside the upstream clone`);
  } else if (url.pathname.endsWith("/ort-wasm-simd-threaded.wasm")) {
    file = vendorWasm;
  } else {
    throw new Error(`refused: network address ${url.href}`);
  }
  if (!fs.existsSync(file)) return new Response(null, { status: 404 });
  if (init.method === "HEAD") {
    return new Response(null, { status: 200, headers: { "content-length": String(fs.statSync(file).size) } });
  }
  const bytes = fs.readFileSync(file);
  return new Response(bytes, { status: 200, headers: { "content-length": String(bytes.length) } });
};

const replies = [];
globalThis.self = { postMessage: (message) => replies.push(message) };

const ort = await import(pathToFileURL(path.join(args.upstream, "vendor", "ort.wasm.min.mjs")).href);
const worker = await import(pathToFileURL(path.join(args.upstream, "js", "asr-worker.js")).href);
const { enhanceWave } = await import(pathToFileURL(path.join(args.upstream, "js", "audio-enhance.js")).href);
ort.env.wasm.wasmPaths = pathToFileURL(path.join(args.upstream, "vendor") + path.sep).href;

let nextId = 1;
async function call(message) {
  const id = nextId++;
  replies.length = 0;
  await worker.handleWorkerMessage({ data: { id, ...message } });
  const reply = replies.find((m) => m.type === "response" && m.id === id);
  if (!reply) throw new Error(`no reply to ${message.type}`);
  if (!reply.ok) throw new Error(`${message.type} failed: ${reply.error}`);
  return reply.data;
}

const pageBase = pathToFileURL(args.upstream + path.sep).href;
const tierKey = new URL(`${args.tier}/`, pageBase).href;
const loadStart = performance.now();
const loaded = await call({ type: "load", tierKey, baseUrl: tierKey, pageBase, loadLm: args.mode === "beam" });
const loadMs = performance.now() - loadStart;

const out = fs.createWriteStream(args.out);
let audioSec = 0;
let decodeMs = 0;
let boosted = 0;
let decoder = null;
for (const clip of clips) {
  const wave = readWav(clip.file);
  if (args.pcm16) {
    // Round to 16 bits first, as ShrotaBench does, so both sides see exactly the same samples.
    for (let i = 0; i < wave.length; i++) {
      wave[i] = Math.max(-32768, Math.min(32767, Math.round(wave[i] * 32768))) / 32768;
    }
  }
  const enhanced = enhanceWave(wave, { enabled: args.boost });
  if (enhanced.boosted) boosted++;
  const result = await call({ type: "transcribe", tierKey, wave: enhanced.pcm, opts: { mode: args.mode } });
  decoder = result.mode;
  audioSec += result.audioSec;
  decodeMs += result.ms;
  out.write(JSON.stringify({
    id: clip.id,
    text: result.devanagari,
    decode_ms: Math.round(result.ms),
    boost_db: enhanced.boosted ? enhanced.gainDb : 0,
  }) + "\n");
}
await new Promise((resolve) => out.end(resolve));
console.error(JSON.stringify({
  model: loaded.meta.label,
  decoder,
  whisper_boost: args.boost,
  boosted_clips: boosted,
  clips: clips.length,
  audio_sec: Number(audioSec.toFixed(1)),
  load_ms: Math.round(loadMs),
  rtf: Number((decodeMs / 1000 / audioSec).toFixed(4)),
  node: process.version,
}));
process.exit(0);
