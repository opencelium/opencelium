package io.opencelium.execution.script.quickjs;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The jars of the script engine have no license text, so our jar delivers 1 file with the license of each part. A part
 * starts with a line of its name and its version, and its unchanged license is below that line. An update of the library
 * without an update of the file fails here, also when the new version only names 1 more crate. A part that the library
 * does not name stays invisible for this test.
 */
class ScriptLicenseTest {

	private static final String LICENSE_FILE = "/META-INF/licenses/script-engine.txt";

	/** QuickJS as a WebAssembly file. It holds the paths of the Rust sources of its parts. */
	private static final String SANDBOX_MODULE = "/io/roastedroot/quickjs4j/core/JavyPluginModule.meta";

	/** The directory of a crate, a library of Rust: its name and its version, for example {@code /hashbrown-0.17.1/}. */
	private static final Pattern CRATE = Pattern
		.compile("/([A-Za-z][A-Za-z0-9_-]*)-([0-9]+\\.[0-9]+\\.[0-9]+[0-9A-Za-z.+-]*)/");

	/** The crates that have a different name in the license file. */
	private static final Map<String, String> PART_OF_CRATE = Map.of("javy", "Javy", "rquickjs-core", "rquickjs");

	/** The directory of the Rust standard library: its commit, without its version. */
	private static final Pattern RUST_COMMIT = Pattern.compile("/rustc/([^/]+)/");

	/** The name and the version of a part, below a separator line. It finds each part, also one that no test knows. */
	private static final Pattern HEADING = Pattern.compile("^={80}\\n(.+) ([0-9]\\S*)$", Pattern.MULTILINE);

	private static final Pattern WHITE_SPACE = Pattern.compile("\\s+");

	private static final List<String> APACHE_LICENSE = List.of("Apache License Version 2.0, January 2004",
			"TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION", "1. Definitions.",
			"2. Grant of Copyright License.", "3. Grant of Patent License.", "4. Redistribution.",
			"5. Submission of Contributions.", "6. Trademarks.", "7. Disclaimer of Warranty.",
			"8. Limitation of Liability.", "9. Accepting Warranty or Additional Liability.", "END OF TERMS AND CONDITIONS",
			"See the License for the specific language governing permissions and limitations under the License.");

	private static final List<String> LLVM_EXCEPTION = List.of("--- LLVM Exceptions to the Apache 2.0 License ----",
			"As an exception, if, as a result of your compiling your source code, portions of this Software are embedded",
			"without complying with the conditions of Sections 4(a), 4(b) and 4(d) of the License.",
			"In addition, if you combine or link compiled forms of this Software with software that is licensed under the"
					+ " GPLv2",
			"but only in their entirety and only with respect to the Combined Software.");

	/** Without the title, because only some of the parts have one. */
	private static final List<String> MIT_LICENSE = List.of(
			"Permission is hereby granted, free of charge, to any person obtaining a copy of this software",
			"and to permit persons to whom the Software is furnished to do so, subject to the following conditions:",
			"The above copyright notice and this permission notice shall be included in all copies or substantial portions"
					+ " of the Software.",
			"THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED",
			"OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.");

	@Test
	void licenseFileNamesTheVersionOfEachPartOfTheLibrary() throws IOException {
		assertEquals("rquickjs 0.12.2", crate("rquickjs"),
				"The library has a new version of rquickjs, and it does not name its version of QuickJS-NG. Read that"
						+ " version in the submodule sys/quickjs of rquickjs, at the tag of the new version. Then change"
						+ " the 2 versions in this test, the license file and the comment in the Gradle file.");
		assertEquals(List.of("58cf8f9c35b355199727627d07ae34a4e2846d67"), rustCommits(),
				"The library has a new Rust standard library, and it names only the commit. Read the version in the tag"
						+ " of that commit in rust-lang/rust, and the version of backtrace in its submodule"
						+ " library/backtrace. Then change the commit and the 2 versions in this test, and the license"
						+ " file.");

		List<String> parts = HEADING.matcher(licenseFile())
			.results()
			.map(heading -> heading.group(1) + " " + heading.group(2))
			.toList();

		assertEquals(List.of("QuickJS4J " + versionOfTheJar("io.roastedroot/quickjs4j-core"),
				"Endive " + versionOfTheJar("run.endive/runtime"), crate("Javy"), crate("javy-plugin-api"),
				crate("rquickjs"), "QuickJS-NG 0.15.1", crate("anyhow"), crate("hashbrown"), crate("rustc-demangle"),
				"Rust standard library 1.99.1", "backtrace 0.3.76"), parts);
	}

