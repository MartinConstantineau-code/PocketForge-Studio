// Round-6 B-04: permanent independent transaction protocol probes.
// Reference probe structure from the independent audit, adapted to the repository
// harness layout without weakening any expected outcome.
const vm = require('node:vm');
const fs = require('node:fs');

const src = fs.readFileSync('app/src/main/assets/forge/forge_persistence.js', 'utf8');

const prepared = { status: 'persisted' };
const success = { ok: true, id: 1 };

let failures = 0;
let passes = 0;

function test(name, expected, { prep = prepared, ack = success, lookup, payload } = {}) {
  let pending = lookup !== undefined;
  let calls = 0;
  let finals = 0;
  const rows = [];

  const window = {
    ForgeLocal: {
      listRecordsV2() { return JSON.stringify({ ok: true, rows }); },
      listPendingOps() {
        return JSON.stringify(
          pending
            ? [{ opId: 'x', table: 'tasks', kind: 'add', payload: payload || { title: 'Lunch' } }]
            : []
        );
      },
      persistPendingOp(key, kind, table, json) {
        if (payload && JSON.stringify(payload) !== json) {
          return JSON.stringify({ status: 'conflict' });
        }
        if (prep.status === 'persisted' && !prep.protocolVersion) {
          pending = true;
        }
        return JSON.stringify(prep);
      },
      opOutcome() { return lookup; },
      finalizePendingOp() { pending = false; finals++; },
      addRecordV3(table, title, priority, status) {
        calls++;
        rows.push({ id: 1, title, priority, status });
        return JSON.stringify(ack);
      }
    }
  };

  vm.runInNewContext(src, { window });
  const runtime = window.ForgePersistence.createRuntime({ table: 'tasks', storageKey: 'k' });
  runtime.loadRecords();
  if (lookup === undefined) {
    runtime.add('Lunch', 'Gentle', 'Open');
  }

  const actual = [calls, finals, pending];
  const pass = JSON.stringify(actual) === JSON.stringify(expected);
  console.log(pass ? 'PASS' : 'FAIL', name, { actual, expected });
  if (pass) passes++; else failures++;
}

const blocked = [0, 0, false];
const retained = [1, 0, true];
const waiting = [0, 0, true];
const completed = [1, 1, false];

test('unknown status', blocked, { prep: { status: 'unexpected' } });
test('bare success', retained, { ack: { ok: true } });
test('bare error', retained, { ack: { ok: false } });
test('invalid lookup', waiting, { lookup: 'bad' });
test('unrecognized error', retained, { ack: { ok: false, error: 'future_code' } });
test('fractional insert id', retained, { ack: { ok: true, id: 1.5 } });
test('future preparation version', blocked, { prep: { ...prepared, protocolVersion: 999 } });
test('future lookup version', waiting, { lookup: JSON.stringify({ committed: false, protocolVersion: 999 }) });

const lookup = JSON.stringify({ committed: false });
test('full production payload', completed, {
  lookup,
  payload: { title: 'Lunch', tag: 'Gentle', status: 'Open' }
});

// Additional domain probes (B-02).
test('negative insert id', retained, { ack: { ok: true, id: -3 } });
test('zero insert id', retained, { ack: { ok: true, id: 0 } });
test('unsafe-precision insert id', retained, { ack: { ok: true, id: Number.MAX_SAFE_INTEGER + 1 } });
test('fractional affected count', retained, {
  ack: { ok: true, affected: 1.5 },
  // route through a removal-shaped op: the harness models add, but the validator is shared —
  // a structurally invalid success for any kind must never finalize.
});
test('string identifier', retained, { ack: { ok: true, id: '1' } });

console.log(`${passes} passed, ${failures} failed`);
process.exitCode = failures ? 1 : 0;
