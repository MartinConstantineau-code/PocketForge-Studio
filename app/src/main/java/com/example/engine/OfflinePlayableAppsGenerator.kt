package com.example.engine

/**
 * Generates self-contained, zero-network playable games and precision utility apps
 * (Calculator, Snake Arcade, Tic-Tac-Toe vs Minimax AI, and Offline Notepad)
 * that persist high scores, history, and notes via `window.ForgeLocal` SQLite bridge
 * (with automatic `localStorage` fallback when exported).
 */
object OfflinePlayableAppsGenerator {

    /**
     * Minimal save-failure banner shared by the playable templates: explains the failure,
     * offers retry through the persistence runtime, and never clears user input.
     */
    private const val SAVE_ERROR_SNIPPET = """
  function forgeCaptureInputs() {
    const snap = [];
    document.querySelectorAll("input, textarea").forEach((el) => {
      if (el.type === "button" || el.type === "submit" || el.type === "checkbox" || el.type === "radio") return;
      snap.push({ el, value: el.value });
    });
    return snap;
  }
  function forgeClearSubmittedInputs(snapshot) {
    // After a confirmed successful retry, clear the submitted fields — but only
    // when their content is unchanged since the failure. Anything the user typed
    // afterwards is newer input and is always preserved.
    snapshot.forEach((entry) => {
      if (entry.el.isConnected && entry.el.value === entry.value) entry.el.value = "";
    });
  }
  function forgeShowSaveError(store, res) {
    let banner = document.getElementById("save-error-banner");
    if (!banner) {
      banner = document.createElement("div");
      banner.id = "save-error-banner";
      banner.setAttribute("role", "alert");
      banner.style.cssText = "position:fixed;left:12px;right:12px;bottom:16px;z-index:60;background:#7A2E2E;color:#fff;padding:12px 14px;border-radius:12px;display:flex;gap:10px;align-items:center;justify-content:space-between;font-size:14px;box-shadow:0 4px 16px rgba(0,0,0,0.25);";
      const text = document.createElement("span");
      text.id = "save-error-text";
      text.style.flex = "1";
      const retry = document.createElement("button");
      retry.type = "button";
      retry.textContent = "Retry";
      retry.style.cssText = "background:#fff;color:#7A2E2E;border:none;border-radius:8px;padding:8px 14px;font-weight:600;min-height:40px;cursor:pointer;";
      retry.addEventListener("click", () => {
        const r2 = store.retryLast();
        if (r2.ok) {
          forgeClearSubmittedInputs(banner._forgeSnapshot || []);
          banner.remove();
        } else {
          const t = document.getElementById("save-error-text");
          if (t) t.textContent = r2.message || "Still unable to save.";
        }
      });
      const dismiss = document.createElement("button");
      dismiss.type = "button";
      dismiss.textContent = "Dismiss";
      dismiss.style.cssText = "background:transparent;color:#fff;border:1px solid rgba(255,255,255,0.6);border-radius:8px;padding:8px 10px;min-height:40px;cursor:pointer;";
      dismiss.addEventListener("click", () => banner.remove());
      banner.appendChild(text);
      banner.appendChild(retry);
      banner.appendChild(dismiss);
      document.body.appendChild(banner);
    }
    banner._forgeSnapshot = forgeCaptureInputs();
    const t = document.getElementById("save-error-text");
    if (t) t.textContent = res.message || "Could not save.";
  }
"""

