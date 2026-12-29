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

	WrappedDek newestOrMade(TenantId owner) {
		requireCurrentTenant(owner);
		return newest().orElseGet(() -> made(owner));
	}

	WrappedDek ofVersion(TenantId owner, int version) {
		requireCurrentTenant(owner);
		return documents.findOne(WrappedDek.class, where(WrappedDek.DEK_VERSION).is(version))
			.orElseThrow(() -> new IllegalStateException(
					"No data key of version " + version + " exists for the owner " + owner.value() + "."));
	}

	private Optional<WrappedDek> newest() {
		return documents.find(WrappedDek.class, new Criteria())
			.stream()
			.max(Comparator.comparingInt(WrappedDek::dekVersion));
	}

	/**
	 * Only the unique index refuses a second first DEK, also for 2 requests in 1 core app, and it is only in the
	 * database that the yml file names. In another database both inserts can be successful, and a later read can take
	 * the wrong DEK.
	 */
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
