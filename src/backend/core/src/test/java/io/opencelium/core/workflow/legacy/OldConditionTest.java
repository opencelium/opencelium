package io.opencelium.core.workflow.legacy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static org.assertj.core.api.Assertions.assertThat;

/// The parts of an old condition and their sequence. In the old engine, `IsNull`, `Like` and the other words come
/// first, then `!`, then `=`, `<` and the other comparisons, then `&&`, then `||`. Equal levels go from left to right.
class OldConditionTest {

	/// The expected expressions have parentheses around each group.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			<a> = 'x' || <b> = 'x' && <c> = 'x'     ; (<a> == 'x') || ((<b> == 'x') && (<c> == 'x'))
			<a> = 'x' && <b> = 'x' || <c> = 'x'     ; ((<a> == 'x') && (<b> == 'x')) || (<c> == 'x')
			(<a> = 'x' || <b> = 'x') && <c> = 'x'   ; ((<a> == 'x') || (<b> == 'x')) && (<c> == 'x')
			!<a> IsNull                             ; !(<a> !exists)
			!<a> IsNull && <b> IsNull               ; (!(<a> !exists)) && (<b> !exists)
			!(<a> IsNull && <b> IsNull)             ; !((<a> !exists) && (<b> !exists))
			!(!(<a> = 'x'))                         ; !(!(<a> == 'x'))
			!<a> Like 'x%' || <b> = 'x'             ; (!(<a> like 'x*')) || (<b> == 'x')
			!<a> AllowList 'x,y'                    ; !((<a> like 'x') || (<a> like 'y'))
			<a> AllowList 'x,y' && <b> NotNull      ; ((<a> like 'x') || (<a> like 'y')) && (<b> exists)
			<a> && !<b> || <c>                      ; (<a> && (!<b>)) || <c>
			!<a> = <b>                              ; (!<a>) == <b>
			!<a> < 5                                ; (!<a>) < 5
			<a> = !<b>                              ; <a> == (!<b>)
			<a> = <b> != <c>                        ; (<a> == <b>) != <c>
			<a> = <b> IsNull                        ; <a> == (<b> !exists)
			<a> IsNull = <b> IsNull                 ; (<a> !exists) == (<b> !exists)
			""")
	void convertKeepsTheSequenceOfTheOldEngineWhenTheConditionHasSomeOperators(String old, String expression) {
		ConditionForm.assertSame(ConvertedCondition.expressionOf(old), ConvertedCondition.newText(expression));
	}

	@ParameterizedTest(name = "[{0}]")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			`<a>='x'&&<b>!='y'||!<c>IsNull`         ; <a> == 'x' && <b> != 'y' || !(<c> !exists)
			`  (  <a>   =   'x'  )  `               ; (<a> == 'x')
			`((<a> = 'x')&&(<b> = 'y'))`            ; <a> == 'x' && <b> == 'y'
			<a>Like'x%'                             ; <a> like 'x*'
			""")
	void convertReadsTheSamePartsWhenTheConditionHasNoSpacesOrMany(String old, String expression) {
		ConditionForm.assertSame(ConvertedCondition.expressionOf(old), ConvertedCondition.newText(expression));
	}

	/// The sign `{#` starts no reference in a quoted text, so it gets no escape.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			<a> = 'b = c && !(d IsNull) || e'       ; <a> == 'b = c && !(d IsNull) || e'
			<a> = "it's || (x)"                     ; <a> == 'it\\'s || (x)'
			<a> = 'say "hi"'                        ; <a> == 'say "hi"'
			<a> = 'C:\\new'                         ; <a> == 'C:\\\\new'
			<a> = '  x  '                           ; <a> == '  x  '
			<a> = 'see {#draft}'                    ; <a> == 'see {#draft}'
			<a> RegExp '[a-z]{2}%_*'                ; <a> matches '[a-z]{2}%_*'
			{%#FFCFB5.(response).body.$.IsNull%} NotNull ; {#tickets_read_1.rs.body.$.IsNull} exists
			""")
	void convertKeepsEachCharacterWhenAQuotedTextOrANameHasAnOperatorOfTheOldEngine(String old, String expression) {
		ConditionForm.assertSame(ConvertedCondition.expressionOf(old), ConvertedCondition.newText(expression));
	}

	/// The alias of the method is short. With parentheses around each group, the expression would have too many levels.
	@Test
	void convertGivesTheExpressionWhenOnlyTheOldTextIsAboveTheLimitOfAnExpression() {
		String old = "{%#FFCFB5.(response).status%} = 'x'" + " || {%#FFCFB5.(response).status%} = 'x'".repeat(299);

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", "a").put("color", "#FFCFB5"), condition("1", old)));

		assertThat(old.length()).as("the length of the old text").isGreaterThan(10_000);
		assertThat(converted.stopScripts()).isEmpty();
		ConditionForm.assertSame((String) converted.node("if_1").get("condition"),
				"{#a_1.rs.status} == 'x'" + " || {#a_1.rs.status} == 'x'".repeat(299));
	}

	/// Each text gives an error in the old engine, and the new language knows some of the operators.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "<state> =", "= 'open'", "<state> 'open'", "<state> = 'open", "(<state> = 'open'",
			"<state> = 'open')", "<state> = open", "<state> = 05", "<state> IsNull 'open'", "!!(<state> = 'open')",
			"(<state> = 'open') (<state> = 'open')", "<state> = 'open' <state> = 'new'", "<state> == 'open'",
			"<state> like 'op%'", "<state> isnull", "<state> StartsWith 'op'", "<state> = 'open' and <state> = 'new'",
			"<state> IsTypeOf 'DATE'", "for <tags[*]>", "for ${ids:array}", "<names> SplitString ';'",
			"#FFCFB5.(response).body.$.state = 'open'" })
	void convertGivesAStopScriptWithTheOldTextWhenTheOldEngineReadsNoConditionInIt(String old) {
		ConvertedCondition.assertIsAStopScriptWithTheOldText(old);
	}

	@ParameterizedTest(name = "[{0}]")
	@ValueSource(strings = { "", "   ", "()" })
	void convertGivesAStopScriptWhenTheConditionIsEmpty(String old) {
		ConvertedCondition.assertIsTheOnlyStopScript(ConvertedCondition.of(old));
	}

}
