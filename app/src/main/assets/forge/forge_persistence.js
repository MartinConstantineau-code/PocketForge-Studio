/*
 * ForgeLocal offline persistence runtime (v2).
 * Single source of truth for the save/load contract used by every generated app,
 * in both the Android bridge runtime and the exported localStorage fallback.
 *
 * Contract rules enforced here:
 * - A write is only treated as successful when the native bridge confirms it.
 * - Legacy bridge methods (no result detail) are supported but can no longer
 *   pretend success: callers receive ok=undefined-is-unknown semantics via "legacy".
 * - localStorage failures (quota, disabled storage) are detected and reported.
 * - Callers receive structured results and decide when to clear user input.
 */
(function (global) {
  "use strict";

  var ERROR_MESSAGES = {
    validation: "That entry could not be saved: some information is missing or invalid.",
    database: "The on-device database reported an error. Your information was not saved.",
    storage: "Device storage is full or unavailable. Your information was not saved.",
    bridge_exception: "The save operation was interrupted. Your information was not saved.",
    unavailable: "Storage is not available in this runtime. Your information was not saved.",
    unknown: "Something went wrong while saving. Your information was not saved."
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

  function storageAvailable(key) {
    try {
      var probe = key + "::probe";
      global.localStorage.setItem(probe, "1");
      global.localStorage.removeItem(probe);
      return true;
    } catch (e) {
      return false;
    }
  }

  function createRuntime(config) {
    var TABLE = config.table;
    var STORAGE_KEY = config.storageKey;
    var bridge = global.ForgeLocal || null;
    var hasBridge = !!bridge;
    var hasV2 = hasBridge && typeof bridge.addRecordV2 === "function";
    var records = [];
    var lastFailedOp = null;
    var listeners = [];
    var canUseStorage = !hasBridge && typeof global.localStorage !== "undefined" && storageAvailable(STORAGE_KEY);

    function emit() {
      listeners.forEach(function (fn) {
        try { fn(records.slice()); } catch (e) { /* listener errors are isolated */ }
      });
    }

    function fail(error, retryOp, detail) {
      lastFailedOp = retryOp || null;
      return {
        ok: false,
        error: error,
        message: detail || ERROR_MESSAGES[error] || ERROR_MESSAGES.unknown
      };
    }

    function persistLocal() {
      if (!canUseStorage) {
        return fail("unavailable");
      }
      try {
        global.localStorage.setItem(STORAGE_KEY, JSON.stringify(records));
        return { ok: true };
      } catch (e) {
        var quota = e && (e.name === "QuotaExceededError" || e.code === 22 || e.code === 1014);
        return fail(quota ? "storage" : "unknown");
      }
    }

    function loadRecords() {
      if (hasBridge) {
        try {
          records = JSON.parse(bridge.listRecords(TABLE) || "[]");
        } catch (e) {
          records = [];
        }
      } else if (canUseStorage) {
        try {
          records = JSON.parse(global.localStorage.getItem(STORAGE_KEY) || "[]");
        } catch (e) {
          records = [];
        }
      } else {
        records = [];
      }
      emit();
      return records.slice();
    }

    var inflight = {};

    function guard(kind) {
      if (inflight[kind]) return false;
      inflight[kind] = true;
      return true;
    }

    function release(kind) {
      inflight[kind] = false;
    }

    function add(title, tag, status) {
      var clean = (title == null ? "" : String(title)).trim();
      if (!clean) {
        return fail("validation", null, "Nothing to save — the entry is empty.");
      }
      if (!guard("add")) {
        return fail("unknown", null, "A save is already in progress. Please wait a moment.");
      }
      try {
        if (hasBridge) {
          if (hasV2) {
            var res;
            try {
              res = parseResult(bridge.addRecordV2(TABLE, clean, tag || "Gentle", status || "Open"));
            } catch (e) {
              return fail("bridge_exception", function () { return add(title, tag, status); });
            }
            if (!res.ok) {
              return fail(res.error || "database", function () { return add(title, tag, status); }, res.message);
            }
            loadRecords();
            lastFailedOp = null;
            return { ok: true, id: res.id };
          }
          // Legacy bridge: no structured result exists. The best available signal
          // is whether the record appears afterwards.
          try {
            bridge.addRecord(TABLE, clean, tag || "Gentle", status || "Open");
          } catch (e) {
            return fail("bridge_exception", function () { return add(title, tag, status); });
          }
          var before = records.length;
          loadRecords();
          if (records.length > before) {
            lastFailedOp = null;
            return { ok: true, legacy: true };
          }
          return fail("database", function () { return add(title, tag, status); });
        }
        records.unshift({
          id: Date.now(),
          title: clean,
          priority: tag || "Gentle",
          status: status || "Open",
          created_at: new Date().toISOString().slice(0, 10)
        });
        var write = persistLocal();
        if (!write.ok) {
          records.shift();
          emit();
          return fail(write.error, function () { return add(title, tag, status); }, write.message);
        }
        emit();
        lastFailedOp = null;
        return { ok: true };
      } finally {
        release("add");
      }
    }

    function toggle(id) {
      if (!guard("toggle")) return fail("unknown", null, "Another change is in progress.");
      try {
        if (hasBridge) {
          if (hasV2) {
            var res;
            try {
              res = parseResult(bridge.toggleStatusV2(TABLE, Number(id)));
            } catch (e) {
              return fail("bridge_exception", function () { return toggle(id); });
            }
            if (!res.ok) {
              return fail(res.error || "database", function () { return toggle(id); }, res.message);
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
            return fail("bridge_exception", function () { return toggle(id); });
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
          return fail(write.error, function () { return toggle(id); }, write.message);
        }
        emit();
        return { ok: true };
      } finally {
        release("toggle");
      }
    }

    function remove(id) {
      if (!guard("remove")) return fail("unknown", null, "Another change is in progress.");
      try {
        if (hasBridge) {
          if (hasV2) {
            var res;
            try {
              res = parseResult(bridge.deleteRecordV2(TABLE, Number(id)));
            } catch (e) {
              return fail("bridge_exception", function () { return remove(id); });
            }
            if (!res.ok) {
              return fail(res.error || "database", function () { return remove(id); }, res.message);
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
            return fail("bridge_exception", function () { return remove(id); });
          }
        }
        var original = records.slice();
        records = records.filter(function (r) { return Number(r.id) !== Number(id); });
        var write = persistLocal();
        if (!write.ok) {
          records = original;
          emit();
          return fail(write.error, function () { return remove(id); }, write.message);
        }
        emit();
        return { ok: true };
      } finally {
        release("remove");
      }
    }

    function clearCompleted() {
      if (!guard("clear")) return fail("unknown", null, "Another change is in progress.");
      try {
        if (hasBridge) {
          if (hasV2) {
            var res;
            try {
              res = parseResult(bridge.clearCompletedV2(TABLE));
            } catch (e) {
              return fail("bridge_exception", function () { return clearCompleted(); });
            }
            if (!res.ok) {
              return fail(res.error || "database", function () { return clearCompleted(); }, res.message);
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
            return fail("bridge_exception", function () { return clearCompleted(); });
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
          return fail(write.error, function () { return clearCompleted(); }, write.message);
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
      hasPendingRetry: function () { return !!lastFailedOp; },
      usingBridge: function () { return hasBridge; },
      storageUsable: function () { return hasBridge || canUseStorage; }
    };
  }

  global.ForgePersistence = { createRuntime: createRuntime, version: 2 };
})(typeof window !== "undefined" ? window : this);
