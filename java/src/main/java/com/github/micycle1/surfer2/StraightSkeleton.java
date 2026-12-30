package com.github.micycle1.surfer2;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The straight skeleton of a polygon or, more generally, of a planar
 * straight-line graph.
 * <p>
 * All edges of the input move sideways at the same time, each at a speed given
 * by its weight. The skeleton consists of the traces of the moving vertices. It
 * splits the plane into faces, with one face for each side of each input edge.
 *
 * <pre>{@code
 * StraightSkeleton skeleton = StraightSkeleton.ofPolygon(new double[] { 0, 0, 4, 0, 4, 2, 0, 2 }).compute();
 * for (int f = 0; f < skeleton.faceCount(); f++) {
 * 	for (int v : skeleton.face(f)) {
 * 		System.out.println(skeleton.x(v) + " " + skeleton.y(v) + " " + skeleton.time(v));
 * 	}
 * }
 * }</pre>
 *
 * Skeletons are immutable, and may be computed and used on any thread.
 * Computations run one at a time: concurrent ones wait for each other.
 */
public final class StraightSkeleton {

	/** The component number for computing the skeleton of the entire plane. */
	public static final int ALL_COMPONENTS = -1;

	/** Returned by {@link #faceEdge(int)} for faces that do not belong to an edge. */
	public static final int NO_EDGE = -1;

	/**
	 * Exact numbers are trees of operations that native code walks recursively. Threads
	 * from a pool can have little stack, and running out in native code ends the JVM.
	 */
	private static final long STACK_SIZE = 64L << 20;

	private final SurferC.Result result;

	private StraightSkeleton(SurferC.Result result) {
		this.result = result;
	}

	/**
	 * Starts with a polygon, of which the inside will be computed.
	 * <p>
	 * Each ring lists x and y of each of its vertices, in either direction. Repeating
	 * the first vertex at the end is optional. Vertices are numbered consecutively over
	 * all rings, without such repetitions, and edge <i>i</i> goes from vertex <i>i</i>
	 * to the next one on the same ring. Rings may touch, but only at vertices of both.
	 *
	 * @param outer the outer ring
	 * @param holes rings on the inside of the outer one
	 */
	public static Builder ofPolygon(double[] outer, double[]... holes) {
		final double[][] rings = new double[holes.length + 1][];
		rings[0] = open(outer);
		int size = rings[0].length;
		for (int i = 0; i < holes.length; i++) {
			rings[i + 1] = open(holes[i]);
			size += rings[i + 1].length;
		}

		/* Rings may touch at a vertex, which then has to become a single one. */
		final VertexIndex vertices = new VertexIndex(size / 2);
		final int[] edges = new int[size];
		int e = 0;
		for (double[] ring : rings) {
			for (int i = 0, j; i < ring.length; i = j) {
				j = i + 2;
				final int next = j % ring.length;
				edges[e++] = vertices.add(ring[i], ring[i + 1]);
				edges[e++] = vertices.add(ring[next], ring[next + 1]);
			}
		}

		/*
		 * Component 0 is to the left of the first edge, taken from its lower to its higher
		 * vertex. That is the inside for a counterclockwise ring. For a clockwise one, start
		 * with the closing edge, as it is the only one that has its vertices the other way.
		 */
		return new Builder(vertices.toArray(), edges, isClockwise(rings[0]) ? rings[0].length / 2 : 0).component(0);
	}

	/**
	 * Starts with a planar straight-line graph, of which all components will be computed.
	 *
	 * @param vertices x and y for each vertex; vertices must be distinct, and each must
	 *                 be used by an edge; they cannot all be on one line
	 * @param edges    two vertex indices for each edge; edges may only meet at vertices
	 */
	public static Builder ofGraph(double[] vertices, int[] edges) {
		if (vertices.length % 2 != 0 || edges.length % 2 != 0) {
			throw new IllegalArgumentException("Vertices need two coordinates, and edges two vertices.");
		}
		return new Builder(vertices.clone(), edges.clone(), 0);
	}

