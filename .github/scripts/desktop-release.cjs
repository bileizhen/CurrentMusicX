'use strict';

const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

const TAG_PATTERNS = {
  macos: /^macos-v(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/,
  windows: /^windows-v(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/,
};

const PLATFORM_TITLES = {
  macos: 'macOS',
  windows: 'Windows',
};

const ASSET_CONTENT_TYPES = {
  '.dmg': 'application/x-apple-diskimage',
  '.exe': 'application/vnd.microsoft.portable-executable',
  '.zip': 'application/zip',
  '.txt': 'text/plain; charset=utf-8',
};

function compareSemver(a, b) {
  const pa = a.split('.').map(Number);
  const pb = b.split('.').map(Number);
  for (let i = 0; i < 3; i += 1) {
    if (pa[i] !== pb[i]) return pa[i] - pb[i];
  }
  return 0;
}

function parseTag(tag, platform) {
  if (!TAG_PATTERNS[platform]) {
    throw new Error(`Unsupported desktop platform: ${platform}`);
  }
  if (typeof tag !== 'string' || !TAG_PATTERNS[platform].test(tag)) {
    throw new Error(`发布标签必须符合 ${platform}-vX.Y.Z 格式，当前为: ${tag || '(空)'}`);
  }
  const version = tag.slice(`${platform}-v`.length);
  return { platform, tag, version };
}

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
  if (!TAG_PATTERNS[platform]) {
    throw new Error(`Unsupported desktop platform: ${platform}`);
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

function resolveReleaseIdentity({ platform, eventName, refName, inputTag, rootDir = '.' }) {
  const sourceVersion = readSourceVersion(rootDir);
  const rawTag = eventName === 'push'
    ? (refName || '').trim()
    : ((inputTag || '').trim() || `${platform}-v${sourceVersion}`);
  const parsed = parseTag(rawTag, platform);
  verifyPlatformVersions(platform, parsed.version, rootDir);
  return parsed;
}

function sha256File(filePath) {
  const hash = crypto.createHash('sha256');
  hash.update(fs.readFileSync(filePath));
  return hash.digest('hex');
}

function findPreviousDesktopRelease(releases, platform, currentTag) {
  const { version: currentVersion } = parseTag(currentTag, platform);
  const pattern = TAG_PATTERNS[platform];
  const candidates = [];
  for (const release of releases || []) {
    if (!release || release.draft || release.prerelease || typeof release.tag_name !== 'string') {
      continue;
    }
    if (!pattern.test(release.tag_name)) continue;
    const version = release.tag_name.slice(`${platform}-v`.length);
    if (compareSemver(version, currentVersion) < 0) {
      candidates.push({ release, version });
    }
  }
  candidates.sort((a, b) => compareSemver(b.version, a.version));
  return candidates[0]?.release || null;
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

function formatSizeMb(bytes) {
  return `${(bytes / (1024 * 1024)).toFixed(2)} MiB`;
}

async function verifyTagTarget({ github, repo, tag, sha }) {
  try {
    const existing = (await github.rest.repos.getCommit({ ...repo, ref: `tags/${tag}` })).data;
    if (existing?.sha !== sha) {
      throw new Error(`标签 ${tag} 已存在且指向提交 ${existing?.sha || '(未知)'}，与本次构建提交 ${sha} 不一致`);
    }
  } catch (error) {
    if (error && (error.status === 404 || error.status === 422)) {
      return;
    }
    throw error;
  }
}

async function buildReleaseNotes({ github, context, platform, tag, version, sha, summary, assets, runUrl, verificationLines, allowExistingTag = false }) {
  const repo = context.repo;
  const fullName = `${repo.owner}/${repo.repo}`;
  const title = PLATFORM_TITLES[platform];

  const releases = await github.paginate(github.rest.repos.listReleases, { ...repo, per_page: 100 });
  if (!allowExistingTag) {
    if (releases.some((r) => r.tag_name === tag)) {
      throw new Error(`标签 ${tag} 已存在对应 Release，拒绝覆盖现有说明与附件`);
    }
    await verifyTagTarget({ github, repo, tag, sha });
  }
  const previous = findPreviousDesktopRelease(releases, platform, tag);

  let changelogSection = '';
  if (previous) {
    try {
      const comparison = (await github.rest.repos.compareCommitsWithBasehead({
        ...repo,
        basehead: `${previous.tag_name}...${sha}`,
        per_page: 100,
        page: 1,
      })).data;
      const lines = (comparison.commits || []).map((commit) => {
        const firstLine = (commit.commit.message || '').split(/\r?\n/, 1)[0].replace(/[\[\]<>]/g, '').slice(0, 200);
        const author = commit.author?.login ? ` by @${commit.author.login}` : '';
        return `- ${firstLine}${author} ([${commit.sha.slice(0, 7)}](https://github.com/${fullName}/commit/${commit.sha}))`;
      });
      changelogSection = [
        `## 变更记录（自 ${previous.tag_name}）`,
        '',
        lines.length ? lines.join('\n') : '- 无新增提交。',
        '',
        `**完整对比**：https://github.com/${fullName}/compare/${previous.tag_name}...${tag}`,
      ].join('\n');
    } catch {
      changelogSection = `## 变更记录\n\n目标分支提交：[\`${sha.slice(0, 9)}\`](https://github.com/${fullName}/commit/${sha})`;
    }
  } else {
    changelogSection = [
      '## 变更记录',
      '',
      `首个独立发布的 CurrentMusic ${title} 桌面版（基于独立分支 \`desktop/${platform}\` 提交 [\`${sha.slice(0, 9)}\`](https://github.com/${fullName}/commit/${sha})）。`,
    ].join('\n');
  }

  const assetRows = assets.map((a) => `| \`${a.name}\` | ${formatSizeMb(a.size)} | \`${a.sha256}\` |`).join('\n');
  const cleanSummary = (summary || '').trim();
  const sections = [
    '<!-- 发布提醒：点击 Publish release 前请务必取消勾选 "Set as the latest release"，避免覆盖 Android 正式版的 Latest 标记 -->',
    `## CurrentMusic ${title} v${version}`,
    '',
  ];
  if (cleanSummary) {
    sections.push(cleanSummary, '');
  }
  sections.push(
    changelogSection,
    '',
    '## 安装包与校验',
    '',
    '| 文件 | 大小 | SHA-256 |',
    '| --- | ---: | --- |',
    assetRows,
    '',
    '## 构建与验证说明',
    '',
    `- 来源分支：\`desktop/${platform}\`（提交 \`${sha}\`）`,
    `- 构建流水线：[GitHub Actions Run](${runUrl})`,
    ...verificationLines.map((line) => `- ${line}`),
    '- 本版本采用独立标签与非 Latest 发布策略，不影响 Android 正式版更新通道；桌面端应用内更新会自动识别本版本的安装包与 GitHub SHA-256 摘要。',
    '',
  );
  return {
    previousTag: previous?.tag_name || null,
    body: sections.join('\n'),
  };
}

async function createDraftRelease({ github, context, core, metadataPath, notesPath, distDir }) {
  const repo = context.repo;
  const metadata = JSON.parse(fs.readFileSync(metadataPath, 'utf8'));
  const { platform, tag, version } = parseTag(metadata.tag, metadata.platform);
  if (metadata.version !== version) {
    throw new Error(`元数据版本不一致: ${metadata.version} !== ${version}`);
  }
  if (!/^[a-f0-9]{40}$/.test(metadata.sha || '')) {
    throw new Error(`非法目标提交 SHA: ${metadata.sha}`);
  }
  const notes = fs.readFileSync(notesPath, 'utf8');
  if (!notes.trim()) {
    throw new Error('Release 说明为空');
  }

  const releases = await github.paginate(github.rest.repos.listReleases, { ...repo, per_page: 100 });
  if (releases.some((r) => r.tag_name === tag)) {
    throw new Error(`标签 ${tag} 已有对应 Release，已中止以避免覆盖`);
  }
  await verifyTagTarget({ github, repo, tag, sha: metadata.sha });

  // Re-verify all local files before touching GitHub Releases.
  const filesToUpload = [];
  for (const item of metadata.assets || []) {
    const filePath = path.join(distDir, item.name);
    if (!fs.existsSync(filePath)) {
      throw new Error(`待上传产物缺失: ${item.name}`);
    }
    const buf = fs.readFileSync(filePath);
    const actualSha = crypto.createHash('sha256').update(buf).digest('hex');
    if (buf.length !== item.size || actualSha !== item.sha256) {
      throw new Error(`待上传产物校验失败: ${item.name}`);
    }
    const ext = path.extname(item.name).toLowerCase();
    filesToUpload.push({
      name: item.name,
      data: buf,
      sha256: actualSha,
      contentType: ASSET_CONTENT_TYPES[ext] || 'application/octet-stream',
      verifyDigest: ext !== '.txt',
    });
  }
  if (filesToUpload.length === 0) {
    throw new Error('缺少待上传的构建产物');
  }

  const title = `CurrentMusic ${PLATFORM_TITLES[platform]} v${version}`;
  const release = (await github.rest.repos.createRelease({
    ...repo,
    tag_name: tag,
    target_commitish: metadata.sha,
    name: title,
    body: notes,
    draft: true,
    prerelease: false,
    make_latest: 'false',
  })).data;

  try {
    for (const file of filesToUpload) {
      const uploaded = (await github.rest.repos.uploadReleaseAsset({
        url: release.upload_url,
        name: file.name,
        data: file.data,
        headers: {
          'content-type': file.contentType,
          'content-length': file.data.length,
        },
      })).data;
      if (uploaded.size !== file.data.length) {
        throw new Error(`上传大小校验失败: ${file.name} (${uploaded.size} !== ${file.data.length})`);
      }
      if (file.verifyDigest && uploaded.digest && uploaded.digest !== `sha256:${file.sha256}`) {
        throw new Error(`GitHub 摘要校验失败: ${file.name} (${uploaded.digest} !== sha256:${file.sha256})`);
      }
      core.info(`Uploaded ${file.name} (${file.data.length} bytes, sha256:${file.sha256})`);
    }
  } catch (error) {
    // Clean up partial draft on upload failure so a retry with the same tag succeeds cleanly.
    try {
      await github.rest.repos.deleteRelease({ ...repo, release_id: release.id });
    } catch {
      // Ignore secondary cleanup error and surface original failure.
    }
    throw error;
  }

  await core.summary
    .addHeading(`已创建 ${title} 草稿 Release`)
    .addRaw([
      `- 草稿地址：${release.html_url}`,
      `- 标签：\`${tag}\`（指向提交 \`${metadata.sha}\`）`,
      `- 上传文件：${filesToUpload.map((f) => `\`${f.name}\``).join('、')}`,
      '',
      '> [!IMPORTANT]',
      '> 在 GitHub 页面核对并点击 **Publish release** 时，请务必确认**取消勾选 "Set as the latest release"**，避免覆盖 Android 正式版的 `Latest` 更新通道。',
    ].join('\n'))
    .write();

  core.info(`Created draft release: ${release.html_url}`);
  return release;
}

module.exports = {
  TAG_PATTERNS,
  compareSemver,
  parseTag,
  readSourceVersion,
  verifyPlatformVersions,
  resolveReleaseIdentity,
  sha256File,
  findPreviousDesktopRelease,
  collectAssets,
  verifyTagTarget,
  buildReleaseNotes,
  createDraftRelease,
};
