# Checklist and known-issues rows waiting for one docs PR

On 20 Dec 2026 (20:40 UK) every open PR was conflicting with main only in `docs/ANDROID_PARITY_CHECKLIST.md`, `docs/ANDROID_KNOWN_ISSUES.md` and `docs/HANDOVER.md`: each merge re-conflicted all the others, so PRs could only land one per ~50-minute CI run. Each open PR's own changes to those three files were taken out (main's copy put back) and kept here word for word, as `git diff <merge-base> <PR head>` of those files.

**Apply them in one docs-only PR once the PRs have merged:** for each `PR-N.diff` whose PR merged, `git apply --3way docs/coordinator/pending-doc-rows/PR-N.diff` on a branch from main, fix any row two diffs both changed (keep the later PR's wording, check it against the merged code), then delete the applied files. A diff whose PR did not merge stays here.

That freeze was for 20 Dec only. New PRs update their own checklist and known-issues rows (`docs/MASTER_PROMPT.md` step 6); only the coordinator edits `docs/HANDOVER.md`.
