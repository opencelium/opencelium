package io.opencelium.core.testsupport;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.jayway.jsonpath.JsonPath;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockPart;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The requests of the invokers for a full-application test with MockMvc: the upload of invoker files as a multipart
 * request, the list of the invokers, also with a query, with the owner and the access level of each item, the read of
 * an invoker by its invoker key, the read of the owner and the ACL entries of an invoker, the change of 1 ACL entry of
 * an invoker, the download of invokers by their invoker keys, the make of an invoker from its JSON form, the change of
 * the full invoker, of 1 operation and of some parts, the delete of 1 invoker or of a list of invokers, and the check
 * of an invoker file.
 */
public final class InvokerRequests {

	public static final String PATH = "/api/invokers";

	public static final String CHECK_PATH = "/api/invokers/check";

	public static final String DOWNLOAD_PATH = "/api/invokers/download";

	public static final String DELETE_PATH = "/api/invokers/delete";

	/**
	 * The name of a file part of an upload when a test gives none. The upload reads each part of the request as a
	 * file, whatever its name, so the name of a part does not select it.
	 */
	public static final String FILE_PART = "files";

	/** The query parameter of an upload that permits a file to replace an invoker of the owner. */
	public static final String REPLACE_QUERY = "replace=true";

	/** The query parameter of a list that asks for each invoker of the tenant, which only the tenant admin gets. */
	public static final String ALL_QUERY = "all=true";

	/** The media type of a JSON merge patch, a body of the change of some parts of an invoker. */
	public static final MediaType MERGE_PATCH_JSON = MediaType.parseMediaType("application/merge-patch+json");

	private InvokerRequests() {
	}

	/** An XML file of an upload in the part {@value #FILE_PART}, with the file name and the text in UTF-8. */
	public static MockPart xmlFile(String fileName, String text) {
		return xmlFile(FILE_PART, fileName, text);
	}

	/** An XML file of an upload in the part with the name, with the file name and the text in UTF-8. */
	public static MockPart xmlFile(String partName, String fileName, String text) {
		return new MockPart(partName, fileName, text.getBytes(StandardCharsets.UTF_8), MediaType.APPLICATION_XML);
	}

	/**
	 * An XML file of an upload in the part {@value #FILE_PART}, with the file name and the bytes, for example the bytes
	 * of a download.
	 */
	public static MockPart xmlFile(String fileName, byte[] content) {
		return new MockPart(FILE_PART, fileName, content, MediaType.APPLICATION_XML);
	}

