# Porting status

From Clipper2 1.2.29 (C#, 2023) to 3.0. Target: PolyClipping/Clipper2 `f7b9c8b`, which is 3.0.0 plus 15 commits.

## Steps

1. [x] Modern build, API recorded and tested, wasmJs added
2. [x] `Clipper32` removed, with all `*32` types and functions
3. [x] Reference results from C++, upstream and Java tests in `commonTest`
4. [x] Core and engine, ported from C++ `f7b9c8b`, with the engine fixes that the Java port lacks
5. [x] Offset, RectClip, Minkowski and helper functions, ported from C++ `f7b9c8b`
6. [x] Upstream fixes that the Java port lacks: gone through once more, nothing was missing. C++ tests compared one by one
7. [ ] Speed, documentation, CI, release

## What the tests show

Every case of the C++ reference data gives the same points as C++: `known-differences.txt` is empty. No upstream test is
wrapped in `failsUntilStep` or ignored. Both mechanisms stay for the next upstream update, see the skill `build-and-test`.

Checked once, but too big for the repository:

- Step 4: `clipper_subtract.txt` and `clipper_inflate.txt` (286,000 and 195,000 points, as trees) equal C++.
  `StripeIndexTest` has a generated case instead.
- Step 5: 5000 random offsets (mixed groups, callbacks, options, coordinates at the limit), 2400 rect clips and 420
  Minkowski sums and differences equal C++. Of 2400 ellipses, 3 had a point one unit off on the JVM. Its `sin` rounds the
  last digit differently from glibc, and the point lay exactly between two integers. We can't avoid that.
  For the same reason, round joins with a radius near 2^60 differ between platforms by a few thousand units, which is
  5e-15 of the coordinates.
- Step 6: 10,560 boolean operations as paths and as trees (with open paths, all options, up to 50 points per path, nearly
  flat polygons, coordinates at the limit), 2400 `ClipperD` cases and 3300 cases of the helper functions equal C++, apart
  from one point in each of 2 ellipses. That fits the `sin` above, but was not traced again.

## The tests of C++

All 137 tests in `CPP/Tests` were compared with ours, one by one. 124 are in `upstream`, with the same name in camel case and
without "Test", the same input and checks at least as strict. The other 13:

| C++ | Here |
|---|---|
| `TestExportHeaders.cpp` (6 tests) | none, there is no C interface |
| `TestOffsetsSquareJoinKeepsZ`, `TestZCallbackAtCrossingJoin` | none, points have no z |
| `TestExecuteAfterZCallbackThrows` | `executeAfterDeltaCallbackThrows`, for the callback that we do have |
| `TestHiPrecisionIntersectNearSegmentEnd` | none, `CLIPPER2_HI_PRECISION` is a build option of C++ |
| `TestIntersectInt32SpanBeyondIntMax` | none, there is no 32-bit engine |
| `SubtractTreeIdenticalWithAndWithoutIndex`, `InflateUnionTreeIdenticalWithAndWithoutIndex` | `treeWithManyHolesIdenticalWithAndWithoutIndex`, with generated input. The C++ tests read files of 10 MB, and are skipped without them |

Of the 124, these differ on purpose:

- `randomPaths` has other random numbers, as those of C++ depend on its compiler.
- `offsetsEllipseStepsOutOfRange` leaves out the 32-bit points and the floating-point flags, `roundToInt64` the rounding
  modes, and `compareProducts` the low word of the product. None of them exists here.

Tests in `upstream` that C++ doesn't have come from the Java port or are our own, such as `perpendicDistKeepsPrecision`.

## Upstream fixes missing in Clipper2-java `1d92e84`

Found by comparing function names. Our code comes from C++ directly, so it has the other commits after 3.0.0 as well. Of
`f1a1070`, only the scaling applies here.

- [x] `cf4a160` Skip false crossings at rounded minimum ties (`StaysApart`)
- [x] `b039890` Keep sweep x values within their edges (`TopXWithinEdge`, `ExtrapolateX`)
- [x] `b2bb186` Order equal-dx minimum bounds exactly (`BoundsSwapped`)
- [x] `57d8bec` Link joined ring ends through the join point (`RingEndsMeet`)

## Changed behaviour for users

Already done:

- `getBounds` no longer changes the global `Clipper.InvalidRect*`. Earlier calls used to falsify later results.
- `PolyTreeD` has the scale of the input. It was too large by 10^(2 * precision) in each coordinate.
- `PolyPathD[index]` throws `IllegalStateException` for a bad index, as `PolyPath64` does.
- `Clipper.ellipse` with a `Point64` starts at the height of the centre. It used the x of the centre as y.
- The package `tangible` (`RefObject`, `OutObject`) is gone. It was left over from the Java conversion.
- The `MutableList` extensions `addIfMissingAndSort`, `pollLast` and `swap` in `clipper2.engine` are no longer public.

With the engine of 3.0 (step 4):

- **`ClipperD` scales by the next power of two above 10^precision**, as C++ does, so that scaling is exact. Results lie on
  a binary grid: 0.2890625 instead of 0.29 for precision 2. The grid is at least as fine as before. The Java port keeps
  10^precision.
- `ClipperD` throws `IllegalArgumentException` for coordinates that are NaN or too large for the chosen precision. They
  used to give wrong results. The limit after scaling is 2^61.
- Crossings are computed and rounded differently (ties to even, snapped to a nearby end), so points can move by one unit.
- `Point64` made from doubles rounds ties away from zero, also for negative numbers: -0.5 becomes -1. It was 0.
- `pointInPolygon` and `trimCollinear` are exact for huge coordinates.
- A `Clipper64` or `ClipperD` can be reused for paths after a `PolyTree` result.
- No longer public, as they were internals of the engine: the nested classes of `ClipperBase` and its protected
  functions, its `usingPolytree` and the setter of `succeeded`, `ClipperBase.getBounds` and `buildPath`, `LocalMinima`, `InternalClipper`, and the lists of
  `ReuseableDataContainer64`. Use `Clipper.getBounds` instead.
- Speed: uniting 5000 random triangles takes 18 instead of 41 ms on the JVM and 226 instead of 508 ms in JS.

With offset, rect clip and helpers of 3.0 (step 5):

- Offsetting an **open path** moves it by delta to each side. 1.2.29 used half of delta (upstream `c3839ac`, #707), so halve
  delta to keep the old width.
- **Offset results always have positive outer and negative hole paths**, unless `reverseSolution` is set. They used to follow
  the input's orientation. Holes that no outer polygon encloses are dropped.
- A delta of 0 no longer returns the input unchanged: polygons are united, and open paths vanish.
- **The default `arcTolerance` is 0 instead of 0.25**, as in C++. Round joins are then accurate to delta / 500, so small
  offsets get more points and large ones fewer. Pass `arcTolerance = 0.25` for a fixed accuracy.
- `inflatePaths` has an `arcTolerance` parameter.
- New in `ClipperOffset`: `JoinType.Bevel`, `deltaCallback`, `nonNegativeInput`, `clampToRange` and `errorCode`. Coordinates,
  deltas or arcs out of range give an empty solution and `errorCode` 64. `execute` without paths gives an empty solution
  instead of an exception.
- `mergeGroups` (offset) and `convexOnly` (rect clip) have no effect any more, as upstream removed both.
- Rect clip: results no longer share points with the input, lines keep vertices inside, and coordinates near the limit no
  longer cause an endless loop. `RectD` rectangles are rounded to the precision instead of truncated.
- `RectClipLines.execute(paths, convexOnly)` clips lines. It used to clip polygons.
- `scalePath64` and everything that uses it throw `IllegalArgumentException` for NaN and for values beyond 2^61 after
  scaling, as `ClipperD` does. `scalePoint64` and `scaleRect` round instead of truncating.
- `PointD` equality is exact. It had a tolerance, which `hashCode` didn't follow. Use `PointD.opEquals` for a tolerance.
- `RectD`s that only touch intersect, as for `Rect64`.
- `simplifyPath` keeps both ends of an open path. `ramerDouglasPeucker` no longer overflows the stack.
- `Clipper.ellipse` takes one step less by default, and is empty when it exceeds the coordinate range.
- `Clipper.distance` is right for distances above 3e9. `distanceSqr` of `Point64` still returns a `Long`, which overflows
  there.
- No longer public: `ClipperOffset.executeInternal`, and the nested classes and protected members of `RectClip`.
- Speed is about as before.

## Known problems and decisions

- `simplifyPath` stays inconsistent: the last parameter is `isClosedPath = false` for `Path64`, but `isOpenPath = false` for
  `PathD`. Upstream has `isClosedPath = true` for both. Changing a default would silently change callers, so it is only
  documented.
- `InternalClipper.segsIntersect` has no `inclusive` variant any more. Nothing used it, and the one of C++ returns true for
  some disjoint segments.
- Helpers of C++ that we don't have: `Length`, `NearCollinear`, `CheckPolytreeFullyContainsChildren`, and printing a tree as
  an outline. They were never part of this port's API.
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
