# Porting status

From Clipper2 1.2.29 (C#, 2023) to 3.0. Target: PolyClipping/Clipper2 `f7b9c8b`, which is 3.0.0 plus 15 commits.

## Steps

1. [x] Modern build, API recorded and tested, wasmJs added
2. [x] `Clipper32` removed, with all `*32` types and functions
3. [x] Reference results from C++, upstream and Java tests in `commonTest`
4. [x] Core and engine, ported from C++ `f7b9c8b`, with the engine fixes that the Java port lacks
5. [x] Offset, RectClip, Minkowski and helper functions, ported from C++ `f7b9c8b`
6. [x] Upstream fixes that the Java port lacks: gone through once more, nothing was missing. C++ tests compared one by one
7. [x] Speed, documentation, CI, release prepared. Publishing waits for the maintainer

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

What changed for users is in the [changelog](../CHANGELOG.md).

## Known problems and decisions

- `simplifyPath` stays inconsistent: the last parameter is `isClosedPath = false` for `Path64`, but `isOpenPath = false` for
  `PathD`. Upstream has `isClosedPath = true` for both. Changing a default would silently change callers, so it is only
  documented.
- `InternalClipper.segsIntersect` has no `inclusive` variant any more. Nothing used it, and the one of C++ returns true for
  some disjoint segments.
- Helpers of C++ that we don't have: `Length`, `NearCollinear`, `CheckPolytreeFullyContainsChildren`, and printing a tree as
  an outline. They were never part of this port's API.
- The dump in `api/` names the native target of Windows. So `checkKotlinAbi` only works there, and CI skips it on Linux.
- There is one native target, that of the build host, and it is called `native`. A release therefore only has the native
  variant of the computer it was published from.
- `Active` keeps its ends as `Double` too. For coordinates up to 2^48 the sweep finds x at the next scanline without `Long`,
  which is a BigInt in JS. The results are the same, as a `Double` is exact there. C++ needs nothing like it.
