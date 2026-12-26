// `Date` with the local time zone of the workflow. QuickJS knows only UTC, so this code replaces each function of `Date`
// that reads, changes or writes the local time. A date is still an object of QuickJS with its time in UTC, so the other
// functions stay as they are. Only the functions that change a date in UTC are new too, because QuickJS has a defect there.
//
// This module runs before the code of the script, which can replace each object of JavaScript before it uses a date. So a
// function here calls only functions that the module kept, and it reads only own fields of its objects. It calls the code of
// the script only where the standard does: to get the text or the number of an object. A template text is not permitted
// here, because QuickJS calls `String.prototype.concat` for it, which the code of the script can replace.
//
// All lines become 1 line, so each comment has a line of its own, and each statement ends with a semicolon.
const HOUR = 3_600_000;
const DAY = 24 * HOUR;
const LAST_TIME = 100_000_000 * DAY;

const UtcDate = globalThis.Date;
const { parse: parseInUtc, prototype, UTC } = UtcDate;
const { parse } = JSON;
const { abs, floor, trunc } = Math;
const { isFinite } = Number;
const { apply, construct, defineProperty, ownKeys } = Reflect;
const { exec } = RegExp.prototype;
const { concat, padStart, slice } = String.prototype;
const { toPrimitive } = Symbol;
const { Proxy, TypeError } = globalThis;

// The question to the process for a period of the time zone.
const invoke = java_invoke;
const periodText = time => invoke('HOST', 'PERIOD', '' + time);

const functionsInUtc = { __proto__: null };
for (const name of ownKeys(prototype)) { functionsInUtc[name] = prototype[name]; }
const call = (name, date, values = []) => apply(functionsInUtc[name], date, values);
const timeOf = date => call('getTime', date);

// The periods that the script needed so far, so the process gets 1 question for each of them. They are a tree: a period
// has the earlier ones in `before` and the later ones in `after`. Most scripts need the last period again.
const tree = { __proto__: null, after: null };
let last = { __proto__: null, start: 0, end: 0 };
const isIn = (period, time) => time >= period.start && time < period.end;
const periodAt = time => {
  if (isIn(last, time)) { return last; }
  let period = tree;
  let side = 'after';
  while (period[side] !== null) {
    period = period[side];
    if (isIn(period, time)) { return last = period; }
    side = time < period.start ? 'before' : 'after';
  }
  const { offset, start, end } = parse(periodText(time));
  return last = period[side] = { __proto__: null, offset, start, end, before: null, after: null };
};

// The local time can be some hours outside the dates of JavaScript, and QuickJS cannot calculate with it then. The
// calendar repeats after 400 years, also the days of the week. So near the first and the last date, the calculation is
// 1 cycle of 400 years nearer to 1970.
const CYCLE = 146_097 * DAY;
const cyclesOf = (value, most) => value > most ? 1 : value < -most ? -1 : 0;
const cyclesOfTime = time => cyclesOf(time, 8.5e15);
const cyclesOfYear = year => cyclesOf(year, 270_000);

// Gives a date whose parts in UTC are the local parts of the time.
const localDateOf = time =>
  new UtcDate(isFinite(time) ? time + periodAt(time).offset - cyclesOfTime(time) * CYCLE : time);

// Gives the time of a local time. It looks for it in the periods from the day before, because each offset is shorter
// than 1 day. A local time that occurs 2 times is in 2 periods, and the first one counts. A local time that never occurs
// is after the end of a period and before the start of the next one. Then the offset before this gap counts, so the time
// moves forward by the length of the gap.
const utcOf = local => {
  if (!(abs(local) < LAST_TIME + DAY)) { return NaN; }
  let period = periodAt(local - DAY);
  while (local - period.offset >= period.end) {
    const next = periodAt(period.end);
    if (local - next.offset < next.start) { break; }
    period = next;
  }
  return local - period.offset;
};

