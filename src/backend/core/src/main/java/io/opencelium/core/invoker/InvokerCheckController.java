package io.opencelium.core.invoker;

import java.io.IOException;
import java.io.InputStream;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.config.ApiPath;

/**
 * The check endpoint of an invoker file. The body of the request is the file, with the media type
 * {@code application/xml} or {@code text/xml}, and the response is the check result. A session JWT is sufficient.
 */
@RestController
class InvokerCheckController {

	static final String PATH = ApiPath.PREFIX + "/invokers/check";

	/**
	 * @param headers the headers of the request: the media type and the length of the body
	 * @param body    the body of the request, the invoker file
	 */
	@PostMapping(PATH)
	public ResponseEntity<?> check(@RequestHeader HttpHeaders headers, InputStream body) throws IOException {
		throw new UnsupportedOperationException();
	}

}
