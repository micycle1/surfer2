package com.github.micycle1.surfer2;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.w3c.dom.Element;

/** Checks the geometry of the skeletons of the sample files of surfer2. */
class SampleFilesTest {

	private static final Path DIRECTORY = Path.of("..", "test-data");

	static List<String> files() throws IOException {
		try (Stream<Path> files = Files.walk(DIRECTORY)) {
			return files.map(f -> DIRECTORY.relativize(f).toString())
					.filter(f -> f.endsWith(".graphml"))
					/* By far the slowest one. */
					.filter(f -> !f.contains("srpg_octo_mc0007776"))
					.sorted().toList();
		}
	}

	private static List<Element> elements(Element parent, String name) {
		final var nodes = parent.getElementsByTagName(name);
		return Stream.iterate(0, i -> i < nodes.getLength(), i -> i + 1).map(i -> (Element) nodes.item(i)).toList();
	}

	private static double data(Element element, String key, double defaultValue) {
		return elements(element, "data").stream()
				.filter(d -> d.getAttribute("key").equals(key) && !d.getTextContent().isBlank())
				.mapToDouble(d -> Double.parseDouble(d.getTextContent().strip()))
				.findFirst().orElse(defaultValue);
	}

	/** Short enough for something to be left, and unlikely to be exactly when something happens. */
	private static double offsetTime(double[] vertices) {
		final double extent = Arrays.stream(vertices).max().getAsDouble() - Arrays.stream(vertices).min().getAsDouble();
		return extent * 0.0123456789;
	}

	@ParameterizedTest
	@MethodSource("files")
	void facesAreAtTheRightDistance(String file) throws Exception {
		final Element graph = DocumentBuilderFactory.newInstance().newDocumentBuilder()
				.parse(DIRECTORY.resolve(file).toFile()).getDocumentElement();
		final List<Element> nodes = elements(graph, "node");
		final Map<String, Integer> index = new HashMap<>();
		final double[] vertices = new double[2 * nodes.size()];
		for (Element node : nodes) {
			final int i = index.size();
			index.put(node.getAttribute("id"), i);
			vertices[2 * i] = data(node, "x", Double.NaN);
			vertices[2 * i + 1] = data(node, "y", Double.NaN);
		}
		final List<Element> edgeElements = elements(graph, "edge");
		final int[] edges = edgeElements.stream()
				.flatMap(e -> Stream.of(e.getAttribute("source"), e.getAttribute("target"))).mapToInt(index::get).toArray();
		final double[] weights = edgeElements.stream().mapToDouble(e -> data(e, "w", 1)).toArray();

		final StraightSkeleton s = StraightSkeleton.ofGraph(vertices, edges).weights(weights)
				.offsets(offsetTime(vertices)).compute();

		StraightSkeletonTest.assertDistances(s, vertices, edges, weights);
		final int[] facesPerEdge = new int[weights.length];
		for (int f = 0; f < s.faceCount(); f++) {
			if (s.faceEdge(f) != StraightSkeleton.NO_EDGE) {
				facesPerEdge[s.faceEdge(f)]++;
			}
		}
		final int[] two = new int[weights.length];
		Arrays.fill(two, 2);
		assertArrayEquals(two, facesPerEdge);

		/* All offset curves must be closed, so they are the same as the boundary of what they enclose. */
		final GeometryFactory factory = new GeometryFactory();
		final double length = JtsSkeleton.offsetLines(s, 0, factory).getLength();
		assertTrue(length > 0);
		final Geometry area = JtsSkeleton.offsetArea(s, 0, factory);
		assertTrue(area.isValid());
		assertEquals(length, area.getLength(), 1e-9 * length);
	}
}
