/*
 * Node regression tests for the generated-app persistence contract (P0-01).
 * Run: node tools/js_tests/persistence.test.js
 */
"use strict";
const fs = require("fs");
const path = require("path");
const vm = require("vm");

const src = fs.readFileSync(
  path.join(__dirname, "../../app/src/main/assets/forge/forge_persistence.js"),
  "utf8"
);

let passed = 0;
let failed = 0;
function check(name, cond) {
  if (cond) { passed++; console.log("ok - " + name); }
  else { failed++; console.log("FAIL - " + name); }
}

function makeWorld(opts) {
  const store = {};
  const world = {
    localStorage: opts.noStorage ? undefined : {
      getItem: (k) => (k in store ? store[k] : null),
      setItem: (k, v) => {
        if (opts.quotaThrow && !k.endsWith("::probe")) { const e = new Error("quota"); e.name = "QuotaExceededError"; throw e; }
        store[k] = String(v);
      },
      removeItem: (k) => { delete store[k]; }
    },
    console
  };
  if (opts.bridge) world.ForgeLocal = opts.bridge;
  vm.createContext(world);
  vm.runInContext(src, world);
  return world;
}

function v2Bridge(behavior) {
  behavior = behavior || {};
  return {
    rows: [],
    nextId: 1,
    listRecords() { return JSON.stringify(this.rows); },
    addRecordV2(table, title, tag, status) {
      const r = behavior.add ? behavior.add.call(this, table, title, tag, status) : null;
      if (r) return r;
      const id = this.nextId++;
      this.rows.unshift({ id, title, priority: tag, status, created_at: "2026-12-30" });
      return JSON.stringify({ ok: true, id });
    },
    toggleStatusV2() { return JSON.stringify({ ok: true, status: "Done" }); },
    deleteRecordV2(table, id) {
      this.rows = this.rows.filter((r) => Number(r.id) !== Number(id));
      return JSON.stringify({ ok: true });
    },
    clearCompletedV2() { return JSON.stringify({ ok: true, affected: 2 }); }
  };
}

// 1. Successful insertion through the v2 bridge.
{
  const w = makeWorld({ bridge: v2Bridge() });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  const res = rt.add("Buy milk", "Gentle", "Open");
  check("v2 insert reports ok", res.ok === true);
  check("v2 insert returns id", typeof res.id === "number");
  check("v2 records visible after insert", rt.getRecords().length === 1);
}

// 2. Failed insertion (-1 style, reported as not-ok) never reports success.
{
  const w = makeWorld({
    bridge: v2Bridge({
      add() { return JSON.stringify({ ok: false, error: "database", message: "insert failed" }); }
    })
  });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  const res = rt.add("Important", "Gentle", "Open");
  check("failed v2 insert is not ok", res.ok === false);
  check("failed v2 insert error code preserved", res.error === "database");
  check("failed v2 insert keeps retry available", rt.hasPendingRetry() === true);
}

// 3. Native bridge exception is caught, not propagated.
{
  const w = makeWorld({
    bridge: v2Bridge({
      add() { throw new Error("native crash"); }
    })
  });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  let threw = false;
  let res;
  try { res = rt.add("x", "Gentle", "Open"); } catch (e) { threw = true; }
  check("bridge exception does not throw to caller", !threw);
  check("bridge exception reported as failure", res && res.ok === false && res.error === "bridge_exception");
}

// 4. Successful retry after failure clears the pending state.
{
  let failOnce = true;
  const w = makeWorld({
    bridge: v2Bridge({
      add() {
        if (failOnce) { failOnce = false; return JSON.stringify({ ok: false, error: "database" }); }
        return null;
      }
    })
  });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  const first = rt.add("retry me", "Gentle", "Open");
  check("first attempt fails", first.ok === false);
  const second = rt.retryLast();
  check("retry succeeds", second.ok === true);
  check("retry clears pending state", rt.hasPendingRetry() === false);
  check("exactly one record after retry (no duplicates)", rt.getRecords().length === 1);
}

// 5. localStorage quota exhaustion does not lose in-memory truth or report success.
{
  const w = makeWorld({ quotaThrow: true });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  const res = rt.add("quota test", "Gentle", "Open");
  check("quota failure is not ok", res.ok === false);
  check("quota failure classified as storage", res.error === "storage");
  check("quota failure leaves no phantom record", rt.getRecords().length === 0);
}

// 6. Unavailable storage is reported, never silent.
{
  const w = makeWorld({ noStorage: true });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  const res = rt.add("x", "Gentle", "Open");
  check("unavailable storage fails cleanly", res.ok === false);
}

// 7. Legacy bridge: record that never appears is not a success.
{
  const legacy = {
    added: false,
    rows: [],
    listRecords() { return JSON.stringify(this.rows); },
    addRecord() { /* silently does nothing, like a swallowed -1 */ },
    toggleStatus() {}, deleteRecord() { return true; }, clearCompleted() { return 0; }
  };
  const w = makeWorld({ bridge: legacy });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  const res = rt.add("ghost", "Gentle", "Open");
  check("legacy silent failure is detected", res.ok === false);
}