	/** An upload of the files, in their order, as a multipart request with the session JWT as the bearer token. */
	public static MvcTestResult upload(MockMvcTester mvc, String sessionJwt, MockPart... files) {
		return mvc.post().uri(PATH).multipart().part(files)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/**
	 * An upload of the files as {@link #upload} sends it, with the query parameter {@value #REPLACE_QUERY}: a file
	 * replaces the invoker of the owner with its invoker name.
	 */
	public static MvcTestResult uploadWithReplace(MockMvcTester mvc, String sessionJwt, MockPart... files) {
		return uploadWithQuery(mvc, sessionJwt, REPLACE_QUERY, files);
	}

	/**
	 * An upload of the files as {@link #upload} sends it, with the query, for example {@code replace=false}.
	 *
	 * @param query the query of the URL without the {@code ?}; the values must need no URL escape
	 */
	public static MvcTestResult uploadWithQuery(MockMvcTester mvc, String sessionJwt, String query,
			MockPart... files) {
		return mvc.post().uri(PATH + "?" + query).multipart().part(files)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/** The invoker keys of the items of an upload result, in the order of the items. */
	public static List<String> keysOf(MvcTestResult upload) {
		assertThat(upload).as("the upload").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(upload), "$[*].key");
	}

	/** A list of the invokers of the OpenCelium user, with the session JWT as the bearer token. */
	public static MvcTestResult list(MockMvcTester mvc, String sessionJwt) {
		return mvc.get().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/**
	 * A list of the invokers as {@link #list} sends it, with the query, for example {@value #ALL_QUERY} or
	 * {@code all=false}.
	 *
	 * @param query the query of the URL without the {@code ?}; the values must need no URL escape
	 */
	public static MvcTestResult listWithQuery(MockMvcTester mvc, String sessionJwt, String query) {
		return mvc.get().uri(PATH + "?" + query).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/**
	 * The owner and the access level of each item of a list, by the invoker key of the item. The list must have the
	 * status code 200, and no 2 of its items may have 1 invoker key.
	 */
	public static Map<String, ListedAccess> listedAccessOf(MvcTestResult list) {
		assertThat(list).as("the list").hasStatusOk();
		List<Map<String, Object>> items = JsonPath.read(LoginRequests.bodyOf(list), "$");
		Map<String, ListedAccess> byKey = new LinkedHashMap<>();
		for (Map<String, Object> item : items) {
			Object key = item.get("key");
			ListedAccess earlier = byKey.put((String) key,
					new ListedAccess((String) item.get("owner"), (String) item.get("access")));
			assertThat(earlier).as("an earlier item of the list with the invoker key %s", key).isNull();
		}
		return byKey;
	}

	/**
	 * The fields of a list item that tell who owns the invoker and what the OpenCelium user who lists can do.
	 *
	 * @param owner  the value of the field {@code owner}: the username of the owner
	 * @param access the value of the field {@code access}: the access level of the OpenCelium user who lists
	 */
	public record ListedAccess(String owner, String access) {

	}

	/** A read of the invoker with the invoker key, with the session JWT as the bearer token. */
	public static MvcTestResult read(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.get().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/**
	 * A read of the owner and the ACL entries of the invoker with the invoker key, with the session JWT as the bearer
	 * token.
	 */
	public static MvcTestResult readAccess(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.get().uri(PATH + "/{key}/access", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/**
	 * A change of 1 ACL entry of the invoker with the invoker key: a {@code PUT} request with the text as the JSON body,
	 * also a body that is not the form of a share, with the session JWT as the bearer token and without the header
	 * {@code If-Match}.
	 */
	public static MvcTestResult share(MockMvcTester mvc, String sessionJwt, String key, String body) {
		return share(mvc, sessionJwt, key, null, body);
	}

	/**
	 * A change of 1 ACL entry as {@link #share(MockMvcTester, String, String, String)} sends it, with the header
	 * {@code If-Match}.
	 *
	 * @param ifMatch the value of the header {@code If-Match}, for example {@code "1"} with the quotes; {@code null}
	 *                for a request without the header
	 */
	public static MvcTestResult share(MockMvcTester mvc, String sessionJwt, String key, String ifMatch, String body) {
		MockMvcTester.MockMvcRequestBuilder request = mvc.put().uri(PATH + "/{key}/access", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON)
			.content(body);
		if (ifMatch != null) {
			request.header(HttpHeaders.IF_MATCH, ifMatch);
		}
		return request.exchange();
	}

	/**
	 * The JSON body {@code {"user": ..., "level": ...}} of a share with 1 OpenCelium user; the values must need no JSON
	 * escape.
	 *
	 * @param user  the username or the email of the OpenCelium user
	 * @param level the access level in lower case, or {@code none}
	 */
	public static String shareBody(String user, String level) {
		return "{\"user\": \"" + user + "\", \"level\": \"" + level + "\"}";
	}

	/**
	 * The JSON body {@code {"everyone": true, "level": ...}} of a share with each OpenCelium user of the tenant; the
	 * value must need no JSON escape.
	 *
	 * @param level the access level in lower case, or {@code none}
	 */
	public static String shareWithEveryoneBody(String level) {
		return "{\"everyone\": true, \"level\": \"" + level + "\"}";
	}

	/**
	 * A download of the invokers with the invoker keys, with the body {@code {"keys": [...]}} and the session JWT as the
	 * bearer token. The keys must need no JSON escape.
	 */
	public static MvcTestResult download(MockMvcTester mvc, String sessionJwt, String... keys) {
		String body = Arrays.stream(keys).map(key -> "\"" + key + "\"")
			.collect(Collectors.joining(", ", "{\"keys\": [", "]}"));
		return downloadWithBody(mvc, sessionJwt, body);
	}

	/**
	 * A download of all invokers of the OpenCelium user, with the body {@code {"all": true}} and the session JWT as the
	 * bearer token.
	 */
	public static MvcTestResult downloadAll(MockMvcTester mvc, String sessionJwt) {
		return downloadWithBody(mvc, sessionJwt, "{\"all\": true}");
	}

	/**
	 * A download with the text as the JSON body, also a body that is not 1 of the 2 forms of a download, and the
	 * session JWT as the bearer token.
	 */
	public static MvcTestResult downloadWithBody(MockMvcTester mvc, String sessionJwt, String body) {
		return mvc.post().uri(DOWNLOAD_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	/** A delete of the invoker with the invoker key, with the session JWT as the bearer token. */
	public static MvcTestResult delete(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.delete().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/**
	 * A delete of the invokers with the invoker keys, with the body {@code {"keys": [...]}} and the session JWT as the
	 * bearer token. The keys must need no JSON escape.
	 */
	public static MvcTestResult deleteList(MockMvcTester mvc, String sessionJwt, String... keys) {
		String body = Arrays.stream(keys).map(key -> "\"" + key + "\"")
			.collect(Collectors.joining(", ", "{\"keys\": [", "]}"));
		return deleteWithBody(mvc, sessionJwt, body);
	}

	/**
	 * A delete of a list with the text as the JSON body, also a body that is not the form of a delete, and the session
	 * JWT as the bearer token.
	 */
	public static MvcTestResult deleteWithBody(MockMvcTester mvc, String sessionJwt, String body) {
		return mvc.post().uri(DELETE_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	/**
	 * A change of the full invoker with the invoker key: the body is the JSON form of the invoker with the media type
	 * {@code application/json}, and the session JWT is the bearer token.
	 *
	 * @param ifMatch the value of the header {@code If-Match}, for example {@code "1"} with the quotes; {@code null}
	 *                for a request without the header
	 */
	public static MvcTestResult change(MockMvcTester mvc, String sessionJwt, String key, String ifMatch,
			String body) {
		return change(mvc, sessionJwt, key, ifMatch, MediaType.APPLICATION_JSON, body);
	}

	/**
	 * A change of the full invoker as {@link #change(MockMvcTester, String, String, String, String)} sends it, with
	 * the media type, also a media type that is not JSON.
	 */
	public static MvcTestResult change(MockMvcTester mvc, String sessionJwt, String key, String ifMatch,
			MediaType mediaType, String body) {
		MockMvcTester.MockMvcRequestBuilder request = mvc.put().uri(PATH + "/{key}", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(mediaType)
			.content(body);
		if (ifMatch != null) {
			request.header(HttpHeaders.IF_MATCH, ifMatch);
		}
		return request.exchange();
	}

	/**
	 * A change of 1 operation of the invoker with the invoker key: the path names the operation ID, the body is the JSON
	 * form of 1 operation with the media type {@code application/json}, and the session JWT is the bearer token.
	 *
	 * @param ifMatch the value of the header {@code If-Match}, for example {@code "1"} with the quotes; {@code null}
	 *                for a request without the header
	 */
	public static MvcTestResult changeOperation(MockMvcTester mvc, String sessionJwt, String key, String operationId,
			String ifMatch, String body) {
		return changeOperation(mvc, sessionJwt, key, operationId, ifMatch, MediaType.APPLICATION_JSON, body);
	}

	/**
	 * A change of 1 operation as {@link #changeOperation(MockMvcTester, String, String, String, String, String)} sends
	 * it, with the media type, also a media type that is not JSON.
	 */
	public static MvcTestResult changeOperation(MockMvcTester mvc, String sessionJwt, String key, String operationId,
			String ifMatch, MediaType mediaType, String body) {
		MockMvcTester.MockMvcRequestBuilder request = mvc.put()
			.uri(PATH + "/{key}/operations/{id}", key, operationId)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(mediaType)
			.content(body);
		if (ifMatch != null) {
			request.header(HttpHeaders.IF_MATCH, ifMatch);
		}
		return request.exchange();
	}

	/**
	 * A change of some parts of the invoker with the invoker key: a {@code PATCH} request whose body has the media type
	 * {@code application/merge-patch+json}, with the session JWT as the bearer token.
	 *
	 * @param ifMatch the value of the header {@code If-Match}, for example {@code "1"} with the quotes; {@code null}
	 *                for a request without the header
	 */
	public static MvcTestResult patch(MockMvcTester mvc, String sessionJwt, String key, String ifMatch, String body) {
		return patch(mvc, sessionJwt, key, ifMatch, MERGE_PATCH_JSON, body);
	}

	/**
	 * A change of some parts as {@link #patch(MockMvcTester, String, String, String, String)} sends it, with the media
	 * type, also a media type that is not JSON.
	 */
	public static MvcTestResult patch(MockMvcTester mvc, String sessionJwt, String key, String ifMatch,
			MediaType mediaType, String body) {
		MockMvcTester.MockMvcRequestBuilder request = mvc.patch().uri(PATH + "/{key}", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(mediaType)
			.content(body);
		if (ifMatch != null) {
			request.header(HttpHeaders.IF_MATCH, ifMatch);
		}
		return request.exchange();
	}

	/**
	 * A make of an invoker: a {@code POST} request to {@value #PATH} with the JSON form of the invoker as the body, the
	 * media type {@code application/json}, and the session JWT as the bearer token.
	 */
	public static MvcTestResult make(MockMvcTester mvc, String sessionJwt, String body) {
		return make(mvc, sessionJwt, MediaType.APPLICATION_JSON, body.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * A make of an invoker as {@link #make(MockMvcTester, String, String)} sends it, with the media type, also a media
	 * type that is not JSON, and the body as bytes.
	 */
	public static MvcTestResult make(MockMvcTester mvc, String sessionJwt, MediaType mediaType, byte[] body) {
		return mvc.post().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(mediaType).content(body).exchange();
	}

	/** A check of the invoker file, with the session JWT as the bearer token. */
	public static MvcTestResult check(MockMvcTester mvc, String sessionJwt, String file) {
		return mvc.post().uri(CHECK_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_XML).content(file.getBytes(StandardCharsets.UTF_8)).exchange();
	}

}
