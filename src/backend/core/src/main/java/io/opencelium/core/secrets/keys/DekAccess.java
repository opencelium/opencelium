package io.opencelium.core.secrets.keys;

import java.util.Arrays;

import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.mongo.StoredDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * Gives the data key (DEK) of an owner for 1 operation: it reads the wrapped DEK, unwraps it with the root key, runs
 * the operation, and zeroes the DEK, also when the operation fails. No caller keeps a DEK.
 * <p>
 * The owner selects where the wrapped DEK is. The installation, the reserved tenant {@code system}, keeps its wrapped
 * DEK in the {@code keys} collection of the database that the yml file names, and this class reads it with its own
 * template, because it belongs to no tenant. The wrapped DEK of a tenant is a tenant document; {@link TenantDeks}
 * reads it through the tenant-document access, and makes it at the first use of the tenant. An owner other than the
 * installation and the current tenant stops the operation.
 */
public final class DekAccess {

	private static final String TENANT_ID = "tenantId";

	private final MongoTemplate mongo;

	private final TenantDeks tenantDeks;

	private final DekWrapper wrapper;

	private final RootKey rootKey;

	/**
	 * @param mongo      the template of the database that the yml file names, for the DEK of the installation
	 * @param tenantDeks the part that keeps the DEK of a tenant
	 */
	DekAccess(MongoTemplate mongo, TenantDeks tenantDeks, DekWrapper wrapper, RootKey rootKey) {
		this.mongo = mongo;
		this.tenantDeks = tenantDeks;
		this.wrapper = wrapper;
		this.rootKey = rootKey;
	}

	/**
	 * Runs the operation with the newest DEK of the owner. A tenant that has no DEK gets its first DEK here; the
	 * installation has its DEK from the first start.
	 *
	 * @throws IllegalStateException    when the installation has no DEK
	 * @throws IllegalArgumentException when the owner is a tenant other than the current tenant
	 * @throws io.opencelium.core.tenant.NoCurrentTenantException when the owner is a tenant and no tenant is bound
	 */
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

	/**
	 * Runs the operation with the DEK of the owner in the given version. It makes no DEK.
	 *
	 * @throws IllegalStateException    when the owner has no DEK in that version
	 * @throws IllegalArgumentException when the owner is a tenant other than the current tenant
	 * @throws io.opencelium.core.tenant.NoCurrentTenantException when the owner is a tenant and no tenant is bound
	 */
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

	/**
	 * The newest wrapped system DEK, or {@code null} when the installation has none. It reads only the DEK of the
	 * installation: the wrapped DEK of a tenant is read through the tenant-document access.
	 */
	WrappedDek newestSystemWrapped() {
		return storedWrapped(Query.query(where(TENANT_ID).is(TenantId.SYSTEM.value()))
			.with(Sort.by(Sort.Direction.DESC, WrappedDek.DEK_VERSION))
			.limit(1));
	}

	/** The first wrapped DEK of the query, or {@code null} when no document matches. */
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

	/** An operation with a DEK. The DEK is zeroed after the operation: the operation does not keep it. */
	@FunctionalInterface
	public interface DekUse<T> {

		/**
		 * @param version the version of the DEK
		 * @param dek     the 32 bytes of the DEK
		 */
		T apply(int version, byte[] dek);

	}

}