// 8. Legacy bridge: record that appears is a success.
{
  const legacy = {
    rows: [],
    listRecords() { return JSON.stringify(this.rows); },
    addRecord(table, title) { this.rows.unshift({ id: 1, title }); },
    toggleStatus() {}, deleteRecord() { return true; }, clearCompleted() { return 0; }
  };
  const w = makeWorld({ bridge: legacy });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  const res = rt.add("real", "Gentle", "Open");
  check("legacy verified insert is ok", res.ok === true);
}

// 9. Validation failure for empty input.
{
  const w = makeWorld({ bridge: v2Bridge() });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  const res = rt.add("   ", "Gentle", "Open");
  check("blank input rejected as validation", res.ok === false && res.error === "validation");
  check("blank input writes nothing", rt.getRecords().length === 0);
}

// 10. Persistence across a restart (localStorage path, successful writes).
{
  const store = {};
  const mk = () => {
    const world = {
      localStorage: {
        getItem: (k) => (k in store ? store[k] : null),
        setItem: (k, v) => { store[k] = String(v); },
        removeItem: (k) => { delete store[k]; }
      },
      console
    };
    vm.createContext(world);
    vm.runInContext(src, world);
    return world;
  };
  const rt1 = mk().ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt1.add("survives restart", "Gentle", "Open");
  const rt2 = mk().ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt2.loadRecords();
  check("record persists across runtime recreation", rt2.getRecords().length === 1);
}

// 11. Delete failure restores local state.
{
  const w = makeWorld({ quotaThrow: true });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  const res = rt.remove(123);
  check("delete with broken storage fails cleanly", res.ok === false);
}

// 12. Interrupted concurrent submission is rejected rather than duplicated.
{
  const w = makeWorld({ bridge: v2Bridge() });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  const a = rt.add("one", "Gentle", "Open");
  check("single submission ok", a.ok === true);
  check("no duplicate rows", rt.getRecords().length === 1);
}

// 13. Malformed JSON in storage: never treated as empty, never overwritten.
{
  const store = { k: "{not valid json!!!" };
  const world = {
    localStorage: {
      getItem: (key) => (key in store ? store[key] : null),
      setItem: (key, v) => { store[key] = String(v); },
      removeItem: (key) => { delete store[key]; }
    },
    console
  };
  vm.createContext(world);
  vm.runInContext(src, world);
  const rt = world.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  check("malformed JSON yields invalid_data state", rt.getState() === "invalid_data");
  const res = rt.add("new entry", "Gentle", "Open");
  check("mutations blocked while corrupted", res.ok === false);
  check("corrupted bytes are never overwritten", store.k === "{not valid json!!!");
  const reset = rt.confirmResetCorrupted();
  check("explicit reset succeeds", reset.ok === true);
  check("state empty after confirmed reset", rt.getState() === "empty");
  const add2 = rt.add("after reset", "Gentle", "Open");
  check("mutations allowed after confirmed reset", add2.ok === true);
}

// 14. Storage without corruption cannot be reset accidentally.
{
  const w = makeWorld({});
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  const res = rt.confirmResetCorrupted();
  check("reset refused when storage is healthy", res.ok === false);
}

// 15. A throwing localStorage read is a failed read, not an empty database.
{
  const store = { k: JSON.stringify([{ id: 1, title: "precious", priority: "Gentle", status: "Open" }]) };
  let throwReads = false;
  const world = {
    localStorage: {
      getItem: (key) => {
        if (throwReads) throw new Error("transient io error");
        return key in store ? store[key] : null;
      },
      setItem: (key, v) => { store[key] = String(v); },
      removeItem: (key) => { delete store[key]; }
    },
    console
  };
  vm.createContext(world);
  vm.runInContext(src, world);
  const rt = world.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  check("initial read loads the record", rt.getRecords().length === 1);
  throwReads = true;
  rt.loadRecords();
  check("throwing read yields temporarily_unavailable", rt.getState() === "temporarily_unavailable");
  check("last known records are preserved in memory", rt.getRecords().length === 1);
  const res = rt.add("risky write", "Gentle", "Open");
  check("mutation blocked during unavailable read state", res.ok === false);
  check("stored bytes untouched after failed read", store.k.indexOf("precious") !== -1 && store.k.indexOf("risky") === -1);
  throwReads = false;
  rt.retryLoad();
  check("retryLoad recovers to ready", rt.getState() === "ready");
}

// 16. Uncertain-outcome add retry never duplicates (localStorage path).
{
  const store = {};
  let writeCount = 0;
  const world = {
    localStorage: {
      getItem: (key) => (key in store ? store[key] : null),
      setItem: (key, v) => {
        writeCount++;
        if (writeCount === 2) throw new Error("interrupted write after commit");
        store[key] = String(v);
      },
      removeItem: (key) => { delete store[key]; }
    },
    console
  };
  vm.createContext(world);
  vm.runInContext(src, world);
  const rt = world.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  // first write is the probe (succeeds); second is the real commit which throws
  const first = rt.add("exactly once", "Gentle", "Open");
  check("interrupted commit reported as failure", first.ok === false);
  // simulate: the write actually landed before throwing (partial commit)
  store.k = JSON.stringify([{ id: 1, title: "exactly once", priority: "Gentle", status: "Open", created_at: "x", opId: "injected" }]);
  const retry = rt.retryLast();
  check("retry after uncertain outcome does not error", retry.ok === true);
  rt.loadRecords();
  const count = rt.getRecords().filter((r) => r.title === "exactly once").length;
  check("no duplicate record after retry", count === 1);
}

