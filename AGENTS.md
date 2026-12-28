# BroTalk development rules

- This laptop has limited resources. Never build, compile, package, run emulators, or run automated tests locally. Use GitHub Actions for all builds and tests. Source editing, reading diffs, Git operations, and inspecting hosted workflow results are fine locally.
- Work on a branch under `codex/` or `fix/`. Push the fixes to GitHub off `main` and open a pull request. Never push changes directly to `main`.
- Monitor **Verify and build** for the latest branch commit. If it fails, inspect the failed job, fix the problem on the branch, and wait for the new run to pass. Merge only after all required jobs are green for the exact commit.
- For releases, wait for **Verify and build** and **Deploy backend** to succeed for the merged `main` commit. Run **Publish release** with that build's run ID and the matching stable tag. Monitor it and verify the Windows installer, signed Android APK and checksums on GitHub.
