package io.opencelium.core.testsupport;

import com.jayway.jsonpath.JsonPath;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The requests of the icon endpoint for a full-application test with MockMvc: the set of an icon with the image as
 * the body, the read and the removal, each for a kind and the ID of a subject, with the session JWT as the bearer
 * token.
 */
public final class IconRequests {

	public static final String PATH = "/api/icons";

	/** The kind of the OpenCelium users. */
	public static final String USERS = "users";

	/** The kind of the invokers, whose ID in the path is the invoker key. */
	public static final String INVOKERS = "invokers";

	/** The ID in the path that names the OpenCelium user who sends the request. */
	public static final String ME = "me";

	private IconRequests() {
	}

	/** @return the path of the icon of the subject */
	public static String path(String kind, String id) {
		return PATH + "/" + kind + "/" + id;
	}

	/** A set of the icon with the body and the media type in the header {@code Content-Type}. */
	public static MvcTestResult put(MockMvcTester mvc, String sessionJwt, String kind, String id, String mediaType,
			byte[] body) {
		return mvc.put().uri(path(kind, id)).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(mediaType).content(body).exchange();
	}

	/** A set of the icon with the body and without the header {@code Content-Type}. */
	public static MvcTestResult putWithoutMediaType(MockMvcTester mvc, String sessionJwt, String kind, String id,
			byte[] body) {
		return mvc.put().uri(path(kind, id)).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).content(body)
			.exchange();
	}

	/** A set of the icon with a PNG body and the media type {@code image/png}. */
	public static MvcTestResult putPng(MockMvcTester mvc, String sessionJwt, String kind, String id, byte[] png) {
		return put(mvc, sessionJwt, kind, id, MediaType.IMAGE_PNG_VALUE, png);
	}

	/** A read of the icon. */
	public static MvcTestResult get(MockMvcTester mvc, String sessionJwt, String kind, String id) {
		return mvc.get().uri(path(kind, id)).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/** A removal of the icon. */
	public static MvcTestResult delete(MockMvcTester mvc, String sessionJwt, String kind, String id) {
		return mvc.delete().uri(path(kind, id)).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/** The value of the field {@code icon} in the response of a set: the fingerprint of the kept PNG. */
	public static String fingerprintOf(MvcTestResult put) {
		assertThat(put).as("a response with the field icon").bodyJson().hasPath("$.icon");
		Object icon = JsonPath.read(LoginRequests.bodyOf(put), "$.icon");
		assertThat(icon).as("the field icon").isInstanceOf(String.class);
		return (String) icon;
	}

	/**
	 * Sets the icon of the current OpenCelium user with a PNG body, as {@code me}.
	 *
	 * @return the fingerprint of the response
	 */
	public static String setMyIcon(MockMvcTester mvc, String sessionJwt, byte[] png) {
		MvcTestResult put = putPng(mvc, sessionJwt, USERS, ME, png);
		assertThat(put).as("the set of the own icon").hasStatusOk();
		return fingerprintOf(put);
	}

	/**
	 * Sets the icon of the invoker with the invoker key with a PNG body.
	 *
	 * @return the fingerprint of the response
	 */
	public static String setInvokerIcon(MockMvcTester mvc, String sessionJwt, String key, byte[] png) {
		MvcTestResult put = putPng(mvc, sessionJwt, INVOKERS, key, png);
		assertThat(put).as("the set of the icon of the invoker").hasStatusOk();
		return fingerprintOf(put);
	}

}
