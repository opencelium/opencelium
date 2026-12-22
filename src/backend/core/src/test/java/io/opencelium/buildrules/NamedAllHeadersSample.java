package io.opencelium.buildrules;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;

/**
 * Breaks the rule "each request header by its name": Spring gives this type all headers of the request, also when the
 * annotation has a name.
 */
class NamedAllHeadersSample {

	@GetMapping("/sample")
	void read(@RequestHeader(name = HttpHeaders.IF_MATCH) HttpHeaders headers) {
	}

}