    fun generateCalculatorHtml(titleEsc: String, subtitleEsc: String, tableJs: String, persistenceJs: String = ForgePersistenceJs.loadFromModulePaths()): String = """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
<title>$titleEsc</title>
<style>
  :root {
    --bg: #111514; --surface: #1A211F; --key: #252E2B; --key-op: #2E6B57; --key-eq: #C2754F;
    --key-fn: #323D39; --text: #F4F7F5; --muted: #98A9A1; --border: rgba(255,255,255,0.09);
  }
  body.light {
    --bg: #F4F2EC; --surface: #FFFFFF; --key: #ECE9E1; --key-op: #2E6B57; --key-eq: #C2754F;
    --key-fn: #DFDCD2; --text: #1A2320; --muted: #5C6B64; --border: rgba(0,0,0,0.08);
  }
  * { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
  html, body { margin:0; padding:0; background:var(--bg); color:var(--text); font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif; min-height:100vh; }
  .shell { max-width:520px; margin:0 auto; padding:14px 14px 28px; display:flex; flex-direction:column; gap:12px; }
  .topbar { display:flex; justify-content:space-between; align-items:center; gap:10px; }
  .title { font-size:18px; font-weight:700; margin:0; }
  .sub { font-size:12px; color:var(--muted); margin:2px 0 0; }
  .row { display:flex; gap:8px; align-items:center; }
  .pill-btn { min-height:44px; min-width:44px; padding:0 12px; border-radius:12px; border:1px solid var(--border); background:var(--surface); color:var(--text); font-weight:600; font-size:13px; cursor:pointer; }
  .display { background:var(--surface); border:1px solid var(--border); border-radius:22px; padding:18px 18px 14px; text-align:right; min-height:118px; display:flex; flex-direction:column; justify-content:flex-end; }
  .expr { font-size:15px; color:var(--muted); min-height:22px; word-break:break-all; }
  .val { font-size:44px; font-weight:700; letter-spacing:-0.02em; font-variant-numeric:tabular-nums; overflow-x:auto; white-space:nowrap; }
  .pad { display:grid; grid-template-columns:repeat(4,1fr); gap:10px; }
  .key { min-height:64px; border:none; border-radius:18px; background:var(--key); color:var(--text); font-size:22px; font-weight:600; cursor:pointer; transition:transform 0.08s; }
  .key:active { transform:scale(0.95); }
  .key.fn { background:var(--key-fn); font-size:18px; }
  .key.op { background:var(--key-op); color:#fff; }
  .key.eq { background:var(--key-eq); color:#fff; }
  .key.wide { grid-column:span 2; }
  .hist-card { background:var(--surface); border:1px solid var(--border); border-radius:18px; padding:14px; }
  .hist-item { display:flex; justify-content:space-between; align-items:center; padding:9px 0; border-bottom:1px solid var(--border); gap:10px; cursor:pointer; }
  .hist-item:last-child { border-bottom:none; }
  .hist-txt { font-size:14px; font-weight:600; word-break:break-all; }
  .hist-del { min-width:44px; min-height:44px; border:none; background:transparent; color:var(--muted); font-size:16px; cursor:pointer; }
</style>
</head>
<body>
<div class="shell">
  <div class="topbar">
    <div>
      <h1 class="title">$titleEsc</h1>
      <p class="sub">$subtitleEsc</p>
    </div>
    <div class="row">
      <button type="button" class="pill-btn" id="modeBtn" aria-label="Toggle theme">☀ / ☾</button>
      <button type="button" class="pill-btn" id="histToggleBtn">History</button>
    </div>
  </div>

  <div class="display">
    <div id="expr" class="expr"></div>
    <div id="val" class="val">0</div>
  </div>

  <div class="pad" id="pad">
    <button type="button" class="key fn" data-act="clear">AC</button>
    <button type="button" class="key fn" data-act="sign">±</button>
    <button type="button" class="key fn" data-act="pct">%</button>
    <button type="button" class="key op" data-op="÷">÷</button>

    <button type="button" class="key" data-num="7">7</button>
    <button type="button" class="key" data-num="8">8</button>
    <button type="button" class="key" data-num="9">9</button>
    <button type="button" class="key op" data-op="×">×</button>

    <button type="button" class="key" data-num="4">4</button>
    <button type="button" class="key" data-num="5">5</button>
    <button type="button" class="key" data-num="6">6</button>
    <button type="button" class="key op" data-op="-">−</button>

    <button type="button" class="key" data-num="1">1</button>
    <button type="button" class="key" data-num="2">2</button>
    <button type="button" class="key" data-num="3">3</button>
    <button type="button" class="key op" data-op="+">+</button>

    <button type="button" class="key" data-num="0">0</button>
    <button type="button" class="key" data-num=".">.</button>
    <button type="button" class="key fn" data-act="back">⌫</button>
    <button type="button" class="key eq" data-act="eq">=</button>
  </div>

  <div class="hist-card" id="histCard">
    <div class="topbar" style="margin-bottom:6px;">
      <strong style="font-size:14px;">Saved Calculation History (SQLite)</strong>
      <button type="button" class="pill-btn" id="clearHistBtn" style="min-height:36px;">Clear</button>
    </div>
    <div id="histList"></div>
  </div>
</div>

<script>
$persistenceJs
</script>

<script>
(function(){
  const TABLE = "$tableJs";
  const hasBridge = typeof window.ForgeLocal !== "undefined";
  const FALLBACK_KEY = "forgelocal_calc_" + TABLE;
  window.FORGE_STORAGE_CONTRACT = { tables: ["$tableJs"], storageKeys: ["forgelocal_calc_$tableJs"] };
$SAVE_ERROR_SNIPPET
  const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: FALLBACK_KEY });
  let current = "0";
  let prev = null;
  let pendingOp = null;
  let resetNext = false;
  let historyVisible = true;

  const valEl = document.getElementById("val");
  const exprEl = document.getElementById("expr");
  const histList = document.getElementById("histList");

  function fmt(num) {
    if (!isFinite(num)) return "Error";
    const s = Number(num.toPrecision(12)).toString();
    return s;
  }

  function render() {
    valEl.textContent = current;
    exprEl.textContent = prev !== null && pendingOp ? (prev + " " + pendingOp) : "";
  }

  function saveHistory(line) {
    const res = store.add(line, "Calc", "Done");
    if (!res.ok) forgeShowSaveError(store, res);
  }

  function loadHistory() {
    store.loadRecords();
  }

  store.onChange(function(rows) {
    renderHistoryRows(rows);
  });

  function renderHistoryRows(rows) {
    if (!rows.length) {
      histList.innerHTML = '<div style="color:var(--muted);font-size:13px;padding:8px 0;">Press = to save calculations offline.</div>';
      return;
    }
    histList.innerHTML = rows.slice(0, 12).map(r => {
      const t = String(r.title || "").replace(/</g,"&lt;");
      return '<div class="hist-item"><span class="hist-txt" data-use="' + t.replace(/"/g,"&quot;") + '">' + t + '</span>' +
             '<button type="button" class="hist-del" data-del="' + r.id + '" aria-label="Delete">✕</button></div>';
    }).join("");
    histList.querySelectorAll("[data-use]").forEach(el => el.addEventListener("click", () => {
      const txt = el.getAttribute("data-use") || "";
      const ans = txt.split("=").pop().trim();
      if (ans && !isNaN(Number(ans))) { current = ans; resetNext = false; render(); }
    }));
    histList.querySelectorAll("[data-del]").forEach(btn => btn.addEventListener("click", () => {
      const id = Number(btn.getAttribute("data-del"));
      const res = store.remove(id);
      if (!res.ok) forgeShowSaveError(store, res);
    }));
  }

  function compute(a, b, op) {
    if (op === "+") return a + b;
    if (op === "-") return a - b;
    if (op === "×") return a * b;
    if (op === "÷") return b === 0 ? NaN : a / b;
    return b;
  }

  document.getElementById("pad").addEventListener("click", e => {
    const btn = e.target.closest("button");
    if (!btn) return;
    const num = btn.getAttribute("data-num");
    const op = btn.getAttribute("data-op");
    const act = btn.getAttribute("data-act");

    if (num !== null) {
      if (resetNext || current === "Error") { current = num === "." ? "0." : num; resetNext = false; }
      else if (num === "." && current.includes(".")) return;
      else if (current === "0" && num !== ".") current = num;
      else if (current.length < 16) current += num;
      render();
    } else if (op) {
      const curVal = parseFloat(current);
      if (prev !== null && pendingOp && !resetNext) {
        const res = compute(prev, curVal, pendingOp);
        current = fmt(res);
        prev = isFinite(res) ? res : null;
      } else {
        prev = curVal;
      }
      pendingOp = op;
      resetNext = true;
      render();
    } else if (act === "eq") {
      if (prev !== null && pendingOp) {
        const b = parseFloat(current);
        const res = compute(prev, b, pendingOp);
        const out = fmt(res);
        const line = prev + " " + pendingOp + " " + b + " = " + out;
        current = out;
        prev = null;
        pendingOp = null;
        resetNext = true;
        render();
        if (out !== "Error") saveHistory(line);
      }
    } else if (act === "clear") {
      current = "0"; prev = null; pendingOp = null; resetNext = false; render();
    } else if (act === "sign") {
      if (current !== "0" && current !== "Error") {
        current = current.startsWith("-") ? current.slice(1) : "-" + current;
        render();
      }
    } else if (act === "pct") {
      const v = parseFloat(current);
      if (!isNaN(v)) { current = fmt(v / 100); render(); }
    } else if (act === "back") {
      if (resetNext || current === "Error") { current = "0"; resetNext = false; }
      else current = current.length > 1 ? current.slice(0, -1) : "0";
      if (current === "-") current = "0";
      render();
    }
  });

  document.getElementById("modeBtn").addEventListener("click", () => document.body.classList.toggle("light"));
  document.getElementById("histToggleBtn").addEventListener("click", () => {
    historyVisible = !historyVisible;
    document.getElementById("histCard").style.display = historyVisible ? "block" : "none";
  });
  document.getElementById("clearHistBtn").addEventListener("click", () => {
    const res = store.clearCompleted();
    if (!res.ok) forgeShowSaveError(store, res);
  });

  render();
  loadHistory();
})();
</script>
</body>
</html>
""".trimIndent()

