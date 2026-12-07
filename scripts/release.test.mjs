// node --test scripts/release.test.mjs
import assert from 'node:assert/strict';
import { test } from 'node:test';

import { compare, nextVersion, refusal } from './release.mjs';
import { assemble, signedVersion } from './updater-json.mjs';

test('the next version', () => {
  assert.equal(nextVersion('0.1.0', 'patch'), '0.1.1');
  assert.equal(nextVersion('0.1.9', 'minor'), '0.2.0');
  assert.equal(nextVersion('0.9.3', 'major'), '1.0.0');
  assert.equal(nextVersion('0.1.0', '0.10.0'), '0.10.0');
  assert.throws(() => nextVersion('0.2.0', '0.1.9'), /not newer/);
  assert.throws(() => nextVersion('0.2.0', '0.2.0'), /not newer/);
  assert.throws(() => nextVersion('0.2.0', 'v0.3.0'), /not patch, minor, major/);
  assert.throws(() => nextVersion('0.2.0', '0.3'), /not patch, minor, major/);
  assert.throws(() => nextVersion('0.2', 'patch'), /not x\.y\.z/);
  assert.ok(compare('0.10.0', '0.9.0') > 0, 'numbers, not text');
});

test('a release is refused unless the tree is clean, on main and up to date', () => {
  const ready = { dirty: false, branch: 'main', behind: 0, tagExists: false, tag: 'v0.2.0' };
  assert.equal(refusal(ready), null);
  assert.match(refusal({ ...ready, dirty: true }), /uncommitted/);
  assert.match(refusal({ ...ready, branch: 'feature' }), /branch "feature"/);
  assert.match(refusal({ ...ready, behind: 2 }), /2 commit\(s\) behind/);
  assert.match(refusal({ ...ready, tagExists: true }), /v0\.2\.0 already exists/);
});

/** A .sig file's content as the Tauri CLI writes it: base64 of minisign's text. */
function sig(version, file) {
  const comment = version
    ? `timestamp:1800000000\tfile:${file}\tversion:${version}`
    : `timestamp:1800000000\tfile:${file}`;
  const text = `untrusted comment: signature from tauri secret key\nRUQ...\ntrusted comment: ${comment}\nAAA...`;
  return Buffer.from(text).toString('base64');
}

const FILES = [
  'Gleaner.Dispatch_0.2.0_x64-setup.exe',
  'Gleaner.Dispatch_0.2.0_amd64.AppImage',
  'Gleaner.Dispatch_0.2.0_amd64.deb',
  'Gleaner.Dispatch_aarch64.app.tar.gz',
];

function release(files, signedAs = () => '0.2.0') {
  const names = [...files, ...files.map((f) => `${f}.sig`), 'Gleaner.Dispatch_0.2.0_aarch64.dmg'];
  return {
    version: '0.2.0',
    repo: 'owner/name',
    tag: 'v0.2.0',
    names,
    signature: (name) => sig(signedAs(name), name.replace(/\.sig$/, '')),
    notes: '',
    pubDate: '2026-12-07T00:00:00.000Z',
  };
}

test('latest.json lists every system, each with its own kind of file', () => {
  const latest = assemble(release(FILES));
  assert.equal(latest.version, '0.2.0');
  assert.deepEqual(Object.keys(latest.platforms).sort(), [
    'darwin-aarch64',
    'darwin-aarch64-app',
    'linux-x86_64',
    'linux-x86_64-appimage',
    'linux-x86_64-deb',
    'windows-x86_64',
    'windows-x86_64-nsis',
  ]);
  assert.equal(
    latest.platforms['windows-x86_64'].url,
    'https://github.com/owner/name/releases/download/v0.2.0/Gleaner.Dispatch_0.2.0_x64-setup.exe',
  );
  assert.match(latest.platforms['linux-x86_64'].url, /\.AppImage$/);
  assert.match(latest.platforms['linux-x86_64-deb'].url, /\.deb$/);
  assert.equal(signedVersion(latest.platforms['darwin-aarch64'].signature), '0.2.0');
});

test('latest.json is not written while a system is missing or a signature is wrong', () => {
  assert.throws(() => assemble(release(FILES.slice(1))), /no update file for the Windows installer/);
  assert.throws(
    () => assemble(release([...FILES, 'Other_0.2.0_x64-setup.exe'])),
    /more than one update file for the Windows installer/,
  );
  const unsigned = release(FILES);
  unsigned.names = unsigned.names.filter((n) => n !== 'Gleaner.Dispatch_0.2.0_amd64.deb.sig');
  assert.throws(() => assemble(unsigned), /amd64\.deb has no signature/);
  assert.throws(
    () => assemble(release(FILES, (name) => (name.includes('AppImage') ? '0.1.0' : '0.2.0'))),
    /AppImage\.sig was signed for version 0\.1\.0, not 0\.2\.0/,
  );
  assert.throws(() => assemble(release(FILES, () => null)), /signed for no version/);
});
