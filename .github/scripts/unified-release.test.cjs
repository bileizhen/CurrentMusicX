'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { releaseDecision } = require('./ci-batch.cjs');
const { hasSuccessfulUnifiedBuild } = require('./ci-release.cjs');
const { validateRange, validateStableApkMetadata } = require('./release-draft.cjs');
const { formatDesktopCommitMarkers } = require('./desktop-release.cjs');

const repo = { owner: 'bileizhen', repo: 'CurrentMusicX' };
const context = { repo };

function makeCiRelease({ tag = 'v1.3.8-ci.370', build = 370, withDesktop = true, body = '' } = {}) {
  const assets = [
    { name: `CurrentMusic-Android-${tag}.apk` },
    { name: 'SHA256SUMS.txt' },
  ];
  if (withDesktop) {
    assets.push(
      { name: 'CurrentMusic-1.6.31-arm64.dmg' },
      { name: 'CurrentMusic-1.6.31-Windows-x64-Setup.exe' },
      { name: 'CurrentMusic-1.6.31-Windows-x64.zip' },
    );
  }
  return {
    id: 1000 + build,
    tag_name: tag,
    name: `CurrentMusic CI #${build}`,
    draft: false,
    prerelease: true,
    assets,
    body,
  };
}

function makeGithub({ mainSha, macSha, winSha, release, comparisons = {} }) {
  const listPulls = Symbol('pulls.list');
  const listReleases = Symbol('repos.listReleases');
  return {
    rest: {
      pulls: { list: listPulls },
      repos: {
        listReleases,
        async getBranch({ branch }) {
          if (branch === 'main') return { data: { commit: { sha: mainSha } } };
          if (branch === 'desktop/macos') return { data: { commit: { sha: macSha } } };
          if (branch === 'desktop/windows') return { data: { commit: { sha: winSha } } };
          throw new Error(`Unexpected branch ${branch}`);
        },
        async getCommit({ ref }) {
          if (ref === `tags/${release.tag_name}`) return { data: { sha: mainSha } };
          throw new Error(`Unexpected ref ${ref}`);
        },
        async compareCommitsWithBasehead({ basehead }) {
          if (!comparisons[basehead]) throw new Error(`Unexpected compare ${basehead}`);
          return { data: comparisons[basehead] };
        },
      },
    },
    async paginate(endpoint) {
      if (endpoint === listPulls) return [];
      if (endpoint === listReleases) return release ? [release] : [];
      throw new Error('Unexpected paginate');
    },
  };
}

test('releaseDecision triggers unified CI build when latest CI release lacks desktop installers', async () => {
  const mainSha = 'a'.repeat(40);
  const macSha = 'b'.repeat(40);
  const winSha = 'c'.repeat(40);
  const github = makeGithub({
    mainSha,
    macSha,
    winSha,
    release: makeCiRelease({ withDesktop: false }),
  });
  const decision = await releaseDecision({ github, context, sha: mainSha });
  assert.equal(decision.required, true);
  assert.match(decision.reason, /missing desktop installers/);
});

test('releaseDecision skips when main and both desktop branches match latest unified CI release', async () => {
  const mainSha = 'a'.repeat(40);
  const macSha = 'b'.repeat(40);
  const winSha = 'c'.repeat(40);
  const github = makeGithub({
    mainSha,
    macSha,
    winSha,
    release: makeCiRelease({
      withDesktop: true,
      body: formatDesktopCommitMarkers({ macosSha: macSha, windowsSha: winSha }),
    }),
  });
  const decision = await releaseDecision({ github, context, sha: mainSha });
  assert.equal(decision.required, false);
});

test('releaseDecision skips lightweight desktop changes and triggers on real desktop code changes', async () => {
  const mainSha = 'a'.repeat(40);
  const oldMac = 'b'.repeat(40);
  const newMac = 'd'.repeat(40);
  const winSha = 'c'.repeat(40);
  const release = makeCiRelease({
    withDesktop: true,
    body: formatDesktopCommitMarkers({ macosSha: oldMac, windowsSha: winSha }),
  });

  // README-only change on desktop/macos is skipped.
  const lightweightGithub = makeGithub({
    mainSha,
    macSha: newMac,
    winSha,
    release,
    comparisons: {
      [`${oldMac}...${newMac}`]: {
        status: 'ahead',
        base_commit: { sha: oldMac },
        merge_base_commit: { sha: oldMac },
        files: [{ filename: 'README.md', status: 'modified' }],
      },
    },
  });
  assert.equal((await releaseDecision({ github: lightweightGithub, context, sha: mainSha })).required, false);

  // Kotlin change on desktop/macos triggers unified CI release.
  const codeGithub = makeGithub({
    mainSha,
    macSha: newMac,
    winSha,
    release,
    comparisons: {
      [`${oldMac}...${newMac}`]: {
        status: 'ahead',
        base_commit: { sha: oldMac },
        merge_base_commit: { sha: oldMac },
        files: [{ filename: 'src/main/kotlin/Main.kt', status: 'modified' }],
      },
    },
  });
  const decision = await releaseDecision({ github: codeGithub, context, sha: mainSha });
  assert.equal(decision.required, true);
  assert.match(decision.reason, /desktop\/macos/);
});

test('hasSuccessfulUnifiedBuild requires Android, macOS, and Windows jobs to succeed', () => {
  const jobs = [
    {
      name: 'build',
      conclusion: 'success',
      steps: [
        { name: 'Build and verify unsigned CI release', conclusion: 'success' },
        { name: 'Upload unsigned CI APK', conclusion: 'success' },
      ],
    },
    {
      name: 'build-macos',
      conclusion: 'success',
      steps: [
        { name: 'Build macOS DMG', conclusion: 'success' },
        { name: 'Upload macOS CI bundle', conclusion: 'success' },
      ],
    },
    {
      name: 'build-windows',
      conclusion: 'success',
      steps: [
        { name: 'Build Windows portable ZIP and Setup installer', conclusion: 'success' },
        { name: 'Run WindowsSmoke and installer PE verification', conclusion: 'success' },
        { name: 'Upload Windows CI bundle', conclusion: 'success' },
      ],
    },
  ];
  assert.equal(hasSuccessfulUnifiedBuild(jobs), true);
  assert.equal(hasSuccessfulUnifiedBuild(jobs.slice(0, 2)), false);
});

test('validateStableApkMetadata accepts stable APK and rejects CI build metadata', () => {
  validateRange('v1.3.9', 'v1.3.8', '1.3.9');
  const stable = validateStableApkMetadata({
    applicationId: 'com.bileizhen.currentmusic',
    elements: [{ versionName: '1.3.9', versionCode: 4200000, outputFile: 'app-release-unsigned.apk', filters: [] }],
  }, 'v1.3.9');
  assert.deepEqual(stable, { tag: 'v1.3.9', file: 'CurrentMusic-Android-v1.3.9.apk' });

  assert.throws(() => validateStableApkMetadata({
    applicationId: 'com.bileizhen.currentmusic',
    elements: [{ versionName: '1.3.9-ci.371', versionCode: 4200371, outputFile: 'app-release-unsigned.apk', filters: [] }],
  }, 'v1.3.9'));
});
