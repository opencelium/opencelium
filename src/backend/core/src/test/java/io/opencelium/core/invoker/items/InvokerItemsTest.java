package io.opencelium.core.invoker.items;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.core.invoker.store.InvokerService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * The items for the read of a connector give the name, the access and the required flag of each item of the config of
 * the invoker, in the order of the invoker, and no default value. A private item is never required, and a missing flag
 * {@code required} is {@code false}. A key that no invoker has gives no item.
 */
class InvokerItemsTest {

	private static final String INVOKER_KEY = "invoker-1";

	private final InvokerService invokers = mock(InvokerService.class);

	private final InvokerItems items = new InvokerItems(invokers);

	@Test
	void itemsForConnectorReadGivesTheNameTheAccessAndTheRequiredFlagWithoutTheDefaultValueOfEachItem() {
		given(invokers.readConfigWithoutAccessLevel(INVOKER_KEY)).willReturn(List.of(
				new ConfigItem("url", "public", true, null, null, "https://desk.example.com"),
				new ConfigItem("apiKey", "protected", true, null, null, null),
				new ConfigItem("team", "public", null, null, null, "blue"),
				new ConfigItem("token", "private", true, null, null, "computed")));

		List<InvokerItem> read = items.itemsForConnectorRead(INVOKER_KEY);

		assertThat(read).containsExactly(new InvokerItem("url", ItemAccess.PUBLIC, true, null),
				new InvokerItem("apiKey", ItemAccess.PROTECTED, true, null),
				new InvokerItem("team", ItemAccess.PUBLIC, false, null),
				new InvokerItem("token", ItemAccess.PRIVATE, false, null));
	}

	@Test
	void itemsForConnectorReadGivesNoItemWhenNoInvokerHasTheKey() {
		given(invokers.readConfigWithoutAccessLevel(INVOKER_KEY)).willReturn(List.of());

		assertThat(items.itemsForConnectorRead(INVOKER_KEY)).isEmpty();
	}

	@Test
	void itemsForConnectorReadThrowsIllegalStateWhenAnItemHasNoKnownAccess() {
		given(invokers.readConfigWithoutAccessLevel(INVOKER_KEY))
			.willReturn(List.of(new ConfigItem("url", "hidden", false, null, null, null)));

		assertThatThrownBy(() -> items.itemsForConnectorRead(INVOKER_KEY))
			.isExactlyInstanceOf(IllegalStateException.class)
			.hasMessageNotContaining("hidden");
	}

}
