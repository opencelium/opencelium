package io.opencelium.core.workers.list;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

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

/// An added worker has no end time. The database deletes an expired new one only some time after its end, so each read
/// leaves it out itself. Each change is 1 conditional write, so that it stays correct with more than 1 core instance.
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

	/// The added workers, and the new ones before their end time.
	List<WorkerDocument> findListed(Instant at) {
		return mongo.find(Query.query(new Criteria().orOperator(added(), newAt(at))), WorkerDocument.class);
	}

	long countNew(Instant at) {
		return mongo.count(Query.query(newAt(at)), WorkerDocument.class);
	}

	/// False when the list has no such new worker, or when its number is not lower.
	boolean updateNew(WorkerDocument worker, Instant at) {
		return update(olderThan(worker).and(WorkerDocument.EXPIRES_AT).gt(at), allFieldsOf(worker));
	}

	/// As [#updateNew], for an added worker, which gets no end time.
	boolean updateAdded(WorkerDocument worker) {
		return update(olderThan(worker).and(WorkerDocument.EXPIRES_AT).is(null), heartbeatFieldsOf(worker));
	}

	/// Inserts the new worker, or replaces a new one with a lower number, also after its end time. With the same or a
	/// higher number, and for an added worker, it changes nothing.
	void keepIfNewer(WorkerDocument worker) {
		try {
			mongo.upsert(Query.query(olderThan(worker).and(WorkerDocument.EXPIRES_AT).ne(null)), allFieldsOf(worker),
					WorkerDocument.class);
		}
		catch (DuplicateKeyException _) {
			// The condition did not match the stored document, so the upsert tried to insert a second one.
		}
	}

	/// False when the list has no new worker with this ID and this name. A heartbeat can change the name after the caller
	/// compared it with the other names.
	boolean markAdded(String id, String name, Instant at) {
		return update(where(WorkerDocument.ID).is(id).and(WorkerDocument.NAME).is(name).and(WorkerDocument.EXPIRES_AT).gt(at),
				new Update().unset(WorkerDocument.EXPIRES_AT));
	}

	/// Gives the removed worker, and nothing when the list did not have it.
	Optional<WorkerDocument> removeListed(String id, Instant at) {
		Criteria listed = where(WorkerDocument.ID).is(id).orOperator(added(), newAt(at));
		return Optional.ofNullable(mongo.findAndRemove(Query.query(listed), WorkerDocument.class));
	}

	private boolean update(Criteria condition, Update change) {
		return mongo.updateFirst(Query.query(condition), change, WorkerDocument.class).getMatchedCount() > 0;
	}

	private static Criteria added() {
		return where(WorkerDocument.EXPIRES_AT).is(null);
	}

	private static Criteria newAt(Instant at) {
		return where(WorkerDocument.EXPIRES_AT).gt(at);
	}

	private static Criteria olderThan(WorkerDocument worker) {
		return where(WorkerDocument.ID).is(worker.id()).and(WorkerDocument.NUMBER).lt(worker.number());
	}

	private static Update allFieldsOf(WorkerDocument worker) {
		return heartbeatFieldsOf(worker).set(WorkerDocument.EXPIRES_AT, worker.expiresAt());
	}

	private static Update heartbeatFieldsOf(WorkerDocument worker) {
		return new Update().set(WorkerDocument.NAME, worker.name())
			.set(WorkerDocument.VERSION, worker.version())
			.set(WorkerDocument.ENCRYPTION_KEY, worker.encryptionKey())
			.set(WorkerDocument.VERIFICATION_KEY, worker.verificationKey())
			.set(WorkerDocument.NUMBER, worker.number())
			.set(WorkerDocument.LAST_HEARTBEAT_AT, worker.lastHeartbeatAt())
			.set(WorkerDocument.CORE_ID, worker.coreId());
	}

}
