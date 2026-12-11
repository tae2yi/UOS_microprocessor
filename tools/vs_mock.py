#!/usr/bin/env python3
"""Fake Silent Dial board for developing the HQ phone page (docs/multiplayer.md §5, §7). Stdlib only.

    py tools/vs_mock.py [--port 8080] [--host 0.0.0.0] [--time 180] [--escape-chance 0.5] [--seed N]

Then open http://localhost:8080 (or one of the printed LAN addresses on a phone on the same Wi-Fi).

Serves, like the board will:
  GET  /                  app/web/index.html          GET /<file>  app/web/ (html, js, css, png, svg, json only)
  GET  /map/objects.csv   art/map/objects.csv         GET /map/rooms.csv
  GET  /font/<name>.ttf   app/fonts/ (the game's fonts; the board serves them from assets/font/)
  GET  /api/state?id=N    one state JSON (§5.3)
  GET  /api/stream?id=N   Server-Sent Events, "data: <state JSON>" every 200 ms
  POST /api/cmd           text/plain body {"id":N,"op":"join|order|jam|ignore|leave|route|route_reset","room":"...",
                          "pts":"corridor:400:620,workroom:450:640"} -> 204;
                          the result comes back as msg/msgSeq (OK, NO POWER, COOLDOWN, NOT NOW, NOT HQ,
                          route: TOO SHORT, TOO LONG, BLOCKED, ROOM FULL, TOO CLOSE, BAD ROUTE);
                          op "alive" = liveness only (what a phone stuck on polling sends, as NetServer allows)

Small simulation: the guard walks p1..p6 through the doors at 120 px/s, power +20 when it patrols into a new
room, orders send it to the room's order point (§4.2) to look around and go back to patrolling, HQ's own patrol
route (§4.7: set in the lobby, or in play from the guard's next point with a cooldown), jam cooldown,
ignore, a hidden thief that makes noise rings, gets seen now and then, and sometimes runs the ESCAPE.
LOBBY -(join)-> 3 s -> READY 3 s -> PLAYING -> ENDING 3 s -> RESULT 8 s -> LOBBY (and again).
The operator turns LOST after 3 s without a signal (open stream or any command, incl. "alive") and must join again.

Mock-only shortcuts (GET, plain-text answer) to reach the screens quickly:
  /mock/start   skip the lobby wait          /mock/pause   PLAYING <-> PAUSED
  /mock/escape  thief opens the safe, ESCAPE /mock/end?outcome=CLEAR|CAUGHT|TIMEOUT
  /mock/lobby   /mock/title                  /mock/drop    operator link -> LOST
  /mock/noise   noise next to the guard      /mock/seen    thief steps into the guard's view
  /mock/time?s=10  set the time left
  (--lobby-wait 9999 keeps the lobby open to try the route editor; /mock/start then starts the round)
Page test switches (work on the board too): /?id=N acts as another phone (e.g. a spectator in a second tab),
/?poll=1 skips the stream and only polls /api/state.
"""
import argparse
import csv
import json
import math
import os
import random
import socket
import sys
import threading
import time
import traceback
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, unquote, urlsplit

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
WEB = os.path.join(ROOT, 'app', 'web')
MAPDIR = os.path.join(ROOT, 'art', 'map')
FONTDIR = os.path.join(ROOT, 'app', 'fonts')

MIME = {
    '.html': 'text/html; charset=utf-8', '.js': 'application/javascript; charset=utf-8',
    '.css': 'text/css; charset=utf-8', '.png': 'image/png', '.svg': 'image/svg+xml',
    '.json': 'application/json; charset=utf-8',
}

# docs/multiplayer.md §4.1 (provisional) and GameConfig
POWER_START, POWER_MAX, PUNCH_POWER = 40, 100, 20
ORDER_COST, REPEAT_MS = 20, 30000
JAM_COST, JAM_MS, JAM_COOLDOWN_MS = 35, 5000, 20000
IGNORE_COST, NOISE_BLUR_PX, LINK_TIMEOUT_MS = 10, 80, 3000
NOISE_SHOW_MS, LOOK_MS = 900, 3000
GUARD_SPEED, CHASE_SPEED, ESCAPE_CHASE_SPEED = 120, 200, 110
VIEW_DIST, VIEW_ANGLE, NEAR_PX, CATCH_PX = 380, 70, 70, 60
ESCAPE_SEC, ORDER_LOG = 40, 5
ROOMS = ('corridor', 'workroom', 'storage', 'vault')           # VsState.ROOMS
ROUTE_CAP = {'corridor': 2, 'workroom': 2, 'storage': 2, 'vault': 1}
ROUTE_MIN, ROUTE_MAX, ROUTE_MIN_PX, ROUTE_COOLDOWN_MS = 2, 7, 350, 10000
ROOM_HOP_PX, FOOT_HW, FOOT_HH = 500, 20, 10
ORDER_POINT = {'corridor': ('corridor', 400, 740), 'workroom': ('workroom', 450, 640),
               'storage': ('storage', 300, 720), 'vault': ('vault', 400, 440)}
VAULT_SHUT_POINT = ('storage', 400, 330)      # vault order while the keypad door is shut
EXIT_POINT = ('corridor', 400, 1235)
STOP = threading.Event()


