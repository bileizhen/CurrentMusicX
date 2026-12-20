'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const {
  compareSemver,
  parseTag,
  findPreviousDesktopRelease,
  resolveReleaseIdentity,
  collectAssets,
  verifyTagTarget,
  createDraftRelease,
} = require('./desktop-release.cjs');

test('parseTag accepts valid macos and windows tags and rejects cross-platform or invalid tags', () => {
  assert.deepEqual(parseTag('macos-v1.6.31', 'macos'), {
    platform: 'macos',
    tag: 'macos-v1.6.31',
    version: '1.6.31',
  });
  assert.deepEqual(parseTag('windows-v2.0.0', 'windows'), {
    platform: 'windows',
    tag: 'windows-v2.0.0',
    version: '2.0.0',
  });
  assert.throws(() => parseTag('windows-v1.6.31', 'macos'));
  assert.throws(() => parseTag('v1.6.31', 'macos'));
  assert.throws(() => parseTag('macos-v01.6.31', 'macos'));
  assert.throws(() => parseTag('macos-v1.6.31-rc.1', 'macos'));
});

test('compareSemver orders numeric segments properly', () => {
  assert.ok(compareSemver('1.6.31', '1.6.9') > 0);
  assert.ok(compareSemver('1.6.31', '1.6.31') === 0);
  assert.ok(compareSemver('1.6.31', '1.10.0') < 0);
});

test('findPreviousDesktopRelease ignores drafts, prereleases, Android tags, other platforms, and newer versions', () => {
  const releases = [
    { tag_name: 'v1.3.8', draft: false, prerelease: false },
    { tag_name: 'v1.3.8-ci.369', draft: false, prerelease: true },
    { tag_name: 'windows-v1.6.30', draft: false, prerelease: false },
    { tag_name: 'macos-v1.6.32', draft: false, prerelease: false },
    { tag_name: 'macos-v1.6.30', draft: true, prerelease: false },
    { tag_name: 'macos-v1.6.29', draft: false, prerelease: true },
    { tag_name: 'macos-v1.6.9', draft: false, prerelease: false },
    { tag_name: 'macos-v1.6.28', draft: false, prerelease: false },
  ];
  const prev = findPreviousDesktopRelease(releases, 'macos', 'macos-v1.6.31');
  assert.equal(prev?.tag_name, 'macos-v1.6.28');
  assert.equal(findPreviousDesktopRelease(releases, 'macos', 'macos-v1.6.8'), null);
});

test('resolveReleaseIdentity validates all macOS version references and derives tag on dispatch', () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'cmx-mac-test-'));
  try {
    fs.mkdirSync(path.join(tmp, 'shared/src/main/kotlin'), { recursive: true });
    fs.mkdirSync(path.join(tmp, 'src/main/kotlin'), { recursive: true });
    fs.writeFileSync(
      path.join(tmp, 'shared/src/main/kotlin/DesktopUpdates.kt'),
      'internal const val currentDesktopVersion="1.6.31"\n',
    );
    fs.writeFileSync(
      path.join(tmp, 'src/main/kotlin/ExtraSettings.kt'),
      'listOf("CurrentMusic Mac 1.6.31")\nLabel("CurrentMusic  ·  macOS 1.6.31")\n',
    );
    fs.writeFileSync(path.join(tmp, 'package.sh'), 'jpackage --app-version 1.6.31\n');
    fs.writeFileSync(path.join(tmp, 'dmg.sh'), 'version=1.6.31\nout="$O/Mac-1.6.31"\n');

    const derived = resolveReleaseIdentity({
      platform: 'macos',
      eventName: 'workflow_dispatch',
      refName: 'desktop/macos',
      inputTag: '',
      rootDir: tmp,
    });
    assert.deepEqual(derived, { platform: 'macos', tag: 'macos-v1.6.31', version: '1.6.31' });

    // Mismatched tag fails loudly.
    assert.throws(() => resolveReleaseIdentity({
      platform: 'macos',
      eventName: 'push',
      refName: 'macos-v1.6.32',
      inputTag: '',
      rootDir: tmp,
    }));

    // Mismatched dmg.sh fails loudly.
    fs.writeFileSync(path.join(tmp, 'dmg.sh'), 'version=1.6.30\nout="$O/Mac-1.6.30"\n');
    assert.throws(() => resolveReleaseIdentity({
      platform: 'macos',
      eventName: 'workflow_dispatch',
      refName: 'desktop/macos',
      inputTag: 'macos-v1.6.31',
      rootDir: tmp,
    }));
  } finally {
    fs.rmSync(tmp, { recursive: true, force: true });
  }
});

test('collectAssets computes sha256 and rejects missing or path-traversal filenames', () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'cmx-assets-test-'));
  try {
    fs.writeFileSync(path.join(tmp, 'sample.txt'), 'hello\n');
    const assets = collectAssets(tmp, ['sample.txt']);
    assert.equal(assets.length, 1);
    assert.equal(assets[0].size, 6);
    assert.equal(assets[0].sha256, '5891b5b522d5df086d0ff0b110fbd9d21bb4fc7163af34d08286a2e846f6be03');
    assert.throws(() => collectAssets(tmp, ['../sample.txt']));
    assert.throws(() => collectAssets(tmp, ['missing.dmg']));
  } finally {
    fs.rmSync(tmp, { recursive: true, force: true });
  }
});