const read = (name, date) => call(name, localDateOf(timeOf(date)));
const yearOf = (local, time) => call('getUTCFullYear', local) + 400 * cyclesOfTime(time);

// QuickJS reads the values as the standard does and changes the date. Only its result counts: for a value that is no
// number, QuickJS gives no time, but it leaves the date as it was. The date must be invalid then, or the script sends a
// wrong time without an error.
const changeInUtc = (date, name, values) => call('setTime', date, [call(name, date, values)]);
const change = (date, name, values, time = timeOf(date), cycles = cyclesOfTime(time)) => {
  const local = call(name, localDateOf(time), values);
  return call('setTime', date, [utcOf(local + cycles * CYCLE)]);
};
// The list has a first value, because the code of the script can get a call for the change of a field that is missing.
const changeYear = (date, year, values, time) => {
  const cycles = cyclesOfYear(year);
  values[0] = year - 400 * cycles;
  return change(date, 'setUTCFullYear', values, time, cycles);
};

// The texts have the form of QuickJS, without a name of the time zone.
const write = (date, textOf) => {
  const time = timeOf(date);
  return isFinite(time) ? textOf(localDateOf(time), time) : 'Invalid Date';
};
const startOf = (length, name, local) => apply(slice, call(name, local), [0, length]);
const with4Digits = number => apply(padStart, '' + abs(number), [4, '0']);
const yearText = (local, time) => {
  const year = yearOf(local, time);
  return (year < 0 ? '-' : '') + with4Digits(year);
};
// `Tue Jan 15 2030`
const dateText = (local, time) => startOf(11, 'toDateString', local) + yearText(local, time);
// `08:00:00 GMT+0100`, without the seconds of an old offset
const timeText = (local, time) => {
  const { offset } = periodAt(time);
  const minutes = floor(abs(offset) / 60_000);
  return startOf(12, 'toTimeString', local) + (offset < 0 ? '-' : '+')
    + with4Digits(floor(minutes / 60) * 100 + minutes % 60);
};
const fullText = (local, time) => dateText(local, time) + ' ' + timeText(local, time);
// `01/15/2030` and `08:00:00 AM`
const localeDateText = (local, time) => startOf(6, 'toLocaleDateString', local) + yearText(local, time);
const localeTimeText = local => call('toLocaleTimeString', local);

// Only a text without an offset can be a local time, and QuickJS does not tell if a text has an offset. So QuickJS reads
// the text a second time with an abbreviation for -5 hours before it. An offset in the text comes later and replaces this
// one. An ISO form cannot have a text before it, so it has its own rule: without an offset, it is a local time only when
// it has a time.
const ISO_DATE = /^([+-]\d{6}|\d{4})(-\d\d){0,2}$/;
const ISO_LOCAL_TIME = /^[+-]?[\d-]+T[\d:.,]*$/;
const matches = (pattern, text) => apply(exec, pattern, [text]) !== null;
const timeOfText = text => {
  const time = parseInUtc(text);
  const isLocal = matches(ISO_LOCAL_TIME, text)
    || !matches(ISO_DATE, text) && parseInUtc('EST ' + text) === time + 5 * HOUR;
  return isLocal ? utcOf(time) : time;
};

// `Date.UTC` reads the parts as the standard does, for example the year 99 as 1999.
const localTimeOf = parts => {
  const year = +parts[0];
  const cycles = cyclesOfYear(year);
  parts[0] = year - 400 * cycles;
  return apply(UTC, UtcDate, parts) + cycles * CYCLE;
};

const isObject = value => typeof value === 'object' && value !== null || typeof value === 'function';
const isDate = value => {
  try { timeOf(value); return true; } catch { return false; }
};
// Gives the text or the number of an object that is no date. QuickJS does this too for a new date, but it does not show
// the text.
const primitiveOf = object => {
  const convert = object[toPrimitive];
  const primitive = convert === undefined || convert === null ? call(toPrimitive, object, ['number'])
    : apply(convert, object, ['default']);
  if (isObject(primitive)) { throw new TypeError('The object gives no text and no number.'); }
  return primitive;
};
const valueOfArgument = argument => {
  const value = isObject(argument) && !isDate(argument) ? primitiveOf(argument) : argument;
  return typeof value === 'string' ? timeOfText(value) : value;
};