	@Test
	void licenseFileHasAPartForEachCrateOfTheLibrary() throws IOException {
		List<String> lines = licenseFile().lines().toList();

		assertEquals(List.of(), crates().stream().filter(crate -> !lines.contains(crate)).toList(),
				"The library has crates without a part in the license file. Add each one with its license, and add it"
						+ " to this test.");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource
	void licenseFileHasTheLicenseBelowEachPart(String part, List<String> license) throws IOException {
		String text = WHITE_SPACE.matcher(textOf(part)).replaceAll(" ");

		int end = 0;
		for (String passage : license) {
			int start = text.indexOf(passage, end);
			assertTrue(start >= 0, () -> "The license of " + part + " does not have, at its place: " + passage);
			end = start + passage.length();
		}
	}

	static Stream<Arguments> licenseFileHasTheLicenseBelowEachPart() {
		List<String> apacheWithException = Stream.concat(APACHE_LICENSE.stream(), LLVM_EXCEPTION.stream()).toList();
		return Stream.of(arguments("QuickJS4J", APACHE_LICENSE), arguments("Endive", APACHE_LICENSE),
				arguments("Javy", apacheWithException), arguments("javy-plugin-api", apacheWithException),
				arguments("rquickjs", mitLicense("MIT License")),
				arguments("QuickJS-NG", mitLicense("The MIT License (MIT)")), arguments("anyhow", MIT_LICENSE),
				arguments("hashbrown", MIT_LICENSE), arguments("rustc-demangle", MIT_LICENSE),
				arguments("Rust standard library", MIT_LICENSE), arguments("backtrace", MIT_LICENSE));
	}

	private static List<String> mitLicense(String title) {
		return Stream.concat(Stream.of(title), MIT_LICENSE.stream()).toList();
	}

	/** The licenses of QuickJS4J, Javy, javy-plugin-api and anyhow name no owner of the copyright. */
	@ParameterizedTest(name = "{0}")
	@MethodSource
	void licenseFileHasTheCopyrightLinesBelowThePartWhenItsLicenseNamesTheOwners(String part, List<String> owners)
			throws IOException {
		List<String> lines = textOf(part).lines().map(String::strip).toList();

		assertEquals(owners, owners.stream().filter(lines::contains).toList());
	}

	static Stream<Arguments> licenseFileHasTheCopyrightLinesBelowThePartWhenItsLicenseNamesTheOwners() {
		return Stream.of(arguments("Endive", List.of("Copyright 2023-present Dylibso, Inc.")),
				arguments("rquickjs",
						List.of("Copyright (c) 2020 Mees Delzenne", "Copyright (c) 2025 Rquickjs Contributors")),
				arguments("QuickJS-NG",
						List.of("Copyright (c) 2017-2026 Fabrice Bellard", "Copyright (c) 2017-2024 Charlie Gordon",
								"Copyright (c) 2023-2026 Ben Noordhuis",
								"Copyright (c) 2023-2026 Saúl Ibarra Corretgé")),
				arguments("hashbrown", List.of("Copyright (c) 2016 Amanieu d'Antras")),
				arguments("rustc-demangle", List.of("Copyright (c) 2014 Alex Crichton")),
				arguments("Rust standard library", List.of("Copyright (c) The Rust Project Contributors")),
				arguments("backtrace", List.of("Copyright (c) 2014 Alex Crichton")));
	}

	@Test
	void licenseFileHasTheNoticeBelowEndiveWhenEndiveHasANoticeFile() throws IOException {
		String text = textOf("Endive");

		assertTrue(text.contains("""
				Endive
				Copyright 2026 The Bytecode Alliance

				This project is based on Chicory, originally created by Dylibso, Inc.
				Original source: https://github.com/dylibso/chicory
				"""), "The part Endive does not have the text of its notice file.");
	}

	/** The text between the heading of the part and the next heading. */
	private static String textOf(String part) throws IOException {
		String file = licenseFile();
		List<MatchResult> headings = HEADING.matcher(file).results().toList();
		int index = IntStream.range(0, headings.size())
			.filter(candidate -> headings.get(candidate).group(1).equals(part))
			.findFirst()
			.orElse(-1);
		assertTrue(index >= 0, () -> "The license file has no part " + part + ".");
		int end = index + 1 < headings.size() ? headings.get(index + 1).start() : file.length();
		return file.substring(headings.get(index).end(), end);
	}

	private static String licenseFile() throws IOException {
		return new String(resource(LICENSE_FILE), StandardCharsets.UTF_8);
	}

	/** Maven writes the version into each jar that it makes. */
	private static String versionOfTheJar(String artifact) throws IOException {
		Properties properties = new Properties();
		properties.load(new StringReader(
				new String(resource("/META-INF/maven/" + artifact + "/pom.properties"), StandardCharsets.UTF_8)));
		return properties.getProperty("version");
	}

	/** The line of the crate with this name in the license file; empty when the library does not have the crate. */
	private static String crate(String part) throws IOException {
		return crates().stream().filter(crate -> crate.startsWith(part + " ")).collect(Collectors.joining(", "));
	}

	/** Each crate of the library as its line in the license file, for example {@code hashbrown 0.17.1}. */
	private static List<String> crates() throws IOException {
		return inTheSandbox(CRATE)
			.map(path -> PART_OF_CRATE.getOrDefault(path.group(1), path.group(1)) + " " + path.group(2))
			.distinct()
			.toList();
	}

	private static List<String> rustCommits() throws IOException {
		return inTheSandbox(RUST_COMMIT).map(path -> path.group(1)).distinct().toList();
	}

	private static Stream<MatchResult> inTheSandbox(Pattern path) throws IOException {
		return path.matcher(new String(resource(SANDBOX_MODULE), StandardCharsets.ISO_8859_1)).results();
	}

	private static byte[] resource(String path) throws IOException {
		try (InputStream resource = ScriptLicenseTest.class.getResourceAsStream(path)) {
			assertNotNull(resource, () -> "The class path does not have the file " + path);
			return resource.readAllBytes();
		}
	}

}