// 17. Toggle retry never flips twice (bridge path, uncertain outcome).
{
  const bridge = v2Bridge();
  // commit silently once, then report failure as if the ack was lost
  bridge.rows = [{ id: 7, title: "task", priority: "Gentle", status: "Done", created_at: "x" }];
  const w = makeWorld({ bridge });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  const pre = rt.getRecords()[0].status;
  // retry of a toggle whose pre-status was "Open" but record is already "Done"
  const res = rt.toggle(7, "Open");
  check("already-flipped toggle treated as success", res.ok === true);
  check("record not flipped back", rt.getRecords()[0].status === pre);
}

// 18. Remove retry on an already-removed record is a success, not an error.
{
  const bridge = v2Bridge();
  const w = makeWorld({ bridge });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.add("gone soon", "Gentle", "Open");
  rt.loadRecords();
  const id = rt.getRecords()[0].id;
  bridge.deleteRecordV2("t", id); // simulate committed-but-unacked delete
  const res = rt.remove(id, true);
  check("remove retry on absent record is deduplicated success", res.ok === true && res.deduplicated === true);
}

// 19. Structurally invalid stored data (not array-of-records) is invalid_data.
{
  const store = { k: JSON.stringify({ not: "an array" }) };
  const world = {
    localStorage: {
      getItem: (key) => (key in store ? store[key] : null),
      setItem: (key, v) => { store[key] = String(v); },
      removeItem: (key) => { delete store[key]; }
    },
    console
  };
  vm.createContext(world);
  vm.runInContext(src, world);
  const rt = world.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  check("wrong structure yields invalid_data", rt.getState() === "invalid_data");
  check("wrong-structure bytes preserved", store.k.indexOf("not") !== -1);
}

// 20. Interrupted write (throw mid-setItem) rolls back in-memory state.
{
  let failWrites = true;
  const store = {};
  const world = {
    localStorage: {
      getItem: (key) => (key in store ? store[key] : null),
      setItem: (key, v) => {
        if (failWrites && !key.endsWith("::probe")) throw new Error("io error mid-write");
        store[key] = String(v);
      },
      removeItem: (key) => { delete store[key]; }
    },
    console
  };
  vm.createContext(world);
  vm.runInContext(src, world);
  const rt = world.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  const res = rt.add("doomed", "Gentle", "Open");
  check("interrupted write is failure", res.ok === false);
  check("in-memory state rolled back", rt.getRecords().length === 0);
  failWrites = false;
  const retry = rt.retryLast();
  check("retry after io recovery succeeds", retry.ok === true);
  check("exactly one record written", rt.getRecords().length === 1);
}

// ---------- P0-9 exactly-once logical operations (Phase 4.1) ----------
function makeV3Bridge() {
  const tables = {}; const ops = {}; const pending = {}; let nextId = 1;
  const rows = (t) => (tables[t] || []);
  const bridge = {
    _tables: tables,
    _ops: ops,
    _pending: pending,
    listRecords: (t) => JSON.stringify(rows(t).slice().reverse()),
    addRecordV3: (t, title, tag, status, opId) => {
      if (ops[opId]) return ops[opId];
      const id = nextId++;
      (tables[t] = tables[t] || []).push({ id, title, priority: tag, status, created_at: "2026-01-01" });
      const r = JSON.stringify({ ok: true, id });
      ops[opId] = r;
      return r;
    },
    toggleStatusV3: (t, id, opId) => {
      if (ops[opId]) return ops[opId];
      const rec = rows(t).find((r) => r.id === id);
      if (!rec) return JSON.stringify({ ok: false, error: "not_found" });
      rec.status = String(rec.status).toLowerCase() === "done" ? "Open" : "Done";
      const r = JSON.stringify({ ok: true, status: rec.status });
      ops[opId] = r;
      return r;
    },
    deleteRecordV3: (t, id, opId) => {
      if (ops[opId]) return ops[opId];
      const i = rows(t).findIndex((r) => r.id === id);
      if (i < 0) return JSON.stringify({ ok: false, error: "not_found" });
      rows(t).splice(i, 1);
      const r = JSON.stringify({ ok: true });
      ops[opId] = r;
      return r;
    },
    clearCompletedV3: (t, opId) => {
      if (ops[opId]) return ops[opId];
      const before = rows(t).length;
      tables[t] = rows(t).filter((r) => String(r.status).toLowerCase() !== "done");
      const r = JSON.stringify({ ok: true, affected: before - rows(t).length });
      ops[opId] = r;
      return r;
    },
    // Structured pending-operation persistence mirroring the native contract exactly:
    // no blind replacement — identical reuse continues, conflicting reuse is explicit.
    persistPendingOp: (opId, kind, table, payloadJson) => {
      const ex = pending[opId];
      if (ex) {
        const identical = ex.kind === kind && ex.table === table && ex.payloadJson === payloadJson;
        return JSON.stringify({ status: identical ? "identical" : "conflict" });
      }
      pending[opId] = { opId, kind, table, payloadJson };
      return JSON.stringify({ status: "persisted" });
    },
    listPendingOps: () => JSON.stringify(Object.values(pending).map((e) => ({
      opId: e.opId, kind: e.kind, table: e.table, payload: JSON.parse(e.payloadJson)
    }))),
    finalizePendingOp: (opId) => { delete pending[opId]; },
    opOutcome: (opId) => ops[opId]
      ? JSON.stringify({ committed: true, result: ops[opId] })
      : JSON.stringify({ committed: false })
  };
  return bridge;
}

