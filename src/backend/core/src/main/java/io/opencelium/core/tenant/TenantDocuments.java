package io.opencelium.core.tenant;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoCursor;
import com.mongodb.client.MongoIterable;
import com.mongodb.client.model.CountOptions;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mapping.MappingException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MongoConverter;
import org.springframework.data.mongodb.core.convert.QueryMapper;
import org.springframework.data.mongodb.core.convert.UpdateMapper;
import org.springframework.data.mongodb.core.index.IndexDefinition;
import org.springframework.data.mongodb.core.index.IndexResolver;
import org.springframework.data.mongodb.core.mapping.MongoPersistentEntity;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.mongo.MongoClientFactory;
import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.config.mongo.MongoConnectionResolver;
import io.opencelium.core.config.mongo.StoredDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * A query and a change run on the collection or the database itself: the operations of the template write their values to
 * the log at the level DEBUG, and a value can be a username, an email or a credential.
 */
@Component
public final class TenantDocuments {

	private static final String RENAME = "$rename";

	/** The database client changes a full answer into objects at once: an answer of 16 MB can need more than 100 MB. */
	private static final int DOCUMENTS_IN_AN_ANSWER = 10;

	private static final int CHOSEN_BY_THE_DATABASE = 0;

	private static final String VALUE = "value";

	private static final String FOUND = "found";

	private final CurrentTenant currentTenant;

	private final MongoConnectionResolver connections;

	private final MongoClientFactory clients;

	private final Map<MongoConnection, Store> stores = new ConcurrentHashMap<>();

	TenantDocuments(CurrentTenant currentTenant, MongoConnectionResolver connections, MongoClientFactory clients) {
		this.currentTenant = currentTenant;
		this.connections = connections;
		this.clients = clients;
	}

	public <T extends TenantDocument> Optional<T> findOne(Class<T> type, Criteria condition) {
		Scope scope = scope(type, condition);
		Document found = scope.store().template()
			.execute(type, collection -> collection.find(scope.filter()).limit(1).first());
		return Optional.ofNullable(found).map(document -> scope.store().read(type, document));
	}

	public <T extends TenantDocument> List<T> find(Class<T> type, Criteria condition) {
		Scope scope = scope(type, condition);
		List<T> found = new ArrayList<>();
		scope.store().template().execute(type, collection -> {
			for (Document document : collection.find(scope.filter())) {
				found.add(scope.store().read(type, document));
			}
			return null;
		});
		return found;
	}

	/** The read stays open while the action runs, so the action must be short. */
	public <T extends TenantDocument> void forEach(Class<T> type, Criteria condition, Consumer<T> action) {
		Objects.requireNonNull(action, "action");
		Scope scope = scope(type, condition);
		scope.store().template().execute(type, collection -> {
			giveEach(collection.find(scope.filter()).batchSize(DOCUMENTS_IN_AN_ANSWER),
					document -> action.accept(scope.store().read(type, document)));
			return null;
		});
	}

	public List<Document> findFields(Class<? extends TenantDocument> type, Criteria condition, Sort sort,
			String... fields) {
		List<Document> found = new ArrayList<>();
		readFields(type, condition, sort, CHOSEN_BY_THE_DATABASE, found::add, fields);
		return found;
	}

	/** The sort needs a last field without equal values, else the database chooses 1 of the equal documents. */
	public Optional<Document> findFirstFields(Class<? extends TenantDocument> type, Criteria condition, Sort sort,
			String... fields) {
		Query shape = shapeOf(sort, fields);
		Scope scope = scope(type, condition);
		Document projection = scope.store().mapFields(type, shape);
		Document order = scope.store().mapSort(type, shape);
		return Optional.ofNullable(scope.store()
			.template()
			.execute(type, collection -> collection.find(scope.filter())
				.projection(projection)
				.sort(order)
				.limit(1)
				.first()));
	}

