# Changelog

## 3.0.0 (not released yet)

The port now matches Clipper2 3.0.0 plus the 15 fixes up to `f7b9c8b`. Code for 1.2.29 that only uses the API still compiles,
except where it uses something listed here as removed, but many results change. **Check these first:**

- Open paths are offset by delta to each side, no longer by half of it.
- The default `arcTolerance` changed, so round joins get other points.
- `Clipper32` is gone. [Use `Clipper64`](#migrating-from-clipper32), which is now far faster than `Clipper32` was.

### New

- The target wasmJs, and JVM bytecode for Java 11.
- `JoinType.Bevel` and more options for `ClipperOffset`, see below.

### Speed

Milliseconds on one computer, both versions built with Kotlin 2.4.21. JS ran on Node.js 24, with `Long` as BigInt for 3.0.0 only,
see the [readme](Readme.md#kotlinjs).

| | JVM 1.2.29 | JVM 3.0.0 | JS 1.2.29 | JS 3.0.0 |
|---|---|---|---|---|
| Union of 5000 triangles | 253 | 28 | 5283 | 159 |
| Union of 2000 circles of 64 points | 313 | 40 | 3648 | 224 |
| Union of 2 circles of 100,000 points | 25 | 14 | 369 | 135 |
| Intersection of 2 polygons with 300 random points | 18 | 16 | 121 | 54 |
| 20,000 intersections of 2 rectangles | 36 | 25 | 227 | 140 |
| Round offset of 1000 circles, +20 | 175 | 39 | 2297 | 281 |
| Round offset of 1000 circles, -20 | 5891 | 19 | over a minute | 153 |

### Fixed and removed

- `getBounds` no longer changes the global `Clipper.InvalidRect*`. Earlier calls used to falsify later results.
- `PolyTreeD` has the scale of the input. It was too large by 10^(2 * precision) in each coordinate.
- `PolyPathD[index]` throws `IllegalStateException` for a bad index, as `PolyPath64` does.
- `Clipper.ellipse` with a `Point64` starts at the height of the centre. It used the x of the centre as y.
- A `PolyTreeD` that you fill yourself keeps the points as they are, unless you set `scale`. They all became (0, 0).
- `booleanOp` with a tree empties it when there is no subject. It used to keep the old content.
- `Rect64` and `RectClipLines` can be used from JavaScript.
- `stripDuplicates` and `stripNearDuplicates` of a closed path keep at least one point, and remove every point at the end
  that equals the first.
- The package `tangible` (`RefObject`, `OutObject`) is gone. It was left over from the Java conversion.
- The `MutableList` extensions `addIfMissingAndSort`, `pollLast` and `swap` in `clipper2.engine` are no longer public.

### Boolean operations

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
  functions, its `usingPolytree` and the setter of `succeeded`, its companion functions `getBounds(path)` and `buildPath`,
  `LocalMinima`, `InternalClipper`, and the lists of `ReuseableDataContainer64`. Use `Clipper.getBounds(path)` instead.
  `ClipperBase` can't be subclassed any more, as its constructor is internal.

### Offset, rect clip and helpers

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

### Migrating from Clipper32

`Clipper32` existed because `Long` was slow in Kotlin/JS. `Clipper64` is now far faster than `Clipper32` ever was: in an early
JS test, uniting 5000 triangles took 148 ms instead of 2556 ms. Most of that is the scanline heap, which `Clipper32` never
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
