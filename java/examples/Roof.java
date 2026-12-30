import com.github.micycle1.surfer2.StraightSkeleton;

/**
 * Prints the roof of an L-shaped house as a Wavefront OBJ file. Run it with
 * {@code java --enable-native-access=ALL-UNNAMED -cp target/surfer2.jar examples/Roof.java}
 */
public class Roof {
	public static void main(String[] args) {
		final double[] house = { 0, 0, 10, 0, 10, 4, 4, 4, 4, 9, 0, 9 };
		final StraightSkeleton skeleton = StraightSkeleton.ofPolygon(house).compute();
		for (int v = 0; v < skeleton.vertexCount(); v++) {
			System.out.println("v " + skeleton.x(v) + " " + skeleton.y(v) + " " + skeleton.time(v));
		}
		for (int f = 0; f < skeleton.faceCount(); f++) {
			final StringBuilder line = new StringBuilder("f");
			for (int v : skeleton.face(f)) {
				line.append(' ').append(v + 1);
			}
			System.out.println(line);
		}
	}
}
