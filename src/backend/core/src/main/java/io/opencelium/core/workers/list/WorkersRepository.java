package io.opencelium.core.workers.list;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/// The database deletes an expired worker only some time after its end, so each read leaves it out itself.
@Repository
class WorkersRepository implements InitializingBean {

	private static final String EXPIRES_AT_TTL = "expiresAt_ttl";

	private final MongoTemplate mongo;

	WorkersRepository(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	@Override
	public void afterPropertiesSet() {
		mongo.indexOps(WorkerDocument.class).createIndex(new Index().on(WorkerDocument.EXPIRES_AT, Sort.Direction.ASC)
				.expire(Duration.ZERO).named(EXPIRES_AT_TTL));
	}

	List<WorkerDocument> findListed(Instant at) {
		return mongo.find(Query.query(listedAt(at)), WorkerDocument.class);
	}

	long countListed(Instant at) {
		return mongo.count(Query.query(listedAt(at)), WorkerDocument.class);
	}

	/// False when the list has no such worker, or when its number is not lower.
	boolean updateListed(WorkerDocument worker, Instant at) {
		Query older = Query.query(olderThan(worker).and(WorkerDocument.EXPIRES_AT).gt(at));
		return mongo.updateFirst(older, allFieldsOf(worker), WorkerDocument.class).getMatchedCount() > 0;
	}

	/// Inserts the worker, or replaces its document with a lower number. With the same or a higher number, it changes
	/// nothing.
	void keepIfNewer(WorkerDocument worker) {
		try {
			mongo.upsert(Query.query(olderThan(worker)), allFieldsOf(worker), WorkerDocument.class);
		}
		catch (DuplicateKeyException _) {
			// The condition did not match the stored document, so the upsert tried to insert a second one.
		}
	}

	private static Criteria listedAt(Instant at) {
		return where(WorkerDocument.EXPIRES_AT).gt(at);
	}

	private static Criteria olderThan(WorkerDocument worker) {
		return where(WorkerDocument.ID).is(worker.id()).and(WorkerDocument.NUMBER).lt(worker.number());
	}

	private static Update allFieldsOf(WorkerDocument worker) {
		return new Update().set(WorkerDocument.NAME, worker.name())
			.set(WorkerDocument.VERSION, worker.version())
			.set(WorkerDocument.ENCRYPTION_KEY, worker.encryptionKey())
			.set(WorkerDocument.VERIFICATION_KEY, worker.verificationKey())
			.set(WorkerDocument.NUMBER, worker.number())
			.set(WorkerDocument.LAST_HEARTBEAT_AT, worker.lastHeartbeatAt())
			.set(WorkerDocument.EXPIRES_AT, worker.expiresAt());
	}

}
