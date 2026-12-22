package io.opencelium.buildrules;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;

/** Breaks the rule "each request header by its name": the header holds each cookie, also one with a credential. */
class CookieHeaderSample {

	@GetMapping("/sample")
	void read(@RequestHeader(name = HttpHeaders.COOKIE) String cookies) {
	}

}