    fun generateSnakeHtml(titleEsc: String, subtitleEsc: String, tableJs: String, persistenceJs: String = ForgePersistenceJs.loadFromModulePaths()): String = """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
<title>$titleEsc</title>
<style>
  :root {
    --bg:#0E1412; --surface:#17211D; --accent:#3ED494; --food:#F27D52; --text:#F2F6F4; --muted:#95ABA1; --border:rgba(255,255,255,0.1);
  }
  * { box-sizing:border-box; -webkit-tap-highlight-color:transparent; user-select:none; }
  html, body { margin:0; padding:0; background:var(--bg); color:var(--text); font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif; min-height:100vh; }
  .shell { max-width:520px; margin:0 auto; padding:12px 14px 28px; display:flex; flex-direction:column; gap:12px; }
  .row-between { display:flex; justify-content:space-between; align-items:center; gap:8px; }
  .stats { display:grid; grid-template-columns:repeat(3,1fr); gap:8px; }
  .stat { background:var(--surface); border:1px solid var(--border); border-radius:14px; padding:10px; text-align:center; }
  .stat b { display:block; font-size:22px; color:var(--accent); font-variant-numeric:tabular-nums; }
  .stat span { font-size:11px; color:var(--muted); text-transform:uppercase; }
  .board-wrap { position:relative; background:var(--surface); border:1px solid var(--border); border-radius:20px; padding:10px; display:flex; justify-content:center; }
  canvas { width:100%; max-width:340px; aspect-ratio:1/1; background:#0A100E; border-radius:14px; touch-action:none; }
  .chips { display:flex; gap:8px; justify-content:center; flex-wrap:wrap; }
  .btn { min-height:46px; padding:10px 16px; border-radius:14px; border:1px solid var(--border); background:var(--surface); color:var(--text); font-weight:700; font-size:14px; cursor:pointer; }
  .btn.primary { background:var(--accent); color:#0A1510; border:none; }
  .btn.active { background:var(--accent); color:#0A1510; border-color:var(--accent); }
  .dpad { display:grid; grid-template-columns:repeat(3,64px); grid-template-rows:repeat(3,56px); gap:8px; justify-content:center; margin-top:2px; }
  .dkey { border-radius:16px; border:1px solid var(--border); background:var(--surface); color:var(--text); font-size:22px; font-weight:800; cursor:pointer; }
  .dkey:active { background:var(--accent); color:#0A1510; }
  .card { background:var(--surface); border:1px solid var(--border); border-radius:18px; padding:13px; }
  .score-row { display:flex; justify-content:space-between; padding:6px 0; border-bottom:1px solid var(--border); font-size:13px; }
  .score-row:last-child { border-bottom:none; }
</style>
</head>
<body>
<div class="shell">
  <div class="row-between">
    <div>
      <h1 style="margin:0;font-size:18px;">$titleEsc</h1>
      <div style="font-size:12px;color:var(--muted);">$subtitleEsc</div>
    </div>
    <button type="button" class="btn primary" id="playBtn">Start</button>
  </div>

  <div class="stats">
    <div class="stat"><b id="scoreVal">0</b><span>Score</span></div>
    <div class="stat"><b id="bestVal">0</b><span>Best</span></div>
    <div class="stat"><b id="stateVal">Ready</b><span>Status</span></div>
  </div>

  <div class="board-wrap">
    <canvas id="game" width="320" height="320"></canvas>
  </div>

  <div class="chips">
    <button type="button" class="btn" data-speed="170">Chill</button>
    <button type="button" class="btn active" data-speed="120">Classic</button>
    <button type="button" class="btn" data-speed="80">Turbo</button>
    <button type="button" class="btn" id="restartBtn">Restart</button>
  </div>

  <div class="dpad" aria-label="Directional Controls">
    <div></div><button type="button" class="dkey" data-dir="0,-1" aria-label="Up">▲</button><div></div>
    <button type="button" class="dkey" data-dir="-1,0" aria-label="Left">◀</button>
    <button type="button" class="dkey" id="centerPauseBtn" aria-label="Pause">⏯</button>
    <button type="button" class="dkey" data-dir="1,0" aria-label="Right">▶</button>
    <div></div><button type="button" class="dkey" data-dir="0,1" aria-label="Down">▼</button><div></div>
  </div>

  <div class="card">
    <strong style="font-size:14px;">Local High Scores (SQLite)</strong>
    <div id="highScores" style="margin-top:6px;"></div>
  </div>
</div>

<script>
$persistenceJs
</script>

<script>
(function(){
  const TABLE = "$tableJs";
  const hasBridge = typeof window.ForgeLocal !== "undefined";
  const FALLBACK_KEY = "forgelocal_snake_" + TABLE;
  window.FORGE_STORAGE_CONTRACT = { tables: ["$tableJs"], storageKeys: ["forgelocal_snake_$tableJs"] };
$SAVE_ERROR_SNIPPET
  const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: FALLBACK_KEY });
  const canvas = document.getElementById("game");
  const ctx = canvas.getContext("2d");
  const CELLS = 16;
  const CELL = canvas.width / CELLS;

  let snake = [{x:8,y:8},{x:7,y:8},{x:6,y:8}];
  let dir = {x:1,y:0}, nextDir = {x:1,y:0};
  let food = {x:12,y:8};
  let score = 0, best = 0, speedMs = 120;
  let running = false, gameOver = false, loopId = null;

  function placeFood() {
    while (true) {
      const fx = Math.floor(Math.random() * CELLS);
      const fy = Math.floor(Math.random() * CELLS);
      if (!snake.some(s => s.x === fx && s.y === fy)) { food = {x:fx,y:fy}; return; }
    }
  }

  function loadScores() {
    store.loadRecords();
  }

  store.onChange(function(rows) {
    const parsed = rows.map(r => {
      const m = String(r.title || "").match(/(\d+)/);
      return { pts: m ? parseInt(m[1], 10) : 0, label: r.title || "0 pts", mode: r.priority || "Classic" };
    }).sort((a,b) => b.pts - a.pts);
    best = parsed.length ? parsed[0].pts : best;
    document.getElementById("bestVal").textContent = best;
    const box = document.getElementById("highScores");
    if (!parsed.length) {
      box.innerHTML = '<div style="color:var(--muted);font-size:13px;">Play a round to record your first high score!</div>';
    } else {
      box.innerHTML = parsed.slice(0, 5).map((p, i) =>
        '<div class="score-row"><span>#' + (i+1) + ' ' + p.label.replace(/</g,"&lt;") + '</span><span style="color:var(--muted)">' + p.mode + '</span></div>'
      ).join("");
    }
  });

  function recordScore(pts) {
    if (pts <= 0) return;
    const speedName = speedMs <= 85 ? "Turbo" : (speedMs >= 160 ? "Chill" : "Classic");
    const label = pts + " pts";
    const res = store.add(label, speedName, "Done");
    if (!res.ok) forgeShowSaveError(store, res);
  }

  function draw() {
    ctx.fillStyle = "#0A100E";
    ctx.fillRect(0, 0, canvas.width, canvas.height);
    ctx.strokeStyle = "rgba(255,255,255,0.04)";
    for (let i = 1; i < CELLS; i++) {
      ctx.beginPath(); ctx.moveTo(i*CELL, 0); ctx.lineTo(i*CELL, canvas.height); ctx.stroke();
      ctx.beginPath(); ctx.moveTo(0, i*CELL); ctx.lineTo(canvas.width, i*CELL); ctx.stroke();
    }
    ctx.fillStyle = "#F27D52";
    ctx.beginPath();
    ctx.arc(food.x*CELL + CELL/2, food.y*CELL + CELL/2, CELL*0.36, 0, Math.PI*2);
    ctx.fill();

    snake.forEach((seg, idx) => {
      ctx.fillStyle = idx === 0 ? "#6AF0B5" : "#30B87C";
      const pad = idx === 0 ? 1.5 : 2.5;
      ctx.fillRect(seg.x*CELL + pad, seg.y*CELL + pad, CELL - pad*2, CELL - pad*2);
    });
  }

  function tick() {
    dir = nextDir;
    const head = { x: snake[0].x + dir.x, y: snake[0].y + dir.y };
    if (head.x < 0 || head.y < 0 || head.x >= CELLS || head.y >= CELLS || snake.some(s => s.x === head.x && s.y === head.y)) {
      running = false; gameOver = true;
      clearInterval(loopId); loopId = null;
      document.getElementById("stateVal").textContent = "Game Over";
      document.getElementById("playBtn").textContent = "Play Again";
      recordScore(score);
      draw();
      return;
    }
    snake.unshift(head);
    if (head.x === food.x && head.y === food.y) {
      score += 10;
      if (score > best) { best = score; document.getElementById("bestVal").textContent = best; }
      document.getElementById("scoreVal").textContent = score;
      placeFood();
    } else {
      snake.pop();
    }
    draw();
  }

  function resetGame(autoStart) {
    clearInterval(loopId); loopId = null;
    snake = [{x:8,y:8},{x:7,y:8},{x:6,y:8}];
    dir = {x:1,y:0}; nextDir = {x:1,y:0};
    score = 0; gameOver = false; running = false;
    document.getElementById("scoreVal").textContent = "0";
    document.getElementById("stateVal").textContent = autoStart ? "Playing" : "Ready";
    document.getElementById("playBtn").textContent = autoStart ? "Pause" : "Start";
    placeFood(); draw();
    if (autoStart) { running = true; loopId = setInterval(tick, speedMs); }
  }

  function togglePlay() {
    if (gameOver) { resetGame(true); return; }
    if (running) {
      running = false; clearInterval(loopId); loopId = null;
      document.getElementById("stateVal").textContent = "Paused";
      document.getElementById("playBtn").textContent = "Resume";
    } else {
      running = true;
      document.getElementById("stateVal").textContent = "Playing";
      document.getElementById("playBtn").textContent = "Pause";
      loopId = setInterval(tick, speedMs);
    }
  }

  function setDir(dx, dy) {
    if (dx === -dir.x && dy === -dir.y) return;
    nextDir = {x:dx, y:dy};
    if (!running && !gameOver) togglePlay();
  }

  document.getElementById("playBtn").addEventListener("click", togglePlay);
  document.getElementById("centerPauseBtn").addEventListener("click", togglePlay);
  document.getElementById("restartBtn").addEventListener("click", () => resetGame(true));

  document.querySelectorAll("[data-dir]").forEach(btn => btn.addEventListener("click", () => {
    const [dx, dy] = btn.getAttribute("data-dir").split(",").map(Number);
    setDir(dx, dy);
  }));

  document.querySelectorAll("[data-speed]").forEach(btn => btn.addEventListener("click", () => {
    speedMs = parseInt(btn.getAttribute("data-speed"), 10) || 120;
    document.querySelectorAll("[data-speed]").forEach(b => b.classList.toggle("active", b === btn));
    if (running) { clearInterval(loopId); loopId = setInterval(tick, speedMs); }
  }));

  let sx = 0, sy = 0;
  canvas.addEventListener("touchstart", e => { sx = e.touches[0].clientX; sy = e.touches[0].clientY; }, {passive:true});
  canvas.addEventListener("touchend", e => {
    const dx = e.changedTouches[0].clientX - sx;
    const dy = e.changedTouches[0].clientY - sy;
    if (Math.abs(dx) < 16 && Math.abs(dy) < 16) return;
    if (Math.abs(dx) > Math.abs(dy)) setDir(dx > 0 ? 1 : -1, 0);
    else setDir(0, dy > 0 ? 1 : -1);
  }, {passive:true});

  loadScores();
  draw();
})();
</script>
</body>
</html>
""".trimIndent()