test('createDraftRelease always enforces draft=true, prerelease=false, make_latest=false and cleans up on upload failure', async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'cmx-draft-test-'));
  try {
    const dmgData = Buffer.from('fake-dmg-payload');
    const dmgName = 'CurrentMusic-1.6.31-arm64.dmg';
    fs.writeFileSync(path.join(tmp, dmgName), dmgData);
    fs.writeFileSync(path.join(tmp, 'SHA256SUMS.txt'), 'abc  CurrentMusic-1.6.31-arm64.dmg\n');
    const assets = collectAssets(tmp, [dmgName, 'SHA256SUMS.txt']);
    const metadataPath = path.join(tmp, 'metadata.json');
    const notesPath = path.join(tmp, 'release-notes.md');
    fs.writeFileSync(metadataPath, JSON.stringify({
      platform: 'macos',
      tag: 'macos-v1.6.31',
      version: '1.6.31',
      sha: 'a'.repeat(40),
      assets,
    }));
    fs.writeFileSync(notesPath, '## Notes\n');

    let createPayload = null;
    const uploaded = [];
    const github = {
      paginate: async () => [],
      rest: {
        repos: {
          listReleases: () => {},
          getCommit: async () => {
            const err = new Error('Not Found');
            err.status = 404;
            throw err;
          },
          createRelease: async (args) => {
            createPayload = args;
            return { data: { id: 99, html_url: 'https://github.com/o/r/releases/tag/macos-v1.6.31', upload_url: 'https://uploads/99' } };
          },
          uploadReleaseAsset: async ({ name, data }) => {
            uploaded.push(name);
            const match = assets.find((a) => a.name === name);
            return { data: { size: data.length, digest: `sha256:${match.sha256}` } };
          },
          deleteRelease: async () => { throw new Error('Should not delete on success'); },
        },
      },
    };
    const core = {
      info: () => {},
      summary: {
        addHeading() { return this; },
        addRaw() { return this; },
        async write() {},
      },
    };
    await createDraftRelease({
      github,
      context: { repo: { owner: 'o', repo: 'r' } },
      core,
      metadataPath,
      notesPath,
      distDir: tmp,
    });
    assert.equal(createPayload.draft, true);
    assert.equal(createPayload.prerelease, false);
    assert.equal(createPayload.make_latest, 'false');
    assert.deepEqual(uploaded, [dmgName, 'SHA256SUMS.txt']);

    // Verify cleanup on digest mismatch.
    let deletedId = null;
    const failingGithub = {
      paginate: async () => [],
      rest: {
        repos: {
          listReleases: () => {},
          getCommit: async () => ({ data: { sha: 'a'.repeat(40) } }),
          createRelease: async () => ({ data: { id: 100, html_url: 'https://github.com/o/r/releases/100', upload_url: 'https://uploads/100' } }),
          uploadReleaseAsset: async ({ data }) => ({ data: { size: data.length, digest: 'sha256:' + '0'.repeat(64) } }),
          deleteRelease: async ({ release_id }) => { deletedId = release_id; },
        },
      },
    };
    await assert.rejects(() => createDraftRelease({
      github: failingGithub,
      context: { repo: { owner: 'o', repo: 'r' } },
      core,
      metadataPath,
      notesPath,
      distDir: tmp,
    }));
    assert.equal(deletedId, 100);

    // Reject if existing Git tag points to a different commit.
    const mismatchedTagGithub = {
      paginate: async () => [],
      rest: {
        repos: {
          listReleases: () => {},
          getCommit: async () => ({ data: { sha: 'b'.repeat(40) } }),
          createRelease: async () => { throw new Error('Should not create release on tag mismatch'); },
        },
      },
    };
    await assert.rejects(() => createDraftRelease({
      github: mismatchedTagGithub,
      context: { repo: { owner: 'o', repo: 'r' } },
      core,
      metadataPath,
      notesPath,
      distDir: tmp,
    }), /不一致/);
  } finally {
    fs.rmSync(tmp, { recursive: true, force: true });
  }
});

test('verifyTagTarget accepts absent or matching tag and rejects mismatched commit', async () => {
  const sha = 'a'.repeat(40);
  await verifyTagTarget({
    github: { rest: { repos: { getCommit: async () => { const e = new Error('404'); e.status = 404; throw e; } } } },
    repo: { owner: 'o', repo: 'r' },
    tag: 'macos-v1.6.31',
    sha,
  });
  await verifyTagTarget({
    github: { rest: { repos: { getCommit: async () => ({ data: { sha } }) } } },
    repo: { owner: 'o', repo: 'r' },
    tag: 'macos-v1.6.31',
    sha,
  });
  await assert.rejects(() => verifyTagTarget({
    github: { rest: { repos: { getCommit: async () => ({ data: { sha: 'c'.repeat(40) } }) } } },
    repo: { owner: 'o', repo: 'r' },
    tag: 'macos-v1.6.31',
    sha,
  }), /不一致/);
});
