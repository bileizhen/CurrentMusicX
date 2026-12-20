'use strict';

const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const {
  ASSET_CONTENT_TYPES,
  validateDesktopBundle,
  formatDesktopCommitMarkers,
  formatUnifiedSha256Sums,
  formatAssetTable,
} = require('./desktop-release.cjs');

function validateRange(tag, previous, version) {
  const pattern = /^v(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;
  if (!pattern.test(tag) || !pattern.test(previous)) throw new Error('必须使用稳定版本 tag：vX.Y.Z');
  if (tag === previous || tag !== `v${version}`) throw new Error('版本范围或 app versionName 不匹配');
  const a = tag.slice(1).split('.').map(Number);
  const b = previous.slice(1).split('.').map(Number);
  const different = a.findIndex((part, i) => part !== b[i]);
  if (different < 0 || a[different] < b[different]) throw new Error('本次版本必须大于上次版本');
}

function validateStableApkMetadata(metadata, expectedTag) {
  const expectedVersion = expectedTag.slice(1);
  const items = metadata.elements;
  if (metadata.applicationId !== 'com.bileizhen.currentmusic' || items?.length !== 1) {
    throw new Error('Expected one universal CurrentMusic APK');
  }
  const item = items[0];
  if (item.filters?.length) throw new Error('Expected a universal APK without ABI or density filters');
  if (item.versionName !== expectedVersion || !Number.isInteger(item.versionCode) ||
      item.versionCode < 100000 || item.versionCode % 100000 !== 0 ||
      path.basename(item.outputFile) !== item.outputFile || !item.outputFile.endsWith('.apk')) {
    throw new Error(`正式版 APK 元数据与 ${expectedTag} 不匹配（versionName=${item.versionName}, versionCode=${item.versionCode}）`);
  }
  return { tag: expectedTag, file: `CurrentMusic-Android-${expectedTag}.apk` };
}

function prepareApkArtifact() {
  const tag = process.env.RELEASE_TAG;
  if (!/^v(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/.test(tag || '')) {
    throw new Error(`非法正式版标签: ${tag || '(空)'}`);
  }
  const directory = 'app/build/outputs/apk/release';
  const metadata = JSON.parse(fs.readFileSync(`${directory}/output-metadata.json`, 'utf8'));
  const result = validateStableApkMetadata(metadata, tag);
  fs.mkdirSync('release-android-unsigned', { recursive: true });
  fs.copyFileSync(path.join(directory, metadata.elements[0].outputFile), `release-android-unsigned/${result.file}`);
  fs.writeFileSync('release-android-unsigned/output-metadata.json', JSON.stringify(metadata));
}

async function prepare({ github, context, core }) {
  const repo = context.repo;
  const tag = (process.env.RELEASE_TAG || '').trim();
  let previous = (process.env.PREVIOUS_TAG || '').trim();
  if (!previous) {
    const latest = (await github.rest.repos.getLatestRelease(repo)).data;
    if (!latest || latest.draft || latest.prerelease) {
      throw new Error('无法自动识别上次已发布正式版本，请手动填写 previous_tag');
    }
    previous = latest.tag_name;
    core.info(`自动识别上次正式版 tag: ${previous}`);
  }
  // Validate before using refs in URLs; git refs are never interpolated into shell.
  validateRange(tag, previous, tag.slice(1));
  const target = (await github.rest.repos.getCommit({ ...repo, ref: tag })).data.sha;
  const base = (await github.rest.repos.getCommit({ ...repo, ref: previous })).data.sha;
  const ancestry = (await github.rest.repos.compareCommitsWithBasehead({ ...repo, basehead: `${target}...main` })).data;
  if (!['ahead', 'identical'].includes(ancestry.status)) throw new Error('目标 tag 不在 main 历史上');
  const range = (await github.rest.repos.compareCommitsWithBasehead({ ...repo, basehead: `${base}...${target}` })).data;
  if (range.status !== 'ahead') throw new Error('上次 tag 必须是本次 tag 的祖先且包含新提交');
  const config = (await github.rest.repos.getContent({ ...repo, path: 'app/build.gradle.kts', ref: target })).data;
  const version = Buffer.from(config.content, 'base64').toString('utf8').match(/versionName\s*=\s*"([^"]+)"/)?.[1];
  validateRange(tag, previous, version);
  const previousRelease = (await github.rest.repos.getReleaseByTag({ ...repo, tag: previous })).data;
  if (previousRelease.draft || previousRelease.prerelease) throw new Error('上次 tag 必须对应已发布的正式版本');
  const releases = await github.paginate(github.rest.repos.listReleases, { ...repo, per_page: 100 });
  if (releases.some((release) => release.tag_name === tag)) throw new Error('该版本已有 Release，不覆盖现有说明与附件');

  const notes = (await github.rest.repos.generateReleaseNotes({
    ...repo,
    tag_name: tag,
    previous_tag_name: previous,
    target_commitish: target,
    configuration_file_path: '.github/release.yml',
  })).data;
  const summary = (process.env.RELEASE_SUMMARY || '').trim();
  const baseBody = `## 更新说明\n\n${summary}\n\n${notes.body}\n`;
  fs.writeFileSync('release-draft.txt', baseBody, 'utf8');
  core.setOutput('target', target);
  core.setOutput('tag', tag);
  core.setOutput('previous_tag', previous);
}

async function create({ github, context, core }) {
  const repo = context.repo;
  const fullName = `${repo.owner}/${repo.repo}`;
  const tag = (process.env.RELEASE_TAG || '').trim();
  const target = (process.env.RELEASE_TARGET || '').trim();
  if (!/^v(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/.test(tag) || !/^[a-f0-9]{40}$/.test(target)) {
    throw new Error('Invalid release tag or target SHA');
  }
  // Recheck before publication; never overwrite a previously created release.
  const releases = await github.paginate(github.rest.repos.listReleases, { ...repo, per_page: 100 });
  if (releases.some((release) => release.tag_name === tag)) throw new Error('该版本已存在，停止创建');

  const apkMeta = JSON.parse(fs.readFileSync('release-android-unsigned/output-metadata.json', 'utf8'));
  const { file: apkFile } = validateStableApkMetadata(apkMeta, tag);
  const apk = fs.readFileSync(`release-android-unsigned/${apkFile}`);
  if (apk.length < 4 || apk.length > 128 * 1024 * 1024 || apk.readUInt32LE(0) !== 0x04034b50) {
    throw new Error('Invalid signed Android APK');
  }
  const apkSha256 = crypto.createHash('sha256').update(apk).digest('hex');

  const macBundle = validateDesktopBundle('release-macos', 'macos');
  const winBundle = validateDesktopBundle('release-windows', 'windows');

  const binaryEntries = [
    {
      platformLabel: 'Android',
      name: apkFile,
      data: apk,
      size: apk.length,
      sha256: apkSha256,
      contentType: ASSET_CONTENT_TYPES['.apk'],
    },
    ...macBundle.files,
    ...winBundle.files,
  ];
  const sumsText = formatUnifiedSha256Sums(binaryEntries);
  const assetTable = formatAssetTable(binaryEntries);
  const desktopMarker = formatDesktopCommitMarkers({ macosSha: macBundle.sha, windowsSha: winBundle.sha });
  const runUrl = `${context.serverUrl}/${fullName}/actions/runs/${context.runId}`;

  const baseNotes = fs.readFileSync('release-draft.txt', 'utf8').trim();
  const body = [
    desktopMarker,
    baseNotes,
    '',
    '## 安装包与校验',
    '',
    assetTable,
    '',
    '## Installation & Verification',
    '',
    `- Android（\`main\`）：基于 \`${target}\` 执行正式版 Release 编译（含 \`lintVitalRelease\`）并使用正式证书签名。`,
    `- macOS Apple Silicon（\`desktop/macos\`）：基于 \`${macBundle.sha}\`（v${macBundle.version}）构建，已通过 \`codesign --verify\` 与 \`hdiutil verify\`（临时签名，未公证）。`,
    `- Windows x64（\`desktop/windows\`）：基于 \`${winBundle.sha}\`（v${winBundle.version}）构建便携版与 \`.NET 4.8\` 安装器，已通过 \`verify_pe.py\` 与 \`WindowsSmoke\` 校验（未代码签名）。`,
    `- 构建流水线：[Prepare release draft](${runUrl})；真机验收与最终发布请维护者核对后点击 Publish。`,
    '',
  ].join('\n');

  const release = (await github.rest.repos.createRelease({
    ...repo,
    tag_name: tag,
    target_commitish: target,
    name: `CurrentMusic ${tag}`,
    body,
    draft: true,
    prerelease: false,
  })).data;

  const upload = async (name, data, type) => github.rest.repos.uploadReleaseAsset({
    url: release.upload_url,
    name,
    data,
    headers: { 'content-type': type, 'content-length': data.length },
  });

  try {
    for (const entry of binaryEntries) {
      const asset = (await upload(entry.name, entry.data, entry.contentType)).data;
      if (asset.size !== entry.data.length || (asset.digest && asset.digest !== `sha256:${entry.sha256}`)) {
        throw new Error(`GitHub 资产校验失败: ${entry.name}`);
      }
    }
    await upload('SHA256SUMS.txt', Buffer.from(sumsText, 'utf8'), ASSET_CONTENT_TYPES['.txt']);
  } catch (error) {
    try {
      await github.rest.repos.deleteRelease({ ...repo, release_id: release.id });
    } catch {
      // Ignore secondary cleanup error.
    }
    throw error;
  }

  await core.summary
    .addHeading(`已创建全平台正式版草稿 CurrentMusic ${tag}`)
    .addRaw([
      `- 草稿地址：${release.html_url}`,
      `- 包含安装包：${binaryEntries.map((e) => `\`${e.name}\``).join('、')} 及 \`SHA256SUMS.txt\``,
    ].join('\n'))
    .write();
  core.info(`Created unified draft ${release.html_url}`);
}

if (require.main === module && process.argv[2] === 'prepare-apk') prepareApkArtifact();

module.exports = { validateRange, validateStableApkMetadata, prepareApkArtifact, prepare, create };