	/** The version of the native library. */
	public static String nativeVersion() {
		return SurferC.version();
	}

	/** The input and options of a computation. */
	public static final class Builder {

		private final double[] vertices;
		private final int[] edges;
		/** If not 0, the last edge among this many goes first. */
		private final int rotated;
		private double[] weights;
		private double[] offsets = {};
		private int component = ALL_COMPONENTS;

		private Builder(double[] vertices, int[] edges, int rotated) {
			this.vertices = vertices;
			this.edges = edges;
			this.rotated = rotated;
		}

		/** Sets the speed of each edge, which must be positive. The default is 1. */
		public Builder weights(double... weights) {
			if (weights.length != edges.length / 2) {
				throw new IllegalArgumentException("There are " + edges.length / 2 + " edges but " + weights.length + " weights.");
			}
			this.weights = weights.clone();
			return this;
		}

		/** Sets the times, which must be positive, at which to also compute where the edges are. */
		public Builder offsets(double... times) {
			this.offsets = times.clone();
			return this;
		}

		/**
		 * Sets which part of the plane to compute. The edges split it into components.
		 * For polygons, 0 is the inside, and without holes, 1 is the outside. For graphs, 0
		 * is to the left of the first edge, looking from its lower to its higher vertex index.
		 *
		 * @param component the index of a component, or {@link #ALL_COMPONENTS}
		 */
		public Builder component(int component) {
			this.component = component;
			return this;
		}

		/**
		 * Computes the skeleton.
		 *
		 * @throws IllegalArgumentException if a number is out of range, or an edge or vertex
		 *                                  is unusable by itself
		 * @throws SkeletonException        if there is no result for this input
		 */
		public StraightSkeleton compute() {
			final int[] nativeEdges = edges.clone();
			final double[] nativeWeights = weights == null ? null : weights.clone();
			if (rotated > 0) {
				System.arraycopy(edges, 0, nativeEdges, 2, 2 * rotated - 2);
				System.arraycopy(edges, 2 * rotated - 2, nativeEdges, 0, 2);
				if (weights != null) {
					System.arraycopy(weights, 0, nativeWeights, 1, rotated - 1);
					nativeWeights[0] = weights[rotated - 1];
				}
			}

			final SurferC.Result result = computeWithLargeStack(vertices, nativeEdges, nativeWeights, component, offsets);
			final int[] faceEdges = result.faceEdges();
			for (int f = 0; f < faceEdges.length; f++) {
				final int e = faceEdges[f];
				if (e >= 0 && e < rotated) {
					faceEdges[f] = e == 0 ? rotated - 1 : e - 1;
				}
			}
			return new StraightSkeleton(result);
		}
	}

	/** The number of skeleton vertices, including the input vertices. They have an order of their own. */
	public int vertexCount() {
		return result.vertices().length / 3;
	}

	public double x(int vertex) {
		return result.vertices()[3 * Objects.checkIndex(vertex, vertexCount())];
	}

	public double y(int vertex) {
		return result.vertices()[3 * Objects.checkIndex(vertex, vertexCount()) + 1];
	}

	/** When the vertex came to be. If all weights are 1, this is its distance to the edges it belongs to. */
	public double time(int vertex) {
		return result.vertices()[3 * Objects.checkIndex(vertex, vertexCount()) + 2];
	}

	public int faceCount() {
		return result.faceEdges().length;
	}

	/**
	 * The skeleton vertices around a face, in order. If the face is
	 * {@linkplain #isUnbounded(int) unbounded}, it extends to infinity between its last
	 * and its first vertex.
	 */
	public int[] face(int face) {
		Objects.checkIndex(face, faceCount());
		return Arrays.copyOfRange(result.faceVertices(), result.faceOffsets()[face], result.faceOffsets()[face + 1]);
	}

	/**
	 * The index of the input edge that a face belongs to, or {@link #NO_EDGE} if it
	 * starts at the loose end of an edge instead.
	 */
	public int faceEdge(int face) {
		return result.faceEdges()[Objects.checkIndex(face, faceCount())];
	}

