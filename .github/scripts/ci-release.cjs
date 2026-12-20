'use strict';

const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { isLightweightOnly } = require('./android-ci-scope.cjs');
const {
  ASSET_CONTENT_TYPES,
  validateDesktopBundle,
  formatDesktopCommitMarkers,
  formatUnifiedSha256Sums,
  formatAssetTable,
} = require('./desktop-release.cjs');

function validateMetadata(metadata, number) {
  if (!Number.isInteger(number) || number < 1 || number > 99999) throw new Error('Invalid CI build number');
  const items = metadata.elements;
  if (metadata.applicationId !== 'com.bileizhen.currentmusic' || items?.length !== 1) throw new Error('Expected one universal CurrentMusic APK');
  const item = items[0];
  if (item.filters?.length) throw new Error('Expected a universal APK without ABI or density filters');
  if (!/^\d+\.\d+\.\d+-ci\.\d+$/.test(item.versionName) || !item.versionName.endsWith(`-ci.${number}`) ||
      !Number.isInteger(item.versionCode) || item.versionCode < 100000 || item.versionCode % 100000 !== number ||
      path.basename(item.outputFile) !== item.outputFile || !item.outputFile.endsWith('.apk')) throw new Error('CI version or APK path mismatch');
  return { tag: `v${item.versionName}`, file: `CurrentMusic-Android-v${item.versionName}.apk` };
}

function trustedRun(run, repo) {
  return run?.conclusion === 'success' && run.status === 'completed' && run.head_branch === 'main' &&
    ['push', 'workflow_dispatch'].includes(run.event) && run.head_repository?.full_name === repo &&
    /^[a-f0-9]{40}$/.test(run.head_sha) && Number.isSafeInteger(run.id) && Number.isInteger(run.run_number) &&
    run.path === '.github/workflows/android.yml';
}

function hasJobWithSteps(jobs, jobName, requiredSteps) {
  return jobs.some((job) => job.name === jobName && job.conclusion === 'success' &&
    requiredSteps.every((name) =>
      job.steps?.some((step) => step.name === name && step.conclusion === 'success')));
}

function hasSuccessfulAndroidBuild(jobs) {
  return hasJobWithSteps(jobs, 'build', ['Build and verify unsigned CI release', 'Upload unsigned CI APK']);
}

function hasSuccessfulUnifiedBuild(jobs) {
  return hasSuccessfulAndroidBuild(jobs) &&
    hasJobWithSteps(jobs, 'build-macos', ['Build macOS DMG', 'Upload macOS CI bundle']) &&
    hasJobWithSteps(jobs, 'build-windows', [
      'Build Windows portable ZIP and Setup installer',
      'Run WindowsSmoke and installer PE verification',
      'Upload Windows CI bundle',
    ]);
}

function onlyLightweightChangesSince(comparison, builtSha) {
  // GitHub returns at most 300 changed files. A full page could be truncated.
  const files = comparison.files;
  if (comparison.status !== 'ahead' || comparison.base_commit?.sha !== builtSha ||
      comparison.merge_base_commit?.sha !== builtSha || !Array.isArray(files) ||
      files.length === 0 || files.length >= 300) return false;
  const paths = [];
  for (const file of files) {
    if (!file || typeof file.filename !== 'string' ||
        !['added', 'removed', 'modified', 'renamed'].includes(file.status)) return false;
    if (file.status === 'renamed') {
      if (typeof file.previous_filename !== 'string') return false;
      paths.push(file.previous_filename);
    }
    paths.push(file.filename);
  }
  return isLightweightOnly(paths);
}

function prepare() {
  const directory = 'app/build/outputs/apk/release';
  const metadata = JSON.parse(fs.readFileSync(`${directory}/output-metadata.json`, 'utf8'));
  const result = validateMetadata(metadata, Number(process.env.CI_BUILD_NUMBER));
  fs.mkdirSync('ci-dist', { recursive: true });
  fs.copyFileSync(path.join(directory, metadata.elements[0].outputFile), `ci-dist/${result.file}`);
  fs.writeFileSync('ci-dist/output-metadata.json', JSON.stringify(metadata));
  fs.appendFileSync(process.env.GITHUB_OUTPUT, `tag=${result.tag}\n`);
}

