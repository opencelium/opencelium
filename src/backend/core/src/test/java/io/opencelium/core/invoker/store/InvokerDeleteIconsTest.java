package io.opencelium.core.invoker.store;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.SubjectIconService;
import io.opencelium.core.invoker.check.InvokerCheckService;
import io.opencelium.core.user.UsernameLookup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * The delete of an invoker deletes its icon after the invoker, and only the icon of an invoker that is gone. The
 * conditional delete of the invoker storage tells how many invokers it deleted. A delete of a list that deleted as many
 * invokers as it has keys deletes the icon of each key, without a read of the stored invokers. A delete that deleted
 * fewer, because the sender lost its access level between the examination and the delete, or because another delete
 * removed an invoker first, reads which keys an invoker of the tenant still has, and deletes only the icons of the other
 * keys: an invoker that stays keeps its icon. The delete of 1 invoker deletes its icon only when its conditional delete
 * deleted the invoker.
 * <p>
 * The invoker storage, the access control and the icons are mocks. The sender owns each invoker of the list and has the
 * access level {@code admin} on it, so that the examination of the access lets each delete through.
 */
class InvokerDeleteIconsTest {

	private static final String SENDER_ID = "6750a1b2c3d4e5f6a7b8c9d0";

	private static final UserPrincipal SENDER = new UserPrincipal(SENDER_ID, TenantId.SELF_HOST, "session-1", Set.of());

	private static final AccessRule OWNED = new AccessRule(SENDER_ID, List.of());

	private static final List<String> KEYS = List.of("key-1", "key-2", "key-3");

	private final InvokerRepository invokers = mock(InvokerRepository.class);

	private final ResourceAccess access = mock(ResourceAccess.class);

	private final SubjectIconService icons = mock(SubjectIconService.class);

	private final InvokerService service = new InvokerService(mock(InvokerCheckService.class), invokers,
			mock(UsernameLookup.class), access, icons, List.of());

	@BeforeEach
	void letTheSenderDeleteEachInvokerOfTheList() {
		when(invokers.findAccessIdentitiesByKeys(SENDER_ID, KEYS)).thenReturn(KEYS.stream()
			.map(key -> new InvokerAccessIdentity(new InvokerIdentity(key, "Invoker " + key), OWNED))
			.toList());
		when(invokers.findAccessRevisionByKey(SENDER_ID, KEYS.get(0)))
			.thenReturn(Optional.of(new InvokerAccessRevision(OWNED, 1)));
		when(access.levelOf(eq(SENDER_ID), any())).thenReturn(Optional.of(AccessLevel.ADMIN));
		when(access.require(eq(SENDER_ID), any(), eq(AccessLevel.DELETE))).thenReturn(Optional.of(AccessLevel.ADMIN));
	}

	@Test
	void deleteManyDeletesTheIconOfEachKeyWhenTheConditionalDeleteDeletesEachInvoker() {
		when(invokers.deleteWithAccessByKeys(SENDER_ID, KEYS)).thenReturn(3L);

		List<String> refused = service.deleteMany(SENDER, KEYS);

		assertThat(refused).as("the keys without an invoker for the sender").isEmpty();
		verify(icons).deleteAll(IconKind.INVOKERS, KEYS);
		verify(invokers, never()).findExistingKeys(anyCollection());
		verifyNoMoreInteractions(icons);
	}

	@Test
	void deleteManyKeepsTheIconOfAnInvokerThatStaysWhenTheConditionalDeleteMissesIt() {
		when(invokers.deleteWithAccessByKeys(SENDER_ID, KEYS)).thenReturn(2L);
		when(invokers.findExistingKeys(KEYS)).thenReturn(Set.of("key-2"));

		service.deleteMany(SENDER, KEYS);

		verify(icons).deleteAll(IconKind.INVOKERS, List.of("key-1", "key-3"));
		verifyNoMoreInteractions(icons);
	}

	@Test
	void deleteManyDeletesTheIconOfEachKeyWhenAnotherDeleteRemovedAnInvokerOfTheListFirst() {
		when(invokers.deleteWithAccessByKeys(SENDER_ID, KEYS)).thenReturn(2L);
		when(invokers.findExistingKeys(KEYS)).thenReturn(Set.of());

		service.deleteMany(SENDER, KEYS);

		verify(icons).deleteAll(IconKind.INVOKERS, KEYS);
		verifyNoMoreInteractions(icons);
	}

	@Test
	void deleteKeepsTheIconWhenTheConditionalDeleteDeletesNoInvoker() {
		when(invokers.deleteWithAccessByKeys(SENDER_ID, List.of(KEYS.get(0)))).thenReturn(0L);

		boolean deleted = service.delete(SENDER, KEYS.get(0));

		assertThat(deleted).as("the result of the delete").isFalse();
		verifyNoMoreInteractions(icons);
	}

}
