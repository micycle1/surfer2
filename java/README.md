# surfer2 for Java

Straight skeletons of polygons and planar straight-line graphs, with optional edge weights and offset curves.
Results come from surfer2's exact arithmetic, rounded to doubles at the very end.

Requires Java 22 or later. The jar includes the native library for Windows (x86_64) and Linux (x86_64 and
aarch64, glibc 2.34 or later), and has no required dependencies.

Releases are on [JitPack](https://jitpack.io/#micycle1/surfer2):

```xml
<repository>
	<id>jitpack.io</id>
	<url>https://jitpack.io</url>
</repository>
```

```xml
<dependency>
	<groupId>com.github.micycle1</groupId>
	<artifactId>surfer2</artifactId>
	<version>0.1</version>
</dependency>
```

```java
double[] house = { 0, 0, 10, 0, 10, 4, 4, 4, 4, 9, 0, 9 };
StraightSkeleton skeleton = StraightSkeleton.ofPolygon(house) // holes can follow
		.weights(1, 1, 2, 1, 1, 1)                    // optional: speed of each edge
		.offsets(0.5, 1)                              // optional: also compute offset curves
		.compute();

for (int f = 0; f < skeleton.faceCount(); f++) {
	int edge = skeleton.faceEdge(f);
	for (int v : skeleton.face(f)) {
		// skeleton.x(v), skeleton.y(v), skeleton.time(v)
	}
}
double[] segments = skeleton.offset(0); // x0, y0, x1, y1, ...
```

## With JTS

`JtsSkeleton` converts from and to [JTS](https://github.com/locationtech/jts) geometries. It needs `jts-core`, which this
package does not bring along.

```java
StraightSkeleton skeleton = JtsSkeleton.of(polygon).offsets(5).compute();

GeometryCollection faces = JtsSkeleton.faces(skeleton, factory); // z is the time, user data the index of the edge
MultiLineString arcs = JtsSkeleton.arcs(skeleton, factory);
Geometry shrunk = JtsSkeleton.offsetArea(skeleton, 0, factory);
```

A `Polygon` gives the skeleton of its inside. Lines, or any collection of them, are used as a planar straight-line
graph, and give the skeleton on both sides. They may only meet at vertices; `geometry.union()` splits lines where they
cross.

Parts of the skeleton that extend to infinity, as there are around lines, are not in the resulting geometries.

## Without JTS

`ofPolygon` computes the inside. `ofGraph` takes any set of edges that meet only at vertices.
See [examples/Roof.java](examples/Roof.java) for a complete program.

Run with `--enable-native-access=ALL-UNNAMED`. Without it, Java prints a warning, and a future version will refuse
to call native code.

## Building

The workflow "Java" builds the native libraries and the jar. To do it yourself, build the C library in the parent
directory with `-DLIB_ONLY=ON -DCMAKE_BUILD_TYPE=Release -DSURFER_C_STANDALONE=ON` (target `surfer_c`), copy it to
`natives/windows-x86_64/libsurfer_c.dll`, `natives/linux-x86_64/libsurfer_c.so` or
`natives/linux-aarch64/libsurfer_c.so`, and run `mvn package`.

To release a version, run the workflow by hand and enter the version. If all tests pass, it creates a tag and a GitHub
release with the jar, which JitPack then serves. JitPack cannot build branches or other commits, as it has no way to
build the native libraries.

To use a library outside of the jar, for example on another platform, set the system property
`surfer2.library.path` to its path.

## License

GPL v3 or later, like surfer2. The native library also contains CGAL (GPL and LGPL), and GMP and MPFR (LGPL).
