package io.opencelium.buildrules;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;

/** Breaks the rule "each request header by its name": the argument holds all headers of the request. */
class AllHeadersSample {

	@GetMapping("/sample")
	void read(@RequestHeader HttpHeaders headers) {
	}

}
