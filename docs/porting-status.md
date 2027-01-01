# Porting status

From Clipper2 1.2.29 (C#, 2023) to 3.0. Target: PolyClipping/Clipper2 `f7b9c8b`, which is 3.0.0 plus 15 commits.

## Steps

1. [x] Modern build, API recorded and tested, wasmJs added
2. [ ] Put `Clipper32` on the 64-bit engine, delete the 32-bit engine, deprecate the `*32` types
3. [ ] Reference results from C++, upstream and Java tests in `commonTest`
4. [ ] Core and engine
5. [ ] Offset, RectClip, Minkowski and helper functions
6. [ ] Upstream fixes that the Java port lacks
7. [ ] Speed, documentation, CI, release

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

To come with 3.0:

- Offsetting an **open path** moves it by delta to each side. 1.2.29 used half of delta (upstream `c3839ac`, #707).
- Offset results always have positive outer and negative hole paths, unless `reverseSolution` is set.
- A delta of 0 no longer returns the input unchanged.
- Crossings are computed and rounded differently (ties to even), so points can move by one unit.

## Known problems in the current code

- `clipper32` multiplies as `Int` and overflows for coordinate differences above about 46,000. Step 2 removes it.
- `InternalClipper.crossProduct` and `dotProduct` multiply as `Long` and overflow above about 3e9. Step 4.
- `ClipperOffset.execute` throws if no path was added. Step 5.
- A `Clipper64` or `ClipperD` keeps `usingPolytree` set after its first `PolyTree` result. Step 4.
- The dump in `api/` names the native target of the build host (Windows), so a check on Linux needs a decision. Step 7.
