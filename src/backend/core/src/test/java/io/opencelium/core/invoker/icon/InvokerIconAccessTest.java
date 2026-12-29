package io.opencelium.core.invoker.icon;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.icon.IconOperation;
import io.opencelium.core.invoker.store.InvokerService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The access rule of the icons of the invokers. The path names the invoker by its invoker key, and the subject is that
 * invoker key. An OpenCelium user with the access level {@code view} reads the icon, and a change of the icon needs the
 * access level {@code edit}: the change of a user with {@code view} gets the access-denied exception of the access
 * control, which the access-denied handler answers with 403. An OpenCelium user without an access level on the invoker
 * gets no subject, for a read and for a change, the same as for an invoker key that no invoker of the current tenant
 * has, so that the endpoint answers with 404 as for an invoker without an icon.
 * <p>
 * The invokers are a stub of the access-checked reads of the invoker storage, with 1 invoker of the tenant: its owner
 * has the access level {@code admin}, an OpenCelium user with an ACL entry has {@code view}, and a third OpenCelium
 * user has no access level. As the invoker storage does, the read for {@code edit} refuses the user with {@code view}
 * with the access-denied exception, and both reads give nothing for an invoker without an access level.
 */
class InvokerIconAccessTest {

	/** An invoker key of the form of core: 128 random bits in base64url. */
	private static final String KEY = "q3Vb0cX9n2T5k8LmZp1rWg";

	/** The invoker key of no invoker of the tenant. */
	private static final String UNKNOWN_KEY = "Hn4sYt7Ue2Ka9Wq0Lm5xPc";

	private static final String OWNER = "6750a1b2c3d4e5f6a7b8c9d0";

	/** An OpenCelium user with an ACL entry at the access level {@code view} on the invoker. */
	private static final String VIEWER = "6750a1b2c3d4e5f6a7b8c9d1";

	/** An OpenCelium user without an access level on the invoker. */
	private static final String STRANGER = "6750a1b2c3d4e5f6a7b8c9d2";

	private final InvokerService invokers = mock(InvokerService.class);

	private final InvokerIconAccess access = new InvokerIconAccess(invokers);

	@BeforeEach
	void storeOneInvokerWithAnOwnerAndAViewer() {
		when(invokers.existsForView(anyString(), anyString())).thenReturn(false);
		when(invokers.existsForChange(anyString(), anyString())).thenReturn(false);
		when(invokers.existsForView(OWNER, KEY)).thenReturn(true);
		when(invokers.existsForChange(OWNER, KEY)).thenReturn(true);
		when(invokers.existsForView(VIEWER, KEY)).thenReturn(true);
		when(invokers.existsForChange(VIEWER, KEY)).thenThrow(new ResourceAccessDeniedException());
	}

	@ParameterizedTest
	@EnumSource(IconOperation.class)
	void subjectOfGivesTheInvokerKeyWhenTheOwnerReadsOrChangesTheIcon(IconOperation operation) {
		assertThat(access.subjectOf(OWNER, KEY, operation)).contains(KEY);
	}

	@Test
	void subjectOfGivesTheInvokerKeyWhenTheSenderWithViewReadsTheIcon() {
		assertThat(access.subjectOf(VIEWER, KEY, IconOperation.READ)).contains(KEY);
	}

	@Test
	void subjectOfThrowsAccessDeniedWhenTheSenderWithViewChangesTheIcon() {
		assertThatThrownBy(() -> access.subjectOf(VIEWER, KEY, IconOperation.CHANGE))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class);
	}

	@ParameterizedTest
	@EnumSource(IconOperation.class)
	void subjectOfGivesNothingWhenTheSenderHasNoAccessLevelOnTheInvoker(IconOperation operation) {
		assertThat(access.subjectOf(STRANGER, KEY, operation)).isEmpty();
	}

	@ParameterizedTest
	@EnumSource(IconOperation.class)
	void subjectOfGivesNothingWhenNoInvokerOfTheTenantHasTheKey(IconOperation operation) {
		assertThat(access.subjectOf(OWNER, UNKNOWN_KEY, operation)).isEmpty();
	}

}
