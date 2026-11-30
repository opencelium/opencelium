package io.opencelium.core.secrets.keys;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.query.Criteria;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The part of the DEK access that keeps the wrapped DEK of the current tenant. The wrapped DEK is a tenant document of
 * the {@code keys} collection of the database of its tenant, and this class reads and writes it only through the
 * tenant-document access. It gives the wrapped DEK; {@link DekAccess} unwraps it for the operation.
 * <p>
 * The tenant gets its first DEK at its first use. When the insert of a DEK is refused as a duplicate, another core
 * instance stored the first DEK first, and this class reads that DEK. Only the unique index on the tenant ID and the
 * DEK version refuses a duplicate, and the loader of the signing key makes that index only in the database that the
 * yml file names. Thus 2 core instances that make the first DEK of a tenant at the same time end with 1 DEK only where
 * the {@code keys} collection of the tenant is in that database, as in the self-host mode. In another database the 2
 * inserts can both succeed.
 */
final class TenantDeks {

	static final int FIRST_VERSION = 1;

	private final CurrentTenant currentTenant;

	private final TenantDocuments documents;

	private final DekWrapper wrapper;

	private final RootKey rootKey;

	private final Clock clock;

	private final SecureRandom random = new SecureRandom();

	TenantDeks(CurrentTenant currentTenant, TenantDocuments documents, DekWrapper wrapper, RootKey rootKey,
			Clock clock) {
		this.currentTenant = currentTenant;
		this.documents = documents;
		this.wrapper = wrapper;
		this.rootKey = rootKey;
		this.clock = clock;
	}

	/**
	 * The wrapped DEK of the newest version of the owner. The owner gets its first DEK here when it has none.
	 *
	 * @throws io.opencelium.core.tenant.NoCurrentTenantException when no tenant is bound
	 * @throws IllegalArgumentException                           when the owner is not the current tenant
	 */
	WrappedDek newestOrMade(TenantId owner) {
		requireCurrentTenant(owner);
		return newest().orElseGet(() -> made(owner));
	}

	/**
	 * The wrapped DEK of the owner in the given version. It makes no DEK.
	 *
	 * @throws io.opencelium.core.tenant.NoCurrentTenantException when no tenant is bound
	 * @throws IllegalArgumentException                           when the owner is not the current tenant
	 * @throws IllegalStateException                              when the owner has no DEK in that version
	 */
	WrappedDek ofVersion(TenantId owner, int version) {
		requireCurrentTenant(owner);
		return documents.findOne(WrappedDek.class, where(WrappedDek.DEK_VERSION).is(version))
			.orElseThrow(() -> new IllegalStateException(
					"No data key of version " + version + " exists for the owner " + owner.value() + "."));
	}

	/** The tenant-document access has no sort, and a tenant has few DEK versions. */
	private Optional<WrappedDek> newest() {
		return documents.find(WrappedDek.class, new Criteria())
			.stream()
			.max(Comparator.comparingInt(WrappedDek::dekVersion));
	}

	/** The plaintext of the new DEK stays in this method and is zeroed before it ends. */
	private WrappedDek made(TenantId tenant) {
		byte[] dek = new byte[DekWrapper.DEK_LENGTH];
		random.nextBytes(dek);
		try {
			return documents.insert(wrapper.wrap(rootKey, tenant, FIRST_VERSION, dek, clock.instant()));
		}
		catch (DuplicateKeyException ex) {
			return newest().orElseThrow(() -> ex);
		}
		finally {
			Arrays.fill(dek, (byte) 0);
		}
	}

	private void requireCurrentTenant(TenantId owner) {
		TenantId current = currentTenant.get();
		if (!current.equals(owner)) {
			throw new IllegalArgumentException("The owner '" + owner + "' is not the current tenant '" + current
					+ "': the data key of a tenant is available only for the current tenant.");
		}
	}

}