# ---------------------------------------------------------------------------------------------- map
class Obj:
    def __init__(self, row):
        self.id, self.kind, self.room = row['id'], row['kind'], row['room']
        num = lambda k: float(row.get(k) or 0)
        self.x, self.y, self.w, self.h = num('x'), num('y'), num('w'), num('h')
        self.order = int(row.get('order') or 0)
        self.sight = row.get('blocks_sight') == '1'
        self.move = row.get('blocks_move') == '1'
        self.target = row.get('target') or ''
        self.to = self.target.split(':')[0] if self.target else ''
        self.cx, self.cy = self.x + self.w / 2, self.y + self.h / 2


class MapData:
    def __init__(self, path):
        with open(path, encoding='utf-8-sig', newline='') as f:
            self.objs = [Obj(r) for r in csv.DictReader(f) if r.get('id')]
        self.by_id = {o.id: o for o in self.objs}
        self.patrol = sorted((o for o in self.objs if o.kind == 'patrol'), key=lambda o: o.order)
        self.doors = [o for o in self.objs if o.kind in ('door', 'keypad_door') and o.target]
        self.rooms = sorted({o.room for o in self.objs})
        self.blockers = {}  # room -> rects that block the guard's view (walls, tall furniture)
        for o in self.objs:
            if o.sight and o.kind != 'keypad_door' and o.w > 0 and o.h > 0:
                self.blockers.setdefault(o.room, []).append((o.x, o.y, o.x + o.w, o.y + o.h))
        self.spots = []   # places the hidden thief likes to visit
        for o in self.objs:
            if o.kind.startswith('inspect') or o.kind in ('safe_small', 'safe_main', 'hide'):
                self.spots.append((o.room, min(max(o.cx, 60), 740), min(o.y + o.h + 45, 1200)))
            elif o.kind == 'patrol':
                self.spots.append((o.room, o.x, o.y))

    def arrival(self, door):
        return self.by_id[door.target.split(':')[1]]

    def door_path(self, a, b):
        """Doors on the shortest room path a -> b, keypad doors included (like MapData.doorPath(.., true))."""
        prev = {a: None}
        queue = [a]
        while queue:
            r = queue.pop(0)
            if r == b:
                break
            for d in self.doors:
                if d.room == r and d.to not in prev:
                    prev[d.to] = (r, d)
                    queue.append(d.to)
        if b not in prev:
            return None
        out, r = [], b
        while r != a:
            out.insert(0, prev[r][1])
            r = prev[r][0]
        return out

    def room_distance(self, ra, ax, ay, rb, bx, by):
        """MapData.roomDistance."""
        if ra == rb:
            return math.hypot(ax - bx, ay - by)
        path = self.door_path(ra, rb)
        if not path:
            return float('inf')
        first, last = path[0], self.arrival(path[-1])
        return math.hypot(ax - first.cx, ay - first.cy) + ROOM_HOP_PX * (len(path) - 1) + math.hypot(last.x - bx, last.y - by)

    def walkable(self, room, x, y):
        """NavGrid.free with the keypad door shut."""
        l, t, r, b = x - FOOT_HW, y - FOOT_HH, x + FOOT_HW, y + FOOT_HH
        if l < 0 or t < 0 or r > 800 or b > 1280:
            return False
        for o in self.objs:
            if o.room == room and o.move and (o.w or o.h) and l < o.x + o.w and r > o.x and t < o.y + o.h and b > o.y:
                return False
        return True


    def clear_view(self, room, x0, y0, x1, y1):
        """True if the segment does not cross a sight blocker (Liang-Barsky against each rect)."""
        dx, dy = x1 - x0, y1 - y0
        for (ax, ay, bx, by) in self.blockers.get(room, ()):
            t0, t1, hit = 0.0, 1.0, True
            for p, q in ((-dx, x0 - ax), (dx, bx - x0), (-dy, y0 - ay), (dy, by - y0)):
                if p == 0:
                    if q < 0:
                        hit = False
                        break
                    continue
                t = q / p
                if p < 0:
                    t0 = max(t0, t)
                else:
                    t1 = min(t1, t)
                if t0 > t1:
                    hit = False
                    break
            if hit:
                return False
        return True

    def next_door(self, room, goal, keypad_open):
        """First door on the shortest room path from room to goal (None if unreachable)."""
        prev = {room: None}
        queue = [room]
        while queue:
            r = queue.pop(0)
            if r == goal:
                break
            for d in self.doors:
                if d.room == r and d.to not in prev and (keypad_open or d.kind != 'keypad_door'):
                    prev[d.to] = (r, d)
                    queue.append(d.to)
        if goal not in prev or goal == room:
            return None
        step = goal
        while prev[step][0] != room:
            step = prev[step][0]
        return prev[step][1]


class Pt:
    """A route point (room, x, y), like MapData.Obj.point."""
    def __init__(self, room, x, y):
        self.room, self.x, self.y = room, float(x), float(y)


def parse_route(text):
    """VsRoute.parse: "corridor:400:620,workroom:450:640" -> [Pt] ([] if empty), None if unreadable."""
    text = (text or '').strip() if isinstance(text, str) else None
    if text is None:
        return None
    if not text:
        return []
    items = text.split(',')
    if len(items) > 15:
        return None
    out = []
    for it in items:
        f = [v.strip() for v in it.split(':')]
        if len(f) != 3 or f[0].lower() not in ROOMS:
            return None
        try:
            x, y = int(f[1]), int(f[2])
        except ValueError:
            return None
        if not (0 <= x <= 800 and 0 <= y <= 1280):
            return None
        out.append(Pt(f[0].lower(), x, y))
    return out


