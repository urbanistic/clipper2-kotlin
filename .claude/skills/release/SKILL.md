---
name: release
description: Prepare or publish a release of clipper2-kotlin. Use when the version changes, when the changelog gets a release date, or when the maintainer asks to publish.
---

# Release

**Publish, tag and push only when the maintainer asks for exactly that.** A published version can't be changed.

1. Set `version` in `build.gradle.kts` and in `Readme.md`. It is the version of the C++ that we
   match, as in `clipper.version.h`. A release of our own in between gets a fourth number: 3.0.0.1.
2. In `CHANGELOG.md`, replace "not released yet" with the date.
3. Run `./gradlew check` on Windows, see the skill `build-and-test`.
4. Try the release without publishing: `./gradlew publishToMavenLocal -Dmaven.repo.local=<empty folder>`. Look at the files
   and use them in a small project.
5. Publish with `./gradlew publish`. It needs `repro.url`, `repro.name`, `repro.user` and `repro.pw` in `local.properties`,
   which the maintainer fills in. Without the file there is no repository, and the task does nothing.
6. Tag the commit `v<version>` and push the tag.

The release has the native variant of the computer it was published from, and no other.
