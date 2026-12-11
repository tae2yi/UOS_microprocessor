/* Silent Dial — The Ledger. View only: reads /api/v1/*, no cookies, no analytics, no libraries. PLAN.md §6.
   Routes (hash): #/normal/best (default), #/<normal|high|versus|demo>/<best|all|today>, #/p/<NICKNAME>.
   Refreshes every 30 s while the tab is visible. Everything is written with textContent. */
(function () {
  "use strict";

  var CATS = {
    normal: { api: "EASY", label: "Normal", note: "Seven minutes on the clock. One guard on patrol." },
    high: { api: "HARD", label: "High", note: "Nine minutes, two guards, and the vault fights back." },
    versus: { api: "VERSUS", label: "Versus", note: "The thief against a live security HQ. Only thieves who escaped are listed." },
    demo: { api: "DEMO", label: "Demo", note: "The guided presentation run. Fixed codes, so scores run high." }
  };
  var LABEL = { EASY: "Normal", HARD: "High", VERSUS: "Versus", DEMO: "Demo" };
  var ROMAN = ["I", "II", "III"];
  var REFRESH_MS = 30000;

  var state = { cat: "normal", view: "best", nick: null };
  var seen = null;          // run ids already shown, to mark new arrivals
  var timer = null;
  var lastOk = 0;

  function $(id) { return document.getElementById(id); }
  function el(tag, cls, text) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
  }
  function clear(node) { while (node.firstChild) node.removeChild(node.firstChild); }

  function mmss(sec) {
    if (sec == null) return "–";
    var m = Math.floor(sec / 60), s = sec % 60;
    return m + ":" + (s < 10 ? "0" : "") + s;
  }
  function num(n) { return n == null ? "—" : String(n).replace(/\B(?=(\d{3})+(?!\d))/g, ","); }
  function ago(ts, now) {
    var d = Math.max(0, now - ts);
    if (d < 60) return "just now";
    if (d < 3600) return Math.floor(d / 60) + " min ago";
    if (d < 86400) return Math.floor(d / 3600) + " h ago";
    if (d < 7 * 86400) return Math.floor(d / 86400) + " d ago";
    var t = new Date(ts * 1000);
    return t.toLocaleDateString(undefined, { month: "short", day: "numeric" });
  }
  function exact(ts) { return new Date(ts * 1000).toLocaleString(); }
  function nickLink(nick, cls) {
    var a = el("a", cls, nick);
    a.href = "#/p/" + encodeURIComponent(nick);
    return a;
  }

  function api(path) {
    return fetch(path, { headers: { Accept: "application/json" }, cache: "no-cache" }).then(function (r) {
      if (!r.ok) { var e = new Error("HTTP " + r.status); e.status = r.status; throw e; }
      return r.json();
    });
  }

  // ---------------------------------------------------------------- routing
  function parse() {
    var h = (location.hash || "").replace(/^#\/?/, "").split("/");
    if (h[0] === "p" && h[1]) return { nick: decodeURIComponent(h[1]).toUpperCase() };
    return { cat: CATS[h[0]] ? h[0] : "normal", view: /^(best|all|today)$/.test(h[1]) ? h[1] : "best", nick: null };
  }
  function go(cat, view) { location.hash = "#/" + cat + "/" + view; }

  function route() {
    var r = parse();
    var changed = r.nick !== state.nick || r.cat !== state.cat || r.view !== state.view;
    state.nick = r.nick || null;
    if (!r.nick) { state.cat = r.cat; state.view = r.view; }
    if (changed) seen = null;
    $("board-view").classList.toggle("hidden", !!state.nick);
    $("player-view").classList.toggle("hidden", !state.nick);
    paintControls();
    refresh();
    if (changed) window.scrollTo(0, state.nick ? 0 : window.scrollY);
  }

  function paintControls() {
    Object.keys(CATS).forEach(function (c) {
      var b = $("tab-" + c);
      b.setAttribute("aria-selected", c === state.cat ? "true" : "false");
      b.tabIndex = c === state.cat ? 0 : -1;
    });
    ["best", "all", "today"].forEach(function (v) {
      $("view-" + v).setAttribute("aria-pressed", v === state.view ? "true" : "false");
    });
    $("catnote").textContent = CATS[state.cat].note;
    turnDial();
  }

  // the hero dial turns to a different number for each tab
  function turnDial() {
    var k = document.querySelector(".dial .knob");
    var turns = { normal: -28, high: 64, versus: 152, demo: 236 };
    if (k) k.style.setProperty("--turn", (state.nick ? 300 : turns[state.cat]) + "deg");
  }

  // ---------------------------------------------------------------- painting
  function paintStats(s) {
    $("st-runs").textContent = num(s.runs);
    $("st-players").textContent = num(s.players);
    $("st-today").textContent = num(s.today);
  }

  function markFresh(node, id) {
    if (seen && !seen[id]) node.classList.add("fresh");
  }

  function paintBoard(d) {
    var podium = $("podium"), rows = $("rows"), now = d.now;
    clear(podium); clear(rows);
    var list = d.rows || [];
    var best = d.view !== "all";
    list.forEach(function (r, i) {
      if (i < 3) {
        var li = el("li", "p" + (i + 1));
        li.appendChild(el("span", "numeral", ROMAN[i]));
        var who = el("div", "who");
        who.appendChild(nickLink(r.nickname, "nick"));
        if (best && r.runs > 1) who.appendChild(el("span", "times", "×" + r.runs));
        li.appendChild(who);
        var line = el("div", "line");
        line.appendChild(el("span", "pts", num(r.score)));
        var meta = el("span", "meta", mmss(r.playSec) + "  ·  " + r.hints + (r.hints === 1 ? " hint" : " hints") + "  ·  " + ago(r.playedAt, now));
        meta.title = exact(r.playedAt);
        line.appendChild(meta);
        li.appendChild(line);
        markFresh(li, r.id);
        podium.appendChild(li);
        return;
      }
      var tr = el("tr");
      tr.appendChild(el("td", "c-rank", String(r.rank)));
      var name = el("td", "c-name");
      name.appendChild(nickLink(r.nickname));
      if (best && r.runs > 1) name.appendChild(el("span", "x", "×" + r.runs));
      tr.appendChild(name);
      tr.appendChild(el("td", "c-score", num(r.score)));
      tr.appendChild(el("td", "c-time", mmss(r.playSec)));
      tr.appendChild(el("td", "c-left", mmss(r.timeLeft)));
      tr.appendChild(el("td", "c-hints", String(r.hints)));
      var when = el("td", "c-when", ago(r.playedAt, now));
      when.title = exact(r.playedAt);
      tr.appendChild(when);
      markFresh(tr, r.id);
      rows.appendChild(tr);
    });
    var empty = list.length === 0;
    $("empty").classList.toggle("hidden", !empty);
    $("empty-sub").textContent = d.view === "today"
      ? "No escapes yet today. The vault is waiting."
      : "Crack the vault, slip past the guard, and your name goes here.";
    var ids = {};
    list.forEach(function (r) { ids[r.id] = 1; });
    seen = seen ? Object.assign(seen, ids) : ids;
  }

  function paintRecent(d) {
    var ul = $("recent");
    clear(ul);
    if (!d.rows.length) { ul.appendChild(el("li", "none", "The ledger is still blank.")); return; }
    d.rows.forEach(function (r) {
      var li = el("li");
      li.appendChild(el("span", "cat", LABEL[r.cat] || r.cat));
      li.appendChild(nickLink(r.nickname, "nick"));
      li.appendChild(el("span", "pts", num(r.score)));
      var w = el("span", "when", ago(r.playedAt, d.now));
      w.title = exact(r.playedAt);
      li.appendChild(w);
      ul.appendChild(li);
    });
  }

  function paintPlayer(d) {
    $("p-name").textContent = d.nickname;
    $("p-sub").textContent = d.runs === 1 ? "One escape on record." : d.runs + " escapes on record.";
    var ul = $("p-best");
    clear(ul);
    ["EASY", "HARD", "VERSUS", "DEMO"].forEach(function (c) {
      var r = d.best[c];
      if (!r) return;
      var li = el("li");
      li.appendChild(el("div", "cat", "Best · " + LABEL[c]));
      li.appendChild(el("div", "pts", num(r.score)));
      li.appendChild(el("div", "meta", mmss(r.playSec) + " · " + r.hints + (r.hints === 1 ? " hint" : " hints") + " · " + ago(r.playedAt, d.now)));
      ul.appendChild(li);
    });
    var tb = $("p-rows");
    clear(tb);
    d.recent.forEach(function (r) {
      var tr = el("tr");
      tr.appendChild(el("td", "c-cat", LABEL[r.cat] || r.cat));
      tr.appendChild(el("td", "c-score", num(r.score)));
      tr.appendChild(el("td", "c-time", mmss(r.playSec)));
      tr.appendChild(el("td", "c-hints", String(r.hints)));
      var w = el("td", "c-when", ago(r.playedAt, d.now));
      w.title = exact(r.playedAt);
      tr.appendChild(w);
      tb.appendChild(tr);
    });
    document.title = d.nickname + " — Silent Dial";
  }

  function playerMissing(nick) {
    $("p-name").textContent = nick;
    $("p-sub").textContent = "No escapes under this name yet.";
    clear($("p-best")); clear($("p-rows"));
  }

  // ---------------------------------------------------------------- loading
  function setNet(ok) {
    var n = $("netstate");
    if (ok) {
      lastOk = Date.now();
      $("updated").textContent = "Updated " + new Date().toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", second: "2-digit" });
      n.textContent = "live every 30 s";
      n.classList.remove("off");
    } else {
      n.textContent = lastOk ? "offline — showing the last copy" : "can't reach the ledger";
      n.classList.add("off");
      if (!lastOk) $("updated").textContent = "Not loaded";
    }
  }

  function refresh() {
    var jobs = [api("/api/v1/stats").then(paintStats)];
    if (state.nick) {
      var nick = state.nick;
      jobs.push(api("/api/v1/players/" + encodeURIComponent(nick)).then(paintPlayer, function (e) {
        if (e.status === 404) { playerMissing(nick); return; }
        throw e;
      }));
    } else {
      document.title = "Silent Dial — The Ledger";
      var c = CATS[state.cat].api;
      jobs.push(api("/api/v1/leaderboard?cat=" + c + "&view=" + state.view + "&limit=50").then(paintBoard));
      jobs.push(api("/api/v1/recent?limit=10").then(paintRecent));
    }
    return Promise.all(jobs).then(function () { setNet(true); }, function () { setNet(false); });
  }

  function schedule() {
    clearInterval(timer);
    timer = setInterval(function () { if (!document.hidden) refresh(); }, REFRESH_MS);
  }

  // ---------------------------------------------------------------- wiring
  document.addEventListener("DOMContentLoaded", function () {
    Object.keys(CATS).forEach(function (c) {
      $("tab-" + c).addEventListener("click", function () { go(c, state.view); });
    });
    ["best", "all", "today"].forEach(function (v) {
      $("view-" + v).addEventListener("click", function () { go(state.cat, v); });
    });
    // arrow keys move between tabs (ARIA tabs pattern)
    document.querySelector(".tabs").addEventListener("keydown", function (e) {
      var keys = Object.keys(CATS), i = keys.indexOf(state.cat);
      if (e.key === "ArrowRight" || e.key === "ArrowLeft") {
        var next = keys[(i + (e.key === "ArrowRight" ? 1 : keys.length - 1)) % keys.length];
        go(next, state.view);
        $("tab-" + next).focus();
        e.preventDefault();
      }
    });
    document.addEventListener("visibilitychange", function () { if (!document.hidden) refresh(); });
    window.addEventListener("hashchange", route);
    route();
    schedule();
  });
})();
