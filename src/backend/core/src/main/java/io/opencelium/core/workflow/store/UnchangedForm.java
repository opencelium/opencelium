package io.opencelium.core.workflow.store;

import org.springframework.data.mongodb.core.convert.MongoConversionContext;
import org.springframework.data.mongodb.core.convert.MongoValueConverter;

/**
 * Keeps a part of a stored draft in the workflow document as it is, because {@link StoredDraft} gives it the form of the
 * database. Spring Data calls it at each write and at each read of the field. Without it, Spring Data maps the part
 * itself: it refuses a key with a dot, and the text of its exception holds the key.
 */
final class UnchangedForm implements MongoValueConverter<Object, Object> {

	@Override
	public Object write(Object part, MongoConversionContext context) {
		return part;
	}

	@Override
	public Object read(Object stored, MongoConversionContext context) {
		return stored;
	}

}
