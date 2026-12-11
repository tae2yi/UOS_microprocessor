/*
 * Silent Dial - Security HQ page for the VERSUS mode (phone browser).
 * Spec: docs/multiplayer.md §4.7 (patrol route editing), §5.2 (HTTP API), §5.3 (state JSON), §6 (this page).
 * Two screens share the plan: the HQ console (a tap on a room = an order) and the patrol planner (ROUTE / PLAN THE PATROL:
 * drag the stops, + / - to add or take one away). A tap on the plan never means both.
 * Served by the board from assets/web/; for development: py tools/vs_mock.py
 * No libraries and nothing from the internet. ES2015 only (no ?. or ??) so older phones work.
 */
(function () {
  'use strict';

  // ------------------------------------------------------------------ layout constants
  // Every room is its own 800x1280 space (objects.csv and the state JSON use it).
  // Nothing lives above y = TOP; TOP..WALL_Y is used as the room's label strip (back wall at 240).
  const RW = 800, RH = 1280, TOP = 120, WALL_Y = 240, CH = RH - TOP;
  const CELL = { workroom: [0, 1], corridor: [1, 1], storage: [2, 1], vault: [2, 0] };   // [column, row]
  const ROOMS = ['workroom', 'corridor', 'storage', 'vault'];
  const NAME = { workroom: 'WORKROOM', corridor: 'CORRIDOR', storage: 'STORAGE', vault: 'VAULT' };
  const BY_NAME = { WORKROOM: 'workroom', CORRIDOR: 'corridor', STORAGE: 'storage', VAULT: 'vault' };
  const MW = 3 * RW, MH = 2 * CH;            // whole map in room px
  const NOISE_SHOW_MS = 900;                 // GameConfig.NOISE_SHOW_MS: age 0 -> 1 takes this long
  const ECHO_MS = 5000, GHOST_MS = 6000;     // how long a heard noise / the last thief sighting stays faintly marked
  const GAME = { LOBBY: 1, READY: 1, PLAYING: 1, PAUSED: 1, ESCAPE: 1, ENDING: 1, RESULT: 1 };
  const RUNNING = { PLAYING: 1, ESCAPE: 1 };
  const D2R = Math.PI / 180;
  // §4.7 route rules; the board sends its own in state.routeRule (these are only for before the first state)
  const DEF_RULE = { min: 2, max: 7, dist: 350, cooldown: 10000, cap: { corridor: 2, workroom: 2, storage: 2, vault: 1 } };
  const FOOT_HW = 20, FOOT_HH = 10;          // GameConfig.PLAYER_FOOT_W / 2, PLAYER_FOOT_H / 2 (NavGrid.free)
  const ROOM_HOP_PX = 500;                   // GameConfig.ROOM_HOP_PX (MapData.roomDistance)
  // the board's fonts (style.css loads them from /font/), with fallbacks while they load
  const COND = '"Barlow Condensed", "Roboto Condensed", "Arial Narrow", sans-serif';
  const MONO = '"IBM Plex Mono", ui-monospace, Menlo, Consolas, "Roboto Mono", "Droid Sans Mono", monospace';

  // the board's palette (gfx/Overlay.java): INK, DIM, BRASS, RED on near-black; RADIO = its intercept green
  const COL = {
    bg: '#0b0a09', floor: '#15130f', plate: 'rgba(11,10,9,0.9)', dark: '#14110c',
    gridMinor: 'rgba(234,228,214,0.035)', gridMajor: 'rgba(234,228,214,0.075)',
    wall: 'rgba(234,228,214,0.36)', wallFill: 'rgba(234,228,214,0.06)', wallEdge: 'rgba(234,228,214,0.55)',
    furn: 'rgba(234,228,214,0.62)', furnFill: 'rgba(234,228,214,0.045)', tallFill: 'rgba(234,228,214,0.11)', tallX: 'rgba(234,228,214,0.32)',
    door: 'rgba(234,228,214,0.85)', swing: 'rgba(234,228,214,0.34)', keypad: '#d4a85a', safe: '#d4a85a', exit: '#eae4d6',
    patrol: 'rgba(212,168,90,0.9)', route: 'rgba(212,168,90,0.34)', routeEdit: 'rgba(212,168,90,0.85)',
    guard: '#d4a85a', alert: '#e0533c', order: '#9fe870', noise: '#eae4d6', thief: '#e0533c', text: '#eae4d6', dim: '#8e8a82'
  };

  const $ = function (id) { return document.getElementById(id); };
  const now = function () { return performance.now(); };
  const clamp = function (v, a, b) { return v < a ? a : v > b ? b : v; };
  const angDiff = function (a, b) { return ((((b - a) % 360) + 540) % 360) - 180; };

  // ------------------------------------------------------------------ client id
  function pickId() {
    const m = /[?&]id=(\d+)/.exec(location.search);          // ?id=N: extra test clients in one browser
    if (m && +m[1] > 0) return +m[1];
    let id = 0;
    try { id = parseInt(localStorage.getItem('sdHqId'), 10) || 0; } catch (e) { /* storage blocked */ }
    if (!(id > 0)) {
      id = 1 + Math.floor(Math.random() * 999998);
      try { localStorage.setItem('sdHqId', String(id)); } catch (e) { /* ignore */ }
    }
    return id;
  }
  const ME = pickId();
  const NO_STREAM = /[?&]poll=1/.test(location.search);       // ?poll=1: test the polling fallback only

  // ------------------------------------------------------------------ DOM
  const el = {
    mapBox: $('mapBox'), cv: $('map'), panel: $('panel'), banner: $('banner'),
    timeLbl: $('timeLbl'), timeVal: $('timeVal'), susVal: $('susVal'), susBar: $('susBar'), susBlk: $('susBar').parentNode.parentNode,
    powVal: $('powVal'), powBar: $('powBar'), powBarBox: $('powBarBox'), log: $('log'),
    controls: $('controls'), jam: $('jam'), jamSub: $('jamSub'), jamFill: $('jamFill'), ign: $('ign'), ignSub: $('ignSub'),
    rte: $('rte'), rteSub: $('rteSub'), rteFill: $('rteFill'), rSend: $('rSend'), rSendSub: $('rSendSub'), rDef: $('rDef'), rDefSub: $('rDefSub'),
    rBack: $('rBack'), rAdd: $('rAdd'), rAddSub: $('rAddSub'), rDel: $('rDel'), rDelSub: $('rDelSub'),
    planPanel: $('planPanel'), planState: $('planState'), planRules: $('planRules'), brandTitle: $('brandTitle'),
    join2: $('join2'), joinNote: $('joinNote'), hint: $('hint'), toast: $('toast'),
    overlay: $('overlay'), card: $('card'), role: $('role'), link: $('link'), linkTxt: $('linkTxt'), top: $('top'),
    legend: $('legend')
  };
  const ctx = el.cv.getContext('2d');
  const stat = document.createElement('canvas');            // the blueprint, redrawn only on resize / map load

  // cheap DOM writers: touch the DOM only when something changed
  function setText(e, v) { if (e._v !== v) { e._v = v; e.textContent = v; } }
  function setCls(e, name, on) {
    on = !!on;
    const k = '_c' + name;
    if (e[k] !== on) { e[k] = on; e.classList.toggle(name, on); }
  }
  function setWidth(e, f) {
    const v = Math.round(clamp(f, 0, 1) * 1000) / 10;
    if (e._w !== v) { e._w = v; e.style.width = v + '%'; }
  }
  function setClassName(e, v) { if (e._cn !== v) { e._cn = v; e.className = v; } }

  // ------------------------------------------------------------------ map data (objects.csv)
  let MAP = null;

  function parseCsv(text) {
    if (text.charCodeAt(0) === 0xfeff) text = text.slice(1);
    const rows = [];
    let row = [], field = '', q = false;
    for (let i = 0; i < text.length; i++) {
      const c = text[i];
      if (q) {
        if (c === '"') { if (text[i + 1] === '"') { field += '"'; i++; } else q = false; } else field += c;
      } else if (c === '"') q = true;
      else if (c === ',') { row.push(field); field = ''; }
      else if (c === '\n') { row.push(field); rows.push(row); row = []; field = ''; }
      else if (c !== '\r') field += c;
    }
    if (field || row.length) { row.push(field); rows.push(row); }
    const head = (rows.shift() || []).map(function (h) { return h.trim(); });
    const out = [];
    for (const r of rows) {
      if (r.length < 3) continue;
      const o = {};
      for (let i = 0; i < head.length; i++) o[head[i]] = (r[i] || '').trim();
      out.push(o);
    }
    return out;
  }

  function buildMap(rows) {
    const m = { objs: [], rooms: {}, patrol: [], doors: [], byId: {} };
    for (const r of rows) {
      if (!r.id || !r.room || !CELL[r.room]) continue;       // only the four known rooms have a place on the plan
      const o = {
        id: r.id, kind: r.kind, room: r.room,
        x: +r.x || 0, y: +r.y || 0, w: +r.w || 0, h: +r.h || 0,
        move: r.blocks_move === '1', sight: r.blocks_sight === '1',
        order: +r.order || 0, target: r.target || ''
      };
      o.cx = o.x + o.w / 2; o.cy = o.y + o.h / 2;
      o.to = o.target ? o.target.split(':')[0] : '';
      m.objs.push(o);
      m.byId[o.id] = o;
      (m.rooms[o.room] = m.rooms[o.room] || []).push(o);
      if (o.kind === 'patrol') m.patrol.push(o);
      if (o.kind === 'exit' && !m.exit) m.exit = o;
      if ((o.kind === 'door' || o.kind === 'keypad_door') && o.to) m.doors.push(o);
    }
    m.patrol.sort(function (a, b) { return a.order - b.order; });
    return m;
  }

  function doorBetween(a, b) {
    for (const d of MAP.doors) if (d.room === a && d.to === b) return d;
    return null;
  }

  function roomPath(a, b) {
    const prev = {}; prev[a] = a;
    const q = [a];
    while (q.length) {
      const r = q.shift();
      if (r === b) break;
      for (const d of MAP.doors) if (d.room === r && !(d.to in prev)) { prev[d.to] = r; q.push(d.to); }
    }
    if (!(b in prev)) return null;
    const path = [b];
    while (path[0] !== a) path.unshift(prev[path[0]]);
    return path;
  }

  // MapData.roomDistance: straight in one room, else to the first door + ROOM_HOP_PX per room crossed + from the last arrival
  function roomDist(ra, ax, ay, rb, bx, by) {
    if (ra === rb) return Math.hypot(ax - bx, ay - by);
    const rp = roomPath(ra, rb);
    if (!rp) return Infinity;
    const first = doorBetween(rp[0], rp[1]), last = doorBetween(rp[rp.length - 2], rp[rp.length - 1]);
    if (!first || !last) return Infinity;
    const arr = MAP.byId[last.target.split(':')[1]] || { x: bx, y: by };
    return Math.hypot(ax - first.cx, ay - first.cy) + ROOM_HOP_PX * (rp.length - 2) + Math.hypot(arr.x - bx, arr.y - by);
  }

  // NavGrid.free with the keypad door shut: the guard's foot box fits, inside the room, off every blocks_move rect
  function walkable(room, x, y) {
    const l = x - FOOT_HW, t = y - FOOT_HH, r = x + FOOT_HW, b = y + FOOT_HH;
    if (l < 0 || t < 0 || r > RW || b > RH) return false;
    for (const o of MAP.rooms[room] || []) {
      if (!o.move || (o.w === 0 && o.h === 0)) continue;
      if (l < o.x + o.w && r > o.x && t < o.y + o.h && b > o.y) return false;
    }
    return true;
  }

  // the nearest walkable spot within 60 px (whole room px, so it can be sent as is), or null
  function snapPoint(room, x, y) {
    x = Math.round(x); y = Math.round(y);
    if (walkable(room, x, y)) return [x, y];
    let best = null, bd = 3601;
    for (let dy = -60; dy <= 60; dy += 5) {
      for (let dx = -60; dx <= 60; dx += 5) {
        const d = dx * dx + dy * dy;
        if (d < bd && walkable(room, x + dx, y + dy)) { bd = d; best = [x + dx, y + dy]; }
      }
    }
    return best;
  }

  // the planner's drop: the nearest walkable spot, looking further out (300 px) so a stop let go on a big table still lands
  function snapFar(room, x, y) {
    const near = snapPoint(room, x, y);
    if (near) return near;
    x = Math.round(x); y = Math.round(y);
    let best = null, bd = Infinity;
    for (let dy = -300; dy <= 300; dy += 10) {
      for (let dx = -300; dx <= 300; dx += 10) {
        const d = dx * dx + dy * dy;
        if (d < bd && d <= 90000 && walkable(room, x + dx, y + dy)) { bd = d; best = [x + dx, y + dy]; }
      }
    }
    return best;
  }

  function loadMap() {
    fetch('/map/objects.csv', { cache: 'no-store' })
      .then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.text(); })
      .then(function (t) { MAP = buildMap(parseCsv(t)); layoutDirty = true; })
      .catch(function () { setTimeout(loadMap, 2000); });
  }

  // ------------------------------------------------------------------ room buttons
  const roomBtn = {};
  function makeRoomButtons() {
    for (const room of ROOMS) {
      const c = CELL[room];
      const b = document.createElement('button');
      b.type = 'button';
      b.className = 'room';
      b.setAttribute('data-room', room);
      b.setAttribute('aria-label', 'Send the guard to the ' + NAME[room].toLowerCase());
      b.style.left = (c[0] * RW / MW * 100) + '%';
      b.style.top = (c[1] * CH / MH * 100) + '%';
      b.style.width = (RW / MW * 100) + '%';
      b.style.height = (CH / MH * 100) + '%';
      b.innerHTML = '<span class="strip" style="height:' + ((WALL_Y - TOP) / CH * 100) + '%">' +
        '<span class="rn">' + NAME[room] + '</span><span class="rc"><em>&times;2</em><b>20</b><i></i></span>' +
        '<span class="rq"><b>0/2</b><em>FULL</em></span></span>';
      b.addEventListener('click', function (e) { onRoomTap(room, e); });
      el.mapBox.insertBefore(b, el.banner);
      roomBtn[room] = { b: b, cost: b.querySelector('.rc b'), bar: b.querySelector('.rc i'), quota: b.querySelector('.rq b'),
        qnote: b.querySelector('.rq em') };
    }
  }

  // ------------------------------------------------------------------ geometry (CSS px)
  let cssW = 0, cssH = 0, dpr = 1, sc = 0.1, k = 1;   // sc = CSS px per room px, k = text/marker scale
  const ORG = {};                                      // room -> {x, y}: CSS px of the room's (0, 0)
  let layoutDirty = true;

  function layout() {
    layoutDirty = false;
    const vw = document.documentElement.clientWidth || window.innerWidth;
    const vh = window.innerHeight;
    const availW = Math.min(vw - 8, 1100);
    const availH = vh - el.top.offsetHeight - el.controls.offsetHeight - 26;
    let w = availW, h = w * MH / MW;
    if (h > availH) { h = Math.max(200, availH); w = h * MW / MH; }
    w = Math.floor(Math.min(w, availW));
    h = Math.floor(w * MH / MW);
    cssW = w; cssH = h; sc = w / MW;
    k = clamp(w / 390, 0.85, 1.9);
    el.mapBox.style.width = w + 'px';
    el.mapBox.style.height = h + 'px';
    el.mapBox.style.fontSize = (11 * k).toFixed(2) + 'px';
    const cw = Math.min(vw - 8, clamp(w, 330, 560)) + 'px';
    el.controls.style.width = cw;
    // legend only when it fits below the controls without scrolling
    el.legend.style.width = cw;
    el.legend.classList.remove('hidden');
    const used = el.top.offsetHeight + h + el.controls.offsetHeight + 26;
    if (ED.on || vh - used < el.legend.offsetHeight + 10) el.legend.classList.add('hidden');   // the key is for the console
    dpr = Math.min(window.devicePixelRatio || 1, 3);
    el.cv.width = stat.width = Math.round(w * dpr);
    el.cv.height = stat.height = Math.round(h * dpr);
    el.cv.style.width = w + 'px';
    el.cv.style.height = h + 'px';
    for (const room of ROOMS) {
      const c = CELL[room];
      ORG[room] = { x: c[0] * RW * sc, y: (c[1] * CH - TOP) * sc };
    }
    buildStatic();
  }

  // ------------------------------------------------------------------ the plan (static layer)
  // Drawn like an architect's sheet in the board's colours: hatched walls, door swings, ink furniture,
  // brass for what HQ guards (safes, the keypad door, the patrol route).
  let staticGen = 0;
  function buildStatic() {
    staticGen++;
    const g = stat.getContext('2d');
    g.setTransform(1, 0, 0, 1, 0, 0);
    g.clearRect(0, 0, stat.width, stat.height);
    g.setTransform(dpr, 0, 0, dpr, 0, 0);
    g.fillStyle = COL.bg;
    g.fillRect(0, 0, cssW, cssH);
    if (!MAP) {
      spaced(g, 'DRAWING THE FLOOR PLAN', cssW * 0.5, cssH * 0.75, 11 * k, COL.dim, 'center', 0.3);
      return;
    }
    for (const room of ROOMS) if (MAP.rooms[room]) roomBase(g, room);
    keypadPassage(g);
    for (const room of ROOMS) if (MAP.rooms[room]) roomObjects(g, room);
    // the patrol route is drawn on the live layer: HQ can change it (§4.7)
  }

  function X(room, x) { return ORG[room].x + x * sc; }
  function Y(room, y) { return ORG[room].y + y * sc; }

  // spaced capitals, like the board's labels (canvas letterSpacing is not everywhere yet). Returns the width.
  function spacedWidth(g, text, px, track, weight, family) {
    g.font = (weight || '600') + ' ' + px.toFixed(1) + 'px ' + (family || COND);
    let w = 0;
    for (let i = 0; i < text.length; i++) w += g.measureText(text[i]).width;
    return w + px * (track || 0) * Math.max(0, text.length - 1);
  }
  function spaced(g, text, x, y, px, color, align, track, weight, family) {
    const w = spacedWidth(g, text, px, track, weight, family), sp = px * (track || 0);
    let cx = align === 'left' ? x : align === 'right' ? x - w : x - w / 2;
    g.fillStyle = color;
    g.textAlign = 'left'; g.textBaseline = 'middle';
    for (let i = 0; i < text.length; i++) { g.fillText(text[i], cx, y); cx += g.measureText(text[i]).width + sp; }
    return w;
  }

  function roomBase(g, room) {
    const x0 = X(room, 0), w = RW * sc;
    const fy = Y(room, WALL_Y), fh = (RH - WALL_Y) * sc;
    g.fillStyle = COL.floor;
    g.fillRect(x0, fy, w, fh);
    // drafting grid
    g.save();
    g.beginPath(); g.rect(x0, fy, w, fh); g.clip();
    g.lineWidth = Math.max(1 / dpr, 0.5);
    for (let pass = 0; pass < 2; pass++) {
      const step = pass ? 400 : 80;
      if (step * sc < 5) continue;
      g.strokeStyle = pass ? COL.gridMajor : COL.gridMinor;
      g.beginPath();
      for (let x = step; x < RW; x += step) { g.moveTo(X(room, x), fy); g.lineTo(X(room, x), fy + fh); }
      for (let y = WALL_Y + step; y < RH; y += step) { g.moveTo(x0, Y(room, y)); g.lineTo(x0 + w, Y(room, y)); }
      g.stroke();
    }
    g.restore();
  }

  function rectOf(o) { return [X(o.room, o.x), Y(o.room, o.y), o.w * sc, o.h * sc]; }

  function hatch(g, r, color, gap) {
    g.save();
    g.beginPath(); g.rect(r[0], r[1], r[2], r[3]); g.clip();
    g.strokeStyle = color; g.lineWidth = Math.max(1 / dpr, 0.6);
    g.beginPath();
    for (let d = -r[3]; d < r[2]; d += gap) { g.moveTo(r[0] + d, r[1] + r[3]); g.lineTo(r[0] + d + r[3], r[1]); }
    g.stroke();
    g.restore();
  }

  function label(g, text, x, y, px, color, align) {
    return spaced(g, text, x, y, px, color, align || 'center', 0.18);
  }

  function roomObjects(g, room) {
    const list = MAP.rooms[room];
    // walls: poché (hatched, with a firm inner edge)
    for (const o of list) {
      if (o.kind !== 'wall') continue;
      const r = rectOf(o);
      g.fillStyle = COL.wallFill; g.fillRect(r[0], r[1], r[2], r[3]);
      hatch(g, r, COL.wall, 3.2);
    }
    g.strokeStyle = COL.wallEdge; g.lineWidth = 1;
    for (const o of list) {
      if (o.kind !== 'wall') continue;
      const r = rectOf(o);
      g.strokeRect(r[0] + 0.5, r[1] + 0.5, Math.max(1, r[2] - 1), Math.max(1, r[3] - 1));
    }
    // furniture and other blockers
    g.lineWidth = 1;
    for (const o of list) {
      if (!o.move || o.kind === 'wall' || o.kind === 'keypad_door' || o.kind === 'safe_small' || o.kind === 'safe_main') continue;
      const r = rectOf(o);
      g.fillStyle = o.sight ? COL.tallFill : COL.furnFill;
      g.fillRect(r[0], r[1], r[2], r[3]);
      g.strokeStyle = COL.furn;
      g.strokeRect(r[0] + 0.5, r[1] + 0.5, Math.max(1, r[2] - 1), Math.max(1, r[3] - 1));
      if (o.sight) {                       // tall: blocks the guard's view (the plan's "X")
        g.beginPath();
        g.moveTo(r[0], r[1]); g.lineTo(r[0] + r[2], r[1] + r[3]);
        g.moveTo(r[0] + r[2], r[1]); g.lineTo(r[0], r[1] + r[3]);
        g.strokeStyle = COL.tallX; g.stroke();
      }
    }
    // safes: a brass dial
    for (const o of list) {
      if (o.kind !== 'safe_small' && o.kind !== 'safe_main') continue;
      const r = rectOf(o);
      g.fillStyle = 'rgba(212,168,90,0.1)'; g.fillRect(r[0], r[1], r[2], r[3]);
      g.strokeStyle = COL.safe; g.lineWidth = 1;
      g.strokeRect(r[0] + 0.5, r[1] + 0.5, r[2] - 1, r[3] - 1);
      const cx = r[0] + r[2] / 2, cy = r[1] + r[3] / 2, rad = Math.min(r[2], r[3]) * 0.33;
      g.lineWidth = 1.2;
      g.beginPath(); g.arc(cx, cy, rad, 0, Math.PI * 2); g.stroke();
      if (rad > 5) {
        g.lineWidth = 0.8;
        g.beginPath();
        for (let i = 0; i < 12; i++) {
          const a = i * Math.PI / 6;
          g.moveTo(cx + Math.cos(a) * rad * 0.72, cy + Math.sin(a) * rad * 0.72);
          g.lineTo(cx + Math.cos(a) * rad, cy + Math.sin(a) * rad);
        }
        g.stroke();
      }
      g.lineWidth = 1.2;
      g.beginPath(); g.moveTo(cx, cy); g.lineTo(cx, cy - rad * 0.8); g.stroke();
      label(g, o.kind === 'safe_main' ? 'MAIN SAFE' : 'SAFE', cx, r[1] + r[3] + 6.5 * k, 8 * k, COL.safe);
      g.lineWidth = 1;
    }
    // doors, keypad doors, exit
    for (const o of list) {
      if (o.kind === 'door') doorMark(g, o);
      else if (o.kind === 'keypad_door') {
        keypadDoor(g, o);
        if (o.room === 'storage' || !doorBetween(o.to, o.room)) keypadGlyph(g, o);
      } else if (o.kind === 'exit') exitMark(g, o);
    }
  }

  // one door leaf: hinge h, open tip a (square to the wall), swing arc back to the closed tip b
  function leaf(g, hx, hy, ax, ay, bx, by) {
    const a0 = Math.atan2(ay - hy, ax - hx), a1 = Math.atan2(by - hy, bx - hx);
    let d = a1 - a0;
    while (d > Math.PI) d -= Math.PI * 2;
    while (d <= -Math.PI) d += Math.PI * 2;
    g.moveTo(hx, hy); g.lineTo(ax, ay);
    g.arc(hx, hy, Math.hypot(ax - hx, ay - hy), a0, a1, d < 0);
  }

  // a plain door: the opening, two jambs, and (drawn once per pair) a double swing into one room
  function doorMark(g, o) {
    const r = rectOf(o);
    const side = o.h >= o.w;                 // opening in a left/right wall
    g.fillStyle = COL.floor;
    g.fillRect(r[0], r[1], r[2], r[3]);
    g.strokeStyle = COL.door; g.lineWidth = 1.2;
    g.beginPath();
    if (side) {
      g.moveTo(r[0], r[1]); g.lineTo(r[0] + r[2], r[1]);
      g.moveTo(r[0], r[1] + r[3]); g.lineTo(r[0] + r[2], r[1] + r[3]);
    } else {
      g.moveTo(r[0], r[1]); g.lineTo(r[0], r[1] + r[3]);
      g.moveTo(r[0] + r[2], r[1]); g.lineTo(r[0] + r[2], r[1] + r[3]);
    }
    g.stroke();
    if (!(o.room < o.to)) return;            // the other room draws nothing: one swing per doorway
    g.strokeStyle = COL.swing; g.lineWidth = 0.9;
    g.beginPath();
    if (side) {
      const dir = o.x + o.w / 2 < RW / 2 ? 1 : -1;
      const fx = dir > 0 ? r[0] + r[2] : r[0], y1 = r[1], y2 = r[1] + r[3], L = r[3] / 2;
      leaf(g, fx, y1, fx + dir * L, y1, fx, y1 + L);
      leaf(g, fx, y2, fx + dir * L, y2, fx, y2 - L);
    } else {
      const dir = o.y + o.h / 2 < RH / 2 ? 1 : -1;
      const fy = dir > 0 ? r[1] + r[3] : r[1], x1 = r[0], x2 = r[0] + r[2], L = r[2] / 2;
      leaf(g, x1, fy, x1, fy + dir * L, x1 + L, fy);
      leaf(g, x2, fy, x2, fy + dir * L, x2 - L, fy);
    }
    g.stroke();
    g.lineWidth = 1;
  }

  // the keypad door: a shut brass leaf across the opening (HQ is never told whether it is open)
  function keypadDoor(g, o) {
    const r = rectOf(o);
    g.fillStyle = COL.floor;
    g.fillRect(r[0], r[1], r[2], r[3]);
    g.fillStyle = 'rgba(212,168,90,0.16)';
    g.strokeStyle = COL.keypad; g.lineWidth = 1;
    if (o.h >= o.w) {
      const cx = r[0] + r[2] / 2, t = Math.max(2, r[2] * 0.22);
      g.fillRect(cx - t, r[1], t * 2, r[3]); g.strokeRect(cx - t + 0.5, r[1] + 0.5, t * 2 - 1, r[3] - 1);
    } else {
      const cy = r[1] + r[3] / 2, t = Math.max(2, r[3] * 0.22);
      g.fillRect(r[0], cy - t, r[2], t * 2); g.strokeRect(r[0] + 0.5, cy - t + 0.5, r[2] - 1, t * 2 - 1);
    }
  }

  function keypadGlyph(g, o) {
    const r = rectOf(o);
    const cx = r[0] + r[2] / 2, ly = r[1] + r[3] + 8.5 * k;
    const w = label(g, 'KEYPAD', cx, ly, 8 * k, COL.keypad);
    const s = 1.8 * k, x0 = cx + w / 2 + 3.5 * k, y0 = ly - s * 2.2;   // 3 x 3 keys after the word
    g.fillStyle = COL.keypad;
    for (let i = 0; i < 3; i++) for (let j = 0; j < 3; j++) g.fillRect(x0 + i * s * 1.7, y0 + j * s * 1.7, s, s);
  }

  function exitMark(g, o) {
    const r = rectOf(o);
    g.strokeStyle = COL.exit; g.lineWidth = 1;
    g.setLineDash([2.5, 2.5]);
    g.strokeRect(r[0] + 0.5, r[1] + 0.5, r[2] - 1, r[3] - 1);
    g.setLineDash([]);
    const cx = r[0] + r[2] / 2;
    label(g, 'EXIT', cx, r[1] - 6.5 * k, 8.5 * k, COL.exit);
    g.lineWidth = 1.3;                        // chevron out of the house
    g.beginPath();
    g.moveTo(cx - 4 * k, r[1] + r[3] * 0.32); g.lineTo(cx, r[1] + r[3] * 0.32 + 4 * k); g.lineTo(cx + 4 * k, r[1] + r[3] * 0.32);
    g.moveTo(cx, r[1] + r[3] * 0.15); g.lineTo(cx, r[1] + r[3] * 0.32 + 4 * k);
    g.stroke();
    g.lineWidth = 1;
  }

  // storage <-> vault: a short passage between the two keypad doors (the caption strip sits between them)
  function keypadPassage(g) {
    let a = null, b = null;
    for (const d of MAP.doors) if (d.kind === 'keypad_door' && d.room === 'storage' && d.to === 'vault') a = d;
    for (const d of MAP.doors) if (d.kind === 'keypad_door' && d.room === 'vault' && d.to === 'storage') b = d;
    if (!a || !b) return;
    const x1 = X(a.room, a.x), x2 = X(a.room, a.x + a.w);
    const yTop = Y(b.room, b.y + b.h), yBot = Y(a.room, a.y);
    if (yBot <= yTop) return;
    g.fillStyle = COL.floor;
    g.fillRect(x1, yTop, x2 - x1, yBot - yTop);
    g.strokeStyle = COL.wallEdge; g.lineWidth = 1;
    g.beginPath();
    g.moveTo(x1 + 0.5, yTop); g.lineTo(x1 + 0.5, yBot);
    g.moveTo(x2 - 0.5, yTop); g.lineTo(x2 - 0.5, yBot);
    g.stroke();
  }

  // one leg of the patrol: a to b, through the door centres (like the board's buildPatrolSegs)
  function legPath(g, a, b) {
    g.moveTo(X(a.room, a.x), Y(a.room, a.y));
    const rp = a.room === b.room ? null : roomPath(a.room, b.room);
    if (rp) {
      for (let j = 0; j + 1 < rp.length; j++) {
        const d1 = doorBetween(rp[j], rp[j + 1]), d2 = doorBetween(rp[j + 1], rp[j]);
        if (d1) g.lineTo(X(d1.room, d1.cx), Y(d1.room, d1.cy));
        if (d2) g.lineTo(X(d2.room, d2.cx), Y(d2.room, d2.cy));
      }
    }
    g.lineTo(X(b.room, b.x), Y(b.room, b.y));
  }

  // the route the guard walks (state.route), or the draft in the planner: legs that are too short in red,
  // the selected stop in a brass halo (bigger while dragged, red where it can't stay) with its two legs drawn wider
  function drawRoute(g) {
    const edit = ED.on, P = edit ? ED.pts : currentRoute(), n = P.length;
    const chk = edit ? checkRoute(P) : null;
    const sel = edit ? ED.sel : -1, d = edit ? ED.drag : null, live = d && d.moved ? d.i : -1;
    if (n >= 2) {
      for (let i = 0; i < n; i++) {
        const bad = chk && chk.bad[i];
        if (n === 2 && i === 1 && !(chk && chk.bad[1] !== chk.bad[0])) continue;   // 2 points: one line serves both legs
        const near = sel >= 0 && (i === sel || (i + 1) % n === sel);
        g.strokeStyle = bad ? COL.alert : edit ? COL.routeEdit : COL.route;
        g.lineWidth = edit ? (near ? 2.6 : 1.6) : 1.2;
        g.setLineDash(bad ? [3, 3] : edit ? [] : [4, 4]);
        g.beginPath(); legPath(g, P[i], P[(i + 1) % n]); g.stroke();
      }
      g.setLineDash([]);
    }
    for (let i = 0; i < n; i++) {
      const p = P[i], x = X(p.room, p.x), y = Y(p.room, p.y);
      const bad = chk && (chk.bad[i] || chk.bad[(i + n - 1) % n]);
      if (i === sel) {
        const off = i === live && d.bad === 'BLOCKED';
        g.fillStyle = off ? 'rgba(224,83,60,0.16)' : 'rgba(212,168,90,0.2)';
        g.strokeStyle = off ? COL.alert : COL.patrol; g.lineWidth = 1.5;
        g.beginPath(); g.arc(x, y, (i === live ? 19 : 13) * k, 0, Math.PI * 2); g.fill(); g.stroke();
      }
      const r = (edit ? (i === sel ? 8.4 : 7.2) : 5.6) * k;
      const over = edit && chk.over === p.room;
      g.fillStyle = edit ? (bad || over || (i === live && d.bad) ? COL.alert : COL.patrol) : COL.floor;
      g.beginPath(); g.arc(x, y, r, 0, Math.PI * 2); g.fill();
      g.strokeStyle = edit ? COL.bg : COL.patrol; g.lineWidth = edit ? 1.5 : 1; g.stroke();
      g.font = '500 ' + ((edit ? 9 : 7.5) * k).toFixed(1) + 'px ' + MONO;
      g.textAlign = 'center'; g.textBaseline = 'middle';
      g.fillStyle = edit ? COL.dark : COL.patrol;
      g.fillText(String(i + 1), x, y + 0.5);
    }
    if (live >= 0) {                           // under the finger: say where it is going (above the finger)
      const p = P[live];
      if (d.land) {                            // on furniture: a dashed ring where it will land
        const lx = X(p.room, d.land[0]), ly = Y(p.room, d.land[1]);
        g.strokeStyle = COL.patrol; g.lineWidth = 1.2; g.setLineDash([2.5, 2.5]);
        g.beginPath(); g.moveTo(X(p.room, p.x), Y(p.room, p.y)); g.lineTo(lx, ly); g.stroke();
        g.beginPath(); g.arc(lx, ly, 7.2 * k, 0, Math.PI * 2); g.stroke();
        g.setLineDash([]);
      }
      const n2 = chk.count[p.room] || 0;
      const txt = d.bad === 'BLOCKED' ? 'NO ROOM TO STAND' : d.bad === 'FULL' ? NAME[p.room] + ' ' + n2 + '/' + capOf(p.room) + ' \u00b7 OVER' :
        'STOP ' + (live + 1) + ' \u00b7 ' + NAME[p.room];
      pill(txt, clamp(X(p.room, p.x), 58 * k, cssW - 58 * k), Math.max(Y(p.room, p.y) - 31 * k, 9 * k),
        d.bad ? '#ffcfc4' : COL.patrol, d.bad ? COL.alert : COL.patrol);
    }
    g.lineWidth = 1;
  }

  // ------------------------------------------------------------------ live state
  let S = null, stateAt = 0, lastSeq = null, orderedRoom = null, lastAutoJoin = -1e9, joinBusyUntil = 0;

  // ------------------------------------------------------------------ patrol planner (§4.7)
  // Its own screen (ROUTE in play, PLAN THE PATROL in the lobby): the room buttons are switched off there, so a tap on the plan
  // is never an order. HQ drags the stops; + ADD STOP puts one after the selected stop where both new legs are long enough,
  // - REMOVE takes the selected one away; then SEND. The board checks the route again and is the judge.
  const ED = { on: false, pts: [], sent: false, sel: -1, drag: null };

  function rule() { return (S && S.routeRule) || DEF_RULE; }
  function pt(room, x, y) { return { room: room, x: x, y: y }; }
  function defaultRoute() { return MAP ? MAP.patrol.map(function (p) { return pt(p.room, p.x, p.y); }) : []; }
  function currentRoute() {
    if (S && S.route && S.route.length) return S.route.filter(function (p) { return CELL[p.room]; });
    return defaultRoute();
  }
  function routeStr(P) { return P.map(function (p) { return p.room + ':' + Math.round(p.x) + ':' + Math.round(p.y); }).join(','); }

  // the board's rules, for the screen only: room counts, which legs are too short, the first problem (board words)
  function checkRoute(P) {
    const R = rule(), n = P.length, count = {}, bad = {};
    let close = -1, over = null;
    for (const p of P) count[p.room] = (count[p.room] || 0) + 1;
    for (const room of ROOMS) if ((count[room] || 0) > (R.cap && R.cap[room] !== undefined ? +R.cap[room] : 2) && !over) over = room;
    if (n >= 2) {
      for (let i = 0; i < n; i++) {
        const a = P[i], b = P[(i + 1) % n];
        if (roomDist(a.room, a.x, a.y, b.room, b.x, b.y) < R.dist) { bad[i] = true; if (close < 0) close = i; }
      }
    }
    let msg = null;
    if (n < R.min) msg = 'TOO SHORT';
    else if (n > R.max) msg = 'TOO LONG';
    else if (over) msg = 'ROOM FULL';
    else if (close >= 0) msg = 'TOO CLOSE';
    return { count: count, bad: bad, close: close, over: over, msg: msg };
  }

  function canEdit() { return !!(isHq() && MAP && (S.phase === 'LOBBY' || S.phase === 'PLAYING' || S.phase === 'PAUSED')); }
  function startEdit() {
    if (!canEdit()) return;
    ED.on = true; ED.sent = false; ED.sel = -1; ED.drag = null;
    ED.pts = currentRoute().map(function (p) { return pt(p.room, p.x, p.y); });
    uiDirty = true;
  }
  function stopEdit() { ED.on = false; ED.sent = false; ED.sel = -1; ED.drag = null; uiDirty = true; }

  function capOf(room) { const R = rule(); return R.cap && R.cap[room] !== undefined ? +R.cap[room] : 2; }
  function countIn(room, skip) {
    let c = 0;
    for (let i = 0; i < ED.pts.length; i++) if (i !== skip && ED.pts[i].room === room) c++;
    return c;
  }
  // the room whose floor is under a CSS point of the plan, or null (caption strips, the title corner)
  function roomAt(cx, cy) {
    for (const room of ROOMS) {
      if (cx >= X(room, 0) && cx <= X(room, RW) && cy >= Y(room, WALL_Y) && cy <= Y(room, RH)) return room;
    }
    return null;
  }
  function localXY(e) { const b = el.mapBox.getBoundingClientRect(); return { x: e.clientX - b.left, y: e.clientY - b.top }; }
  function hitStop(x, y, rad) {
    let hit = -1, hd = rad * rad;
    for (let i = 0; i < ED.pts.length; i++) {
      const p = ED.pts[i], dx = X(p.room, p.x) - x, dy = Y(p.room, p.y) - y;
      if (dx * dx + dy * dy < hd) { hd = dx * dx + dy * dy; hit = i; }
    }
    return hit;
  }

  // drag a stop: it keeps the offset from where the finger took it (so it does not jump under the finger),
  // can cross into another room, and on release snaps to the nearest spot the guard can stand on (300 px around; none: back
  // where it was). A room may go over its count for now: it turns red and SEND waits, instead of the stop bouncing back.
  function dragStart(e) {
    if (!ED.on || !canEdit() || ED.drag) return;
    const p = localXY(e);
    const hit = hitStop(p.x, p.y, (e.pointerType === 'mouse' ? 14 : 24) * k);
    if (hit < 0) { if (ED.sel >= 0) { ED.sel = -1; uiDirty = true; } return; }
    if (e.preventDefault) e.preventDefault();
    try { if (el.mapBox.setPointerCapture && e.pointerId !== undefined) el.mapBox.setPointerCapture(e.pointerId); } catch (err) { /* ignore */ }
    const q = ED.pts[hit];
    ED.drag = { i: hit, id: e.pointerId, dx: X(q.room, q.x) - p.x, dy: Y(q.room, q.y) - p.y, sx: p.x, sy: p.y,
      moved: false, was: ED.sel === hit, orig: pt(q.room, q.x, q.y), bad: '', land: null };
    ED.sel = hit;
    uiDirty = true;
  }
  function dragMove(e) {
    const d = ED.drag;
    if (!d || e.pointerId !== d.id) return;
    if (e.preventDefault) e.preventDefault();
    const p = localXY(e);
    if (!d.moved && Math.hypot(p.x - d.sx, p.y - d.sy) < 6) return;
    d.moved = true;
    const tx = p.x + d.dx, ty = p.y + d.dy;
    const room = roomAt(tx, ty) || ED.pts[d.i].room;
    const rx = clamp(Math.round((tx - ORG[room].x) / sc), FOOT_HW, RW - FOOT_HW);
    const ry = clamp(Math.round((ty - ORG[room].y) / sc), WALL_Y + FOOT_HH, RH - FOOT_HH);
    ED.pts[d.i] = pt(room, rx, ry);
    // a room may go over its count for now (shown in red, SEND waits); off the floor it lands on the nearest free spot
    d.land = walkable(room, rx, ry) ? null : snapFar(room, rx, ry);
    d.bad = !walkable(room, rx, ry) && !d.land ? 'BLOCKED' : countIn(room, d.i) >= capOf(room) ? 'FULL' : '';
    uiDirty = true;
  }
  function dragEnd(e, cancel) {
    const d = ED.drag;
    if (!d || e.pointerId !== d.id) return;
    ED.drag = null;
    uiDirty = true;
    if (!d.moved) { if (d.was && !cancel) ED.sel = -1; return; }   // a tap on the selected stop lets it go
    const q = ED.pts[d.i];
    const at = cancel ? null : snapFar(q.room, q.x, q.y);
    if (!at) {
      ED.pts[d.i] = d.orig;
      if (!cancel) toast('NO ROOM TO STAND', 'bad');
      return;
    }
    ED.pts[d.i] = pt(q.room, at[0], at[1]);
    buzz();
  }

  // + ADD STOP: after the selected stop (or the last), in the room of that leg if it has room, on the spot where both new legs
  // are comfortably long enough and the detour is smallest; then it is selected, ready to be dragged
  function addStop() {
    const R = rule(), P = ED.pts, n = P.length;
    if (n >= R.max) { toast('ROUTE FULL', 'bad'); return; }
    const i = ED.sel >= 0 && ED.sel < n ? ED.sel : n - 1;
    const a = n ? P[i] : null, b = n ? P[(i + 1) % n] : null;
    const order = [];
    if (a) order.push(a.room);
    if (b && order.indexOf(b.room) < 0) order.push(b.room);
    const own = order.length;
    for (const r of ROOMS) if (order.indexOf(r) < 0) order.push(r);
    let best = null, bestScore = Infinity, fb = null, fbScore = -1;
    for (let ri = 0; ri < order.length; ri++) {
      if (best && ri >= own) break;            // a spot in the leg's own rooms beats a detour to another room
      const room = order[ri];
      if (countIn(room, -1) >= capOf(room)) continue;
      for (let y = WALL_Y + 60; y <= RH - 60; y += 40) {
        for (let x = 60; x <= RW - 60; x += 40) {
          if (!walkable(room, x, y)) continue;
          const dA = a ? roomDist(a.room, a.x, a.y, room, x, y) : 1e6, dB = b ? roomDist(room, x, y, b.room, b.x, b.y) : 1e6;
          if (!isFinite(dA) || !isFinite(dB)) continue;
          const m = Math.min(dA, dB);
          if (m >= R.dist + 40) { const sc2 = dA + dB + Math.abs(dA - dB) * 0.5; if (sc2 < bestScore) { bestScore = sc2; best = pt(room, x, y); } }
          else if (m > fbScore) { fbScore = m; fb = pt(room, x, y); }
        }
      }
    }
    const q = best || fb;
    if (!q) { toast('EVERY ROOM IS FULL', 'bad'); return; }
    P.splice(i + 1, 0, q);
    ED.sel = i + 1;
    buzz();
    uiDirty = true;
  }
  function removeStop() {
    if (ED.sel < 0 || ED.sel >= ED.pts.length) { toast('TAP A STOP FIRST', 'bad'); return; }
    if (ED.pts.length <= rule().min) { toast('TOO SHORT', 'bad'); return; }
    ED.pts.splice(ED.sel, 1);
    ED.sel = -1;
    buzz();
    uiDirty = true;
  }

  function sendRoute() {
    if (!canEdit()) return;
    const chk = checkRoute(ED.pts);
    if (chk.msg) { toast(chk.msg, 'bad'); return; }
    if (S.phase !== 'LOBBY' && +S.routeCooldown > 0) { toast('COOLDOWN', 'bad'); return; }
    ED.sent = true;
    buzz();
    if (routeStr(ED.pts) === routeStr(defaultRoute())) send('route_reset');
    else send('route', { pts: routeStr(ED.pts) });
  }

  function Track() { this.has = false; this.room = ''; this.fx = this.fy = this.fd = this.tx = this.ty = this.td = this.t0 = this.x = this.y = this.d = 0; }
  Track.prototype.at = function (t) {
    if (!this.has) return;
    const f = clamp((t - this.t0) / net.interval, 0, 1);
    this.x = this.fx + (this.tx - this.fx) * f;
    this.y = this.fy + (this.ty - this.fy) * f;
    this.d = this.fd + angDiff(this.fd, this.td) * f;
  };
  Track.prototype.set = function (room, x, y, d, t) {
    this.at(t);
    if (!this.has || room !== this.room || Math.abs(x - this.x) + Math.abs(y - this.y) > 500) {
      this.fx = x; this.fy = y; this.fd = d;                     // new room or a jump: no sliding
    } else { this.fx = this.x; this.fy = this.y; this.fd = this.d; }
    this.room = room; this.tx = x; this.ty = y; this.td = d; this.t0 = t; this.has = true;
    this.at(t);
  };
  const G = new Track(), T = new Track();
  const ghost = { t: -1e9, room: '', x: 0, y: 0 };   // last thief sighting after it disappears
  const echoes = [];                                  // recent noises, kept faintly after the ring fades
  const noiseSeen = {};

  function onText(txt) {
    let s;
    try { s = JSON.parse(txt); } catch (e) { return; }
    if (s && typeof s === 'object' && s.phase) onState(s);
  }

  function onState(s) {
    const t = now();
    if (net.lastAny) {
      const d = t - net.lastAny;
      if (d > 40 && d < 1200) net.interval += (d - net.interval) * 0.2;
    }
    net.lastAny = t;
    S = s; stateAt = t;

    const g = s.guard;
    if (g && CELL[g.room]) G.set(g.room, +g.x || 0, +g.y || 0, +g.dir || 0, t); else G.has = false;

    const th = s.thief;
    if (th && CELL[th.room]) T.set(th.room, +th.x || 0, +th.y || 0, 0, t);
    else if (T.has) { T.at(t); ghost.t = t; ghost.room = T.room; ghost.x = T.x; ghost.y = T.y; T.has = false; }

    const list = s.noises || [];
    for (const n of list) {
      if (!CELL[n.room]) continue;
      const key = n.room + ':' + n.x + ':' + n.y + ':' + n.r;
      if (!noiseSeen[key]) {
        echoes.push({ room: n.room, x: +n.x, y: +n.y, t: t });
        if (echoes.length > 12) echoes.shift();
      }
      noiseSeen[key] = t;
    }
    for (const key in noiseSeen) if (t - noiseSeen[key] > 3000) delete noiseSeen[key];

    orderedRoom = null;
    if (g && g.ordered && s.orders) {
      for (const o of s.orders) { const r = BY_NAME[String(o).toUpperCase()]; if (r) { orderedRoom = r; break; } }
    }

    if (lastSeq === null) lastSeq = s.msgSeq;
    else if (s.msgSeq !== lastSeq) {
      lastSeq = s.msgSeq;
      if (s.msg) {
        const ok = String(s.msg) === 'OK';
        if (ED.on && ED.sent) { ED.sent = false; if (ok) { stopEdit(); toast('ROUTE SET', 'ok'); } else toast(String(s.msg)); }
        else toast(String(s.msg));
      }
    }

    // our own seat went LOST (e.g. the phone slept): take it back
    if (s.operator === ME && s.link === 3 && GAME[s.phase] && t - lastAutoJoin > 2000) {
      lastAutoJoin = t;
      send('join', null, true);
    }
    uiDirty = true;
  }

  // ------------------------------------------------------------------ network
  const net = { es: null, esAt: 0, firstOpen: 0, lastStream: 0, lastPoll: -1e9, lastPollOk: -1e9, pollBusy: false, lastAny: 0, lastAlive: -1e9, interval: 200 };

  function openStream() {
    closeStream();
    net.esAt = now();
    if (!net.firstOpen) net.firstOpen = net.esAt;
    if (NO_STREAM || typeof EventSource === 'undefined') return;
    let es;
    try { es = new EventSource('/api/stream?id=' + ME); } catch (e) { return; }
    es.onmessage = function (ev) { net.lastStream = now(); onText(ev.data); };
    es.onerror = function () { /* the browser retries; the watchdog re-opens it if it gives up */ };
    net.es = es;
  }
  function closeStream() {
    if (!net.es) return;
    net.es.onmessage = net.es.onerror = null;
    try { net.es.close(); } catch (e) { /* ignore */ }
    net.es = null;
  }

  function poll() {
    net.pollBusy = true;
    net.lastPoll = now();
    const ctl = typeof AbortController !== 'undefined' ? new AbortController() : null;
    const timer = setTimeout(function () { if (ctl) ctl.abort(); }, 2500);
    fetch('/api/state?id=' + ME, { cache: 'no-store', signal: ctl ? ctl.signal : undefined })
      .then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.text(); })
      .then(function (txt) { net.lastPollOk = now(); onText(txt); })
      .catch(function () { /* still down */ })
      .then(function () { clearTimeout(timer); net.pollBusy = false; });
  }

  function watchdog() {
    const t = now();
    // no stream data for 2 s -> poll every 500 ms until the stream is back
    const polling = t - (net.lastStream || net.firstOpen) > 2000;
    if (polling && !net.pollBusy && t - net.lastPoll >= 450) poll();   // 450: lands on every 2nd 250 ms tick = 500 ms
    // the board only counts an open stream as the HQ's ALIVE signal; while polling, say it ourselves
    // (op "alive" is outside §5.2 but NetServer accepts it for exactly this case)
    if (polling && S && S.operator === ME && GAME[S.phase] && t - net.lastAlive >= 1000) {
      net.lastAlive = t;
      send('alive', null, true);
    }
    // keep retrying the stream
    const es = net.es;
    if (!es || es.readyState === 2) { if (t - net.esAt > 3000) openStream(); }
    else if (t - Math.max(net.lastStream, net.esAt) > 6000) openStream();   // looks open but silent
  }

  function send(op, room, quiet) {
    const body = { id: ME, op: op };
    if (room && typeof room === 'object') { for (const key in room) body[key] = room[key]; }
    else if (room) body.room = room;
    return fetch('/api/cmd', {
      method: 'POST', headers: { 'Content-Type': 'text/plain' }, body: JSON.stringify(body), cache: 'no-store'
    }).then(function (r) {
      if (!r.ok) throw new Error('HTTP ' + r.status);
    }).catch(function () { if (!quiet) toast('NO LINK', 'bad'); });
  }

  // ------------------------------------------------------------------ input
  const lastTap = {};
  function debounce(key, ms) {
    const t = now();
    if (lastTap[key] && t - lastTap[key] < ms) return false;
    lastTap[key] = t;
    return true;
  }
  function buzz() { if (navigator.vibrate) { try { navigator.vibrate(12); } catch (e) { /* ignore */ } } }

  function isHq() { return !!(S && S.operator && S.operator === ME && S.link === 2); }

  function onRoomTap(room, e) {
    if (ED.on) return;                                                 // the planner is its own screen: never an order there
    if (!isHq() || !GAME[S.phase] || !debounce('room', 600)) return;   // no double orders from a double tap
    buzz();
    const rb = roomBtn[room].b;
    rb.classList.add('sent');
    setTimeout(function () { rb.classList.remove('sent'); }, 350);
    send('order', room);
  }

  el.jam.addEventListener('click', function () {
    if (!isHq() || !debounce('jam', 500)) return;
    buzz(); send('jam');
  });
  el.ign.addEventListener('click', function () {
    if (!isHq() || !debounce('ign', 500)) return;
    buzz(); send('ignore');
  });
  el.rte.addEventListener('click', function () {
    if (!isHq() || !debounce('rte', 400)) return;
    buzz(); startEdit();
  });
  el.rSend.addEventListener('click', function () { if (debounce('rsend', 600)) sendRoute(); });
  el.rDef.addEventListener('click', function () {
    if (!ED.on) return;
    buzz();
    ED.pts = defaultRoute(); ED.sel = -1; ED.drag = null;
    uiDirty = true;
  });
  el.rAdd.addEventListener('click', function () { if (ED.on && !ED.drag && debounce('radd', 250)) addStop(); });
  el.rDel.addEventListener('click', function () { if (ED.on && !ED.drag && debounce('rdel', 250)) removeStop(); });
  // dragging stops on the plan (pointer events; plain touch events on phones without them)
  if (window.PointerEvent) {
    el.mapBox.addEventListener('pointerdown', dragStart);
    el.mapBox.addEventListener('pointermove', dragMove);
    el.mapBox.addEventListener('pointerup', function (e) { dragEnd(e, false); });
    el.mapBox.addEventListener('pointercancel', function (e) { dragEnd(e, true); });
  } else {
    const touch = function (e, fn, cancel) {
      const tc = e.changedTouches && e.changedTouches[0];
      if (!tc) return;
      const ev = { pointerId: tc.identifier, clientX: tc.clientX, clientY: tc.clientY, pointerType: 'touch',
        preventDefault: function () { if (e.cancelable) e.preventDefault(); } };
      if (fn === dragEnd) dragEnd(ev, cancel); else fn(ev);
    };
    el.mapBox.addEventListener('touchstart', function (e) { touch(e, dragStart); }, { passive: false });
    el.mapBox.addEventListener('touchmove', function (e) { touch(e, dragMove); }, { passive: false });
    el.mapBox.addEventListener('touchend', function (e) { touch(e, dragEnd, false); });
    el.mapBox.addEventListener('touchcancel', function (e) { touch(e, dragEnd, true); });
  }
  el.rBack.addEventListener('click', function () { buzz(); stopEdit(); });
  function doJoin() {
    if (!debounce('join', 800)) return;
    joinBusyUntil = now() + 2500;
    uiDirty = true;
    buzz(); send('join');
  }
  el.join2.addEventListener('click', doJoin);
  el.overlay.addEventListener('click', function (e) {
    let n = e.target;
    while (n && n !== el.overlay && !(n.getAttribute && n.getAttribute('data-act'))) n = n.parentNode;
    if (!n || n === el.overlay) return;
    const act = n.getAttribute('data-act');
    if (act === 'join') doJoin();
    else if (act === 'route') { buzz(); startEdit(); }
    else if (act === 'leave' && debounce('leave', 800)) send('leave');
  });

  // ------------------------------------------------------------------ toast
  let toastUntil = 0;
  const BAD_MSG = { 'NO POWER': 1, 'COOLDOWN': 1, 'NOT NOW': 1, 'NOT HQ': 1, 'TOO SHORT': 1, 'TOO LONG': 1, 'BLOCKED': 1,
    'ROOM FULL': 1, 'TOO CLOSE': 1, 'BAD ROUTE': 1 };
  function toast(text, kind) {
    if (!kind) kind = text === 'OK' ? 'ok' : BAD_MSG[text] ? 'bad' : '';
    el.toast.textContent = text;
    el.toast.className = 'show ' + kind;
    toastUntil = now() + (kind === 'ok' ? 900 : 1700);
  }

  // ------------------------------------------------------------------ HUD / screens
  let uiDirty = true, lastUi = 0, ovKey = null, logKey = '', tickKey = '', cdMax = 1, jamMax = 1, lastMode = '';
  const pageStart = now();

  function fmtTime(ms) {
    const s = Math.max(0, Math.ceil(ms / 1000)), m = Math.floor(s / 60), r = s % 60;
    return m + ':' + (r < 10 ? '0' : '') + r;
  }
  function secs(ms) { return Math.max(0, Math.ceil(ms / 1000)) + 's'; }

  function renderUI(t) {
    const s = S;
    const ph = s ? String(s.phase) : '';
    const inGame = !!(s && GAME[ph]);
    const run = !!(s && RUNNING[ph]);
    const el2 = run ? Math.min(1000, t - stateAt) : 0;      // count down between updates (at most 1 s ahead)
    const hasOp = !!(s && s.operator);
    const mine = hasOp && s.operator === ME;
    const hq = mine && s.link === 2;
    const otherHq = hasOp && !mine && s.link === 2;

    // link indicator
    const live = t - net.lastStream < 2000, polled = t - net.lastPollOk < 2000;
    setClassName(el.link, live ? 'live' : polled ? 'poll' : 'off');
    setText(el.linkTxt, live ? 'LIVE' : polled ? 'POLLING' : 'OFFLINE');
    const role = !inGame ? '' : hq ? 'HQ' : otherHq ? 'WATCHING' : '';
    setText(el.role, role);
    setCls(el.role, 'hidden', !role);
    setCls(el.role, 'hq', role === 'HQ');
    setCls(el.banner, 'hidden', !(s && t - net.lastAny > 2500));

    // controls mode
    if (ED.on && !canEdit()) stopEdit();                       // lost the seat, or the round moved on
    let mode = 'none';
    if (inGame && ph !== 'LOBBY') mode = hq ? 'hq' : otherHq ? 'spect' : 'join';
    if (ED.on) mode = 'route';
    setClassName(el.controls, 'm-' + mode + (mode === 'hq' && ph !== 'PLAYING' ? ' locked' : ''));
    if (mode !== lastMode) { lastMode = mode; layoutDirty = true; }    // the planner's controls are taller: the plan resizes
    // the planner is its own screen: its title, its corner panel, the room buttons off (CSS), no key
    setText(el.brandTitle, ED.on ? 'Patrol Planner' : 'Security HQ');
    setCls(el.mapBox, 'plan', ED.on);
    setCls(el.panel, 'hidden', ED.on);
    setCls(el.planPanel, 'hidden', !ED.on);
    if (mode === 'join') {
      setText(el.join2, t < joinBusyUntil ? 'JOINING...' : 'JOIN AS HQ');
      setCls(el.join2, 'busy', t < joinBusyUntil);
      setText(el.joinNote, s.link === 3 ? 'HQ SIGNAL LOST \u00b7 TAKE OVER THE RADIO' : 'NO HQ ON THE RADIO \u00b7 THE GUARD IS ON HIS OWN');
    }
    let hint = '', warn = false;
    const chk = ED.on ? checkRoute(ED.pts) : null;
    if (mode === 'route') {
      const n = ED.pts.length;
      if (ED.drag && ED.drag.moved) hint = 'Let go to drop it there.';
      else if (chk.over) { hint = NAME[chk.over] + ' HAS ' + chk.count[chk.over] + ' \u00b7 MAX ' + capOf(chk.over) + ' \u00b7 MOVE ONE OUT'; warn = true; }
      else if (chk.close >= 0) { hint = 'STOPS ' + (chk.close + 1) + ' & ' + ((chk.close + 1) % n + 1) + ' TOO CLOSE \u00b7 DRAG ONE AWAY'; warn = true; }
      else if (ED.sel >= 0) hint = 'Drag stop ' + (ED.sel + 1) + ' to move it, or remove it.';
      else hint = 'Drag a stop to move it. Tap one to select it.';
    } else if (mode === 'hq') {
      if (ph === 'PLAYING' && s.routeWait) hint = 'New route starts at his next stop.';
      else if (ph === 'PLAYING') hint = 'Tap a room to send the guard there.';
      else if (ph === 'ESCAPE') { hint = 'THE THIEF IS RUNNING FOR THE EXIT'; warn = true; }
      else if (ph === 'READY') hint = 'Stand by.';
    } else if (mode === 'spect') hint = 'Watching only.';
    setText(el.hint, hint);
    setCls(el.hint, 'warn', warn);

    // panel
    if (s) {
      const esc = ph === 'ESCAPE';
      let left = ph === 'LOBBY' || ph === 'READY' ? (s.timeLimit || s.timeLeft || 0) : (s.timeLeft || 0) - el2;
      if (esc) left = (s.escapeLeft || 0) - el2;
      if (ED.on) {
        const st = ph === 'LOBBY' ? 'BEFORE THE ROUND' : ph === 'PAUSED' ? 'GAME PAUSED' : 'GAME RUNNING \u00b7 ' + fmtTime(left);
        setText(el.planState, st);
        setCls(el.planState, 'live', ph === 'PLAYING');
        const R = rule();
        setText(el.planRules, R.min + '\u2013' + R.max + ' STOPS \u00b7 ' + capOf('corridor') + ' A ROOM \u00b7 ' + capOf('vault') +
          ' IN THE VAULT \u00b7 RED = TOO CLOSE');
      }
      setText(el.timeLbl, esc ? 'ESCAPE' : 'TIME LEFT');
      setText(el.timeVal, fmtTime(left));
      setCls(el.panel, 'esc', esc);
      setCls(el.panel, 'low', run && !esc && left < 30000);

      const sus = clamp(+s.suspicion || 0, 0, 100);
      setText(el.susVal, Math.round(sus) + '%');
      setWidth(el.susBar, sus / 100);
      setCls(el.susBlk, 'mid', sus >= 40 && sus < 70);
      setCls(el.susBlk, 'hi', sus >= 70);

      const pmax = +s.powerMax || 100, pw = clamp(+s.power || 0, 0, pmax);
      setText(el.powVal, Math.round(pw) + '/' + pmax);
      setWidth(el.powBar, pw / pmax);
      const oc = (s.cost && +s.cost.order) || 20;
      const tk = (oc / pmax * 100).toFixed(2) + '%';
      if (tk !== tickKey) { tickKey = tk; el.powBarBox.style.setProperty('--tick', tk); }

      const orders = s.orders || [];
      const lk = orders.join('|');
      if (lk !== logKey) {
        logKey = lk;
        let html = '';
        for (let i = 0; i < orders.length && i < 5; i++) html += '<li>' + esc_(String(orders[i])) + '</li>';
        el.log.innerHTML = html || '<li class="none">No orders yet.</li>';
      }
    }

    // rooms
    const power = s ? +s.power || 0 : 0;
    const oc = (s && s.cost && +s.cost.order) || 20;
    for (const room of ROOMS) {
      const r = roomBtn[room];
      const repLeft = s && s.repeatRoom === room ? (+s.repeatLeft || 0) - el2 : 0;
      const cost = repLeft > 0 ? oc * 2 : oc;
      setText(r.cost, String(cost));
      setCls(r.b, 'hq', hq && inGame && ph !== 'LOBBY' && !ED.on);
      setCls(r.b, 'edit', ED.on);
      if (ED.on) {
        const cap = rule().cap && rule().cap[room] !== undefined ? +rule().cap[room] : 2, have = chk.count[room] || 0;
        setText(r.quota, have + '/' + cap);
        setText(r.qnote, have > cap ? 'OVER' : 'FULL');
        setCls(r.b, 'full', have >= cap);
        setCls(r.b, 'over', have > cap);
      } else { setCls(r.b, 'full', false); setCls(r.b, 'over', false); }
      setCls(r.b, 'repeat', repLeft > 0);
      setCls(r.b, 'poor', power < cost);
      setCls(r.b, 'locked', ph !== 'PLAYING');
      setCls(r.b, 'ordered', !!(s && s.guard && s.guard.ordered && orderedRoom === room));
      setWidth(r.bar, repLeft > 0 ? repLeft / 30000 : 0);
    }

    // JAM / IGNORE
    if (mode === 'hq') {
      const jc = (s.cost && +s.cost.jam) || 35, ic = (s.cost && +s.cost.ignore) || 10;
      const jl = Math.max(0, (+s.jamLeft || 0) - el2), cd = Math.max(0, (+s.jamCooldown || 0) - el2);
      if (jl > jamMax) jamMax = jl;
      if (cd > cdMax) cdMax = cd;
      if (jl <= 0) jamMax = 1;
      if (cd <= 0) cdMax = 1;
      let jcls = 'ctl', jsub = jc + ' PWR', jf = 0;
      if (jl > 0) { jcls += ' active'; jsub = 'JAMMING ' + secs(jl); jf = jl / jamMax; }
      else if (cd > 0) { jcls += ' cool'; jsub = 'READY IN ' + secs(cd); jf = cd / cdMax; }
      else if (power < jc) { jcls += ' poor'; jsub = jc + ' PWR \u00b7 LOW'; }
      setClassName(el.jam, jcls);
      setText(el.jamSub, jsub);
      setWidth(el.jamFill, jf);

      const g = s.guard || {};
      const hot = (+g.icon === 1) && !g.ordered && (g.state === 'INVESTIGATE' || g.state === 'LOOK');
      setClassName(el.ign, 'ctl' + (power < ic ? ' poor' : hot ? ' hot' : ''));
      setText(el.ignSub, power < ic ? ic + ' PWR \u00b7 LOW' : hot ? 'NOISE CHECK \u00b7 ' + ic + ' PWR' : ic + ' PWR');

      const rc = Math.max(0, (+s.routeCooldown || 0) - el2), rmax = +rule().cooldown || 10000;
      setClassName(el.rte, 'ctl' + (rc > 0 ? ' cool' : s.routeWait ? ' wait' : ''));
      setText(el.rteSub, rc > 0 ? 'READY IN ' + secs(rc) : s.routeWait ? 'AT NEXT STOP' : s.routeCustom ? 'YOUR ROUTE' : 'PLAN PATROL');
      setWidth(el.rteFill, rc > 0 ? rc / rmax : 0);
    }
    if (mode === 'route') {
      const rc = ph === 'LOBBY' ? 0 : Math.max(0, (+s.routeCooldown || 0) - el2), n = ED.pts.length;
      let sub = n + (n === 1 ? ' STOP' : ' STOPS'), bad = false;
      if (chk.msg === 'TOO SHORT') { sub = 'NEED ' + rule().min + ' STOPS'; bad = true; }
      else if (chk.over) { sub = NAME[chk.over] + ' ' + chk.count[chk.over] + '/' + capOf(chk.over); bad = true; }
      else if (chk.msg) { sub = chk.msg; bad = true; }
      else if (ph === 'PAUSED') { sub = 'GAME PAUSED'; bad = true; }
      else if (rc > 0) { sub = 'READY IN ' + secs(rc); bad = true; }
      setClassName(el.rSend, 'ctl send' + (bad ? ' poor' : ''));
      setText(el.rSendSub, sub);
      const isDef = routeStr(ED.pts) === routeStr(defaultRoute());
      setCls(el.rDef, 'poor', isDef);
      setText(el.rDefSub, isDef ? 'ALREADY' : 'START OVER');
      const sel = ED.sel >= 0 && ED.sel < n ? ED.sel : -1;
      setCls(el.rAdd, 'poor', n >= rule().max);
      setText(el.rAddSub, n >= rule().max ? 'ROUTE FULL' : sel >= 0 ? 'AFTER STOP ' + (sel + 1) : 'AFTER STOP ' + n);
      setCls(el.rDel, 'poor', sel < 0 || n <= rule().min);
      setText(el.rDelSub, sel < 0 ? 'TAP A STOP' : n <= rule().min ? 'NEED ' + rule().min : 'STOP ' + (sel + 1));
    }

    // toast
    if (toastUntil && t > toastUntil) { toastUntil = 0; el.toast.className = ''; }

    // full-screen cards
    let ov = '';
    if (!s) ov = t - pageStart > 4000 ? 'noboard' : 'connect';
    else if (!inGame) ov = 'title';
    else if (ph === 'LOBBY') ov = hq ? (ED.on ? '' : 'lobbyHq:' + (s.routeCustom ? 'c' : 'd') + currentRoute().length) : otherHq ? 'lobbyTaken' : 'join';
    else if (ph === 'READY') ov = 'ready';
    else if (ph === 'PAUSED') ov = 'paused';
    else if (ph === 'ENDING' || ph === 'RESULT') ov = 'result:' + (s.outcome || '') + ':' + ph;
    if (ov === 'join' && t < joinBusyUntil) ov = 'joining';
    setOverlay(ov);
  }

  function esc_(v) { return v.replace(/[&<>"]/g, function (c) { return c === '&' ? '&amp;' : c === '<' ? '&lt;' : c === '>' ? '&gt;' : '&quot;'; }); }

  // what each order costs, laid out like the board's lobby card (brass diamonds, costs in mono)
  function helpList() {
    const c = (S && S.cost) || {};
    const cost = function (v) { return '<em>' + v + '<small>PWR</small></em>'; };
    return '<ul class="rate">' +
      '<li><i></i><b>TAP A ROOM</b>' + cost(c.order || 20) +
        '<span>The guard goes there and looks around. Twice the cost if you send him to the same room again soon.</span></li>' +
      '<li><i></i><b>JAM</b>' + cost(c.jam || 35) + '<span>Scrambles the vibration on the thief\'s safe for a few seconds.</span></li>' +
      '<li><i></i><b>IGNORE</b>' + cost(c.ignore || 10) + '<span>Calls the guard back when he walks off to check a noise.</span></li>' +
      '<li><i></i><b>ROUTE</b><em>FREE</em><span>Plan his patrol on its own screen: drag the stops, add or remove one. ' +
        '2 a room, 1 in the vault, spaced apart. In play, once every ' + Math.round((+rule().cooldown || 10000) / 1000) + ' s.</span></li>' +
      '<li><i></i><b>POWER</b><span>Refills only while the guard patrols from room to room.</span></li></ul>' +
      '<p class="fog">You never see the thief: only noises, and the moments the guard spots them.</p>';
  }

  const ORN = '<div class="orn"></div>';
  const DIAL = '<div class="dial"><i></i></div>';

  function setOverlay(key) {
    if (key === ovKey) return;
    ovKey = key;
    if (!key) { el.overlay.className = 'hidden'; return; }
    let cls = 'card', html = '', soft = false;
    const parts = key.split(':');
    switch (parts[0]) {
      case 'connect':
        html = DIAL + '<h1>Connecting</h1>' + ORN + '<p class="lead">Looking for the board...</p>';
        break;
      case 'noboard':
        html = DIAL + '<div class="kicker red">NO SIGNAL</div><h1>No board</h1>' + ORN +
          '<p class="lead">Can\'t reach the board. Is this phone on the same Wi-Fi as the board?</p>' +
          '<p class="small">OPEN THE ADDRESS SHOWN ON THE BOARD\'S VERSUS SCREEN</p>';
        break;
      case 'title':
        html = DIAL + '<div class="kicker">SECURITY HQ</div><h1>Standby</h1>' + ORN +
          '<p class="lead">Waiting for the thief to start VERSUS.</p>' +
          '<p class="small">ON THE BOARD: TITLE<i class="dia"></i>VERSUS</p>';
        break;
      case 'join': {
        const min = S && +S.timeLimit > 0 ? Math.round(S.timeLimit / 60000) : 0;
        html = '<div class="kicker">VERSUS</div><h1>Security HQ</h1>' + ORN +
          '<p class="meta">THIEF ON THE BOARD<i>&middot;</i>HQ ON THIS PHONE' + (min ? '<i>&middot;</i>' + min + ' MIN' : '') + '</p>' +
          '<p class="lead">A thief is about to break into the mansion. You run the security radio.</p>' + helpList() +
          '<button class="bigbtn" type="button" data-act="join">JOIN AS HQ</button>';
        break;
      }
      case 'joining':
        html = DIAL + '<h1>Joining</h1>' + ORN + '<p class="lead">Calling the board...</p>';
        break;
      case 'lobbyHq': {
        const custom = parts[1] && parts[1].charAt(0) === 'c', n = parts[1] ? +parts[1].slice(1) : 0;
        html = '<div class="kicker">VERSUS</div><h1>You are HQ</h1>' + ORN +
          '<p class="status"><i></i>CONNECTED</p>' +
          '<p class="lead">Waiting for the thief to press START on the board.</p>' +
          '<button class="bigbtn" type="button" data-act="route">PLAN THE PATROL</button>' +
          '<p class="small route">' + (custom ? 'YOUR ROUTE' : 'STANDARD ROUTE') + '<i class="dia"></i>' + n + ' STOPS</p>' +
          helpList() +
          '<button class="linkbtn" type="button" data-act="leave">LEAVE</button>';
        break;
      }
      case 'lobbyTaken':
        html = '<div class="kicker">LOBBY</div><h1>HQ is taken</h1>' + ORN +
          '<p class="lead">Another phone is on the HQ radio. You can watch the game from here.</p>';
        break;
      case 'ready':
        cls += ' soft'; soft = true;
        html = '<div class="kicker">GET READY</div><p class="lead">The thief is entering the mansion.</p>';
        break;
      case 'paused':
        cls += ' soft'; soft = true;
        html = '<h1>Paused</h1><p class="lead">The thief paused the game.</p>';
        break;
      case 'result': {
        const o = parts[1];
        const hqWin = o === 'CAUGHT' || o === 'TIMEOUT';
        const head = o === 'CLEAR' ? 'THIEF WINS' : hqWin ? 'HQ WINS' : 'GAME OVER';
        const tag = o === 'CLEAR' ? 'CLEAR' : o === 'CAUGHT' ? 'CAUGHT' : o === 'TIMEOUT' ? 'OUT OF TIME' : '';
        const sub = o === 'CAUGHT' ? 'The guard caught the thief.' : o === 'TIMEOUT' ? 'Dawn came. The thief ran out of time.' :
          o === 'CLEAR' ? 'The thief got away with the ledger.' : 'The round is over.';
        cls += o === 'CLEAR' ? ' lose' : hqWin ? ' win' : '';
        html = '<div class="kicker">' + (parts[2] === 'RESULT' ? 'RESULT' : 'ROUND OVER') + '</div>' +
          '<h1 class="res">' + head + '</h1>' + (tag ? '<div class="tag">' + tag + '</div>' : '') + ORN +
          '<p class="line">' + sub + '</p>' +
          '<p class="small">THE NEXT ROUND STARTS FROM THE BOARD</p>';
        break;
      }
      default:
        html = '<h1>' + esc_(key) + '</h1>';
    }
    el.card.className = cls;
    el.card.innerHTML = html;
    el.overlay.className = soft ? 'soft' : '';
  }

  // ------------------------------------------------------------------ live drawing
  function clipRoom(room) {
    ctx.beginPath();
    ctx.rect(X(room, 0), Y(room, WALL_Y), RW * sc, (RH - WALL_Y) * sc);
    ctx.clip();
  }

  // a small tag on the plan: dark plate, coloured hairline, spaced capitals
  function pill(text, x, y, fg, line) {
    const px = 8.6 * k, track = 0.14;
    const w = spacedWidth(ctx, text, px, track) + 9 * k, h = 13 * k;
    ctx.fillStyle = COL.plate;
    ctx.fillRect(x - w / 2, y - h / 2, w, h);
    ctx.strokeStyle = line || fg; ctx.lineWidth = 1;
    ctx.strokeRect(x - w / 2 + 0.5, y - h / 2 + 0.5, w - 1, h - 1);
    spaced(ctx, text, x, y + 0.5, px, fg, 'center', track);
  }

  function draw(t) {
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.drawImage(stat, 0, 0);
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    const s = S;
    if (MAP) drawRoute(ctx);
    if (!s || !MAP || !GAME[s.phase] || s.phase === 'LOBBY') return;
    const run = !!RUNNING[s.phase];

    // the thief is running: the way out flashes red
    if (s.phase === 'ESCAPE' && MAP.exit) {
      const r = rectOf(MAP.exit), p = (t % 1000) / 1000;
      ctx.globalAlpha = 0.45 + 0.55 * Math.abs(Math.cos(p * Math.PI));
      ctx.strokeStyle = COL.alert; ctx.lineWidth = 2;
      ctx.strokeRect(r[0] + 1, r[1] + 1, r[2] - 2, r[3] - 2);
      ctx.globalAlpha = 1;
    }

    // heard noises, kept faintly for a while
    for (let i = echoes.length - 1; i >= 0; i--) {
      const e = echoes[i], age = (t - e.t) / ECHO_MS;
      if (age >= 1) { echoes.splice(i, 1); continue; }
      const x = X(e.room, e.x), y = Y(e.room, e.y);
      ctx.globalAlpha = (1 - age) * 0.6;
      ctx.strokeStyle = COL.noise; ctx.lineWidth = 1;
      ctx.setLineDash([2, 3]);
      ctx.beginPath(); ctx.arc(x, y, 80 * sc, 0, Math.PI * 2); ctx.stroke();
      ctx.setLineDash([]);
      ctx.fillStyle = COL.noise;
      ctx.beginPath(); ctx.arc(x, y, 1.8 * k, 0, Math.PI * 2); ctx.fill();
    }
    ctx.globalAlpha = 1;

    // noise rings: ripples spreading from where it was heard
    const list = s.noises || [];
    for (const n of list) {
      if (!CELL[n.room]) continue;
      const a = Math.min(1, (+n.age || 0) + (run ? (t - stateAt) / NOISE_SHOW_MS : 0));
      if (a >= 1) continue;
      const x = X(n.room, +n.x), y = Y(n.room, +n.y), R = (+n.r || 300) * sc;
      ctx.save();
      clipRoom(n.room);
      ctx.globalAlpha = 1 - a;
      ctx.fillStyle = 'rgba(234,228,214,0.07)';
      ctx.beginPath(); ctx.arc(x, y, R, 0, Math.PI * 2); ctx.fill();
      ctx.strokeStyle = COL.noise;
      const e1 = 1 - (1 - a) * (1 - a);
      ctx.lineWidth = 1.8 * k;
      ctx.beginPath(); ctx.arc(x, y, R * (0.2 + 0.8 * e1), 0, Math.PI * 2); ctx.stroke();
      ctx.lineWidth = 1 * k;
      ctx.beginPath(); ctx.arc(x, y, R * (0.1 + 0.6 * e1), 0, Math.PI * 2); ctx.stroke();
      ctx.restore();
    }
    ctx.globalAlpha = 1;

    // last thief sighting
    if (!T.has && t - ghost.t < GHOST_MS && CELL[ghost.room]) {
      const f = 1 - (t - ghost.t) / GHOST_MS;
      const x = X(ghost.room, ghost.x), y = Y(ghost.room, ghost.y), r = 5.5 * k;
      ctx.globalAlpha = f * 0.85;
      ctx.strokeStyle = COL.thief; ctx.lineWidth = 1.5;
      ctx.beginPath(); ctx.moveTo(x - r, y - r); ctx.lineTo(x + r, y + r); ctx.moveTo(x + r, y - r); ctx.lineTo(x - r, y + r); ctx.stroke();
      pill('LAST SEEN', x, y - 14 * k, '#f1b5a8', COL.thief);
      ctx.globalAlpha = 1;
    }

    // guard: a brass figure with his flashlight beam
    const gs = s.guard;
    if (G.has && gs) {
      G.at(t);
      const x = X(G.room, G.x), y = Y(G.room, G.y);
      const icon = +gs.icon || 0;
      const v = s.view || {};
      const dist = (+v.dist || 380) * sc, half = (+v.angle || 70) / 2;
      const tone = icon === 2 ? COL.alert : COL.guard;
      ctx.save();
      clipRoom(G.room);
      ctx.beginPath();
      ctx.moveTo(x, y);
      ctx.arc(x, y, dist, (G.d - half) * D2R, (G.d + half) * D2R);
      ctx.closePath();
      const beam = ctx.createRadialGradient(x, y, 0, x, y, dist);
      const c0 = icon === 2 ? '224,83,60' : icon === 1 ? '212,168,90' : '240,224,186';
      beam.addColorStop(0, 'rgba(' + c0 + ',' + (icon ? 0.5 : 0.4) + ')');
      beam.addColorStop(0.7, 'rgba(' + c0 + ',' + (icon ? 0.2 : 0.14) + ')');
      beam.addColorStop(1, 'rgba(' + c0 + ',0.03)');
      ctx.fillStyle = beam;
      ctx.fill();
      ctx.strokeStyle = 'rgba(' + c0 + ',0.45)';
      ctx.lineWidth = 0.8;
      ctx.stroke();
      ctx.restore();

      if (gs.ordered) {                       // following an HQ order: a turning radio ring
        ctx.strokeStyle = COL.order; ctx.lineWidth = 1.5;
        ctx.setLineDash([3 * k, 2.5 * k]);
        ctx.lineDashOffset = -t / 50;
        ctx.beginPath(); ctx.arc(x, y, 10.5 * k, 0, Math.PI * 2); ctx.stroke();
        ctx.setLineDash([]); ctx.lineDashOffset = 0;
      }
      // body + facing nub
      const r = 5.5 * k, a = G.d * D2R;
      ctx.fillStyle = tone;
      ctx.beginPath();
      ctx.moveTo(x + Math.cos(a) * (r + 5 * k), y + Math.sin(a) * (r + 5 * k));
      ctx.lineTo(x + Math.cos(a + 0.9) * r, y + Math.sin(a + 0.9) * r);
      ctx.lineTo(x + Math.cos(a - 0.9) * r, y + Math.sin(a - 0.9) * r);
      ctx.closePath(); ctx.fill();
      ctx.beginPath(); ctx.arc(x, y, r, 0, Math.PI * 2); ctx.fill();
      ctx.strokeStyle = COL.bg; ctx.lineWidth = 1.5; ctx.stroke();
      ctx.fillStyle = COL.bg;                 // a dark cap so he reads as a figure, not a dot
      ctx.beginPath(); ctx.arc(x, y, r * 0.38, 0, Math.PI * 2); ctx.fill();
      // ? / ! bubble
      if (icon === 1 || icon === 2) {
        const by = y - 17 * k, br = 6.5 * k;
        ctx.fillStyle = icon === 2 ? COL.alert : COL.guard;
        ctx.beginPath(); ctx.arc(x, by, br, 0, Math.PI * 2); ctx.fill();
        ctx.strokeStyle = COL.bg; ctx.lineWidth = 1.2; ctx.stroke();
        ctx.font = '600 ' + (11 * k).toFixed(1) + 'px ' + COND;
        ctx.textAlign = 'center'; ctx.textBaseline = 'middle';
        ctx.fillStyle = COL.dark;
        ctx.fillText(icon === 2 ? '!' : '?', x, by + 0.5);
      }
      // what he is doing
      const st = gs.ordered ? 'ON ORDER' : gs.state && gs.state !== 'PATROL' ? String(gs.state) : '';
      if (st) pill(st, x, y + 16 * k, gs.ordered ? COL.order : tone);
    }

    // thief (only while revealed): the board's diamond, in red
    if (T.has && s.thief) {
      T.at(t);
      const x = X(T.room, T.x), y = Y(T.room, T.y), r = 6 * k;
      const p = (t % 900) / 900;
      ctx.strokeStyle = COL.thief; ctx.lineWidth = 1.5;
      ctx.globalAlpha = 1 - p;
      ctx.beginPath(); ctx.arc(x, y, r + p * 16 * k, 0, Math.PI * 2); ctx.stroke();
      ctx.globalAlpha = 1;
      ctx.fillStyle = COL.thief;
      ctx.beginPath(); ctx.moveTo(x, y - r); ctx.lineTo(x + r, y); ctx.lineTo(x, y + r); ctx.lineTo(x - r, y); ctx.closePath(); ctx.fill();
      ctx.strokeStyle = COL.text; ctx.lineWidth = 1; ctx.stroke();
      let py = y - 16 * k;                    // keep the tag clear of the guard's ? / ! bubble
      if (G.has && G.room === T.room) {
        const gx = X(G.room, G.x), gy = Y(G.room, G.y);
        if (Math.abs(gx - x) < 34 * k && Math.abs(gy - 17 * k - py) < 13 * k) py = Math.min(py, gy - 33 * k);
      }
      pill('THIEF \u00b7 ' + String(s.thief.why || ''), x, py, '#ffd9d0', COL.thief);
    }
  }

  // ------------------------------------------------------------------ main loop
  let drawnGen = -1, drewLive = false, drawnRoute = '';
  function frame() {
    requestAnimationFrame(frame);
    const t = now();
    if (layoutDirty) layout();
    if (uiDirty || t - lastUi > 100) { uiDirty = false; lastUi = t; renderUI(t); }
    // redraw the plan only while something on it moves (or once after it changed); not under a full card
    if (el.overlay.className === '') drawnGen = -1;
    else {
      const live = !!(S && MAP && GAME[S.phase] && S.phase !== 'LOBBY');
      const rk = MAP ? (ED.on ? 'e' + routeStr(ED.pts) + '|' + ED.sel + '|' + (ED.drag ? (ED.drag.moved ? 'm' : 'd') + ED.drag.bad : '')
        : routeStr(currentRoute())) : '';
      if (live || drewLive || drawnGen !== staticGen || rk !== drawnRoute) { draw(t); drawnGen = staticGen; drewLive = live; drawnRoute = rk; }
    }
  }

  window.addEventListener('resize', function () { layoutDirty = true; });
  window.addEventListener('orientationchange', function () { layoutDirty = true; });
  document.addEventListener('visibilitychange', function () {
    if (document.visibilityState === 'visible' && now() - net.lastStream > 2000) { openStream(); poll(); }
  });
  window.addEventListener('pageshow', function (e) { if (e.persisted) { openStream(); poll(); } });

  // canvas text does not wait for web fonts: draw the plan again once the board's fonts are in
  if (document.fonts && document.fonts.load) {
    const again = function () { layoutDirty = true; };
    document.fonts.load('600 10px "Barlow Condensed"').then(again, function () { /* fallback font stays */ });
    document.fonts.load('500 10px "IBM Plex Mono"').then(again, function () { /* fallback font stays */ });
    if (document.fonts.addEventListener) document.fonts.addEventListener('loadingdone', again);
  }

  makeRoomButtons();
  loadMap();
  openStream();
  setInterval(watchdog, 250);
  requestAnimationFrame(frame);
})();
