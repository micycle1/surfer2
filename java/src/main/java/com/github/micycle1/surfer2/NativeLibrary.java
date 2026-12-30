package com.github.micycle1.surfer2;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.foreign.Arena;
import java.lang.foreign.SymbolLookup;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

/** Finds the native library for this platform and loads it. */
final class NativeLibrary {

	/** System property with the path of a library to use instead of a bundled one. */
	static final String PATH_PROPERTY = "surfer2.library.path";

	private static final String TEMP_PREFIX = "surfer2-";

	private NativeLibrary() {
	}

	static SymbolLookup load() {
		final String path = System.getProperty(PATH_PROPERTY);
		if (path != null) {
			return SymbolLookup.libraryLookup(Path.of(path).toAbsolutePath(), Arena.global());
		}

		final String os = os();
		final String file = os.equals("windows") ? "libsurfer_c.dll" : "libsurfer_c.so";
		final String resource = "natives/" + os + "-" + arch() + "/" + file;
		try (InputStream in = NativeLibrary.class.getResourceAsStream(resource)) {
			if (in == null) {
				throw new UnsatisfiedLinkError("surfer2 has no native library for this platform (" + resource
						+ " is not in the jar). Build one, and set the system property " + PATH_PROPERTY + " to its path.");
			}
			return extractAndLoad(in, file, os.equals("windows"));
		} catch (IOException e) {
			throw new UncheckedIOException("Cannot extract the native library of surfer2", e);
		}
	}

	private static SymbolLookup extractAndLoad(InputStream in, String file, boolean windows) throws IOException {
		if (windows) {
			deleteLeftovers();
		}
		/* A new directory that only this user can write to, so nobody can swap the library. */
		final Path directory = Files.createTempDirectory(TEMP_PREFIX);
		final Path library = directory.resolve(file);
		try {
			Files.copy(in, library);
			return SymbolLookup.libraryLookup(library, Arena.global());
		} finally {
			/* Windows does not delete files that are in use; a later run will do it. */
			delete(directory, library);
		}
	}

	private static void deleteLeftovers() {
		/* Young ones may belong to a process that has not loaded its library yet. */
		final Instant limit = Instant.now().minus(Duration.ofDays(1));
		final Path temp = Path.of(System.getProperty("java.io.tmpdir"));
		try (DirectoryStream<Path> directories = Files.newDirectoryStream(temp, TEMP_PREFIX + "*")) {
			for (Path directory : directories) {
				final Path library = directory.resolve("libsurfer_c.dll");
				if (Files.isRegularFile(library) && Files.getLastModifiedTime(library).toInstant().isBefore(limit)) {
					delete(directory, library);
				}
			}
		} catch (IOException | RuntimeException e) {
			/* Tidying up is optional. */
		}
	}

	private static void delete(Path directory, Path library) {
		try {
			Files.deleteIfExists(library);
			Files.deleteIfExists(directory);
		} catch (IOException e) {
			/* Still in use. */
		}
	}

	private static String os() {
		final String name = System.getProperty("os.name").toLowerCase(Locale.ROOT);
		if (name.startsWith("windows")) {
			return "windows";
		}
		return name.replaceAll("[^a-z0-9]", "");
	}

	private static String arch() {
		final String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
		return switch (arch) {
			case "amd64", "x86_64" -> "x86_64";
			case "aarch64", "arm64" -> "aarch64";
			default -> arch;
		};
	}
}