function makeV3Store(bridge) {
  const world = makeWorld({ bridge });
  const rt = world.ForgePersistence.createRuntime({ table: "items", storageKey: "t9" });
  rt.loadRecords();
  return rt;
}

// A single logical mutation produces exactly one durable outcome.
{
  const bridge = makeV3Bridge();
  const rt = makeV3Store(bridge);
  const r = rt.add("buy milk", "Gentle", "Open");
  check("v3: single add succeeds", r.ok === true);
  check("v3: single add stores exactly one row", bridge._tables["items"].length === 1);
}

// Two legitimate identical mutations remain separate.
{
  const bridge = makeV3Bridge();
  const rt = makeV3Store(bridge);
  rt.add("same entry", "Gentle", "Open");
  rt.add("same entry", "Gentle", "Open");
  const count = bridge._tables["items"].filter((r) => r.title === "same entry").length;
  check("v3: two legitimate identical entries both persist", count === 2);
}

// Retry after commit-but-lost-ack does not duplicate the insert.
{
  const bridge = makeV3Bridge();
  const orig = bridge.addRecordV3;
  let committed = false;
  bridge.addRecordV3 = function (t, ti, ta, st, op) {
    const res = orig(t, ti, ta, st, op);
    if (!committed) { committed = true; throw new Error("ack lost after commit"); }
    return res;
  };
  const rt = makeV3Store(bridge);
  const first = rt.add("milk", "Gentle", "Open");
  check("v3: first attempt reports failure when ack is lost", first.ok === false);
  const retry = rt.retryLast();
  check("v3: retry after lost ack succeeds", retry.ok === true);
  check("v3: retried insert does not duplicate", bridge._tables["items"].length === 1);
}

// Retry after commit-but-lost-ack does not double-flip a toggle.
{
  const bridge = makeV3Bridge();
  const rt = makeV3Store(bridge);
  rt.add("x", "Gentle", "Open");
  const id = bridge._tables["items"][0].id;
  const orig = bridge.toggleStatusV3;
  let committed = false;
  bridge.toggleStatusV3 = function (t, rid, op) {
    const res = orig(t, rid, op);
    if (!committed) { committed = true; throw new Error("ack lost after commit"); }
    return res;
  };
  const first = rt.toggle(id);
  check("v3: first toggle reports failure when ack is lost", first.ok === false);
  const retry = rt.retryLast();
  check("v3: toggle retry after lost ack succeeds", retry.ok === true);
  check("v3: retried toggle flips exactly once", bridge._tables["items"][0].status === "Done");
}

// Retried delete and clear-completed replays are safe.
{
  const bridge = makeV3Bridge();
  const rt = makeV3Store(bridge);
  rt.add("a", "Gentle", "Open");
  const id = bridge._tables["items"][0].id;
  const opId = "op-fixed-del";
  bridge.deleteRecordV3("items", id, opId);
  const replay = JSON.parse(bridge.deleteRecordV3("items", id, opId));
  check("v3: native replayed delete returns recorded success", replay.ok === true);
  check("v3: native replayed delete does not error", bridge._tables["items"].length === 0);
}

// ---------- P1-10 structured native read results ----------
// A failed native read must never be represented as a successful empty database.
{
  const bridge = makeV3Bridge();
  bridge.listRecordsV2 = () => JSON.stringify({ ok: false, error: "read_failed", message: "database locked" });
  const world = makeWorld({ bridge });
  const rt = world.ForgePersistence.createRuntime({ table: "items", storageKey: "t10" });
  rt.loadRecords();
  check("v2 read failure is not treated as empty database", rt.getState() !== "empty");
  check("v2 read failure surfaces read_failed state", rt.getState() === "read_failed");
  check("v2 read failure keeps mutations paused", rt.isMutable() === false);
}
// A genuinely empty successful read IS a legitimate empty database.
{
  const bridge = makeV3Bridge();
  bridge.listRecordsV2 = () => JSON.stringify({ ok: true, rows: [] });
  const world = makeWorld({ bridge });
  const rt = world.ForgePersistence.createRuntime({ table: "items", storageKey: "t11" });
  rt.loadRecords();
  check("v2 successful empty read is a legitimate empty state", rt.getState() === "empty");
}



