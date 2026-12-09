# F-Droid: publish SPAZ Radio again, signed with our key

Started 2026-12-09.

## History (from fdroiddata on GitLab)

- 2026-01-04: MR !30633 "Newapp: llm.slop.spazradio" merged. Reproducible-build setup: `Binaries:` pointed at the
  GitHub APK, `AllowedAPKSigningKeys: 38b4f1fb…` (our master key). Built 1.4.1 (141).
- 2026-01-05, 01-07: the checkupdates bot added 151 and 160. MR !31567 (by greenjon23) was closed unmerged; the bot
  then disabled the app (`AutoUpdateMode: None`, build 141 disabled with a link to !31567).
- 2026-06-03: "clean disabled apps" deleted `metadata/llm.slop.spazradio.yml`. The app is not in F-Droid now, so this
  is a new submission ("New App" MR), not an update.

## How it works (reproducible builds)

F-Droid builds the tagged commit from source on its own server, downloads our signed `app-release.apk` from the
GitHub release (`Binaries:`), and checks that the two are identical apart from the signature. If they match, F-Droid
publishes **our** signed APK, so Play (if it uses the same key), GitHub and F-Droid installs update each other. If they
differ, nothing is published for that version.

After the first merge, every release is automatic: the checkupdates bot sees a new `vX.Y.Z` tag, reads versionCode
and versionName from `app/build.gradle.kts`, adds a build entry and builds it. No MR per release.

## What breaks reproducibility, and our guards

- Building the GitHub APK from anything other than the exact tagged commit, clean tree. AGP embeds the commit hash
  (`META-INF/version-control-info.textproto`). → build the release from a clean checkout of the tag.
- Replacing a GitHub release asset after the fact. → never re-upload; bump the version instead.
- JDK, baseline profiles, dependency metadata, timestamps: profiles are stripped, `dependenciesInfo` is off, AGP zips
  with fixed timestamps. JDK: we build with Temurin 17; F-Droid's CI uses OpenJDK 21. Verified below.
- Signing config: fdroidserver deletes the `signingConfigs { … }` block and the `signingConfig = …` line before
  building, so its build is unsigned. Our "no key → fail" guard lives inside that block and goes with it.

## Steps

1. [x] Confirm the v2.0.4 GitHub APK is signed with the allowlisted key (38b4f1fb…). Yes.
2. [x] Clean local rebuild of v2.0.4 matches the GitHub APK (1899 entries, all equal).
3. [x] Run F-Droid's own build (`fdroidserver:buildserver-trixie` container) on v2.0.4 against the GitHub APK:
       `scripts/fdroid_check.sh`. 2026-12-09: v2.0.4 (210) MATCHES as-is (fdroidserver: "compared built binary to supplied
       reference binary successfully", allowed signer 38b4f1fb), with F-Droid's JDK 21. No code change needed.
       `fdroid lint`, `rewritemeta`, `checkupdates` (tags ^v[0-9.]+$) and `scanner` are clean.
4. [x] Metadata file `docs/fdroid/llm.slop.spazradio.yml`.
5. [x] 2026-12-09: MR https://gitlab.com/fdroid/fdroiddata/-/merge_requests/61456 opened (fork greenjon23/fdroiddata,
       branch llm.slop.spazradio). CI "fdroid build" matched the GitHub APK (allowed signer 38b4f1fb). Awaiting review.
       Original step: fork https://gitlab.com/fdroid/fdroiddata as greenjon23, add the file on a branch, open the MR with the
       "App inclusion" template. Mention the earlier inclusion (!30633) and that the app was removed while disabled.
       No GitLab credentials on the dev machine, so this step is the owner's. MR text: `docs/fdroid/README.md`.
       Watch the MR pipeline: its "fdroid build" job does the reproducibility check for real.
6. [x] Release process in `docs/fdroid/README.md`; audit A9 item: build from a clean tag checkout; never replace a release asset;
       run `scripts/fdroid_check.sh <versionCode>` after uploading.