	/**
	 * The expressions must hold no value of a request. The database calculates them before the sort: a find with the
	 * same expressions would sort the whole documents in its memory.
	 */
	public List<Document> findCalculatedFields(Class<? extends TenantDocument> type, Criteria condition, Sort sort,
			Map<String, Document> calculated, String... fields) {
		Objects.requireNonNull(calculated, "calculated");
		Query shape = shapeOf(sort, fields);
		Scope scope = scope(type, condition);
		Document projection = new Document(scope.store().mapFields(type, shape));
		projection.putAll(calculated);
		Document order = scope.store().mapSort(type, shape);
		List<Document> stages = new ArrayList<>();
		stages.add(new Document("$match", scope.filter()));
		stages.add(new Document("$project", projection));
		if (!order.isEmpty()) {
			stages.add(new Document("$sort", order));
		}
		List<Document> found = new ArrayList<>();
		scope.store().template().execute(type, collection -> collection.aggregate(stages).into(found));
		return found;
	}

	/** The read stays open while the action runs, so the action must be short. */
	public void forEachFields(Class<? extends TenantDocument> type, Criteria condition, Consumer<Document> action,
			String... fields) {
		Objects.requireNonNull(action, "action");
		readFields(type, condition, Sort.unsorted(), DOCUMENTS_IN_AN_ANSWER, action, fields);
	}

	private void readFields(Class<? extends TenantDocument> type, Criteria condition, Sort sort, int answerSize,
			Consumer<Document> action, String... fields) {
		Query shape = shapeOf(sort, fields);
		Scope scope = scope(type, condition);
		Document projection = scope.store().mapFields(type, shape);
		Document order = scope.store().mapSort(type, shape);
		scope.store().template().execute(type, collection -> {
			FindIterable<Document> read = collection.find(scope.filter())
				.projection(projection)
				.batchSize(answerSize);
			giveEach(order.isEmpty() ? read : read.sort(order), action);
			return null;
		});
	}

	/**
	 * Gives an empty list for a value without a document. Without an index on the tenant ID, the field and the sort, the
	 * database reads all documents of each value. Each field that the caller does not name is null in the documents. The
	 * read stays open while the 2 actions run, so they must be short.
	 */
	public <T extends TenantDocument> void forEachValue(Class<T> type, String field, Set<String> values, Sort sort,
			int most, BiConsumer<String, List<T>> action, Consumer<String> damaged, String... fields) {
		Objects.requireNonNull(action, "action");
		Objects.requireNonNull(damaged, "damaged");
		Query shape = shapeOf(sort, fields);
		Scope scope = scope(type, new Criteria());
		if (values.isEmpty()) {
			return;
		}
		MongoTemplate template = scope.store().template();
		List<Document> ofAValue = List.of(new Document("$match", scope.filter()),
				new Document("$sort", scope.store().mapSort(type, shape)), new Document("$limit", most),
				new Document("$project", scope.store().mapFields(type, shape)));
		// Without $literal, the database takes a value that starts with $ for the name of a field.
		List<Document> literals = values.stream()
			.map(value -> new Document(VALUE, new Document("$literal", value)))
			.toList();
		List<Document> stages = List.of(new Document("$documents", literals),
				new Document("$lookup",
						new Document("from", template.getCollectionName(type)).append("localField", VALUE)
							.append("foreignField", field)
							.append("pipeline", ofAValue)
							.append("as", FOUND)));
		template.execute(database -> {
			giveEach(database.aggregate(stages).batchSize(DOCUMENTS_IN_AN_ANSWER),
					found -> action.accept(found.getString(VALUE),
							found.getList(FOUND, Document.class)
								.stream()
								.map(document -> readUnlessDamaged(scope.store(), type, document, damaged))
								.flatMap(Optional::stream)
								.toList()));
			return null;
		});
	}

