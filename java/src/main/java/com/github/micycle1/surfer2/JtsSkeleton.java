package com.github.micycle1.surfer2;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.CoordinateArrays;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.MultiLineString;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.index.kdtree.KdTree;
import org.locationtech.jts.operation.polygonize.Polygonizer;

/**
 * Conversion from and to JTS geometries. This is the only class that needs JTS.
 *
 * <pre>{@code
 * StraightSkeleton skeleton = JtsSkeleton.of(polygon).offsets(5).compute();
 * MultiLineString arcs = JtsSkeleton.arcs(skeleton, polygon.getFactory());
 * }</pre>
 *
 * Resulting geometries contain only the finite parts of a skeleton. The inside of
 * a polygon has no others.
 */
public final class JtsSkeleton {

	private JtsSkeleton() {
	}

	/**
	 * Starts with a geometry.
	 * <ul>
	 * <li>For a {@link Polygon}, the inside will be computed. Edges are numbered along the
	 * shell, and then along each hole.
	 * <li>Lines, rings and collections of them make up a planar straight-line graph, of
	 * which all components will be computed. Edges are numbered along each line. Lines may
	 * only meet at vertices of both; {@link Geometry#union()} splits lines where they cross.
	 * </ul>
	 * Repeated points, and line segments that occurred before, are left out and have no number.
	 *
	 * @throws IllegalArgumentException for other types, including {@code MultiPolygon}: its
	 *                                  polygons have separate skeletons, so compute each by itself
	 */
	public static StraightSkeleton.Builder of(Geometry geometry) {
		if (geometry.isEmpty()) {
			throw new IllegalArgumentException("The geometry is empty.");
		}
		if (geometry instanceof Polygon polygon) {
			final double[][] holes = new double[polygon.getNumInteriorRing()][];
			for (int i = 0; i < holes.length; i++) {
				holes[i] = ring(polygon.getInteriorRingN(i));
			}
			return StraightSkeleton.ofPolygon(ring(polygon.getExteriorRing()), holes);
		}

		final var vertices = new StraightSkeleton.VertexIndex(geometry.getNumPoints());
		final Set<Edge> edges = new HashSet<>();
		final List<Edge> ordered = new ArrayList<>();
		addLines(geometry, vertices, edges, ordered);
		return StraightSkeleton.ofGraph(vertices.toArray(), ordered.stream().flatMapToInt(e -> IntStream.of(e.a, e.b)).toArray());
	}

	/**
	 * The bounded faces as polygons, in the order of the skeleton. The z coordinates are
	 * times, so together they are a roof. The user data of each is the index of the input
	 * edge it belongs to, as an {@link Integer}, or {@link StraightSkeleton#NO_EDGE}.
	 */
	public static GeometryCollection faces(StraightSkeleton skeleton, GeometryFactory factory) {
		final List<Polygon> polygons = new ArrayList<>();
		for (int f = 0; f < skeleton.faceCount(); f++) {
			if (skeleton.isUnbounded(f)) {
				continue;
			}
			final int[] face = skeleton.face(f);
			final Coordinate[] ring = new Coordinate[face.length + 1];
			for (int i = 0; i < ring.length; i++) {
				ring[i] = coordinate(skeleton, face[i % face.length]);
			}
			final Polygon polygon = factory.createPolygon(ring);
			polygon.setUserData(skeleton.faceEdge(f));
			polygons.add(polygon);
		}
		return factory.createGeometryCollection(polygons.toArray(Geometry[]::new));
	}

	/**
	 * The arcs of the skeleton between two of its vertices, without the input edges. The z
	 * coordinates are times.
	 */
	public static MultiLineString arcs(StraightSkeleton skeleton, GeometryFactory factory) {
		final Set<Edge> seen = new HashSet<>();
		final List<LineString> lines = new ArrayList<>();
		for (int f = 0; f < skeleton.faceCount(); f++) {
			final int[] face = skeleton.face(f);
			/* An unbounded face has nothing between its last and first vertex. */
			for (int i = skeleton.isUnbounded(f) ? 1 : 0; i < face.length; i++) {
				final int a = face[i == 0 ? face.length - 1 : i - 1];
				final int b = face[i];
				/* Nothing but the input is at time 0. */
				if ((skeleton.time(a) > 0 || skeleton.time(b) > 0) && seen.add(Edge.of(a, b))) {
					lines.add(factory.createLineString(new Coordinate[] { coordinate(skeleton, a), coordinate(skeleton, b) }));
				}
			}
		}
		return factory.createMultiLineString(lines.toArray(LineString[]::new));
	}

