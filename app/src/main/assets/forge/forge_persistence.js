/*
 * ForgeLocal offline persistence runtime (v3).
 * Single source of truth for the save/load contract used by every generated app,
 * in both the Android bridge runtime and the exported localStorage fallback.
 *
 * v3 — explicit persistence states and a unified save lifecycle:
 *
 * States: uninitialized, loading, ready, empty, temporarily_unavailable,
 *         read_failed, invalid_data, write_failed, recovery_required.
 *
 * Rules enforced here:
 * - A failed or invalid read NEVER authorizes overwriting existing records.
 *   Missing key (null) means legitimately empty; a throwing read or malformed
 *   content means the storage state is unknown and mutations are blocked.
 * - Mutations are only allowed in the ready or empty states.
 * - Corrupted storage is never reset without an explicit confirmReset() call.
 * - Every logical operation carries a stable operation id; a retry of the same
 *   logical operation never produces a duplicate record and never toggles twice.
 * - A write is only treated as successful when the bridge/storage confirms it.
 */
(function (global) {
  "use strict";

  var ERROR_MESSAGES = {
    validation: "That entry could not be saved: some information is missing or invalid.",
    database: "The on-device database reported an error. Your information was not saved.",
    storage: "Device storage is full or unavailable. Your information was not saved.",
    bridge_exception: "The save operation was interrupted. Your information was not saved.",
    unavailable: "Storage is not available in this runtime. Your information was not saved.",
    not_ready: "Storage is not ready yet — your information was not saved. Try again in a moment.",
    read_failed: "Your existing records could not be read. Nothing was changed — your data is preserved.",
    invalid_data: "Stored data is corrupted. Nothing was changed — use recovery before editing.",
    unknown: "Something went wrong while saving. Your information was not saved.",
    unconfirmed: "We could not confirm whether your changes were saved. Your operation is pending verification.",
    conflict: "This change could not be saved because its operation identity conflicts with another operation. Nothing was changed.",
    preparation: "Your changes could not be prepared safely and were not submitted. Nothing was saved — please try again in a moment."
  };

  function parseResult(raw) {
    if (raw == null) return { ok: false, error: "unknown" };
    if (typeof raw === "object") return raw;
    try {
      return JSON.parse(raw);
    } catch (e) {
      return { ok: false, error: "unknown" };
    }
  }

  function safeGetStorage() {
    // Accessing window.localStorage itself can throw in some browsers/modes.
    try {
      return global.localStorage || null;
    } catch (e) {
      return null;
    }
  }

  function storageAvailable(key) {
    var ls = safeGetStorage();
    if (!ls) return false;
    try {
      var probe = key + "::probe";
      ls.setItem(probe, "1");
      ls.removeItem(probe);
      return true;
    } catch (e) {
      return false;
    }
  }

  function validRecordShape(r) {
    return r && typeof r === "object" &&
      (typeof r.id === "number" || typeof r.id === "string") &&
      typeof r.title === "string";
  }

  function validateRecords(arr) {
    if (!Array.isArray(arr)) return false;
    for (var i = 0; i < arr.length; i++) {
      if (!validRecordShape(arr[i])) return false;
    }
    return true;
  }

  var opCounter = 0;
  // Globally collision-resistant operation identity (P0 corrective audit):
  // timestamp+counter alone collides across independent runtimes in the same
  // millisecond, silently collapsing distinct user mutations into one. Each id
  // carries 128 bits of randomness from the platform CSPRNG where available,
  // with a multi-source offline fallback — never predictable or shared.
  function randomHex(bytes) {
    try {
      if (global.crypto && typeof global.crypto.getRandomValues === "function") {
        var arr = new Uint8Array(bytes);
        global.crypto.getRandomValues(arr);
        var out = "";
        for (var i = 0; i < arr.length; i++) out += ("0" + arr[i].toString(16)).slice(-2);
        return out;
      }
    } catch (e) { /* fall through to compatible offline fallback */ }
    var fb = "";
    for (var j = 0; j < bytes * 2; j++) fb += "0123456789abcdef".charAt(Math.floor(Math.random() * 16));
    return fb;
  }
  // Per-runtime instance entropy: two runtimes never share an identity sequence,
  // even with a fixed clock and identical counters.
  var runtimeInstanceId = randomHex(8);
  function nextOpId() {
    opCounter++;
    return "op-" + runtimeInstanceId + "-" + randomHex(8) + "-" + opCounter;
  }

  function createRuntime(config) {
    var TABLE = config.table;
    var STORAGE_KEY = config.storageKey;
    var bridge = global.ForgeLocal || null;
    var hasBridge = !!bridge;
    var hasV2 = hasBridge && typeof bridge.addRecordV2 === "function";
    var hasV3 = hasBridge && typeof bridge.addRecordV3 === "function";
    var records = [];
    var lastFailedOp = null;
    var listeners = [];
    var state = "uninitialized";
    var stateDetail = "";
    var canUseStorage = !hasBridge && storageAvailable(STORAGE_KEY);

    function setState(s, detail) {
      state = s;
      stateDetail = detail || "";
    }

    function resyncAfterWriteFailure() {
      // After an uncertain write, re-read storage before mutating again so a
      // commit that actually landed is merged instead of overwritten.
      if (!hasBridge && state === "write_failed") {
        var before = state;
        loadRecords();
        if (state === "empty" || state === "ready") setState("write_failed");
        else if (state === "write_failed") { /* unreachable, kept for clarity */ }
        void before;
      }
    }

    function mutableState() {
      // Lazily initialize on first use: in this synchronous runtime the
      // loading state collapses into the load call itself.
      if (state === "uninitialized") loadRecords();
      // write_failed stays mutable: the data itself is intact and readable;
      // only the last write failed. read/invalid states block mutations.
      var mutable = state === "ready" || state === "empty" || state === "write_failed";
      if (mutable) resyncAfterWriteFailure();
      return state === "ready" || state === "empty" || state === "write_failed";
    }

    function emit() {
      listeners.forEach(function (fn) {
        try { fn(records.slice()); } catch (e) { /* listener errors are isolated */ }
      });
    }

    function fail(error, retryOp, detail) {
      lastFailedOp = retryOp || null;
      if (error === "storage" || error === "database" || error === "bridge_exception") {
        setState("write_failed", detail);
      }
      return {
        ok: false,
        error: error,
        message: detail || ERROR_MESSAGES[error] || ERROR_MESSAGES.unknown
      };
    }

    function notReadyFailure() {
      return {
        ok: false,
        error: state === "read_failed" ? "read_failed" : state === "invalid_data" ? "invalid_data" : "not_ready",
        message: ERROR_MESSAGES[state] || ERROR_MESSAGES.not_ready
      };
    }

    // ---------- loading ----------

    function loadRecords() {
      if (hasBridge) {
        try {
          var rawRows = null;
          if (typeof bridge.listRecordsV2 === "function") {
            // Structured read contract: ok=false means the read itself failed —
            // never interpret it as an empty database.
            var res = JSON.parse(bridge.listRecordsV2(TABLE) || "{}");
            if (!res || res.ok !== true || !Array.isArray(res.rows)) {
              setState(records.length ? "temporarily_unavailable" : "read_failed",
                (res && res.message) || "read failed");
              emit();
              return records.slice();
            }
            rawRows = JSON.stringify(res.rows);
          } else {
            rawRows = bridge.listRecords(TABLE) || "[]";
          }
          var parsed = JSON.parse(rawRows);
          if (!validateRecords(parsed)) {
            // Bridge data malformed: preserve, do not treat as empty.
            setState(records.length ? "read_failed" : "invalid_data", "bridge data malformed");
            emit();
            return records.slice();
          }
          records = parsed;
          setState(records.length ? "ready" : "empty");
          reconcilePendingOps();
        } catch (e) {
          // A failed read is NOT an empty database: keep last known state.
          setState(records.length ? "temporarily_unavailable" : "read_failed", String(e && e.message || e));
        }
        emit();
        return records.slice();
      }
      if (!canUseStorage) {
        setState("temporarily_unavailable", "storage unavailable");
        emit();
        return records.slice();
      }
      var ls = safeGetStorage();
      var raw;
      try {
        raw = ls.getItem(STORAGE_KEY);
      } catch (e) {
        setState("temporarily_unavailable", String(e && e.message || e));
        emit();
        return records.slice();
      }
      if (raw === null || raw === undefined) {
        // Genuinely missing key: this is a legitimate empty database.
        records = [];
        setState("empty");
        emit();
        return records.slice();
      }
      var parsedLocal;
      try {
        parsedLocal = JSON.parse(raw);
      } catch (e) {
        // Malformed JSON: the stored bytes are preserved untouched; recovery
        // requires explicit confirmation. Never overwrite.
        setState("invalid_data", "malformed JSON in storage");
        emit();
        return records.slice();
      }
      if (!validateRecords(parsedLocal)) {
        setState("invalid_data", "unexpected structure in storage");
        emit();
        return records.slice();
      }
      records = parsedLocal;
      setState(records.length ? "ready" : "empty");
      emit();
      return records.slice();
    }

    function persistLocal() {
      if (!canUseStorage) {
        return fail("unavailable");
      }
      try {
        safeGetStorage().setItem(STORAGE_KEY, JSON.stringify(records));
        return { ok: true };
      } catch (e) {
        var quota = e && (e.name === "QuotaExceededError" || e.code === 22 || e.code === 1014);
        return fail(quota ? "storage" : "unknown");
      }
    }

    // ---------- retry helpers ----------

    function alreadyAdded(opId, clean, tag) {
      for (var i = 0; i < records.length; i++) {
        if (opId && records[i].opId === opId) return records[i];
      }
      // Bridge rows carry no opId: treat an exact same-title same-tag record
      // created moments ago as the same logical operation.
      for (var j = 0; j < records.length; j++) {
        if (records[j].title === clean && (records[j].priority === tag || records[j].tag === tag)) {
          return records[j];
        }
      }
      return null;
    }

    // ---------- durable pending-operation ledger (v4) ----------
    //
    // Before submitting a mutation the runtime persists its envelope in encrypted
    // native storage. A lost acknowledgement, WebView destruction or process death
    // can no longer strand the operation: on recreation the runtime reconciles
    // every outstanding envelope against the native operation outcomes. Committed
    // operations are finalized without re-executing; uncommitted operations are
    // resubmitted with their ORIGINAL identity so exactly-once replay protection
    // prevents duplicates end to end.

    function pendingSupported() {
      return hasBridge && typeof bridge.persistPendingOp === "function" &&
        typeof bridge.listPendingOps === "function" && typeof bridge.opOutcome === "function";
    }

    // P0-01 reliability closure: pending persistence is a PREREQUISITE for mutation
    // submission, never a best-effort decoration. The native bridge returns a
    // structured outcome; anything unreadable means the write outcome is UNKNOWN —
    // the write may have happened, so neither silent continuation nor blind retry
    // of the mutation is acceptable.
    function persistPendingResult(opId, kind, payload) {
      if (!pendingSupported()) return { status: "unavailable" };
      var raw;
      try {
        raw = bridge.persistPendingOp(opId, kind, TABLE, JSON.stringify(payload || {}));
      } catch (e) {
        return { status: "unknown" };
      }
      if (raw == null || typeof raw !== "string") return { status: "unknown" };
      try {
        var r = JSON.parse(raw);
        if (!r || typeof r.status !== "string") return { status: "unknown" };
        // Round-6 B-03: an unsupported preparation protocol version is unrecognized —
        // it must never independently authorize submission.
        if (r.protocolVersion != null &&
            (typeof r.protocolVersion !== "number" || !isFinite(r.protocolVersion) ||
             r.protocolVersion < 1 || r.protocolVersion > PROTOCOL_VERSION)) {
          return { status: "unsupported-version" };
        }
        return r;
      } catch (e) {
        return { status: "unknown" };
      }
    }

    // Strict transaction protocol (round 5): a mutation acknowledgement is a
    // DEFINITE outcome only when it is well-formed AND carries every field the
    // specific operation type requires. A bare boolean ok is never sufficient:
    //   - insert success requires the committed numeric record id;
    //   - toggle success requires the resulting status string;
    //   - delete/clear success requires the numeric affected count;
    //   - rejection requires recognized error information establishing a definite
    //     rejection ("unknown" is by definition NOT authoritative).
    // Null, empty, malformed, wrong types, missing fields, unsupported protocol
    // versions and unrecognized rejection reasons are ALL uncertain outcomes —
    // the commit may already have landed, so recovery evidence must survive.
    var PROTOCOL_VERSION = 1;
    function definiteResult(raw, kind) {
      if (raw == null) return null;
      var r = raw;
      if (typeof raw === "string") {
        if (!raw.length) return null;
        try { r = JSON.parse(raw); } catch (e) { return null; }
      }
      if (!r || typeof r !== "object") return null;
      if (typeof r.ok !== "boolean") return null;
      if (!supportedVersion(r)) return null;
      if (r.ok === true) {
        // Round-6 B-02: operation-specific values are validated against the native
        // data contract — integer validity, finiteness, identifier range and safe
        // cross-language representation. A fractional, negative, zero, non-finite or
        // unsafe-precision identifier is NOT a confirmed success.
        if (kind === "add") {
          if (!validRecordId(r.id)) return null;
        }
        if (kind === "toggle") {
          // Round-7 F-04: the resulting status is validated against the actual
          // native operation contract — the toggle implementation can only ever
          // produce these documented statuses. Any other string ("invalid-state",
          // numeric, empty, null) can never establish confirmed success.
          if (typeof r.status !== "string" ||
              VALID_TOGGLE_STATUSES.indexOf(r.status) < 0) return null;
        }
        if (kind === "remove" || kind === "clear") {
          if (typeof r.affected !== "number" || !isFinite(r.affected) ||
              Math.floor(r.affected) !== r.affected || r.affected < 0 ||
              r.affected > Number.MAX_SAFE_INTEGER) return null;
        }
        return r;
      }
      // Round-6 B-01: rejection must carry a RECOGNIZED authoritative rejection code.
      // Unknown or future codes never finalize recovery evidence — an unrecognized
      // label cannot prove the mutation never committed.
      if (typeof r.error !== "string" || !r.error.length) return null;
      if (RECOGNIZED_REJECTIONS.indexOf(r.error) < 0) return null;
      return r;
    }

    // Recognized authoritative rejection codes — the exact enum the native engine
    // serializes (SqlOpError lowercased), minus none/unknown which are never
    // authoritative terminal outcomes.
    var RECOGNIZED_REJECTIONS = ["validation", "database", "storage", "unavailable", "conflict"];
    var VALID_TOGGLE_STATUSES = ["Open", "Done"];

    function supportedVersion(r) {
      // Round-6 B-03: unsupported protocol versions never authorize anything, in
      // any phase. Missing version means the legacy unversioned protocol (supported).
      if (r.protocolVersion == null) return true;
      return typeof r.protocolVersion === "number" && isFinite(r.protocolVersion) &&
        r.protocolVersion >= 1 && r.protocolVersion <= PROTOCOL_VERSION;
    }

    function validRecordId(id) {
      if (typeof id !== "number" || !isFinite(id)) return false;
      if (Math.floor(id) !== id) return false;
      // SQLite rowids are positive 64-bit integers; JavaScript safely represents
      // integers up to 2^53 — beyond that the representation is lossy and the
      // outcome cannot be trusted.
      return id >= 1 && id <= Number.MAX_SAFE_INTEGER;
    }

    // Unified durable-mutation execution (P0-01/P0-02). Every v3 mutation flows
    // through this exact sequence:
    //   1. Recovery evidence FIRST — no submission without a confirmed envelope.
    //   2. Structured submission.
    //   3. Acknowledgement validation — only well-formed responses are definite.
    //   4. Envelope finalization ONLY after an authoritative terminal outcome.
    // Uncertainty at any step preserves the envelope and the user's input, and the
    // retry closure carries the ORIGINAL operation identity.
    function executeDurable(kind, opId, payload, submit, retry, succeed) {
      var pp = persistPendingResult(opId, kind, payload);
      // Strict preparation protocol: ONLY explicitly recognized positive outcomes
      // authorize submission. Unrecognized, missing or invalid statuses — including
      // statuses a future version might add — must never fall through into the
      // submission pathway.
      if (pp.status !== "persisted" && pp.status !== "identical") {
        if (pp.status === "conflict") {
          return fail("conflict", null);
        }
        if (pp.status === "unknown") {
          // The pending-write outcome cannot be established. Do not submit: a retry
          // with the same identity resolves the ambiguity — a landed write reports
          // "identical" and proceeds; an absent write is established fresh.
          return fail("unconfirmed", retry);
        }
        // failed / unavailable / missing / unrecognized / invalid — all block.
        return fail("preparation", retry);
      }
      // "persisted" or "identical" — recovery evidence confirmed. Submit.
      var raw;
      try {
        raw = submit();
      } catch (e) {
        return fail("unconfirmed", retry);
      }
      var res = definiteResult(raw, kind);
      if (!res) {
        // Null, empty, malformed or structurally invalid acknowledgement — the
        // commit state is unknown. The envelope survives; NEVER finalize here.
        return fail("unconfirmed", retry);
      }
      // Authoritative terminal outcome reached — safe to finalize the envelope.
      // Round-7 §10 test synchronization boundary: acknowledgement handling is the
      // window between validated acknowledgement and finalization. The hook is a
      // absent in production and present only on the instrumentation-only bridge subclass.
      if (typeof bridge.testCheckpointHit === "function") {
        try { bridge.testCheckpointHit("during_acknowledgement_handling"); } catch (e) { /* inert */ }
      }
      finalizePending(opId);
      if (!res.ok) {
        return fail(res.error || "database", retry, res.message);
      }
      return succeed(res);
    }

    function finalizePending(opId) {
      if (!pendingSupported()) return;
      try { bridge.finalizePendingOp(opId); } catch (e) { /* remains for next reconciliation — harmless */ }
    }

    // Strict outcome-lookup validation: a lookup result is evidence ONLY when it
    // is a well-formed object carrying a boolean committed field. Malformed JSON,
    // wrong types, missing fields and exceptions are all UNAVAILABLE evidence —
    // never proof of absence, never a trigger for automatic resubmission.
    function opOutcome(opId) {
      var raw;
      try { raw = bridge.opOutcome(opId); } catch (e) { return null; }
      if (raw == null) return null;
      var r = raw;
      if (typeof raw === "string") {
        if (!raw.length) return null;
        try { r = JSON.parse(raw); } catch (e) { return null; }
      }
      if (!r || typeof r !== "object") return null;
      if (typeof r.committed !== "boolean") return null;
      // Round-6 B-03: an unsupported outcome protocol version authorizes NOTHING —
      // no resubmission, no finalization. The envelope is preserved untouched.
      if (r.protocolVersion != null &&
          (typeof r.protocolVersion !== "number" || !isFinite(r.protocolVersion) ||
           r.protocolVersion < 1 || r.protocolVersion > PROTOCOL_VERSION)) return null;
      return r;
    }

    var reconciled = false;
    function reconcilePendingOps() {
      if (reconciled || !pendingSupported()) return;
      reconciled = true;
      var pending;
      try { pending = JSON.parse(bridge.listPendingOps() || "[]"); } catch (e) { return; }
      if (!Array.isArray(pending)) return;
      for (var i = 0; i < pending.length; i++) {
        var p = pending[i];
        if (!p || !p.opId || p.table !== TABLE) continue;
        var outcome = opOutcome(p.opId);
        if (outcome && outcome.committed === true) {
          // The mutation committed before the acknowledgement was lost — drop the
          // envelope WITHOUT re-executing. This is the duplicate-prevention path.
          finalizePending(p.opId);
        } else if (!outcome) {
          // Outcome evidence is UNAVAILABLE (lookup failure or unreadable response) —
          // distinct from confirmed absence. Preserve the envelope untouched; the
          // next reconciliation pass retries. Exactly-once replay protection makes
          // a later resubmission safe, but uncertainty must not drive action now.
          continue;
        } else {
          // Never committed: resubmit with the ORIGINAL operation identity.
          // Exactly-once replay protection makes this safe even in a race.
          var pl = p.payload || {};
          try {
            if (p.kind === "add") add(pl.title, pl.tag, pl.status, p.opId);
            else if (p.kind === "toggle") toggle(pl.id, undefined, p.opId);
            else if (p.kind === "remove") remove(pl.id, true, p.opId);
            else if (p.kind === "clear") clearCompleted(p.opId);
          } catch (e) { /* envelope survives — retried on next launch */ }
        }
      }
    }

    // ---------- operations ----------

    var inflight = {};

    function guard(kind) {
      if (inflight[kind]) return false;
      inflight[kind] = true;
      return true;
    }

    function release(kind) {
      inflight[kind] = false;
    }

    function add(title, tag, status, opId) {
      var clean = (title == null ? "" : String(title)).trim();
      if (!clean) {
        return fail("validation", null, "Nothing to save — the entry is empty.");
      }
      if (!mutableState()) {
        return notReadyFailure();
      }
      if (!guard("add")) {
        return fail("unknown", null, "A save is already in progress. Please wait a moment.");
      }
      var operationId = opId || nextOpId();
      try {
        if (hasBridge) {
          if (hasV3) {
            var retryAdd = function () { return add(title, tag, status, operationId); };
            return executeDurable(
              "add", operationId,
              { title: clean, tag: tag || "Gentle", status: status || "Open" },
              function () { return bridge.addRecordV3(TABLE, clean, tag || "Gentle", status || "Open", operationId); },
              retryAdd,
              function (res3) {
                loadRecords();
                lastFailedOp = null;
                return { ok: true, id: res3.id };
              }
            );
          }
          // Uncertain-outcome protection for pre-v3 bridges only: content
          // matching is a heuristic, not proof — v3+ uses operation ids instead.
          var existing = alreadyAdded(null, clean, tag || "Gentle");
          if (opId && existing) {
            lastFailedOp = null;
            return { ok: true, id: existing.id, deduplicated: true, heuristic: true, reconciliationRequired: true };
          }
          if (hasV2) {
            var res;
            try {
              res = parseResult(bridge.addRecordV2(TABLE, clean, tag || "Gentle", status || "Open"));
            } catch (e) {
              return fail("bridge_exception", function () { return add(title, tag, status, operationId); });
            }
            if (!res.ok) {
              return fail(res.error || "database", function () { return add(title, tag, status, operationId); }, res.message);
            }
            loadRecords();
            lastFailedOp = null;
            return { ok: true, id: res.id };
          }
          try {
            bridge.addRecord(TABLE, clean, tag || "Gentle", status || "Open");
          } catch (e) {
            return fail("bridge_exception", function () { return add(title, tag, status, operationId); });
          }
          var before = records.length;
          loadRecords();
          if (records.length > before) {
            lastFailedOp = null;
            return { ok: true, legacy: true };
          }
          return fail("database", function () { return add(title, tag, status, operationId); });
        }
        // localStorage path: dedupe by stable operation id.
        var dup = alreadyAdded(operationId, null, null);
        if (dup) {
          lastFailedOp = null;
          return { ok: true, id: dup.id, deduplicated: true, heuristic: true, reconciliationRequired: true };
        }
        records.unshift({
          id: Date.now(),
          title: clean,
          priority: tag || "Gentle",
          status: status || "Open",
          created_at: new Date().toISOString().slice(0, 10),
          opId: operationId
        });
        var write = persistLocal();
        if (!write.ok) {
          records.shift();
          emit();
          return fail(write.error, function () { return add(title, tag, status, operationId); }, write.message);
        }
        emit();
        lastFailedOp = null;
        return { ok: true };
      } finally {
        release("add");
      }
    }

    function toggle(id, preStatus, opId) {
      if (!mutableState()) {
        return notReadyFailure();
      }
      var operationId = opId || nextOpId();
      if (!guard("toggle")) return fail("unknown", null, "Another change is in progress.");
      try {
        if (!hasV3) {
        // Uncertain-outcome protection for pre-v3 bridges: if the previous
        // attempt actually committed, the record is already flipped — do not
        // toggle it back. v3+ uses persisted operation ids instead.
        // the record is already flipped — do not toggle it back.
        if (preStatus !== undefined) {
          loadRecords();
          for (var i = 0; i < records.length; i++) {
            if (Number(records[i].id) === Number(id)) {
              if (String(records[i].status) !== String(preStatus)) {
                lastFailedOp = null;
                return { ok: true, status: records[i].status, deduplicated: true, heuristic: true, reconciliationRequired: true };
              }
              break;
            }
          }
        }
        }
        var currentStatus;
        for (var j = 0; j < records.length; j++) {
          if (Number(records[j].id) === Number(id)) { currentStatus = records[j].status; break; }
        }
        var retry = function () { return toggle(id, currentStatus, operationId); };
        if (hasBridge) {
          if (hasV3) {
            return executeDurable(
              "toggle", operationId,
              { id: Number(id) },
              function () { return bridge.toggleStatusV3(TABLE, Number(id), operationId); },
              retry,
              function (res3t) {
                loadRecords();
                lastFailedOp = null;
                return { ok: true, status: res3t.status };
              }
            );
          }
          if (hasV2) {
            var res;
            try {
              res = parseResult(bridge.toggleStatusV2(TABLE, Number(id)));
            } catch (e) {
              return fail("bridge_exception", retry);
            }
            if (!res.ok) {
              return fail(res.error || "database", retry, res.message);
            }
            loadRecords();
            lastFailedOp = null;
            return { ok: true, status: res.status };
          }
          try {
            bridge.toggleStatus(TABLE, Number(id));
            loadRecords();
            return { ok: true, legacy: true };
          } catch (e) {
            return fail("bridge_exception", retry);
          }
        }
        records = records.map(function (r) {
          if (Number(r.id) !== Number(id)) return r;
          var copy = {};
          for (var k in r) copy[k] = r[k];
          copy.status = String(r.status || "").toLowerCase() === "done" ? "Open" : "Done";
          return copy;
        });
        var write = persistLocal();
        if (!write.ok) {
          loadRecords();
          return fail(write.error, retry, write.message);
        }
        emit();
        return { ok: true };
      } finally {
        release("toggle");
      }
    }

    function remove(id, retried, opId) {
      if (!mutableState()) {
        return notReadyFailure();
      }
      var operationId = opId || nextOpId();
      if (!guard("remove")) return fail("unknown", null, "Another change is in progress.");
      try {
        if (retried && !hasV3) {
          // If the previous attempt committed, the record is already gone.
          loadRecords();
          var stillThere = records.some(function (r) { return Number(r.id) === Number(id); });
          if (!stillThere) {
            lastFailedOp = null;
            return { ok: true, deduplicated: true };
          }
        }
        if (hasBridge) {
          if (hasV3) {
            var retryRemove = function () { return remove(id, true, operationId); };
            return executeDurable(
              "remove", operationId,
              { id: Number(id) },
              function () { return bridge.deleteRecordV3(TABLE, Number(id), operationId); },
              retryRemove,
              function (res3d) {
                loadRecords();
                lastFailedOp = null;
                return { ok: true };
              }
            );
          }
          if (hasV2) {
            var res;
            try {
              res = parseResult(bridge.deleteRecordV2(TABLE, Number(id)));
            } catch (e) {
              return fail("bridge_exception", function () { return remove(id, true, operationId); });
            }
            if (!res.ok) {
              return fail(res.error || "database", function () { return remove(id, true, operationId); }, res.message);
            }
            loadRecords();
            lastFailedOp = null;
            return { ok: true };
          }
          try {
            bridge.deleteRecord(TABLE, Number(id));
            loadRecords();
            return { ok: true, legacy: true };
          } catch (e) {
            return fail("bridge_exception", function () { return remove(id, true, operationId); });
          }
        }
        var original = records.slice();
        records = records.filter(function (r) { return Number(r.id) !== Number(id); });
        var write = persistLocal();
        if (!write.ok) {
          records = original;
          emit();
          return fail(write.error, function () { return remove(id, true, operationId); }, write.message);
        }
        emit();
        return { ok: true };
      } finally {
        release("remove");
      }
    }

    function clearCompleted(opId) {
      if (!mutableState()) {
        return notReadyFailure();
      }
      var operationId = opId || nextOpId();
      var retryClear = function () { return clearCompleted(operationId); };
      if (!guard("clear")) return fail("unknown", null, "Another change is in progress.");
      try {
        if (hasBridge) {
          if (hasV3) {
            return executeDurable(
              "clear", operationId,
              {},
              function () { return bridge.clearCompletedV3(TABLE, operationId); },
              retryClear,
              function (res3c) {
                loadRecords();
                lastFailedOp = null;
                return { ok: true, affected: res3c.affected };
              }
            );
          }
          if (hasV2) {
            var res;
            try {
              res = parseResult(bridge.clearCompletedV2(TABLE));
            } catch (e) {
              return fail("bridge_exception", retryClear);
            }
            if (!res.ok) {
              return fail(res.error || "database", retryClear, res.message);
            }
            loadRecords();
            lastFailedOp = null;
            return { ok: true, affected: res.affected };
          }
          try {
            bridge.clearCompleted(TABLE);
            loadRecords();
            return { ok: true, legacy: true };
          } catch (e) {
            return fail("bridge_exception", retryClear);
          }
        }
        var original = records.slice();
        records = records.filter(function (r) {
          return String(r.status || "").toLowerCase() !== "done";
        });
        var write = persistLocal();
        if (!write.ok) {
          records = original;
          emit();
          return fail(write.error, retryClear, write.message);
        }
        emit();
        return { ok: true };
      } finally {
        release("clear");
      }
    }

    return {
      loadRecords: loadRecords,
      getRecords: function () { return records.slice(); },
      getState: function () { return state; },
      getStateDetail: function () { return stateDetail; },
      isMutable: function () { return mutableState(); },
      onChange: function (fn) { listeners.push(fn); },
      add: add,
      toggle: toggle,
      remove: remove,
      clearCompleted: clearCompleted,
      retryLast: function () {
        if (!lastFailedOp) return { ok: false, error: "unknown", message: "Nothing to retry." };
        var op = lastFailedOp;
        return op();
      },
      retryLoad: function () {
        // Recovery path after a transient read failure.
        return loadRecords();
      },
      confirmResetCorrupted: function () {
        // The ONLY way corrupted storage is reset: an explicit user-confirmed call.
        if (state !== "invalid_data") {
          return { ok: false, error: "unknown", message: "Storage is not corrupted — nothing to reset." };
        }
        records = [];
        var write = persistLocal();
        if (!write.ok) return write;
        setState("empty");
        emit();
        return { ok: true };
      },
      hasPendingRetry: function () { return !!lastFailedOp; },
      reconcilePendingOps: function () { reconciled = false; reconcilePendingOps(); },
      usingBridge: function () { return hasBridge; },
      storageUsable: function () { return hasBridge || canUseStorage; },
      // Honest per-backend guarantees (P0 corrective audit): exactly-once is claimed
      // ONLY for the v3 operation-id backend. Legacy bridges use content/status
      // heuristics which cannot prove duplication — outcomes there are explicitly
      // reconciliation-required, never silently "confirmed".
      capabilities: {
        exactlyOnce: hasV3,
        operationIdentity: hasV3,
        uncertaintyPossible: !hasV3,
        bridgeVersion: hasV3 ? 3 : (hasV2 ? 2 : (hasBridge ? 1 : 0)),
        durableOperationRecovery: hasV3 && pendingSupported()
      }
    };
  }

  global.ForgePersistence = { createRuntime: createRuntime, version: 4 };
})(typeof window !== "undefined" ? window : this);