	private static <T> Optional<T> readUnlessDamaged(Store store, Class<T> type, Document document,
			Consumer<String> damaged) {
		try {
			return Optional.of(store.read(type, document));
		}
		catch (MappingException _) {
			damaged.accept(String.valueOf(document.get("_id")));
			return Optional.empty();
		}
	}

	/** Without a field name, a read has no projection, and the database gives each whole document. */
	private static Query shapeOf(Sort sort, String... fields) {
		Objects.requireNonNull(sort, "sort");
		Objects.requireNonNull(fields, "fields");
		if (fields.length == 0) {
			throw new IllegalArgumentException("A read of fields names at least 1 field.");
		}
		Query shape = new Query().with(sort);
		shape.fields().include(fields);
		return shape;
	}

	private static void giveEach(MongoIterable<Document> read, Consumer<Document> action) {
		try (MongoCursor<Document> documents = read.cursor()) {
			documents.forEachRemaining(action);
		}
	}

	public long count(Class<? extends TenantDocument> type, Criteria condition) {
		return count(type, condition, new CountOptions());
	}

	/** The database client takes a limit below 1 as no limit. */
	public long countUpTo(Class<? extends TenantDocument> type, Criteria condition, int most) {
		if (most < 1) {
			throw new IllegalArgumentException("A count with a limit needs a limit of 1 or more.");
		}
		return count(type, condition, new CountOptions().limit(most));
	}

	private long count(Class<? extends TenantDocument> type, Criteria condition, CountOptions options) {
		Scope scope = scope(type, condition);
		Long count = scope.store().template()
			.execute(type, collection -> collection.countDocuments(scope.filter(), options));
		return Objects.requireNonNull(count, "count");
	}

	public <T extends TenantDocument> T insert(T document) {
		Objects.requireNonNull(document, "document");
		TenantId tenant = currentTenant.get();
		String type = document.getClass().getSimpleName();
		if (document.tenantId() == null) {
			throw new IllegalArgumentException("Cannot insert a " + type + " with no tenant: it must hold the current"
					+ " tenant '" + tenant + "'.");
		}
		if (!document.tenantId().equals(tenant.value())) {
			throw new IllegalArgumentException("Cannot insert a " + type + " of the tenant '" + document.tenantId()
					+ "': the current tenant is '" + tenant + "'.");
		}
		return storeOf(tenant, document.getClass()).template().insert(document);
	}

	public long update(Class<? extends TenantDocument> type, Criteria condition, Update change) {
		Objects.requireNonNull(change, "change");
		Scope scope = scope(type, condition);
		Document mappedChange = mappedChangeOf(scope, type, change);
		Long matched = scope.store().template().execute(type,
				collection -> collection.updateMany(scope.filter(), mappedChange).getMatchedCount());
		return Objects.requireNonNull(matched, "matched");
	}

	public <T extends TenantDocument> Optional<T> findAndModify(Class<T> type, Criteria condition, Update change) {
		Objects.requireNonNull(change, "change");
		Scope scope = scope(type, condition);
		Document mappedChange = mappedChangeOf(scope, type, change);
		Document before = scope.store().template()
			.execute(type, collection -> collection.findOneAndUpdate(scope.filter(), mappedChange));
		return Optional.ofNullable(before).map(document -> scope.store().read(type, document));
	}

	public <T extends TenantDocument> Optional<T> findAndDelete(Class<T> type, Criteria condition) {
		Scope scope = scope(type, condition);
		Document taken = scope.store().template()
			.execute(type, collection -> collection.findOneAndDelete(scope.filter()));
		return Optional.ofNullable(taken).map(document -> scope.store().read(type, document));
	}

	public long delete(Class<? extends TenantDocument> type, Criteria condition) {
		Scope scope = scope(type, condition);
		Long deleted = scope.store().template()
			.execute(type, collection -> collection.deleteMany(scope.filter()).getDeletedCount());
		return Objects.requireNonNull(deleted, "deleted");
	}

