# F-Droid submission notes

Draft metadata: `app.mocklocation.yml` in this folder (for a merge request to
fdroiddata, path `metadata/app.mocklocation.yml`).

Before submitting:
1. Push the F-Droid fixes (bundled MapLibre, original icons, Gradle build,
   fastlane metadata) and tag a NEW release (e.g. v3.1.1, versionCode 24) —
   v3.1.0 tag still contains CDN MapLibre + Untitled UI icons, so F-Droid
   must build the new tag. Update the yml version/commit to match.
2. Add real phone screenshots to
   `fastlane/metadata/android/en-US/images/phoneScreenshots/` (2-3 PNGs).
3. Decide on Esri satellite tiles: keep with NonFreeNet anti-feature
   (current draft), or remove satellite for a cleaner inclusion.
4. appId `app.mocklocation` is generic; F-Droid may ask for a domain-based
   id. Renaming breaks update installs for existing users (new app), so
   only rename before F-Droid listing if reviewers insist.
5. Open RFP issue or fdroiddata MR; builds use Gradle in `android/`
   (AGP 8.5.2, compileSdk 34, no dependencies to fetch beyond AGP).
   `android/build-apk.sh` remains the no-Gradle local build.
