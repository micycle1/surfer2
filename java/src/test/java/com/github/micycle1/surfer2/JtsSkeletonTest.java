package com.github.micycle1.surfer2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.MultiLineString;
import org.locationtech.jts.io.ParseException;
import org.locationtech.jts.io.WKTReader;

class JtsSkeletonTest {

	private static final GeometryFactory FACTORY = new GeometryFactory();

	private static Geometry wkt(String wkt) {
		try {
			return new WKTReader(FACTORY).read(wkt);
		} catch (ParseException e) {
			throw new IllegalArgumentException(e);
		}
	}

	/** The faces must cover the polygon without overlaps. */
	private static StraightSkeleton checkPolygon(Geometry polygon, int edges) {
		final StraightSkeleton s = JtsSkeleton.of(polygon).compute();
		final GeometryCollection faces = JtsSkeleton.faces(s, FACTORY);
		assertEquals(edges, faces.getNumGeometries());
		assertEquals(polygon.getArea(), faces.getArea(), 1e-9 * polygon.getArea());
		assertEquals(0, faces.union().symDifference(polygon).getArea(), 1e-9);
		assertTrue(IntStream.range(0, edges).allMatch(i -> faces.getGeometryN(i).isValid()));
		return s;
	}

	@Test
	void square() {
		final Geometry square = wkt("POLYGON ((0 0, 2 0, 2 2, 0 2, 0 0))");
		for (Geometry g : new Geometry[] { square, square.reverse() }) {
			final StraightSkeleton s = checkPolygon(g, 4);
			final MultiLineString arcs = JtsSkeleton.arcs(s, FACTORY);
			assertTrue(arcs.equalsTopo(wkt("MULTILINESTRING ((0 0, 2 2), (0 2, 2 0))")), arcs::toString);
			assertEquals(4, arcs.getNumGeometries());

			final GeometryCollection faces = JtsSkeleton.faces(s, FACTORY);
			for (int i = 0; i < 4; i++) {
				final Geometry face = faces.getGeometryN(i);
				final int e = (Integer) face.getUserData();
				final Geometry edge = FACTORY.createLineString(new Coordinate[] {
						g.getCoordinates()[e], g.getCoordinates()[e + 1] });
				assertTrue(face.covers(edge), () -> face + " belongs to " + edge);
				assertEquals(1, Arrays.stream(face.getCoordinates()).mapToDouble(Coordinate::getZ).max().getAsDouble());
			}
		}
	}

	@Test
	void repeatedPoints() {
		checkPolygon(wkt("POLYGON ((0 0, 0 0, 2 0, 2 2, 2 2, 0 2, 0 0, 0 0))"), 4);
	}

	@Test
	void holesThatTouch() {
		/* The first hole touches the shell at a vertex, and the second one touches the first. */
		final Geometry polygon = wkt("POLYGON ((0 0, 5 0, 10 0, 10 10, 0 10, 0 0), (5 0, 7 3, 3 3, 5 0), (3 3, 4 6, 2 6, 3 3))");
		assertTrue(polygon.isValid());
		checkPolygon(polygon, 11);
		checkPolygon(polygon.reverse(), 11);
	}

	@Test
	void offsetAreaOfPolygonWithHole() {
		final Geometry polygon = wkt("POLYGON ((0 0, 10 0, 10 10, 0 10, 0 0), (4 4, 4 6, 6 6, 6 4, 4 4))");
		final StraightSkeleton s = JtsSkeleton.of(polygon).offsets(1, 1.9, 3).compute();
		assertTrue(JtsSkeleton.offsetArea(s, 0, FACTORY)
				.equalsTopo(wkt("POLYGON ((1 1, 9 1, 9 9, 1 9, 1 1), (3 3, 3 7, 7 7, 7 3, 3 3))")));
		assertEquals(6.2 * 6.2 - 5.8 * 5.8, JtsSkeleton.offsetArea(s, 1, FACTORY).getArea(), 1e-9);
		assertTrue(JtsSkeleton.offsetArea(s, 2, FACTORY).isEmpty());
	}

	@Test
	void offsetAreaCanFallApart() {
		/* Two rooms with a narrow corridor. */
		final Geometry polygon = wkt("POLYGON ((0 0, 4 0, 4 1.5, 6 1.5, 6 0, 10 0, 10 4, 6 4, 6 2.5, 4 2.5, 4 4, 0 4, 0 0))");
		final StraightSkeleton s = JtsSkeleton.of(polygon).offsets(1).compute();
		final Geometry area = JtsSkeleton.offsetArea(s, 0, FACTORY);
		assertEquals("MultiPolygon", area.getGeometryType());
		assertEquals(2, area.getNumGeometries());
		assertEquals(8, area.getArea(), 1e-9);
	}

	@Test
	void lines() {
		/* A T, whose stem repeats a segment of the bar in the other direction. */
		final Geometry lines = wkt("MULTILINESTRING ((0 0, 5 0, 10 0), (10 0, 5 0, 5 5))");
		final StraightSkeleton s = JtsSkeleton.of(lines).offsets(1).compute();
		assertEquals(3, IntStream.range(0, s.faceCount()).map(s::faceEdge).filter(e -> e != StraightSkeleton.NO_EDGE).distinct().count());
		/* Like a buffer with flat ends that are moved outwards as well. */
		final Geometry area = JtsSkeleton.offsetArea(s, 0, FACTORY);
		assertTrue(area.equalsTopo(wkt("POLYGON ((-1 -1, 11 -1, 11 1, 6 1, 6 6, 4 6, 4 1, -1 1, -1 -1))")), area::toString);
	}

	@Test
	void ringHasBothSides() {
		final StraightSkeleton s = JtsSkeleton.of(wkt("LINEARRING (0 0, 4 0, 4 4, 0 4, 0 0)")).offsets(1).compute();
		assertEquals(8, s.faceCount());
		assertEquals(4, JtsSkeleton.faces(s, FACTORY).getNumGeometries());
		assertEquals(36 - 4, JtsSkeleton.offsetArea(s, 0, FACTORY).getArea(), 1e-9);
	}

	@Test
	void crossingLinesNeedUnion() {
		final Geometry cross = wkt("MULTILINESTRING ((0 0, 4 4), (0 4, 4 0))");
		assertThrows(SkeletonException.class, () -> JtsSkeleton.of(cross).compute());
		/* Four edges with two sides each, and four ends. */
		assertEquals(12, JtsSkeleton.of(cross.union()).compute().faceCount());
	}

	@Test
	void rejectsOtherGeometries() {
		for (String wkt : new String[] { "POINT (1 1)", "POLYGON EMPTY", "MULTIPOLYGON (((0 0, 1 0, 1 1, 0 0)))",
				"GEOMETRYCOLLECTION (LINESTRING (0 0, 1 1), POINT (3 3))" }) {
			assertThrows(IllegalArgumentException.class, () -> JtsSkeleton.of(wkt(wkt)), wkt);
		}
	}
}
