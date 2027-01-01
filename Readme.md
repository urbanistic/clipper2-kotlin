# Clipper2KotlinMP

A Kotlin Multiplatform port (JVM, JS, wasmJs, native) of the polygon clipping and offsetting library
[Clipper2](https://github.com/PolyClipping/Clipper2). It started from
[Clipper2-java](https://github.com/micycle1/Clipper2-java) 1.1.0 and then followed the C# version, up to 1.2.29.

Clipper2 has moved to a new repository and is C++ only since version 3.0. The update of this port to 3.0 is under way,
see [docs/porting-status.md](docs/porting-status.md).

## Usage

```kotlin
val subject = Paths64.of(Clipper.makePath(intArrayOf(0, 0, 100, 0, 100, 100, 0, 100)))
val clip = Paths64.of(Clipper.makePath(intArrayOf(50, 50, 150, 50, 150, 150, 50, 150)))
val solution = Clipper.intersect(subject, clip, FillRule.NonZero)
```

In a Kotlin/JS project, let `Long` be a BigInt. It works without, but clipping took about twice as long in a test:

```kotlin
js {
    compilerOptions {
        target.set("es2015")
        freeCompilerArgs.addAll("-Xes-long-as-bigint", "-XXLanguage:+JsAllowLongInExportedDeclarations")
    }
}
```

### Overview

The interface of *Clipper2-kotlin-mpp* is based on the original C# version/ java version.
As JsExport constructor and method overloading is not supported JsNames were provided for these methods 

The `Clipper` class provides static methods for clipping, path-offsetting, minkowski-sums and path simplification.
For more complex clipping operations (e.g. when clipping open paths or when outputs are expected to include polygons nested within holes of others), use the `Clipper64` or `ClipperD` classes directly.

### Maven
*Clipper2KotlinMP* is currently NOT available as Maven/Gradle artifact.

### Example

## Port Info
* this port is based on this java port: _[Clipper2-java](https://github.com/micycle1/Clipper2-java)_ , therefore I recomend to read their port infos first as
* Code passes all tests: polygon, line and polytree.
* Private And Public!! variables and methods have been renamed to their _camelCase_ variant
* `scanlineList` from `ClipperBase` used a Java `TreeSet`. Kotlin common has none, so it is a binary heap, `ScanlineQueue`.