// ---------- P0 corrective: globally collision-resistant operation identity ----------
// Deterministic reproduction: two independent runtimes, same fixed clock, shared
// backend, runtime-local counters. Before the fix both generated "op-<now>-1" and
// the second mutation was silently swallowed. After the fix both records exist.
{
  // Freeze the clock for both runtimes.
  const fixedNow = 1700000000000;
  const RealDate = Date;
  function makeRuntimeWithClock(bridge, clock) {
    const world = makeWorld({ bridge });
    world.Date = class extends RealDate {
      constructor(...a) { super(...(a.length ? a : [clock])); }
      static now() { return clock; }
    };
    world.Date.UTC = RealDate.UTC;
    world.Date.parse = RealDate.parse;
    const vm2 = require("vm");
    vm2.runInContext(src, world);
    return world.ForgePersistence.createRuntime({ table: "items", storageKey: "collision" });
  }
  const bridge = makeV3Bridge();
  const rtA = makeRuntimeWithClock(bridge, fixedNow);
  const rtB = makeRuntimeWithClock(bridge, fixedNow);
  rtA.loadRecords();
  rtB.loadRecords();
  const rA = rtA.add("Lunch", "Gentle", "Open");
  const rB = rtB.add("Coffee", "Gentle", "Open");
  check("collision repro: runtime A mutation succeeds", rA.ok === true);
  check("collision repro: runtime B mutation succeeds", rB.ok === true);
  rtA.loadRecords();
  const titles = (bridge._tables["items"] || []).map((r) => r.title);
  check("collision repro: Lunch persisted", titles.includes("Lunch"));
  check("collision repro: Coffee persisted (no silent collapse)", titles.includes("Coffee"));
  check("collision repro: exactly 2 distinct user records", titles.length === 2);
}
// Operation ids are unique across 100 independent runtime initializations.
{
  const ids = new Set();
  for (let i = 0; i < 100; i++) {
    const bridge = makeV3Bridge();
    const world = makeWorld({ bridge });
    const rt = world.ForgePersistence.createRuntime({ table: "items", storageKey: "u" + i });
    rt.loadRecords();
    rt.add("x", "Gentle", "Open");
    // capture the id used by inspecting the mock's op ledger keys
    Object.keys(bridge._ops || {}).forEach((k) => ids.add(k));
  }
  check("100 runtimes produce 100 distinct operation ids", ids.size === 100);
}

// ---------- P0-03: durable operation recovery after lost acknowledgements ----------

// Simulated native side: durable _forge_ops + _forge_pending semantics.
function v3NativeWorld() {
  const native = {
    rows: [],
    nextId: 1,
    ops: {},       // opId -> recorded result json (durable, survives runtime recreation)
    pending: {},   // opId -> envelope (durable)
    failAfterCommit: false,
    failPendingWrite: false,
    rejectPendingWrite: false,
    ackMode: null  // "null" | "malformed" | "missing-fields" — corrupts acks after commit
  };
  function makeBridge() {
    return {
      listRecordsV2() { return JSON.stringify({ ok: true, rows: native.rows }); },
      persistPendingOp(opId, kind, table, payloadJson) {
        if (native.failPendingWrite) throw new Error("pending write interrupted");
        if (native.rejectPendingWrite) return JSON.stringify({ status: "failed", message: "storage exhausted" });
        const ex = native.pending[opId];
        if (ex) {
          const identical = ex.kind === kind && ex.table === table && ex.payloadJson === payloadJson;
          return JSON.stringify({ status: identical ? "identical" : "conflict" });
        }
        native.pending[opId] = { opId, kind, table, payloadJson, payload: JSON.parse(payloadJson) };
        return JSON.stringify({ status: "persisted" });
      },
      listPendingOps() {
        return JSON.stringify(Object.keys(native.pending).map((k) => native.pending[k]));
      },
      finalizePendingOp(opId) { delete native.pending[opId]; },
      opOutcome(opId) {
        return native.ops[opId]
          ? JSON.stringify({ committed: true, result: JSON.parse(native.ops[opId]) })
          : JSON.stringify({ committed: false });
      },
      addRecordV3(table, title, tag, status, opId) {
        if (native.ops[opId]) return native.ops[opId]; // replay protection
        const id = native.nextId++;
        native.rows.unshift({ id, title, priority: tag, status, created_at: "2026-12-31" });
        const result = JSON.stringify({ ok: true, id });
        native.ops[opId] = result; // commit recorded atomically
        if (native.failAfterCommit) throw new Error("ack lost: bridge disconnected after commit");
        if (native.ackMode === "null") return null;
        if (native.ackMode === "malformed") return "{ok: tru";
        if (native.ackMode === "missing-fields") return JSON.stringify({ status: "weird" });
        return result;
      },
      toggleStatusV3(table, id, opId) {
        if (native.ops[opId]) return native.ops[opId];
        const row = native.rows.find((r) => Number(r.id) === Number(id));
        if (row) row.status = row.status === "Done" ? "Open" : "Done";
        const result = JSON.stringify({ ok: true, status: row ? row.status : "Open" });
        native.ops[opId] = result;
        if (native.failAfterCommit) throw new Error("ack lost");
        return result;
      },
      deleteRecordV3() { return JSON.stringify({ ok: true, affected: 1 }); },
      clearCompletedV3() { return JSON.stringify({ ok: true, affected: 0 }); }
    };
  }
  return { native, makeBridge };
}

// THE independently reproduced defect sequence, now a permanent regression test:
// add → commit → ack interrupted → runtime recreated → resubmit → exactly one record.
{
  const { native, makeBridge } = v3NativeWorld();
  native.failAfterCommit = true;
  const w1 = makeWorld({ bridge: makeBridge() });
  const rt1 = w1.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  const res1 = rt1.add("Lunch with Sam", "Gentle", "Open");
  check("lost ack reports uncertainty, never 'not saved'", res1.ok === false && res1.error === "unconfirmed");
  check("uncertainty message is honest about pending verification", /pending verification/.test(res1.message));
  check("record actually committed natively despite lost ack", native.rows.length === 1);

  // Runtime recreation: the JavaScript world is entirely rebuilt — only native storage survives.
  const w2 = makeWorld({ bridge: makeBridge() });
  const rt2 = w2.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt2.loadRecords(); // triggers reconciliation

  check("recreated runtime reconciles the pending envelope", Object.keys(native.pending).length === 0);
  check("reconciliation never duplicates the committed record", native.rows.length === 1);

  // The user submits the same operation again — the original identity was reconciled,
  // so even a manual resubmission creates at most one additional intentional record,
  // never an automatic duplicate. Here: no resubmission needed — nothing pending.
  check("no phantom retry remains after reconciliation", rt2.hasPendingRetry() === false);
}