    fun generateTicTacToeHtml(titleEsc: String, subtitleEsc: String, tableJs: String, persistenceJs: String = ForgePersistenceJs.loadFromModulePaths()): String = """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
<title>$titleEsc</title>
<style>
  :root {
    --bg:#F6F4EE; --surface:#FFFFFF; --soft:#EFECE3; --x:#2E6B57; --o:#C2754F; --text:#1B2420; --muted:#5B6862; --border:rgba(27,36,32,0.12);
  }
  body.dark { --bg:#121715; --surface:#1B221F; --soft:#252F2B; --text:#F2F5F3; --muted:#9AAFA6; --border:rgba(255,255,255,0.12); }
  * { box-sizing:border-box; -webkit-tap-highlight-color:transparent; }
  html, body { margin:0; padding:0; background:var(--bg); color:var(--text); font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif; min-height:100vh; }
  .shell { max-width:500px; margin:0 auto; padding:16px 16px 30px; display:flex; flex-direction:column; gap:14px; }
  .row-between { display:flex; justify-content:space-between; align-items:center; gap:10px; }
  .chip { min-height:44px; padding:8px 14px; border-radius:999px; border:1px solid var(--border); background:var(--surface); color:var(--text); font-weight:700; font-size:13px; cursor:pointer; }
  .chip.active { background:var(--x); color:#fff; border-color:var(--x); }
  .scores { display:grid; grid-template-columns:repeat(3,1fr); gap:10px; }
  .sbox { background:var(--surface); border:1px solid var(--border); border-radius:16px; padding:12px 8px; text-align:center; }
  .sbox b { display:block; font-size:24px; }
  .sbox span { font-size:11px; color:var(--muted); text-transform:uppercase; font-weight:700; }
  .banner { background:var(--surface); border:1px solid var(--border); border-radius:16px; padding:12px 16px; text-align:center; font-weight:700; font-size:15px; }
  .grid { display:grid; grid-template-columns:repeat(3,1fr); gap:10px; background:var(--surface); border:1px solid var(--border); border-radius:22px; padding:12px; }
  .cell { aspect-ratio:1/1; border-radius:16px; border:1px solid var(--border); background:var(--soft); font-size:44px; font-weight:800; cursor:pointer; display:flex; align-items:center; justify-content:center; }
  .cell.X { color:var(--x); }
  .cell.O { color:var(--o); }
  .cell.win { background:var(--x); color:#fff !important; }
  .btn { min-height:48px; border-radius:14px; border:none; background:var(--x); color:#fff; font-weight:700; font-size:15px; cursor:pointer; width:100%; }
</style>
</head>
<body>
<div class="shell">
  <div class="row-between">
    <div>
      <h1 style="margin:0;font-size:19px;">$titleEsc</h1>
      <div style="font-size:12px;color:var(--muted);">$subtitleEsc</div>
    </div>
    <button type="button" class="chip" id="themeBtn">◐</button>
  </div>

  <div style="display:flex;gap:8px;">
    <button type="button" class="chip active" id="modeAiBtn" style="flex:1;">1P vs Smart AI</button>
    <button type="button" class="chip" id="mode2pBtn" style="flex:1;">2P Pass & Play</button>
  </div>

  <div class="scores">
    <div class="sbox"><b id="xWins" style="color:var(--x);">0</b><span>X Wins</span></div>
    <div class="sbox"><b id="draws">0</b><span>Draws</span></div>
    <div class="sbox"><b id="oWins" style="color:var(--o);">0</b><span>O Wins</span></div>
  </div>

  <div id="statusBanner" class="banner">Your turn (X)</div>

  <div class="grid" id="board"></div>

  <button type="button" class="btn" id="resetBtn">New Round</button>
</div>

<script>
$persistenceJs
</script>

<script>
(function(){
  const TABLE = "$tableJs";
  const hasBridge = typeof window.ForgeLocal !== "undefined";
  const FALLBACK_KEY = "forgelocal_ttt_" + TABLE;
  window.FORGE_STORAGE_CONTRACT = { tables: ["$tableJs"], storageKeys: ["forgelocal_ttt_$tableJs"] };
$SAVE_ERROR_SNIPPET
  const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: FALLBACK_KEY });
  const LINES = [[0,1,2],[3,4,5],[6,7,8],[0,3,6],[1,4,7],[2,5,8],[0,4,8],[2,4,6]];

  let cells = Array(9).fill("");
  let turn = "X";
  let vsAi = true;
  let winLine = null;
  let locked = false;

  function checkWinner(b) {
    for (const line of LINES) {
      const [a,c,d] = line;
      if (b[a] && b[a] === b[c] && b[a] === b[d]) return { winner: b[a], line };
    }
    if (b.every(v => v)) return { winner: "DRAW", line: [] };
    return null;
  }

  function bestAiMove(b) {
    function minimax(state, isMax) {
      const res = checkWinner(state);
      if (res) return res.winner === "O" ? 10 : (res.winner === "X" ? -10 : 0);
      let best = isMax ? -99 : 99;
      for (let i = 0; i < 9; i++) {
        if (!state[i]) {
          state[i] = isMax ? "O" : "X";
          const val = minimax(state, !isMax);
          state[i] = "";
          best = isMax ? Math.max(best, val) : Math.min(best, val);
        }
      }
      return best;
    }
    let bestScore = -99, move = -1;
    for (let i = 0; i < 9; i++) {
      if (!b[i]) {
        b[i] = "O";
        const sc = minimax(b, false);
        b[i] = "";
        if (sc > bestScore) { bestScore = sc; move = i; }
      }
    }
    return move;
  }

  function saveResult(winner) {
    const label = winner === "DRAW" ? "Draw" : (winner + " Won");
    const res = store.add(label, vsAi ? "vs AI" : "2P", "Done");
    if (!res.ok) forgeShowSaveError(store, res);
  }

  function loadScores() {
    store.loadRecords();
  }

  store.onChange(function(rows) {
    let x = 0, o = 0, d = 0;
    rows.forEach(r => {
      const t = String(r.title || "");
      if (t.startsWith("X")) x++; else if (t.startsWith("O")) o++; else if (t.includes("Draw")) d++;
    });
    document.getElementById("xWins").textContent = x;
    document.getElementById("oWins").textContent = o;
    document.getElementById("draws").textContent = d;
  });

  function render() {
    const board = document.getElementById("board");
    board.innerHTML = cells.map((v, i) => {
      const isWin = winLine && winLine.includes(i);
      return '<button type="button" class="cell ' + v + (isWin ? ' win' : '') + '" data-idx="' + i + '" aria-label="Cell ' + (i+1) + '">' + v + '</button>';
    }).join("");
    board.querySelectorAll(".cell").forEach(b => b.addEventListener("click", () => handleMove(parseInt(b.getAttribute("data-idx"), 10))));
  }

  function handleMove(idx) {
    if (locked || cells[idx] || winLine) return;
    cells[idx] = turn;
    const res = checkWinner(cells);
    if (res) {
      winLine = res.line;
      document.getElementById("statusBanner").textContent = res.winner === "DRAW" ? "It's a Draw!" : (res.winner + " Wins!");
      saveResult(res.winner);
      render();
      return;
    }
    turn = turn === "X" ? "O" : "X";
    if (vsAi && turn === "O") {
      locked = true;
      document.getElementById("statusBanner").textContent = "Local AI thinking...";
      render();
      setTimeout(() => {
        const mv = bestAiMove(cells);
        if (mv >= 0) cells[mv] = "O";
        locked = false;
        const aiRes = checkWinner(cells);
        if (aiRes) {
          winLine = aiRes.line;
          document.getElementById("statusBanner").textContent = aiRes.winner === "DRAW" ? "It's a Draw!" : "Local AI (O) Wins!";
          saveResult(aiRes.winner);
        } else {
          turn = "X";
          document.getElementById("statusBanner").textContent = "Your turn (X)";
        }
        render();
      }, 220);
    } else {
      document.getElementById("statusBanner").textContent = "Player " + turn + "'s turn";
      render();
    }
  }

  function resetRound() {
    cells = Array(9).fill(""); turn = "X"; winLine = null; locked = false;
    document.getElementById("statusBanner").textContent = vsAi ? "Your turn (X)" : "Player X's turn";
    render();
  }

  document.getElementById("resetBtn").addEventListener("click", resetRound);
  document.getElementById("themeBtn").addEventListener("click", () => document.body.classList.toggle("dark"));
  document.getElementById("modeAiBtn").addEventListener("click", () => {
    vsAi = true;
    document.getElementById("modeAiBtn").classList.add("active");
    document.getElementById("mode2pBtn").classList.remove("active");
    resetRound();
  });
  document.getElementById("mode2pBtn").addEventListener("click", () => {
    vsAi = false;
    document.getElementById("mode2pBtn").classList.add("active");
    document.getElementById("modeAiBtn").classList.remove("active");
    resetRound();
  });

  loadScores();
  render();
})();
</script>
</body>
</html>
""".trimIndent()

