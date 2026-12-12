#!/usr/bin/env node
// Makes a release in one step: raises the version in version.json, commits that on main, tags
// it v<version>, and pushes both. The Release workflow then builds the installers and, once
// every system's build has succeeded and the update files are complete, publishes the release.
//
//   node scripts/release.mjs patch|minor|major|<x.y.z> [--yes]
//
// Refuses to run with uncommitted changes, off main, or behind origin/main. Says what it will
// do and asks before it pushes (--yes skips the question; needed when there is no terminal).

import { execFileSync } from 'node:child_process';
import { readFileSync, writeFileSync } from 'node:fs';
import { createInterface } from 'node:readline/promises';
import { dirname, join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const VERSION = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;

/** The version after `current` for `bump`: patch, minor, major, or an explicit x.y.z. */
export function nextVersion(current, bump) {
  const parts = VERSION.exec(current);
  if (!parts) {
    throw new Error(`version.json says "${current}", which is not x.y.z`);
  }
  const [major, minor, patch] = parts.slice(1).map(Number);
  let next;
  if (bump === 'patch') next = `${major}.${minor}.${patch + 1}`;
  else if (bump === 'minor') next = `${major}.${minor + 1}.0`;
  else if (bump === 'major') next = `${major + 1}.0.0`;
  else if (VERSION.test(bump ?? '')) next = bump;
  else throw new Error(`"${bump}" is not patch, minor, major or a version x.y.z`);
  if (compare(next, current) <= 0) {
    throw new Error(`${next} is not newer than ${current}`);
  }
  return next;
}

/** Compares two x.y.z versions: negative, zero or positive. */
export function compare(a, b) {
  const pa = a.split('.').map(Number);
  const pb = b.split('.').map(Number);
  for (let i = 0; i < 3; i++) {
    if (pa[i] !== pb[i]) return pa[i] - pb[i];
  }
  return 0;
}

/** Why the repository is not ready for a release, or null when it is. */
export function refusal({ dirty, branch, behind, tagExists, tag }) {
  if (dirty) return 'There are uncommitted changes. Commit or stash them first.';
  if (branch !== 'main') return `This is branch "${branch}". Releases are made from main.`;
  if (behind > 0) {
    return `main is ${behind} commit(s) behind origin/main. Pull first (git pull --ff-only).`;
  }
  if (tagExists) return `The tag ${tag} already exists.`;
  return null;
}

function git(root, ...args) {
  return execFileSync('git', args, { cwd: root, encoding: 'utf8' }).trim();
}

function step(root, ...args) {
  console.log(`> git ${args.join(' ')}`);
  execFileSync('git', args, { cwd: root, stdio: 'inherit' });
}

async function confirmed(question) {
  if (!process.stdin.isTTY) return false;
  const rl = createInterface({ input: process.stdin, output: process.stdout });
  try {
    return /^y(es)?$/i.test((await rl.question(question)).trim());
  } finally {
    rl.close();
  }
}

async function main(argv) {
  const args = argv.filter((a) => a !== '--yes');
  const yes = args.length !== argv.length;
  if (args.length !== 1) {
    console.error('Usage: node scripts/release.mjs patch|minor|major|<x.y.z> [--yes]');
    return 2;
  }
  const root = join(dirname(fileURLToPath(import.meta.url)), '..');
  const versionFile = join(root, 'version.json');
  const current = JSON.parse(readFileSync(versionFile, 'utf8')).version;
  const next = nextVersion(current, args[0]);
  const tag = `v${next}`;

  git(root, 'fetch', '--quiet', '--tags', 'origin', 'main');
  const why = refusal({
    dirty: git(root, 'status', '--porcelain') !== '',
    branch: git(root, 'rev-parse', '--abbrev-ref', 'HEAD'),
    behind: Number(git(root, 'rev-list', '--count', 'HEAD..origin/main')),
    tagExists: git(root, 'tag', '--list', tag) !== '' ||
      git(root, 'ls-remote', '--tags', 'origin', `refs/tags/${tag}`) !== '',
    tag,
  });
  if (why) {
    console.error(why);
    return 1;
  }
  const ahead = Number(git(root, 'rev-list', '--count', 'origin/main..HEAD'));

  console.log(`Release Gleaner Dispatch ${next} (now ${current}):`);
  console.log(`  1. version.json: ${current} -> ${next}`);
  console.log(`  2. commit "Release ${next}" on main`);
  console.log(`  3. tag ${tag}`);
  console.log(
    `  4. push main${ahead > 0 ? ` (with ${ahead} commit(s) not yet on origin)` : ''} and ${tag} to origin, together`,
  );
  console.log('Then the Release workflow builds the installers on Windows, Linux and macOS and');
  console.log('publishes the release once all three have succeeded and the update files are complete.');
  if (!yes && !(await confirmed('Go ahead? [y/N] '))) {
    console.log(process.stdin.isTTY ? 'Nothing was changed.' : 'No terminal to ask in: add --yes. Nothing was changed.');
    return 1;
  }

  writeFileSync(versionFile, `{ "version": "${next}" }\n`);
  step(root, 'commit', '--quiet', '-m', `Release ${next}`, '--', 'version.json');
  step(root, 'tag', '-a', tag, '-m', `Gleaner Dispatch ${next}`);
  // Both or neither: a tag on origin without its commit on main, or the reverse, helps nobody.
  try {
    step(root, 'push', '--atomic', 'origin', 'main', tag);
  } catch {
    console.error(`The push failed; nothing reached origin. The commit and the tag are here only.`);
    console.error(`Try again: git push --atomic origin main ${tag}`);
    console.error(`Or undo:   git tag -d ${tag} && git reset --hard HEAD~1`);
    return 1;
  }
  console.log(`Pushed. Follow the build under Actions, workflow "Release", run for ${tag}.`);
  return 0;
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) {
  main(process.argv.slice(2)).then(
    (code) => process.exit(code),
    (e) => {
      console.error(e.message);
      process.exit(1);
    },
  );
}
