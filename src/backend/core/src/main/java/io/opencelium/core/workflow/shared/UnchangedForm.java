package io.opencelium.core.workflow.shared;

import org.springframework.data.mongodb.core.convert.MongoConversionContext;
import org.springframework.data.mongodb.core.convert.MongoValueConverter;

/**
 * Without it, Spring Data maps the parts of a draft itself in an update: a text with 24 hexadecimal digits at a key
 * {@code _id} becomes an ID of the database, and no read accepts it in a draft.
 */
public final class UnchangedForm implements MongoValueConverter<Object, Object> {

	@Override
	public Object write(Object part, MongoConversionContext context) {
		return part;
	}

	@Override
	public Object read(Object stored, MongoConversionContext context) {
		return stored;
	}

}
