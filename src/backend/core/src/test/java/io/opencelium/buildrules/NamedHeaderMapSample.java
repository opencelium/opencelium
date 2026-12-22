package io.opencelium.buildrules;

import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;

/**
 * Breaks the rule "each request header by its name": Spring gives a map all headers of the request, also when the
 * annotation has a name.
 */
class NamedHeaderMapSample {

	@GetMapping("/sample")
	void read(@RequestHeader(HttpHeaders.IF_MATCH) Map<String, String> headers) {
	}

}
