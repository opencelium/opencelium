package io.opencelium.execution.script.quickjs;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
import java.util.Set;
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
 * without an update of the file fails here.
 */
class ScriptLicenseTest {

	private static final String LICENSE_FILE = "/META-INF/licenses/script-engine.txt";

	/** QuickJS as a WebAssembly file. It holds the paths of its Rust sources, and each path has the version of its part. */
	private static final String SANDBOX_MODULE = "/io/roastedroot/quickjs4j/core/JavyPluginModule.meta";

	private static final Pattern JAVY_SOURCE = Pattern.compile("/javy-([0-9][0-9A-Za-z.+-]*)/");

	private static final Pattern RQUICKJS_SOURCE = Pattern.compile("/rquickjs-core-([0-9][0-9A-Za-z.+-]*)/");

	private static final Pattern HEADING = Pattern.compile("^(QuickJS4J|Endive|Javy|rquickjs|QuickJS-NG) ([0-9]\\S*)$",
			Pattern.MULTILINE);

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

	private static final List<String> MIT_LICENSE = List.of("MIT License",
			"Permission is hereby granted, free of charge, to any person obtaining a copy of this software",
			"and to permit persons to whom the Software is furnished to do so, subject to the following conditions:",
			"The above copyright notice and this permission notice shall be included in all copies or substantial portions"
					+ " of the Software.",
			"THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED",
			"OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.");

	@Test
	void licenseFileNamesTheVersionOfEachPartWhenTheLibraryHasThatVersion() throws IOException {
		String rquickjs = versionInTheSandbox(RQUICKJS_SOURCE);
		assertEquals("0.12.2", rquickjs, "The library has a new version of rquickjs, and it does not name its version of"
				+ " QuickJS-NG. Read that version in the submodule sys/quickjs of rquickjs, at the tag of the new version."
				+ " Then change the 2 versions in this test, the license file and the comment in the Gradle file.");

		List<String> parts = HEADING.matcher(licenseFile()).results().map(MatchResult::group).toList();

		assertEquals(List.of("QuickJS4J " + versionOfTheJar("io.roastedroot/quickjs4j-core"),
				"Endive " + versionOfTheJar("run.endive/runtime"), "Javy " + versionInTheSandbox(JAVY_SOURCE),
				"rquickjs " + rquickjs, "QuickJS-NG 0.15.1"), parts);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource
	void licenseFileHasTheFullLicenseBelowThePartWhenThePartHasThatLicense(String part, List<String> license)
			throws IOException {
		String text = WHITE_SPACE.matcher(textOf(part)).replaceAll(" ");

		int end = 0;
		for (String passage : license) {
			int start = text.indexOf(passage, end);
			assertTrue(start >= 0, () -> "The license of " + part + " does not have, at its place: " + passage);
			end = start + passage.length();
		}
	}

	static Stream<Arguments> licenseFileHasTheFullLicenseBelowThePartWhenThePartHasThatLicense() {
		return Stream.of(arguments("QuickJS4J", APACHE_LICENSE), arguments("Endive", APACHE_LICENSE),
				arguments("Javy", Stream.concat(APACHE_LICENSE.stream(), LLVM_EXCEPTION.stream()).toList()),
				arguments("rquickjs", MIT_LICENSE), arguments("QuickJS-NG",
						Stream.concat(Stream.of("The MIT License (MIT)"), MIT_LICENSE.stream().skip(1)).toList()));
	}

	/** The licenses of QuickJS4J and of Javy name no owner of the copyright. */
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
								"Copyright (c) 2023-2026 Saúl Ibarra Corretgé")));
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

	private static String versionInTheSandbox(Pattern source) throws IOException {
		String module = new String(resource(SANDBOX_MODULE), StandardCharsets.ISO_8859_1);
		Set<String> versions = source.matcher(module)
			.results()
			.map(path -> path.group(1))
			.collect(Collectors.toSet());
		assertEquals(1, versions.size(), () -> "The library must name 1 version in " + source + ", it names " + versions);
		return versions.iterator().next();
	}

	private static byte[] resource(String path) throws IOException {
		try (InputStream resource = ScriptLicenseTest.class.getResourceAsStream(path)) {
			assertNotNull(resource, () -> "The class path does not have the file " + path);
			return resource.readAllBytes();
		}
	}

}
