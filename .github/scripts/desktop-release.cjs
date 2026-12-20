'use strict';

const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

const SEMVER_PATTERN = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;
const SHA_PATTERN = /^[a-f0-9]{40}$/;
const DESKTOP_COMMITS_MARKER = /<!--\s*desktop-commits:\s*macos=([a-f0-9]{40})\s+windows=([a-f0-9]{40})\s*-->/;

const ASSET_CONTENT_TYPES = {
  '.apk': 'application/vnd.android.package-archive',
  '.dmg': 'application/x-apple-diskimage',
  '.exe': 'application/vnd.microsoft.portable-executable',
  '.zip': 'application/zip',
  '.txt': 'text/plain; charset=utf-8',
};

const MAX_DESKTOP_ASSET_BYTES = 600 * 1024 * 1024;

function readSourceVersion(rootDir = '.') {
  const file = path.join(rootDir, 'shared/src/main/kotlin/DesktopUpdates.kt');
  if (!fs.existsSync(file)) {
    throw new Error(`缺少版本声明文件: ${file}`);
  }
  const content = fs.readFileSync(file, 'utf8');
  const match = content.match(/internal\s+const\s+val\s+currentDesktopVersion\s*=\s*"((?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*))"/);
  if (!match) {
    throw new Error(`无法从 ${file} 解析 currentDesktopVersion`);
  }
  return match[1];
}

function verifyPlatformVersions(platform, version, rootDir = '.') {
  if (platform !== 'macos' && platform !== 'windows') {
    throw new Error(`Unsupported desktop platform: ${platform}`);
  }
  if (!SEMVER_PATTERN.test(version || '')) {
    throw new Error(`非法版本号: ${version || '(空)'}`);
  }
  const sourceVersion = readSourceVersion(rootDir);
  if (sourceVersion !== version) {
    throw new Error(`目标版本 ${version} 与 DesktopUpdates.kt 中的 currentDesktopVersion (${sourceVersion}) 不一致`);
  }

  const checks = platform === 'macos'
    ? [
        ['src/main/kotlin/ExtraSettings.kt', `CurrentMusic Mac ${version}`],
        ['src/main/kotlin/ExtraSettings.kt', `macOS ${version}`],
        ['package.sh', `--app-version ${version}`],
        ['dmg.sh', `version=${version}`],
        ['dmg.sh', `out="$O/Mac-${version}"`],
      ]
    : [
        ['src/main/kotlin/ExtraSettings.kt', `CurrentMusic Windows ${version}`],
        ['src/main/kotlin/ExtraSettings.kt', `Windows ${version}`],
        ['README-Windows.txt', `CurrentMusic ${version} · Windows 10 / 11 x64`],
        ['pack.py', `'Windows-${version}'`],
        ['pack.py', `'CurrentMusic-${version}-Windows-x64.zip'`],
        ['installer/Build.sh', `out="$O/Windows-${version}"`],
        ['installer/Build.sh', `CurrentMusic-${version}-Windows-x64-Setup.exe`],
        ['installer/hostbuild.sh', `'Windows-${version}'`],
        ['installer/hostbuild.sh', `'CurrentMusic-${version}-Windows-x64.zip'`],
        ['installer/Layout.xaml', `CurrentMusic   ·   ${version}   ·   x64`],
        ['installer/Setup.cs', `[assembly:AssemblyVersion("${version}.0")]`],
        ['installer/Setup.cs', `[assembly:AssemblyFileVersion("${version}.0")]`],
        ['installer/Setup.cs', `SetValue("DisplayVersion","${version}")`],
        ['installer/app.manifest', `version="${version}.0"`],
      ];

  const failures = [];
  for (const [relPath, expected] of checks) {
    const absPath = path.join(rootDir, relPath);
    if (!fs.existsSync(absPath)) {
      failures.push(`${relPath}: 文件不存在`);
      continue;
    }
    const text = fs.readFileSync(absPath, 'utf8');
    if (!text.includes(expected)) {
      failures.push(`${relPath}: 未找到预期版本片段 \`${expected}\``);
    }
  }
  if (failures.length > 0) {
    throw new Error(`版本号一致性检查失败（期望 ${version}）：\n- ${failures.join('\n- ')}`);
  }
  return { platform, version };
}

function sha256Buffer(buffer) {
  return crypto.createHash('sha256').update(buffer).digest('hex');
}

function sha256File(filePath) {
  return sha256Buffer(fs.readFileSync(filePath));
}

function collectAssets(distDir, fileNames) {
  const assets = [];
  for (const name of fileNames) {
    if (!name || name.includes('/') || name.includes('\\') || name.includes('..')) {
      throw new Error(`非法产物文件名: ${name}`);
    }
    const fullPath = path.join(distDir, name);
    if (!fs.existsSync(fullPath)) {
      throw new Error(`缺少预期构建产物: ${fullPath}`);
    }
    const stat = fs.statSync(fullPath);
    if (!stat.isFile() || stat.size <= 0) {
      throw new Error(`无效构建产物文件: ${fullPath}`);
    }
    assets.push({
      name,
      size: stat.size,
      sha256: sha256File(fullPath),
    });
  }
  return assets;
}

