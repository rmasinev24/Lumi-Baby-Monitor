const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const root = path.resolve(__dirname, "..");
const sw = fs.readFileSync(path.join(root, "sw.js"), "utf8");
const html = fs.readFileSync(path.join(root, "index.html"), "utf8");

test("Service Worker cache is versioned for 1.0.20", () => {
  assert.match(sw, /const CACHE = "lumi-baby-1\\.0\\.20"/);
});

test("offline core precaches the active frontend, not the legacy app", () => {
  assert.match(sw, /"\\.\\/local-app\\.js\\?v=1\\.0\\.20"/);
  assert.doesNotMatch(sw, /"\\.\\/app\\.js"/);
});

test("HTML cache-busting versions match the Service Worker", () => {
  assert.match(html, /local-app\\.js\\?v=1\\.0\\.20/);
  assert.match(html, /styles\\.css\\?v=1\\.0\\.20/);
});

test("the page registers the Service Worker", () => {
  assert.match(html, /navigator\\.serviceWorker\\.register\\("\.\\/sw\\.js"\)/);
});
