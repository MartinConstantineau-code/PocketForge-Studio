import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

const [artifactDir, expectedRevision] = process.argv.slice(2);
if (!artifactDir || !expectedRevision || !/^[0-9a-f]{40}$/.test(expectedRevision)) {
  console.error('usage: node dist/validate-evidence.js <artifact-dir> <exact-40-char-revision>');
  process.exit(2);
}

function filesRecursive(dir: string): string[] {
  return readdirSync(dir).flatMap((entry) => {
    const path = join(dir, entry);
    return statSync(path).isDirectory() ? filesRecursive(path) : [path];
  });
}

const evidenceFiles = filesRecursive(artifactDir).filter((path) => {
  if (!/\.(csv|json)$/i.test(path)) return false;
  // Accepted-baseline revalidation artifacts are intentionally bound to the
  // Phase 4.1 merge SHA rather than the candidate SHA. They are validated
  // separately by validate_phase41_baseline_artifact.py; treating them as
  // candidate evidence would make same-job baseline comparison impossible.
  return !/phase41-baseline-[^/\\]*\.(csv|json)$/i.test(path);
});
if (evidenceFiles.length === 0) {
  console.error(`no CSV/JSON evidence files found in ${artifactDir}`);
  process.exit(1);
}

let checked = 0;
const failures: string[] = [];
for (const path of evidenceFiles) {
  const text = readFileSync(path, 'utf8');
  const revisions = new Set<string>();
  const malformed: string[] = [];
  const revisionKeys = new Set(['revision', 'headsha', 'head_sha', 'commitsha', 'commit_sha', 'evidencerevision', 'evidence_revision']);
  const record = (value: unknown) => {
    if (typeof value !== 'string') return;
    if (/^[0-9a-f]{40}$/.test(value)) revisions.add(value);
    else malformed.push(value);
  };
  if (path.endsWith('.json')) {
    const walk = (value: unknown): void => {
      if (Array.isArray(value)) {
        value.forEach(walk);
      } else if (value !== null && typeof value === 'object') {
        for (const [key, child] of Object.entries(value)) {
          if (revisionKeys.has(key.toLowerCase())) record(child);
          walk(child);
        }
      }
    };
    try {
      walk(JSON.parse(text));
    } catch (error) {
      failures.push(`${path}: invalid JSON: ${error instanceof Error ? error.message : String(error)}`);
      continue;
    }
  } else {
    const lines = text.split(/\r?\n/).filter(Boolean);
    if (lines.length > 1) {
      const header = lines[0].split(',');
      const index = header.findIndex((column) => revisionKeys.has(column.toLowerCase()));
      if (index >= 0) {
        for (const line of lines.slice(1)) {
          record(line.split(',')[index]);
        }
      }
    }
  }
  if (malformed.length > 0) {
    failures.push(`${path}: malformed revision values ${malformed.slice(0, 3).join(', ')}`);
  } else if (revisions.size === 0) {
    failures.push(`${path}: no exact revision field found`);
  } else if (revisions.size !== 1 || !revisions.has(expectedRevision)) {
    failures.push(`${path}: revisions ${[...revisions].join(', ')} do not equal ${expectedRevision}`);
  } else {
    checked += 1;
  }
}

if (failures.length > 0) {
  console.error(failures.join('\n'));
  process.exit(1);
}
console.log(`validated ${checked} evidence files against exact revision ${expectedRevision}`);
