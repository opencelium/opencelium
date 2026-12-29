package io.opencelium.core.icon.store;

import java.io.IOException;
import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.LimitedBody;
import io.opencelium.core.config.LineLimits;
import io.opencelium.core.config.UserPlaces;
import io.opencelium.core.icon.IconOperation;
import io.opencelium.core.icon.image.CleanCopy;
import io.opencelium.core.icon.image.IconImages;
import io.opencelium.core.tenant.CurrentTenant;

@Service
final class IconService {

	static final int MAX_UPLOAD_BYTES = 5_242_880;

	private static final int MAX_WAITING_UPLOADS = 4;

	private final IconKinds kinds;

	private final IconImages images;

	private final IconRepository icons;

	private final CurrentTenant tenant;

	private final UserPlaces uploads = new UserPlaces(LineLimits.oneRequestOfAUser(MAX_WAITING_UPLOADS));

	IconService(IconKinds kinds, IconImages images, IconRepository icons, CurrentTenant tenant) {
		this.kinds = kinds;
		this.images = images;
		this.icons = icons;
		this.tenant = tenant;
	}

	/**
	 * The access comes first: without it, the service reads no byte of the body. It reads 1 upload at a time for each
	 * OpenCelium user, because the body is in memory and a slow client can send it for a long time.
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
			return keepCleanCopy(userId, kind, id, upload);
		}
		finally {
			uploads.giveBack(tenantId, userId);
		}
	}

	private SetResult keepCleanCopy(String userId, String kind, String id, IconUpload upload) {
		Optional<byte[]> body = readBody(upload);
		if (body.isEmpty()) {
			return new SetResult.TooLarge();
		}
		return switch (images.cleanCopy(body.get(), upload.mediaType())) {
			case CleanCopy.Png png -> keep(userId, kind, id, png);
			case CleanCopy.TooLarge tooLarge -> new SetResult.TooLarge();
			case CleanCopy.NotSupported notSupported -> new SetResult.NotSupported();
			case CleanCopy.Busy busy -> new SetResult.Busy();
		};
	}

	private SetResult keep(String userId, String kind, String id, CleanCopy.Png png) {
		// Again: the body can arrive slowly, and the lock or the delete of the sender can come in the meantime.
		Optional<String> documentId = documentIdOf(userId, kind, id, IconOperation.CHANGE);
		if (documentId.isEmpty()) {
			return new SetResult.NoSubject();
		}
		icons.save(documentId.get(), png.bytes(), png.fingerprint());
		return new SetResult.Stored(png.fingerprint());
	}

	Optional<CleanCopy.Png> read(String userId, String kind, String id) {
		return documentIdOf(userId, kind, id, IconOperation.READ).flatMap(icons::findById)
			.map(icon -> new CleanCopy.Png(icon.png(), icon.fingerprint()));
	}

	boolean remove(String userId, String kind, String id) {
		Optional<String> documentId = documentIdOf(userId, kind, id, IconOperation.CHANGE);
		documentId.ifPresent(icons::deleteById);
		return documentId.isPresent();
	}

	private Optional<String> documentIdOf(String userId, String kind, String id, IconOperation operation) {
		return kinds.accessOf(kind)
			.flatMap(access -> access.subjectOf(userId, id, operation)
				.map(subjectId -> IconDocument.idOf(access.kind(), subjectId)));
	}

	/**
	 * Only the size limit needs an answer here: after each failed read of the body, Tomcat itself marks the response as
	 * an error.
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
