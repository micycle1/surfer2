package com.github.micycle1.surfer2;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/** The functions of surfer_c.h. */
final class SurferC {

	private static final int OK = 0;
	private static final int ERROR_ARGUMENT = 1;
	private static final int ERROR_INPUT = 2;
	private static final int ERROR_NOT_IMPLEMENTED = 3;
	private static final int ERROR_MEMORY = 5;

	private static final Linker LINKER = Linker.nativeLinker();
	private static final SymbolLookup LIBRARY = NativeLibrary.load();

	/* size_t is a long on all platforms we have a library for. */
	private static final MethodHandle VERSION = function("surfer_version", ADDRESS);
	private static final MethodHandle LAST_ERROR = function("surfer_last_error", ADDRESS);
	private static final MethodHandle COMPUTE = function("surfer_compute", JAVA_INT,
			ADDRESS, JAVA_LONG, ADDRESS, JAVA_LONG, ADDRESS, JAVA_INT, ADDRESS, JAVA_LONG, ADDRESS);
	private static final MethodHandle FREE = LINKER.downcallHandle(symbol("surfer_result_free"), FunctionDescriptor.ofVoid(ADDRESS));
	private static final MethodHandle NUM_VERTICES = function("surfer_result_num_vertices", JAVA_LONG, ADDRESS);
	private static final MethodHandle VERTICES = function("surfer_result_vertices", ADDRESS, ADDRESS);
	private static final MethodHandle NUM_FACES = function("surfer_result_num_faces", JAVA_LONG, ADDRESS);
	private static final MethodHandle FACE_OFFSETS = function("surfer_result_face_offsets", ADDRESS, ADDRESS);
	private static final MethodHandle FACE_VERTICES = function("surfer_result_face_vertices", ADDRESS, ADDRESS);
	private static final MethodHandle FACE_EDGES = function("surfer_result_face_edges", ADDRESS, ADDRESS);
	private static final MethodHandle FACE_UNBOUNDED = function("surfer_result_face_unbounded", ADDRESS, ADDRESS);
	private static final MethodHandle NUM_OFFSET_SEGMENTS = function("surfer_result_num_offset_segments", JAVA_LONG, ADDRESS, JAVA_LONG);
	private static final MethodHandle OFFSET_SEGMENTS = function("surfer_result_offset_segments", ADDRESS, ADDRESS, JAVA_LONG);

	/** A copy of everything in a surfer_result. */
	record Result(double[] vertices, int[] faceOffsets, int[] faceVertices, int[] faceEdges, byte[] faceUnbounded, double[][] offsets) {
	}

	private SurferC() {
	}

	static String version() {
		try {
			return string((MemorySegment) VERSION.invokeExact());
		} catch (Throwable t) {
			throw unexpected(t);
		}
	}

	/** @param weights may be null */
	static Result compute(double[] vertices, int[] edges, double[] weights, int component, double[] offsets) {
		try (Arena arena = Arena.ofConfined()) {
			final MemorySegment out = arena.allocate(ADDRESS);
			/* invokeExact would see a conditional expression as an Object. */
			final MemorySegment weightsOrNull = weights == null ? MemorySegment.NULL : arena.allocateFrom(JAVA_DOUBLE, weights);
			final int status = (int) COMPUTE.invokeExact(
					arena.allocateFrom(JAVA_DOUBLE, vertices), vertices.length / 2L,
					arena.allocateFrom(JAVA_INT, edges), edges.length / 2L,
					weightsOrNull,
					component,
					arena.allocateFrom(JAVA_DOUBLE, offsets), (long) offsets.length,
					out);
			if (status != OK) {
				throw failure(status, string((MemorySegment) LAST_ERROR.invokeExact()));
			}
			final MemorySegment result = out.get(ADDRESS, 0);
			try {
				return copy(result, offsets.length);
			} finally {
				FREE.invokeExact(result);
			}
		} catch (Throwable t) {
			throw unexpected(t);
		}
	}

	private static Result copy(MemorySegment result, int numOffsets) throws Throwable {
		final long numVertices = (long) NUM_VERTICES.invokeExact(result);
		final long numFaces = (long) NUM_FACES.invokeExact(result);
		final int[] faceOffsets = array((MemorySegment) FACE_OFFSETS.invokeExact(result), numFaces + 1, JAVA_INT).toArray(JAVA_INT);

		final double[][] offsets = new double[numOffsets][];
		for (int i = 0; i < numOffsets; i++) {
			final long numSegments = (long) NUM_OFFSET_SEGMENTS.invokeExact(result, (long) i);
			offsets[i] = array((MemorySegment) OFFSET_SEGMENTS.invokeExact(result, (long) i), 4 * numSegments, JAVA_DOUBLE)
					.toArray(JAVA_DOUBLE);
		}
		return new Result(
				array((MemorySegment) VERTICES.invokeExact(result), 3 * numVertices, JAVA_DOUBLE).toArray(JAVA_DOUBLE),
				faceOffsets,
				array((MemorySegment) FACE_VERTICES.invokeExact(result), faceOffsets[faceOffsets.length - 1], JAVA_INT).toArray(JAVA_INT),
				array((MemorySegment) FACE_EDGES.invokeExact(result), numFaces, JAVA_INT).toArray(JAVA_INT),
				array((MemorySegment) FACE_UNBOUNDED.invokeExact(result), numFaces, JAVA_BYTE).toArray(JAVA_BYTE),
				offsets);
	}

	/** Pointers have no size in Java until we give them one. */
	private static MemorySegment array(MemorySegment pointer, long count, ValueLayout element) {
		/* An empty std::vector may well return NULL. */
		return count == 0 ? MemorySegment.NULL : pointer.reinterpret(Math.multiplyExact(count, element.byteSize()));
	}

	private static String string(MemorySegment pointer) {
		return pointer.reinterpret(Long.MAX_VALUE).getString(0);
	}

	private static RuntimeException failure(int status, String message) {
		return switch (status) {
			case ERROR_ARGUMENT -> new IllegalArgumentException(message);
			case ERROR_INPUT -> new SkeletonException(SkeletonException.Reason.INVALID_INPUT, message);
			case ERROR_NOT_IMPLEMENTED -> new SkeletonException(SkeletonException.Reason.NOT_IMPLEMENTED, message);
			case ERROR_MEMORY -> new SkeletonException(SkeletonException.Reason.OUT_OF_MEMORY, message);
			default -> new SkeletonException(SkeletonException.Reason.INTERNAL, message);
		};
	}

	private static RuntimeException unexpected(Throwable t) {
		if (t instanceof Error e) {
			throw e;
		}
		return t instanceof RuntimeException e ? e : new IllegalStateException(t);
	}

	private static MethodHandle function(String name, MemoryLayout result, MemoryLayout... parameters) {
		return LINKER.downcallHandle(symbol(name), FunctionDescriptor.of(result, parameters));
	}

	private static MemorySegment symbol(String name) {
		return LIBRARY.find(name).orElseThrow(() -> new UnsatisfiedLinkError("The native library of surfer2 has no function " + name));
	}
}
