package io.opencelium.core.invoker.items;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Request;
import io.opencelium.core.invoker.store.InvokerService;
import io.opencelium.core.invoker.store.InvokerTestSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;

/**
 * The items for the read of a connector give the name, the access and the required flag of each item of the config of
 * the invoker, in the order of the invoker, and no default value. A private item is never required, and a missing flag
 * {@code required} is {@code false}. A key that no invoker has gives no item.
 * <p>
 * The items of a list of invokers have the same form. An action gets them for 1 invoker after the other, because the
 * items of all invokers together can be too large for the memory. A key that no invoker has gives nothing.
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
	void forEachWithoutAccessLevelGivesTheItemsOfEachInvokerWithoutADefaultValueAndNothingForAnUnknownKey() {
		List<String> keys = List.of(INVOKER_KEY, "invoker-2", "no-such-invoker");
		givenConfigs(keys, action -> {
			action.accept(INVOKER_KEY,
					List.of(new ConfigItem("url", "public", true, null, null, "https://desk.example.com"),
							new ConfigItem("apiKey", "protected", true, null, null, null),
							new ConfigItem("token", "private", true, null, null, "computed")));
			action.accept("invoker-2", List.of(new ConfigItem("url", "protected", null, null, null, null)));
		});
		Map<String, List<InvokerItem>> read = new LinkedHashMap<>();

		items.forEachWithoutAccessLevel(keys, read::put);

		assertThat(read).containsOnlyKeys(INVOKER_KEY, "invoker-2");
		assertThat(read.get(INVOKER_KEY)).containsExactly(new InvokerItem("url", ItemAccess.PUBLIC, true, null),
				new InvokerItem("apiKey", ItemAccess.PROTECTED, true, null),
				new InvokerItem("token", ItemAccess.PRIVATE, false, null));
		assertThat(read.get("invoker-2")).containsExactly(new InvokerItem("url", ItemAccess.PROTECTED, false, null));
	}

	@Test
	void forEachWithoutAccessLevelThrowsIllegalStateWhenAnItemOfOneInvokerHasNoKnownAccess() {
		List<String> keys = List.of(INVOKER_KEY, "invoker-2");
		givenConfigs(keys, action -> {
			action.accept(INVOKER_KEY, List.of(new ConfigItem("url", "public", null, null, null, null)));
			action.accept("invoker-2", List.of(new ConfigItem("url", "hidden", null, null, null, null)));
		});

		assertThatThrownBy(() -> items.forEachWithoutAccessLevel(keys, (_, _) -> {
		})).isExactlyInstanceOf(IllegalStateException.class).hasMessageNotContaining("hidden");
	}

	/** The read of the configs calls its action as the given step does. */
	private void givenConfigs(List<String> keys, Consumer<BiConsumer<String, List<ConfigItem>>> step) {
		willAnswer(read -> {
			step.accept(read.getArgument(1));
			return null;
		}).given(invokers).forEachConfigWithoutAccessLevel(eq(keys), any());
	}

	@Test
	void partsWithoutAccessLevelGivesTheRequestUrlsWithTheStepsFirstAndNoDefaultValueOfAnItem() {
		given(invokers.readForRunWithoutAccessLevel(INVOKER_KEY)).willReturn(Optional.of(new Invoker(1, "Desk", null,
				null, null, null,
				List.of(new ConfigItem("url", "public", true, null, null, "https://desk.example.com"),
						new ConfigItem("apiKey", "protected", true, null, null, "hidden-default")),
				List.of(requestTo("login", "{url}/oauth/token")), null, "status",
				List.of(requestTo("status", "{url}/status"), requestTo("files", "https://files.example.com/list")))));

		InvokerParts parts = items.partsWithoutAccessLevel(INVOKER_KEY);

		assertThat(parts.items()).containsExactly(new InvokerItem("url", ItemAccess.PUBLIC, true, null),
				new InvokerItem("apiKey", ItemAccess.PROTECTED, true, null));
		assertThat(parts.requestUrls()).containsExactly("{url}/oauth/token", "{url}/status",
				"https://files.example.com/list");
	}

	@Test
	void partsWithoutAccessLevelGivesNoItemAndNoUrlWhenNoInvokerHasTheKey() {
		given(invokers.readForRunWithoutAccessLevel(INVOKER_KEY)).willReturn(Optional.empty());

		assertThat(items.partsWithoutAccessLevel(INVOKER_KEY)).isEqualTo(new InvokerParts(List.of(), List.of()));
	}

	private static Operation requestTo(String id, String url) {
		return new Operation(id, id, null, new Request("GET", url, null, null, null), null, null);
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
