package io.opencelium.core.setup.steps;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * {@link AdminMarker} writes this document with the plain driver, so the names of the fields must agree with the
 * constants.
 */
@Document(AdminMarkerDocument.COLLECTION)
public record AdminMarkerDocument(@Id String tenantId, String adminUsername) {

	public static final String COLLECTION = "admin_marker";

	static final String ID = "_id";

	public static final String ADMIN_USERNAME = "adminUsername";

}