	/**
	 * The line segments of an offset curve.
	 *
	 * @param index the index into the times given to {@link StraightSkeleton.Builder#offsets(double...)}
	 */
	public static MultiLineString offsetLines(StraightSkeleton skeleton, int index, GeometryFactory factory) {
		final double[] segments = skeleton.offset(index);
		double max = 0;
		for (double d : segments) {
			max = Math.max(max, Math.abs(d));
		}
		/* The end points of adjacent segments were rounded separately, so they can differ in the last digit. */
		final KdTree points = new KdTree(max * 1e-13);
		final List<LineString> lines = new ArrayList<>();
		for (int i = 0; i < segments.length; i += 4) {
			final Coordinate a = points.insert(new Coordinate(segments[i], segments[i + 1])).getCoordinate();
			final Coordinate b = points.insert(new Coordinate(segments[i + 2], segments[i + 3])).getCoordinate();
			if (!a.equals2D(b)) {
				lines.add(factory.createLineString(new Coordinate[] { a.copy(), b.copy() }));
			}
		}
		return factory.createMultiLineString(lines.toArray(LineString[]::new));
	}

	/**
	 * The area enclosed by an offset curve: what is left of the inside of a polygon, or
	 * what the edges of a graph have swept over so far. That makes it a buffer with
	 * mitred corners.
	 *
	 * @param index the index into the times given to {@link StraightSkeleton.Builder#offsets(double...)}
	 * @return a {@code Polygon} or {@code MultiPolygon}, which can be empty
	 */
	public static Geometry offsetArea(StraightSkeleton skeleton, int index, GeometryFactory factory) {
		final MultiLineString lines = offsetLines(skeleton, index, factory);
		if (lines.isEmpty()) {
			return factory.createPolygon();
		}
		/* Going outwards in, every curve separates the area from what is not part of it. */
		final Polygonizer polygonizer = new Polygonizer(true);
		polygonizer.add(lines);
		return polygonizer.getGeometry();
	}

	/** An edge or arc without direction. */
	private record Edge(int a, int b) {
		static Edge of(int a, int b) {
			return a < b ? new Edge(a, b) : new Edge(b, a);
		}
	}

	private static void addLines(Geometry geometry, StraightSkeleton.VertexIndex vertices, Set<Edge> edges, List<Edge> ordered) {
		if (geometry instanceof LineString line) {
			final Coordinate[] coordinates = line.getCoordinates();
			for (int i = 1; i < coordinates.length; i++) {
				final int a = vertices.add(coordinates[i - 1].x, coordinates[i - 1].y);
				final int b = vertices.add(coordinates[i].x, coordinates[i].y);
				final Edge edge = Edge.of(a, b);
				if (a != b && edges.add(edge)) {
					ordered.add(edge);
				}
			}
		} else if (geometry instanceof GeometryCollection) {
			for (int i = 0; i < geometry.getNumGeometries(); i++) {
				if (geometry.getGeometryN(i) instanceof Polygon) {
					throw new IllegalArgumentException("Polygons have separate skeletons. Compute each of them by itself.");
				}
				addLines(geometry.getGeometryN(i), vertices, edges, ordered);
			}
		} else {
			throw new IllegalArgumentException("Cannot compute the skeleton of a " + geometry.getGeometryType() + ".");
		}
	}

	private static double[] ring(LinearRing ring) {
		final Coordinate[] coordinates = CoordinateArrays.removeRepeatedPoints(ring.getCoordinates());
		final double[] result = new double[2 * coordinates.length];
		for (int i = 0; i < coordinates.length; i++) {
			result[2 * i] = coordinates[i].x;
			result[2 * i + 1] = coordinates[i].y;
		}
		return result;
	}

	private static Coordinate coordinate(StraightSkeleton skeleton, int vertex) {
		return new Coordinate(skeleton.x(vertex), skeleton.y(vertex), skeleton.time(vertex));
	}
}