def check_route(m, pts):
    """VsRoute.check: None if fine, else the board's answer."""
    n = len(pts)
    if n < ROUTE_MIN:
        return 'TOO SHORT'
    if n > ROUTE_MAX:
        return 'TOO LONG'
    per = {}
    for p in pts:
        if not m.walkable(p.room, p.x, p.y):
            return 'BLOCKED'
        per[p.room] = per.get(p.room, 0) + 1
        if per[p.room] > ROUTE_CAP[p.room]:
            return 'ROOM FULL'
    for i in range(n):
        a, b = pts[i], pts[(i + 1) % n]
        if m.room_distance(a.room, a.x, a.y, b.room, b.x, b.y) < ROUTE_MIN_PX:
            return 'TOO CLOSE'
    return None


class Mover:
    def __init__(self, room, x, y):
        self.room, self.x, self.y, self.dir = room, float(x), float(y), 90.0

    def step_to(self, m, room, gx, gy, speed, dt, keypad_open):
        """Walk towards (room, gx, gy), through doors if needed. True when there."""
        if self.room != room:
            door = m.next_door(self.room, room, keypad_open)
            if door is None:
                return True                       # cannot get there (shut keypad door): give up
            if self._move(door.cx, door.cy, speed * dt):
                a = m.arrival(door)
                self.room, self.x, self.y = a.room, a.x, a.y
            return False
        return self._move(gx, gy, speed * dt)

    def _move(self, tx, ty, d):
        dx, dy = tx - self.x, ty - self.y
        dist = math.hypot(dx, dy)
        if dist <= max(d, 0.5):
            self.x, self.y = float(tx), float(ty)
            return True
        self.x += dx / dist * d
        self.y += dy / dist * d
        self.dir = math.degrees(math.atan2(dy, dx)) % 360
        return False


class Guard(Mover):
    def __init__(self, room, x, y):
        super().__init__(room, x, y)
        self.state, self.wp = 'PATROL', 0
        self.goal = (room, x, y)
        self.ordered = self.heard = self.seeing = False
        self.look_start = self.look_until = 0.0
        self.look_base = 90.0
        self.last = (room, x, y)

    def icon(self):
        if self.seeing or self.state == 'CHASE':
            return 2
        return 1 if self.heard and self.state in ('INVESTIGATE', 'LOOK') else 0


