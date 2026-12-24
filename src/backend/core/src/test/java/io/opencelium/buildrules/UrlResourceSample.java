package io.opencelium.buildrules;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;

import org.springframework.core.io.UrlResource;

/** Breaks the rule for the HTTP clients: the resource opens its URL. */
class UrlResourceSample {

	InputStream read(URI address) throws IOException {
		return new UrlResource(address).getInputStream();
	}

}
