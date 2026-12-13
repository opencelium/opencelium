package io.opencelium.core.icon;

import java.io.IOException;
import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.core.config.LimitedBody;

/**
 * The icons of the subjects of the current tenant: the set, the read and the removal of the icon of 1 subject for an
 * OpenCelium user, and the read of the fingerprint of an icon for the feature of a subject. The feature of the kind of
 * a subject gives the access rule ({@link IconAccess}), and this service asks it before it reads 1 byte of an upload:
 * a request without access gets the same answer whatever its body is. The access rule can refuse a request with an
 * access-denied exception, which leaves the service as it is.
 * <p>
 * The set keeps only the clean copy that {@link IconImages} makes, as 1 document for each subject. A refused upload
 * keeps nothing, so the old icon stays. The operations that an endpoint calls name the kind by its path segment, and an
 * unknown kind gives the same result as a subject without access.
 */
@Service
public final class IconService {

	/** The largest upload in bytes: 5 MB. */
	static final int MAX_UPLOAD_BYTES = 5_242_880;

	private final IconKinds kinds;

	private final IconImages images;

	private final IconRepository icons;

	IconService(IconKinds kinds, IconImages images, IconRepository icons) {
		this.kinds = kinds;
		this.images = images;
		this.icons = icons;
	}

	/**
	 * Sets the icon of a subject. The order of the checks is the order of the results: the access, the size of the body,
	 * the media type and the content. An upload that passes them waits for a place to decode, and the result is busy when
	 * it gets none in time.
	 * <p>
	 * A body that the limit refuses is too large. A read that fails for another reason, for example because the HTTP
	 * client closed the connection, gives the same result: the limit is the only refusal that has a client left to read
	 * the answer.
	 *
	 * @param userId the ID of the OpenCelium user who sends the request
	 * @param kind   the name of the kind in the path of the request
	 * @param id     the ID of the subject in the path of the request
	 * @param upload the body of the request, which the service reads only after the access rule allowed the request
	 * @throws org.springframework.security.access.AccessDeniedException when the access of the OpenCelium user is too low
	 */
	SetResult set(String userId, String kind, String id, IconUpload upload) {
		Optional<String> documentId = documentIdOf(userId, kind, id, IconOperation.CHANGE);
		if (documentId.isEmpty()) {
			return new SetResult.NoSubject();
		}
		Optional<byte[]> body = readBody(upload);
		if (body.isEmpty()) {
			return new SetResult.TooLarge();
		}
		return switch (images.cleanCopy(body.get(), upload.mediaType())) {
			case CleanCopy.Png png -> {
				icons.save(documentId.get(), png.bytes(), png.fingerprint());
				yield new SetResult.Stored(png.fingerprint());
			}
			case CleanCopy.TooLarge tooLarge -> new SetResult.TooLarge();
			case CleanCopy.NotSupported notSupported -> new SetResult.NotSupported();
			case CleanCopy.Busy busy -> new SetResult.Busy();
		};
	}

	/**
	 * @return the icon of the subject; nothing when the kind is unknown, the subject does not exist or has no access
	 *         for the OpenCelium user, or the subject has no icon
	 * @throws org.springframework.security.access.AccessDeniedException when the access of the OpenCelium user is too low
	 */
	Optional<CleanCopy.Png> read(String userId, String kind, String id) {
		return documentIdOf(userId, kind, id, IconOperation.READ).flatMap(icons::findById)
			.map(icon -> new CleanCopy.Png(icon.png(), icon.fingerprint()));
	}

	/**
	 * Removes the icon of a subject. A subject without an icon is no error.
	 *
	 * @return {@code true} when the subject exists for the OpenCelium user, with or without an icon; {@code false} when
	 *         the kind is unknown or the subject does not exist or has no access for the OpenCelium user
	 * @throws org.springframework.security.access.AccessDeniedException when the access of the OpenCelium user is too low
	 */
	boolean remove(String userId, String kind, String id) {
		Optional<String> documentId = documentIdOf(userId, kind, id, IconOperation.CHANGE);
		documentId.ifPresent(icons::deleteById);
		return documentId.isPresent();
	}

	/**
	 * The fingerprint of the icon of 1 subject, for the feature of the subject to show in its own response. It asks no
	 * access rule: the caller examined the access of its OpenCelium user to the subject. It reads no PNG.
	 *
	 * @param kind      the kind of the subject
	 * @param subjectId the ID of the subject in its own feature
	 * @return the fingerprint; nothing when the subject has no icon
	 */
	public Optional<String> fingerprintOf(IconKind kind, String subjectId) {
		return icons.findFingerprintById(IconDocument.idOf(kind, subjectId));
	}

	/** The ID of the icon document of the subject that the path names; nothing without such a subject. */
	private Optional<String> documentIdOf(String userId, String kind, String id, IconOperation operation) {
		return kinds.accessOf(kind)
			.flatMap(access -> access.subjectOf(userId, id, operation)
				.map(subjectId -> IconDocument.idOf(access.kind(), subjectId)));
	}

	/**
	 * Reads the body up to the limit. A header {@code Content-Length} above the limit is refused before the first byte,
	 * and a body without that header is refused at the first byte above the limit.
	 *
	 * @return the bytes; nothing when the body is larger than the limit
	 */
	private static Optional<byte[]> readBody(IconUpload upload) {
		if (upload.contentLength() > MAX_UPLOAD_BYTES) {
			return Optional.empty();
		}
		try {
			return Optional.of(LimitedBody.of(upload.body(), MAX_UPLOAD_BYTES).readAllBytes());
		}
		catch (IOException refused) {
			return Optional.empty();
		}
	}

}
