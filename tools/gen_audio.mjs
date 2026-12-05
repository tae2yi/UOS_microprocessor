#!/usr/bin/env node
// Silent Dial — 소리 원본(raw) 생성기.
//
// art/audio/cues.json 에 적힌 프롬프트대로 ElevenLabs API 를 불러 원본 파일을 받습니다.
// 받은 원본은 저장소 밖 폴더(--raw)에 두고, tools/make_audio.py 가 최종 .ogg 로 가공합니다.
//
//   ELEVENLABS_API_KEY 환경 변수가 필요합니다. 키를 코드나 로그에 적지 않습니다.
//   (bash)  set -a; . ./.env; set +a; node tools/gen_audio.mjs --raw ../UOS_assets/audio_raw
//
// 옵션
//   --raw <dir>      원본을 둘 폴더 (기본: ../UOS_assets/audio_raw)
//   --only a,b,c     해당 id 만 생성
//   --kind sfx|music|tts   해당 종류만 생성
//   --force          이미 있는 take 도 다시 받음
//   --credits        남은 크레딧만 출력하고 끝
//   --dry            무엇을 받을지만 출력
//
// 원본 파일 이름: <id>.t<take>.<ext>. take 는 cues.json 의 "take" 값입니다.
// 마음에 안 드는 소리는 프롬프트를 고치고 take 를 1 올린 뒤 다시 실행합니다.

import { readFileSync, writeFileSync, existsSync, mkdirSync, readdirSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = resolve(HERE, "..");
const API = "https://api.elevenlabs.io";

const args = process.argv.slice(2);
const opt = (name, def = null) => {
  const i = args.indexOf(name);
  return i >= 0 ? args[i + 1] : def;
};
const flag = (name) => args.includes(name);

const RAW = resolve(opt("--raw", join(REPO, "..", "UOS_assets", "audio_raw")));
const ONLY = opt("--only") ? new Set(opt("--only").split(",")) : null;
const KIND = opt("--kind");
const KEY = process.env.ELEVENLABS_API_KEY;
if (!KEY) {
  console.error("ELEVENLABS_API_KEY 가 없습니다. (bash) set -a; . ./.env; set +a 후 다시 실행하세요.");
  process.exit(2);
}

const manifest = JSON.parse(readFileSync(join(REPO, "art", "audio", "cues.json"), "utf8"));

// 요금제에 따라 못 쓰는 형식이 있어, 앞에서부터 시도하고 되는 것을 기억합니다.
const FORMATS = {
  sfx: ["wav_44100", "mp3_44100_192", "mp3_44100_128"],
  music: ["wav_44100", "mp3_44100_192", "mp3_44100_128"],
  tts: ["wav_44100", "mp3_44100_192", "mp3_44100_128"],
};
const ext = (fmt) => fmt.split("_")[0];

async function call(path, body, fmt) {
  for (let attempt = 0; ; attempt++) {
    const res = await fetch(`${API}${path}?output_format=${fmt}`, {
      method: "POST",
      headers: { "xi-api-key": KEY, "content-type": "application/json" },
      body: JSON.stringify(body),
    });
    if (res.ok) return { ok: true, data: Buffer.from(await res.arrayBuffer()) };
    const text = (await res.text()).slice(0, 600);
    if ((res.status === 429 || res.status >= 500) && attempt < 4) {
      await new Promise((r) => setTimeout(r, 4000 * (attempt + 1)));
      continue;
    }
    return { ok: false, status: res.status, text };
  }
}

function request(cue) {
  const d = manifest.defaults || {};
  if (cue.kind === "sfx") {
    const body = {
      text: cue.prompt,
      model_id: cue.model || d.sfx_model,
      prompt_influence: cue.influence ?? 0.5,
    };
    if (cue.seconds) body.duration_seconds = cue.seconds;
    if (cue.loop) body.loop = true;
    return { path: "/v1/sound-generation", body };
  }
  if (cue.kind === "music") {
    return {
      path: "/v1/music",
      body: {
        prompt: cue.prompt,
        music_length_ms: Math.round(cue.seconds * 1000),
        model_id: cue.model || d.music_model,
        force_instrumental: true,
      },
    };
  }
  if (cue.kind === "tts") {
    const body = {
      text: cue.text,
      model_id: cue.model || d.tts_model,
      voice_settings: { stability: cue.stability ?? 0.45, similarity_boost: 0.8 },
    };
    if (cue.effects) body.audio_effects = cue.effects;
    return { path: `/v1/text-to-speech/${cue.voice || d.voice_id}`, body };
  }
  throw new Error(`unknown kind ${cue.kind}`);
}

async function credits() {
  const res = await fetch(`${API}/v1/user/subscription`, { headers: { "xi-api-key": KEY } });
  if (!res.ok) return null;
  const j = await res.json();
  return { used: j.character_count, limit: j.character_limit, tier: j.tier };
}

const okFormat = {};

async function generate(cue) {
  const take = cue.take ?? 1;
  const have = existsSync(RAW)
    ? readdirSync(RAW).find((f) => f.startsWith(`${cue.id}.t${take}.`))
    : null;
  if (have && !flag("--force")) return { id: cue.id, skipped: have };
  if (flag("--dry")) return { id: cue.id, dry: true };
  const { path, body } = request(cue);
  const chain = okFormat[cue.kind] ? [okFormat[cue.kind]] : FORMATS[cue.kind];
  let last = null;
  for (const fmt of chain) {
    const r = await call(path, body, fmt);
    if (r.ok) {
      okFormat[cue.kind] = fmt;
      const file = `${cue.id}.t${take}.${ext(fmt)}`;
      writeFileSync(join(RAW, file), r.data);
      return { id: cue.id, file, bytes: r.data.length, fmt };
    }
    last = r;
    // 형식 문제(요금제 제한)일 때만 다음 형식으로 넘어갑니다.
    if (!/output_format|subscription|tier|plan|format/i.test(r.text)) break;
  }
  return { id: cue.id, error: `${last.status} ${last.text}` };
}

async function main() {
  const before = await credits();
  if (before) console.log(`credits: ${before.used}/${before.limit} used (${before.tier})`);
  if (flag("--credits")) return;
  mkdirSync(RAW, { recursive: true });
  const todo = manifest.cues.filter(
    (c) => (!ONLY || ONLY.has(c.id)) && (!KIND || c.kind === KIND),
  );
  let failed = 0;
  const queue = [...todo];
  const worker = async () => {
    for (let cue; (cue = queue.shift()); ) {
      const r = await generate(cue);
      if (r.error) failed++;
      console.log(
        r.error ? `FAIL ${r.id}: ${r.error}`
        : r.skipped ? `skip ${r.id} (${r.skipped})`
        : r.dry ? `would generate ${r.id}`
        : `ok   ${r.id} -> ${r.file} (${r.bytes} bytes)`,
      );
    }
  };
  // 동시 요청 한도가 낮은 요금제에서도 되도록 2개씩만 동시에 보냅니다.
  await Promise.all([worker(), worker()]);
  const after = await credits();
  if (before && after) console.log(`credits: ${after.used}/${after.limit} used (+${after.used - before.used})`);
  process.exit(failed ? 1 : 0);
}

main().catch((e) => {
  console.error(e.message);
  process.exit(1);
});
