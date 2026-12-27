package io.opencelium.core.tenant;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoCursor;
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
 * The 1 path from a repository to its tenant documents. A repository gives the document type and a condition without
 * a tenant; each operation then works on the documents of the current tenant only:
 * <ol>
 * <li>It reads the current tenant first. Work without one stops with {@link NoCurrentTenantException} before a query
 * goes to MongoDB; no default tenant takes its place.</li>
 * <li>It asks the connection resolver for the database of that tenant. A tenant without a database stops with the
 * error of the resolver, so that a tenant document never lands in the database of another tenant or in the system
 * database.</li>
 * <li>It adds "the field {@value TenantDocument#TENANT_ID} holds the current tenant" to each read, change and delete.
 * A document of another tenant thus looks like a document that does not exist.</li>
 * <li>It refuses a new document of another tenant or of no tenant, and a change of the field
 * {@value TenantDocument#TENANT_ID}, so that a document never moves to another tenant.</li>
 * </ol>
 * Before the first operation of the process on a collection in a database, this class makes the indexes that the document
 * type declares with the index annotations of Spring Data. So a unique index protects the documents of each tenant, also in
 * a database that appears after the start of core. While the database cannot make an index, each operation on the
 * collection stops with that error. A document type without such an annotation gets no index here.
 * <p>
 * No operation writes a value of its condition or of its change to the log. A read, a change and a delete map the
 * condition and the change with the mappers of the template and run on the collection itself, because the operations
 * of the template write each query and each change with its values at the level DEBUG, and a value of a tenant
 * document can be a username, an email or a credential. A new document goes through the template, which writes only
 * the field names.
 * <p>
 * A stored document that lacks fields or has fields of the wrong type is damaged. An operation that gives whole
 * documents then throws a {@link MappingException} that names only the document type and the kind of the failure, and
 * no stored value. A change and a delete that give the document are already in the database at that moment: only the
 * result is missing.
 * <p>
 * The read of whole documents gives each matching document as its type, in a list or 1 after the other to an action.
 * The change of 1 document in 1 operation also gives the document as it was before the change, like the delete of 1
 * document gives the deleted document. The read of named fields gives raw documents with only the ID and the named
 * fields, in the order of a sort that the database makes, so that a caller that needs a few small fields of large
 * documents never holds the large documents. When the named fields of all matching documents together can be too
 * large for the memory, a second form of this read gives the documents to an action, 1 after the other, and collects
 * none of them. When 1 field alone can be too large, a third form also gives fields that the database calculates, for
 * example the start of a long text. A fourth form gives only the first document in the order of the sort.
 * <p>
 * The templates of this class are not Spring beans: entity callbacks and mapping events of Spring Data do not run for
 * tenant documents. A feature that needs them, for example auditing, gives the templates the application context
 * here.
 */
@Component
public final class TenantDocuments {

	private static final String RENAME = "$rename";

	/**
	 * The most documents in 1 answer of the database for an action that gets the documents 1 after the other. The database
	 * client changes a full answer into objects at once. Without this limit, an answer has up to 16 MB, and as objects it
	 * can need more than 100 MB.
	 */
	private static final int DOCUMENTS_IN_AN_ANSWER = 10;

	/** The database chooses the number of documents in 1 answer. */
	private static final int CHOSEN_BY_THE_DATABASE = 0;

	private final CurrentTenant currentTenant;

	private final MongoConnectionResolver connections;

	private final MongoClientFactory clients;

	/** 1 store for each database; tenants on the same cluster share the client of the factory. */
	private final Map<MongoConnection, Store> stores = new ConcurrentHashMap<>();

	TenantDocuments(CurrentTenant currentTenant, MongoConnectionResolver connections, MongoClientFactory clients) {
		this.currentTenant = currentTenant;
		this.connections = connections;
		this.clients = clients;
	}

	/** The first document of the current tenant that matches the condition. */
	public <T extends TenantDocument> Optional<T> findOne(Class<T> type, Criteria condition) {
		Scope scope = scope(type, condition);
		Document found = scope.store().template()
			.execute(type, collection -> collection.find(scope.filter()).limit(1).first());
		return Optional.ofNullable(found).map(document -> scope.store().read(type, document));
	}

	/** Each document of the current tenant that matches the condition. */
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

	/**
	 * Gives each document of the current tenant that matches the condition to the action, 1 document after the other and
	 * in no order, for documents that together can be too large for the memory. The answers of the database and the rules
	 * for the action are those of {@link #forEachFields}.
	 *
	 * @param action gets each matching document
	 */
	public <T extends TenantDocument> void forEach(Class<T> type, Criteria condition, Consumer<T> action) {
		Objects.requireNonNull(action, "action");
		Scope scope = scope(type, condition);
		scope.store().template().execute(type, collection -> {
			giveEach(collection.find(scope.filter()).batchSize(DOCUMENTS_IN_AN_ANSWER),
					document -> action.accept(scope.store().read(type, document)));
			return null;
		});
	}

	/**
	 * The named fields of each document of the current tenant that matches the condition, in the order of the sort.
	 * The database gives only the ID and these fields, so that a read of a few small fields of large documents does not
	 * bring the whole documents into memory. The database makes the sort, and without a collation it compares strings
	 * by their code points.
	 *
	 * @param sort   the order of the result; {@link Sort#unsorted()} gives no order
	 * @param fields the names of the fields of the document type; at least 1, because a read without a field name has no
	 *               projection, and the database would give each whole document
	 * @return each matching document with its field {@code _id} and the named fields that it has, and no other field
	 * @throws IllegalArgumentException when no field is named
	 */
	public List<Document> findFields(Class<? extends TenantDocument> type, Criteria condition, Sort sort,
			String... fields) {
		List<Document> found = new ArrayList<>();
		readFields(type, condition, sort, CHOSEN_BY_THE_DATABASE, found::add, fields);
		return found;
	}

	/**
	 * The named fields of the first document of the current tenant that matches the condition, in the order of the sort. The
	 * database gives only this 1 document, so the number of matching documents has no effect on the memory of core.
	 *
	 * @param sort   the order that decides which document is the first one. Fields that 2 documents can have in common need
	 *               a last field without equal values, else the database chooses 1 of these documents.
	 * @param fields the names of the fields of the document type; at least 1, as in {@link #findFields}
	 * @return the document with its field {@code _id} and the named fields that it has, and no other field; nothing when no
	 *         document of the current tenant matches the condition
	 * @throws IllegalArgumentException when no field is named
	 */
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
	 * The named fields and the calculated fields of each document of the current tenant that matches the condition, in the
	 * order of the sort, for documents with a field that can be too large for the memory. The database calculates a
	 * small value from such a field, for example the start of a text or the size of a list, and gives only that value.
	 * <p>
	 * The database calculates the fields before the sort, so that the sort holds only the small documents. A find with
	 * the same expressions sorts first and holds each whole document. So the sort sees only the named and the calculated
	 * fields, and its fields must be among them.
	 *
	 * @param sort       the order of the result; {@link Sort#unsorted()} gives no order
	 * @param calculated the expression of the database for each calculated field, by the path of the field in the result.
	 *                   The paths and the expressions use the names of the stored fields, and they must hold no value of
	 *                   a request
	 * @param fields     the names of the fields of the document type; at least 1, as in {@link #findFields}
	 * @return each matching document with its field {@code _id}, the named fields that it has and the calculated fields,
	 *         and no other field
	 * @throws IllegalArgumentException when no field is named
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

	/**
	 * Gives the named fields of each document of the current tenant that matches the condition to the action, 1 document
	 * after the other and in no order. The database gives the documents in several answers, each with
	 * {@value #DOCUMENTS_IN_AN_ANSWER} documents or less. The read asks for the next answer only after the action got
	 * each document of the last one, and it collects no document, so that the memory holds 1 answer at a time and never
	 * all matching documents. The read stays open while the action runs, so the action must be short. An exception of the
	 * action ends the read.
	 *
	 * @param action gets each matching document with its field {@code _id} and the named fields that it has, and no other
	 *               field
	 * @param fields the names of the fields of the document type; at least 1, because a read without a field name has no
	 *               projection, and the database would give each whole document
	 * @throws IllegalArgumentException when no field is named
	 */
	public void forEachFields(Class<? extends TenantDocument> type, Criteria condition, Consumer<Document> action,
			String... fields) {
		Objects.requireNonNull(action, "action");
		readFields(type, condition, Sort.unsorted(), DOCUMENTS_IN_AN_ANSWER, action, fields);
	}

	/** @param answerSize the most documents in 1 answer, or {@link #CHOSEN_BY_THE_DATABASE} */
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

	/** @throws IllegalArgumentException when no field is named */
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

	/** An action that throws must not leave the cursor open in the database. */
	private static void giveEach(FindIterable<Document> read, Consumer<Document> action) {
		try (MongoCursor<Document> documents = read.cursor()) {
			documents.forEachRemaining(action);
		}
	}

	/** The number of documents of the current tenant that match the condition. */
	public long count(Class<? extends TenantDocument> type, Criteria condition) {
		return count(type, condition, new CountOptions());
	}

	/**
	 * The number of documents of the current tenant that match the condition, up to a limit, for a caller that only compares
	 * the number with this limit. The database stops at the limit. With fewer matching documents, it examines as many
	 * documents as {@link #count(Class, Criteria)} does.
	 *
	 * @param most the largest number that the caller needs, 1 or more
	 * @return the number of matching documents, or {@code most} when more documents match
	 * @throws IllegalArgumentException when {@code most} is below 1: the database client takes such a value as no limit
	 */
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

	/**
	 * Stores a new document of the current tenant.
	 *
	 * @return the stored document, with the ID that the database gave it
	 * @throws IllegalArgumentException when the document holds no tenant, or a tenant other than the current one
	 */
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

	/**
	 * Changes each document of the current tenant that matches the condition.
	 *
	 * @return the number of documents that match the condition, also the ones that held the new values already
	 * @throws IllegalArgumentException when the change sets, removes or renames the field
	 *                                  {@value TenantDocument#TENANT_ID}, or renames another field to it, and when
	 *                                  the change has array filters, which this access does not apply
	 */
	public long update(Class<? extends TenantDocument> type, Criteria condition, Update change) {
		Objects.requireNonNull(change, "change");
		Scope scope = scope(type, condition);
		Document mappedChange = mappedChangeOf(scope, type, change);
		Long matched = scope.store().template().execute(type,
				collection -> collection.updateMany(scope.filter(), mappedChange).getMatchedCount());
		return Objects.requireNonNull(matched, "matched");
	}

	/**
	 * Changes the first document of the current tenant that matches the condition, and gives that document as it was
	 * before the change, in 1 operation of the database: the document that the caller gets is exactly the document that
	 * this change changed, also when another write changes the same document at the same time.
	 *
	 * @return the document before the change, or nothing when no document of the current tenant matches the condition
	 * @throws IllegalArgumentException when the change sets, removes or renames the field
	 *                                  {@value TenantDocument#TENANT_ID}, or renames another field to it, and when
	 *                                  the change has array filters, which this access does not apply
	 * @throws org.springframework.dao.DuplicateKeyException when a unique index refuses the change; the document is then as
	 *                                                       it was
	 */
	public <T extends TenantDocument> Optional<T> findAndModify(Class<T> type, Criteria condition, Update change) {
		Objects.requireNonNull(change, "change");
		Scope scope = scope(type, condition);
		Document mappedChange = mappedChangeOf(scope, type, change);
		Document before = scope.store().template()
			.execute(type, collection -> collection.findOneAndUpdate(scope.filter(), mappedChange));
		return Optional.ofNullable(before).map(document -> scope.store().read(type, document));
	}

	/**
	 * Reads and deletes the first document of the current tenant that matches the condition, in 1 operation of the
	 * database: of 2 calls for 1 document, only 1 gets it.
	 *
	 * @return the deleted document, or nothing when no document of the current tenant matches the condition
	 */
	public <T extends TenantDocument> Optional<T> findAndDelete(Class<T> type, Criteria condition) {
		Scope scope = scope(type, condition);
		Document taken = scope.store().template()
			.execute(type, collection -> collection.findOneAndDelete(scope.filter()));
		return Optional.ofNullable(taken).map(document -> scope.store().read(type, document));
	}

	/**
	 * Deletes each document of the current tenant that matches the condition.
	 *
	 * @return the number of deleted documents
	 */
	public long delete(Class<? extends TenantDocument> type, Criteria condition) {
		Scope scope = scope(type, condition);
		Long deleted = scope.store().template()
			.execute(type, collection -> collection.deleteMany(scope.filter()).getDeletedCount());
		return Objects.requireNonNull(deleted, "deleted");
	}

	/** The store of the database of the current tenant and the condition limited to that tenant, mapped. */
	private Scope scope(Class<? extends TenantDocument> type, Criteria condition) {
		Objects.requireNonNull(condition, "condition");
		TenantId tenant = currentTenant.get();
		// The condition stays a separate clause: a tenant ID in it can narrow the result, never widen it.
		Query query = new Query(where(TenantDocument.TENANT_ID).is(tenant.value()).andOperator(condition));
		Store store = storeOf(tenant, type);
		return new Scope(store, store.mapQuery(type, query));
	}

	/**
	 * The change as the database gets it, after the checks that keep a document with its tenant.
	 *
	 * @throws IllegalArgumentException when the change names the field {@value TenantDocument#TENANT_ID} or has array
	 *                                  filters
	 */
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

	/**
	 * Reads the change as the driver sends it, not only the keys that {@link Update#modifies} knows: a change made from
	 * a document can hold a plain map for an operator, and its keys are then not known. Each key under an operator
	 * names a field that the operator sets, removes or renames; a rename names the new field in its value.
	 */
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

	/** The field of the tenant ID, or a path inside it. */
	private static boolean namesTenantId(Object field) {
		return field instanceof String name
				&& (name.equals(TenantDocument.TENANT_ID) || name.startsWith(TenantDocument.TENANT_ID + "."));
	}

	/** The only way to a store, so no operation comes before the indexes of its collection. */
	private Store storeOf(TenantId tenant, Class<? extends TenantDocument> type) {
		Store store = stores.computeIfAbsent(connections.resolve(tenant), connection -> Store.of(new MongoTemplate(
				MongoClientFactory.databaseFactory(clients.clientFor(connection), connection.databaseName()))));
		store.makeTheIndexesOf(type);
		return store;
	}

	/**
	 * The template of 1 database with the mappers of its converter. The mappers give a condition and a change the same
	 * form in the database that the operations of the template give them.
	 *
	 * @param indexes     reads the index annotations of a document type
	 * @param withIndexes each document type whose collection has its indexes in this database
	 */
	private record Store(MongoTemplate template, QueryMapper queries, UpdateMapper changes, IndexResolver indexes,
			Set<Class<?>> withIndexes) {

		static Store of(MongoTemplate template) {
			MongoConverter converter = template.getConverter();
			return new Store(template, new QueryMapper(converter), new UpdateMapper(converter),
					IndexResolver.create(converter.getMappingContext()), ConcurrentHashMap.newKeySet());
		}

		/**
		 * Returns when the collection has each index. 2 first operations at the same time both ask the database, which makes
		 * an index 1 time and lets the 2 of them wait for it. After a failure, the next operation asks again.
		 */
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

		/** @throws MappingException when the document lacks fields or has fields of the wrong type */
		<T> T read(Class<T> type, Document document) {
			return StoredDocuments.read(template.getConverter(), type, document);
		}

		private MongoPersistentEntity<?> entityOf(Class<?> type) {
			return template.getConverter().getMappingContext().getPersistentEntity(type);
		}

	}

	/** The store of the database of the current tenant and the mapped condition with the tenant clause. */
	private record Scope(Store store, Document filter) {
	}

}
