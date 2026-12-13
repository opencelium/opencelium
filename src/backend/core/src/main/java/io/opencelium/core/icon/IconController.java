package io.opencelium.core.icon;

import java.io.ByteArrayInputStream;
import java.io.IOException;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.config.ApiPath;

/**
 * The icon endpoint: {@code PUT}, {@code GET} and {@code DELETE} at {@code /api/icons/{kind}/{id}}. Each method makes 1
 * call of {@link IconService}, which holds the rules, and changes the result into a response. A session JWT is
 * sufficient, and the access rule of the kind decides the rest. The user ID of the sender is the name of the login, so
 * this feature uses no type of the authentication.
 * <p>
 * The set has no message converter and no media type of its own: the method reads the media type, the length and the
 * stream of the request itself, and the service reads the stream only after it examined the access. A kind that is
 * unknown, a subject that does not exist, a subject without access and a subject without an icon get the same error
 * {@code icon-not-found}, with the status code 404. A refused permission leaves the methods as an exception, and the
 * access-denied handler of the security chain answers it with the status code 403.
 * <p>
 * The read gives the PNG with the media type {@code image/png} and the fingerprint as a strong entity tag, so a client
 * that holds the fingerprint reads the icon with a conditional request. The response has no header {@code Cache-Control}
 * of its own, so the headers of Spring Security stay and a shared cache keeps no picture of a person.
 */
@RestController
final class IconController {

	private static final String PATH = ApiPath.PREFIX + "/icons/{kind}/{id}";

	/**
	 * The text form of the body of a read. Spring writes the text form of a response body to the log, at the level TRACE
	 * without a cut, and the text form of an array is its bytes as numbers. The text form of an
	 * {@link InputStreamResource} is its description. It is no {@code ByteArrayResource}, because Spring answers a
	 * request with the header {@code Range} with a part of that type.
	 */
	private static final String PNG_DESCRIPTION = "icon";

	private final IconService icons;

	IconController(IconService icons) {
		this.icons = icons;
	}

	/**
	 * The response to a set has the status code 200 and the body {@code {"icon": "<fingerprint>"}}. An upload that core
	 * refuses gets the error of the refusal and keeps nothing. An upload that waits too long for a free place to decode
	 * it gets the status code 503, and the old icon stays.
	 *
	 * @throws IOException when the servlet container gives no stream of the body
	 */
	@PutMapping(PATH)
	ResponseEntity<?> set(Authentication login, @PathVariable String kind, @PathVariable String id,
			HttpServletRequest request) throws IOException {
		IconUpload upload = new IconUpload(request.getContentType(), request.getContentLengthLong(),
				request.getInputStream());
		return switch (icons.set(login.getName(), kind, id, upload)) {
			case SetResult.Stored stored -> ResponseEntity.ok(new IconResponse(stored.fingerprint()));
			case SetResult.NoSubject noSubject -> IconError.ICON_NOT_FOUND.response();
			case SetResult.TooLarge tooLarge -> IconError.ICON_TOO_LARGE.response();
			case SetResult.NotSupported notSupported -> IconError.UNSUPPORTED_ICON.response();
			case SetResult.Busy busy -> IconError.ICONS_BUSY.response();
		};
	}

	@GetMapping(PATH)
	ResponseEntity<?> read(Authentication login, @PathVariable String kind, @PathVariable String id) {
		return icons.read(login.getName(), kind, id)
			.<ResponseEntity<?>>map(IconController::png)
			.orElseGet(IconError.ICON_NOT_FOUND::response);
	}

	/** The response has the status code 204 and no body, also for a subject without an icon. */
	@DeleteMapping(PATH)
	ResponseEntity<?> remove(Authentication login, @PathVariable String kind, @PathVariable String id) {
		return icons.remove(login.getName(), kind, id) ? ResponseEntity.noContent().build()
				: IconError.ICON_NOT_FOUND.response();
	}

	private static ResponseEntity<InputStreamResource> png(CleanCopy.Png icon) {
		byte[] png = icon.bytes();
		return ResponseEntity.ok()
			.eTag(strongEntityTag(icon.fingerprint()))
			.contentType(MediaType.IMAGE_PNG)
			.contentLength(png.length)
			.body(new InputStreamResource(new ByteArrayInputStream(png), PNG_DESCRIPTION));
	}

	/** Spring keeps a value that starts and ends with a quote as it is, so the header gets exactly this text. */
	private static String strongEntityTag(String fingerprint) {
		return "\"" + fingerprint + "\"";
	}

	/**
	 * The body of the response to a set.
	 *
	 * @param icon the fingerprint of the kept PNG
	 */
	record IconResponse(String icon) {

	}

}
