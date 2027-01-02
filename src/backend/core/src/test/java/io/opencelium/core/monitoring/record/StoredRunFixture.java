package io.opencelium.core.monitoring.record;

import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;

/**
 * Makes a run record as the database gives it, from the names and the values of its stored fields. A field that a test does
 * not name has no value, as in a run record of an older version of core. So a new field of the run record needs no change in
 * a test that does not use it.
 */
final class StoredRunFixture {

	private static final MappingMongoConverter CONVERTER = converter();

	private StoredRunFixture() {
	}

	/** @param fields the values by the names of the stored fields; a value can be {@code null} */
	static RunDocument storedRun(Map<String, Object> fields) {
		Document stored = new Document();
		fields.forEach((name, value) -> stored.append(name, CONVERTER.convertToMongoType(value)));
		return CONVERTER.read(RunDocument.class, stored);
	}

	private static MappingMongoConverter converter() {
		MongoCustomConversions conversions = new MongoCustomConversions(List.of());
		MongoMappingContext context = new MongoMappingContext();
		context.setSimpleTypeHolder(conversions.getSimpleTypeHolder());
		MappingMongoConverter converter = new MappingMongoConverter(NoOpDbRefResolver.INSTANCE, context);
		converter.setCustomConversions(conversions);
		converter.afterPropertiesSet();
		return converter;
	}

}
