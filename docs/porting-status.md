# Porting status

From Clipper2 1.2.29 (C#, 2023) to 3.0. Target: PolyClipping/Clipper2 `f7b9c8b`, which is 3.0.0 plus 15 commits.

## Steps

1. [x] Modern build, API recorded and tested, wasmJs added
2. [x] `Clipper32` removed, with all `*32` types and functions
3. [x] Reference results from C++, upstream and Java tests in `commonTest`
4. [ ] Core and engine
5. [ ] Offset, RectClip, Minkowski and helper functions
6. [ ] Upstream fixes that the Java port lacks
7. [ ] Speed, documentation, CI, release

## What the tests still show

Step 3 recorded what differs from C++ today. Each step has to shrink these lists, and they fail when something on them
works. How that works is in the skill `build-and-test`.

- `known-differences.txt`: the cases of the C++ reference data whose results differ.
- `failsUntilStep(n)` in `src/commonTest/kotlin/clipper2/upstream`: upstream tests that step `n` makes pass. The step is
  an estimate. If a test needs a later step, change the number and say why.
- `@Ignore` in `CppTest`: deep recursion, which overflows the stack. Steps 4 and 5.
- `rectclip.endless` in `known-differences.txt`: coordinates near the limit on which the old rect clip never ends.
  Step 5.

Upstream tests that need an API we don't have yet:

- Step 4: `StripeIndex` (with `clipper_inflate.txt` and `clipper_subtract.txt`), `multiplyHigh`, `compareProducts`,
  `isCollinear`, `CollinearTest.hiCalculation`, and the intersection point: `intersectPointRoundsHalfToEven`,
  `TestIntersectPointIsNotFused`, `TestIntersectSnapsToNearbyEnd`, `TestRoundToInt64`.
- Step 5: in `OffsetTest` the delta callback, bevel joins, non-negative input and out-of-range tests
  (`offsetsDeltaCallback*`, `offsetsSinglePointDeltaCallbackNormals`, `offsetsDegeneratePathCallbackKeepsGrowth`,
  `offsetsNonNegativeInputKeepsRegion`, `offsetsNearReversedConcaveJoins`, `offsetsArcStepsOutOfRange`,
  `offsetsDeltaOutOfRange`, `offsetsClampToRange`, `offsetsInputOutOfRange`, `offsetsEllipseStepsOutOfRange`),
  `RegressionTest.pointDEqualityIsExact`, and `TestRectOpPlus`.
- Never: the C export, Z callback, high precision and 32-bit tests (`TestIntersectInt32SpanBeyondIntMax`).

`TestPolygons`, `TestLines`, `TestPolytrees` and `TestOffset` are the tests of 1.2.29. Delete them once the tests in
`upstream` that cover the same pass.

## Upstream fixes missing in Clipper2-java `1d92e84`

Found by comparing function names, so check the other commits after 3.0.0 as well.

- [ ] `cf4a160` Skip false crossings at rounded minimum ties (`StaysApart`)
- [ ] `b039890` Keep sweep x values within their edges (`TopXWithinEdge`, `ExtrapolateX`)
- [ ] `b2bb186` Order equal-dx minimum bounds exactly (`BoundsSwapped`)
- [ ] `57d8bec` Link joined ring ends through the join point (`RingEndsMeet`)

## Changed behaviour for users

Already done:

- `getBounds` no longer changes the global `Clipper.InvalidRect*`. Earlier calls used to falsify later results.
- `PolyTreeD` has the scale of the input. It was too large by 10^(2 * precision) in each coordinate.
- `PolyPathD[index]` throws `IllegalStateException` for a bad index, as `PolyPath64` does.
- `Clipper.ellipse` with a `Point64` starts at the height of the centre. It used the x of the centre as y.
- The `MutableList` extensions `addIfMissingAndSort`, `pollLast` and `swap` in `clipper2.engine` are no longer public.

To come with 3.0:

- Offsetting an **open path** moves it by delta to each side. 1.2.29 used half of delta (upstream `c3839ac`, #707).
- Offset results always have positive outer and negative hole paths, unless `reverseSolution` is set.
- A delta of 0 no longer returns the input unchanged.
- Crossings are computed and rounded differently (ties to even), so points can move by one unit.
- `Clipper.ellipse` uses more steps.
- To decide in step 4: C++ scales doubles by the next power of two above 10^precision, so that scaling is exact. Results
  then lie on a binary grid, such as 0.2890625 instead of 0.29 for precision 2.

## Known problems in the current code

- `simplifyPath` can drop the end of an open path. Upstream's `TestSimplifyPath` (`0,0, 1,1, 0,20, 0,21, 1,40, 0,41,
  0,60, 0,61, 0,80, 1,81, 0,100` with epsilon 2) has to give `0,0, 0,100` but ends at `0,60`. Step 5.
- `simplifyPath` is inconsistent: the last parameter is `isClosedPath = false` for `Path64`, but `isOpenPath = false`
  for `PathD`. Upstream has `isClosedPath = true` for both. Step 5 has to decide without silently changing callers.
- `pointInPolygon` is wrong for huge coordinates. Step 4.
- `InternalClipper.crossProduct` and `dotProduct` multiply as `Long` and overflow above about 3e9. Step 4.
- `ClipperOffset.execute` throws if no path was added. Step 5.
- A `Clipper64` or `ClipperD` keeps `usingPolytree` set after its first `PolyTree` result. Step 4.
- The dump in `api/` names the native target of the build host (Windows), so a check on Linux needs a decision. Step 7.

## Migrating from Clipper32

`Clipper32` existed because `Long` was slow in Kotlin/JS. `Clipper64` is now far faster than `Clipper32` ever was: in a JS
test, uniting 5000 triangles took 148 ms instead of 2556 ms. Most of that is the scanline heap, which `Clipper32` never
got. With equal data structures, `Int` was still about 1.5 times as fast in JS, which did not justify a second engine.
`Clipper32` also overflowed for coordinate differences above about 46,000, with wrong results or an endless loop.

| Before | Now |
|---|---|
| package `clipper2.clipper32.*` | package `clipper2.*` |
| `Point32`, `Path32`, `Paths32`, `Rect32` | `Point64`, `Path64`, `Paths64`, `Rect64` |
| `Clipper32`, `PolyTree32`, `PolyPath32` | `Clipper64`, `PolyTree64`, `PolyPath64` |
| `ClipperOffset32`, `RectClip32`, `RectClipLines32` | `ClipperOffset`, `RectClip`, `RectClipLines` |
| `ReuseableDataContainer32` | `ReuseableDataContainer64` |
| `Clipper.polyTreeToPaths32`, `Clipper.InvalidRect32` | `Clipper.polyTreeToPaths64`, `Clipper.InvalidRect64` |

- Coordinates are `Long`. Convert `Int` variables with `toLong()`; literals work as they are.
- **`simplifyPath` and `simplifyPaths` swap the meaning of their last parameter.** It was `isOpenPath` and is
  `isClosedPath`. A call without it treated the path as closed and now treats it as open, so pass
  `isClosedPath = true`. This compiles without a warning.
- `Clipper.distanceSqr` returns a `Long`.