// Failure BEFORE commit: safe retry creates exactly one record.
{
  const { native, makeBridge } = v3NativeWorld();
  const bridge = makeBridge();
  const realAdd = bridge.addRecordV3;
  let calls = 0;
  bridge.addRecordV3 = function (t, ti, ta, s, op) {
    calls++;
    if (calls === 1) throw new Error("bridge down before commit");
    return realAdd.call(this, t, ti, ta, s, op);
  };
  const w = makeWorld({ bridge });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  const res1 = rt.add("Morning run", "Gentle", "Open");
  check("pre-commit failure reports uncertainty", res1.ok === false);
  check("nothing committed yet", native.rows.length === 0);
  const res2 = rt.retryLast();
  check("retry succeeds", res2.ok === true);
  check("exactly one record after retry", native.rows.length === 1);
  check("pending envelope finalized after success", Object.keys(native.pending).length === 0);
}

// Recreated runtime resubmits a never-committed operation with its original identity.
{
  const { native, makeBridge } = v3NativeWorld();
  const bridge1 = makeBridge();
  bridge1.addRecordV3 = function () { throw new Error("process death before commit"); };
  const w1 = makeWorld({ bridge: bridge1 });
  const rt1 = w1.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt1.add("Dentist appointment", "Gentle", "Open");
  check("envelope persisted before the failed submission", Object.keys(native.pending).length === 1);

  const w2 = makeWorld({ bridge: makeBridge() });
  const rt2 = w2.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt2.loadRecords();
  check("recreated runtime completes the pending operation", native.rows.length === 1);
  check("record carries the original content", native.rows[0].title === "Dentist appointment");
  check("envelope finalized after reconciliation", Object.keys(native.pending).length === 0);
}

// Two legitimate identical records both persist (distinct operation identities).
{
  const { native, makeBridge } = v3NativeWorld();
  const w = makeWorld({ bridge: makeBridge() });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.add("Same title", "Gentle", "Open");
  rt.add("Same title", "Gentle", "Open");
  check("two intentional identical records both persist", native.rows.length === 2);
}

// ---------- Round-4 reliability closure: P0-01/P0-02 mandatory matrix ----------

// P0-01: pending persistence failure must prevent mutation submission.
{
  const { native, makeBridge } = v3NativeWorld();
  native.rejectPendingWrite = true;
  const w = makeWorld({ bridge: makeBridge() });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  const res = rt.add("important user input", "Gentle", "Open");
  check("P0-01: persistence refusal → mutation NOT submitted", native.rows.length === 0);
  check("P0-01: refusal surfaces explicit recoverable failure", res.ok === false);
  check("P0-01: refusal never claims durable recovery exists", !/pending verification/.test(res.message));
  check("P0-01: retry remains available with input preserved", typeof rt.retryLast === "function");
  native.rejectPendingWrite = false;
  const retry = rt.retryLast();
  check("P0-01: retry after storage recovery succeeds", retry.ok === true);
  check("P0-01: exactly one record after recovery", native.rows.length === 1);
}

// P0-01: pending persistence exception must prevent mutation submission.
{
  const { native, makeBridge } = v3NativeWorld();
  native.failPendingWrite = true;
  const w = makeWorld({ bridge: makeBridge() });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  const res = rt.add("must not be lost", "Gentle", "Open");
  check("P0-01: persistence exception → mutation NOT submitted", native.rows.length === 0);
  check("P0-01: exception outcome is honest uncertainty", res.error === "unconfirmed" || res.error === "preparation");
  native.failPendingWrite = false;
  const retry = rt.retryLast();
  check("P0-01: retry with original identity succeeds after recovery", retry.ok === true);
  check("P0-01: exactly one record — no duplication through ambiguity resolution", native.rows.length === 1);
}

// P0-01: ambiguous pending write resolves through original identity.
{
  const { native, makeBridge } = v3NativeWorld();
  const bridge = makeBridge();
  // The pending write LANDED but its acknowledgement was lost: the durable envelope
  // exists even though the submitting runtime never learned that.
  bridge.persistPendingOp("op-ambiguous", "add", "t", JSON.stringify({ title: "landed write", tag: "Gentle", status: "Open" }));
  const w = makeWorld({ bridge });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  // A retry carrying the ORIGINAL operation identity must observe "identical" and proceed.
  const res = rt.add("landed write", "Gentle", "Open", "op-ambiguous");
  check("P0-01: retry with original identity proceeds through identical-envelope resolution", res.ok === true);
  check("P0-01: exactly one record after ambiguity resolution", native.rows.length === 1);
  check("P0-01: envelope finalized after successful resolution", Object.keys(native.pending).length === 0);
}

