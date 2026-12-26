package io.opencelium.core.icon.store;

import java.io.ByteArrayInputStream;
import java.io.IOException;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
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
import io.opencelium.core.icon.image.CleanCopy;
import io.opencelium.core.icon.image.IconImages;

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
 * access-denied handler of the security chain answers it with the status code 403. A sender that was deleted after its
 * login and that changes the icon of an OpenCelium user also leaves the methods as an exception, and the security chain
 * answers it as a request without a valid token, with the status code 401.
 * <p>
 * The read gives the PNG with the media type {@code image/png} and the fingerprint as a strong entity tag, so a client
 * that holds the fingerprint reads the icon with a conditional request. The response has no header {@code Cache-Control}
 * of its own, so the headers of Spring Security stay and a shared cache keeps no picture of a person.
 */
@RestController
@Tag(name = "Icons", description = "The icon of a subject, for example of an OpenCelium user or of an invoker. Each"
		+ " OpenCelium user reads the icon of each other user, and only the user itself changes its icon. An invoker"
		+ " icon needs the access level view to read and edit to change.")
final class IconController {

	private static final String PATH = ApiPath.PREFIX + "/icons/{kind}/{id}";

	/**
	 * The text form of the body of a read. Spring writes the text form of a response body to the log, at the level TRACE
	 * without a cut, and the text form of an array is its bytes as numbers. The text form of an
	 * {@link InputStreamResource} is its description. It is no {@code ByteArrayResource}, because Spring answers a
	 * request with the header {@code Range} with a part of that type.
	 */
	private static final String PNG_DESCRIPTION = "icon";

	private static final String DELETED_SENDER = " A sender that was deleted after its login and that changes the icon of"
			+ " an OpenCelium user gets the answer to a request without a valid token.";

	private final IconService icons;

	IconController(IconService icons) {
		this.icons = icons;
	}

	/**
	 * The response to a set has the status code 200 and the body {@code {"icon": "<fingerprint>"}}. An upload that core
	 * refuses gets the error of the refusal and keeps nothing. An upload that waits too long for another upload of the
	 * same OpenCelium user or for a free place to decode it gets the status code 503, and the old icon stays.
	 *
	 * @throws IOException when the servlet container gives no stream of the body
	 */
	@PutMapping(PATH)
	@Operation(summary = "Set the icon of a subject",
			description = "The body is a PNG or a JPEG image. Core keeps a clean PNG copy of it, without the metadata"
					+ " of the file, and gives its fingerprint. An upload that core refuses keeps nothing, and the old"
					+ " icon stays." + DELETED_SENDER,
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The image, with at most " + IconService.MAX_UPLOAD_BYTES + " bytes and a width and a"
							+ " height of at most " + IconImages.MAX_UPLOAD_PIXELS + " pixels.",
					content = { @Content(mediaType = MediaType.IMAGE_PNG_VALUE,
							schema = @Schema(type = "string", format = "binary", description = "A PNG image.")),
							@Content(mediaType = MediaType.IMAGE_JPEG_VALUE,
									schema = @Schema(type = "string", format = "binary",
											description = "A JPEG image.")) }))
	@ApiResponse(responseCode = "200", description = "Core keeps the icon.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = IconResponse.class)))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user reads the subject but cannot"
			+ " change its icon, for example the icon of another OpenCelium user, or an invoker with an access level"
			+ " below edit.")
	@ApiResponse(responseCode = "404", description = "icon-not-found: the kind is unknown, the subject does not exist,"
			+ " or the OpenCelium user has no access to the subject.")
	@ApiResponse(responseCode = "413", description = "icon-too-large: the body has more than "
			+ IconService.MAX_UPLOAD_BYTES + " bytes, or the width or the height of the image is above "
			+ IconImages.MAX_UPLOAD_PIXELS + " pixels.")
	@ApiResponse(responseCode = "415", description = "unsupported-icon: the media type is not image/png or image/jpeg,"
			+ " or the content is not a PNG or a JPEG that core reads, for example a damaged image, a JPEG with CMYK"
			+ " colours or a JPEG with more than " + IconImages.MAX_JPEG_SCANS + " scans. unsupported-media-type: the"
			+ " body is a multipart body.")
	@ApiResponse(responseCode = "503", description = "icons-busy: core is busy with other uploads and did not read this"
			+ " upload in time. The old icon stays. The same upload can succeed later.")
	ResponseEntity<?> set(Authentication login,
			@Parameter(description = "The kind of the subject: users or invokers.") @PathVariable String kind,
			@Parameter(description = "The ID of the subject: the user ID, or me for the sender, for users; the"
					+ " invoker key for invokers.") @PathVariable String id,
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
	@Operation(summary = "Read the icon of a subject",
			description = "Gives the icon as a PNG, with its fingerprint as a strong entity tag in the header ETag. A"
					+ " request with the header If-None-Match and the fingerprint gets 304 when the icon did not"
					+ " change.")
	@ApiResponse(responseCode = "200", description = "The icon.",
			content = @Content(mediaType = MediaType.IMAGE_PNG_VALUE,
					schema = @Schema(type = "string", format = "binary", description = "The PNG of the icon.")))
	@ApiResponse(responseCode = "304", description = "The icon has the fingerprint of the header If-None-Match.")
	@ApiResponse(responseCode = "404", description = "icon-not-found: the kind is unknown, the subject does not exist,"
			+ " the OpenCelium user has no access to the subject, or the subject has no icon.")
	ResponseEntity<?> read(Authentication login,
			@Parameter(description = "The kind of the subject: users or invokers.") @PathVariable String kind,
			@Parameter(description = "The ID of the subject: the user ID, or me for the sender, for users; the"
					+ " invoker key for invokers.") @PathVariable String id) {
		return icons.read(login.getName(), kind, id)
			.<ResponseEntity<?>>map(IconController::png)
			.orElseGet(IconError.ICON_NOT_FOUND::response);
	}

	/** The response has the status code 204 and no body, also for a subject without an icon. */
	@DeleteMapping(PATH)
	@Operation(summary = "Remove the icon of a subject",
			description = "Removes the icon, so that the subject has none. The removal of an icon that does not exist"
					+ " is no error." + DELETED_SENDER)
	@ApiResponse(responseCode = "204", description = "The subject has no icon, also when it had none before.")
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user reads the subject but cannot"
			+ " change its icon, for example the icon of another OpenCelium user, or an invoker with an access level"
			+ " below edit.")
	@ApiResponse(responseCode = "404", description = "icon-not-found: the kind is unknown, the subject does not exist,"
			+ " the OpenCelium user has no access to the subject.")
	ResponseEntity<?> remove(Authentication login,
			@Parameter(description = "The kind of the subject: users or invokers.") @PathVariable String kind,
			@Parameter(description = "The ID of the subject: the user ID, or me for the sender, for users; the"
					+ " invoker key for invokers.") @PathVariable String id) {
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
	@Schema(description = "The kept icon.")
	record IconResponse(
			@Schema(description = "The fingerprint of the kept PNG, which a read gives as its entity tag.") String icon) {

	}

}