# ---------------------------------------------------------------------------------------------- simulation
class Sim:
    def __init__(self, m, args):
        self.m, self.args = m, args
        self.rng = random.Random(args.seed)
        self.lock = threading.RLock()
        self.phase = 'TITLE' if args.start == 'title' else 'LOBBY'
        self.operator, self.link = 0, 1
        self.signal = {}        # client id -> last signal (monotonic s)
        self.msg, self.msg_to, self.msg_seq = None, 0, 0   # last answer, only shown to msg_to; seq is shared (like VsState)
        self.outcome = None
        self.start_at = None
        self.until = 0.0
        self.paused_from = 'PLAYING'
        self.route = None       # HQ's patrol route (None = the map's p1..p6); kept from the lobby into the round
        self.reset_round()

    # -- round
    def reset_round(self):
        a, rng, m = self.args, self.rng, self.m
        self.gt = 0.0                                   # game clock (ms), frozen while paused
        self.time_limit = a.time * 1000
        self.time_left = float(self.time_limit)
        self.escape_left = self.escape_from = 0.0
        self.suspicion = 0.0
        self.power = POWER_START
        self.repeat_room, self.repeat_until = None, 0.0
        self.jam_until = self.jam_cd_until = 0.0
        self.orders, self.noises = [], []
        self.last_punch = None
        self.walk = self.route or m.patrol            # the route the guard walks now
        self.route_next = None                        # changed in play: taken at the guard's next point
        self.route_at = -1e12                         # game ms of the last change in play (cooldown)
        start = m.by_id.get('guard_start') or m.patrol[0]
        self.guard = Guard(start.room, start.x, start.y)
        p = m.by_id.get('player_start')
        self.thief = Mover(p.room if p else 'corridor', p.x if p else 400, p.y if p else 1150)
        self.reveal = None
        self.t_goal, self.t_wait_until, self.t_noise_at, self.t_flee, self.t_flee_door = None, 1500.0, 4000.0, False, None
        self.t_hidden_until = 0.0
        self.light_next, self.light_until = 10000.0, 0.0
        self.thief_out = False
        self.keypad_open = False
        self.keypad_at = rng.uniform(0.25, 0.5) * self.time_limit
        self.escape_at = rng.uniform(0.5, 0.85) * self.time_limit if rng.random() < a.escape_chance else None

    # -- signals, commands
    def touch(self, cid):
        if cid > 0:
            with self.lock:
                self.signal[cid] = time.monotonic()

    def _msg(self, cid, text):
        self.msg, self.msg_to, self.msg_seq = text, cid, self.msg_seq + 1
        return text

    def _log(self, item):
        self.orders.insert(0, item)
        del self.orders[ORDER_LOG:]

    def _route(self, cid, pts):
        """§4.7: in the lobby any time, in PLAYING once per ROUTE_COOLDOWN_MS from the guard's next point. Free."""
        if self.phase not in ('LOBBY', 'PLAYING'):
            return self._msg(cid, 'NOT NOW')
        if self.phase == 'PLAYING' and self.gt - self.route_at < ROUTE_COOLDOWN_MS:
            return self._msg(cid, 'COOLDOWN')
        if pts is not None:
            err = check_route(self.m, pts)
            if err:
                return self._msg(cid, err)
        self.route = pts
        if self.phase == 'PLAYING':
            self.route_next, self.route_at = pts or self.m.patrol, self.gt
            self._log('ROUTE')
        else:
            self.walk = pts or self.m.patrol
        return self._msg(cid, 'OK')

    def _take_route(self, g):
        """The guard reached his point: walk the new route from its nearest point (MapGuard.takeNextRoute)."""
        self.walk, self.route_next = self.route_next, None
        d = [self.m.room_distance(g.room, g.x, g.y, p.room, p.x, p.y) for p in self.walk]
        g.wp = d.index(min(d))
        if min(d) < 1:
            g.wp = (g.wp + 1) % len(self.walk)

    def command(self, cid, op, room, pts=None):
        with self.lock:
            self.signal[cid] = time.monotonic()
            if op == 'alive':                # outside §5.2, accepted by NetServer: liveness only, no answer
                return None
            if op == 'join':
                if not self.operator or self.link == 3 or self.operator == cid:
                    self.operator, self.link = cid, 2
                    return self._msg(cid, 'OK')
                return self._msg(cid, 'NOT HQ')
            if op == 'leave':
                if cid == self.operator:
                    self.operator, self.link, self.start_at = 0, 1, None
                    return self._msg(cid, 'OK')
                return self._msg(cid, 'NOT HQ')
            if cid != self.operator or self.link != 2:
                return self._msg(cid, 'NOT HQ')
            if op == 'route':
                parsed = parse_route(pts)
                return self._msg(cid, 'BAD ROUTE') if parsed is None else self._route(cid, parsed)
            if op == 'route_reset':
                return self._route(cid, None)
            if self.phase != 'PLAYING':
                return self._msg(cid, 'NOT NOW')
            g = self.guard
            if op == 'order':
                r = str(room or '').lower()
                if r not in ORDER_POINT or g.state == 'CHASE':
                    return self._msg(cid, 'NOT NOW')
                cost = ORDER_COST * (2 if r == self.repeat_room and self.gt < self.repeat_until else 1)
                if self.power < cost:
                    return self._msg(cid, 'NO POWER')
                self.power -= cost
                self.repeat_room, self.repeat_until = r, self.gt + REPEAT_MS
                g.goal = VAULT_SHUT_POINT if r == 'vault' and not self.keypad_open else ORDER_POINT[r]
                g.state, g.ordered, g.heard = 'INVESTIGATE', True, False
                self._log(r.upper())
                return self._msg(cid, 'OK')
            if op == 'jam':
                if self.gt < self.jam_cd_until:
                    return self._msg(cid, 'COOLDOWN')
                if self.power < JAM_COST:
                    return self._msg(cid, 'NO POWER')
                self.power -= JAM_COST
                self.jam_until, self.jam_cd_until = self.gt + JAM_MS, self.gt + JAM_COOLDOWN_MS
                self._log('JAM')
                return self._msg(cid, 'OK')
            if op == 'ignore':
                if not (g.heard and not g.ordered and not g.seeing and g.state in ('INVESTIGATE', 'LOOK')):
                    return self._msg(cid, 'NOT NOW')
                if self.power < IGNORE_COST:
                    return self._msg(cid, 'NO POWER')
                self.power -= IGNORE_COST
                g.state, g.heard = 'RETURN', False
                self._log('IGNORE')
                return self._msg(cid, 'OK')
            return self._msg(cid, 'NOT NOW')

    # -- clock
    def tick(self, dt):
        now = time.monotonic()
        with self.lock:
            if self.operator and self.link == 2 and now - self.signal.get(self.operator, 0) > LINK_TIMEOUT_MS / 1000:
                self.link = 3
                print('operator %d LOST (no signal for %d ms)' % (self.operator, LINK_TIMEOUT_MS), flush=True)
            if not self.operator:
                self.link = 1
            ph = self.phase
            if ph == 'LOBBY':
                if self.operator and self.link == 2:
                    if self.start_at is None:
                        self.start_at = now + self.args.lobby_wait
                    elif now >= self.start_at:
                        self.reset_round()
                        self.phase, self.until, self.start_at = 'READY', now + 3, None
                else:
                    self.start_at = None
            elif ph == 'READY':
                if now >= self.until:
                    self.phase = 'PLAYING'
            elif ph in ('PLAYING', 'ESCAPE'):
                self._play(dt)
            elif ph == 'ENDING':
                if now >= self.until:
                    self.phase, self.until = 'RESULT', now + 8
            elif ph == 'RESULT':
                if now >= self.until:
                    self.phase, self.outcome, self.start_at = 'LOBBY', None, None

    def _finish(self, outcome):
        self.outcome, self.phase, self.until = outcome, 'ENDING', time.monotonic() + 3
        print('round over: %s' % outcome, flush=True)

    def _play(self, dt):
        ms = dt * 1000.0
        self.gt += ms
        esc = self.phase == 'ESCAPE'
        if esc:
            self.escape_left -= ms
        else:
            self.time_left -= ms
        if not self.keypad_open and self.gt >= self.keypad_at:
            self.keypad_open = True
        if not esc and self.escape_at is not None and self.gt >= self.escape_at:
            self._start_escape()
            esc = True
        self.noises = [n for n in self.noises if self.gt - n['t0'] < NOISE_SHOW_MS]
        self.suspicion = max(0.0, self.suspicion - 0.4 * dt)
        self._thief(dt)
        self._guard(dt)
        g, th = self.guard, self.thief
        near = g.room == th.room and math.hypot(g.x - th.x, g.y - th.y) < CATCH_PX
        if near and esc:                      # while PLAYING only suspicion (6/s while seen) catches: rounds last longer
            self._finish('CAUGHT')
        elif not esc and self.suspicion >= 100:
            self.suspicion = 100
            self._finish('CAUGHT')
        elif esc and self.thief_out:
            self._finish('CLEAR')
        elif esc and self.escape_left <= 0:
            self.escape_left = 0
            self._finish('TIMEOUT')
        elif not esc and self.time_left <= 0:
            self.time_left = 0
            self._finish('TIMEOUT')

    def _start_escape(self):
        self.escape_at, self.keypad_open = None, True
        th = self.thief
        th.room, th.x, th.y = 'vault', 400.0, 430.0
        self.phase, self.escape_left, self.reveal, self.escape_from = 'ESCAPE', ESCAPE_SEC * 1000.0, 'ESCAPE', self.gt
        print('thief opened the main safe: ESCAPE', flush=True)

    # -- noise
    def _noise(self, room, x, y, r):
        a, d = self.rng.uniform(0, 2 * math.pi), self.rng.uniform(0, NOISE_BLUR_PX)
        bx = min(770, max(30, x + math.cos(a) * d))
        by = min(1250, max(270, y + math.sin(a) * d))
        self.noises.append({'room': room, 'x': int(bx), 'y': int(by), 'r': int(r), 't0': self.gt})
        self._hear(room, x, y, r)

    def _hear(self, room, x, y, r, sus=None):
        g = self.guard
        if g.room != room or g.state == 'CHASE' or g.ordered or math.hypot(g.x - x, g.y - y) > r:
            return
        g.state, g.heard, g.goal = 'INVESTIGATE', True, (room, x, y)
        self.suspicion = min(100.0, self.suspicion + (r / 100.0 if sus is None else sus))

    def _sees(self):
        g, th = self.guard, self.thief
        if g.room != th.room:
            return False
        dx, dy = th.x - g.x, th.y - g.y
        d = math.hypot(dx, dy)
        if d < NEAR_PX:
            return True
        if d > VIEW_DIST:
            return False
        diff = abs((math.degrees(math.atan2(dy, dx)) - g.dir + 540) % 360 - 180)
        return diff <= VIEW_ANGLE / 2 and self.m.clear_view(g.room, g.x, g.y, th.x, th.y)

    # -- hidden thief
    def _thief(self, dt):
        th, g, m, rng = self.thief, self.guard, self.m, self.rng
        if self.phase == 'ESCAPE':
            self.reveal = 'ESCAPE'
            if th.step_to(m, EXIT_POINT[0], EXIT_POINT[1], EXIT_POINT[2], 160, dt, True):
                self.thief_out = True
            return
        if self.gt >= self.t_hidden_until and self._sees():
            self.reveal, self.t_flee = 'SEEN', True
            self.suspicion = min(100.0, self.suspicion + 6 * dt)
        elif self.gt < self.light_until:
            self.reveal = 'LIGHT'
        else:
            self.reveal = None
            if g.room == th.room and self.gt >= self.light_next:     # the guard notices the flashlight
                self.light_next = self.gt + rng.uniform(8000, 20000)
                if rng.random() < 0.5:
                    self.light_until = self.gt + 1500
                    self.reveal = 'LIGHT'
                    self._hear(th.room, th.x, th.y, 10000, sus=5)
        if self.t_flee:                                              # run for the door farthest from the guard
            d = self.t_flee_door
            if d is None or d.room != th.room:
                doors = [o for o in m.doors if o.room == th.room and (self.keypad_open or o.kind != 'keypad_door')]
                if not doors:
                    self.t_flee = False
                    return
                d = self.t_flee_door = max(doors, key=lambda o: math.hypot(o.cx - g.x, o.cy - g.y))
            before = th.room
            th.step_to(m, d.to, d.cx, d.cy, 230, dt, self.keypad_open)   # faster than the chase: rounds last
            if th.room != before:                                    # through the door: keep running to a far spot
                here = [s for s in m.spots if s[0] == th.room] or [(th.room, th.x, th.y)]
                self.t_flee, self.t_flee_door, self.t_wait_until = False, None, self.gt
                self.t_hidden_until = self.gt + 12000                # ducks out of sight for a while
                self.t_goal = max(here, key=lambda s: math.hypot(s[1] - th.x, s[2] - th.y))
            return
        if self.gt < self.t_wait_until and g.room == th.room:        # the guard walked in: slip away
            self.t_wait_until, self.t_goal = self.gt, None
        if self.gt < self.t_wait_until:                              # busy at a spot: makes noise now and then
            if self.gt >= self.t_noise_at:
                self.t_noise_at = self.gt + rng.uniform(2500, 7000)
                if rng.random() < 0.6:
                    self._noise(th.room, th.x, th.y, rng.choice((300, 400, 400, 500)))
            return
        if self.t_goal is None:
            spots = [s for s in m.spots if s[0] != 'vault' or self.keypad_open]
            away = [s for s in spots if s[0] != g.room and s[0] != th.room] or [s for s in spots if s[0] != g.room]
            self.t_goal = rng.choice(away or spots)
        speed = 160 if g.room == th.room else 80                     # hurries while the guard is in the room
        if th.step_to(m, self.t_goal[0], self.t_goal[1], self.t_goal[2], speed, dt, self.keypad_open):
            self.t_goal = None
            self.t_wait_until = self.gt + rng.uniform(2500, 6500)
            if rng.random() < 0.3:
                self._noise(th.room, th.x, th.y, 300)

    # -- guard
    def _look(self, g):
        g.state, g.look_start, g.look_until, g.look_base = 'LOOK', self.gt, self.gt + LOOK_MS, g.dir

    def _guard(self, dt):
        g, th, m = self.guard, self.thief, self.m
        if self.phase == 'ESCAPE':
            g.state, g.ordered, g.heard, g.seeing = 'CHASE', False, False, True
            if self.gt >= self.escape_from + 3000:                   # the alarm takes a moment to reach him
                g.step_to(m, th.room, th.x, th.y, ESCAPE_CHASE_SPEED, dt, True)
            return
        g.seeing = self.reveal == 'SEEN'
        if g.seeing:
            g.state, g.ordered, g.heard, g.last = 'CHASE', False, False, (th.room, th.x, th.y)
        n = len(self.walk)
        g.wp %= n
        if g.state == 'PATROL':
            p = self.walk[g.wp]
            gr, gx, gy = p.room, p.x, p.y
            if gr == 'vault' and not self.keypad_open:   # behind the shut keypad door: its front instead
                gr, gx, gy = VAULT_SHUT_POINT
            if g.step_to(m, gr, gx, gy, GUARD_SPEED, dt, self.keypad_open):
                if self.last_punch != p.room and g.room == p.room:   # patrol clock: punched in a new room
                    self.last_punch = p.room
                    self.power = min(POWER_MAX, self.power + PUNCH_POWER)
                if self.route_next:
                    self._take_route(g)
                else:
                    g.wp = (g.wp + 1) % n
        elif g.state == 'INVESTIGATE':
            if g.step_to(m, g.goal[0], g.goal[1], g.goal[2], GUARD_SPEED, dt, self.keypad_open):
                self._look(g)
        elif g.state == 'LOOK':
            g.dir = (g.look_base + 60 * math.sin((self.gt - g.look_start) * 2 * math.pi / 1500)) % 360
            if self.gt >= g.look_until:
                g.state, g.ordered, g.heard = 'RETURN', False, False
                if self.route_next:
                    self._take_route(g)
        elif g.state == 'RETURN':
            p = self.walk[g.wp]
            if g.step_to(m, p.room, p.x, p.y, GUARD_SPEED, dt, self.keypad_open):
                g.state, g.wp = 'PATROL', (g.wp + 1) % len(self.walk)
        elif g.state == 'CHASE':
            room, x, y = g.last
            arrived = g.step_to(m, room, x, y, CHASE_SPEED, dt, self.keypad_open)
            if arrived and not g.seeing:
                self._look(g)

    # -- dev shortcuts
    def dev(self, action, q):
        with self.lock:
            g, th = self.guard, self.thief
            if action == 'start' and self.phase == 'LOBBY':
                self.reset_round()
                self.phase, self.until, self.start_at = 'READY', time.monotonic() + 3, None
            elif action == 'pause':
                if self.phase in ('PLAYING', 'ESCAPE'):
                    self.paused_from, self.phase = self.phase, 'PAUSED'
                elif self.phase == 'PAUSED':
                    self.phase = self.paused_from
            elif action == 'escape' and self.phase == 'PLAYING':
                self._start_escape()
            elif action == 'end' and self.phase in ('PLAYING', 'ESCAPE', 'PAUSED', 'READY'):
                self._finish((q.get('outcome') or ['CLEAR'])[0].upper())
            elif action == 'lobby':
                self.phase, self.outcome, self.start_at = 'LOBBY', None, None
            elif action == 'title':
                self.phase, self.route = 'TITLE', None   # the next VERSUS starts from the standard route
            elif action == 'drop' and self.operator:
                self.link = 3
            elif action == 'noise':
                a = math.radians(g.dir)
                self._noise(g.room, min(740, max(60, g.x + math.cos(a) * 150)), min(1200, max(300, g.y + math.sin(a) * 150)), 400)
            elif action == 'seen':
                self.t_hidden_until = 0.0
                a = math.radians(g.dir)
                th.room, th.x, th.y = g.room, min(740, max(60, g.x + math.cos(a) * 200)), min(1200, max(300, g.y + math.sin(a) * 200))
            elif action == 'time':
                self.time_left = float((q.get('s') or ['10'])[0]) * 1000
            else:
                return 'unknown or not now: %s (phase %s)\n' % (action, self.phase)
            return 'ok %s -> phase %s\n' % (action, self.phase)

    # -- state JSON (§5.3)
    def state_json(self, cid):
        with self.lock:
            g = self.guard
            th = None
            if self.reveal and self.phase not in ('LOBBY', 'READY', 'TITLE'):
                th = {'room': self.thief.room, 'x': int(self.thief.x), 'y': int(self.thief.y), 'why': self.reveal}
            d = {
                'v': 1, 'phase': self.phase,
                'you': cid, 'operator': self.operator, 'link': self.link,
                'timeLeft': int(max(0, self.time_left)), 'timeLimit': self.time_limit, 'escapeLeft': int(max(0, self.escape_left)),
                'suspicion': int(round(self.suspicion)),
                'power': self.power, 'powerMax': POWER_MAX,
                'cost': {'order': ORDER_COST, 'jam': JAM_COST, 'ignore': IGNORE_COST},
                'repeatRoom': self.repeat_room if self.gt < self.repeat_until else None,
                'repeatLeft': int(max(0, self.repeat_until - self.gt)),
                'jamLeft': int(max(0, self.jam_until - self.gt)), 'jamCooldown': int(max(0, self.jam_cd_until - self.gt)),
                'guard': {'room': g.room, 'x': int(round(g.x)), 'y': int(round(g.y)), 'dir': int(round(g.dir)) % 360,
                          'state': g.state, 'icon': g.icon(), 'ordered': g.ordered},
                'view': {'dist': VIEW_DIST, 'angle': VIEW_ANGLE},
                'noises': [{'room': n['room'], 'x': n['x'], 'y': n['y'], 'r': n['r'],
                            'age': round(min(1.0, (self.gt - n['t0']) / NOISE_SHOW_MS), 2)} for n in self.noises],
                'thief': th,
                'orders': list(self.orders),
                'route': [{'room': p.room, 'x': int(p.x), 'y': int(p.y)} for p in (self.route or self.m.patrol)],
                'routeCustom': self.route is not None,
                'routeWait': self.route_next is not None and self.phase in ('PLAYING', 'ESCAPE', 'PAUSED'),
                'routeCooldown': int(max(0, self.route_at + ROUTE_COOLDOWN_MS - self.gt))
                if self.phase in ('PLAYING', 'ESCAPE', 'PAUSED') else 0,
                'routeRule': {'min': ROUTE_MIN, 'max': ROUTE_MAX, 'dist': ROUTE_MIN_PX, 'cooldown': ROUTE_COOLDOWN_MS,
                              'cap': dict(ROUTE_CAP)},
                'msg': self.msg if self.msg_to == cid else None, 'msgSeq': self.msg_seq,
                'outcome': self.outcome,
            }
        return json.dumps(d, separators=(',', ':'))


