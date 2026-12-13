package io.opencelium.core.testsupport.assertion;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;

import io.opencelium.core.testsupport.fixture.ImageFiles.Quadrant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The colours of a decoded image, compared within a tolerance: a JPEG compression, a scaling and a change of the colour
 * space change each colour a little. A colour is near another when each of its 3 channels differs by the tolerance or
 * less.
 */
public final class ImageAssertions {

	/** The largest difference of a channel, 0 to 255, between a shown quadrant and the colour of its quadrant. */
	private static final int QUADRANT_TOLERANCE = 40;

	private ImageAssertions() {
	}

	/**
	 * Asserts which quadrant of a photo of {@link io.opencelium.core.testsupport.fixture.ImageFiles} shows in each
	 * quadrant of the image: the colour at the centre of each shown quadrant is near the colour of the quadrant that
	 * the argument names.
	 *
	 * @param topLeft the quadrant of the photo that shows at the top left of the image
	 */
	public static void assertQuadrants(BufferedImage image, Quadrant topLeft, Quadrant topRight, Quadrant bottomLeft,
			Quadrant bottomRight) {
		int left = image.getWidth() / 4;
		int right = image.getWidth() * 3 / 4;
		int top = image.getHeight() / 4;
		int bottom = image.getHeight() * 3 / 4;
		List<Quadrant> shown = Arrays.asList(quadrantOf(image.getRGB(left, top)), quadrantOf(image.getRGB(right, top)),
				quadrantOf(image.getRGB(left, bottom)), quadrantOf(image.getRGB(right, bottom)));
		assertThat(shown).as("the quadrants of the photo at the top left, top right, bottom left and bottom right")
			.containsExactly(topLeft, topRight, bottomLeft, bottomRight);
	}

	/**
	 * Asserts that the colour of the pixel is near the colour.
	 *
	 * @param rgb       the expected colour, as RGB without alpha
	 * @param tolerance the largest difference of a channel, 0 to 255
	 */
	public static void assertColourNear(BufferedImage image, int x, int y, int rgb, int tolerance) {
		int actual = image.getRGB(x, y) & 0xFFFFFF;
		assertThat(difference(actual, rgb)).as("the largest difference of a channel of the colour %06X at (%d, %d) "
				+ "from the colour %06X", actual, x, y, rgb).isLessThanOrEqualTo(tolerance);
	}

	/** @return the quadrant whose colour is near the colour of the pixel; {@code null} for no quadrant */
	private static Quadrant quadrantOf(int argb) {
		return Arrays.stream(Quadrant.values())
			.filter(quadrant -> difference(argb & 0xFFFFFF, quadrant.rgb()) <= QUADRANT_TOLERANCE)
			.findFirst()
			.orElse(null);
	}

	/** @return the largest difference of the 3 channels of the 2 colours */
	private static int difference(int rgb, int otherRgb) {
		int largest = 0;
		for (int shift = 0; shift <= 16; shift += 8) {
			largest = Math.max(largest, Math.abs((rgb >> shift & 0xff) - (otherRgb >> shift & 0xff)));
		}
		return largest;
	}

}
