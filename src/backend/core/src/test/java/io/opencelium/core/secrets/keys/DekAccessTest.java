package io.opencelium.core.secrets.keys;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.bson.Document;
import org.bson.types.Binary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mapping.MappingException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.NoCurrentTenantException;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.util.Throwables.getStackTrace;

/**
 * The DEK of an owner is available for 1 operation and is zeroed after it. The system DEK exists from the first start.
 * The DEK of the current tenant is made at its first use, and a use of a DEK version that does not exist stops the
 * operation; an owner that is not the current tenant stops it too. The steps of a tenant run through the tenant runner
 * for the self-host tenant; each test starts without a DEK of a tenant. A stored system DEK that lacks a field or has a
 * field of the wrong type stops the operation with an exception that holds no stored value.
 */
@MongoIntegrationTest
class DekAccessTest {

	private static final TenantId TENANT = TenantId.SELF_HOST;

	private static final String TENANT_ID = "tenantId";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, DekAccessTest.class, () -> dataDir);
	}

	@Autowired
	DekAccess dekAccess;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	DekWrapper wrapper;

	@Autowired
	RootKey rootKey;

	@Autowired
	TenantRunner tenantRunner;

	@BeforeEach
	void removeTheDeksOfTheTenants() {
		mongo.remove(Query.query(Criteria.where(TENANT_ID).ne(TenantId.SYSTEM.value())), WrappedDek.class);
	}

	@Test
	void useGivesTheSystemDekWhenTheOwnerIsSystem() {
		byte[] systemDek = wrapper.unwrap(rootKey, mongo.findOne(Query.query(Criteria.where("tenantId").is("system")),
				WrappedDek.class));
		var given = new AtomicReference<byte[]>();

		int version = dekAccess.use(TenantId.SYSTEM, (dekVersion, dek) -> {
			assertThat(dek).as("the unwrapped system DEK").isEqualTo(systemDek);
			given.set(dek);
			return dekVersion;
		});

		assertThat(version).isEqualTo(1);
		assertThat(given.get()).as("the DEK after the operation").isEqualTo(new byte[32]);
		int byVersion = dekAccess.use(TenantId.SYSTEM, 1, (dekVersion, dek) -> dekVersion);
		assertThat(byVersion).as("the version of the DEK of version 1").isEqualTo(1);
	}

	@Test
	void useZeroesTheDekWhenTheOperationFails() {
		var given = new AtomicReference<byte[]>();

		assertThatThrownBy(() -> dekAccess.use(TenantId.SYSTEM, (dekVersion, dek) -> {
			given.set(dek);
			throw new IllegalArgumentException("the operation failed");
		})).isInstanceOf(IllegalArgumentException.class);

		assertThat(given.get()).as("the DEK after the failed operation").isEqualTo(new byte[32]);
	}

	@Test
	void useMakesTheDekOfTheTenantWhenTheCurrentTenantHasNone() {
		var given = new AtomicReference<byte[]>();
		var copy = new AtomicReference<byte[]>();

		int version = inTheTenant(() -> dekAccess.use(TENANT, (dekVersion, dek) -> {
			given.set(dek);
			copy.set(dek.clone());
			return dekVersion;
		}));

		assertThat(version).isEqualTo(1);
		WrappedDek made = singleWrappedDekOfTheTenant();
		assertThat(made.dekVersion()).isEqualTo(1);
		assertThat(wrapper.unwrap(rootKey, made)).as("the stored DEK of the tenant").isEqualTo(copy.get());
		assertThat(copy.get()).as("the DEK of the tenant").hasSize(32).isNotEqualTo(systemDek());
		assertThat(given.get()).as("the DEK after the operation").isEqualTo(new byte[32]);
	}

	@Test
	void useGivesTheStoredDekOfTheTenantWhenTheCurrentTenantHasOne() {
		byte[] stored = new byte[32];
		new SecureRandom().nextBytes(stored);
		WrappedDek wrapped = mongo.insert(wrapper.wrap(rootKey, TENANT, 1, stored, Instant.now()));

		byte[] newest = inTheTenant(() -> dekAccess.use(TENANT, (dekVersion, dek) -> dek.clone()));
		byte[] byVersion = inTheTenant(() -> dekAccess.use(TENANT, 1, (dekVersion, dek) -> dek.clone()));

		assertThat(newest).as("the DEK of the newest version").isEqualTo(stored);
		assertThat(byVersion).as("the DEK of version 1").isEqualTo(stored);
		assertThat(singleWrappedDekOfTheTenant().id()).as("the stored DEK of the tenant").isEqualTo(wrapped.id());
	}

	@Test
	void useThrowsIllegalStateExceptionWhenTheTenantHasNoDekOfTheVersion() {
		assertThatThrownBy(() -> inTheTenant(() -> dekAccess.use(TENANT, 1, (dekVersion, dek) -> dekVersion)))
				.as("a use of version 1 before the tenant has a DEK").isExactlyInstanceOf(IllegalStateException.class);
		assertThat(wrappedDeksOfTheTenant()).as("the DEKs of the tenant after a use of a version").isEmpty();
		inTheTenant(() -> dekAccess.use(TENANT, (dekVersion, dek) -> dekVersion));

		assertThatThrownBy(() -> inTheTenant(() -> dekAccess.use(TENANT, 2, (dekVersion, dek) -> dekVersion)))
				.as("a use of version 2 of the tenant").isExactlyInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> dekAccess.use(TenantId.SYSTEM, 2, (dekVersion, dek) -> dekVersion))
				.as("a use of version 2 of the installation").isExactlyInstanceOf(IllegalStateException.class);
		assertThat(wrappedDeksOfTheTenant()).as("the DEKs of the tenant").hasSize(1);
	}

	@Test
	void useThrowsIllegalArgumentExceptionWhenTheOwnerIsNotTheCurrentTenant() {
		TenantId other = TenantId.of("tenant-a");
		byte[] otherDek = new byte[32];
		new SecureRandom().nextBytes(otherDek);
		mongo.insert(wrapper.wrap(rootKey, other, 1, otherDek, Instant.now()));

		assertThatIllegalArgumentException()
				.isThrownBy(() -> inTheTenant(() -> dekAccess.use(other, (dekVersion, dek) -> dekVersion)))
				.withMessageContaining(other.value());
		assertThatIllegalArgumentException()
				.isThrownBy(() -> inTheTenant(() -> dekAccess.use(other, 1, (dekVersion, dek) -> dekVersion)))
				.withMessageContaining(other.value());
		assertThat(wrappedDeksOfTheTenant()).as("the DEKs of the current tenant").isEmpty();
	}

	@Test
	void useThrowsNoCurrentTenantExceptionWhenNoTenantIsBound() {
		assertThatExceptionOfType(NoCurrentTenantException.class)
				.isThrownBy(() -> dekAccess.use(TENANT, (dekVersion, dek) -> dekVersion));

		assertThat(wrappedDeksOfTheTenant()).as("the DEKs of the tenant").isEmpty();
	}

	/** Spring Data writes the bytes of a document that it cannot read as hexadecimal numbers. */
	@Test
	void useStopsWithoutTheCiphertextInTheExceptionWhenTheSystemDekLacksAField() {
		Document stored = storedSystemDek();
		String ciphertext = HexFormat.of().formatHex(stored.get("ciphertext", Binary.class).getData());

		withTheChangedSystemDek(new Document("$unset", new Document(WrappedDek.DEK_VERSION, 1)),
				() -> assertThatExceptionOfType(MappingException.class)
					.isThrownBy(() -> dekAccess.use(TenantId.SYSTEM, (dekVersion, dek) -> dekVersion))
					.withMessageContaining("WrappedDek")
					.withNoCause()
					.satisfies(failure -> assertThat(getStackTrace(failure)).doesNotContain(ciphertext)));
	}

	/** The DEK keeps its version, so that the use of the version finds it. */
	@Test
	void useOfAVersionStopsWithoutTheStoredValueInTheExceptionWhenAFieldOfTheSystemDekHasTheWrongType() {
		String marker = "DekDamageMarker3Rt";

		withTheChangedSystemDek(new Document("$set", new Document("createdAt", marker)),
				() -> assertThatExceptionOfType(MappingException.class)
					.isThrownBy(() -> dekAccess.use(TenantId.SYSTEM, 1, (dekVersion, dek) -> dekVersion))
					.withMessageContaining("WrappedDek")
					.withNoCause()
					.satisfies(failure -> assertThat(getStackTrace(failure)).doesNotContain(marker)));
	}

	/** Puts the system DEK back after the step: the tests of this class share it. */
	private void withTheChangedSystemDek(Document change, Runnable step) {
		Document stored = storedSystemDek();
		var byId = new Document("_id", stored.get("_id"));
		assertThat(mongo.getCollection(WrappedDek.COLLECTION).updateOne(byId, change).getModifiedCount())
			.as("the changed system DEK").isEqualTo(1L);
		try {
			step.run();
		}
		finally {
			mongo.getCollection(WrappedDek.COLLECTION).replaceOne(byId, stored);
		}
	}

	private Document storedSystemDek() {
		return mongo.getCollection(WrappedDek.COLLECTION)
			.find(new Document(TENANT_ID, TenantId.SYSTEM.value()))
			.first();
	}

	private <T> T inTheTenant(Supplier<T> step) {
		return TenantTasks.call(tenantRunner, TENANT, step);
	}

	/** The wrapped DEKs of the tenant in the {@code keys} collection, read with the plain template. */
	private List<WrappedDek> wrappedDeksOfTheTenant() {
		return mongo.find(Query.query(Criteria.where(TENANT_ID).is(TENANT.value())), WrappedDek.class);
	}

	private WrappedDek singleWrappedDekOfTheTenant() {
		List<WrappedDek> found = wrappedDeksOfTheTenant();
		assertThat(found).as("the DEKs of the tenant").hasSize(1);
		return found.getFirst();
	}

	private byte[] systemDek() {
		return wrapper.unwrap(rootKey,
				mongo.findOne(Query.query(Criteria.where(TENANT_ID).is(TenantId.SYSTEM.value())), WrappedDek.class));
	}

}