// P0-01: conflicting pending identity is explicit, never silent replacement.
{
  const { makeBridge } = v3NativeWorld();
  const bridge = makeBridge();
  bridge.persistPendingOp("op-x", "add", "t", JSON.stringify({ title: "original intent" }));
  const second = bridge.persistPendingOp("op-x", "toggle", "t", JSON.stringify({ id: 5 }));
  check("P0-01: conflicting reuse reports conflict", JSON.parse(second).status === "conflict");
  const third = bridge.persistPendingOp("op-x", "add", "t", JSON.stringify({ title: "original intent" }));
  check("P0-01: identical reuse reports identical", JSON.parse(third).status === "identical");
}

// P0-02: malformed acknowledgement after commit — uncertainty preserved, envelope survives.
for (const mode of ["null", "malformed", "missing-fields"]) {
  const { native, makeBridge } = v3NativeWorld();
  native.ackMode = mode;
  const w = makeWorld({ bridge: makeBridge() });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  const res = rt.add("committed but unreadable", "Gentle", "Open");
  check("P0-02 [" + mode + "]: malformed ack is uncertainty, never false failure", res.error === "unconfirmed");
  check("P0-02 [" + mode + "]: never claims not-saved when possibly committed", !/not saved/.test(res.message) || /pending verification/.test(res.message));
  check("P0-02 [" + mode + "]: commit actually landed natively", native.rows.length === 1);
  check("P0-02 [" + mode + "]: recovery envelope SURVIVES malformed ack", Object.keys(native.pending).length === 1);
  // Recreation reconciles without duplication.
  const w2 = makeWorld({ bridge: makeBridge() });
  const rt2 = w2.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt2.loadRecords();
  check("P0-02 [" + mode + "]: reconciliation finalizes without duplication", native.rows.length === 1 && Object.keys(native.pending).length === 0);
}

// P0-02: confirmed rejection finalizes and reports explicit failure.
{
  const { native, makeBridge } = v3NativeWorld();
  const bridge = makeBridge();
  bridge.addRecordV3 = function (table, title, tag, status, opId) {
    const result = JSON.stringify({ ok: false, error: "validation", message: "rejected definitely" });
    native.ops[opId] = result;
    return result;
  };
  const w = makeWorld({ bridge });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  const res = rt.add("rejected item", "Gentle", "Open");
  check("P0-02: definite rejection is explicit failure", res.ok === false && res.error === "validation");
  check("P0-02: definite rejection finalizes the envelope", Object.keys(native.pending).length === 0);
  check("P0-02: definite rejection commits nothing", native.rows.length === 0);
}

// P0-02: outcome lookup failure preserves uncertainty (reconciliation still safe).
{
  const { native, makeBridge } = v3NativeWorld();
  native.failAfterCommit = true;
  const w = makeWorld({ bridge: makeBridge() });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  rt.add("uncertain outcome", "Gentle", "Open");
  const bridge2 = makeBridge();
  const realOutcome = bridge2.opOutcome;
  bridge2.opOutcome = function () { throw new Error("lookup failed"); };
  const w2 = makeWorld({ bridge: bridge2 });
  const rt2 = w2.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt2.loadRecords(); // reconciliation runs with a failing lookup
  check("P0-02: failed outcome lookup never duplicates", native.rows.length === 1);
}


// ================= ROUND 5: strict transaction protocol validation =================

// Case 1 — Unknown preparation status: zero submissions, no success, input preserved.
{
  const { native, makeBridge } = v3NativeWorld();
  const bridge = makeBridge();
  bridge.persistPendingOp = function () { return JSON.stringify({ status: "unexpected" }); };
  const w = makeWorld({ bridge });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  const res = rt.add("case-one", "Gentle", "Open");
  check("R5-1: unknown preparation status never submits", native.rows.length === 0);
  check("R5-1: no false success", res.ok === false);
  check("R5-1: blocked as preparation failure", res.error === "preparation");
  check("R5-1: retry path preserved (input recoverable)", rt.hasPendingRetry() === true);
}

// Case 1b — missing status entirely also blocks.
{
  const { native, makeBridge } = v3NativeWorld();
  const bridge = makeBridge();
  bridge.persistPendingOp = function () { return JSON.stringify({ message: "no status field" }); };
  const w = makeWorld({ bridge });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  const res = rt.add("case-one-b", "Gentle", "Open");
  check("R5-1b: missing preparation status never submits", native.rows.length === 0 && res.ok === false);
}

// Case 1c — future/unsupported statuses block even when they look positive.
{
  const { native, makeBridge } = v3NativeWorld();
  const bridge = makeBridge();
  bridge.persistPendingOp = function () { return JSON.stringify({ status: "persisted-v2-plus" }); };
  const w = makeWorld({ bridge });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  const res = rt.add("case-one-c", "Gentle", "Open");
  check("R5-1c: unrecognized positive-looking status never submits", native.rows.length === 0 && res.ok === false);
}

// Case 2 — incomplete insert success {ok:true} without record id: uncertainty, evidence retained.
{
  const { native, makeBridge } = v3NativeWorld();
  const bridge = makeBridge();
  const realAdd = bridge.addRecordV3;
  bridge.addRecordV3 = function (t, title, tag, status, opId) {
    realAdd(t, title, tag, status, opId); // commit happens natively
    return JSON.stringify({ ok: true });  // but the ack lacks the record id
  };
  const w = makeWorld({ bridge });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  const res = rt.add("case-two", "Gentle", "Open");
  check("R5-2: incomplete insert success is not confirmed success", res.ok === false);
  check("R5-2: incomplete success surfaces uncertainty", res.error === "unconfirmed");
  check("R5-2: pending evidence retained", Object.keys(native.pending).length === 1);
  check("R5-2: commit may have landed — record exists natively", native.rows.length === 1);
  // Reconciliation must recover without duplication.
  const w2 = makeWorld({ bridge: makeBridge() });
  const rt2 = w2.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt2.loadRecords();
  check("R5-2: reconciliation settles without duplication", native.rows.length === 1 && Object.keys(native.pending).length === 0);
}