# ---------------------------------------------------------------------------------------------- HTTP
SIM = None
VERBOSE = False


def client_id(q):
    try:
        return max(0, int((q.get('id') or ['0'])[0]))
    except ValueError:
        return 0


class Handler(BaseHTTPRequestHandler):
    server_version = 'SilentDialMock/1'
    protocol_version = 'HTTP/1.0'       # one request per connection, like a tiny board server

    def log_message(self, fmt, *args):
        if VERBOSE:
            sys.stderr.write('%s %s\n' % (self.address_string(), fmt % args))

    def _send(self, code, body=b'', ctype=None, api=False):
        self.send_response(code)
        if ctype:
            self.send_header('Content-Type', ctype)
        self.send_header('Content-Length', str(len(body)))
        self.send_header('Access-Control-Allow-Origin', '*')
        self.send_header('Cache-Control', 'no-store')
        self.end_headers()
        if body and self.command != 'HEAD':
            self.wfile.write(body)

    def do_OPTIONS(self):
        self.send_response(204)
        self.send_header('Access-Control-Allow-Origin', '*')
        self.send_header('Access-Control-Allow-Methods', 'GET, POST, OPTIONS')
        self.send_header('Access-Control-Allow-Headers', 'Content-Type')
        self.send_header('Content-Length', '0')
        self.end_headers()

    def do_GET(self):
        u = urlsplit(self.path)
        path, q = unquote(u.path), parse_qs(u.query)
        if path == '/api/state':
            cid = client_id(q)              # a poll is not a signal (like the board): polling phones send op "alive"
            return self._send(200, SIM.state_json(cid).encode('utf-8'), 'application/json; charset=utf-8', api=True)
        if path == '/api/stream':
            return self._stream(client_id(q))
        if path.startswith('/mock/'):
            return self._send(200, SIM.dev(path[6:], q).encode('utf-8'), 'text/plain; charset=utf-8', api=True)
        if path in ('/map/objects.csv', '/map/rooms.csv'):
            return self._file(os.path.join(MAPDIR, path[5:]), 'text/csv; charset=utf-8')
        if path.startswith('/font/'):       # the game's fonts, like NetServer (assets/font/*.ttf from app/fonts)
            name = path[6:]
            if '/' in name or '\\' in name or name.startswith('.') or not name.endswith('.ttf'):
                return self._send(404, b'not found\n', 'text/plain; charset=utf-8')
            return self._file(os.path.join(FONTDIR, name), 'font/ttf')
        rel = path.lstrip('/') or 'index.html'
        full = os.path.normpath(os.path.join(WEB, rel))
        ext = os.path.splitext(full)[1].lower()
        if not full.startswith(WEB + os.sep) or ext not in MIME:
            return self._send(404, b'not found\n', 'text/plain; charset=utf-8')
        return self._file(full, MIME[ext])

    def _file(self, full, ctype):
        try:
            with open(full, 'rb') as f:
                body = f.read()
        except OSError:
            return self._send(404, b'not found\n', 'text/plain; charset=utf-8')
        return self._send(200, body, ctype)

    def do_POST(self):
        if urlsplit(self.path).path != '/api/cmd':
            return self._send(404, b'not found\n', 'text/plain; charset=utf-8')
        try:
            n = int(self.headers.get('Content-Length') or 0)
            d = json.loads(self.rfile.read(n).decode('utf-8') if n > 0 else '{}')
            cid, op = int(d.get('id') or 0), str(d.get('op') or '')
        except (ValueError, AttributeError, TypeError):
            return self._send(400, b'bad json\n', 'text/plain; charset=utf-8', api=True)
        msg = SIM.command(cid, op, d.get('room'), d.get('pts'))
        if msg is None:
            return self._send(204, api=True)
        extra = ' room=%s' % d.get('room') if d.get('room') else ' pts=%s' % d.get('pts') if d.get('pts') else ''
        print('cmd id=%d op=%s%s -> %s' % (cid, op, extra, msg), flush=True)
        return self._send(204, api=True)

    def _stream(self, cid):
        self.send_response(200)
        self.send_header('Content-Type', 'text/event-stream; charset=utf-8')
        self.send_header('Cache-Control', 'no-store')
        self.send_header('Access-Control-Allow-Origin', '*')
        self.send_header('Connection', 'close')
        self.end_headers()
        self.close_connection = True
        try:
            self.wfile.write(b'retry: 1000\n\n')
            while not STOP.is_set():
                SIM.touch(cid)          # an open stream counts as the operator's ALIVE signal
                self.wfile.write(b'data: ' + SIM.state_json(cid).encode('utf-8') + b'\n\n')
                self.wfile.flush()
                time.sleep(0.2)
        except OSError:
            pass                        # browser went away


