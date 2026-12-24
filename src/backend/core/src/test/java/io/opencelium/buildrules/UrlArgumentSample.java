package io.opencelium.buildrules;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;

import javax.imageio.ImageIO;

/** Breaks the rule for the HTTP clients: a library opens the URL that it gets. */
class UrlArgumentSample {

	BufferedImage read(URI address) throws IOException {
		return ImageIO.read(address.toURL());
	}

}