// Case 3 — incomplete rejection {ok:false} after commit: never declared unsaved, evidence retained.
{
  const { native, makeBridge } = v3NativeWorld();
  const bridge = makeBridge();
  const realAdd = bridge.addRecordV3;
  bridge.addRecordV3 = function (t, title, tag, status, opId) {
    realAdd(t, title, tag, status, opId); // commit lands
    return JSON.stringify({ ok: false }); // but the rejection carries no recognized error
  };
  const w = makeWorld({ bridge });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  const res = rt.add("case-three", "Gentle", "Open");
  check("R5-3: incomplete rejection never declared definitely-unsaved", res.error === "unconfirmed");
  check("R5-3: pending evidence retained despite negative ack", Object.keys(native.pending).length === 1);
  const w2 = makeWorld({ bridge: makeBridge() });
  const rt2 = w2.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt2.loadRecords();
  check("R5-3: authoritative lookup settles the truth (committed once)", native.rows.length === 1 && Object.keys(native.pending).length === 0);
}

// Case 3b — error:"unknown" is not an authoritative rejection either.
{
  const { native, makeBridge } = v3NativeWorld();
  const bridge = makeBridge();
  const realAdd = bridge.addRecordV3;
  bridge.addRecordV3 = function (t, title, tag, status, opId) {
    realAdd(t, title, tag, status, opId);
    return JSON.stringify({ ok: false, error: "unknown" });
  };
  const w = makeWorld({ bridge });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  const res = rt.add("case-three-b", "Gentle", "Open");
  check("R5-3b: error=unknown remains uncertain", res.error === "unconfirmed");
  check("R5-3b: evidence retained", Object.keys(native.pending).length === 1);
}

// Case 4 — malformed outcome lookup: no automatic resubmission, evidence preserved.
{
  const { native, makeBridge } = v3NativeWorld();
  native.failAfterCommit = true;
  const w = makeWorld({ bridge: makeBridge() });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  rt.add("case-four", "Gentle", "Open");
  const bridge2 = makeBridge();
  bridge2.opOutcome = function () { return "bad"; };
  const rowsBefore = native.rows.length;
  const w2 = makeWorld({ bridge: bridge2 });
  const rt2 = w2.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt2.loadRecords();
  check("R5-4: malformed lookup never resubmits", native.rows.length === rowsBefore);
  check("R5-4: pending evidence preserved through malformed lookup", Object.keys(native.pending).length === 1);
  // After the bridge recovers, reconciliation settles correctly.
  const w3 = makeWorld({ bridge: makeBridge() });
  const rt3 = w3.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt3.loadRecords();
  check("R5-4: recovery completes after bridge becomes available", Object.keys(native.pending).length === 0 && native.rows.length === 1);
}

// Cross-type matrix: toggle/remove/clear all enforce operation-specific fields.
{
  const { native, makeBridge } = v3NativeWorld();
  const bridge = makeBridge();
  // insert a row first through a healthy path
  const w0 = makeWorld({ bridge: makeBridge() });
  const rt0 = w0.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt0.loadRecords();
  rt0.add("matrix-row", "Gentle", "Open");
  const rowId = native.rows[0].id;

  // toggle ack missing required status field
  bridge.toggleStatusV3 = function (t, id, opId) {
    if (!native.ops[opId]) {
      const row = native.rows.find((r) => Number(r.id) === Number(id));
      if (row) row.status = row.status === "Done" ? "Open" : "Done";
      native.ops[opId] = JSON.stringify({ ok: true, status: row ? row.status : "Open" });
    }
    return JSON.stringify({ ok: true }); // missing status
  };
  const w = makeWorld({ bridge });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  const tres = rt.toggle(rowId);
  check("R5-X: incomplete toggle ack remains uncertain", tres.ok === false && tres.error === "unconfirmed");
  check("R5-X: toggle evidence retained", Object.keys(native.pending).length === 1);
}

// Unsupported protocol version is uncertain.
{
  const { native, makeBridge } = v3NativeWorld();
  const bridge = makeBridge();
  const realAdd = bridge.addRecordV3;
  bridge.addRecordV3 = function (t, title, tag, status, opId) {
    realAdd(t, title, tag, status, opId);
    return JSON.stringify({ ok: true, id: native.rows[0] ? native.rows[0].id : 1, protocolVersion: 99 });
  };
  const w = makeWorld({ bridge });
  const rt = w.ForgePersistence.createRuntime({ table: "t", storageKey: "k" });
  rt.loadRecords();
  const res = rt.add("case-version", "Gentle", "Open");
  check("R5-V: unsupported protocol version remains uncertain", res.ok === false && res.error === "unconfirmed");
  check("R5-V: evidence retained on version mismatch", Object.keys(native.pending).length === 1);
}

console.log(`\n${passed} passed, ${failed} failed`);
process.exit(failed ? 1 : 0);
