package io.opencelium.core.icon.store;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import io.opencelium.core.icon.image.IconImages;

/**
 * The error responses of the icon endpoint. Each has the problem-details form of RFC 9457 with the extra field
 * {@value #CODE_FIELD}: the HTTP client reads the code, not the text. The text of an error is fixed, so a response
 * never repeats a value of the request. The refusal of a permission is no error of this enum: the access-denied handler
 * of the security chain writes it.
 */
enum IconError {

	/**
	 * The kind is unknown, the subject does not exist in the current tenant, the OpenCelium user has no access to the
	 * subject, or the subject has no icon. The 4 cases give 1 response, so that it does not show that a subject exists.
	 */
	ICON_NOT_FOUND(HttpStatus.NOT_FOUND, "icon-not-found", "The subject has no icon for this OpenCelium user."),

	/**
	 * The body has more than {@value IconService#MAX_UPLOAD_BYTES} bytes, or the width or the height of the image is
	 * above {@value IconImages#MAX_UPLOAD_PIXELS} pixels.
	 */
	ICON_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "icon-too-large",
			"The upload has at most " + IconService.MAX_UPLOAD_BYTES + " bytes, and its width and its height are at most "
					+ IconImages.MAX_UPLOAD_PIXELS + " pixels."),

	/**
	 * The media type is no PNG and no JPEG, or the content is no PNG and no JPEG that core reads: a GIF, an SVG or a WebP
	 * file, a damaged image, a JPEG with CMYK colours and a JPEG with more than {@value IconImages#MAX_JPEG_SCANS}
	 * scans.
	 */
	UNSUPPORTED_ICON(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-icon",
			"The upload is a PNG or a JPEG image with the media type image/png or image/jpeg. A damaged image, a JPEG"
					+ " with CMYK colours and a JPEG with more than " + IconImages.MAX_JPEG_SCANS
					+ " scans are not supported."),

	/**
	 * Core reads 1 upload at a time for each OpenCelium user and decodes only a limited number of uploads at the same
	 * time, and the upload got no place for one of them in time. The icon stays as it was, and the same upload can
	 * succeed later.
	 */
	ICONS_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "icons-busy",
			"Core is busy with other uploads and did not read this upload in time. The icon stays as it was. Try again"
					+ " later.");

	static final String CODE_FIELD = "code";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	IconError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	/** The response with a new problem detail: a problem detail is mutable, so no response shares one. */
	ResponseEntity<ProblemDetail> response() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return ResponseEntity.status(status).body(problem);
	}

}
