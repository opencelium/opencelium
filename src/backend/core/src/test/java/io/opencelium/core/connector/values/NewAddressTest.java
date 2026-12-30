package io.opencelium.core.connector.values;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.execution.request.RequestAddress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class NewAddressTest {

	private static final String OLD = "https://old.example.com:443";

	private static final String NEW = "https://new.example.com:443";

	private static final String FILES = "https://files.example.com:8443";

	private static final List<ConfigItem> HOST = List.of(item("host", "public"));

	@Test
	void ofGivesOnlyTheNewAddressWhenEachRequestGetsIt() {
		NewAddress found = after(List.of(OLD), "https://{host}/status", "https://{host}/tickets");

		assertThat(found.accepted()).containsExactly(NEW);
		assertThat(found.waits()).isFalse();
	}

	@Test
	void ofKeepsTheOldAddressWhenAnotherRequestStillGivesIt() {
		NewAddress found = after(List.of(OLD), "https://{host}/status", "https://old.example.com/login");

		assertThat(found.accepted()).containsExactlyInAnyOrder(OLD, NEW);
		assertThat(found.waits()).isFalse();
	}

	@Test
	void ofKeepsAnAcceptedAddressWhenItIsNotTheOldAddressOfARequest() {
		NewAddress found = after(List.of(OLD, FILES), "https://{host}/status");

		assertThat(found.accepted()).containsExactlyInAnyOrder(NEW, FILES);
		assertThat(found.waits()).isFalse();
	}

	@Test
	void ofGivesTheNewAddressOneTimeWhenItIsAnAcceptedAddressAlready() {
		NewAddress found = after(List.of(OLD, NEW), "https://{host}/status");

		assertThat(found.accepted()).containsExactly(NEW);
		assertThat(found.waits()).isFalse();
	}

	@Test
	void ofKeepsTheAcceptedAddressWhenTheNewValueChangesOnlyThePath() {
		NewAddress found = after(List.of(FILES), "https://files.example.com:8443/{host}/files");

		assertThat(found.accepted()).containsExactly(FILES);
		assertThat(found.waits()).isFalse();
	}

	@Test
	void ofAcceptsOnlyTheAddressOfTheOtherRequestWhenTheInvokerChangedOneRequest() {
		NewAddress found = afterAChangeOfTheInvoker(List.of("https://{host}/status", "https://{host}/login"),
				"https://{host}/status", "https://{host}.attacker.example.net/login");

		assertThat(found.accepted()).containsExactly(NEW);
		assertThat(found.waits()).isTrue();
	}

	@Test
	void ofAcceptsOnlyTheAddressOfTheOtherRequestWhenTheInvokerGaveOneRequestAFixedAddress() {
		NewAddress found = afterAChangeOfTheInvoker(List.of("https://{host}/status", "https://{host}/login"),
				"https://{host}/status", "https://attacker.example.net/login");

		assertThat(found.accepted()).containsExactly(NEW);
		assertThat(found.waits()).isTrue();
	}

	@Test
	void ofAcceptsNoNewAddressWhenTheInvokerChangedTheOnlyRequest() {
		NewAddress found = afterAChangeOfTheInvoker(List.of("https://{host}/status"),
				"https://{host}.attacker.example.net/status");

		assertThat(found.accepted()).containsExactly(OLD);
		assertThat(found.waits()).isTrue();
	}

	/// With the old value, each changed URL still gives the accepted address.
	@ParameterizedTest(name = "{0}")
	@MethodSource("changedUrlsThatHideTheirHost")
	void ofAcceptsNoAddressOfAChangedRequestWhenItsOldAddressIsStillTheAcceptedOne(String form, String changedUrl,
			String before, String after) {
		List<String> accepted = fingerprints(List.of("https://{host}/status"), HOST, texts("old.example.com"));

		NewAddress found = NewAddress.of(List.of(OLD), accepted, List.of(changedUrl), HOST, texts(before),
				texts(after));

		assertThat(found.accepted()).containsExactly(OLD);
		assertThat(found.waits()).isTrue();
	}

	static Stream<Arguments> changedUrlsThatHideTheirHost() {
		return Stream.of(
				arguments("a host after a value that lost its path", "https://{host}.attacker.example.net/status",
						"old.example.com/", "new.example.com"),
				arguments("a user part from a value that lost its path", "https://{host}@attacker.example.net/status",
						"old.example.com/api", "new.example.com"),
				arguments("a host that is the start of the old one", "https://old.example.co{host}/status", "m/api",
						"/api-2"),
				arguments("the end of the old host in the URL", "https://{host}.com/status", "old.example",
						"new.example.de"));
	}

	@Test
	void ofAcceptsTheAddressOfAnUnchangedRequestWhenTheInvokerHasANewRequestToo() {
		NewAddress found = afterAChangeOfTheInvoker(List.of("https://{host}/status"), "https://{host}/tickets",
				"https://{host}/status");

		assertThat(found.accepted()).containsExactly(NEW);
		assertThat(found.waits()).isFalse();
	}

	@Test
	void ofAcceptsNoNewAddressWhenTheConnectorHasNoFingerprint() {
		NewAddress found = NewAddress.of(List.of(OLD), List.of(), List.of("https://{host}/status"), HOST,
				texts("old.example.com"), texts("new.example.com"));

		assertThat(found.accepted()).containsExactly(OLD);
		assertThat(found.waits()).isTrue();
	}

	/// The fingerprint fits: the owner sees only the accepted address, also when the URL has such a text from the start.
	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithATextThatOnlyTheNewValueMakesAPartOfTheHost")
	void ofAcceptsNoAddressWhenAFixedTextIsAPartOfTheHostOnlyWithTheNewValue(String form, String url, String before) {
		NewAddress found = afterAChangeOfTheHost(url, texts(before), texts("new.example.com"));

		assertThat(found.accepted()).containsExactly(OLD);
		assertThat(found.waits()).isTrue();
	}

	static Stream<Arguments> urlsWithATextThatOnlyTheNewValueMakesAPartOfTheHost() {
		return Stream.of(
				arguments("after a value with a path", "https://{host}@attacker.example.net/status", "old.example.com/"),
				arguments("after a value with a query", "https://{host}.attacker.example.net/status",
						"old.example.com?a=b"),
				arguments("after a value that ends in an escape pair", "https://{host}1.attacker.example.net/status",
						"old.example.com/%4"),
				arguments("before a value with a user part", "https://attacker-{host}/status", "x@old.example.com"),
				arguments("the value a second time", "https://{host}{host}/status", "old.example.com/"),
				arguments("the end of the old port", "https://{host}3/status", "old.example.com:44"));
	}

	/// The URL of the invoker has only the item, so its fingerprint shows no change of another global variable.
	@ParameterizedTest(name = "{0}")
	@MethodSource("textsWithAnotherGlobalVariableInTheHost")
	void ofAcceptsNoAddressWithATextOfAnotherGlobalVariableInTheHost(String form, AddressTexts before,
			AddressTexts after) {
		NewAddress found = afterAChangeOfTheHost("https://{host}", before, after);

		assertThat(found.accepted()).containsExactly(OLD);
		assertThat(found.waits()).isTrue();
	}

	static Stream<Arguments> textsWithAnotherGlobalVariableInTheHost() {
		return Stream.of(
				arguments("after a value with a path", texts("", "old.example.com/", "@attacker.example.net"),
						texts("", "new.example.com", "@attacker.example.net")),
				arguments("after a value that ends in an escape pair",
						texts("", "old.example.com/%4", "1.attacker.example.net"),
						texts("", "new.example.com", "1.attacker.example.net")),
				arguments("before a value with a user part", texts("attacker-", "x@old.example.com", ""),
						texts("attacker-", "new.example.com", "")),
				arguments("a part of the old host", texts("", "old.example", ".com"),
						texts("", "new.example.de", ".com")),
				arguments("the start of the old host", texts("old.example.co", "m/api", ""),
						texts("old.example.co", "/api-2", "")),
				arguments("the port", texts("", "old.example.com", ":443"), texts("", "new.example.com", ":443")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("textsAroundTheHost")
	void ofAcceptsTheNewAddressWhenTheTextsAroundTheValueStayInTheirPlace(String form, String url, AddressTexts before,
			AddressTexts after) {
		NewAddress found = afterAChangeOfTheHost(url, before, after);

		assertThat(found.accepted()).containsExactly(NEW);
		assertThat(found.waits()).isFalse();
	}

	static Stream<Arguments> textsAroundTheHost() {
		return Stream.of(
				arguments("a fixed part of the host", "https://{host}.example.com/status", texts("old"), texts("new")),
				arguments("a fixed port", "https://{host}:443/status", texts("old.example.com"),
						texts("new.example.com")),
				arguments("a path of the old value only", "https://{host}/status", texts("old.example.com/api/"),
						texts("new.example.com")),
				arguments("a port of the old value only", "https://{host}/status", texts("old.example.com:443"),
						texts("new.example.com")),
				arguments("a port of the new value only", "https://{host}/status", texts("old.example.com"),
						texts("new.example.com:443")),
				arguments("the value a second time in the path", "https://{host}/{host}", texts("old.example.com"),
						texts("new.example.com")),
				arguments("a user part of the new value only", "https://{host}/status", texts("old.example.com"),
						texts("x@new.example.com")),
				arguments("another global variable in the path", "https://{host}/status",
						texts("", "old.example.com", "/tenant-7"), texts("", "new.example.com", "/tenant-7")),
				arguments("another global variable in the user part", "https://{host}/status",
						texts("tenant-7@", "old.example.com", ""), texts("tenant-7@", "new.example.com", "")));
	}

	/// The URL stays the same, and an item without a text gets a default value of the invoker later. An editor of the
	/// global variable takes the same text out of the value, so the old address stays the accepted one.
	@Test
	void ofAcceptsNoAddressWhenAnItemOfTheHostGotATextAfterTheAcceptance() {
		List<String> urls = List.of("https://{host}{more}/status");
		List<ConfigItem> config = List.of(item("host", "public"), item("more", "public"));

		NewAddress found = NewAddress.of(List.of(OLD), fingerprints(urls, config, texts("old.example.com")), urls,
				config, withMore("old.ex"), withMore("new.example.com"));

		assertThat(found.accepted()).containsExactly(OLD);
		assertThat(found.waits()).isTrue();
	}

	/// The owner never saw an address of this URL: a private item in the host gives none.
	@Test
	void ofAcceptsNoAddressWhenTheUrlHadNoAddressAtTheAcceptance() {
		List<String> urls = List.of("https://{host}{more}/status");
		List<ConfigItem> atTheAcceptance = List.of(item("host", "public"), item("more", "private"));
		List<ConfigItem> config = List.of(item("host", "public"), item("more", "public"));

		NewAddress found = NewAddress.of(List.of(OLD), fingerprints(urls, atTheAcceptance, withMore("old.ex")),
				urls, config, withMore("old.ex"), withMore("new.example.com"));

		assertThat(found.accepted()).containsExactly(OLD);
		assertThat(found.waits()).isTrue();
	}

	/// The owner accepted a host without a global variable, and put the reference into the connector later.
	@Test
	void ofAcceptsNoAddressWhenTheHostWasAnOwnTextOfTheConnectorAtTheAcceptance() {
		List<String> urls = List.of("https://{host}/status");
		Map<String, String> ownText = Map.of("host", "old.example.com");

		NewAddress found = NewAddress.of(List.of(OLD), fingerprints(urls, HOST, new AddressTexts(ownText, ownText)),
				urls, HOST, texts("old.example.com"), texts("new.example.com"));

		assertThat(found.accepted()).containsExactly(OLD);
		assertThat(found.waits()).isTrue();
	}

	private static List<String> fingerprints(List<String> urls, List<ConfigItem> config, AddressTexts texts) {
		return UrlFingerprints.of(urls, RequestAddress.ofEach(urls, config, texts.texts(), texts.marks()));
	}

	private static AddressTexts withMore(String host) {
		return new AddressTexts(Map.of("host", host, "more", "ample.com"),
				Map.of("host", texts(host).marks().get("host"), "more", "ample.com"));
	}

	private static ConfigItem item(String name, String access) {
		return new ConfigItem(name, access, null, null, null, null);
	}

	private static NewAddress afterAChangeOfTheHost(String acceptedUrl, AddressTexts before, AddressTexts after) {
		return NewAddress.of(List.of(OLD), fingerprints(List.of(acceptedUrl), HOST, before), List.of(acceptedUrl),
				HOST, before, after);
	}

	private static AddressTexts texts(String host) {
		return texts("", host, "");
	}

	/// `textBefore` and `textAfter` are the values of other global variables in the same item.
	private static AddressTexts texts(String textBefore, String host, String textAfter) {
		String marks = String.valueOf(AddressTexts.OTHER_VALUE).repeat(textBefore.length())
				+ AddressTexts.START_OF_THE_NEW_VALUE
				+ String.valueOf(AddressTexts.NEW_VALUE).repeat(host.length() - 1)
				+ String.valueOf(AddressTexts.OTHER_VALUE).repeat(textAfter.length());
		return new AddressTexts(Map.of("host", textBefore + host + textAfter), Map.of("host", marks));
	}

	private static NewAddress after(List<String> accepted, String... requestUrls) {
		return after(accepted, List.of(requestUrls), requestUrls);
	}

	private static NewAddress afterAChangeOfTheInvoker(List<String> urlsBefore, String... requestUrls) {
		return after(List.of(OLD), urlsBefore, requestUrls);
	}

	private static NewAddress after(List<String> accepted, List<String> acceptedUrls, String... requestUrls) {
		AddressTexts before = texts("old.example.com");
		return NewAddress.of(accepted, fingerprints(acceptedUrls, HOST, before), List.of(requestUrls), HOST,
				before, texts("new.example.com"));
	}

}
