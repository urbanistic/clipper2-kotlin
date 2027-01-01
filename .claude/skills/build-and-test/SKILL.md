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

Common tests can't read resources on every target, so the build turns every file in `src/commonTest/resources` into a
string: `testText("Lines.txt")`. The `*.txt` files there are upstream's own.

`resources/reference` holds results computed by C++. `ReferenceTest` compares all cases with them. To regenerate the
data, for example for a newer upstream commit, with Docker running:

```
docker build -o src/commonTest/resources/reference tools/cpp-reference
```

This also runs the tests of upstream. `tools/cpp-reference/generate.cpp` defines the cases. New cases go at the end of
a file, because `known-differences.txt` counts them.

For a one-off comparison with far more random cases, copy `tools/cpp-reference` elsewhere, raise the loop counts and change
the seeds. Put the output in `resources/reference`, run `jvmTest --tests '*ReferenceTest*'`, and restore the files.

## Known differences

Nothing is listed at the moment. During an upstream update, tests record what is still wrong. They fail for a new
difference and also when an old one is gone, so that the records never become stale.

- **`ReferenceTest` fails**: first check that the new differences are intended. Then run
  `python tools/update-known-differences.py` after a `jvmTest`, and review the diff. Cases should only disappear.
- **"This passes now, so remove failsUntilStep(n)"**: do that. For a test that is still wrapped, the reason for the
  failure is printed in the test report. Read it: an exception can hide a mistake in the test.

## Measuring speed

Print the best of several runs plus a checksum of the result, and compare before and after on JVM and JS. Random
triangles in a large square stress the scanlines. Don't commit the benchmark as a test. Native tests are debug builds, so
measure native with a release executable. In JS, avoid `Long` in hot loops: every operation allocates a BigInt.

## CI

`.github/workflows/check.yml` runs `check` on Windows and Linux for every push and pull request. Linux skips
`checkKotlinAbi`, because the dump in `api/` names the native target of Windows.
