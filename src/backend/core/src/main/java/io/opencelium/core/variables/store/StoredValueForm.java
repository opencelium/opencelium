package io.opencelium.core.variables.store;

import org.springframework.data.mongodb.core.convert.MongoConversionContext;
import org.springframework.data.mongodb.core.convert.MongoValueConverter;

import io.opencelium.core.tenant.json.StoredJson;

/**
 * Keeps the value of a global variable in its document in the stored form of a JSON value. Spring Data calls it at each
 * write and at each read of the field, also for the field in a change of the document. Without it, Spring Data maps the
 * value itself: it reads a meaning into some keys, and the text of its exceptions holds the stored value.
 */
final class StoredValueForm implements MongoValueConverter<Object, Object> {

	@Override
	public Object write(Object value, MongoConversionContext context) {
		return StoredJson.toStored(value);
	}

	@Override
	public Object read(Object stored, MongoConversionContext context) {
		return StoredJson.fromStored(stored);
	}

}
