/*
 * Syntax-validates every <script> block inside generated HTML files.
 * Usage: node tools/js_tests/validate_generated.js <file1.html> [file2.html ...]
 * Exits non-zero when any script fails to parse.
 */
"use strict";
const fs = require("fs");
const vm = require("vm");

let failures = 0;
let checked = 0;

for (const file of process.argv.slice(2)) {
  const html = fs.readFileSync(file, "utf8");
  const scripts = [];
  const re = /<script>([\s\S]*?)<\/script>/g;
  let m;
  while ((m = re.exec(html)) !== null) {
    if (m[1].trim()) scripts.push(m[1]);
  }
  if (!scripts.length) {
    console.log(`FAIL - ${file}: no script blocks found`);
    failures++;
    continue;
  }
  scripts.forEach((code, i) => {
    checked++;
    try {
      new vm.Script(code, { filename: `${file}#script${i}` });
    } catch (e) {
      failures++;
      console.log(`FAIL - ${file} script ${i}: ${e.message}`);
    }
  });
  // Contract: generated apps must use the shared persistence runtime
  if (!html.includes("ForgePersistence.createRuntime")) {
    console.log(`FAIL - ${file}: missing ForgePersistence runtime`);
    failures++;
  }
  if (/window\.ForgeLocal\.(addRecord|deleteRecord|toggleStatus|clearCompleted)\(/.test(html)) {
    console.log(`FAIL - ${file}: uses legacy unguarded bridge methods`);
    failures++;
  }
  // Phase 4.1: generated apps must carry the authoritative storage contract so AI
  // editing can never silently orphan existing user data.
  if (!html.includes("FORGE_STORAGE_CONTRACT")) {
    console.log(`FAIL - ${file}: missing authoritative storage contract`);
    failures++;
  }
}
console.log(`${checked} script blocks validated, ${failures} failures`);
process.exit(failures ? 1 : 0);
