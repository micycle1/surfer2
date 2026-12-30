package com.github.micycle1.surfer2;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class StraightSkeletonTest {

	private static final double[] SQUARE = { 0, 0, 2, 0, 2, 2, 0, 2 };
	private static final double[] SQUARE_CLOCKWISE = { 0, 0, 0, 2, 2, 2, 2, 0 };
	private static final int[] SQUARE_EDGES = { 0, 1, 1, 2, 2, 3, 3, 0 };

	private static boolean hasVertex(StraightSkeleton s, double x, double y, double time) {
		return IntStream.range(0, s.vertexCount())
				.anyMatch(v -> Math.abs(s.x(v) - x) + Math.abs(s.y(v) - y) + Math.abs(s.time(v) - time) < 1e-9);
	}

	private static double area(StraightSkeleton s) {
		double sum = 0;
		for (int f = 0; f < s.faceCount(); f++) {
			assertFalse(s.isUnbounded(f));
			double area = 0;
			final int[] face = s.face(f);
			for (int i = 0, j = face.length - 1; i < face.length; j = i++) {
				area += (s.x(face[j]) * s.y(face[i]) - s.x(face[i]) * s.y(face[j])) / 2;
			}
			sum += Math.abs(area);
		}
		return sum;
	}

	/** Every vertex of a face must have the right distance to the line through the edge of that face. */
	static void assertDistances(StraightSkeleton s, double[] vertices, int[] edges, double[] weights) {
		for (int f = 0; f < s.faceCount(); f++) {
			final int e = s.faceEdge(f);
			if (e == StraightSkeleton.NO_EDGE) {
				continue;
			}
			final double x = vertices[2 * edges[2 * e]];
			final double y = vertices[2 * edges[2 * e] + 1];
			final double dx = vertices[2 * edges[2 * e + 1]] - x;
			final double dy = vertices[2 * edges[2 * e + 1] + 1] - y;
			for (int v : s.face(f)) {
				final double distance = Math.abs(dx * (s.y(v) - y) - dy * (s.x(v) - x)) / Math.hypot(dx, dy);
				final double expected = s.time(v) * (weights == null ? 1 : weights[e]);
				final double scale = 1 + Math.abs(s.x(v)) + Math.abs(s.y(v)) + Math.abs(x) + Math.abs(y);
				assertEquals(expected, distance, 1e-9 * scale, () -> "face of edge " + e + ", vertex " + v);
			}
		}
	}

	@Test
	void version() {
		assertFalse(StraightSkeleton.nativeVersion().isEmpty());
	}

	@Test
	void insideOfSquareInEitherDirection() {
		final double[] closed = Arrays.copyOf(SQUARE, 10);
		for (double[] ring : new double[][] { SQUARE, SQUARE_CLOCKWISE, closed }) {
			final StraightSkeleton s = StraightSkeleton.ofPolygon(ring).offsets(0.5, 5).compute();
			assertEquals(5, s.vertexCount());
			assertEquals(4, s.faceCount());
			assertTrue(hasVertex(s, 1, 1, 1));
			assertEquals(4, area(s), 1e-9);
			assertDistances(s, ring, SQUARE_EDGES, null);
			assertArrayEquals(new int[] { 0, 1, 2, 3 }, IntStream.range(0, 4).map(s::faceEdge).sorted().toArray());

			assertEquals(2, s.offsetCount());
			final double[] offset = s.offset(0);
			assertEquals(16, offset.length);
			for (double d : offset) {
				assertTrue(Math.abs(d - 0.5) < 1e-9 || Math.abs(d - 1.5) < 1e-9);
			}
			assertEquals(0, s.offset(1).length);
		}
	}

	@Test
	void weightsBelongToTheirEdgesInEitherDirection() {
		final double[] weights = { 1, 2, 3, 4 };
		for (double[] ring : new double[][] { SQUARE, SQUARE_CLOCKWISE }) {
			final StraightSkeleton s = StraightSkeleton.ofPolygon(ring).weights(weights).compute();
			assertEquals(4, s.faceCount());
			assertDistances(s, ring, SQUARE_EDGES, weights);
		}
	}

	@Test
	void outsideAndEverything() {
		for (double[] ring : new double[][] { SQUARE, SQUARE_CLOCKWISE }) {
			final StraightSkeleton outside = StraightSkeleton.ofPolygon(ring).component(1).compute();
			assertEquals(4, outside.faceCount());
			assertTrue(IntStream.range(0, 4).allMatch(outside::isUnbounded));
			assertEquals(8, StraightSkeleton.ofPolygon(ring).component(StraightSkeleton.ALL_COMPONENTS).compute().faceCount());
		}
	}

	@Test
	void holes() {
		final double[] outer = { 0, 0, 10, 0, 10, 10, 0, 10 };
		final double[] outerClockwise = { 0, 0, 0, 10, 10, 10, 10, 0 };
		final double[] hole = { 2, 2, 4, 2, 4, 4 };
		final double[] otherHole = { 6, 6, 6, 8, 8, 8 };
		for (double[] ring : new double[][] { outer, outerClockwise }) {
			final StraightSkeleton s = StraightSkeleton.ofPolygon(ring, hole, otherHole).compute();
			assertEquals(10, s.faceCount());
			assertEquals(100 - 2 - 2, area(s), 1e-9);
			final double[] vertices = Arrays.copyOf(ring, 20);
			System.arraycopy(hole, 0, vertices, 8, 6);
			System.arraycopy(otherHole, 0, vertices, 14, 6);
			assertDistances(s, vertices, new int[] { 0, 1, 1, 2, 2, 3, 3, 0, 4, 5, 5, 6, 6, 4, 7, 8, 8, 9, 9, 7 }, null);
		}
	}

	@Test
	void graphWithLooseEnds() {
		final double[] vertices = { 0, 0, 3, 0, 3, 2 };
		final int[] edges = { 0, 1, 1, 2 };
		final StraightSkeleton s = StraightSkeleton.ofGraph(vertices, edges).compute();
		/* Two sides for each edge, and two ends. */
		assertEquals(6, s.faceCount());
		assertDistances(s, vertices, edges, null);
		assertEquals(2, IntStream.range(0, 6).filter(f -> s.faceEdge(f) == StraightSkeleton.NO_EDGE).count());
	}

	@Test
	void rejectsBadInput() {
		assertThrows(IllegalArgumentException.class, () -> StraightSkeleton.ofPolygon(new double[] { 0, 0, 1, 1 }));
		assertThrows(IllegalArgumentException.class, () -> StraightSkeleton.ofPolygon(new double[] { 0, 0, 1, 1, 2, Double.NaN }));
		assertThrows(IllegalArgumentException.class, () -> StraightSkeleton.ofGraph(new double[3], new int[2]));
		assertThrows(IllegalArgumentException.class, () -> StraightSkeleton.ofPolygon(SQUARE).weights(1, 2));

		/* These are found by the native library. */
		assertThrows(IllegalArgumentException.class, () -> StraightSkeleton.ofGraph(new double[0], new int[0]).compute());
		assertThrows(IllegalArgumentException.class, () -> StraightSkeleton.ofGraph(SQUARE, new int[] { 0, -1 }).compute());
		assertThrows(IllegalArgumentException.class, () -> StraightSkeleton.ofPolygon(SQUARE).weights(1, 1, 0, 1).compute());
		assertThrows(IllegalArgumentException.class, () -> StraightSkeleton.ofPolygon(SQUARE).offsets(-1).compute());

		final double[] bowTie = { 0, 0, 2, 2, 2, 0, 0, 2 };
		final SkeletonException e = assertThrows(SkeletonException.class, () -> StraightSkeleton.ofPolygon(bowTie).compute());
		assertEquals(SkeletonException.Reason.INVALID_INPUT, e.reason());
		assertTrue(e.getMessage().contains("intersection"), e.getMessage());

		final double[] line = { 0, 0, 3, 1 };
		assertThrows(SkeletonException.class, () -> StraightSkeleton.ofGraph(line, new int[] { 0, 1 }).compute());

		assertEquals(4, StraightSkeleton.ofPolygon(SQUARE).compute().faceCount());
	}

	@Test
	void manyThreads() throws Exception {
		try (var platform = Executors.newFixedThreadPool(8); var virtual = Executors.newVirtualThreadPerTaskExecutor()) {
			for (var executor : new java.util.concurrent.ExecutorService[] { platform, virtual }) {
				final var futures = IntStream.range(0, 200)
						.<Future<StraightSkeleton>>mapToObj(i -> executor.submit(() -> StraightSkeleton.ofPolygon(SQUARE).compute()))
						.toList();
				for (var future : futures) {
					assertTrue(hasVertex(future.get(), 1, 1, 1));
				}
			}
		}
	}
}
