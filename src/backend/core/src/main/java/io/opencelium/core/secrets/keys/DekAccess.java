package io.opencelium.core.secrets.keys;

import java.util.Arrays;

import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.mongo.StoredDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

public final class DekAccess {

	private static final String TENANT_ID = "tenantId";

	private final MongoTemplate mongo;

	private final TenantDeks tenantDeks;

	private final DekWrapper wrapper;

	private final RootKey rootKey;

	DekAccess(MongoTemplate mongo, TenantDeks tenantDeks, DekWrapper wrapper, RootKey rootKey) {
		this.mongo = mongo;
		this.tenantDeks = tenantDeks;
		this.wrapper = wrapper;
		this.rootKey = rootKey;
	}

	public <T> T use(TenantId owner, DekUse<T> operation) {
		if (!TenantId.SYSTEM.equals(owner)) {
			return use(tenantDeks.newestOrMade(owner), operation);
		}
		WrappedDek wrapped = newestSystemWrapped();
		if (wrapped == null) {
			throw new IllegalStateException("No data key exists for the owner " + owner.value() + ".");
		}
		return use(wrapped, operation);
	}

	public <T> T use(TenantId owner, int version, DekUse<T> operation) {
		if (!TenantId.SYSTEM.equals(owner)) {
			return use(tenantDeks.ofVersion(owner, version), operation);
		}
		WrappedDek wrapped = storedWrapped(Query.query(
				where(TENANT_ID).is(owner.value()).and(WrappedDek.DEK_VERSION).is(version)));
		if (wrapped == null) {
			throw new IllegalStateException(
					"No data key of version " + version + " exists for the owner " + owner.value() + ".");
		}
		return use(wrapped, operation);
	}

	WrappedDek newestSystemWrapped() {
		return storedWrapped(Query.query(where(TENANT_ID).is(TenantId.SYSTEM.value()))
			.with(Sort.by(Sort.Direction.DESC, WrappedDek.DEK_VERSION))
			.limit(1));
	}

	/** For the system data key only: this read has no tenant limit, and a tenant can have its own database. */
	private WrappedDek storedWrapped(Query query) {
		Document stored = mongo.findOne(query, Document.class, WrappedDek.COLLECTION);
		return stored == null ? null : StoredDocuments.read(mongo.getConverter(), WrappedDek.class, stored);
	}

	private <T> T use(WrappedDek wrapped, DekUse<T> operation) {
		byte[] dek = wrapper.unwrap(rootKey, wrapped);
		try {
			return operation.apply(wrapped.dekVersion(), dek);
		}
		finally {
			Arrays.fill(dek, (byte) 0);
		}
	}

	/** The DEK is zeroed after the operation, so the operation must not keep it. */
	@FunctionalInterface
	public interface DekUse<T> {

		T apply(int version, byte[] dek);

	}

}