// The proxy gives the code of the script each field of the `Date` of QuickJS, but not this `Date` itself.
const LocalDate = new Proxy(UtcDate, {
  __proto__: null,
  apply() { return write(new UtcDate(), fullText); },
  construct(_, values, newTarget) {
    if (values.length === 1) { values[0] = valueOfArgument(values[0]); }
    return construct(UtcDate, values.length > 1 ? [utcOf(localTimeOf(values))] : values, newTarget);
  }
});

const replace = (owner, fields) => {
  for (const name of ownKeys(fields)) { defineProperty(owner, name, { value: fields[name] }); }
};
replace(globalThis, { Date: LocalDate });
replace(UtcDate, { parse(string) { return timeOf(new UtcDate(timeOfText(apply(concat, '', [string])))); } });
replace(prototype, {
  constructor: LocalDate,
  getDate() { return read('getUTCDate', this); },
  getDay() { return read('getUTCDay', this); },
  getFullYear() { const time = timeOf(this); return yearOf(localDateOf(time), time); },
  getHours() { return read('getUTCHours', this); },
  getMilliseconds() { return read('getUTCMilliseconds', this); },
  getMinutes() { return read('getUTCMinutes', this); },
  getMonth() { return read('getUTCMonth', this); },
  getSeconds() { return read('getUTCSeconds', this); },
  getTimezoneOffset() { const time = timeOf(this); return isFinite(time) ? (0 - periodAt(time).offset) / 60_000 : time; },
  getYear() { const time = timeOf(this); return yearOf(localDateOf(time), time) - 1900; },
  setDate(date) { return change(this, 'setUTCDate', arguments); },
  setFullYear(year, month, date) {
    const time = timeOf(this);
    return changeYear(this, +year, arguments.length === 0 ? [0] : arguments, time);
  },
  setHours(hour, minute, second, millisecond) { return change(this, 'setUTCHours', arguments); },
  setMilliseconds(millisecond) { return change(this, 'setUTCMilliseconds', arguments); },
  setMinutes(minute, second, millisecond) { return change(this, 'setUTCMinutes', arguments); },
  setMonth(month, date) { return change(this, 'setUTCMonth', arguments); },
  setSeconds(second, millisecond) { return change(this, 'setUTCSeconds', arguments); },
  setUTCDate(date) { return changeInUtc(this, 'setUTCDate', arguments); },
  setUTCFullYear(year, month, date) { return changeInUtc(this, 'setUTCFullYear', arguments); },
  setUTCHours(hour, minute, second, millisecond) { return changeInUtc(this, 'setUTCHours', arguments); },
  setUTCMilliseconds(millisecond) { return changeInUtc(this, 'setUTCMilliseconds', arguments); },
  setUTCMinutes(minute, second, millisecond) { return changeInUtc(this, 'setUTCMinutes', arguments); },
  setUTCMonth(month, date) { return changeInUtc(this, 'setUTCMonth', arguments); },
  setUTCSeconds(second, millisecond) { return changeInUtc(this, 'setUTCSeconds', arguments); },
  setYear(year) {
    const time = timeOf(this);
    const whole = trunc(year);
    return changeYear(this, whole >= 0 && whole <= 99 ? 1900 + whole : whole, [0], time);
  },
  toDateString() { return write(this, dateText); },
  toLocaleDateString() { return write(this, localeDateText); },
  toLocaleString() {
    return write(this, (local, time) => localeDateText(local, time) + ', ' + localeTimeText(local));
  },
  toLocaleTimeString() { return write(this, localeTimeText); },
  toString() { return write(this, fullText); },
  toTimeString() { return write(this, timeText); }
});
