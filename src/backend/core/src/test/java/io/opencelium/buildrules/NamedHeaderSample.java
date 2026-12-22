package io.opencelium.buildrules;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;

/** Keeps the rule "each request header by its name", also with a helper method that reads the headers of a response. */
class NamedHeaderSample {

	@GetMapping("/sample")
	void read(@RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@RequestHeader(HttpHeaders.CONTENT_TYPE) String contentType) {
	}

	static String entityTagOf(ResponseEntity<String> response) {
		return response.getHeaders().getETag();
	}

}
