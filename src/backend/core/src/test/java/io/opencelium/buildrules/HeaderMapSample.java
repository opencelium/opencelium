package io.opencelium.buildrules;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;

/** Breaks the rule "each request header by its name": the map holds all headers of the request. */
class HeaderMapSample {

	@GetMapping("/sample")
	void read(@RequestHeader Map<String, String> headers) {
	}

}
