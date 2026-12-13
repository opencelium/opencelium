package io.opencelium.core.testsupport;

import java.util.List;

import org.json.JSONException;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The steps of a full-application test of the changes of an invoker with MockMvc: the upload of an invoker, the read of
 * its JSON form with its header {@code ETag}, a JSON form with a changed part, a JSON form with or without the field
 * {@code icon} of a read, and the assertion that a refused change kept nothing.
 */
public final class InvokerChanges {

	/**
	 * The field of the read of an invoker with the fingerprint of its icon, or {@code null} without an icon. The JSON
	 * form of a change response has no such field, and a change does not use it.
	 */
	public static final String ICON_FIELD = "icon";

	/** Reads each number as a decimal, so that a changed JSON form keeps each digit of the read. */
	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private InvokerChanges() {
	}

	/** Uploads the example file, with the invoker name {@code Example Desk}, and gives its invoker key. */
	public static String uploadExample(MockMvcTester mvc, LoggedInUser owner) {
		return upload(mvc, owner, "desk.xml", InvokerFiles.example());
	}

	/** Uploads 1 invoker file for the owner, which must give 1 invoker, and gives its invoker key. */
	public static String upload(MockMvcTester mvc, LoggedInUser owner, String fileName, String file) {
		List<String> keys = InvokerRequests.keysOf(
				InvokerRequests.upload(mvc, owner.sessionJwt(), InvokerRequests.xmlFile(fileName, file)));
		assertThat(keys).as("the invoker keys of the upload").hasSize(1);
		return keys.get(0);
	}

	/** The read of the invoker by the OpenCelium user, which must succeed with 1 header {@code ETag}. */
	public static Read read(MockMvcTester mvc, LoggedInUser user, String key) {
		MvcTestResult read = InvokerRequests.read(mvc, user.sessionJwt(), key);
		assertThat(read).as("the read of the invoker").hasStatusOk();
		List<String> etags = read.getResponse().getHeaders(HttpHeaders.ETAG);
		assertThat(etags).as("the header ETag of the read").hasSize(1);
		return new Read(LoginRequests.bodyOf(read), etags.get(0));
	}

	/** The next read gives the same JSON form and the same revision number as the read before. */
	public static void assertUnchanged(MockMvcTester mvc, LoggedInUser owner, String key, Read before)
			throws JSONException {
		Read after = read(mvc, owner, key);
		assertThat(after.etag()).as("the header ETag of the unchanged invoker").isEqualTo(before.etag());
		JSONAssert.assertEquals(before.body(), after.body(), JSONCompareMode.STRICT);
	}

	/** @return the JSON form with the description; the other fields stay as they are */
	public static String withDescription(String jsonForm, String description) {
		ObjectNode changed = jsonOf(jsonForm);
		changed.put("description", description);
		return changed.toString();
	}

	/**
	 * @param fingerprint the fingerprint of the icon of the invoker, or {@code null} for an invoker without an icon
	 * @return the JSON form with the field {@code icon} of the read of an invoker; the other fields stay as they are
	 */
	public static String withIcon(String jsonForm, String fingerprint) {
		ObjectNode changed = jsonOf(jsonForm);
		if (fingerprint == null) {
			changed.putNull(ICON_FIELD);
		}
		else {
			changed.put(ICON_FIELD, fingerprint);
		}
		return changed.toString();
	}

	/**
	 * @return the JSON form without the field {@code icon}: the form of the response to a change, which gives no icon;
	 *         the other fields stay as they are
	 */
	public static String withoutIcon(String jsonForm) {
		ObjectNode changed = jsonOf(jsonForm);
		changed.remove(ICON_FIELD);
		return changed.toString();
	}

	/** @return the JSON form as a tree that a test can change, with each number as its exact decimal */
	public static ObjectNode jsonOf(String jsonForm) {
		return (ObjectNode) JSON.readTree(jsonForm);
	}

	/**
	 * A read of an invoker.
	 *
	 * @param body the JSON form of the read
	 * @param etag the value of the header {@code ETag}, for example {@code "1"} with the quotes
	 */
	public record Read(String body, String etag) {

	}

}
