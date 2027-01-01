---
name: build-and-test
description: Build, test, lint and check the public API of clipper2-kotlin. Use before running Gradle here, when a build or lockfile fails, when the API dump changes, or before a commit.
---

# Build and test

Gradle needs a JDK 17 or newer in `JAVA_HOME`. The build itself uses a JDK 21 toolchain and emits Java 11 bytecode.

| Goal | Command |
|---|---|
| Fast loop | `./gradlew jvmTest --tests '*BoundsTest*'` |
| Before a commit | `./gradlew check` (all targets, ktlint, API) |
| One target | `jvmTest`, `jsNodeTest`, `wasmJsNodeTest`, `nativeTest` |
| Fix formatting | `./gradlew ktlintFormat` |
| Accept an API change | `./gradlew updateKotlinAbi`, then review the diff in `api/` |

`check` takes a few minutes, mostly for linking native. Don't run several Gradle builds at once: the daemons run out of
memory and disappear.

## When something fails

- **"Lock file was changed"**: run `./gradlew kotlinUpgradeYarnLock` and commit `kotlin-js-store/yarn.lock`.
- **`checkKotlinAbi` fails**: the public API changed. Additions are fine. A removal needs a reason in
  `docs/porting-status.md`, and must not break `ApiUsageTest`.
- **Only JS fails**: `Long` is a BigInt there, set by compiler options in `build.gradle.kts`.
- **A test passes alone but not with others**: look for changed global state, as `InvalidRect64` once was.

Results are in `build/test-results/<task>/*.xml`. Test names are quiet on JS and wasm, so count them there.

## Test data

`TestData.kt` holds the upstream test files as strings, because common tests can't read resources on every target.

## Measuring speed

Print the best of several runs plus a checksum of the result, and compare before and after on JVM and JS. Random
triangles in a large square stress the scanlines. Don't commit the benchmark as a test.
