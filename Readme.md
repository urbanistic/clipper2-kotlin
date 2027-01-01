# clipper2-kotlin

Clips and offsets polygons in Kotlin Multiplatform: JVM, JS, wasmJs and native. It is a port of
[Clipper2](https://github.com/PolyClipping/Clipper2) 3.0 in pure Kotlin, without a wrapper around C++. The tests of C++ are ported, and
thousands of random cases give the same points as C++.

- Boolean operations: intersection, union, difference and xor, for polygons and open lines
- Offsetting (inflating and shrinking) of polygons and lines
- Clipping to a rectangle, Minkowski sums, path simplification, point in polygon

Coming from 1.2.29? Many results change, so read the [changelog](CHANGELOG.md).

## Installation

The library is not on Maven Central. Publish it to your local Maven repository:

```shell
./gradlew publishToMavenLocal
```

```kotlin
repositories {
    mavenLocal()
}
dependencies {
    implementation("de.urbanistic:clipper2-kotlin:3.0.0")
}
```

That includes the native variant of your own operating system (Windows x64, Linux x64 or macOS x64). The JVM variant needs
Java 11. The library is built with Kotlin 2.4, so use at least that version in your project.

## Usage

The functions are in `Clipper`, which is in the root package:

```kotlin
import Clipper
import clipper2.core.FillRule
import clipper2.core.Paths64
import clipper2.offset.EndType
import clipper2.offset.JoinType

val subject = Paths64.of(Clipper.makePath(intArrayOf(0, 0, 100, 0, 100, 100, 0, 100)))
val clip = Paths64.of(Clipper.makePath(intArrayOf(50, 50, 150, 50, 150, 150, 50, 150)))

val both = Clipper.intersect(subject, clip, FillRule.NonZero)
val larger = Clipper.inflatePaths(subject, 10.0, JoinType.Round, EndType.Polygon)
```

`Path64` and `Paths64` have `Long` coordinates. `PathD` and `PathsD` have `Double` ones. They are rounded to a grid that is
at least as fine as a number of decimal places, 2 by default. Boolean operations use a binary grid, so 0.29 can become
0.2890625:

```kotlin
val a = PathsD.of(Clipper.makePath(doubleArrayOf(0.0, 0.0, 10.5, 0.0, 10.5, 10.0, 0.0, 10.0)))
val b = PathsD.of(Clipper.makePath(doubleArrayOf(5.5, 5.0, 15.0, 5.0, 15.0, 15.0, 5.5, 15.0)))
val union = Clipper.union(a, b, FillRule.NonZero, precision = 4)
```

For open paths, or to know which hole is in which polygon, use the classes `Clipper64` and `ClipperD`:

```kotlin
val clipper = Clipper64()
clipper.addSubjects(subject)
clipper.addClips(clip)
val tree = PolyTree64()
clipper.execute(ClipType.Difference, FillRule.NonZero, tree)
```

The [documentation of Clipper2](https://www.angusj.com/clipper2/Docs/Overview.htm) explains fill rules, join types and the
rest. Names here start with a lower-case letter, `InflatePaths` is `inflatePaths`.

### Kotlin/JS

Let `Long` be a BigInt in your project. It works without, but clipping took about twice as long in a test:

```kotlin
js {
    compilerOptions {
        target.set("es2015")
        freeCompilerArgs.addAll("-Xes-long-as-bigint", "-XXLanguage:+JsAllowLongInExportedDeclarations")
    }
}
```

From JavaScript, overloads have names of their own, for example `executePolytree`. See the `@JsName`s in the code.

## Development

`./gradlew check` runs all tests and checks. [docs/porting-status.md](docs/porting-status.md) describes how the port was
made and compared with C++.

## License

[Boost Software License 1.0](LICENSE), as Clipper2.

- Clipper2: copyright Angus Johnson 2010-2026
- Kotlin port: copyright Michael Mühlhaus 2023-2027

The port started from [Clipper2-java](https://github.com/micycle1/Clipper2-java).
