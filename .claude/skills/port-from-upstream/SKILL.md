---
name: port-from-upstream
description: Port a feature, module or bug fix from upstream Clipper2 (C++) or Clipper2-java to clipper2-kotlin. Use when porting code, catching up with upstream commits, or explaining a result that differs from C++.
---

# Port from upstream

## Sources

1. C++, which decides: https://github.com/PolyClipping/Clipper2, `CPP/Clipper2Lib`. The target commit is in
   `docs/porting-status.md`.
2. Java, the template: https://github.com/micycle1/Clipper2-java. Same structure as ours, but incomplete.
3. TypeScript, for number problems in JS: https://github.com/countertype/clipper2-ts

In the maintainer's workspace, clones of the first two are in `../reference`.

## Steps

1. Read the C++ commit and its test: `git show <commit> -- CPP`.
2. Keep the C++ name, the input and every check: `TestOffsets13` becomes `offsets13`. Port the test to `src/commonTest/kotlin/clipper2/upstream`, or unwrap it there if it is in `failsUntilStep`. Run it
   and check that it fails for the reason the commit describes. If it already passes, keep it and note that.
3. Port the code. Compare the Java version with C++ line by line before you follow it.
4. Run the tests on JVM and JS, then `./gradlew check`.
5. Update `docs/porting-status.md`, name the upstream commit in the commit message, and correct this skill or
   `CLAUDE.md` if they turned out to be wrong.

## From C++ or Java to Kotlin

| Upstream | Here |
|---|---|
| `AddPaths`, `Execute` | `addPaths`, `execute`; our existing names win, such as `executeRectClip` |
| `std::nearbyint`, `Math.rint` | `InternalClipper.roundHalfEven`. `roundToLong()` rounds ties up |
| `std::round`, `std::llround` | `InternalClipper.roundHalfAway` |
| `static_cast<int64_t>(d)` | `d.toLong()` (truncates; saturates instead of being undefined) |
| `TreeSet`, `priority_queue` of y | `ScanlineQueue` |
| `Math.multiplyHigh`, `__int128` | own exact code in `InternalClipper`; Kotlin common has none |
| pointer comparison `==` | `===` |
| `std::swap` of parameters, `RefObject` | return a value or restructure |
| sort with a comparator | `sortWith` is stable, as `std::stable_sort` is |
| `DoError`, error codes | look at what the public function did before; don't swallow errors silently |

Use `Double` only where C++ does, and in the same order of operations. Otherwise results differ by a unit.

The code follows the C++ files function by function, so find the function of the same name first. To run single C++
cases, build the `build` stage of `tools/cpp-reference/Dockerfile` and link a small program against its `libClipper2.a`.
