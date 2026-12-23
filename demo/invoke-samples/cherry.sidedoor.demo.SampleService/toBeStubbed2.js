// @bean: sampleService
// 同じ型の Bean が複数あるときは、上のように Bean 名を指定する。
const LocalDate = Java.type('java.time.LocalDate');
const LocalTime = Java.type('java.time.LocalTime');
[LocalDate.of(2026, 12, 23), LocalTime.of(12, 34, 56)]
