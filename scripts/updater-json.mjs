#!/usr/bin/env node
// Writes latest.json, the file the installed apps read to learn about a new version, from the
// update files of one release. Run by the Release workflow once every system's build has
// uploaded its files, so the one file lists every system or is not written at all.
//
//   node scripts/updater-json.mjs --version 0.2.0 --repo owner/name --tag v0.2.0 \
//     --assets names.txt --sigs <folder with the .sig files> --out latest.json
//
// `names.txt` lists the release's files, one name per line, as GitHub shows them.

import { readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { parseArgs } from 'node:util';
import { pathToFileURL } from 'node:url';

/**
 * The update files a release must have, how to recognise each among the release's files, and
 * the keys of latest.json it answers to. The updater looks for `<os>-<arch>-<installer>` first,
 * then `<os>-<arch>`: an AppImage and a .deb both run as linux-x86_64, but each must be
 * updated with its own kind of file.
 */
export const TARGETS = [
  { what: 'the Windows installer', match: (n) => n.endsWith('_x64-setup.exe'), keys: ['windows-x86_64', 'windows-x86_64-nsis'] },
  { what: 'the Linux AppImage', match: (n) => n.endsWith('_amd64.AppImage'), keys: ['linux-x86_64', 'linux-x86_64-appimage'] },
  { what: 'the Linux .deb', match: (n) => n.endsWith('_amd64.deb'), keys: ['linux-x86_64-deb'] },
  // Built on Apple silicon only (see the Release workflow).
  { what: 'the macOS app archive', match: (n) => n.endsWith('.app.tar.gz'), keys: ['darwin-aarch64', 'darwin-aarch64-app'] },
];

/** The version a signature was made for (the CLI records it in the signed comment), or null. */
export function signedVersion(signature) {
  const text = Buffer.from(signature.trim(), 'base64').toString('utf8');
  const comment = text.split('\n').find((line) => line.startsWith('trusted comment: '));
  if (!comment) return null;
  const field = comment
    .slice('trusted comment: '.length)
    .split('\t')
    .find((f) => f.startsWith('version:'));
  return field ? field.slice('version:'.length) : null;
}

/**
 * latest.json for a release. `names` are the release's files; `signature(name)` gives the
 * content of a .sig file. Throws, naming everything that is wrong, unless every target has
 * exactly one update file with a signature made for `version`.
 */
export function assemble({ version, repo, tag, names, signature, notes, pubDate }) {
  const problems = [];
  const platforms = {};
  for (const target of TARGETS) {
    const found = names.filter(target.match);
    if (found.length !== 1) {
      problems.push(
        found.length === 0
          ? `no update file for ${target.what}`
          : `more than one update file for ${target.what}: ${found.join(', ')}`,
      );
      continue;
    }
    const [name] = found;
    if (!names.includes(`${name}.sig`)) {
      problems.push(`${name} has no signature (${name}.sig)`);
      continue;
    }
    const sig = signature(`${name}.sig`).trim();
    const signedFor = signedVersion(sig);
    if (signedFor !== version) {
      problems.push(
        `${name}.sig was signed for ${signedFor === null ? 'no version' : `version ${signedFor}`}, not ${version}`,
      );
      continue;
    }
    const url = `https://github.com/${repo}/releases/download/${encodeURIComponent(tag)}/${encodeURIComponent(name)}`;
    for (const key of target.keys) {
      platforms[key] = { signature: sig, url };
    }
  }
  if (problems.length > 0) {
    throw new Error(`latest.json not written:\n- ${problems.join('\n- ')}`);
  }
  return { version, notes, pub_date: pubDate, platforms };
}

function main(argv) {
  const { values } = parseArgs({
    args: argv,
    options: {
      version: { type: 'string' },
      repo: { type: 'string' },
      tag: { type: 'string' },
      assets: { type: 'string' },
      sigs: { type: 'string' },
      out: { type: 'string' },
      notes: { type: 'string', default: '' },
    },
  });
  for (const option of ['version', 'repo', 'tag', 'assets', 'sigs', 'out']) {
    if (!values[option]) throw new Error(`--${option} is required`);
  }
  const names = readFileSync(values.assets, 'utf8')
    .split(/\r?\n/)
    .map((n) => n.trim())
    .filter(Boolean);
  const latest = assemble({
    version: values.version,
    repo: values.repo,
    tag: values.tag,
    names,
    signature: (name) => readFileSync(join(values.sigs, name), 'utf8'),
    notes: values.notes,
    pubDate: new Date().toISOString(),
  });
  writeFileSync(values.out, `${JSON.stringify(latest, null, 2)}\n`);
  console.log(`${values.out}: ${Object.keys(latest.platforms).join(', ')}`);
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    main(process.argv.slice(2));
  } catch (e) {
    console.error(e.message);
    process.exit(1);
  }
}