async function publish({ github, context, core, releaseDecision, upstreamRun = context.payload.workflow_run }) {
  const repo = context.repo;
  const fullName = `${repo.owner}/${repo.repo}`;
  const eventRun = upstreamRun;
  if (!trustedRun(eventRun, fullName)) throw new Error('Only successful main CI builds may publish');
  const run = (await github.rest.actions.getWorkflowRun({ ...repo, run_id: eventRun.id })).data;
  if (!trustedRun(run, fullName) || run.head_sha !== eventRun.head_sha || run.run_attempt !== eventRun.run_attempt) {
    throw new Error('CI run changed');
  }
  const metadata = JSON.parse(fs.readFileSync('ci-dist/output-metadata.json', 'utf8'));
  const { tag, file } = validateMetadata(metadata, run.run_number);
  if (tag !== process.env.CI_TAG) throw new Error('Unexpected CI tag');
  try {
    await github.rest.repos.getReleaseByTag({ ...repo, tag });
    core.info('This immutable CI release already exists; do not replace its files');
    return;
  } catch (error) {
    if (error.status !== 404) throw error;
  }

  const apk = fs.readFileSync(`ci-dist/${file}`);
  if (apk.length < 4 || apk.length > 128 * 1024 * 1024 || apk.readUInt32LE(0) !== 0x04034b50) {
    throw new Error('Invalid APK');
  }
  const apkSha256 = crypto.createHash('sha256').update(apk).digest('hex');

  const macBundle = validateDesktopBundle('ci-macos', 'macos');
  const winBundle = validateDesktopBundle('ci-windows', 'windows');

  const binaryEntries = [
    {
      platformLabel: 'Android',
      name: file,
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

  const previous = (await github.rest.repos.getLatestRelease(repo)).data;
  const notes = (await github.rest.repos.generateReleaseNotes({
    ...repo,
    tag_name: tag,
    target_commitish: run.head_sha,
    previous_tag_name: previous.tag_name,
    configuration_file_path: '.github/release.yml',
  })).data.body;

  const body = [
    desktopMarker,
    '## 更新说明',
    '',
    `全平台 CI 构建 #${run.run_number}，包含自上次正式版 ${previous.tag_name} 以来的 Android 改动及最新桌面端构建（macOS v${macBundle.version}、Windows v${winBundle.version}）。`,
    '',
    notes,
    '',
    '## 安装包与校验',
    '',
    assetTable,
    '',
    '## Installation & Verification',
    '',
    `- Android（\`main\`）：提交 \`${run.head_sha}\`，使用与正式版相同的签名，可保留数据覆盖安装；切回正式版需等待更高版本，不支持降级覆盖。`,
    `- macOS Apple Silicon（\`desktop/macos\`）：提交 \`${macBundle.sha}\`（v${macBundle.version}），已通过 \`macos-15\` 原生构建、\`codesign --verify\` 与 \`hdiutil verify\`（临时签名，未公证）。`,
    `- Windows x64（\`desktop/windows\`）：提交 \`${winBundle.sha}\`（v${winBundle.version}），已通过 \`windows-2022\` 便携版与安装器构建、\`verify_pe.py\` 及 \`WindowsSmoke\` 冒烟校验（未代码签名）。`,
    `- 构建流水线：[CI Run #${run.run_number}](https://github.com/${fullName}/actions/runs/${run.id}) 已通过；未进行全平台真机验收，不代表正式版稳定性。`,
    '',
    `Android APK SHA-256: \`${apkSha256}\``,
    '',
  ].join('\n');

  const eligible = async () => {
    const decision = await releaseDecision({ github, context, sha: run.head_sha });
    core.info(decision.reason);
    return decision.required;
  };
  if (!(await eligible())) return;

  // Publish only after all assets are present and verified.
  const release = (await github.rest.repos.createRelease({
    ...repo,
    tag_name: tag,
    target_commitish: run.head_sha,
    name: `CurrentMusic CI #${run.run_number}`,
    body,
    draft: true,
    prerelease: true,
    make_latest: 'false',
  })).data;

  const upload = async (name, data, type) => github.rest.repos.uploadReleaseAsset({
    url: release.upload_url,
    name,
    data,
    headers: { 'content-type': type, 'content-length': data.length },
  });

  let expose = false;
  try {
    for (const entry of binaryEntries) {
      const asset = (await upload(entry.name, entry.data, entry.contentType)).data;
      if (asset.size !== entry.data.length || (asset.digest && asset.digest !== `sha256:${entry.sha256}`)) {
        throw new Error(`GitHub asset verification failed for ${entry.name}; discarding draft`);
      }
    }
    await upload('SHA256SUMS.txt', Buffer.from(sumsText, 'utf8'), ASSET_CONTENT_TYPES['.txt']);
    expose = await eligible();
  } finally {
    if (!expose) {
      try {
        const { data: draft } = await github.rest.repos.getRelease({ ...repo, release_id: release.id });
        if (draft.draft && draft.tag_name === tag && draft.target_commitish === run.head_sha) {
          await github.rest.repos.deleteRelease({ ...repo, release_id: release.id });
        }
      } catch {
        // Ignore cleanup failure and let original error or return proceed.
      }
    }
  }
  if (!expose) return;

  await github.rest.repos.updateRelease({
    ...repo,
    release_id: release.id,
    draft: false,
    prerelease: true,
    make_latest: 'false',
  });
  core.info(`Published unified CI release ${release.html_url}`);
}

if (require.main === module && process.argv[2] === 'prepare') prepare();

module.exports = {
  validateMetadata,
  trustedRun,
  hasSuccessfulAndroidBuild,
  hasSuccessfulUnifiedBuild,
  onlyLightweightChangesSince,
  publish,
};
