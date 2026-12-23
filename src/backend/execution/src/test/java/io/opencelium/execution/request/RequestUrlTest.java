package io.opencelium.execution.request;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The names of the path parameters in a URL. A {@code :name} is only in the path: not in the host, in the port and in
 * the query string. A colon in a placeholder, a colon after a backslash and a colon before a digit start no name.
 */
class RequestUrlTest {

	/** The second column has the names with a space between 2 names. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', emptyValue = "", textBlock = """
			{url}/tickets/:id                         | id
			https://api.example.com/:a/b/:c_1         | a c_1
			https://api.example.com/:id/copies/:id    | id
			{url}/:ticket-id                          | ticket
			{url}/:id\\:close                         | id
			{url}/\\:id                               | ''
			{url}/{tenant:id}/:b                      | b
			https://api.example.com:port/12:30        | ''
			{url}/tickets?range=a:b                   | ''
			{url}/{id/:b                              | ''
			https://api.example.com                   | ''
			""")
	void pathNamesGivesEachNameOfThePathOnceWhenTheUrlHasColons(String url, String names) {
		assertEquals(Stream.of(names.split(" ")).filter(name -> !name.isEmpty()).toList(),
				List.copyOf(RequestUrl.pathNames(url)));
	}

}