function expectedDesktopFilenames(platform, version) {
  if (!SEMVER_PATTERN.test(version || '')) {
    throw new Error(`非法桌面版本号: ${version || '(空)'}`);
  }
  if (platform === 'macos') {
    return [`CurrentMusic-${version}-arm64.dmg`];
  }
  if (platform === 'windows') {
    return [
      `CurrentMusic-${version}-Windows-x64-Setup.exe`,
      `CurrentMusic-${version}-Windows-x64.zip`,
    ];
  }
  throw new Error(`Unsupported desktop platform: ${platform}`);
}

function validateDesktopBundle(bundleDir, platform) {
  if (platform !== 'macos' && platform !== 'windows') {
    throw new Error(`Unsupported desktop platform: ${platform}`);
  }
  const metaPath = path.join(bundleDir, `${platform}-metadata.json`);
  if (!fs.existsSync(metaPath)) {
    throw new Error(`缺少 ${platform} 构建元数据: ${metaPath}`);
  }
  const meta = JSON.parse(fs.readFileSync(metaPath, 'utf8'));
  if (meta.platform !== platform || !SEMVER_PATTERN.test(meta.version || '') || !SHA_PATTERN.test(meta.sha || '')) {
    throw new Error(`${platform} 构建元数据字段非法`);
  }
  const expectedNames = expectedDesktopFilenames(platform, meta.version);
  const declared = Array.isArray(meta.assets) ? meta.assets : [];
  if (declared.length !== expectedNames.length || expectedNames.some((n, i) => declared[i]?.name !== n)) {
    throw new Error(`${platform} 产物清单与预期文件不匹配`);
  }
  const files = [];
  for (const item of declared) {
    if (path.basename(item.name) !== item.name) {
      throw new Error(`非法文件名: ${item.name}`);
    }
    const fullPath = path.join(bundleDir, item.name);
    if (!fs.existsSync(fullPath)) {
      throw new Error(`缺少 ${platform} 产物文件: ${item.name}`);
    }
    const data = fs.readFileSync(fullPath);
    const sha256 = sha256Buffer(data);
    if (data.length <= 0 || data.length > MAX_DESKTOP_ASSET_BYTES || data.length !== item.size || sha256 !== item.sha256) {
      throw new Error(`${platform} 产物校验失败: ${item.name}`);
    }
    const ext = path.extname(item.name).toLowerCase();
    files.push({
      platformLabel: platform === 'macos' ? 'macOS (Apple Silicon)' : 'Windows (x64)',
      name: item.name,
      data,
      size: data.length,
      sha256,
      contentType: ASSET_CONTENT_TYPES[ext] || 'application/octet-stream',
    });
  }
  return { platform, version: meta.version, sha: meta.sha, files };
}

function parseDesktopCommitMarkers(body) {
  if (typeof body !== 'string') return null;
  const match = DESKTOP_COMMITS_MARKER.exec(body);
  if (!match) return null;
  return { macos: match[1], windows: match[2] };
}

function formatDesktopCommitMarkers({ macosSha, windowsSha }) {
  if (!SHA_PATTERN.test(macosSha || '') || !SHA_PATTERN.test(windowsSha || '')) {
    throw new Error('Invalid desktop commit SHAs for marker');
  }
  return `<!-- desktop-commits: macos=${macosSha} windows=${windowsSha} -->`;
}

function hasCompleteDesktopAssets(assets) {
  const names = (assets || []).map((a) => a?.name || '');
  const hasMac = names.some((n) => /^CurrentMusic-\d+\.\d+\.\d+-arm64\.dmg$/.test(n));
  const hasWinSetup = names.some((n) => /^CurrentMusic-\d+\.\d+\.\d+-Windows-x64-Setup\.exe$/.test(n));
  const hasWinZip = names.some((n) => /^CurrentMusic-\d+\.\d+\.\d+-Windows-x64\.zip$/.test(n));
  return hasMac && hasWinSetup && hasWinZip;
}

function formatSizeMb(bytes) {
  return `${(bytes / (1024 * 1024)).toFixed(2)} MiB`;
}

function formatUnifiedSha256Sums(entries) {
  return entries.map((e) => `${e.sha256}  ${e.name}\n`).join('');
}

function formatAssetTable(entries) {
  const rows = entries.map((e) => `| ${e.platformLabel} | \`${e.name}\` | ${formatSizeMb(e.size)} | \`${e.sha256}\` |`);
  return [
    '| 平台 | 文件 | 大小 | SHA-256 |',
    '| --- | --- | ---: | --- |',
    ...rows,
  ].join('\n');
}

module.exports = {
  ASSET_CONTENT_TYPES,
  readSourceVersion,
  verifyPlatformVersions,
  sha256Buffer,
  sha256File,
  collectAssets,
  expectedDesktopFilenames,
  validateDesktopBundle,
  parseDesktopCommitMarkers,
  formatDesktopCommitMarkers,
  hasCompleteDesktopAssets,
  formatSizeMb,
  formatUnifiedSha256Sums,
  formatAssetTable,
};
