package io.opencelium.core.icon.store;

import java.io.IOException;
import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.LimitedBody;
import io.opencelium.core.config.LineLimits;
import io.opencelium.core.config.UserPlaces;
import io.opencelium.core.icon.IconAccess;
import io.opencelium.core.icon.IconOperation;
import io.opencelium.core.icon.SubjectIconService;
import io.opencelium.core.icon.image.CleanCopy;
import io.opencelium.core.icon.image.IconImages;
import io.opencelium.core.tenant.CurrentTenant;

/**
 * The icons of the subjects of the current tenant for an OpenCelium user: the set, the read and the removal of the
 * icon of 1 subject. The feature of the kind of a subject gives the access rule ({@link IconAccess}), and this service
 * asks it before it reads 1 byte of an upload: a request without access gets the same answer whatever its body is. The
 * access rule can refuse a request with an access-denied exception, or with an authentication exception for a sender
 * that was deleted after its login. Each of them leaves the service as it is.
 * <p>
 * The set keeps only the clean copy that {@link IconImages} makes, as 1 document for each subject. A refused upload
 * keeps nothing, so the old icon stays. The operations that an endpoint calls name the kind by its path segment, and an
 * unknown kind gives the same result as a subject without access. The features of the subjects use
 * {@link SubjectIconService} for the fingerprint of an icon and for the delete of the icon of a deleted subject,
 * because they cannot use this service: it uses their access rules.
 */
@Service
final class IconService {

	/** The largest upload in bytes: 5 MB. */
	static final int MAX_UPLOAD_BYTES = 5_242_880;

	/** How many uploads of 1 OpenCelium user can wait. A user changes 1 icon at a time, so normally no upload waits. */
	private static final int MAX_WAITING_UPLOADS = 4;

	private final IconKinds kinds;

	private final IconImages images;

	private final IconRepository icons;

	private final CurrentTenant tenant;

	/** The place of each OpenCelium user for an upload. The body of an upload is in memory only with the place. */
	private final UserPlaces uploads = new UserPlaces(LineLimits.oneRequestOfAUser(MAX_WAITING_UPLOADS));

	IconService(IconKinds kinds, IconImages images, IconRepository icons, CurrentTenant tenant) {
		this.kinds = kinds;
		this.images = images;
		this.icons = icons;
		this.tenant = tenant;
	}

	/**
	 * Sets the icon of a subject. The order of the checks is the order of the results: the access, the size of the body,
	 * the media type and the content. An upload that passes them waits for a place to decode, and the result is busy when
	 * it gets none in time.
	 * <p>
	 * The service reads 1 upload at a time for each OpenCelium user, because it keeps the whole body in memory and a
	 * slow client can send it for a long time. Another upload of the user waits before the read of its body, and the
	 * result is busy when the first one does not end in time. A client that sends very slowly stops only the uploads of
	 * its own user.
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
	 * @throws org.springframework.security.core.AuthenticationException when the sender was deleted after its login and
	 *                                                                   the access rule of the kind refuses it
	 */
	SetResult set(String userId, String kind, String id, IconUpload upload) {
		Optional<String> documentId = documentIdOf(userId, kind, id, IconOperation.CHANGE);
		if (documentId.isEmpty()) {
			return new SetResult.NoSubject();
		}
		if (upload.contentLength() > MAX_UPLOAD_BYTES) {
			return new SetResult.TooLarge();
		}
		TenantId tenantId = tenant.get();
		if (!uploads.take(tenantId, userId)) {
			return new SetResult.Busy();
		}
		try {
			return keepCleanCopy(documentId.get(), upload);
		}
		finally {
			uploads.giveBack(tenantId, userId);
		}
	}

	private SetResult keepCleanCopy(String documentId, IconUpload upload) {
		Optional<byte[]> body = readBody(upload);
		if (body.isEmpty()) {
			return new SetResult.TooLarge();
		}
		return switch (images.cleanCopy(body.get(), upload.mediaType())) {
			case CleanCopy.Png png -> {
				icons.save(documentId, png.bytes(), png.fingerprint());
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
	 * @throws org.springframework.security.core.AuthenticationException when the sender was deleted after its login and
	 *                                                                   the access rule of the kind refuses it
	 */
	boolean remove(String userId, String kind, String id) {
		Optional<String> documentId = documentIdOf(userId, kind, id, IconOperation.CHANGE);
		documentId.ifPresent(icons::deleteById);
		return documentId.isPresent();
	}

	/** The ID of the icon document of the subject that the path names; nothing without such a subject. */
	private Optional<String> documentIdOf(String userId, String kind, String id, IconOperation operation) {
		return kinds.accessOf(kind)
			.flatMap(access -> access.subjectOf(userId, id, operation)
				.map(subjectId -> IconDocument.idOf(access.kind(), subjectId)));
	}

	/**
	 * Reads the body up to the limit. A body without the header {@code Content-Length} is refused at the first byte
	 * above the limit.
	 *
	 * @return the bytes; nothing when the body is larger than the limit
	 */
	private static Optional<byte[]> readBody(IconUpload upload) {
		try {
			return Optional.of(LimitedBody.of(upload.body(), MAX_UPLOAD_BYTES).readAllBytes());
		}
		catch (IOException refused) {
			return Optional.empty();
		}
	}

}
