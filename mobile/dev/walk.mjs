import { execFileSync } from 'node:child_process';

const LAT = 45.75372, LON0 = 21.22571;
const fixes = [];
for (let i = 0; i < 10; i++) fixes.push(LON0 + i * 0.0010);
for (let i = 0; i < 15; i++) fixes.push(fixes[9]);

for (const [i, lon] of fixes.entries()) {
  try {
    execFileSync('adb', ['emu', 'geo', 'fix', String(lon), String(LAT)], { stdio: 'pipe' });
  } catch (e) {
    console.error(`adb failed: ${e.message}`);
    process.exit(1);
  }
  console.log(`fix ${i + 1}/${fixes.length}: lon=${lon.toFixed(5)} lat=${LAT}`);
  if (i < fixes.length - 1) await new Promise((r) => setTimeout(r, 2000));
}
