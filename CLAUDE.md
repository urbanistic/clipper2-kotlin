# clipper2-kotlin

Pure Kotlin Multiplatform port of the polygon clipping library Clipper2, for JVM, JS, wasmJs and the native target of
the build host. It is being moved from Clipper2 1.2.29 to 3.0. Read `docs/porting-status.md` before you start: it says
which step is next and lists the known differences.

## Rules

- **C++ decides.** Upstream (https://github.com/PolyClipping/Clipper2) is C++ only. The Java port is a convenient
  template, but lacks some late fixes. Where the two differ, follow C++.
- **Tests first.** Port or write the test, see it fail for the expected reason, then change the code.
- **The API stays source compatible.** `ApiUsageTest` must keep compiling unchanged, and `api/` records the public API.
  Engine internals (`Active`, `OutPt`, `OutRec`, `Vertex`, ...) may become `internal`.
- **One engine.** There is only the 64-bit engine. `Clipper32` was removed on purpose, don't bring it back.
- Publish only when the maintainer asks for it.

## Layout (`src/commonMain/kotlin`)

- `clipper2/Clipper.kt`: `object Clipper`, the simple functions. It is in the **root package**: `import Clipper`.
- `clipper2/core`: points, paths, rectangles, enums and `InternalClipper` (the exact math, internal).
- `clipper2/engine`: the sweep line. `Clipper64` and `ClipperD` are the entry points, `PolyTree*` the nested results.
  - `ClipperBase`: the algorithm, in the order of `clipper.engine.cpp`. `SweepTypes`: its data classes.
  - `VertexLists`: input paths to local minima. `OutPtRings`: output rings. `TwistLoop`: tiny loops left by rounding.
  - `TreeNesting`: which ring is inside which. `StripeIndex`: fast point in polygon for big rings.
- `clipper2/offset`: `ClipperOffset` builds the offset paths and unites them. `GroupOrienter`: which groups are wound
  negatively and which holes are stray, with `BoundsTree` (R-tree) and `ExactArea` (128 bit).
- `clipper2/rectClip`, `clipper2/Minkowski.kt`: the other operations.
- `src/commonTest/kotlin/clipper2/upstream`: the tests of upstream. `ReferenceTest` compares with results from C++.
- `tangible`: by-reference helpers left over from the Java conversion. Nothing in the library uses them any more.

`ClipperD` scales doubles by the next power of two above 10^precision (exact, as in C++), runs the 64-bit engine and
scales back. The double versions of offset, rect clip, Minkowski and `trimCollinear` scale by 10^precision, also as in C++.

## Pitfalls

- The engine shares `Point64` objects between its structures and copies them on input and output. Never change one inside.
- Trees and rings can be thousands of levels deep. Use loops, not recursion, or JS and native overflow the stack.
- Paths and points are **mutable and shared**. Copy a constant such as `Clipper.InvalidRect64` before changing it.
- Overloads in an exported class or its companion clash in JS. Use different names or `@JsName`.
- Use `JsClassExport`, not `@JsExport`, on classes: Kotlin/Wasm rejects the latter.
- `Long` products overflow for coordinate differences above about 3e9. Use `crossProductSign`,
  `isCollinear` or `compareProducts` for decisions, and the `Double` `crossProduct` only where C++ does.
- Kotlin common has no `TreeSet` or `PriorityQueue`. `ScanlineQueue` is the heap for scanlines.

Use the skills `build-and-test` and `port-from-upstream` for the details.