	private Scope scope(Class<? extends TenantDocument> type, Criteria condition) {
		Objects.requireNonNull(condition, "condition");
		TenantId tenant = currentTenant.get();
		// The condition stays a separate clause: a tenant ID in it can narrow the result, never widen it.
		Query query = new Query(where(TenantDocument.TENANT_ID).is(tenant.value()).andOperator(condition));
		Store store = storeOf(tenant, type);
		return new Scope(store, store.mapQuery(type, query));
	}

	private static Document mappedChangeOf(Scope scope, Class<? extends TenantDocument> type, Update change) {
		if (changesTenantId(change)) {
			throw new IllegalArgumentException("Cannot change the field " + TenantDocument.TENANT_ID + " of a "
					+ type.getSimpleName() + ": a document stays with its tenant.");
		}
		if (change.hasArrayFilters()) {
			throw new IllegalArgumentException("Cannot change a " + type.getSimpleName()
					+ " with array filters: the tenant-document access does not apply them.");
		}
		return scope.store().mapChange(type, change);
	}

	/** A change made from a document can hold a plain map, and {@link Update#modifies} does not know its keys. */
	private static boolean changesTenantId(Update change) {
		if (change.modifies(TenantDocument.TENANT_ID)) {
			return true;
		}
		for (Map.Entry<String, Object> operation : change.getUpdateObject().entrySet()) {
			if (operation.getValue() instanceof Map<?, ?> fields) {
				boolean rename = operation.getKey().equals(RENAME);
				for (Map.Entry<?, ?> field : fields.entrySet()) {
					if (namesTenantId(field.getKey()) || rename && namesTenantId(field.getValue())) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private static boolean namesTenantId(Object field) {
		return field instanceof String name
				&& (name.equals(TenantDocument.TENANT_ID) || name.startsWith(TenantDocument.TENANT_ID + "."));
	}

	/**
	 * The only way to a store, so that no operation comes before the indexes of its collection. The template is no
	 * Spring bean: entity callbacks and mapping events of Spring Data do not run.
	 */
	private Store storeOf(TenantId tenant, Class<? extends TenantDocument> type) {
		Store store = stores.computeIfAbsent(connections.resolve(tenant), connection -> Store.of(new MongoTemplate(
				MongoClientFactory.databaseFactory(clients.clientFor(connection), connection.databaseName()))));
		store.makeTheIndexesOf(type);
		return store;
	}

	private record Store(MongoTemplate template, QueryMapper queries, UpdateMapper changes, IndexResolver indexes,
			Set<Class<?>> withIndexes) {

		static Store of(MongoTemplate template) {
			MongoConverter converter = template.getConverter();
			return new Store(template, new QueryMapper(converter), new UpdateMapper(converter),
					IndexResolver.create(converter.getMappingContext()), ConcurrentHashMap.newKeySet());
		}

		void makeTheIndexesOf(Class<? extends TenantDocument> type) {
			if (withIndexes.contains(type)) {
				return;
			}
			for (IndexDefinition index : indexes.resolveIndexFor(type)) {
				template.indexOps(type).createIndex(index);
			}
			withIndexes.add(type);
		}

		Document mapQuery(Class<?> type, Query query) {
			return queries.getMappedObject(query.getQueryObject(), entityOf(type));
		}

		Document mapChange(Class<?> type, Update change) {
			return changes.getMappedObject(change.getUpdateObject(), entityOf(type));
		}

		Document mapFields(Class<?> type, Query query) {
			return queries.getMappedFields(query.getFieldsObject(), entityOf(type));
		}

		Document mapSort(Class<?> type, Query query) {
			return queries.getMappedSort(query.getSortObject(), entityOf(type));
		}

		<T> T read(Class<T> type, Document document) {
			return StoredDocuments.read(template.getConverter(), type, document);
		}

		private MongoPersistentEntity<?> entityOf(Class<?> type) {
			return template.getConverter().getMappingContext().getPersistentEntity(type);
		}

	}

	private record Scope(Store store, Document filter) {
	}

}
