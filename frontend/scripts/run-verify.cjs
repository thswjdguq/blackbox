// 서버 없이 도는 화면 검사(scripts/verify-*)를 모두 돌린다. `npm run verify`
// 하나라도 실패하면 종료 코드 1. 실제 서버가 필요한 검사(-http, expo-flow)는 빼고, 뺀 것을 함께 알린다
const { spawnSync } = require("child_process");
const fs = require("fs");
const path = require("path");

const dir = __dirname;
const NEEDS_SERVER = /-http\.c?js$|^verify-expo-flow\./;
const all = fs.readdirSync(dir).filter((f) => /^verify-.+\.(cjs|mjs)$/.test(f)).sort();
const run = all.filter((f) => !NEEDS_SERVER.test(f));
const skipped = all.filter((f) => NEEDS_SERVER.test(f));

const failed = [];
for (const f of run) {
  const r = spawnSync(process.execPath, [path.join("scripts", f)], { cwd: path.resolve(dir, ".."), encoding: "utf8" });
  if (r.status === 0) console.log(`통과 ${f}`);
  else {
    failed.push(f);
    console.log(`실패 ${f}`);
    console.log(((r.stdout || "") + (r.stderr || "")).trim().split(/\r?\n/).slice(0, 8).map((l) => `  ${l}`).join("\n"));
  }
}
console.log(`\n화면 검사 ${run.length - failed.length}/${run.length} 통과` + (skipped.length ? ` · 서버가 필요해 뺀 것: ${skipped.join(", ")}` : ""));
process.exit(failed.length ? 1 : 0);
