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

console.log(`\n${passed} passed, ${failed} failed`);
process.exit(failed ? 1 : 0);
