'use strict';

const { planCiPrune } = require('./ci-prune.cjs');
const { onlyLightweightChangesSince } = require('./ci-release.cjs');
const { findBlockingOpenPr } = require('./ci-open-pr-policy.cjs');
const { hasCompleteDesktopAssets, parseDesktopCommitMarkers } = require('./desktop-release.cjs');

async function hasDesktopChanges({ github, repo, recordedSha, liveSha }) {
  if (!recordedSha || recordedSha !== liveSha) {
    if (!recordedSha) return true;
    try {
      const { data: comparison } = await github.rest.repos.compareCommitsWithBasehead({
        ...repo,
        basehead: `${recordedSha}...${liveSha}`,
        per_page: 1,
      });
      return !onlyLightweightChangesSince(comparison, recordedSha);
    } catch (error) {
      if (error && error.status === 404) return true;
      throw error;
    }
  }
  return false;
}

async function releaseDecision({ github, context, sha, verifyOnly = false }) {
  const repo = context.repo;
  const blocking = await findBlockingOpenPr({ github, repo });
  if (blocking) return { required: false, reason: `PR #${blocking.number} is still open against main` };

  const { data: main } = await github.rest.repos.getBranch({ ...repo, branch: 'main' });
  if (main.commit.sha !== sha) return { required: false, reason: 'A newer main commit supersedes this run' };

  // Maintainers can explicitly verify the toolchain after the queue has drained.
  // The publisher always checks the actual diff before exposing a new CI version.
  if (verifyOnly) return { required: true, reason: 'Manual toolchain verification on current main' };

  const releases = await github.paginate(github.rest.repos.listReleases, { ...repo, per_page: 100 });
  const { keep } = planCiPrune(releases);
  if (!keep) return { required: true, reason: 'No complete CI release exists yet' };

  // Compare the entire main batch since the last CI tag.
  // Resolve the tag itself: target_commitish on a release can be a moving branch.
  const { data: released } = await github.rest.repos.getCommit({ ...repo, ref: `tags/${keep.tag}` });
  if (released.sha !== sha) {
    const { data: comparison } = await github.rest.repos.compareCommitsWithBasehead({
      ...repo,
      basehead: `${released.sha}...${sha}`,
      per_page: 1,
    });
    if (!onlyLightweightChangesSince(comparison, released.sha)) {
      return { required: true, reason: `main needs a unified CI build after ${keep.tag}` };
    }
  }

  // Also ensure the latest CI release contains up-to-date macOS and Windows desktop installers.
  const keepRelease = releases.find((r) => r.id === keep.id);
  if (!hasCompleteDesktopAssets(keepRelease?.assets)) {
    return { required: true, reason: `${keep.tag} is missing desktop installers; rebuilding unified CI release` };
  }
  const recordedDesktop = parseDesktopCommitMarkers(keepRelease?.body);
  if (!recordedDesktop) {
    return { required: true, reason: `${keep.tag} has no desktop commit record; rebuilding unified CI release` };
  }

  const [{ data: macBranch }, { data: winBranch }] = await Promise.all([
    github.rest.repos.getBranch({ ...repo, branch: 'desktop/macos' }),
    github.rest.repos.getBranch({ ...repo, branch: 'desktop/windows' }),
  ]);
  if (await hasDesktopChanges({ github, repo, platform: 'macos', recordedSha: recordedDesktop.macos, liveSha: macBranch.commit.sha })) {
    return { required: true, reason: `desktop/macos has new changes since ${keep.tag}` };
  }
  if (await hasDesktopChanges({ github, repo, platform: 'windows', recordedSha: recordedDesktop.windows, liveSha: winBranch.commit.sha })) {
    return { required: true, reason: `desktop/windows has new changes since ${keep.tag}` };
  }

  return { required: false, reason: `No Android or desktop code changes since ${keep.tag}` };
}

module.exports = { releaseDecision };
