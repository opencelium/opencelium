package io.opencelium.core.trigger.webhook;

import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;

/// A field that a test does not name has no value, as in a webhook that an older version of core stored.
final class StoredWebhookFixture {

	private static final MappingMongoConverter CONVERTER = converter();

	private StoredWebhookFixture() {
	}

	/// The values by the names of the stored fields.
	static WebhookDocument storedWebhook(Map<String, Object> fields) {
		return CONVERTER.read(WebhookDocument.class, new Document(fields));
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
