package io.opencelium.execution.script.quickjs;

import java.util.List;
import java.util.stream.Collectors;

import io.opencelium.execution.script.InputName;

/**
 * Writes the JavaScript text that QuickJS reads for the code of 1 script. The code is the body of the function
 * {@code script}, and each input is a parameter of it. The first line of the text also has our own code, which calls this
 * function: it runs before and after the code, in the same sandbox. The code of the script starts in the second line, and
 * {@link QuickJsErrorText} counts with that.
 * <p>
 * The code of a script comes from an OpenCelium user, so our own code does not trust it:
 * <ul>
 * <li>Before the call, it deletes each global name that is not a standard object of JavaScript. One of them is the way of
 * the sandbox to the process, and only our own code has a reference to it. A list of the permitted names also deletes the
 * names that a new version of QuickJS adds.</li>
 * <li>It deletes {@code Error.prepareStackTrace}, because a function there gets each function that is on the call
 * stack.</li>
 * <li>Its variables are in a block, so neither the code nor an {@code eval} in it can name them.</li>
 * <li>After the call, it uses only the functions of JavaScript that it kept before the call. The code can replace each
 * other one.</li>
 * <li>No error leaves the sandbox. Its text can hold an input.</li>
 * </ul>
 */
final class ScriptModule {

	/** The name of the 2 host functions together, for the call from the sandbox. */
	static final String HOST = "script";

	/** The host function that gives the JSON text of the inputs. */
	static final String INPUTS = "inputs";

	/** The host function that gets the JSON text of the result; an empty text when the script gave no value. */
	static final String RESULT = "result";

	/**
	 * Our own code. {@code JSON.stringify} writes {@code null} for a number that has no JSON form, so the function in it
	 * ends the script at such a number. The host function for the result ends the sandbox, so no work of a Promise comes
	 * after it.
	 */
	private static final String OWN_CODE = """
			{
			  const invoke = java_invoke;
			  const { parse, stringify } = JSON;
			  const { isFinite } = globalThis.Number;
			  const { Number, Promise } = globalThis;
			  const permitted = [
			    'globalThis', 'Infinity', 'NaN', 'undefined', 'eval', 'isFinite', 'isNaN', 'parseFloat', 'parseInt',
			    'decodeURI', 'decodeURIComponent', 'encodeURI', 'encodeURIComponent', 'escape', 'unescape',
			    'Object', 'Function', 'Boolean', 'Symbol', 'Number', 'BigInt', 'Math', 'Date', 'String', 'RegExp',
			    'Error', 'AggregateError', 'EvalError', 'RangeError', 'ReferenceError', 'SuppressedError', 'SyntaxError',
			    'TypeError', 'URIError', 'InternalError',
			    'Array', 'Map', 'Set', 'WeakMap', 'WeakSet', 'Iterator', 'JSON', 'Reflect', 'Proxy', 'Promise',
			    'ArrayBuffer', 'SharedArrayBuffer', 'DataView', 'Int8Array', 'Uint8Array', 'Uint8ClampedArray',
			    'Int16Array', 'Uint16Array', 'Int32Array', 'Uint32Array', 'BigInt64Array', 'BigUint64Array',
			    'Float16Array', 'Float32Array', 'Float64Array', 'DisposableStack', 'AsyncDisposableStack'
			  ];
			  for (const name of Reflect.ownKeys(globalThis)) {
			    if (!permitted.includes(name)) { delete globalThis[name]; }
			  }
			  delete Error.prepareStackTrace;
			  globalThis.console = { debug() { }, error() { }, info() { }, log() { }, warn() { } };
			  const code = script;
			  script = undefined;
			  const call = inputs => code(ARGUMENTS);
			  let result = '';
			  try {
			    const value = call(parse(invoke('HOST', 'INPUTS', '')));
			    if (!(value instanceof Promise)) {
			      result = stringify(value, (_, part) => {
			        if ((typeof part === 'number' || part instanceof Number) && !isFinite(+part)) { throw null; }
			        return part;
			      }) ?? '';
			    }
			  } catch { }
			  invoke('HOST', 'RESULT', result);
			}""".lines()
		.map(String::strip)
		.collect(Collectors.joining(" "))
		.replace("HOST", HOST)
		.replace("INPUTS", INPUTS)
		.replace("RESULT", RESULT);

	private ScriptModule() {
	}

	/** @return the text with the code as the body of a function, which a run of the script uses */
	static String asFunction(String code, List<InputName> inputs) {
		String values = inputs.stream().map(input -> "inputs." + input.text()).collect(Collectors.joining(", "));
		return OWN_CODE.replace("ARGUMENTS", values) + " function " + functionWith(code, inputs);
	}

	/** @return the text with the code as the body of a method, only for the examination of the code */
	static String asMethod(String code, List<InputName> inputs) {
		return "const object = { " + functionWith(code, inputs) + " };";
	}

	private static String functionWith(String code, List<InputName> inputs) {
		String parameters = inputs.stream().map(InputName::text).collect(Collectors.joining(", "));
		return "script(" + parameters + ") {\n" + code + "\n}";
	}

}