class Server(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = os.name != 'nt'    # on Windows SO_REUSEADDR would let two servers share a port
    allow_reuse_port = False


def lan_ips():
    """This machine's IPv4 addresses that a phone on the same network could use (hotspot-looking ones first)."""
    ips = []

    def add(ip):
        if ip and not ip.startswith(('127.', '169.254.', '0.')) and ip not in ips:
            ips.append(ip)
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            add(info[4][0])
    except OSError:
        pass
    for probe in ('192.168.255.255', '10.255.255.255', '172.31.255.255'):
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            s.connect((probe, 9))           # UDP connect sends nothing; it only picks the outgoing interface
            add(s.getsockname()[0])
        except OSError:
            pass
        finally:
            s.close()
    rank = lambda ip: (0 if ip.startswith(('192.168.', '172.20.10.')) else 1 if ip.startswith('10.') else 2, ip)
    return sorted(ips, key=rank)


def run_sim(stop):
    last = time.monotonic()
    while not stop.is_set():
        time.sleep(0.05)
        now = time.monotonic()
        dt, last = min(0.25, now - last), now
        try:
            SIM.tick(dt)
        except Exception:
            traceback.print_exc()
            time.sleep(1)


def main():
    global SIM, VERBOSE
    ap = argparse.ArgumentParser(description='Fake Silent Dial board for the VERSUS HQ page (docs/multiplayer.md).')
    ap.add_argument('--port', type=int, default=8080, help='port (tries the next 9 if busy, like the board)')
    ap.add_argument('--host', default='0.0.0.0', help='bind address (127.0.0.1 = this PC only)')
    ap.add_argument('--time', type=int, default=180, help='round length in seconds (board: 300)')
    ap.add_argument('--escape-chance', type=float, default=0.5, help='chance per round that the thief opens the safe and runs')
    ap.add_argument('--lobby-wait', type=float, default=3.0, help='seconds in LOBBY with an HQ before the "thief" starts')
    ap.add_argument('--start', choices=('lobby', 'title'), default='lobby', help='phase at start')
    ap.add_argument('--seed', type=int, help='random seed')
    ap.add_argument('-v', '--verbose', action='store_true', help='log every HTTP request')
    args = ap.parse_args()
    VERBOSE = args.verbose

    for need in (os.path.join(WEB, 'index.html'), os.path.join(MAPDIR, 'objects.csv')):
        if not os.path.isfile(need):
            sys.exit('missing %s' % need)
    SIM = Sim(MapData(os.path.join(MAPDIR, 'objects.csv')), args)

    srv = None
    for port in range(args.port, args.port + 10):
        try:
            srv = Server((args.host, port), Handler)
            break
        except OSError as e:
            print('port %d busy (%s)' % (port, e.strerror or e))
    if srv is None:
        sys.exit('no free port in %d..%d' % (args.port, args.port + 9))
    port = srv.server_address[1]

    sim_thread = threading.Thread(target=run_sim, args=(STOP,), daemon=True)
    sim_thread.start()
    print('Silent Dial VERSUS mock board - round %d s, phase %s' % (args.time, SIM.phase))
    print('  this PC : http://localhost:%d' % port)
    if args.host in ('0.0.0.0', ''):
        for ip in lan_ips():
            print('  LAN     : http://%s:%d' % (ip, port))
    elif args.host not in ('127.0.0.1', 'localhost'):
        print('  LAN     : http://%s:%d' % (args.host, port))
    print('  shortcuts: /mock/start /mock/pause /mock/escape /mock/end?outcome=CLEAR /mock/drop /mock/noise /mock/seen')
    print('Ctrl+C to stop.', flush=True)
    try:
        srv.serve_forever(poll_interval=0.3)
    except KeyboardInterrupt:
        pass
    finally:
        STOP.set()
        srv.server_close()
        print('stopped.')


if __name__ == '__main__':
    main()
