package io.opencelium.core.testsupport;

import java.nio.charset.StandardCharsets;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** The requests of the workflows for a full-application test with MockMvc: the check of a workflow without a save. */
public final class WorkflowRequests {

	public static final String PATH = "/api/workflows";

	public static final String CHECK_PATH = PATH + "/check";

	private WorkflowRequests() {
	}

	/**
	 * A check of a workflow: a {@code POST} request to {@value #CHECK_PATH} with the text as the body, the media type
	 * {@code application/json}, and the session JWT as the bearer token.
	 */
	public static MvcTestResult check(MockMvcTester mvc, String sessionJwt, String body) {
		return check(mvc, sessionJwt, body.getBytes(StandardCharsets.UTF_8));
	}

	/** A check of a workflow as {@link #check(MockMvcTester, String, String)} sends it, with the body as bytes. */
	public static MvcTestResult check(MockMvcTester mvc, String sessionJwt, byte[] body) {
		return mvc.post().uri(CHECK_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

}
