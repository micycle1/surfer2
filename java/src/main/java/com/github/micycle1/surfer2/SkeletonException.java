package com.github.micycle1.surfer2;

/** Thrown when surfer2 cannot compute a straight skeleton. */
public final class SkeletonException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public enum Reason {
		/** The input is not a planar straight-line graph, for example because edges cross. */
		INVALID_INPUT,
		/** The input needs a feature that surfer2 does not have. */
		NOT_IMPLEMENTED,
		/** Something went wrong inside surfer2. */
		INTERNAL,
		/** The native library ran out of memory. */
		OUT_OF_MEMORY
	}

	private final Reason reason;

	SkeletonException(Reason reason, String message) {
		super(message);
		this.reason = reason;
	}

	public Reason reason() {
		return reason;
	}
}
