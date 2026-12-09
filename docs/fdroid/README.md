# F-Droid

SPAZ Radio is published on F-Droid as a **reproducible build**: F-Droid builds each tagged release from source and
compares it with our signed `app-release.apk` on the GitHub release. If they are identical apart from the signature,
F-Droid ships **our** signed APK, so F-Droid, GitHub and Play installs update each other without a key mismatch.

- `llm.slop.spazradio.yml` is the metadata file that lives in fdroiddata as `metadata/llm.slop.spazradio.yml`. This
  copy is the source for the merge request; after the merge, the fdroiddata copy is the live one (the checkupdates bot
  edits it there).
- `scripts/fdroid_check.sh [versionCode]` runs F-Droid's own build in its buildserver container (podman) and checks the
  result against the GitHub APK. It builds from GitHub, so push the tag and upload the APK first. About 12 minutes.
- Store text, icon, screenshots and changelogs come from `fastlane/metadata/android/` in this repo.

## Releasing (each version)

1. Bump `versionCode`/`versionName`, add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`, commit, tag
   `vX.Y.Z` (no suffix: `-beta` tags are ignored by F-Droid), push the tag.
2. Build the release APK from that exact commit with a clean tree (`git status` empty), with the master key:
   `./gradlew assembleRelease -PuseMasterKey`. The commit hash is baked into the APK, so a build from another commit,
   or with uncommitted changes, will not match.
3. `gh release create vX.Y.Z app/build/outputs/apk/release/app-release.apk ...` (the asset name must stay
   `app-release.apk`).
4. Optional but cheap insurance: `scripts/fdroid_check.sh <versionCode>`.
5. Nothing to do on F-Droid: the checkupdates bot sees the tag, adds the build, and F-Droid publishes within a few days.

Never replace an asset on an existing release: if a release is wrong, ship a new version.

## If F-Droid reports a mismatch

The bot disables a build that does not match. Run `scripts/fdroid_check.sh <versionCode>`, then compare
`build/fdroid-check/tmp/llm.slop.spazradio_<versionCode>.apk` (F-Droid's unsigned build) with the GitHub APK, e.g.
with `diffoscope`. Fix the cause and release a new version.

## First submission (once)

The app was in F-Droid from January 2026 (MR !30633), then disabled and removed in June 2026, so this is a new-app
merge request:

1. Sign in to GitLab as greenjon23 and fork https://gitlab.com/fdroid/fdroiddata.
2. In the fork: `git checkout -b llm.slop.spazradio`, copy `llm.slop.spazradio.yml` to `metadata/`, commit as
   `New app: llm.slop.spazradio`, push.
3. Open a merge request against `fdroid/fdroiddata` `master` with the "App inclusion" template and this note:

   > Re-adding SPAZ Radio (previously included via !30633, disabled after !31567 and removed in the June 2026 cleanup).
   > I'm the author. Reproducible build: F-Droid's build of v2.0.4 matches the signed APK on the GitHub release
   > (checked locally with `fdroid build` in `fdroidserver:buildserver-trixie`), so `Binaries` and
   > `AllowedAPKSigningKeys` are set. Store metadata is in fastlane in the repo.

4. The MR pipeline's "fdroid build" job repeats the check. Answer reviewer comments on the MR.