    fun generateNotepadHtml(titleEsc: String, subtitleEsc: String, tableJs: String, persistenceJs: String = ForgePersistenceJs.loadFromModulePaths()): String = """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
<title>$titleEsc</title>
<style>
  :root { --bg:#F6F4EE; --surface:#FFFFFF; --soft:#EFECE3; --primary:#2E6B57; --text:#1B2420; --muted:#5B6862; --border:rgba(27,36,32,0.12); }
  body.dark { --bg:#121715; --surface:#1B221F; --soft:#252F2B; --text:#F2F5F3; --muted:#9AAFA6; --border:rgba(255,255,255,0.12); }
  * { box-sizing:border-box; }
  html, body { margin:0; padding:0; background:var(--bg); color:var(--text); font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif; min-height:100vh; }
  .shell { max-width:600px; margin:0 auto; padding:16px 16px 32px; display:flex; flex-direction:column; gap:14px; }
  .card { background:var(--surface); border:1px solid var(--border); border-radius:20px; padding:16px; display:flex; flex-direction:column; gap:10px; }
  .row-between { display:flex; justify-content:space-between; align-items:center; gap:8px; }
  .field { width:100%; min-height:46px; padding:11px 14px; border-radius:14px; border:1px solid var(--border); background:var(--bg); color:var(--text); font-size:15px; font-family:inherit; }
  textarea.field { min-height:104px; resize:vertical; }
  .chips { display:flex; flex-wrap:wrap; gap:8px; }
  .chip { min-height:40px; padding:6px 14px; border-radius:999px; border:1px solid var(--border); background:var(--soft); color:var(--text); font-weight:600; font-size:13px; cursor:pointer; }
  .chip.active { background:var(--primary); color:#fff; border-color:var(--primary); }
  .btn { min-height:48px; border-radius:14px; border:none; background:var(--primary); color:#fff; font-weight:700; font-size:15px; cursor:pointer; }
  .note { background:var(--soft); border:1px solid var(--border); border-radius:16px; padding:12px 14px; display:flex; flex-direction:column; gap:6px; }
  .note-head { display:flex; justify-content:space-between; align-items:center; gap:8px; }
  .pill { font-size:11px; font-weight:700; padding:2px 9px; border-radius:999px; background:color-mix(in srgb,var(--primary) 15%,transparent); color:var(--primary); }
</style>
</head>
<body>
<div class="shell">
  <div class="row-between">
    <div>
      <h1 style="margin:0;font-size:19px;">$titleEsc</h1>
      <div style="font-size:12px;color:var(--muted);">$subtitleEsc</div>
    </div>
    <button type="button" class="chip" id="themeBtn">◐</button>
  </div>

  <div class="card">
    <form id="noteForm" style="display:flex;flex-direction:column;gap:10px;">
      <input id="noteTitle" class="field" placeholder="Note title..." required />
      <textarea id="noteBody" class="field" placeholder="Write privately offline..."></textarea>
      <div class="chips" id="tagRow"></div>
      <button type="submit" class="btn">Save Note Offline</button>
    </form>
  </div>

  <div class="card">
    <input id="searchBox" class="field" type="search" placeholder="Filter saved notes..." />
    <div id="notesList" style="display:flex;flex-direction:column;gap:10px;"></div>
  </div>
</div>
<script>
$persistenceJs
</script>

<script>
(function(){
  const TABLE = "$tableJs";
  const hasBridge = typeof window.ForgeLocal !== "undefined";
  const FALLBACK_KEY = "forgelocal_notes_" + TABLE;
  window.FORGE_STORAGE_CONTRACT = { tables: ["$tableJs"], storageKeys: ["forgelocal_notes_$tableJs"] };
$SAVE_ERROR_SNIPPET
  const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: FALLBACK_KEY });
  let noteRows = [];
  store.onChange(function(rows) { noteRows = rows; renderNotes(); });
  const TAGS = ["Note", "Idea", "Draft", "Pinned"];
  let selectedTag = "Note";
  let query = "";

  function esc(s){ return String(s||"").replace(/&/g,"&amp;").replace(/</g,"&lt;").replace(/>/g,"&gt;"); }

  function renderTags(){
    const row = document.getElementById("tagRow");
    row.innerHTML = TAGS.map(t => '<button type="button" class="chip ' + (selectedTag===t?'active':'') + '" data-t="'+t+'">'+t+'</button>').join("");
    row.querySelectorAll(".chip").forEach(b => b.addEventListener("click", () => { selectedTag = b.getAttribute("data-t"); renderTags(); }));
  }

  function loadNotes(){
    store.loadRecords();
  }

  function renderNotes(){
    const rows = noteRows;
    const filtered = rows.filter(r => !query || String(r.title||"").toLowerCase().includes(query.toLowerCase()));
    const box = document.getElementById("notesList");
    if (!filtered.length) {
      box.innerHTML = '<div style="color:var(--muted);font-size:13px;text-align:center;padding:12px;">No notes saved yet.</div>';
      return;
    }
    box.innerHTML = filtered.map(r => {
      const parts = String(r.title||"").split(" — ");
      const head = parts[0] || "Note";
      const body = parts.slice(1).join(" — ");
      return '<div class="note"><div class="note-head"><strong>' + esc(head) + '</strong><span class="pill">' + esc(r.priority || "Note") + '</span></div>' +
             (body ? '<div style="font-size:13px;color:var(--muted);white-space:pre-wrap;">' + esc(body) + '</div>' : '') +
             '<div class="row-between"><span style="font-size:11px;color:var(--muted);">' + esc(String(r.created_at||"").slice(0,10)) + '</span>' +
             '<button type="button" class="chip" data-del="'+r.id+'" style="min-height:36px;">Delete</button></div></div>';
    }).join("");
    box.querySelectorAll("[data-del]").forEach(b => b.addEventListener("click", () => {
      const id = Number(b.getAttribute("data-del"));
      const res = store.remove(id);
      if (!res.ok) forgeShowSaveError(store, res);
    }));
  }

  document.getElementById("noteForm").addEventListener("submit", e => {
    e.preventDefault();
    const t = document.getElementById("noteTitle").value.trim();
    const b = document.getElementById("noteBody").value.trim();
    if (!t) return;
    const combined = b ? (t + " — " + b) : t;
    const res = store.add(combined, selectedTag, "Open");
    if (res.ok) {
      document.getElementById("noteTitle").value = "";
      document.getElementById("noteBody").value = "";
    } else {
      forgeShowSaveError(store, res);
    }
  });

  document.getElementById("searchBox").addEventListener("input", e => { query = e.target.value || ""; renderNotes(); });
  document.getElementById("themeBtn").addEventListener("click", () => document.body.classList.toggle("dark"));
  renderTags();
  loadNotes();
})();
</script>
</body>
</html>
""".trimIndent()
}