	public boolean isUnbounded(int face) {
		return result.faceUnbounded()[Objects.checkIndex(face, faceCount())] != 0;
	}

	/** The number of times given to {@link Builder#offsets(double...)}. */
	public int offsetCount() {
		return result.offsets().length;
	}

	/**
	 * Where the edges are at a requested time.
	 *
	 * @param index the index into the times given to {@link Builder#offsets(double...)}
	 * @return x0, y0, x1 and y1 for each line segment, in no particular order
	 */
	public double[] offset(int index) {
		return result.offsets()[Objects.checkIndex(index, offsetCount())].clone();
	}

	private static SurferC.Result computeWithLargeStack(double[] vertices, int[] edges, double[] weights, int component, double[] offsets) {
		final var task = new Runnable() {
			SurferC.Result result;
			Throwable failure;

			@Override
			public void run() {
				try {
					result = SurferC.compute(vertices, edges, weights, component, offsets);
				} catch (Throwable t) {
					failure = t;
				}
			}
		};
		final Thread thread = new Thread(null, task, "surfer2", STACK_SIZE);
		thread.setDaemon(true);
		thread.start();

		/* Native code cannot be interrupted, so finish first. */
		boolean interrupted = false;
		while (true) {
			try {
				thread.join();
				break;
			} catch (InterruptedException e) {
				interrupted = true;
			}
		}
		if (interrupted) {
			Thread.currentThread().interrupt();
		}

		if (task.failure != null) {
			/* Show where the caller was, not only the helper thread. */
			task.failure.addSuppressed(new Throwable("Called from here"));
			if (task.failure instanceof Error e) {
				throw e;
			}
			throw (RuntimeException) task.failure;
		}
		return task.result;
	}

	/** Checks a ring, and removes the repetition of its first vertex, if any. */
	private static double[] open(double[] ring) {
		int n = ring.length;
		if (n % 2 != 0) {
			throw new IllegalArgumentException("Vertices need two coordinates.");
		}
		if (n > 2 && ring[0] == ring[n - 2] && ring[1] == ring[n - 1]) {
			n -= 2;
		}
		if (n < 6) {
			throw new IllegalArgumentException("A ring needs at least three vertices.");
		}
		for (double d : ring) {
			if (!Double.isFinite(d)) {
				throw new IllegalArgumentException("A coordinate is not finite.");
			}
		}
		return Arrays.copyOf(ring, n);
	}

	/** Numbers distinct vertices in the order in which they first appear. */
	static final class VertexIndex {

		private record Vertex(double x, double y) {
		}

		private final Map<Vertex, Integer> indices;
		private double[] vertices;

		VertexIndex(int expectedSize) {
			indices = HashMap.newHashMap(expectedSize);
			vertices = new double[2 * Math.max(expectedSize, 8)];
		}

		int add(double x, double y) {
			final int next = indices.size();
			/* Adding zero turns -0.0 into 0.0; records tell them apart. */
			final Integer known = indices.putIfAbsent(new Vertex(x + 0.0, y + 0.0), next);
			if (known != null) {
				return known;
			}
			if (2 * next == vertices.length) {
				vertices = Arrays.copyOf(vertices, 2 * vertices.length);
			}
			vertices[2 * next] = x;
			vertices[2 * next + 1] = y;
			return next;
		}

		double[] toArray() {
			return Arrays.copyOf(vertices, 2 * indices.size());
		}
	}

	/** Exact, since a wrong answer would silently get us the outside. */
	private static boolean isClockwise(double[] ring) {
		BigDecimal area = BigDecimal.ZERO;
		for (int i = 0, j = ring.length - 2; i < ring.length; j = i, i += 2) {
			final BigDecimal a = new BigDecimal(ring[j]).multiply(new BigDecimal(ring[i + 1]));
			final BigDecimal b = new BigDecimal(ring[i]).multiply(new BigDecimal(ring[j + 1]));
			area = area.add(a).subtract(b);
		}
		return area.signum() < 0;
	}
}
