package io.opencelium.core.invoker.items;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.core.invoker.store.InvokerService;
import io.opencelium.core.invoker.store.InvokerTestSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * The items for the read of a connector give the name, the access and the required flag of each item of the config of
 * the invoker, in the order of the invoker, and no default value. A private item is never required, and a missing flag
 * {@code required} is {@code false}. A key that no invoker has gives no item.
 * <p>
 * The items of a list of invokers have the same form, by invoker key. A key that no invoker has is not in the result.
 * <p>
 * The parts for a connector test give the config in the form of the invoker format: the name and the access of each
 * item, and only for a private item also its {@code encode} and its text, the rule for its value. A public item gives
 * no default value there, because the sender of a test can have no access level on the invoker.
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

	@Test
	void itemsWithoutAccessLevelGivesTheItemsOfEachInvokerWithoutADefaultValueAndNothingForAnUnknownKey() {
		List<String> keys = List.of(INVOKER_KEY, "invoker-2", "no-such-invoker");
		given(invokers.readConfigsWithoutAccessLevel(keys)).willReturn(Map.of(INVOKER_KEY,
				List.of(new ConfigItem("url", "public", true, null, null, "https://desk.example.com"),
						new ConfigItem("apiKey", "protected", true, null, null, null),
						new ConfigItem("token", "private", true, null, null, "computed")),
				"invoker-2", List.of(new ConfigItem("url", "protected", null, null, null, null))));

		Map<String, List<InvokerItem>> read = items.itemsWithoutAccessLevel(keys);

		assertThat(read).containsOnlyKeys(INVOKER_KEY, "invoker-2");
		assertThat(read.get(INVOKER_KEY)).containsExactly(new InvokerItem("url", ItemAccess.PUBLIC, true, null),
				new InvokerItem("apiKey", ItemAccess.PROTECTED, true, null),
				new InvokerItem("token", ItemAccess.PRIVATE, false, null));
		assertThat(read.get("invoker-2")).containsExactly(new InvokerItem("url", ItemAccess.PROTECTED, false, null));
	}

	@Test
	void itemsWithoutAccessLevelThrowsIllegalStateWhenAnItemOfOneInvokerHasNoKnownAccess() {
		List<String> keys = List.of(INVOKER_KEY, "invoker-2");
		given(invokers.readConfigsWithoutAccessLevel(keys))
			.willReturn(Map.of(INVOKER_KEY, List.of(new ConfigItem("url", "public", null, null, null, null)),
					"invoker-2", List.of(new ConfigItem("url", "hidden", null, null, null, null))));

		assertThatThrownBy(() -> items.itemsWithoutAccessLevel(keys)).isExactlyInstanceOf(IllegalStateException.class)
			.hasMessageNotContaining("hidden");
	}

	@Test
	void testPartsWithoutAccessLevelGivesTheEncodeAndTheTextOfAPrivateItemAndNoDefaultValueOfAnotherItem() {
		given(invokers.readTestSourceWithoutAccessLevel(INVOKER_KEY)).willReturn(Optional.of(new InvokerTestSource(
				List.of(new ConfigItem("url", "public", true, null, null, "https://desk.example.com"),
						new ConfigItem("apiKey", "protected", true, null, null, "hidden-default"),
						new ConfigItem("basicAuth", "private", null, "base64", null, "{url}:{apiKey}"),
						new ConfigItem("token", "private", null, null, 3600, "{#login.body.$.token}")),
				List.of(), null, 7)));

		InvokerTestParts parts = items.testPartsWithoutAccessLevel(INVOKER_KEY).orElseThrow();

		assertThat(parts.config()).containsExactly(new ConfigItem("url", "public", null, null, null, null),
				new ConfigItem("apiKey", "protected", null, null, null, null),
				new ConfigItem("basicAuth", "private", null, "base64", null, "{url}:{apiKey}"),
				new ConfigItem("token", "private", null, null, 3600, "{#login.body.$.token}"));
	}

}
