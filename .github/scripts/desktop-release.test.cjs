'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const {
  readSourceVersion,
  verifyPlatformVersions,
  collectAssets,
  expectedDesktopFilenames,
  validateDesktopBundle,
  parseDesktopCommitMarkers,
  formatDesktopCommitMarkers,
  hasCompleteDesktopAssets,
  formatUnifiedSha256Sums,
  formatAssetTable,
} = require('./desktop-release.cjs');

test('verifyPlatformVersions checks all macOS version references', () => {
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

    assert.equal(readSourceVersion(tmp), '1.6.31');
    assert.deepEqual(verifyPlatformVersions('macos', '1.6.31', tmp), { platform: 'macos', version: '1.6.31' });

    fs.writeFileSync(path.join(tmp, 'dmg.sh'), 'version=1.6.30\nout="$O/Mac-1.6.30"\n');
    assert.throws(() => verifyPlatformVersions('macos', '1.6.31', tmp));
  } finally {
    fs.rmSync(tmp, { recursive: true, force: true });
  }
});

test('validateDesktopBundle verifies filenames, sizes, and SHA-256 digests', () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'cmx-bundle-test-'));
  try {
    const exeName = 'CurrentMusic-1.6.31-Windows-x64-Setup.exe';
    const zipName = 'CurrentMusic-1.6.31-Windows-x64.zip';
    fs.writeFileSync(path.join(tmp, exeName), Buffer.from('MZ-setup-binary'));
    fs.writeFileSync(path.join(tmp, zipName), Buffer.from('PK-portable-zip'));
    const assets = collectAssets(tmp, expectedDesktopFilenames('windows', '1.6.31'));
    fs.writeFileSync(
      path.join(tmp, 'windows-metadata.json'),
      JSON.stringify({ platform: 'windows', version: '1.6.31', sha: 'a'.repeat(40), assets }),
    );

    const verified = validateDesktopBundle(tmp, 'windows');
    assert.equal(verified.version, '1.6.31');
    assert.equal(verified.files.length, 2);
    assert.equal(verified.files[0].name, exeName);
    assert.equal(verified.files[1].name, zipName);

    // Tampered file fails SHA-256 verification.
    fs.writeFileSync(path.join(tmp, exeName), Buffer.from('MZ-corrupted-xx'));
    assert.throws(() => validateDesktopBundle(tmp, 'windows'));
  } finally {
    fs.rmSync(tmp, { recursive: true, force: true });
  }
});

test('desktop commit markers, asset completeness, and SHA256SUMS formatting work consistently', () => {
  const macosSha = '1'.repeat(40);
  const windowsSha = '2'.repeat(40);
  const marker = formatDesktopCommitMarkers({ macosSha, windowsSha });
  assert.deepEqual(parseDesktopCommitMarkers(`${marker}\n## Notes`), { macos: macosSha, windows: windowsSha });
  assert.equal(parseDesktopCommitMarkers('no markers here'), null);

  assert.equal(hasCompleteDesktopAssets([
    { name: 'CurrentMusic-Android-v1.3.8-ci.370.apk' },
    { name: 'SHA256SUMS.txt' },
  ]), false);
  assert.equal(hasCompleteDesktopAssets([
    { name: 'CurrentMusic-Android-v1.3.8-ci.371.apk' },
    { name: 'CurrentMusic-1.6.31-arm64.dmg' },
    { name: 'CurrentMusic-1.6.31-Windows-x64-Setup.exe' },
    { name: 'CurrentMusic-1.6.31-Windows-x64.zip' },
    { name: 'SHA256SUMS.txt' },
  ]), true);

  const sums = formatUnifiedSha256Sums([
    { name: 'a.apk', sha256: 'a'.repeat(64) },
    { name: 'b.dmg', sha256: 'b'.repeat(64) },
  ]);
  assert.equal(sums, `${'a'.repeat(64)}  a.apk\n${'b'.repeat(64)}  b.dmg\n`);
  const table = formatAssetTable([
    { platformLabel: 'Android', name: 'a.apk', size: 1024 * 1024, sha256: 'a'.repeat(64) },
  ]);
  assert.match(table, /\| Android \| `a\.apk` \| 1\.00 MiB \|/);
});
